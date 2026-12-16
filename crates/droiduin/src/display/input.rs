//! Seat input: `wl_pointer`, `wl_touch` and `wl_keyboard` (xkbcommon via sctk) translated to
//! [`Event`]s in buffer pixels.
//!
//! Events are kept one for one; the framework batches pointer motion per frame
//! (`droiduin.display.Input`), as Android's input consumer does.
//!
//! Every input event carries the compositor's event time on `SystemClock.uptimeMillis`'s
//! clock ([`uptime_ms`]), so velocity (flings) stays right however late the main thread
//! handles it. `wl_pointer.enter`/`leave` carry no time and take the time they are read.
//! `zwp_input_timestamps_v1` (ns) is not used: wlroots-based compositors don't offer it, and
//! `MotionEvent` times are ms.
//!
//! Positions are in the window's content px: a letterboxed or decorated window's content is
//! offset in its surface (`letterbox`). Input on letterbox bars reaches no app: the pointer
//! leaves the window there (unless a button is held, which keeps the drag going), and touches
//! that start there are dropped. Input on Droiduin's title bar and resize band, and on an
//! overlay's resize edges (`overlay`), goes to `caption` instead (a press there keeps the
//! pointer until released), and on the size menu
//! to `caption::menu`, as do keys while the menu has the keyboard. While the key mapping
//! editor is open on a window (`keymap`), its content's pointer and touch input and its keys
//! go to the editor. With detailed logs on, a
//! press or release that reaches no app this way (chrome, letterbox, a SurfaceView's
//! subsurface, the not-responding prompt) is logged as `touch: ...`.
//!
//! The keymap and its active group (layout) go to `keyboard_layout`, and a change of either
//! to the framework as [`Event::KeyboardLayout`].
//!
//! Key repeat is not synthesized here (sctk only does it with calloop); the framework
//! generates repeats from `wl_keyboard.repeat_info` ([`Event::RepeatInfo`]).

use smithay_client_toolkit::seat::{
    Capability, SeatHandler, SeatState,
    keyboard::{KeyEvent, KeyboardHandler, Keymap, Keysym, Modifiers, RawModifiers, RepeatInfo},
    pointer::{AxisScroll, PointerEvent, PointerEventKind, PointerHandler, ThemeSpec},
    touch::TouchHandler,
};
use wayland_client::{
    Connection, QueueHandle,
    protocol::{
        wl_keyboard::WlKeyboard,
        wl_pointer::{AxisSource, WlPointer},
        wl_seat,
        wl_surface::WlSurface,
        wl_touch::WlTouch,
    },
};

use super::{
    Event, PointerKind, State, TouchKind, WindowId, caption::Hit, capture, keyboard_layout,
};

/// A Wayland input time further back than this (or ahead of the clock) is not on
/// `CLOCK_MONOTONIC`: the compositor's clock has another base.
const MAX_AGE_MS: u32 = 10_000;

/// `CLOCK_MONOTONIC` in ms: Java's `SystemClock.uptimeMillis` (HotSpot's `System.nanoTime`).
pub(super) fn monotonic_ms() -> u64 {
    let mut ts = libc::timespec {
        tv_sec: 0,
        tv_nsec: 0,
    };
    // SAFETY: `ts` is a valid out-pointer; CLOCK_MONOTONIC always exists on Linux.
    unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut ts) };
    ts.tv_sec as u64 * 1000 + ts.tv_nsec as u64 / 1_000_000
}

/// A Wayland input event time (`u32` ms, which compositors take from `CLOCK_MONOTONIC`) on
/// `SystemClock.uptimeMillis`'s clock. The 32-bit wrap (every ~49.7 days) is undone against
/// the current time; a time ahead of it or more than [`MAX_AGE_MS`] behind is on another
/// clock, and the event takes the time it is read.
pub(super) fn uptime_ms(wl_ms: u32) -> u64 {
    uptime_ms_at(monotonic_ms(), wl_ms)
}

fn uptime_ms_at(now: u64, wl_ms: u32) -> u64 {
    let age = (now as u32).wrapping_sub(wl_ms);
    if age <= MAX_AGE_MS {
        now.saturating_sub(u64::from(age))
    } else {
        now
    }
}

impl State {
    fn px(&self, window: WindowId, pos: (f64, f64)) -> (f32, f32) {
        let (x, y, _) = self.content_px(window, pos);
        (x, y)
    }

