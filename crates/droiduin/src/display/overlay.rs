//! Overlay windows: Android's "display over other apps" window types
//! (`TYPE_APPLICATION_OVERLAY` and the deprecated system alert types) as desktop windows of
//! their own. On a desktop every window can already sit over other apps' windows, so an
//! overlay is an `xdg_toplevel` with no parent: it shows without any Activity window and
//! outlives them (a service's floating player, a chat head).
//!
//! An overlay has no title bar, neither Droiduin's nor the compositor's (it asks for no
//! decorations, as Android draws none around such windows), and its size is the framework's:
//! the content size it measured from the window's attributes, fixed as both the minimum and
//! maximum size, so floating compositors keep it and tiling ones float it. A size the
//! compositor configures anyway wins, as for any window. Wayland gives clients no absolute
//! positions, so the compositor places it; the framework moves it on an app's drag with the
//! compositor's interactive move ([`Display::move_overlay`]). A window that takes no touches
//! gets an empty input region, so the pointer goes to whatever is below it. When the scale
//! changes the window keeps its px size (the app measured it in px) and its logical size
//! follows.
//!
//! The user resizes a floating overlay from its edges, as any desktop window: a band
//! [`EDGE`] px wide inside the content (an overlay has no frame around it to grab) shows the
//! resize cursor, and a press there lifts the size fix (a minimum of the window's shape, no
//! maximum) and starts the compositor's interactive resize (`xdg_toplevel.resize`). The
//! window keeps its shape while resizing ([`sizing::fit`], as a ratio-locked Activity
//! window: a video stays a video), the framework sees each size as a configure and reports
//! it to the app in the window's attributes (`SubWindow`), and when the resize ends the size
//! is fixed again. Sizes the app sets while the user resizes are ignored: the user's hand
//! wins over a layout pass still catching up.
//!
//! Spec: xdg-shell (`xdg_toplevel.set_min_size`, `set_max_size`, `move`, `resize`,
//! `configure` `resizing` state), wayland.xml (`wl_surface.set_input_region`).

use std::io;

use smithay_client_toolkit::{
    compositor::Region,
    reexports::protocols::xdg::shell::client::xdg_toplevel::ResizeEdge,
    shell::{WaylandSurface, xdg::window::WindowConfigure},
};

use super::{
    Display, State, WindowId,
    metrics::{WindowSize, buffer_scale_120, dp_to_logical, px_to_logical},
    sizing::{self, Logical, Proposal, Ratio},
    toplevel::Toplevel,
    window::Shell,
};

/// Width of the band inside an overlay's edges that resizes it, and length of the corners
/// that resize both ways, logical px; each at most a quarter of the window's sides.
const EDGE: f64 = 8.0;
const CORNER: f64 = 16.0;
/// Smallest side the user can resize an overlay to, dp (or its side at the start, if
/// smaller).
const MIN_DP: u32 = 48;

/// An interactive resize of an overlay from its edge.
#[derive(Debug, Clone, Copy)]
pub(super) struct Resize {
    /// The window's shape at the start, kept while resizing.
    ratio: Ratio,
    /// Smallest side, logical.
    min: u32,
    /// The compositor sent a `resizing` configure: the resize is under way.
    active: bool,
}

impl Resize {
    /// The size (logical) the window takes for a configure of `size` while it is `current`,
    /// and whether the resize ended with it (`resizing` no longer set).
    fn answer(
        &mut self,
        size: (u32, u32),
        current: (u32, u32),
        resizing: bool,
    ) -> ((u32, u32), bool) {
        self.active |= resizing;
        let proposal = Proposal {
            size: Some(size),
            forced: false,
            resizing: true,
            chosen: false,
        };
        let fit = sizing::fit(Logical::Ratio(self.ratio), proposal, current, self.min);
        (fit.content(), self.active && !resizing)
    }
}

