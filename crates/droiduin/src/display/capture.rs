//! Pointer capture (Android `View.requestPointerCapture`): the pointer locked in place on a
//! window (`zwp_locked_pointer_v1`) with its raw motion read from `zwp_relative_pointer_v1`.
//!
//! As Android's input dispatcher grants it, capture is the focused window's and asynchronous:
//! a request makes a oneshot lock, and the window hears it has capture
//! ([`Event::PointerCapture`]) when the compositor activates the lock (the pointer on the
//! window). The compositor ends a oneshot lock for good when the window loses focus, as
//! Android drops capture then; losing keyboard focus also ends it here. The app has to ask
//! again either way. Without both protocols (or a pointer) the request is refused: the
//! window never hears it has capture.
//!
//! While locked, the cursor is hidden (`cursor`), relative motion is sent unaccelerated
//! (`dx_unaccel`, the device's own counts, as Android's captured events carry), and
//! buttons and scroll go to the window whatever is under the pointer (`input`).
//! Ctrl+Shift+Esc releases capture ([`is_release_key`]): nothing of the app's or the
//! common desktops' (GNOME takes Super+Esc for its shortcut-inhibit escape, KDE Ctrl+Esc and
//! Ctrl+Alt+Esc) uses it, and Esc alone still reaches the app.
//!
//! Spec: pointer-constraints-unstable-v1, relative-pointer-unstable-v1; AOSP
//! `services/inputflinger/docs/pointer_capture.md`.

use smithay_client_toolkit::{
    reexports::protocols::wp::{
        pointer_constraints::zv1::client::{
            zwp_confined_pointer_v1::ZwpConfinedPointerV1,
            zwp_locked_pointer_v1::ZwpLockedPointerV1, zwp_pointer_constraints_v1::Lifetime,
        },
        relative_pointer::zv1::client::zwp_relative_pointer_v1::ZwpRelativePointerV1,
    },
    seat::{
        keyboard::Modifiers,
        pointer_constraints::{PointerConstraintsHandler, PointerConstraintsState},
        relative_pointer::{RelativeMotionEvent, RelativePointerHandler, RelativePointerState},
    },
};
use wayland_client::{
    Connection, QueueHandle,
    globals::GlobalList,
    protocol::{wl_pointer::WlPointer, wl_surface::WlSurface},
};

use super::{Display, Event, PointerKind, State, WindowId};

/// `KEY_ESC` (evdev).
pub(super) const KEY_ESC: u32 = 1;

/// Whether a key is the release shortcut's Esc (module comment).
pub(super) fn is_release_key(code: u32, m: &Modifiers) -> bool {
    code == KEY_ESC && m.ctrl && m.shift && !m.alt && !m.logo
}

pub(super) struct Capture {
    constraints: PointerConstraintsState,
    relative: RelativePointerState,
    held: Option<Held>,
    /// The release shortcut's Esc went down: its release is not the app's either.
    pub(super) swallow_esc: bool,
}

/// A window's capture request, from the request until it ends.
struct Held {
    window: WindowId,
    lock: ZwpLockedPointerV1,
    relative: ZwpRelativePointerV1,
    /// The compositor activated the lock: the window has capture.
    locked: bool,
}

impl Capture {
    pub(super) fn bind(globals: &GlobalList, qh: &QueueHandle<State>) -> Capture {
        Capture {
            constraints: PointerConstraintsState::bind(globals, qh),
            relative: RelativePointerState::bind(globals, qh),
            held: None,
            swallow_esc: false,
        }
    }

    /// The window with capture, if one.
    pub(super) fn captured(&self) -> Option<WindowId> {
        self.held.as_ref().filter(|h| h.locked).map(|h| h.window)
    }
}