    fn key(&mut self, conn: &Connection, pressed: bool, e: KeyEvent) {
        // The capture release shortcut (`capture`), down and up, is not the app's.
        if pressed && self.capture.locked() && capture::is_release_key(e.raw_code, &self.modifiers)
        {
            self.capture.swallow_esc = true;
            self.release_capture(conn, None);
            return;
        }
        if e.raw_code == capture::KEY_ESC && self.capture.swallow_esc {
            if !pressed {
                self.capture.swallow_esc = false;
            }
            return;
        }
        if self.key_focus.is_some_and(|w| self.is_menu(w)) {
            if pressed {
                self.menu_key(e.raw_code);
            }
            return;
        }
        // The key mapping editor's keys (`keymap`), and the releases of keys it took.
        if self.editor_key(pressed, e.raw_code) {
            return;
        }
        if let Some(window) = self.key_focus {
            self.events.push_back(Event::Key {
                window,
                pressed,
                code: e.raw_code,
                utf8: e.utf8,
                modifiers: self.modifiers,
                time_ms: uptime_ms(e.time),
            });
        }
    }

    /// Logs a press or release on a surface that is no window of the app (detailed logs):
    /// a SurfaceView's subsurface above its window (it has the default input region, so it
    /// takes the input there), or the not-responding prompt. The app never sees it.
    fn log_stray(&self, what: &str, surface: &WlSurface) {
        let parent = self.windows.iter().enumerate().find_map(|(i, w)| {
            let w = w.as_ref()?;
            let mine = w
                .subsurfaces
                .iter()
                .any(|s| s.upgrade().is_some_and(|s| s.is(surface)));
            mine.then_some(i)
        });
        match parent {
            Some(i) => eprintln!(
                "I/droiduin: touch: {what} on a SurfaceView subsurface of window {i}: dropped, \
                 not delivered to the app"
            ),
            None => eprintln!(
                "I/droiduin: touch: {what} on a surface that is no app window (the \
                 not-responding prompt?): not delivered to the app"
            ),
        }
    }

    fn push_pointer(&mut self, window: WindowId, x: f32, y: f32, kind: PointerKind, time_ms: u64) {
        // Under the key mapping editor the app gets no input.
        if self.editing_keys(window) {
            return;
        }
        self.events.push_back(Event::Pointer {
            window,
            x,
            y,
            kind,
            modifiers: self.modifiers,
            time_ms,
        });
    }

    /// The part of a pointer event about window chrome and letterbox bars: true when it
    /// went there (or was the leave), not to the app.
    fn chrome_or_out(
        &mut self,
        conn: &Connection,
        window: WindowId,
        e: &PointerEvent,
        x: f32,
        y: f32,
        time: u64,
    ) -> bool {
        if let PointerEventKind::Leave { .. } = e.kind {
            self.chrome_leave(conn, window);
            if !std::mem::take(&mut self.pointer_out) {
                self.push_pointer(window, x, y, PointerKind::Leave, time);
            }
            return true;
        }
        let hit = self.hit(window, e.position);
        // A press on the chrome keeps the pointer there until its release.
        if self.chrome_grab && self.pointer_buttons == 0 {
            self.chrome_pointer(conn, window, e, hit);
            return true;
        }
        // Off the content with no button held: the window doesn't see the pointer; the
        // chrome, if any, does.
        if hit != Hit::Content && self.pointer_buttons == 0 {
            let entering = matches!(e.kind, PointerEventKind::Enter { .. });
            if !std::mem::replace(&mut self.pointer_out, true) && !entering {
                self.push_pointer(window, x, y, PointerKind::Leave, time);
            }
            self.chrome_pointer(conn, window, e, hit);
            return true;
        }
        if self.chrome_cursor.is_some() {
            self.chrome_leave(conn, window);
        }
        if std::mem::take(&mut self.pointer_out)
            && !matches!(e.kind, PointerEventKind::Enter { .. })
        {
            self.push_pointer(window, x, y, PointerKind::Enter, time);
        }
        false
    }

