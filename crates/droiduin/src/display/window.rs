//! Sub-windows: dialogs and popups opened on top of another window, and window teardown.
//!
//! - **Dialog:** a desynchronized `wl_subsurface` of its parent window's surface, placed and
//!   sized by the framework the way Android's window manager places a dialog in its parent
//!   (gravity, x/y, measured content clamped to the parent). A dialog with an elevation
//!   shadow has surface insets as a popup does: the subsurface is that much larger and sits
//!   that much up and left of the content's place, and its input region is the content. It
//!   has no shell role: no
//!   decorations, no taskbar entry, it moves with the parent, and the compositor never
//!   configures it, so its size is the one the client asks for. Position and stacking are
//!   parent state: they apply with the parent's next commit (the framework redraws the parent
//!   after placing a dialog). A later dialog stacks above earlier ones unless restacked
//!   ([`Display::place_below`]), and a dialog of a dialog is a subsurface of that dialog.
//!   The framework also opens a popup that a later dialog covers as a dialog, below that
//!   dialog, as Android stacks it. Keyboard and text-input focus stay on the toplevel's
//!   surface; the framework routes keys to the topmost focusable window, and the text input
//!   maps an editor in a dialog to its toplevel ([`State::surface_root`]).
//! - **Popup:** an `xdg_popup` placed by an `xdg_positioner` relative to the parent's window
//!   geometry ([`Placement`]), with constraint adjustment (slide, then resize) so it stays on
//!   screen. A popup needs an `xdg_surface` parent, which a dialog is not: a popup of a dialog
//!   is attached to the dialog's toplevel (or popup), its positioner shifted by the dialog's
//!   position there. A grabbing popup takes the seat's pointer and keyboard until dismissed
//!   (`popup_done` becomes [`Event::Close`]). A popup with an elevation shadow has a surface
//!   larger than its content by the framework's surface insets: its window geometry is the
//!   content, so placement and constraints ignore the shadow, and so is its input region, so
//!   the pointer goes through the shadow to the window below, as it does through a popup
//!   without input (a toast, with an empty region).
//!
//! A sub-window's first scale is its parent's. Dialogs follow the parent's scale changes;
//! popups take the compositor's own scale events as any window. Popup configures report the
//! final position as [`Event::Position`] (px, relative to the parent).
//!
//! Spec: wayland.xml (`wl_subsurface`), xdg-shell (`xdg_positioner`, `xdg_popup` v3
//! `reposition`).

use std::io;

use smithay_client_toolkit::{
    compositor::Region,
    reexports::protocols::{
        wp::fractional_scale::v1::client::wp_fractional_scale_v1::WpFractionalScaleV1,
        xdg::shell::client::{
            xdg_positioner::{Anchor, ConstraintAdjustment, Gravity},
            xdg_surface::XdgSurface as XdgSurfaceProxy,
        },
    },
    shell::{
        WaylandSurface,
        xdg::{
            XdgPositioner, XdgSurface,
            popup::{Popup, PopupConfigure, PopupHandler},
        },
    },
};
use wayland_client::{
    Connection, QueueHandle,
    protocol::{wl_subsurface::WlSubsurface, wl_surface::WlSurface},
};

use super::{
    Display, Event, NoEvents, State, WindowId,
    metrics::{SCALE_DENOM, px_to_logical},
    toplevel::Toplevel,
};

/// The role of a window's surface.
pub(super) enum Shell {
    Toplevel(Toplevel),
    /// A dialog: a subsurface of its parent window's surface.
    Dialog {
        surface: WlSurface,
        role: WlSubsurface,
    },
    Popup(Popup),
}

