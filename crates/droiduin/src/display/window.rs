//! Sub-windows: dialogs and popups opened on top of another window, and window teardown.
//!
//! - **Dialog:** an `xdg_toplevel` with `set_parent` (transient for its parent) and a fixed
//!   size (min = max), marked modal through `xdg_wm_dialog_v1` when the compositor has it.
//!   The client picks the size: the framework measures the content first.
//! - **Popup:** an `xdg_popup` placed by an `xdg_positioner` relative to the parent's window
//!   geometry ([`Placement`]), with constraint adjustment (slide, then resize) so it stays on
//!   screen. A grabbing popup takes the seat's pointer and keyboard until dismissed
//!   (`popup_done` becomes [`Event::Close`]). A popup with an elevation shadow has a surface
//!   larger than its content by the framework's surface insets: its window geometry is the
//!   content, so placement and constraints ignore the shadow, and so is its input region, so
//!   the pointer goes through the shadow to the window below, as it does through a popup
//!   without input (a toast, with an empty region).
//!
//! The parent's buffer scale is the popup's first guess; the compositor's own scale events
//! then apply as for any window. Popup configures report the final position as
//! [`Event::Position`] (px, relative to the parent).
//!
//! Spec: xdg-shell (`xdg_positioner`, `xdg_popup` v3 `reposition`), xdg-dialog-v1.

use std::io;

use smithay_client_toolkit::{
    compositor::Region,
    globals::ProvidesBoundGlobal,
    reexports::protocols::{
        wp::fractional_scale::v1::client::wp_fractional_scale_v1::WpFractionalScaleV1,
        xdg::{
            dialog::v1::client::{xdg_dialog_v1::XdgDialogV1, xdg_wm_dialog_v1::XdgWmDialogV1},
            shell::client::xdg_positioner::{Anchor, ConstraintAdjustment, Gravity},
        },
    },
    shell::{
        WaylandSurface,
        xdg::{
            XdgPositioner, XdgSurface,
            popup::{Popup, PopupConfigure, PopupHandler},
            window::{Window, WindowDecorations},
        },
    },
};
use wayland_client::{Connection, QueueHandle, protocol::wl_surface::WlSurface};

use super::{
    Display, Event, NoEvents, State, WindowId,
    metrics::{SCALE_DENOM, px_to_logical},
};

/// The shell role of a window's surface.
pub(super) enum Shell {
    Toplevel {
        window: Window,
        /// `xdg_dialog_v1` of a modal dialog; destroyed before the toplevel.
        dialog: Option<XdgDialogV1>,
    },
    Popup(Popup),
}

impl Shell {
    pub(super) fn wl_surface(&self) -> &WlSurface {
        match self {
            Shell::Toplevel { window, .. } => window.wl_surface(),
            Shell::Popup(p) => p.wl_surface(),
        }
    }
}

/// Where a popup goes, in parent buffer px (`xdg_positioner` terms): `anchor` is the point of
/// `anchor_rect` the popup is attached to, `gravity` the direction it extends from there, both
/// as `xdg_positioner` enum values, and `offset` moves it from that position.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Placement {
    pub anchor_rect: [i32; 4],
    pub anchor: u32,
    pub gravity: u32,
    pub offset: (i32, i32),
    /// Popup size in px.
    pub size: (u32, u32),
}

/// Protocol objects of a destroyed window, handed to the render thread, which drops them
/// once it has released the window's GPU or shm state (the surface must outlive it).
pub(super) struct Retired {
    shell: Shell,
    fractional_scale: Option<WpFractionalScaleV1>,
}

impl Drop for Retired {
    fn drop(&mut self) {
        if let Some(s) = self.fractional_scale.take() {
            s.destroy();
        }
        if let Shell::Toplevel {
            dialog: Some(d), ..
        } = &self.shell
        {
            d.destroy();
        }
        // Dropping the sctk role object destroys it, its xdg_surface and the wl_surface.
    }
}

impl Display {
    /// Opens a dialog of `parent`: a toplevel transient for it, `width` x `height` px at the
    /// parent's scale and fixed at that size, modal (for the compositor) if `modal`.
    pub fn create_dialog(
        &mut self,
        parent: WindowId,
        title: &str,
        app_id: &str,
        width: u32,
        height: u32,
        modal: bool,
    ) -> io::Result<WindowId> {
        let scale_120 = self.parent_scale(parent)?;
        let toplevel = self.state.toplevel_of(parent);
        let qh = self.queue.handle();
        let (surface, fractional_scale, viewport) = self.state.new_surface(&qh);
        let s = &self.state;
        let window = s
            .xdg
            .create_window(surface, WindowDecorations::RequestServer, &qh);
        let logical = (
            px_to_logical(width, scale_120),
            px_to_logical(height, scale_120),
        );
        window.set_title(title);
        window.set_app_id(app_id);
        window.set_parent(toplevel);
        window.set_min_size(Some(logical));
        window.set_max_size(Some(logical));
        let dialog = match (modal, toplevel) {
            (true, Some(_)) => ProvidesBoundGlobal::<XdgWmDialogV1, 1>::bound_global(&s.xdg)
                .ok()
                .map(|wm| {
                    let d = wm.get_xdg_dialog(window.xdg_toplevel(), &qh, NoEvents);
                    d.set_modal();
                    d
                }),
            _ => None,
        };
        window.commit();
        let shell = Shell::Toplevel { window, dialog };
        let id = self.add(
            shell,
            Some(parent),
            fractional_scale,
            viewport,
            logical,
            scale_120,
        );
        eprintln!("I/droiduin: window {id}: dialog of {parent} app_id={app_id} title=\"{title}\"");
        Ok(id)
    }

