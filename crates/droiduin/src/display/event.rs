//! Events the display layer hands to its caller (the Java framework, through
//! `natives::display`).
//!
//! Coordinates are buffer pixels (Android `px`). Input times are the compositor's, in ms on
//! `SystemClock.uptimeMillis`'s clock (`CLOCK_MONOTONIC`).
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
        /// The keyboard's modifiers at the event: `wl_keyboard.modifiers` follows a modifier's
        /// own key event, so only pointer events see a held Shift (Shift+wheel, Shift+click).
        modifiers: Modifiers,
        time_ms: u64,
    },
    Touch {
        window: WindowId,
        /// Touch point id, stable from `Down` to `Up`.
        id: i32,
        x: f32,
        y: f32,
        kind: TouchKind,
        time_ms: u64,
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
        time_ms: u64,
    },
    /// The window got or lost pointer capture (`capture`).
    PointerCapture { window: WindowId, captured: bool },
    /// Keyboard focus changed (Android `onWindowFocusChanged`).
    Focus { window: WindowId, focused: bool },
    /// A toplevel was hidden (suspended, or on no output) or shown again (`visibility`).
    Visibility { window: WindowId, visible: bool },
    /// An output was added, changed or removed, or a window entered one: modes may differ.
    Outputs,
    /// Another client set the selection (clipboard); read it through a `Selection`.
    Selection,
    /// An input method's edit, from one `zwp_text_input_v3.done` (UTF-16 offsets and counts):
    /// replace the preedit with `preedit` (none: remove it), its cursor at `cursor` (begin,
    /// end; `None`: hidden), after deleting `delete_before`/`delete_after` units around the
    /// selection and inserting `commit`.
    TextInput {
        window: WindowId,
        preedit: Option<String>,
        cursor: Option<(i32, i32)>,
        commit: Option<String>,
        delete_before: u32,
        delete_after: u32,
    },
    /// Key repeat settings of the seat (`wl_keyboard.repeat_info`); the framework synthesizes
    /// repeats. `rate` 0 disables repeat.
    RepeatInfo { rate: u32, delay_ms: u32 },
    /// The keyboard's keymap or its active layout changed (`keyboard_layouts`).
    KeyboardLayout,
    /// The title bar's Back button was clicked: Android's Back, as the Back key.
    Back { window: WindowId },
    /// The size menu's App info: open the app's page in the Hub.
    AppInfo { window: WindowId },
    /// The size menu's Foldable preview: `posture` 0 off, 1 flat, 2 half-opened (`fold`).
    Fold { window: WindowId, posture: u8 },
    /// The size menu chose another size mode, or turned the Foldable preview on or off: the
    /// app restarts at the new size (its activities recreated with their saved state), as
    /// after Android's per-app aspect ratio setting. The size and fold events that follow
    /// in the same dispatch are that new size, not a configuration change of their own.
    Restart { window: WindowId },
    /// The key mapping editor opened over the toplevel, or closed (`keymap`): while it is
    /// open the app gets no input.
    KeyEditing { window: WindowId, editing: bool },
    /// The toplevel is exported (`foreign`): another process's toplevel given `handle` can
    /// be its child.
    Exported { window: WindowId, handle: String },
}

impl Event {
    /// The window the event is about, if one.
    pub fn window(&self) -> Option<WindowId> {
        match *self {
            Event::Configure { window, .. }
            | Event::Position { window, .. }
            | Event::Frame { window, .. }
            | Event::Close { window }
            | Event::Pointer { window, .. }
            | Event::Touch { window, .. }
            | Event::TouchCancel { window }
            | Event::Key { window, .. }
            | Event::Focus { window, .. }
            | Event::PointerCapture { window, .. }
            | Event::Visibility { window, .. }
            | Event::TextInput { window, .. }
            | Event::Back { window }
            | Event::AppInfo { window }
            | Event::Fold { window, .. }
            | Event::Restart { window }
            | Event::KeyEditing { window, .. }
            | Event::Exported { window, .. } => Some(window),
            Event::Outputs
            | Event::Selection
            | Event::RepeatInfo { .. }
            | Event::KeyboardLayout => None,
        }
    }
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
    /// Captured motion (`capture`): `x`/`y` of the event are the unaccelerated deltas, in
    /// the device's counts.
    Relative,
    /// Scroll. `dx`/`dy` are in px; `steps_*` are wheel detents (0 for smooth sources).
    /// `finger`: a touchpad or other continuous source, whose scroll ends with `stop` (the
    /// fingers lift); wheels never stop.
    Axis {
        dx: f32,
        dy: f32,
        steps_x: i32,
        steps_y: i32,
        finger: bool,
        stop: bool,
    },
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum TouchKind {
    Down,
    Motion,
    Up,
}