    fn touch(&mut self, id: i32, pos: Option<(f64, f64)>, kind: TouchKind, time: u32) {
        let Some(i) = self.touches.iter().position(|t| t.0 == id) else {
            return;
        };
        let (_, window, mut x, mut y) = self.touches[i];
        if let Some(pos) = pos {
            (x, y) = self.px(window, pos);
            self.touches[i] = (id, window, x, y);
        }
        if kind == TouchKind::Up {
            self.touches.swap_remove(i);
        }
        if self.editing_keys(window) {
            self.editor_touch(window, kind, (x, y));
            return;
        }
        self.events.push_back(Event::Touch {
            window,
            id,
            x,
            y,
            kind,
            time_ms: uptime_ms(time),
        });
    }
}

/// Where on a window a press that is not the app's went, for input diagnostics.
fn hit_name(hit: Hit) -> String {
    match hit {
        Hit::Content => "content".into(),
        Hit::Nothing => "letterbox bar or outer shadow".into(),
        Hit::Part(part) => format!("title bar ({part:?})"),
        Hit::Edge(edge) => format!("resize edge ({edge:?})"),
    }
}

/// "pointer press"/"pointer release" for a button event, for input diagnostics; else none.
fn press_name(kind: &PointerEventKind) -> Option<&'static str> {
    match kind {
        PointerEventKind::Press { .. } => Some("pointer press"),
        PointerEventKind::Release { .. } => Some("pointer release"),
        _ => None,
    }
}

fn steps(a: &AxisScroll) -> i32 {
    if a.value120 != 0 {
        a.value120 / 120
    } else {
        a.discrete
    }
}

/// A vertical scroll in notches of a wheel turned away from the user (which zooms in): a
/// wheel's own notches, or for a touchpad's scroll the distance a notch stands for.
fn notches(a: &AxisScroll) -> f32 {
    /// What libinput reports for one notch of a wheel.
    const NOTCH: f64 = 15.0;
    if a.value120 != 0 {
        -a.value120 as f32 / 120.0
    } else if a.discrete != 0 {
        -a.discrete as f32
    } else {
        (-a.absolute / NOTCH) as f32
    }
}

impl PointerHandler for State {
    fn pointer_frame(
        &mut self,
        conn: &Connection,
        _: &QueueHandle<Self>,
        _: &WlPointer,
        events: &[PointerEvent],
    ) {
        for e in events {
            match e.kind {
                // No button press of ours outlives the pointer focus: a surface destroyed
                // under a held button (an app window removed on a press) takes its release
                // with it, and an enter starts afresh. A count left over would keep every
                // later event off the title bar (it reads as a drag held from the content).
                PointerEventKind::Enter { .. } => {
                    self.pointer_buttons = 0;
                    self.apply_cursor(conn);
                }
                PointerEventKind::Leave { .. } => self.pointer_buttons = 0,
                _ => {}
            }
            let Some(window) = self.window_of(&e.surface) else {
                if crate::run::verbose()
                    && let Some(what) = press_name(&e.kind)
                {
                    self.log_stray(what, &e.surface);
                }
                continue;
            };
            if self.is_menu(window) {
                self.menu_pointer(e);
                continue;
            }
            // A captured pointer (`capture`) is locked on the window: its motion comes as
            // relative motion, and buttons and scroll go to the window wherever it rests.
            let captured = self.capture.captured() == Some(window);
            // Mouse-look's lock (`keymap`): the buttons are its, and nothing is the app's.
            if self.capture.looking() == Some(window) {
                match e.kind {
                    PointerEventKind::Press { button, time, .. } => {
                        self.look_button(button, true, uptime_ms(time));
                    }
                    PointerEventKind::Release { button, time, .. } => {
                        let time = uptime_ms(time);
                        // A button the app saw go down before the pointer locked: its
                        // release is the app's too.
                        if !self.look_button(button, false, time) && self.pointer_buttons > 0 {
                            self.pointer_buttons -= 1;
                            let (x, y, _) = self.content_px(window, e.position);
                            self.push_pointer(window, x, y, PointerKind::Up { button }, time);
                        }
                    }
                    PointerEventKind::Axis { vertical, .. } => {
                        self.pinch_wheel(window, notches(&vertical), self.modifiers.ctrl);
                    }
                    _ => {}
                }
                continue;
            }
            if captured
                && matches!(
                    e.kind,
                    PointerEventKind::Enter { .. }
                        | PointerEventKind::Leave { .. }
                        | PointerEventKind::Motion { .. }
                )
            {
                continue;
            }
            let (x, y, _) = self.content_px(window, e.position);
            let Some(s) = self.win(window).map(|w| w.size) else {
                continue;
            };
            let time = match e.kind {
                PointerEventKind::Motion { time }
                | PointerEventKind::Press { time, .. }
                | PointerEventKind::Release { time, .. }
                | PointerEventKind::Axis { time, .. } => uptime_ms(time),
                PointerEventKind::Enter { .. } | PointerEventKind::Leave { .. } => monotonic_ms(),
            };
            if let PointerEventKind::Release { .. } = e.kind {
                self.overlay_released(window);
            }
            if !captured && self.chrome_or_out(conn, window, e, x, y, time) {
                if crate::run::verbose()
                    && let Some(what) = press_name(&e.kind)
                {
                    let hit = self.hit(window, e.position);
                    eprintln!(
                        "I/droiduin: touch: {what} on window {window}'s {}: not the app's",
                        hit_name(hit)
                    );
                }
                continue;
            }
            let kind = match e.kind {
                PointerEventKind::Enter { .. } => PointerKind::Enter,
                PointerEventKind::Leave { .. } => PointerKind::Leave,
                PointerEventKind::Motion { .. } => PointerKind::Motion,
                PointerEventKind::Press { button, serial, .. } => {
                    self.input_serial = serial;
                    self.pointer_buttons += 1;
                    PointerKind::Down { button }
                }
                PointerEventKind::Release { button, .. } => {
                    self.pointer_buttons = self.pointer_buttons.saturating_sub(1);
                    PointerKind::Up { button }
                }
                PointerEventKind::Axis {
                    horizontal,
                    vertical,
                    source,
                    ..
                } => PointerKind::Axis {
                    dx: s.to_px(horizontal.absolute),
                    dy: s.to_px(vertical.absolute),
                    steps_x: steps(&horizontal),
                    steps_y: steps(&vertical),
                    finger: matches!(source, Some(AxisSource::Finger | AxisSource::Continuous)),
                    stop: horizontal.stop || vertical.stop,
                },
            };
            if self.editing_keys(window) {
                self.editor_pointer(window, e);
                continue;
            }
            // The wheel is the key mapping's pinch, when its layout says so (`keymap`).
            if let PointerEventKind::Axis { vertical, .. } = &e.kind
                && self.pinch_wheel(window, notches(vertical), self.modifiers.ctrl)
            {
                continue;
            }
            self.push_pointer(window, x, y, kind, time);
        }
    }
}

