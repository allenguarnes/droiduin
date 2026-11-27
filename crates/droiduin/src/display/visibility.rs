//! Whether a toplevel can be seen, Android's window visibility: hidden while the compositor
//! has suspended it (`xdg_toplevel` state `suspended`, xdg-shell v6: minimized, on another
//! workspace, fully covered or the screen off, as the compositor decides), or while its
//! surface is on no output after it entered one (an output turned off or unplugged).
//!
//! Hidden windows get no frame callbacks, so the window's own frames stop by themselves (the
//! frame clock waits for them). A change is reported as [`Event::Visibility`] (the framework
//! stops the window's Activities, as Android does for an app in the background, unless the app
//! plays media: `crate::playback`), and the window's SurfaceView producers wait for frame
//! callbacks with a long timeout instead of ticking at the display rate
//! ([`Subsurface::set_hidden`]); TextureView producers slow down while every toplevel is hidden
//! ([`Subsurface::set_app_hidden`]). Stream producers (video decoders) never wait, so media
//! kept playing in a hidden window keeps its pace.
//!
//! Spec: xdg-shell (`xdg_toplevel.state.suspended`), wayland.xml (`wl_surface.enter`/`leave`).

use std::sync::{Arc, Weak};

use smithay_client_toolkit::compositor::SurfaceData;
use wayland_client::Proxy;

use super::{Event, State, Subsurface, WindowId, window::Shell};

impl State {
    /// Recomputes toplevel `id`'s visibility and reports a change.
    pub(super) fn update_visibility(&mut self, id: WindowId) {
        let Some(w) = self.win(id) else {
            return;
        };
        if !matches!(w.shell, Shell::Toplevel(_)) {
            return;
        }
        // An output's global may go away without a leave for the surfaces on it.
        let on_output = w
            .shell
            .wl_surface()
            .data::<SurfaceData<()>>()
            .is_some_and(|d| d.outputs().any(|o| self.output.info(&o).is_some()));
        let Some(w) = self.win_mut(id) else {
            return;
        };
        w.entered |= on_output;
        let hidden = w.suspended || (w.entered && !on_output);
        if hidden == w.hidden {
            return;
        }
        w.hidden = hidden;
        w.subsurfaces.retain(|s| match s.upgrade() {
            Some(s) => {
                s.set_hidden(hidden);
                true
            }
            None => false,
        });
        if crate::run::verbose() {
            let why = if w.suspended {
                "suspended"
            } else {
                "on no output"
            };
            match hidden {
                true => eprintln!("I/droiduin: window {id}: hidden ({why})"),
                false => eprintln!("I/droiduin: window {id}: visible"),
            }
        }
        let all_hidden = self
            .windows
            .iter()
            .flatten()
            .all(|w| w.hidden || !matches!(w.shell, Shell::Toplevel(_)));
        Subsurface::set_app_hidden(all_hidden);
        self.events.push_back(Event::Visibility {
            window: id,
            visible: !hidden,
        });
    }

    /// A new SurfaceView surface of window `id` (or of a dialog in it): it follows the
    /// visibility of the window it shows in.
    pub(super) fn track_subsurface(&mut self, id: WindowId, sub: &Arc<Subsurface>) {
        let root = self.surface_root(id).map_or(id, |(root, _)| root);
        if let Some(w) = self.win_mut(root) {
            sub.set_hidden(w.hidden);
            w.subsurfaces.push(Arc::downgrade(sub));
        }
    }
}

/// Weak handles to a window's SurfaceView surfaces.
pub(super) type Subsurfaces = Vec<Weak<Subsurface>>;
