/*
 * Copyright (C) 2020 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/native/services/inputflinger/reader/mapper/VibratorInputMapper.cpp,
// reader/EventHub.cpp (vibrate, cancelVibrate), VibrationElement.cpp and
// frameworks/base/services/core/jni/com_android_server_input_InputManagerService.cpp
// (nativeVibrate) @ android-15.0.0_r36

//! One game controller's rumble, as AOSP's `VibratorInputMapper` and `EventHub` play it: a
//! vibration is a pattern of timed steps (the framework's one-shot or waveform effect), each
//! either on, at an amplitude 0..255 on both of the controller's motors, or off; steps follow
//! each other at their durations, from the repeat index again at the end (or stop there). A
//! step on uploads an evdev `FF_RUMBLE` effect (`EVIOCSFF`; strong and weak magnitude from the
//! amplitude, `replay.length` the step's duration) and plays it (`EV_FF`, value 1); a step off
//! stops it (value 0). Unlike AOSP, which keeps its effect on the device, the effect is removed
//! (`EVIOCRMFF`) when the vibration ends or is canceled and when the controller is closed:
//! memoryless devices share a few effect slots among all their readers.
//!
//! The pattern is driven here, natively, as AOSP drives it in the input reader: the owner
//! ([`crate::natives::gamepad`]) calls [`Rumble::step`] when [`Rumble::next_time`] comes. A
//! rumble has its own descriptor of the node (requests come from any thread, apart from its
//! reading), and dropping it stops and removes its effect.
//! The test hook's nodes are FIFOs, which take no ioctl: for them the device requests are
//! logged instead (`I/droiduin: game controller <id> rumble ...`). Spec: linux/input.h.

use std::os::fd::{AsFd as _, AsRawFd as _, BorrowedFd, OwnedFd};

use super::device::InputEvent;

/// AOSP `MAX_VIBRATE_PATTERN_SIZE`: longer patterns are not played.
pub(crate) const MAX_PATTERN: usize = 100;
/// AOSP `MAX_VIBRATE_PATTERN_DELAY_MILLIS`: the longest a step lasts.
const MAX_STEP_MS: i64 = 100_000;
const EV_FF: u16 = 0x15;

/// One step of a pattern (AOSP `VibrationElement`, the same amplitude on both channels).
#[derive(Clone, Copy, Debug, PartialEq)]
struct Element {
    ms: u32,
    amplitude: u8,
}

/// AOSP `VibrationElement::getMagnitude`: an amplitude 0..255 as an evdev magnitude.
pub(crate) fn magnitude(amplitude: u8) -> u16 {
    u16::from(amplitude) << 8
}

/// What a step does to the device.
#[derive(Debug, PartialEq)]
enum Action {
    /// Plays a rumble at these magnitudes for `ms` (`replay.length`, at most 65535).
    Play { strong: u16, weak: u16, ms: u16 },
    /// Stops the playing rumble.
    Stop,
    /// Stops it, and the vibration is over: removes the effect.
    End,
}

/// The rumble of one open controller.
pub(crate) struct Rumble {
    /// The controller's id.
    pub(crate) id: i32,
    fd: OwnedFd,
    /// Whether its node is the test hook's (a FIFO): requests are logged, not made.
    test: bool,
    pattern: Vec<Element>,
    repeat: i32,
    /// The step playing; -1 before the first.
    index: i32,
    token: i32,
    vibrating: bool,
    /// When the next step is due, ms on `CLOCK_MONOTONIC`.
    next: i64,
    /// The effect uploaded to the device, or -1.
    effect: i16,
    playing: bool,
}

impl Rumble {
    /// Controller `id`'s rumble, through `fd`, its node open read-write.
    pub(crate) fn new(id: i32, fd: OwnedFd) -> Rumble {
        let test = rustix::fs::fstat(&fd)
            .is_ok_and(|s| rustix::fs::FileType::from_raw_mode(s.st_mode).is_fifo());
        Rumble {
            id,
            fd,
            test,
            pattern: Vec::with_capacity(MAX_PATTERN),
            repeat: -1,
            index: -1,
            token: 0,
            vibrating: false,
            next: 0,
            effect: -1,
            playing: false,
        }
    }

    /// AOSP `nativeVibrate` and `VibratorInputMapper::vibrate`: plays `timings` (ms) at
    /// `amplitudes` (0..255), from index `repeat` again at the end (-1: once), for the
    /// vibrator `token`; its first step now. A pattern longer than [`MAX_PATTERN`] is skipped.
    pub(crate) fn vibrate(
        &mut self,
        timings: &[i64],
        amplitudes: &[i32],
        repeat: i32,
        token: i32,
        now: i64,
    ) {
        if !self.set(timings, amplitudes, repeat, token) {
            eprintln!(
                "I/droiduin: vibration skipped: its pattern has more than {MAX_PATTERN} steps"
            );
            return;
        }
        self.step(now);
    }

    fn set(&mut self, timings: &[i64], amplitudes: &[i32], repeat: i32, token: i32) -> bool {
        if timings.len() > MAX_PATTERN {
            return false;
        }
        self.pattern.clear();
        self.pattern
            .extend(timings.iter().zip(amplitudes).map(|(&ms, &a)| Element {
                ms: ms.clamp(0, MAX_STEP_MS) as u32,
                // `static_cast<uint8_t>`: the framework sends 0..255.
                amplitude: a as u8,
            }));
        self.repeat = repeat;
        self.token = token;
        self.index = -1;
        self.vibrating = true;
        true
    }

    /// AOSP `VibratorInputMapper::cancelVibrate`: stops the vibration if it is `token`'s.
    pub(crate) fn cancel(&mut self, token: i32) {
        if self.vibrating && self.token == token {
            self.vibrating = false;
            self.apply(Action::End);
        }
    }

    /// When the next step is due (ms on `CLOCK_MONOTONIC`), while vibrating.
    pub(crate) fn next_time(&self) -> Option<i64> {
        self.vibrating.then_some(self.next)
    }

    /// AOSP `VibratorInputMapper::nextStep`: the next step, played now.
    pub(crate) fn step(&mut self, now: i64) {
        if let Some(action) = self.next_action(now) {
            self.apply(action);
        }
    }

    /// Advances the pattern; what the device must do (nothing when not vibrating).
    fn next_action(&mut self, now: i64) -> Option<Action> {
        if !self.vibrating {
            return None;
        }
        self.index += 1;
        if self.index as usize >= self.pattern.len() {
            if self.repeat < 0 || self.pattern.is_empty() {
                self.vibrating = false;
                return Some(Action::End);
            }
            self.index = self.repeat;
        }
        let e = self.pattern[self.index as usize];
        self.next = now + i64::from(e.ms);
        Some(if e.amplitude != 0 {
            Action::Play {
                strong: magnitude(e.amplitude),
                weak: magnitude(e.amplitude),
                ms: e.ms.min(u16::MAX.into()) as u16,
            }
        } else {
            Action::Stop
        })
    }

    /// AOSP `EventHub::vibrate` and `cancelVibrate` (and `EVIOCRMFF` at the end).
    fn apply(&mut self, action: Action) {
        let fd = self.fd.as_fd();
        match action {
            Action::Play { strong, weak, ms } => {
                if self.test {
                    self.effect = 0;
                    eprintln!(
                        "I/droiduin: game controller {} rumble play strong={strong} weak={weak} ms={ms}",
                        self.id
                    );
                } else {
                    let mut effect = FfEffect {
                        kind: FF_RUMBLE,
                        id: self.effect,
                        replay_length: ms,
                        u: FfRumble {
                            strong,
                            weak,
                            ..FfRumble::default()
                        },
                        ..FfEffect::default()
                    };
                    // SAFETY: EVIOCSFF reads and updates one `ff_effect`, which `FfEffect` is.
                    let r = unsafe { libc::ioctl(fd.as_raw_fd(), EVIOCSFF, &mut effect) };
                    if r < 0 {
                        eprintln!(
                            "W/droiduin: game controller {}: rumble not uploaded: {}",
                            self.id,
                            std::io::Error::last_os_error()
                        );
                        return;
                    }
                    self.effect = effect.id;
                    if !write_ff(fd, self.effect, 1) {
                        return;
                    }
                }
                self.playing = true;
            }
            Action::Stop | Action::End => {
                if self.playing {
                    self.playing = false;
                    if self.test {
                        eprintln!("I/droiduin: game controller {} rumble stop", self.id);
                    } else {
                        write_ff(fd, self.effect, 0);
                    }
                }
                if action == Action::End && self.effect >= 0 {
                    if self.test {
                        eprintln!("I/droiduin: game controller {} rumble remove", self.id);
                    } else {
                        // SAFETY: EVIOCRMFF takes the effect id as its argument.
                        unsafe {
                            libc::ioctl(fd.as_raw_fd(), EVIOCRMFF, libc::c_int::from(self.effect))
                        };
                    }
                    self.effect = -1;
                }
            }
        }
    }
}

impl Drop for Rumble {
    /// Stops and removes the effect: the controller is closed.
    fn drop(&mut self) {
        self.apply(Action::End);
    }
}

/// Writes an `EV_FF` event: plays (1) or stops (0) effect `id`. Whether it was written.
fn write_ff(fd: BorrowedFd, id: i16, value: i32) -> bool {
    let ev = InputEvent {
        kind: EV_FF,
        code: id as u16,
        value,
        ..InputEvent::default()
    };
    // SAFETY: writes one `input_event` from `ev`.
    let n = unsafe {
        libc::write(
            fd.as_raw_fd(),
            (&raw const ev).cast(),
            size_of::<InputEvent>(),
        )
    };
    n == size_of::<InputEvent>() as isize
}

const FF_RUMBLE: u16 = 0x50;
/// `EVIOCSFF`: `_IOW('E', 0x80, struct ff_effect)`.
const EVIOCSFF: u64 = (1 << 30) | ((size_of::<FfEffect>() as u64) << 16) | (0x45 << 8) | 0x80;
/// `EVIOCRMFF`: `_IOW('E', 0x81, int)`.
const EVIOCRMFF: u64 = (1 << 30) | (4 << 16) | (0x45 << 8) | 0x81;

/// `struct ff_effect` with its union as `ff_rumble_effect`.
#[repr(C)]
#[derive(Default)]
struct FfEffect {
    kind: u16,
    id: i16,
    direction: u16,
    trigger_button: u16,
    trigger_interval: u16,
    replay_length: u16,
    replay_delay: u16,
    u: FfRumble,
}

/// `struct ff_rumble_effect`, padded to the union's size and alignment (`ff_periodic_effect`
/// holds a pointer).
#[repr(C, align(8))]
#[derive(Default)]
struct FfRumble {
    strong: u16,
    weak: u16,
    rest: [u8; 28],
}

const _: () = assert!(size_of::<FfEffect>() == 48 && std::mem::offset_of!(FfEffect, u) == 16);

#[cfg(test)]
mod tests {
    use super::*;

    fn rumble() -> Rumble {
        Rumble {
            id: 1,
            fd: std::fs::File::open("/dev/null").unwrap().into(),
            test: true,
            pattern: Vec::new(),
            repeat: -1,
            index: -1,
            token: 0,
            vibrating: false,
            next: 0,
            effect: -1,
            playing: false,
        }
    }

    fn play(amplitude: u8, ms: u16) -> Option<Action> {
        Some(Action::Play {
            strong: magnitude(amplitude),
            weak: magnitude(amplitude),
            ms,
        })
    }

    #[test]
    fn magnitudes() {
        assert_eq!(magnitude(0), 0);
        assert_eq!(magnitude(1), 0x100);
        // DEFAULT_AMPLITUDE, as the framework sends it (AOSP DEFAULT_VIBRATION_MAGNITUDE).
        assert_eq!(magnitude(192), 49152);
        assert_eq!(magnitude(255), 0xff00);
    }

    #[test]
    fn one_shot() {
        let mut r = rumble();
        assert!(r.set(&[400], &[192], -1, 7));
        assert_eq!(r.next_action(1000), play(192, 400));
        assert_eq!(r.next_time(), Some(1400));
        assert_eq!(r.next_action(1400), Some(Action::End));
        assert_eq!(r.next_time(), None);
        assert_eq!(r.next_action(1500), None);
    }

    #[test]
    fn waveform_repeats_and_cancels() {
        let mut r = rumble();
        // Off 0 ms, on 100 at 128, off 50, on 200 at 255; again from the second step.
        assert!(r.set(&[0, 100, 50, 200], &[0, 128, 0, 255], 1, 3));
        assert_eq!(r.next_action(0), Some(Action::Stop));
        assert_eq!(r.next_time(), Some(0));
        assert_eq!(r.next_action(0), play(128, 100));
        assert_eq!(r.next_action(100), Some(Action::Stop));
        assert_eq!(r.next_action(150), play(255, 200));
        assert_eq!(r.next_action(350), play(128, 100));
        assert_eq!(r.next_time(), Some(450));
        // Another vibrator's cancel leaves it; its own ends it.
        r.cancel(4);
        assert!(r.vibrating);
        r.cancel(3);
        assert_eq!(r.next_time(), None);
    }

    #[test]
    fn limits() {
        let mut r = rumble();
        assert!(!r.set(&[1; MAX_PATTERN + 1], &[1; MAX_PATTERN + 1], -1, 1));
        // A step lasts at most 100 s; the device's effect at most 65535 ms of it.
        assert!(r.set(&[200_000], &[255], -1, 1));
        assert_eq!(r.next_action(0), play(255, u16::MAX));
        assert_eq!(r.next_time(), Some(MAX_STEP_MS));
        // An unsupported effect arrives as an empty pattern: it just stops.
        assert!(r.set(&[], &[], -1, 1));
        assert_eq!(r.next_action(0), Some(Action::End));
    }
}