    /// Opens a popup of `parent` at `place`. `grab`: it takes the pointer and keyboard (it is
    /// dismissed by a click outside it, as [`Event::Close`]). `input`: false gives it an empty
    /// input region. `insets` (px, left, top, right, bottom) surround the content (`place`'s
    /// size) in the surface: room for a shadow, outside the window geometry and input region.
    pub fn create_popup(
        &mut self,
        parent: WindowId,
        place: &Placement,
        grab: bool,
        input: bool,
        insets: [u32; 4],
    ) -> io::Result<WindowId> {
        let scale_120 = self.parent_scale(parent)?;
        let qh = self.queue.handle();
        let s = &self.state;
        let parent_surface = match &s.win(parent).map(|w| &w.shell) {
            Some(Shell::Toplevel { window, .. }) => window.xdg_surface().clone(),
            Some(Shell::Popup(p)) => p.xdg_surface().clone(),
            None => return Err(io::Error::other("popup parent is gone")),
        };
        let positioner = s.positioner(place, scale_120)?;
        let (surface, fractional_scale, viewport) = s.new_surface(&qh);
        let popup = Popup::from_surface(Some(&parent_surface), &positioner, &qh, surface, &s.xdg)
            .map_err(io::Error::other)?;
        if grab && let Some(seat) = s.seat.seats().next() {
            popup.xdg_popup().grab(&seat, s.input_serial);
        }
        let content = (
            px_to_logical(place.size.0, scale_120),
            px_to_logical(place.size.1, scale_120),
        );
        let [l, t, r, b] = insets_logical(insets, scale_120);
        let region = Region::new(&s.compositor).map_err(io::Error::other)?;
        if input {
            region.add(l as i32, t as i32, content.0 as i32, content.1 as i32);
        }
        popup
            .wl_surface()
            .set_input_region(Some(region.wl_region()));
        if insets != [0; 4] {
            popup.xdg_surface().set_window_geometry(
                l as i32,
                t as i32,
                content.0 as i32,
                content.1 as i32,
            );
        }
        popup.wl_surface().commit();
        let logical = (content.0 + l + r, content.1 + t + b);
        let id = self.add(
            Shell::Popup(popup),
            Some(parent),
            fractional_scale,
            viewport,
            logical,
            scale_120,
        );
        if let Some(w) = self.state.win_mut(id) {
            w.insets = insets;
        }
        Ok(id)
    }

    /// Moves or resizes a popup (`xdg_popup.reposition`, a no-op before xdg-shell v3). The new
    /// geometry arrives as a configure.
    pub fn reposition_popup(&mut self, id: WindowId, place: &Placement) -> io::Result<()> {
        let s = &self.state;
        let Some(w) = s.win(id) else {
            return Err(io::Error::other("no such window"));
        };
        let Shell::Popup(popup) = &w.shell else {
            return Err(io::Error::other("not a popup"));
        };
        let positioner = s.positioner(place, w.size.scale_120)?;
        popup.reposition(&positioner, id);
        Ok(())
    }

    /// Resizes a dialog to `width` x `height` px (min = max size). The framework sees the new
    /// size as a configure right away; the compositor may override it with its own.
    pub fn resize_dialog(&mut self, id: WindowId, width: u32, height: u32) -> io::Result<()> {
        let Some(w) = self.state.win(id) else {
            return Err(io::Error::other("no such window"));
        };
        let Shell::Toplevel { window, .. } = &w.shell else {
            return Err(io::Error::other("not a toplevel"));
        };
        let scale_120 = w.size.scale_120;
        let logical = (
            px_to_logical(width, scale_120),
            px_to_logical(height, scale_120),
        );
        window.set_min_size(Some(logical));
        window.set_max_size(Some(logical));
        self.state.resize(id, logical, scale_120);
        Ok(())
    }

    /// Destroys a window and, first, every window opened on top of it. Its id stays unused.
    pub fn destroy_window(&mut self, id: WindowId) {
        let children: Vec<WindowId> = (0..self.state.windows.len() as WindowId)
            .filter(|&c| self.state.win(c).is_some_and(|w| w.parent == Some(id)))
            .collect();
        for child in children {
            self.destroy_window(child);
        }
        let s = &mut self.state;
        let Some(w) = s.windows.get_mut(id as usize).and_then(Option::take) else {
            return;
        };
        if s.key_focus == Some(id) {
            s.key_focus = None;
        }
        s.text_input.window_gone(id);
        if let Some(inhibitor) = w.idle_inhibitor {
            inhibitor.destroy();
            eprintln!("I/droiduin: window {id}: idle inhibitor destroyed");
        }
        s.touches.retain(|t| t.1 != id);
        self.renderer.remove(
            id,
            Retired {
                shell: w.shell,
                fractional_scale: w.fractional_scale,
            },
        );
    }

