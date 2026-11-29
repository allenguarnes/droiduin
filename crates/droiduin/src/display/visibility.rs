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
//! Visibility is settled once per dispatch batch ([`State::settle_visibility`]), not per
//! event: a window dragged to another monitor gets `wl_surface.leave` for the old output and
//! `enter` for the new one together (in either order), and must not be "on no output" in
//! between. On Android a window moved to another display keeps its activity started.
//!
//! Spec: xdg-shell (`xdg_toplevel.state.suspended`), wayland.xml (`wl_surface.enter`/`leave`).

use std::sync::{Arc, Weak};

use smithay_client_toolkit::compositor::SurfaceData;
use wayland_client::Proxy;

use super::{Event, State, Subsurface, WindowId, window::Shell};

/// A toplevel's visibility inputs and the state last reported.
#[derive(Default)]
pub(super) struct Visibility {
    /// The `suspended` state of the last configure.
    pub(super) suspended: bool,
    /// The surface entered an output at some point.
    entered: bool,
    /// Last reported hidden.
    pub(super) hidden: bool,
    /// An input changed since the last settle.
    stale: bool,
}

impl Visibility {
    /// Notes that an input changed: settled at the end of the dispatch batch.
    pub(super) fn touch(&mut self) {
        self.stale = true;
    }

    /// Recomputes from whether the surface is on an output now: the new hidden state, if it
    /// changed.
    fn settle(&mut self, on_output: bool) -> Option<bool> {
        if !std::mem::take(&mut self.stale) {
            return None;
        }
        self.entered |= on_output;
        let hidden = self.suspended || (self.entered && !on_output);
        (hidden != self.hidden).then(|| {
            self.hidden = hidden;
            hidden
        })
    }
}

impl State {
    /// Notes that toplevel `id`'s visibility may have changed (see [`Visibility::touch`]).
    pub(super) fn touch_visibility(&mut self, id: WindowId) {
        if let Some(w) = self.win_mut(id) {
            w.visibility.touch();
        }
    }

    /// Recomputes the visibility of toplevels whose inputs changed in this dispatch batch and
    /// reports changes.
    pub(super) fn settle_visibility(&mut self) {
        for id in 0..self.windows.len() as WindowId {
            self.settle_window(id);
        }
    }

    fn settle_window(&mut self, id: WindowId) {
        let Some(w) = self.win(id) else {
            return;
        };
        if !w.visibility.stale || !matches!(w.shell, Shell::Toplevel(_)) {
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
        let Some(hidden) = w.visibility.settle(on_output) else {
            return;
        };
        w.subsurfaces.retain(|s| match s.upgrade() {
            Some(s) => {
                s.set_hidden(hidden);
                true
            }
            None => false,
        });
        if crate::run::verbose() {
            let why = if w.visibility.suspended {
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
            .all(|w| w.visibility.hidden || !matches!(w.shell, Shell::Toplevel(_)));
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
            sub.set_hidden(w.visibility.hidden);
            w.subsurfaces.push(Arc::downgrade(sub));
        }
    }
}

/// Weak handles to a window's SurfaceView surfaces.
pub(super) type Subsurfaces = Vec<Weak<Subsurface>>;

#[cfg(test)]
mod tests {
    use super::Visibility;

    /// A window on its first output, settled visible.
    fn shown() -> Visibility {
        let mut v = Visibility::default();
        v.touch();
        assert_eq!(v.settle(true), None);
        v
    }

    #[test]
    fn leave_and_enter_in_one_batch_keep_it_visible() {
        // Either order: by the end of the batch the surface is on the new output.
        let mut v = shown();
        v.touch(); // leave
        v.touch(); // enter
        assert_eq!(v.settle(true), None);
        assert!(!v.hidden);
    }

    #[test]
    fn staying_on_no_output_hides() {
        let mut v = shown();
        v.touch(); // leave, or the output's global removed
        assert_eq!(v.settle(false), Some(true));
        v.touch(); // enter
        assert_eq!(v.settle(true), Some(false));
    }

    #[test]
    fn no_output_before_the_first_enter_is_visible() {
        let mut v = Visibility::default();
        v.touch();
        assert_eq!(v.settle(false), None);
    }

    #[test]
    fn suspended_hides_and_untouched_windows_stay() {
        let mut v = shown();
        v.suspended = true;
        assert_eq!(v.settle(true), None, "not touched: not recomputed");
        v.touch();
        assert_eq!(v.settle(true), Some(true));
    }
}