impl TouchHandler for State {
    fn down(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlTouch,
        serial: u32,
        time: u32,
        surface: WlSurface,
        id: i32,
        position: (f64, f64),
    ) {
        self.input_serial = serial;
        let Some(window) = self.window_of(&surface) else {
            if crate::run::verbose() {
                self.log_stray("touch down", &surface);
            }
            return;
        };
        match self.hit(window, position) {
            Hit::Content => {
                self.touches.push((id, window, 0.0, 0.0));
                self.touch(id, Some(position), TouchKind::Down, time);
            }
            hit => {
                if crate::run::verbose() {
                    eprintln!(
                        "I/droiduin: touch: touch down on window {window}'s {}: not the app's",
                        hit_name(hit)
                    );
                }
                self.chrome_touch(window, serial, hit)
            }
        }
    }

    fn up(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlTouch,
        _: u32,
        time: u32,
        id: i32,
    ) {
        self.touch(id, None, TouchKind::Up, time);
    }

    fn motion(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlTouch,
        time: u32,
        id: i32,
        position: (f64, f64),
    ) {
        self.touch(id, Some(position), TouchKind::Motion, time);
    }

    fn shape(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlTouch,
        _: i32,
        _: f64,
        _: f64,
    ) {
    }

    fn orientation(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlTouch, _: i32, _: f64) {}

    fn cancel(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlTouch) {
        let mut windows = self.touches.drain(..).map(|t| t.1).collect::<Vec<_>>();
        windows.dedup();
        for window in windows {
            self.events.push_back(Event::TouchCancel { window });
        }
    }
}

impl KeyboardHandler for State {
    fn enter(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        surface: &WlSurface,
        _: u32,
        _: &[u32],
        _: &[Keysym],
    ) {
        self.key_focus = self.window_of(surface);
        if let Some(window) = self.key_focus {
            self.events.push_back(Event::Focus {
                window,
                focused: true,
            });
        }
    }

