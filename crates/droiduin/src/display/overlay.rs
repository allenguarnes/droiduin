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
//! Spec: xdg-shell (`xdg_toplevel.set_min_size`, `set_max_size`, `move`), wayland.xml
//! (`wl_surface.set_input_region`).

use std::io;

use smithay_client_toolkit::{
    compositor::Region,
    shell::{
        WaylandSurface,
        xdg::window::{Window, WindowConfigure, WindowDecorations},
    },
};

use super::{Display, State, WindowId, metrics::px_to_logical, window::Shell};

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
        let scale_120 = self.state.scale_guess();
        let (surface, fractional_scale, viewport) = self.state.new_surface(&qh);
        let window = self
            .state
            .xdg
            .create_window(surface, WindowDecorations::None, &qh);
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
            scale_120,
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
        let (window, scale_120) = self.state.overlay(id)?;
        let logical = (
            px_to_logical(width, scale_120),
            px_to_logical(height, scale_120),
        );
        fix_size(&window, logical);
        window.wl_surface().commit();
        self.state.resize(id, logical, scale_120);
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
    /// Overlay `id`'s toplevel and its scale.
    fn overlay(&self, id: WindowId) -> io::Result<(Window, u32)> {
        match self.win(id) {
            Some(w) if w.overlay => match &w.shell {
                Shell::Toplevel(window) => Ok((window.clone(), w.size.scale_120)),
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
        let logical = (
            configure.new_size.0.map_or(s.width_logical, |v| v.get()),
            configure.new_size.1.map_or(s.height_logical, |v| v.get()),
        );
        w.configured = true;
        w.activated = configure.is_activated();
        w.maximized = configure.is_maximized();
        w.floating = !(configure.is_maximized()
            || configure.is_fullscreen()
            || configure.is_tiled_left()
            || configure.is_tiled_right()
            || configure.is_tiled_top()
            || configure.is_tiled_bottom());
        self.resize(id, logical, guess.unwrap_or(s.scale_120));
    }

    /// Overlay `id` now has scale `scale_120`: it keeps its px size, so its logical size
    /// changes.
    pub(super) fn rescale_overlay(&mut self, id: WindowId, scale_120: u32) {
        let Some(w) = self.win(id) else {
            return;
        };
        let logical = (
            px_to_logical(w.size.width_px, scale_120),
            px_to_logical(w.size.height_px, scale_120),
        );
        if let Shell::Toplevel(window) = &w.shell {
            fix_size(window, logical);
        }
        self.resize(id, logical, scale_120);
    }
}

/// Makes `logical` both the minimum and the maximum size of toplevel `window`.
fn fix_size(window: &Window, logical: (u32, u32)) {
    window.set_min_size(Some(logical));
    window.set_max_size(Some(logical));
}