impl Shell {
    pub(super) fn wl_surface(&self) -> &WlSurface {
        match self {
            Shell::Toplevel(window) => window.wl_surface(),
            Shell::Dialog { surface, .. } => surface,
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
        if let Shell::Dialog { surface, role } = &self.shell {
            role.destroy();
            surface.destroy();
        }
        // Dropping an sctk role object destroys it, its xdg_surface and the wl_surface.
    }
}

impl Display {
    /// Opens a dialog of `parent`: a subsurface of its surface whose content is at `x`, `y` px
    /// in it, `width` x `height` px at the parent's scale, with `insets` (px, left, top, right,
    /// bottom) of surface around it for a shadow. It is configured at once: the size is the
    /// client's (the content's plus the insets).
    pub fn create_dialog(
        &mut self,
        parent: WindowId,
        (x, y): (i32, i32),
        (width, height): (u32, u32),
        insets: [u32; 4],
    ) -> io::Result<WindowId> {
        let (host_scale_120, scale_120) = self.parent_scale(parent)?;
        let qh = self.queue.handle();
        let s = &self.state;
        let Some(sub) = &s.subcompositor else {
            return Err(io::Error::other("compositor has no wl_subcompositor"));
        };
        let parent_surface = s
            .win(parent)
            .ok_or_else(|| io::Error::other("dialog parent is gone"))?
            .shell
            .wl_surface();
        let (surface, fractional_scale, viewport) = s.new_surface(&qh);
        let role = sub.get_subsurface(&surface, parent_surface, &qh, NoEvents);
        role.set_desync();
        if let Some(h) = &s.hang {
            h.raise(parent, &surface);
        }
        set_dialog_position(
            &role,
            s.content_offset_logical(parent),
            (x, y),
            insets,
            scale_120,
        );
        let logical = dialog_logical((width, height), insets, scale_120);
        let shell = Shell::Dialog { surface, role };
        let id = self.add(
            shell,
            Some(parent),
            fractional_scale,
            viewport,
            logical,
            host_scale_120,
        );
        let w = self.state.win_mut(id).expect("window just added");
        w.pos = (x, y);
        w.content = (width, height);
        w.insets = insets;
        w.configured = true;
        if insets != [0; 4] {
            self.set_dialog_input(id, true)?;
        }
        self.state.resize(id, logical, host_scale_120);
        if crate::run::verbose() {
            eprintln!(
                "I/droiduin: window {id}: dialog in {parent} at {x},{y} size {width}x{height} px"
            );
        }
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
        let (host_scale_120, scale_120) = self.parent_scale(parent)?;
        let qh = self.queue.handle();
        let s = &self.state;
        let (parent_surface, shift) = s
            .xdg_parent(parent)
            .ok_or_else(|| io::Error::other("popup parent is gone"))?;
        let positioner = s.positioner(place, shift, scale_120)?;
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
            host_scale_120,
        );
        if let Some(w) = self.state.win_mut(id) {
            w.insets = insets;
            w.pos = shift;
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
        let positioner = s.positioner(place, w.pos, w.size.scale_120)?;
        popup.reposition(&positioner, id);
        Ok(())
    }

    /// Moves a dialog's content to `x`, `y` px in its parent and resizes it to `width` x
    /// `height` px (plus its insets). The framework sees the size as a configure right away;
    /// the position applies with the parent's next commit.
    pub fn place_dialog(
        &mut self,
        id: WindowId,
        (x, y): (i32, i32),
        (width, height): (u32, u32),
    ) -> io::Result<()> {
        let (ox, oy) = self
            .state
            .win(id)
            .and_then(|w| w.parent)
            .map_or((0, 0), |p| self.state.content_offset_logical(p));
        let Some(w) = self.state.win_mut(id) else {
            return Err(io::Error::other("no such window"));
        };
        let Shell::Dialog { role, .. } = &w.shell else {
            return Err(io::Error::other("not a dialog"));
        };
        let (host_scale_120, scale_120) = (w.size.host_scale_120, w.size.scale_120);
        let insets = w.insets;
        let resized = w.content != (width, height);
        w.pos = (x, y);
        w.content = (width, height);
        set_dialog_position(role, (ox, oy), w.pos, insets, scale_120);
        let logical = dialog_logical((width, height), insets, scale_120);
        if resized && insets != [0; 4] && w.input {
            self.set_dialog_input(id, true)?;
        }
        self.state.resize(id, logical, host_scale_120);
        Ok(())
    }