    fn leave(
        &mut self,
        conn: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        _: &WlSurface,
        _: u32,
    ) {
        if let Some(window) = self.key_focus.take() {
            // Capture is the focused window's (`capture`), as are the key mapping's
            // fingers (`keymap`): they lift before the window hears it lost the keyboard.
            self.release_capture(conn, Some(window));
            self.drop_key_fingers(conn);
            self.events.push_back(Event::Focus {
                window,
                focused: false,
            });
        }
    }

    fn press_key(
        &mut self,
        conn: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        serial: u32,
        e: KeyEvent,
    ) {
        self.input_serial = serial;
        self.key(conn, true, e);
    }

    fn repeat_key(
        &mut self,
        conn: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        _: u32,
        e: KeyEvent,
    ) {
        self.key(conn, true, e);
    }

    fn release_key(
        &mut self,
        conn: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        _: u32,
        e: KeyEvent,
    ) {
        self.key(conn, false, e);
    }

    fn update_modifiers(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        _: u32,
        modifiers: Modifiers,
        _: RawModifiers,
        layout: u32,
    ) {
        self.modifiers = modifiers;
        if keyboard_layout::set_active(layout) {
            self.events.push_back(Event::KeyboardLayout);
        }
    }

    fn update_keymap(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        keymap: Keymap<'_>,
    ) {
        if keyboard_layout::set_keymap(keymap.as_string()) {
            self.events.push_back(Event::KeyboardLayout);
        }
    }

    fn update_repeat_info(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        info: RepeatInfo,
    ) {
        let (rate, delay_ms) = match info {
            RepeatInfo::Repeat { rate, delay } => (rate.get(), delay),
            RepeatInfo::Disable => (0, 0),
        };
        self.events.push_back(Event::RepeatInfo { rate, delay_ms });
    }
}

impl SeatHandler for State {
    fn seat_state(&mut self) -> &mut SeatState {
        &mut self.seat
    }

    fn new_seat(&mut self, _: &Connection, _: &QueueHandle<Self>, _: wl_seat::WlSeat) {}

    fn new_capability(
        &mut self,
        _: &Connection,
        qh: &QueueHandle<Self>,
        seat: wl_seat::WlSeat,
        capability: Capability,
    ) {
        self.clipboard.add_seat(qh, &seat);
        self.text_input.add_seat(qh, &seat);
        // A failed capability bind leaves that input absent; the window still works.
        match capability {
            Capability::Keyboard if self.keyboard.is_none() => {
                self.keyboard = self.seat.get_keyboard(qh, &seat, None).ok();
            }
            Capability::Pointer if self.pointer.is_none() => {
                let surface = self.compositor.create_surface(qh);
                self.pointer = self
                    .seat
                    .get_pointer_with_theme::<_, ()>(
                        qh,
                        &seat,
                        self.shm.wl_shm(),
                        surface,
                        ThemeSpec::System,
                    )
                    .ok();
            }
            Capability::Touch if self.touch.is_none() => {
                self.touch = self.seat.get_touch(qh, &seat).ok();
            }
            _ => {}
        }
    }

    fn remove_capability(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: wl_seat::WlSeat,
        capability: Capability,
    ) {
        match capability {
            Capability::Keyboard => self.keyboard.take().map(|k| k.release()),
            Capability::Pointer => self.pointer.take().map(drop),
            Capability::Touch => self.touch.take().map(|t| t.release()),
            _ => None,
        };
    }

    fn remove_seat(&mut self, _: &Connection, _: &QueueHandle<Self>, _: wl_seat::WlSeat) {}
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn input_times_map_onto_the_monotonic_clock() {
        let now = 5_000_000_123;
        // Past times keep their age, through the 32-bit wrap too.
        assert_eq!(uptime_ms_at(now, now as u32), now);
        assert_eq!(uptime_ms_at(now, (now - 250) as u32), now - 250);
        let after_wrap = (1u64 << 32) + 20;
        assert_eq!(uptime_ms_at(after_wrap, u32::MAX - 9), after_wrap - 30);
        // Times ahead, or too old to be on this clock, are read now.
        assert_eq!(uptime_ms_at(now, (now + 5) as u32), now);
        assert_eq!(uptime_ms_at(now, (now - 60_000) as u32), now);
        assert_eq!(uptime_ms_at(now, 7), now);
        // Early after boot, nothing goes below zero.
        assert_eq!(uptime_ms_at(3, u32::MAX), 0);
    }
}
