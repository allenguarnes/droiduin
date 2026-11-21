//! Events the display layer hands to its caller (later: the Java framework over JNI).
//!
//! Coordinates are buffer pixels (Android `px`). Times are the compositor's millisecond
//! timestamps (`CLOCK_MONOTONIC`-based on common compositors, base unspecified by the protocol).
//! Raw values (evdev button and key codes, keysyms) are kept for the later mapping to Android
//! `MotionEvent` / `KeyEvent` codes.

pub use smithay_client_toolkit::seat::keyboard::Modifiers;

use super::metrics::WindowSize;

/// Index of a window in its `Display`.
pub type WindowId = u32;

#[derive(Debug)]
#[expect(
    dead_code,
    reason = "fields are read by the JNI bridge, which is not written yet"
)]
pub enum Event {
    /// New size, scale or activation state. Redraw at `size` before the next present.
    Configure {
        window: WindowId,
        size: WindowSize,
        activated: bool,
    },
    /// `wl_surface.frame` fired: the compositor wants the next frame (Choreographer vsync).
    Frame { window: WindowId, time_ms: u32 },
    /// The user asked to close the window.
    Close { window: WindowId },
    Pointer {
        window: WindowId,
        /// 0 for `Enter`/`Leave`, which carry no timestamp.
        time_ms: u32,
        x: f32,
        y: f32,
        kind: PointerKind,
    },
    Touch {
        window: WindowId,
        time_ms: u32,
        /// Touch point id, stable from `Down` to `Up`.
        id: i32,
        x: f32,
        y: f32,
        kind: TouchKind,
    },
    /// Touch sequence cancelled by the compositor (all points).
    TouchCancel { window: WindowId },
    Key {
        window: WindowId,
        time_ms: u32,
        pressed: bool,
        /// Linux evdev key code (`wl_keyboard.key`).
        code: u32,
        /// xkbcommon keysym.
        keysym: u32,
        /// Text produced by the press, after compose; `None` on release.
        utf8: Option<String>,
        modifiers: Modifiers,
    },
    /// Keyboard focus changed (Android `onWindowFocusChanged`).
    Focus { window: WindowId, focused: bool },
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum PointerKind {
    Enter,
    Leave,
    Motion,
    /// Linux evdev button code (`BTN_LEFT` = 0x110).
    Down {
        button: u32,
    },
    Up {
        button: u32,
    },
    /// Scroll. `dx`/`dy` are in px; `steps_*` are wheel detents (0 for smooth sources).
    Axis {
        dx: f32,
        dy: f32,
        steps_x: i32,
        steps_y: i32,
    },
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum TouchKind {
    Down,
    Motion,
    Up,
}