    /// Stacks dialog `id` directly below `sibling`, a dialog of the same parent (a popup
    /// covered by a later dialog is a dialog here). Parent state: applies with the parent's
    /// next commit.
    pub fn place_below(&mut self, id: WindowId, sibling: WindowId) -> io::Result<()> {
        let s = &self.state;
        let (Some(w), Some(other)) = (s.win(id), s.win(sibling)) else {
            return Err(io::Error::other("no such window"));
        };
        let (Shell::Dialog { role, .. }, Shell::Dialog { surface, .. }) = (&w.shell, &other.shell)
        else {
            return Err(io::Error::other("not a dialog"));
        };
        if w.parent != other.parent || id == sibling {
            return Err(io::Error::other("not siblings"));
        }
        role.place_below(surface);
        Ok(())
    }

    /// Gives dialog `id` input over its content (its whole surface but the insets), or none:
    /// the pointer goes through it to the windows below (a window that takes no touches, or
    /// is hidden).
    pub fn set_dialog_input(&mut self, id: WindowId, input: bool) -> io::Result<()> {
        let Some(w) = self.state.win_mut(id) else {
            return Err(io::Error::other("not a dialog"));
        };
        w.input = input;
        let Some(w) = self.state.win(id) else {
            return Err(io::Error::other("not a dialog"));
        };
        let Shell::Dialog { surface, .. } = &w.shell else {
            return Err(io::Error::other("not a dialog"));
        };
        if input && w.insets != [0; 4] {
            let scale_120 = w.size.scale_120;
            let [l, t, ..] = insets_logical(w.insets, scale_120);
            let region = Region::new(&self.state.compositor).map_err(io::Error::other)?;
            region.add(
                l as i32,
                t as i32,
                px_to_logical(w.content.0, scale_120) as i32,
                px_to_logical(w.content.1, scale_120) as i32,
            );
            surface.set_input_region(Some(region.wl_region()));
        } else {
            self.state.set_input(surface, input)?;
        }
        surface.commit();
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
        if let Some(m) = &self.state.menu
            && (m.parent == id || m.popup == id)
        {
            self.state.menu = None;
        }
        self.state.release_capture(&self.conn, Some(id));
        self.forget_keys(id);
        let s = &mut self.state;
        let Some(mut w) = s.windows.get_mut(id as usize).and_then(Option::take) else {
            return;
        };
        // Its foreign ties go while the toplevel is still there: a modal child's
        // `unset_modal` must reach the compositor before the toplevel's destroy
        // (`super::foreign`).
        drop(std::mem::take(&mut w.links));
        if s.key_focus == Some(id) {
            s.key_focus = None;
        }
        s.text_input.window_gone(id);
        if let Some(inhibitor) = w.idle_inhibitor {
            inhibitor.destroy();
            if crate::run::verbose() {
                eprintln!("I/droiduin: window {id}: idle inhibitor destroyed");
            }
        }
        s.touches.retain(|t| t.1 != id);
        if let Some(h) = &s.hang {
            h.remove(id);
        }
        self.renderer.remove(
            id,
            Retired {
                shell: w.shell,
                fractional_scale: w.fractional_scale,
            },
        );
    }

    /// A new sub-window's first scale, its parent's: the compositor's, and the buffer's.
    fn parent_scale(&self, parent: WindowId) -> io::Result<(u32, u32)> {
        self.state
            .win(parent)
            .map(|w| (w.size.host_scale_120, w.size.scale_120))
            .ok_or_else(|| io::Error::other("parent window is gone"))
    }
}

/// Puts a dialog's content at `pos` px in its parent's content, which starts at `offset`
/// (logical) in the parent's surface: its surface goes `insets` (px) up and left of that.
fn set_dialog_position(
    role: &WlSubsurface,
    (ox, oy): (i32, i32),
    (x, y): (i32, i32),
    insets: [u32; 4],
    scale_120: u32,
) {
    let [l, t, ..] = insets_logical(insets, scale_120);
    role.set_position(
        ox + px_to_logical_signed(x, scale_120) - l as i32,
        oy + px_to_logical_signed(y, scale_120) - t as i32,
    );
}

/// A dialog's surface size, logical: its content of `size` px and its `insets` px around.
fn dialog_logical(size: (u32, u32), insets: [u32; 4], scale_120: u32) -> (u32, u32) {
    let [l, t, r, b] = insets_logical(insets, scale_120);
    (
        px_to_logical(size.0, scale_120) + l + r,
        px_to_logical(size.1, scale_120) + t + b,
    )
}

impl State {
    /// Window `id`'s content may have moved in its surface (its title bar came or went, its
    /// shadow room with floating, its letterbox): its dialogs are placed in it again, so they
    /// stay on the content and never over the title bar. Applies with `id`'s next commit.
    pub(super) fn place_dialogs(&self, id: WindowId) {
        let offset = self.content_offset_logical(id);
        for w in self.windows.iter().flatten() {
            if w.parent == Some(id)
                && let Shell::Dialog { role, .. } = &w.shell
            {
                set_dialog_position(role, offset, w.pos, w.insets, w.size.scale_120);
            }
        }
    }