    fn parent_scale(&self, parent: WindowId) -> io::Result<u32> {
        self.state
            .win(parent)
            .map(|w| w.size.scale_120)
            .ok_or_else(|| io::Error::other("parent window is gone"))
    }
}

impl State {
    /// The toplevel `id` is or belongs to.
    fn toplevel_of(&self, mut id: WindowId) -> Option<&Window> {
        loop {
            let w = self.win(id)?;
            match (&w.shell, w.parent) {
                (Shell::Toplevel { window, .. }, _) => return Some(window),
                (Shell::Popup(_), Some(parent)) => id = parent,
                (Shell::Popup(_), None) => return None,
            }
        }
    }

    fn positioner(&self, place: &Placement, scale_120: u32) -> io::Result<XdgPositioner> {
        let p = XdgPositioner::new(&self.xdg).map_err(io::Error::other)?;
        let anchor = Anchor::try_from(place.anchor).unwrap_or(Anchor::TopLeft);
        let gravity = Gravity::try_from(place.gravity).unwrap_or(Gravity::BottomRight);
        let [x, y, w, h] = place
            .anchor_rect
            .map(|v| px_to_logical_signed(v, scale_120));
        p.set_anchor_rect(x, y, w.max(1), h.max(1));
        p.set_anchor(anchor);
        p.set_gravity(gravity);
        p.set_offset(
            px_to_logical_signed(place.offset.0, scale_120),
            px_to_logical_signed(place.offset.1, scale_120),
        );
        p.set_size(
            px_to_logical(place.size.0, scale_120) as i32,
            px_to_logical(place.size.1, scale_120) as i32,
        );
        p.set_constraint_adjustment(
            ConstraintAdjustment::SlideX
                | ConstraintAdjustment::SlideY
                | ConstraintAdjustment::ResizeX
                | ConstraintAdjustment::ResizeY,
        );
        Ok(p)
    }
}

/// Surface insets (px) in logical units, rounded up so they cover the px.
fn insets_logical(insets: [u32; 4], scale_120: u32) -> [u32; 4] {
    insets.map(|v| (v as u64 * SCALE_DENOM as u64).div_ceil(scale_120.max(1) as u64) as u32)
}

/// A px coordinate (which may be negative) in logical units, rounded toward zero.
pub(super) fn px_to_logical_signed(px: i32, scale_120: u32) -> i32 {
    (px as i64 * SCALE_DENOM as i64 / scale_120.max(1) as i64) as i32
}

impl PopupHandler for State {
    fn configure(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        popup: &Popup,
        config: PopupConfigure,
    ) {
        let Some(id) = self.window_of(popup.wl_surface()) else {
            return;
        };
        let Some(w) = self.win_mut(id) else {
            return;
        };
        let s = w.size;
        let [l, t, r, b] = insets_logical(w.insets, s.scale_120);
        // The configure sizes the window geometry: the content, inside the insets.
        let content = (
            u32::try_from(config.width)
                .unwrap_or(s.width_logical.saturating_sub(l + r))
                .max(1),
            u32::try_from(config.height)
                .unwrap_or(s.height_logical.saturating_sub(t + b))
                .max(1),
        );
        if w.insets != [0; 4] {
            popup.xdg_surface().set_window_geometry(
                l as i32,
                t as i32,
                content.0 as i32,
                content.1 as i32,
            );
        }
        let logical = (content.0 + l + r, content.1 + t + b);
        w.configured = true;
        let (x, y) = config.position;
        self.events.push_back(Event::Position {
            window: id,
            x: s.to_px(x as f64).round() as i32,
            y: s.to_px(y as f64).round() as i32,
        });
        let scale_120 = s.scale_120;
        self.resize(id, logical, scale_120);
    }

    fn done(&mut self, _: &Connection, _: &QueueHandle<Self>, popup: &Popup) {
        if let Some(window) = self.window_of(popup.wl_surface()) {
            self.events.push_back(Event::Close { window });
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn insets_cover_their_px() {
        assert_eq!(insets_logical([32, 0, 32, 1], 120), [32, 0, 32, 1]);
        assert_eq!(insets_logical([33, 0, 32, 1], 240), [17, 0, 16, 1]);
        assert_eq!(insets_logical([32, 32, 32, 32], 180), [22, 22, 22, 22]);
    }

    #[test]
    fn signed_px_round_toward_zero() {
        assert_eq!(px_to_logical_signed(-30, 240), -15);
        assert_eq!(px_to_logical_signed(31, 240), 15);
        assert_eq!(px_to_logical_signed(-31, 180), -20);
        assert_eq!(px_to_logical_signed(45, 120), 45);
    }
}
