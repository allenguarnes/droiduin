/*
 * Copyright (C) 2019 The Android Open Source Project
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
// Derived from AOSP frameworks/native/services/inputflinger/reader/mapper/JoystickInputMapper.cpp
// and reader/EventHub.cpp @ android-15.0.0_r36

//! One game controller's events made into Android's, as AOSP's InputReader makes them
//! (`KeyboardInputMapper`, `JoystickInputMapper`, `InputDevice::process`): each button press
//! or release is a key event; the axes changed by a `SYN_REPORT` are one joystick motion,
//! scaled to -1..1 (sticks, hats) or 0..1 (triggers) and filtered of noise below their fuzz
//! (or a quarter of their flat). After `SYN_DROPPED` everything up to the next `SYN_REPORT` is
//! dropped and the device is reset: held buttons are released as canceled, axes recentred.
//! Processing an event allocates nothing.

use super::{
    caps::{AbsInfo, Caps},
    layout::{self, Layout},
};

/// What one evdev event makes, for [`Device::process`]'s sink.
#[derive(Debug, PartialEq)]
pub(crate) enum Output {
    Key {
        down: bool,
        canceled: bool,
        key_code: i32,
        scan_code: u16,
    },
    /// The axes changed: [`Device::values`] holds the new values.
    Motion,
}

/// `struct input_event` on 64-bit Linux.
#[repr(C)]
#[derive(Clone, Copy, Default)]
pub(crate) struct InputEvent {
    pub(crate) sec: i64,
    pub(crate) usec: i64,
    pub(crate) kind: u16,
    pub(crate) code: u16,
    pub(crate) value: i32,
}

const EV_SYN: u16 = 0;
const EV_KEY: u16 = 1;
const EV_ABS: u16 = 3;
const SYN_REPORT: u16 = 0;
const SYN_DROPPED: u16 = 3;

// Android axes this module treats specially.
const AXIS_X: i32 = 0;
const AXIS_Y: i32 = 1;
const AXIS_Z: i32 = 11;
const AXIS_RX: i32 = 12;
const AXIS_RY: i32 = 13;
const AXIS_RZ: i32 = 14;
const AXIS_HAT_X: i32 = 15;
const AXIS_HAT_Y: i32 = 16;
const AXIS_ORIENTATION: i32 = 8;
const AXIS_LTRIGGER: i32 = 17;
const AXIS_RTRIGGER: i32 = 18;
const AXIS_RUDDER: i32 = 20;
const AXIS_WHEEL: i32 = 21;
const AXIS_GAS: i32 = 22;
const AXIS_BRAKE: i32 = 23;
const AXIS_GENERIC_1: i32 = 32;
const AXIS_GENERIC_16: i32 = 47;
/// AOSP `PointerCoords::MAX_AXES`.
const MAX_AXES: usize = 30;

// Android sources and key codes for the device's classes (AOSP EventHub).
const SOURCE_KEYBOARD: i32 = 0x101;
const SOURCE_DPAD: i32 = 0x201;
const SOURCE_GAMEPAD: i32 = 0x401;
const SOURCE_JOYSTICK: i32 = 0x0100_0010;
/// `KEYCODE_DPAD_UP..=KEYCODE_DPAD_CENTER`: all needed for a D-pad.
const DPAD_KEYCODES: [i32; 5] = [19, 20, 21, 22, 23];
/// `BUTTON_A..=BUTTON_MODE`: any makes a gamepad.
const GAMEPAD_KEYCODES: (i32, i32) = (96, 110);

/// One absolute axis (AOSP `JoystickInputMapper::Axis`, normal mode).
#[derive(Debug)]
pub(crate) struct Axis {
    pub(crate) abs: u16,
    /// The Android axis, and the old one AOSP reports beside it (BRAKE, GAS), or -1.
    pub(crate) axis: i32,
    pub(crate) compat: i32,
    scale: f32,
    offset: f32,
    pub(crate) min: f32,
    pub(crate) max: f32,
    pub(crate) flat: f32,
    pub(crate) fuzz: f32,
    pub(crate) resolution: f32,
    filter: f32,
    new_value: f32,
    current_value: f32,
}

pub(crate) struct Device {
    pub(crate) caps: Caps,
    layout: &'static Layout,
    pub(crate) axes: Vec<Axis>,
    /// Index into `axes` + 1 by evdev abs code (0: not an axis of this device).
    slots: [u8; super::caps::ABS_CNT],
    /// The reported values ([`Device::axis_ids`] order: each axis, then its compat axis).
    values: Vec<f32>,
    /// Held buttons by evdev code.
    held: [u64; 12],
    dropping: bool,
}

impl Device {
    pub(crate) fn new(caps: Caps) -> Device {
        let layout = layout::for_device(caps.vendor, caps.product, caps.version);
        let mut axes: Vec<Axis> = caps
            .abs
            .iter()
            .enumerate()
            .filter_map(|(abs, info)| Some(new_axis(layout, abs as u16, (*info)?)))
            .collect();
        // Too many: drop unmapped ones first, then any, from the lowest code (AOSP pruneAxes).
        while axes.len() > MAX_AXES {
            let i = axes.iter().position(|a| a.axis < 0).unwrap_or(0);
            axes.remove(i);
        }
        // Unmapped axes take free generic axes in code order.
        let mut next = AXIS_GENERIC_1;
        for i in 0..axes.len() {
            if axes[i].axis >= 0 {
                continue;
            }
            while next <= AXIS_GENERIC_16 && axes.iter().any(|a| a.axis == next) {
                next += 1;
            }
            axes[i].axis = next;
            next += 1;
        }
        axes.retain(|a| a.axis <= AXIS_GENERIC_16);
        let mut slots = [0; super::caps::ABS_CNT];
        for (i, a) in axes.iter().enumerate() {
            slots[a.abs as usize] = i as u8 + 1;
        }
        let mut device = Device {
            caps,
            layout,
            axes,
            slots,
            values: Vec::new(),
            held: [0; 12],
            dropping: false,
        };
        device.values = vec![0.0; device.axis_ids().len()];
        device
    }

    /// The Android axes of [`Device::values`], compat ones after theirs.
    pub(crate) fn axis_ids(&self) -> Vec<i32> {
        let mut ids = Vec::new();
        for a in &self.axes {
            ids.push(a.axis);
            if a.compat >= 0 {
                ids.push(a.compat);
            }
        }
        ids
    }

    pub(crate) fn values(&self) -> &[f32] {
        &self.values
    }

    /// The Android key codes the device's buttons produce (`InputDevice.hasKeys`).
    pub(crate) fn key_codes(&self) -> Vec<i32> {
        let mut codes: Vec<i32> = (0..0x300u16)
            .filter(|&c| self.caps.has_key(c.into()))
            .map(|c| self.layout.key(c))
            .filter(|&k| k != 0)
            .collect();
        codes.sort_unstable();
        codes.dedup();
        codes
    }

    /// Its `InputDevice` sources: keyboard (with gamepad and D-pad as its key codes make it)
    /// for any button, joystick for any axis (AOSP EventHub classes, mapper sources).
    pub(crate) fn sources(&self) -> i32 {
        let codes = self.key_codes();
        let mut sources = 0;
        if self.caps.keys.iter().any(|w| *w != 0) {
            sources |= SOURCE_KEYBOARD;
            if codes
                .iter()
                .any(|&k| (GAMEPAD_KEYCODES.0..=GAMEPAD_KEYCODES.1).contains(&k))
            {
                sources |= SOURCE_GAMEPAD;
            }
            if DPAD_KEYCODES.iter().all(|k| codes.contains(k)) {
                sources |= SOURCE_DPAD;
            }
        }
        if !self.axes.is_empty() {
            sources |= SOURCE_JOYSTICK;
        }
        sources
    }

    /// Handles one event, passing what it makes to `sink`.
    pub(crate) fn process(&mut self, ev: &InputEvent, sink: &mut impl FnMut(&Device, Output)) {
        if self.dropping {
            self.dropping = !(ev.kind == EV_SYN && ev.code == SYN_REPORT);
            return;
        }
        match (ev.kind, ev.code) {
            (EV_SYN, SYN_DROPPED) => {
                self.dropping = true;
                self.reset(sink);
            }
            (EV_SYN, SYN_REPORT) => {
                if self.filter() {
                    sink(self, Output::Motion);
                }
            }
            (EV_KEY, code) if code < 0x300 && ev.value != 2 => {
                let (word, bit) = (code as usize / 64, 1u64 << (code % 64));
                let down = ev.value != 0;
                if (self.held[word] & bit != 0) == down {
                    return;
                }
                self.held[word] ^= bit;
                sink(
                    self,
                    Output::Key {
                        down,
                        canceled: false,
                        key_code: self.layout.key(code),
                        scan_code: code,
                    },
                );
            }
            (EV_ABS, code) => {
                if let Some(&slot) = self.slots.get(code as usize).filter(|&&s| s != 0) {
                    let a = &mut self.axes[slot as usize - 1];
                    a.new_value = ev.value as f32 * a.scale + a.offset;
                }
            }
            _ => {}
        }
    }

    /// Releases held buttons as canceled and recentres the axes (the device went away, or
    /// its events were dropped).
    pub(crate) fn reset(&mut self, sink: &mut impl FnMut(&Device, Output)) {
        for word in 0..self.held.len() {
            while self.held[word] != 0 {
                let bit = self.held[word].trailing_zeros();
                self.held[word] &= !(1 << bit);
                let code = (word * 64) as u16 + bit as u16;
                sink(
                    self,
                    Output::Key {
                        down: false,
                        canceled: true,
                        key_code: self.layout.key(code),
                        scan_code: code,
                    },
                );
            }
        }
        for a in &mut self.axes {
            a.new_value = 0.0;
            a.current_value = 0.0;
        }
        self.values.iter_mut().for_each(|v| *v = 0.0);
    }

    /// AOSP `filterAxes`: takes the new values that changed significantly; whether any did.
    /// Fills [`Device::values`].
    fn filter(&mut self) -> bool {
        let mut changed = false;
        for a in &mut self.axes {
            if significant(a.filter, a.new_value, a.current_value, a.min, a.max) {
                a.current_value = a.new_value;
                changed = true;
            }
        }
        if changed {
            let mut i = 0;
            for a in &self.axes {
                self.values[i] = a.current_value;
                i += 1;
                if a.compat >= 0 {
                    self.values[i] = a.current_value;
                    i += 1;
                }
            }
        }
        changed
    }
}

/// AOSP `createAxis` for an axis in normal mode; an unmapped one gets axis -1 for now.
fn new_axis(layout: &Layout, abs: u16, raw: AbsInfo) -> Axis {
    let map = layout.axis(abs);
    let axis = map.map_or(-1, |m| m.axis);
    let raw_flat = map.and_then(|m| m.flat).unwrap_or(raw.flat);
    let range = (raw.max - raw.min) as f32;
    let (scale, offset, min) = if is_centered(axis) {
        let scale = 2.0 / range;
        (scale, -((raw.min + raw.max) as f32 / 2.0) * scale, -1.0)
    } else {
        (1.0 / range, 0.0, 0.0)
    };
    let flat = raw_flat as f32 * scale;
    let fuzz = raw.fuzz as f32 * scale;
    Axis {
        abs,
        axis,
        compat: match axis {
            AXIS_LTRIGGER => AXIS_BRAKE,
            AXIS_RTRIGGER => AXIS_GAS,
            _ => -1,
        },
        scale,
        offset,
        min,
        max: 1.0,
        flat,
        fuzz,
        resolution: raw.resolution as f32 * scale,
        filter: if fuzz != 0.0 { fuzz } else { flat * 0.25 },
        new_value: 0.0,
        current_value: 0.0,
    }
}

fn is_centered(axis: i32) -> bool {
    matches!(
        axis,
        AXIS_X
            | AXIS_Y
            | AXIS_Z
            | AXIS_RX
            | AXIS_RY
            | AXIS_RZ
            | AXIS_HAT_X
            | AXIS_HAT_Y
            | AXIS_ORIENTATION
            | AXIS_RUDDER
            | AXIS_WHEEL
    )
}

/// AOSP `hasValueChangedSignificantly`: past the filter, or nearer a bound or the centre
/// within it.
fn significant(filter: f32, new: f32, current: f32, min: f32, max: f32) -> bool {
    let nearer = |target: f32| {
        let d = (new - target).abs();
        d < filter && d < (current - target).abs()
    };
    new != current && ((new - current).abs() > filter || nearer(min) || nearer(max) || nearer(0.0))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn xbox() -> Device {
        Device::new(Caps::parse(super::super::caps::XBOX))
    }

    fn ev(kind: u16, code: u16, value: i32) -> InputEvent {
        InputEvent {
            kind,
            code,
            value,
            ..Default::default()
        }
    }

    fn run(d: &mut Device, events: &[InputEvent]) -> Vec<(Output, Vec<f32>)> {
        let mut out = Vec::new();
        for e in events {
            d.process(e, &mut |d, o| out.push((o, d.values().to_vec())));
        }
        out
    }

    fn value(d: &Device, axis: i32) -> f32 {
        d.values()[d.axis_ids().iter().position(|&a| a == axis).unwrap()]
    }

    #[test]
    fn info() {
        let d = xbox();
        assert_eq!(
            d.sources(),
            SOURCE_KEYBOARD | SOURCE_GAMEPAD | SOURCE_JOYSTICK
        );
        assert_eq!(
            d.axis_ids(),
            [
                AXIS_X,
                AXIS_Y,
                AXIS_LTRIGGER,
                AXIS_BRAKE,
                AXIS_Z,
                AXIS_RZ,
                AXIS_RTRIGGER,
                AXIS_GAS,
                AXIS_HAT_X,
                AXIS_HAT_Y
            ]
        );
        assert_eq!(
            d.key_codes(),
            [96, 97, 99, 100, 102, 103, 106, 107, 108, 109, 110]
        );
        // The kl's flat (4096 raw) overrides the device's 128, in -1..1 units.
        let x = &d.axes[0];
        assert!((x.flat - 4096.0 * 2.0 / 65535.0).abs() < 1e-6);
        assert!((x.fuzz - 16.0 * 2.0 / 65535.0).abs() < 1e-6);
        assert_eq!((x.min, x.max), (-1.0, 1.0));
        assert_eq!((d.axes[2].min, d.axes[2].max), (0.0, 1.0));
    }

    #[test]
    fn buttons() {
        let mut d = xbox();
        let out = run(
            &mut d,
            &[
                ev(EV_KEY, 0x130, 1),
                ev(EV_SYN, SYN_REPORT, 0),
                ev(EV_KEY, 0x130, 2),
                ev(EV_KEY, 0x130, 0),
            ],
        );
        let keys: Vec<_> = out.into_iter().map(|(o, _)| o).collect();
        let a = |down| Output::Key {
            down,
            canceled: false,
            key_code: 96,
            scan_code: 0x130,
        };
        assert_eq!(keys, [a(true), a(false)]);
    }

    #[test]
    fn axes_batched_per_report_and_scaled() {
        let mut d = xbox();
        let out = run(
            &mut d,
            &[
                ev(EV_ABS, 0, 32767),
                ev(EV_ABS, 1, -32768),
                ev(EV_ABS, 2, 255),
                ev(EV_ABS, 0x10, -1),
                ev(EV_SYN, SYN_REPORT, 0),
            ],
        );
        assert_eq!(out.len(), 1);
        assert_eq!(out[0].0, Output::Motion);
        assert!((value(&d, AXIS_X) - 1.0).abs() < 1e-4);
        assert!((value(&d, AXIS_Y) + 1.0).abs() < 1e-4);
        assert_eq!(value(&d, AXIS_LTRIGGER), 1.0);
        assert_eq!(value(&d, AXIS_BRAKE), 1.0);
        assert_eq!(value(&d, AXIS_HAT_X), -1.0);
        // Noise within the filter (fuzz 16 raw) makes no motion; nothing changed, none either.
        assert!(run(&mut d, &[ev(EV_ABS, 0, 32760), ev(EV_SYN, SYN_REPORT, 0)]).is_empty());
        assert!(run(&mut d, &[ev(EV_SYN, SYN_REPORT, 0)]).is_empty());
        // Back to rest reaches 0 exactly (nearer the centre within the filter).
        run(&mut d, &[ev(EV_ABS, 0, 1000), ev(EV_SYN, SYN_REPORT, 0)]);
        let out = run(&mut d, &[ev(EV_ABS, 0, 0), ev(EV_SYN, SYN_REPORT, 0)]);
        assert_eq!(out.len(), 1);
        assert!(value(&d, AXIS_X).abs() < 1e-4);
    }

    #[test]
    fn dropped_events_reset() {
        let mut d = xbox();
        run(
            &mut d,
            &[
                ev(EV_KEY, 0x131, 1),
                ev(EV_ABS, 0, 30000),
                ev(EV_SYN, SYN_REPORT, 0),
            ],
        );
        let out = run(
            &mut d,
            &[
                ev(EV_SYN, SYN_DROPPED, 0),
                ev(EV_KEY, 0x130, 1),
                ev(EV_SYN, SYN_REPORT, 0),
                ev(EV_KEY, 0x130, 1),
            ],
        );
        let keys: Vec<_> = out.into_iter().map(|(o, _)| o).collect();
        assert_eq!(
            keys,
            [
                Output::Key {
                    down: false,
                    canceled: true,
                    key_code: 97,
                    scan_code: 0x131
                },
                Output::Key {
                    down: true,
                    canceled: false,
                    key_code: 96,
                    scan_code: 0x130
                },
            ]
        );
        assert_eq!(value(&d, AXIS_X), 0.0);
    }

    #[test]
    fn unmapped_axes_are_generic() {
        // ABS_HAT1X (0x12) is in no layout.
        let d = Device::new(Caps::parse(
            "key 130\nabs 0 -1 1 0 0 0\nabs 12 -1 1 0 0 0\n",
        ));
        assert_eq!(d.axis_ids(), [AXIS_X, AXIS_GENERIC_1]);
    }
}