impl Display {
    /// Asks for pointer capture for `window`, or (`on` false) releases its capture. False:
    /// refused (no pointer constraints or relative pointer, no pointer, no such window).
    pub fn set_pointer_capture(&mut self, window: WindowId, on: bool) -> bool {
        let s = &mut self.state;
        if !on {
            s.release_capture(&self.conn, Some(window));
            return true;
        }
        if s.capture.held.as_ref().is_some_and(|h| h.window == window) {
            return true;
        }
        s.release_capture(&self.conn, None);
        let qh = self.queue.handle();
        let (Some(pointer), Some(surface)) = (
            s.pointer.as_ref().map(|p| p.pointer().clone()),
            s.win(window).map(|w| w.shell.wl_surface().clone()),
        ) else {
            return false;
        };
        let c = &mut s.capture;
        let Ok(relative) = c.relative.get_relative_pointer(&pointer, &qh) else {
            return false;
        };
        let Ok(lock) = c
            .constraints
            .lock_pointer(&surface, &pointer, None, Lifetime::Oneshot, &qh)
        else {
            relative.destroy();
            return false;
        };
        c.held = Some(Held {
            window,
            lock,
            relative,
            locked: false,
        });
        true
    }
}

impl State {
    /// Ends the capture request (only `window`'s, if given); a window that had capture hears
    /// it lost it.
    pub(super) fn release_capture(&mut self, conn: &Connection, window: Option<WindowId>) {
        let Some(h) = self
            .capture
            .held
            .take_if(|h| window.is_none_or(|w| w == h.window))
        else {
            return;
        };
        h.lock.destroy();
        h.relative.destroy();
        if h.locked {
            self.events.push_back(Event::PointerCapture {
                window: h.window,
                captured: false,
            });
            self.apply_cursor(conn);
        }
    }
}

impl PointerConstraintsHandler for State {
    fn confined(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &ZwpConfinedPointerV1,
        _: &WlSurface,
        _: &WlPointer,
    ) {
    }

    fn unconfined(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &ZwpConfinedPointerV1,
        _: &WlSurface,
        _: &WlPointer,
    ) {
    }

    fn locked(
        &mut self,
        conn: &Connection,
        _: &QueueHandle<Self>,
        lock: &ZwpLockedPointerV1,
        _: &WlSurface,
        _: &WlPointer,
    ) {
        let Some(h) = self.capture.held.as_mut().filter(|h| &h.lock == lock) else {
            return;
        };
        h.locked = true;
        let window = h.window;
        if crate::run::verbose() {
            eprintln!("I/droiduin: window {window}: pointer locked");
        }
        self.events.push_back(Event::PointerCapture {
            window,
            captured: true,
        });
        self.apply_cursor(conn);
    }

    /// A oneshot lock that ends is dead: the request ends with it.
    fn unlocked(
        &mut self,
        conn: &Connection,
        _: &QueueHandle<Self>,
        lock: &ZwpLockedPointerV1,
        _: &WlSurface,
        _: &WlPointer,
    ) {
        if let Some(window) = self
            .capture
            .held
            .as_ref()
            .filter(|h| &h.lock == lock)
            .map(|h| h.window)
        {
            self.release_capture(conn, Some(window));
        }
    }
}

impl RelativePointerHandler for State {
    fn relative_pointer_motion(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &ZwpRelativePointerV1,
        _: &WlPointer,
        e: RelativeMotionEvent,
    ) {
        let Some(window) = self.capture.captured() else {
            return;
        };
        // The µs time is on the same clock as `wl_pointer`'s ms times.
        let time_ms = super::input::uptime_ms((e.utime / 1000) as u32);
        self.events.push_back(Event::Pointer {
            window,
            x: e.delta_unaccel.0 as f32,
            y: e.delta_unaccel.1 as f32,
            kind: PointerKind::Relative,
            modifiers: self.modifiers,
            time_ms,
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_ctrl_shift_esc_releases() {
        let m = |ctrl, shift, alt, logo| Modifiers {
            ctrl,
            shift,
            alt,
            logo,
            ..Modifiers::default()
        };
        assert!(is_release_key(KEY_ESC, &m(true, true, false, false)));
        assert!(!is_release_key(KEY_ESC, &m(false, false, false, false)));
        assert!(!is_release_key(KEY_ESC, &m(true, false, false, false)));
        assert!(!is_release_key(KEY_ESC, &m(true, true, true, false)));
        assert!(!is_release_key(KEY_ESC, &m(true, true, false, true)));
        assert!(!is_release_key(2, &m(true, true, false, false)));
    }
}
