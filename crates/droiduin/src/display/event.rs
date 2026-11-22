//! Events the display layer hands to its caller (the Java framework, through
//! `natives::display`).
//!
//! Coordinates are buffer pixels (Android `px`). Input carries no compositor timestamps: the
//! framework stamps events with `uptimeMillis` when it dispatches them.
//! Raw values (evdev button and key codes) are kept for the mapping to Android
//! `MotionEvent` / `KeyEvent` codes.

pub use smithay_client_toolkit::seat::keyboard::Modifiers;

use super::metrics::WindowSize;

/// Index of a window in its `Display`.
pub type WindowId = u32;

#[derive(Debug)]
pub enum Event {
    /// New size, scale or state. Redraw at `size` before the next present. `floating`: a
    /// toplevel neither maximized, fullscreen nor tiled (a size worth remembering).
    Configure {
        window: WindowId,
        size: WindowSize,
        activated: bool,
        maximized: bool,
        floating: bool,
    },
    /// A popup was placed (or moved) at `x`, `y` px relative to its parent window; its size
    /// follows as a `Configure`.
    Position { window: WindowId, x: i32, y: i32 },
    /// `wl_surface.frame` fired: the compositor wants the next frame (Choreographer vsync).
    Frame { window: WindowId, time_ms: u32 },
    /// The user asked to close the window; for a popup, the compositor dismissed it
    /// (`popup_done`, e.g. a click outside a grabbing popup).
    Close { window: WindowId },
    Pointer {
        window: WindowId,
        x: f32,
        y: f32,
        kind: PointerKind,
    },
    Touch {
        window: WindowId,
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
        pressed: bool,
        /// Linux evdev key code (`wl_keyboard.key`).
        code: u32,
        /// Text produced by the press, after compose; `None` on release.
        utf8: Option<String>,
        modifiers: Modifiers,
    },
    /// Keyboard focus changed (Android `onWindowFocusChanged`).
    Focus { window: WindowId, focused: bool },
    /// An output was added, changed or removed, or a window entered one: modes may differ.
    Outputs,
    /// Another client set the selection (clipboard); read it through a `Selection`.
    Selection,
    /// Key repeat settings of the seat (`wl_keyboard.repeat_info`); the framework synthesizes
    /// repeats. `rate` 0 disables repeat.
    RepeatInfo { rate: u32, delay_ms: u32 },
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
