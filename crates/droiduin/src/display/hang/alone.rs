//! The "not responding" prompt in a toplevel of its own, for a window the user closed and
//! that is hidden while its app tears down (see the parent module): made, configured and
//! drawn on the watchdog's queue, the card centered in [`prompt::ALONE_SIZE`] or in the size
//! the compositor gives it. It asks for focus with an xdg-activation token
//! ([`Watch::activate_alone`]). Closing it is Wait.

use smithay_client_toolkit::reexports::protocols::{
    wp::viewporter::client::wp_viewport::WpViewport,
    xdg::{
        activation::v1::client::xdg_activation_token_v1::{self, XdgActivationTokenV1},
        shell::client::{
            xdg_surface::{self, XdgSurface},
            xdg_toplevel::{self, XdgToplevel},
            xdg_wm_base::{self, XdgWmBase},
        },
    },
};
use wayland_client::{Connection, Dispatch, Proxy, QueueHandle, protocol::wl_surface::WlSurface};

use super::{Prompts, Shown, Watch, log_shown, wait};
use crate::display::{
    WindowId,
    caption::prompt::{self, Reason},
    metrics::SCALE_DENOM,
};

/// The prompt in a toplevel of its own.
pub(super) struct Alone {
    pub(super) surface: WlSurface,
    pub(super) xdg: XdgSurface,
    pub(super) toplevel: XdgToplevel,
    pub(super) viewport: Option<WpViewport>,
    /// Its size, logical: [`prompt::ALONE_SIZE`], or the size a compositor that sizes its
    /// windows itself (maximizes, tiles) gave it, the card centered in it.
    pub(super) size: (i32, i32),
    /// The size its buffer was drawn for.
    pub(super) drawn: Option<(i32, i32)>,
}

impl Alone {
    pub(super) fn destroy(self) {
        if let Some(v) = self.viewport {
            v.destroy();
        }
        self.toplevel.destroy();
        self.xdg.destroy();
        self.surface.destroy();
    }
}

impl Watch {
    /// Opens the prompt for hidden `window` in a toplevel of its own; it is drawn once the
    /// compositor configures it ([`Self::draw_alone`]).
    pub(super) fn open_alone(&self, p: &mut Prompts, window: WindowId, reason: Reason) {
        let Some(wm_base) = &self.wm_base else {
            return;
        };
        let surface = self.compositor.create_surface(&self.qh, ());
        let xdg = wm_base.get_xdg_surface(&surface, &self.qh, ());
        let toplevel = xdg.get_toplevel(&self.qh, ());
        let (title, _) = prompt::text(&p.label, reason);
        toplevel.set_title(title);
        if !p.app_id.is_empty() {
            toplevel.set_app_id(p.app_id.clone());
        }
        // A fixed size: a dialog, which tiling compositors float and cage centers.
        let (w, h) = prompt::ALONE_SIZE;
        toplevel.set_min_size(w, h);
        toplevel.set_max_size(w, h);
        let viewport = self
            .viewporter
            .as_ref()
            .map(|v| v.get_viewport(&surface, &self.qh, ()));
        surface.commit();
        self.activate_alone(&p.app_id);
        log_shown(window, reason);
        let old = p.shown.replace(Shown {
            window,
            reason,
            drawn: (0, [0; 4]),
            buffer: None,
            alone: Some(Alone {
                surface,
                xdg,
                toplevel,
                viewport,
                size: (w, h),
                drawn: None,
            }),
        });
        if let Some(s) = old {
            s.destroy(&p.windows);
        }
    }

    /// Asks for an activation token for the prompt's own toplevel, for the last button press
    /// (the Close click, mostly): the compositor sends it, and [`XdgActivationTokenV1`]'s
    /// `done` spends it on the prompt. Without xdg-activation, nothing happens.
    fn activate_alone(&self, app_id: &str) {
        let Some(activation) = &self.activation else {
            return;
        };
        let token = activation.get_activation_token(&self.qh, ());
        if let Some((serial, surface)) = &self.press {
            token.set_serial(*serial, &self.seat);
            token.set_surface(surface);
        }
        if !app_id.is_empty() {
            token.set_app_id(app_id.to_owned());
        }
        token.commit();
    }

