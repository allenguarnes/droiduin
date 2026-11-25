//! Focus requests through xdg-activation-v1: a window asks the compositor for focus with a
//! token, either one the launcher handed over (`XDG_ACTIVATION_TOKEN`, used once for the first
//! window as soon as it is mapped) or one requested for the latest input serial (an app
//! starting an Activity, or a notification action, while another window has focus).
//! Compositors may refuse tokens without a recent serial; nothing tells the client.
//!
//! Spec: staging/xdg-activation/xdg-activation-v1.xml.

use smithay_client_toolkit::activation::{ActivationHandler, RequestData};

use super::{Display, State, WindowId};

impl Display {
    /// Asks for focus for `id` unless it has it, with a token for the latest input press.
    /// Without xdg-activation, or before any input, nothing happens.
    pub fn activate(&mut self, id: WindowId) {
        let qh = self.queue.handle();
        let s = &self.state;
        let (Some(activation), Some(w)) = (&s.activation, s.win(id)) else {
            return;
        };
        if w.activated || s.input_serial == 0 {
            return;
        }
        // The serial belongs to the surface that had keyboard focus when it was sent.
        let surface = s
            .key_focus
            .and_then(|f| s.win(f))
            .map(|f| f.shell.wl_surface().clone());
        let seat = s.seat.seats().next();
        activation.request_token(
            &qh,
            RequestData {
                app_id: None,
                seat_and_serial: seat.map(|seat| (seat, s.input_serial)),
                surface,
                udata: id,
            },
        );
        if crate::run::verbose() {
            eprintln!("I/droiduin: window {id}: activation requested");
        }
    }
}

impl Display {
    /// Asks for focus for `id` with `token`, a token another client handed over (a later
    /// launch of the app, or the notification server's `ActivationToken`).
    pub fn activate_with(&mut self, id: WindowId, token: String) {
        let s = &self.state;
        if let (Some(activation), Some(w)) = (&s.activation, s.win(id)) {
            activation.activate::<State>(w.shell.wl_surface(), token);
            if crate::run::verbose() {
                eprintln!("I/droiduin: window {id}: activated with a handed-over token");
            }
        }
    }
}

impl State {
    /// Spends the launcher's token on `id` once it is mapped (its first frame callback).
    pub(super) fn activate_at_startup(&mut self, id: WindowId) {
        if self.startup_token.is_none() {
            return;
        }
        if self.activation.is_none() {
            self.startup_token = None;
            eprintln!("W/droiduin: no xdg_activation_v1; the launcher's token is unused");
            return;
        }
        let Some(w) = self.win(id) else {
            return;
        };
        let surface = w.shell.wl_surface().clone();
        if let (Some(token), Some(activation)) = (self.startup_token.take(), &self.activation) {
            activation.activate::<State>(&surface, token);
            if crate::run::verbose() {
                eprintln!("I/droiduin: window {id}: activated with the launcher's token");
            }
        }
    }
}

impl ActivationHandler for State {
    type RequestUdata = WindowId;

    fn new_token(&mut self, token: String, data: &RequestData<WindowId>) {
        if let (Some(activation), Some(w)) = (&self.activation, self.win(data.udata)) {
            activation.activate::<State>(w.shell.wl_surface(), token);
        }
    }
}
