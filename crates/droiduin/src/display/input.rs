//! Seat input: `wl_pointer`, `wl_touch` and `wl_keyboard` (xkbcommon via sctk) translated to
//! [`Event`]s in buffer pixels.
//!
//! Pointer motion is coalesced: a motion queued right behind another motion of the same window
//! (the main thread fell behind) replaces it, as Android batches motion per frame. Presses,
//! releases, scrolls, touch and keys are kept one for one.
//!
//! Positions are in the window's content px: a letterboxed or decorated window's content is
//! offset in its surface (`letterbox`). Input on letterbox bars reaches no app: the pointer
//! leaves the window there (unless a button is held, which keeps the drag going), and touches
//! that start there are dropped. Input on Droiduin's title bar and resize band goes to
//! `caption` instead (a press there keeps the pointer until released), and on the size menu
//! to `caption::menu`, as do keys while the menu has the keyboard.
//!
//! Key repeat is not synthesized here (sctk only does it with calloop); the framework
//! generates repeats from `wl_keyboard.repeat_info` ([`Event::RepeatInfo`]).

use smithay_client_toolkit::seat::{
    Capability, SeatHandler, SeatState,
    keyboard::{KeyEvent, KeyboardHandler, Keysym, Modifiers, RawModifiers, RepeatInfo},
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

use super::{Event, PointerKind, State, TouchKind, WindowId, caption::Hit};

impl State {
    fn px(&self, window: WindowId, pos: (f64, f64)) -> (f32, f32) {
        let (x, y, _) = self.content_px(window, pos);
        (x, y)
    }

    fn key(&mut self, pressed: bool, e: KeyEvent) {
        if self.key_focus.is_some_and(|w| self.is_menu(w)) {
            if pressed {
                self.menu_key(e.raw_code);
            }
            return;
        }
        if let Some(window) = self.key_focus {
            self.events.push_back(Event::Key {
                window,
                pressed,
                code: e.raw_code,
                utf8: e.utf8,
                modifiers: self.modifiers,
            });
        }
    }

    fn push_pointer(&mut self, window: WindowId, x: f32, y: f32, kind: PointerKind) {
        if kind == PointerKind::Motion
            && let Some(Event::Pointer {
                window: w,
                x: last_x,
                y: last_y,
                kind: PointerKind::Motion,
                modifiers,
            }) = self.events.back_mut()
            && *w == window
        {
            (*last_x, *last_y, *modifiers) = (x, y, self.modifiers);
            return;
        }
        self.events.push_back(Event::Pointer {
            window,
            x,
            y,
            kind,
            modifiers: self.modifiers,
        });
    }

    fn touch(&mut self, id: i32, pos: Option<(f64, f64)>, kind: TouchKind) {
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
        self.events.push_back(Event::Touch {
            window,
            id,
            x,
            y,
            kind,
        });
    }
}

fn steps(a: &AxisScroll) -> i32 {
    if a.value120 != 0 {
        a.value120 / 120
    } else {
        a.discrete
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
                continue;
            };
            if self.is_menu(window) {
                self.menu_pointer(e);
                continue;
            }
            let (x, y, _) = self.content_px(window, e.position);
            let Some(s) = self.win(window).map(|w| w.size) else {
                continue;
            };
            if let PointerEventKind::Leave { .. } = e.kind {
                self.chrome_leave(conn, window);
                if !std::mem::take(&mut self.pointer_out) {
                    self.push_pointer(window, x, y, PointerKind::Leave);
                }
                continue;
            }
            let hit = self.hit(window, e.position);
            // A press on the chrome keeps the pointer there until its release.
            if self.chrome_grab && self.pointer_buttons == 0 {
                self.chrome_pointer(conn, window, e, hit);
                continue;
            }
            // Off the content with no button held: the window doesn't see the pointer; the
            // chrome, if any, does.
            if hit != Hit::Content && self.pointer_buttons == 0 {
                let entering = matches!(e.kind, PointerEventKind::Enter { .. });
                if !std::mem::replace(&mut self.pointer_out, true) && !entering {
                    self.push_pointer(window, x, y, PointerKind::Leave);
                }
                self.chrome_pointer(conn, window, e, hit);
                continue;
            }
            if self.chrome_cursor.is_some() {
                self.chrome_leave(conn, window);
            }
            if std::mem::take(&mut self.pointer_out)
                && !matches!(e.kind, PointerEventKind::Enter { .. })
            {
                self.push_pointer(window, x, y, PointerKind::Enter);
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
            self.push_pointer(window, x, y, kind);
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
        _: u32,
        surface: WlSurface,
        id: i32,
        position: (f64, f64),
    ) {
        self.input_serial = serial;
        let Some(window) = self.window_of(&surface) else {
            return;
        };
        match self.hit(window, position) {
            Hit::Content => {
                self.touches.push((id, window, 0.0, 0.0));
                self.touch(id, Some(position), TouchKind::Down);
            }
            hit => self.chrome_touch(window, serial, hit),
        }
    }

    fn up(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlTouch, _: u32, _: u32, id: i32) {
        self.touch(id, None, TouchKind::Up);
    }

    fn motion(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlTouch,
        _: u32,
        id: i32,
        position: (f64, f64),
    ) {
        self.touch(id, Some(position), TouchKind::Motion);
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
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        _: &WlSurface,
        _: u32,
    ) {
        if let Some(window) = self.key_focus.take() {
            self.events.push_back(Event::Focus {
                window,
                focused: false,
            });
        }
    }

    fn press_key(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        serial: u32,
        e: KeyEvent,
    ) {
        self.input_serial = serial;
        self.key(true, e);
    }

    fn repeat_key(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        _: u32,
        e: KeyEvent,
    ) {
        self.key(true, e);
    }

    fn release_key(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        _: u32,
        e: KeyEvent,
    ) {
        self.key(false, e);
    }

    fn update_modifiers(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlKeyboard,
        _: u32,
        modifiers: Modifiers,
        _: RawModifiers,
        _: u32,
    ) {
        self.modifiers = modifiers;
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