    /// Draws the prompt into its own toplevel (configured, or configured again), at the
    /// scale of the window it is for.
    pub(super) fn draw_alone(&self, p: &mut Prompts) {
        let Some(s) = &p.shown else {
            return;
        };
        let Some(a) = &s.alone else {
            return;
        };
        if a.drawn == Some(a.size) {
            return;
        }
        let scale_120 = p
            .windows
            .iter()
            .find(|e| e.id == s.window)
            .map_or(SCALE_DENOM, |e| e.scale_120);
        let (w, h) = a.size;
        let raster_scale = match a.viewport {
            Some(_) => scale_120 as f32 / SCALE_DENOM as f32,
            None => (scale_120 / SCALE_DENOM).max(1) as f32,
        };
        let dark =
            crate::live_settings::with(|s| s.effective.night_mode == settings::NightMode::Dark)
                .unwrap_or(false);
        let Some((pixels, pw, ph)) = prompt::rasterize(
            &p.label,
            s.reason,
            dark,
            (w as f32, h as f32),
            raster_scale,
            false,
        ) else {
            return;
        };
        let buffer = match self.buffer(&pixels, pw, ph) {
            Ok(b) => b,
            Err(e) => {
                eprintln!("W/droiduin: not-responding prompt not shown: {e}");
                return;
            }
        };
        a.surface.attach(Some(&buffer), 0, 0);
        if a.surface.version() >= 4 {
            a.surface.damage_buffer(0, 0, pw, ph);
        } else {
            a.surface.damage(0, 0, i32::MAX, i32::MAX);
        }
        match &a.viewport {
            Some(v) => v.set_destination(w, h),
            None => a.surface.set_buffer_scale(raster_scale as i32),
        }
        a.surface.commit();
        let Some(s) = p.shown.as_mut() else {
            return;
        };
        if let Some(a) = &mut s.alone {
            a.drawn = Some((w, h));
        }
        if let Some(b) = s.buffer.replace(buffer) {
            b.destroy();
        }
    }
}

impl Dispatch<XdgWmBase, ()> for Watch {
    fn event(
        _: &mut Self,
        wm_base: &XdgWmBase,
        event: xdg_wm_base::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_wm_base::Event::Ping { serial } = event {
            wm_base.pong(serial);
        }
    }
}

impl Dispatch<XdgActivationTokenV1, ()> for Watch {
    fn event(
        state: &mut Self,
        token: &XdgActivationTokenV1,
        event: xdg_activation_token_v1::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        let xdg_activation_token_v1::Event::Done { token: value } = event else {
            return;
        };
        token.destroy();
        let p = state.shared.lock();
        // Spent on the prompt's toplevel still shown (a later one has a token of its own).
        if let (Some(activation), Some(a)) = (
            &state.activation,
            p.shown.as_ref().and_then(|s| s.alone.as_ref()),
        ) {
            activation.activate(value, &a.surface);
            eprintln!("I/droiduin: not-responding prompt: focus asked for (xdg-activation)");
        }
    }
}

impl Dispatch<XdgSurface, ()> for Watch {
    fn event(
        state: &mut Self,
        xdg: &XdgSurface,
        event: xdg_surface::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_surface::Event::Configure { serial } = event {
            xdg.ack_configure(serial);
            let mut p = state.shared.lock();
            if p.shown
                .as_ref()
                .and_then(|s| s.alone.as_ref())
                .is_some_and(|a| a.xdg == *xdg)
            {
                state.draw_alone(&mut p);
            }
        }
    }
}

impl Dispatch<XdgToplevel, ()> for Watch {
    fn event(
        state: &mut Self,
        toplevel: &XdgToplevel,
        event: xdg_toplevel::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        let mut p = state.shared.lock();
        let Some(s) = &mut p.shown else {
            return;
        };
        let Some(a) = s.alone.as_mut().filter(|a| a.toplevel == *toplevel) else {
            return;
        };
        match event {
            // Lands with the configure that follows.
            xdg_toplevel::Event::Configure { width, height, .. } => {
                a.size = if width > 0 && height > 0 {
                    (width, height)
                } else {
                    prompt::ALONE_SIZE
                };
            }
            // Closing the prompt's own window is Wait.
            xdg_toplevel::Event::Close => {
                let (window, reason) = (s.window, s.reason);
                wait(&mut p, window, reason);
            }
            _ => {}
        }
    }
}