impl Display {
    /// Opens an overlay window of app `app_id` with `width` x `height` px of content.
    /// `input`: false gives it an empty input region. It becomes drawable after its first
    /// configure.
    pub fn create_overlay(
        &mut self,
        title: &str,
        app_id: &str,
        (width, height): (u32, u32),
        input: bool,
    ) -> io::Result<WindowId> {
        let qh = self.queue.handle();
        let host_scale_120 = self.state.scale_guess();
        let scale_120 = buffer_scale_120(host_scale_120, self.state.scaling());
        let (surface, fractional_scale, viewport) = self.state.new_surface(&qh);
        let window = self
            .state
            .toplevels
            .create(&self.state.xdg, surface, None)?;
        window.set_title(title);
        window.set_app_id(app_id);
        let logical = (
            px_to_logical(width, scale_120),
            px_to_logical(height, scale_120),
        );
        fix_size(&window, logical);
        self.state.set_input(window.wl_surface(), input)?;
        window.commit();
        let id = self.add(
            Shell::Toplevel(window),
            None,
            fractional_scale,
            viewport,
            logical,
            host_scale_120,
        );
        if let Some(w) = self.state.win_mut(id) {
            w.overlay = true;
        }
        if crate::run::verbose() {
            eprintln!(
                "I/droiduin: window {id}: overlay app_id={app_id} size {width}x{height} px{}",
                if input { "" } else { " no input" }
            );
        }
        Ok(id)
    }

    /// Resizes overlay `id` to `width` x `height` px of content. The framework sees the size
    /// as a configure right away.
    pub fn resize_overlay(&mut self, id: WindowId, (width, height): (u32, u32)) -> io::Result<()> {
        let (window, size) = self.state.overlay(id)?;
        let scale_120 = size.scale_120;
        if self
            .state
            .win(id)
            .is_some_and(|w| w.overlay_resize.is_some())
        {
            return Ok(()); // the user is resizing it
        }
        let logical = (
            px_to_logical(width, scale_120),
            px_to_logical(height, scale_120),
        );
        fix_size(&window, logical);
        window.wl_surface().commit();
        self.state.resize(id, logical, size.host_scale_120);
        Ok(())
    }

    /// Gives overlay `id` an input region over its whole surface (`input`), or an empty one.
    pub fn set_overlay_input(&mut self, id: WindowId, input: bool) -> io::Result<()> {
        let (window, _) = self.state.overlay(id)?;
        self.state.set_input(window.wl_surface(), input)?;
        window.wl_surface().commit();
        Ok(())
    }

    /// Starts the compositor's interactive move of overlay `id` (`xdg_toplevel.move`) for the
    /// latest press, as dragging a title bar does.
    pub fn move_overlay(&mut self, id: WindowId) -> io::Result<()> {
        let (window, _) = self.state.overlay(id)?;
        let seat = self
            .state
            .seat
            .seats()
            .next()
            .ok_or_else(|| io::Error::other("no seat"))?;
        window.move_(&seat, self.state.input_serial);
        if crate::run::verbose() {
            eprintln!("I/droiduin: window {id}: overlay move started");
        }
        Ok(())
    }
}

impl State {
    /// Overlay `id`'s toplevel and its size.
    fn overlay(&self, id: WindowId) -> io::Result<(Toplevel, WindowSize)> {
        match self.win(id) {
            Some(w) if w.overlay => match &w.shell {
                Shell::Toplevel(window) => Ok((window.clone(), w.size)),
                _ => Err(io::Error::other("not a toplevel")),
            },
            _ => Err(io::Error::other("no such overlay")),
        }
    }

    pub(super) fn set_input(
        &self,
        surface: &wayland_client::protocol::wl_surface::WlSurface,
        input: bool,
    ) -> io::Result<()> {
        if input {
            surface.set_input_region(None);
        } else {
            let region = Region::new(&self.compositor).map_err(io::Error::other)?;
            surface.set_input_region(Some(region.wl_region()));
        }
        Ok(())
    }