    /// The `xdg_surface` a popup of `id` attaches to: `id`'s own, or for a dialog that of the
    /// nearest toplevel or popup below it, with `id`'s position in its window geometry (px).
    fn xdg_parent(&self, mut id: WindowId) -> Option<(XdgSurfaceProxy, (i32, i32))> {
        let mut shift = (0, 0);
        loop {
            let w = self.win(id)?;
            match &w.shell {
                Shell::Toplevel(window) => {
                    // The content of a letterboxed or decorated window is offset in its
                    // window geometry, which positioners are relative to.
                    let (x, y) = self.content_offset_px(id);
                    let ((ax, _), [_, top, ..]) = self.frame_origin(id);
                    let (gx, gy) = (w.size.to_px(ax as f64), w.size.to_px(top as f64));
                    let (x, y) = (x - gx.round() as i32, y - gy.round() as i32);
                    return Some((window.xdg_surface().clone(), (shift.0 + x, shift.1 + y)));
                }
                Shell::Popup(p) => return Some((p.xdg_surface().clone(), shift)),
                Shell::Dialog { .. } => {
                    shift = (shift.0 + w.pos.0, shift.1 + w.pos.1);
                    id = w.parent?;
                }
            }
        }
    }

    /// The window whose surface has the seat's focus while `id` is shown: `id` itself, or for
    /// a dialog the window it is a subsurface of (through nested dialogs), with `id`'s position
    /// in that window's surface (px; with a letterboxed window's content offset).
    pub(super) fn surface_root(&self, mut id: WindowId) -> Option<(WindowId, (i32, i32))> {
        let mut shift = (0, 0);
        loop {
            let w = self.win(id)?;
            match (&w.shell, w.parent) {
                (Shell::Dialog { .. }, Some(parent)) => {
                    shift = (shift.0 + w.pos.0, shift.1 + w.pos.1);
                    id = parent;
                }
                _ => {
                    let (x, y) = self.content_offset_px(id);
                    return Some((id, (shift.0 + x, shift.1 + y)));
                }
            }
        }
    }

    /// The positioner for `place`, its anchor rect moved by `shift` px (the popup's parent
    /// position in the surface the popup attaches to).
    fn positioner(
        &self,
        place: &Placement,
        shift: (i32, i32),
        scale_120: u32,
    ) -> io::Result<XdgPositioner> {
        let p = XdgPositioner::new(&self.xdg).map_err(io::Error::other)?;
        let anchor = Anchor::try_from(place.anchor).unwrap_or(Anchor::TopLeft);
        let gravity = Gravity::try_from(place.gravity).unwrap_or(Gravity::BottomRight);
        let [x, y, w, h] = place.anchor_rect;
        let [x, y, w, h] =
            [x + shift.0, y + shift.1, w, h].map(|v| px_to_logical_signed(v, scale_120));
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
        let shift = w.pos;
        self.events.push_back(Event::Position {
            window: id,
            x: s.to_px(x as f64).round() as i32 - shift.0,
            y: s.to_px(y as f64).round() as i32 - shift.1,
        });
        self.resize(id, logical, s.host_scale_120);
        if self.is_menu(id) {
            self.redecorate(id);
        }
    }

    fn done(&mut self, _: &Connection, _: &QueueHandle<Self>, popup: &Popup) {
        if let Some(window) = self.window_of(popup.wl_surface())
            && !self.menu_dismissed(window)
        {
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
