//! Seat input: `wl_pointer`, `wl_touch` and `wl_keyboard` (xkbcommon via sctk) translated to
//! [`Event`]s in buffer pixels.
//!
//! Key repeat is not synthesized here (sctk only does it with calloop); the framework can
//! generate repeats from `wl_keyboard.repeat_info` when it maps `KeyEvent`s.

use smithay_client_toolkit::seat::{
    Capability, SeatHandler, SeatState,
    keyboard::{KeyEvent, KeyboardHandler, Keysym, Modifiers, RawModifiers},
    pointer::{AxisScroll, PointerEvent, PointerEventKind, PointerHandler},
    touch::TouchHandler,
};
use wayland_client::{
    Connection, QueueHandle,
    protocol::{
        wl_keyboard::WlKeyboard, wl_pointer::WlPointer, wl_seat, wl_surface::WlSurface,
        wl_touch::WlTouch,
    },
};

use super::{Event, PointerKind, State, TouchKind, WindowId};

impl State {
    fn px(&self, window: WindowId, (x, y): (f64, f64)) -> (f32, f32) {
        let s = self.windows[window as usize].size;
        (s.to_px(x), s.to_px(y))
    }

    fn key(&mut self, pressed: bool, e: KeyEvent) {
        if let Some(window) = self.key_focus {
            self.events.push_back(Event::Key {
                window,
                time_ms: e.time,
                pressed,
                code: e.raw_code,
                keysym: e.keysym.raw(),
                utf8: e.utf8,
                modifiers: self.modifiers,
            });
        }
    }

    fn touch(&mut self, time_ms: u32, id: i32, pos: Option<(f64, f64)>, kind: TouchKind) {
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
            time_ms,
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
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlPointer,
        events: &[PointerEvent],
    ) {
        for e in events {
            let Some(window) = self.window_of(&e.surface) else {
                continue;
            };
            let (x, y) = self.px(window, e.position);
            let s = self.windows[window as usize].size;
            let (time_ms, kind) = match e.kind {
                PointerEventKind::Enter { .. } => (0, PointerKind::Enter),
                PointerEventKind::Leave { .. } => (0, PointerKind::Leave),
                PointerEventKind::Motion { time } => (time, PointerKind::Motion),
                PointerEventKind::Press { time, button, .. } => {
                    (time, PointerKind::Down { button })
                }
                PointerEventKind::Release { time, button, .. } => {
                    (time, PointerKind::Up { button })
                }
                PointerEventKind::Axis {
                    time,
                    horizontal,
                    vertical,
                    ..
                } => (
                    time,
                    PointerKind::Axis {
                        dx: s.to_px(horizontal.absolute),
                        dy: s.to_px(vertical.absolute),
                        steps_x: steps(&horizontal),
                        steps_y: steps(&vertical),
                    },
                ),
            };
            self.events.push_back(Event::Pointer {
                window,
                time_ms,
                x,
                y,
                kind,
            });
        }
    }
}

impl TouchHandler for State {
    fn down(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlTouch,
        _: u32,
        time: u32,
        surface: WlSurface,
        id: i32,
        position: (f64, f64),
    ) {
        if let Some(window) = self.window_of(&surface) {
            self.touches.push((id, window, 0.0, 0.0));
            self.touch(time, id, Some(position), TouchKind::Down);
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
        self.touch(time, id, None, TouchKind::Up);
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
        self.touch(time, id, Some(position), TouchKind::Motion);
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
        _: u32,
        e: KeyEvent,
    ) {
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
        // A failed capability bind leaves that input absent; the window still works.
        match capability {
            Capability::Keyboard if self.keyboard.is_none() => {
                self.keyboard = self.seat.get_keyboard(qh, &seat, None).ok();
            }
            Capability::Pointer if self.pointer.is_none() => {
                self.pointer = self.seat.get_pointer(qh, &seat).ok();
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
            Capability::Pointer => self.pointer.take().map(|p| p.release()),
            Capability::Touch => self.touch.take().map(|t| t.release()),
            _ => None,
        };
    }

    fn remove_seat(&mut self, _: &Connection, _: &QueueHandle<Self>, _: wl_seat::WlSeat) {}
}