    /// A configure of overlay `id`: the compositor's size if it names one, else the window's
    /// own. `guess`: the scale to assume while the surface's is unknown.
    pub(super) fn configure_overlay(
        &mut self,
        id: WindowId,
        configure: &WindowConfigure,
        guess: Option<u32>,
    ) {
        let Some(w) = self.win_mut(id) else {
            return;
        };
        let s = w.size;
        let current = (s.width_logical, s.height_logical);
        let mut logical = (
            configure.new_size.0.map_or(current.0, |v| v.get()),
            configure.new_size.1.map_or(current.1, |v| v.get()),
        );
        let mut ended = false;
        if let Some(r) = w.overlay_resize.as_mut() {
            (logical, ended) = r.answer(logical, current, configure.is_resizing());
        }
        w.configured = true;
        w.activated = configure.is_activated();
        w.maximized = configure.is_maximized();
        w.floating = !(configure.is_maximized()
            || configure.is_fullscreen()
            || configure.is_tiled_left()
            || configure.is_tiled_right()
            || configure.is_tiled_top()
            || configure.is_tiled_bottom());
        self.resize(id, logical, guess.unwrap_or(s.host_scale_120));
        if ended {
            self.end_overlay_resize(id);
        }
    }

    /// The resize edge of overlay `id` at `pos` (surface-local, logical), if any: only a
    /// floating overlay resizes.
    pub(super) fn overlay_edge(&self, id: WindowId, pos: (f64, f64)) -> Option<ResizeEdge> {
        let w = self.win(id).filter(|w| w.overlay && w.floating)?;
        edge_at(pos, (w.size.width_logical, w.size.height_logical))
    }

    /// The user pressed overlay `id`'s edge (for the compositor's resize that follows): lets
    /// the compositor change its size, keeping its shape. Nothing for other windows.
    pub(super) fn begin_overlay_resize(&mut self, id: WindowId) {
        let min_dp = dp_to_logical(MIN_DP, self.factor);
        let Some(w) = self.win_mut(id).filter(|w| w.overlay) else {
            return;
        };
        let size = (w.size.width_logical.max(1), w.size.height_logical.max(1));
        let ratio = Ratio {
            w: size.0,
            h: size.1,
        };
        let min = min_dp.min(size.0).min(size.1);
        w.overlay_resize = Some(Resize {
            ratio,
            min,
            active: false,
        });
        if let Shell::Toplevel(window) = &w.shell {
            window.set_min_size(Some(Logical::Ratio(ratio).hints(min).0));
            window.set_max_size(None);
            window.wl_surface().commit();
        }
        if crate::run::verbose() {
            eprintln!("I/droiduin: window {id}: overlay resize started");
        }
    }

    /// A button release on overlay `id`: a resize the compositor never started ends.
    pub(super) fn overlay_released(&mut self, id: WindowId) {
        if self
            .win(id)
            .and_then(|w| w.overlay_resize)
            .is_some_and(|r| !r.active)
        {
            self.end_overlay_resize(id);
        }
    }

    /// The user's resize of overlay `id` ended: its size is fixed again where it is.
    fn end_overlay_resize(&mut self, id: WindowId) {
        let Some(w) = self.win_mut(id) else {
            return;
        };
        w.overlay_resize = None;
        let s = w.size;
        if let Shell::Toplevel(window) = &w.shell {
            fix_size(window, (s.width_logical, s.height_logical));
            window.wl_surface().commit();
        }
        if crate::run::verbose() {
            eprintln!(
                "I/droiduin: window {id}: overlay resized to {}x{} px",
                s.width_px, s.height_px
            );
        }
    }

    /// Overlay `id` now has the compositor scale `host_scale_120`: it keeps its px size, so
    /// its logical size changes.
    pub(super) fn rescale_overlay(&mut self, id: WindowId, host_scale_120: u32) {
        let scale_120 = buffer_scale_120(host_scale_120, self.scaling());
        let Some(w) = self.win(id) else {
            return;
        };
        let logical = (
            px_to_logical(w.size.width_px, scale_120),
            px_to_logical(w.size.height_px, scale_120),
        );
        if let Shell::Toplevel(window) = &w.shell
            && w.overlay_resize.is_none()
        {
            fix_size(window, logical);
        }
        self.resize(id, logical, host_scale_120);
    }
}

/// Makes `logical` both the minimum and the maximum size of toplevel `window`.
fn fix_size(window: &Toplevel, logical: (u32, u32)) {
    window.set_min_size(Some(logical));
    window.set_max_size(Some(logical));
}

/// The resize edge at `pos` in an overlay of `size` (logical): in the [`EDGE`] band inside its
/// sides, a corner within [`CORNER`] of one.
fn edge_at((x, y): (f64, f64), (w, h): (u32, u32)) -> Option<ResizeEdge> {
    let (w, h) = (f64::from(w), f64::from(h));
    let quarter = w.min(h) / 4.0;
    let (band, corner) = (EDGE.min(quarter), CORNER.min(quarter));
    let (left, right) = (x < band, x >= w - band);
    let (top, bottom) = (y < band, y >= h - band);
    if !(left || right || top || bottom) {
        return None;
    }
    let (near_left, near_right) = (x < corner, x >= w - corner);
    let (near_top, near_bottom) = (y < corner, y >= h - corner);
    Some(match () {
        _ if near_top && near_left => ResizeEdge::TopLeft,
        _ if near_top && near_right => ResizeEdge::TopRight,
        _ if near_bottom && near_left => ResizeEdge::BottomLeft,
        _ if near_bottom && near_right => ResizeEdge::BottomRight,
        _ if top => ResizeEdge::Top,
        _ if bottom => ResizeEdge::Bottom,
        _ if left => ResizeEdge::Left,
        _ => ResizeEdge::Right,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn edges_are_a_band_inside_the_sides_with_corners() {
        let size = (400, 225);
        assert_eq!(edge_at((200.0, 100.0), size), None);
        assert_eq!(edge_at((200.0, 9.0), size), None);
        assert_eq!(edge_at((200.0, 3.0), size), Some(ResizeEdge::Top));
        assert_eq!(edge_at((200.0, 220.0), size), Some(ResizeEdge::Bottom));
        assert_eq!(edge_at((2.0, 100.0), size), Some(ResizeEdge::Left));
        assert_eq!(edge_at((399.0, 100.0), size), Some(ResizeEdge::Right));
        assert_eq!(edge_at((12.0, 2.0), size), Some(ResizeEdge::TopLeft));
        assert_eq!(edge_at((398.0, 14.0), size), Some(ResizeEdge::TopRight));
        assert_eq!(edge_at((1.0, 215.0), size), Some(ResizeEdge::BottomLeft));
        assert_eq!(edge_at((390.0, 224.0), size), Some(ResizeEdge::BottomRight));
    }

    #[test]
    fn a_resize_keeps_the_shape_and_ends_when_resizing_stops() {
        let mut r = Resize {
            ratio: Ratio { w: 200, h: 120 },
            min: 48,
            active: false,
        };
        // Before the compositor starts it (the press's own configure, if any).
        assert_eq!(r.answer((200, 120), (200, 120), false), ((200, 120), false));
        // Dragging the right edge: the height follows.
        assert_eq!(r.answer((400, 120), (200, 120), true), ((400, 240), false));
        // Dragging the bottom edge: the width follows.
        assert_eq!(r.answer((400, 300), (400, 240), true), ((500, 300), false));
        // Too small: the shape's smallest size.
        assert_eq!(r.answer((30, 300), (500, 300), true), ((80, 48), false));
        // The last configure, without the resizing state, ends it.
        assert_eq!(r.answer((80, 48), (80, 48), false), ((80, 48), true));
    }

    #[test]
    fn small_overlays_keep_most_of_their_content() {
        // 24 px tall: the band is 6 px, the corners too.
        let size = (40, 24);
        assert_eq!(edge_at((20.0, 7.0), size), None);
        assert_eq!(edge_at((20.0, 5.0), size), Some(ResizeEdge::Top));
        assert_eq!(edge_at((7.0, 12.0), size), None);
    }
}
