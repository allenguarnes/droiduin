/*
 * Copyright (C) 2010 The Android Open Source Project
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
// Derived from AOSP frameworks/base/data/keyboards/Generic.kl, Vendor_045e_Product_*.kl and
// Vendor_054c_Product_*.kl @ android-15.0.0_r36

//! Key layouts of game controllers: which Android key code each evdev key code is, and which
//! Android axis each absolute axis is, as AOSP's key layout (`.kl`) files say. A device's own
//! file (by vendor, product and version, as AOSP's `KeyLayoutMap` looks them up) replaces
//! Generic.kl entirely; codes it doesn't list are `KEYCODE_UNKNOWN`. Ported: Generic.kl's
//! keys a game controller can have (above `KEY_F12`: [`super::caps`] refuses nodes with lower
//! ones) and axes, the Xbox controllers' files, and the DualShock 4 and DualSense ones; the
//! DualShock 3's are not (it gets Generic.kl). The data stays sorted by evdev code.

/// An absolute axis: its Android `MotionEvent` axis, and a flat (dead zone) overriding the
/// device's own, in raw units (AOSP's `flat` option).
pub(crate) struct AxisMap {
    pub(crate) abs: u16,
    pub(crate) axis: i32,
    pub(crate) flat: Option<i32>,
}

pub(crate) struct Layout {
    keys: &'static [(u16, i32)],
    axes: &'static [AxisMap],
}

impl Layout {
    /// The Android key code of evdev key `code` (0: `KEYCODE_UNKNOWN`).
    pub(crate) fn key(&self, code: u16) -> i32 {
        self.keys
            .binary_search_by_key(&code, |&(c, _)| c)
            .map_or(0, |i| self.keys[i].1)
    }

    pub(crate) fn axis(&self, abs: u16) -> Option<&AxisMap> {
        self.axes.iter().find(|a| a.abs == abs)
    }
}

/// The layout AOSP loads for a device: `Vendor_<v>_Product_<p>_Version_<n>.kl`, else
/// `Vendor_<v>_Product_<p>.kl`, else Generic.kl.
pub(crate) fn for_device(vendor: u16, product: u16, version: u16) -> &'static Layout {
    match (vendor, product, version) {
        (0x045e, 0x028e | 0x028f | 0x02a1 | 0x02d1 | 0x02dd | 0x02ea, _) => &XBOX,
        (0x045e, 0x0b12, _) => &XBOX_SERIES,
        (0x045e, 0x02fd, _) => &XBOX_ONE_S_BT,
        (0x045e, 0x02e0, _) => &XBOX_ONE_S_BT_OLD,
        (0x045e, 0x02e3, _) => &XBOX_ELITE,
        (0x054c, 0x0ce6 | 0x0df2, _)
        | (0x054c, 0x05c4 | 0x09cc, 0x8000 | 0x8100 | 0x8111)
        | (0x054c, 0x0ba0, 0x8111) => &PLAYSTATION,
        (0x054c, 0x05c4 | 0x09cc | 0x0ba0, _) => &DUALSHOCK4_OLD,
        _ => &GENERIC,
    }
}

// Android axes (MotionEvent.AXIS_*).
const X: i32 = 0;
const Y: i32 = 1;
const Z: i32 = 11;
const RX: i32 = 12;
const RY: i32 = 13;
const RZ: i32 = 14;
const HAT_X: i32 = 15;
const HAT_Y: i32 = 16;
const LTRIGGER: i32 = 17;
const RTRIGGER: i32 = 18;
const THROTTLE: i32 = 19;
const RUDDER: i32 = 20;
const WHEEL: i32 = 21;

// Android key codes (KeyEvent.KEYCODE_*).
const BUTTON_A: i32 = 96;
const BUTTON_B: i32 = 97;
const BUTTON_X: i32 = 99;
const BUTTON_Y: i32 = 100;
const BUTTON_L1: i32 = 102;
const BUTTON_R1: i32 = 103;
const BUTTON_L2: i32 = 104;
const BUTTON_R2: i32 = 105;
const BUTTON_THUMBL: i32 = 106;
const BUTTON_THUMBR: i32 = 107;
const BUTTON_START: i32 = 108;
const BUTTON_SELECT: i32 = 109;
const BUTTON_MODE: i32 = 110;
const BUTTON_1: i32 = 188;
const MEDIA_RECORD: i32 = 130;

const fn axis(abs: u16, axis: i32) -> AxisMap {
    AxisMap {
        abs,
        axis,
        flat: None,
    }
}

const fn axis_flat(abs: u16, axis: i32, flat: i32) -> AxisMap {
    AxisMap {
        abs,
        axis,
        flat: Some(flat),
    }
}

static GENERIC: Layout = Layout {
    keys: &GENERIC_KEYS,
    axes: &[
        axis(0x00, X),
        axis(0x01, Y),
        axis(0x02, Z),
        axis(0x03, RX),
        axis(0x04, RY),
        axis(0x05, RZ),
        axis(0x06, THROTTLE),
        axis(0x07, RUDDER),
        axis(0x08, WHEEL),
        axis(0x09, RTRIGGER),
        axis(0x0a, LTRIGGER),
        axis(0x10, HAT_X),
        axis(0x11, HAT_Y),
    ],
};

/// Xbox and Xbox One axes: sticks with a 4096 flat, triggers on Z and RZ.
const XBOX_AXES: [AxisMap; 8] = [
    axis_flat(0x00, X, 4096),
    axis_flat(0x01, Y, 4096),
    axis(0x02, LTRIGGER),
    axis_flat(0x03, Z, 4096),
    axis_flat(0x04, RZ, 4096),
    axis(0x05, RTRIGGER),
    axis(0x10, HAT_X),
    axis(0x11, HAT_Y),
];

/// Vendor_045e_Product_028e.kl (Xbox 360; the same for 028f, 02a1, 02d1, 02dd, 02ea).
static XBOX: Layout = Layout {
    keys: &[
        (0x130, BUTTON_A),
        (0x131, BUTTON_B),
        (0x133, BUTTON_X),
        (0x134, BUTTON_Y),
        (0x136, BUTTON_L1),
        (0x137, BUTTON_R1),
        (0x13a, BUTTON_SELECT),
        (0x13b, BUTTON_START),
        (0x13c, BUTTON_MODE),
        (0x13d, BUTTON_THUMBL),
        (0x13e, BUTTON_THUMBR),
    ],
    axes: &XBOX_AXES,
};

/// Vendor_045e_Product_0b12.kl (Xbox Series X|S): Xbox's, and Share as record.
static XBOX_SERIES: Layout = Layout {
    keys: &[
        (0x0a7, MEDIA_RECORD),
        (0x130, BUTTON_A),
        (0x131, BUTTON_B),
        (0x133, BUTTON_X),
        (0x134, BUTTON_Y),
        (0x136, BUTTON_L1),
        (0x137, BUTTON_R1),
        (0x13a, BUTTON_SELECT),
        (0x13b, BUTTON_START),
        (0x13c, BUTTON_MODE),
        (0x13d, BUTTON_THUMBL),
        (0x13e, BUTTON_THUMBR),
    ],
    axes: &XBOX_AXES,
};

/// Vendor_045e_Product_02fd.kl (Xbox One S over Bluetooth).
static XBOX_ONE_S_BT: Layout = Layout {
    keys: &[
        (0x09e, BUTTON_SELECT),
        (0x0ac, BUTTON_MODE),
        (0x130, BUTTON_A),
        (0x131, BUTTON_B),
        (0x133, BUTTON_X),
        (0x134, BUTTON_Y),
        (0x136, BUTTON_L1),
        (0x137, BUTTON_R1),
        (0x13b, BUTTON_START),
        (0x13c, BUTTON_MODE),
        (0x13d, BUTTON_THUMBL),
        (0x13e, BUTTON_THUMBR),
    ],
    axes: &[
        axis_flat(0x00, X, 4096),
        axis_flat(0x01, Y, 4096),
        axis_flat(0x02, Z, 4096),
        axis_flat(0x05, RZ, 4096),
        axis(0x09, RTRIGGER),
        axis(0x0a, LTRIGGER),
        axis(0x10, HAT_X),
        axis(0x11, HAT_Y),
    ],
};

/// Vendor_045e_Product_02e0.kl (Xbox One S over Bluetooth, early firmware).
static XBOX_ONE_S_BT_OLD: Layout = Layout {
    keys: &[
        (0x08b, BUTTON_MODE),
        (0x130, BUTTON_A),
        (0x131, BUTTON_B),
        (0x132, BUTTON_X),
        (0x133, BUTTON_Y),
        (0x134, BUTTON_L1),
        (0x135, BUTTON_R1),
        (0x136, BUTTON_SELECT),
        (0x137, BUTTON_START),
        (0x138, BUTTON_THUMBL),
        (0x139, BUTTON_THUMBR),
    ],
    axes: &XBOX_ONE_AXES,
};

/// Vendor_045e_Product_02e3.kl (Xbox Elite).
static XBOX_ELITE: Layout = Layout {
    keys: &[
        (0x130, BUTTON_A),
        (0x131, BUTTON_B),
        (0x133, BUTTON_X),
        (0x134, BUTTON_Y),
        (0x136, BUTTON_L1),
        (0x137, BUTTON_R1),
        (0x13a, BUTTON_SELECT),
        (0x13b, BUTTON_START),
        (0x13c, BUTTON_MODE),
        (0x13d, BUTTON_THUMBL),
        (0x13e, BUTTON_THUMBR),
    ],
    axes: &XBOX_ONE_AXES,
};

/// The 02e0 and 02e3 axes: Xbox's without the flat.
const XBOX_ONE_AXES: [AxisMap; 8] = [
    axis(0x00, X),
    axis(0x01, Y),
    axis(0x02, LTRIGGER),
    axis(0x03, Z),
    axis(0x04, RZ),
    axis(0x05, RTRIGGER),
    axis(0x10, HAT_X),
    axis(0x11, HAT_Y),
];

/// Vendor_054c_Product_0ce6.kl (DualSense; the same for 0df2, and the DualShock 4's
/// `_Version_8000/8100/8111` files of the kernel's hid-sony/hid-playstation mapping).
static PLAYSTATION: Layout = Layout {
    keys: &[
        (0x130, BUTTON_A),
        (0x131, BUTTON_B),
        (0x133, BUTTON_Y),
        (0x134, BUTTON_X),
        (0x136, BUTTON_L1),
        (0x137, BUTTON_R1),
        (0x138, BUTTON_L2),
        (0x139, BUTTON_R2),
        (0x13a, BUTTON_SELECT),
        (0x13b, BUTTON_START),
        (0x13c, BUTTON_MODE),
        (0x13d, BUTTON_THUMBL),
        (0x13e, BUTTON_THUMBR),
    ],
    axes: &[
        axis(0x00, X),
        axis(0x01, Y),
        axis(0x02, LTRIGGER),
        axis(0x03, Z),
        axis(0x04, RZ),
        axis(0x05, RTRIGGER),
        axis(0x10, HAT_X),
        axis(0x11, HAT_Y),
    ],
};

/// Vendor_054c_Product_05c4.kl (DualShock 4 on kernels before the hid-sony remap; the same
/// for 09cc and 0ba0).
static DUALSHOCK4_OLD: Layout = Layout {
    keys: &[
        (0x130, BUTTON_X),
        (0x131, BUTTON_A),
        (0x132, BUTTON_B),
        (0x133, BUTTON_Y),
        (0x134, BUTTON_L1),
        (0x135, BUTTON_R1),
        (0x136, BUTTON_L2),
        (0x137, BUTTON_R2),
        (0x138, BUTTON_SELECT),
        (0x139, BUTTON_START),
        (0x13a, BUTTON_THUMBL),
        (0x13b, BUTTON_THUMBR),
        (0x13c, BUTTON_MODE),
        (0x13d, BUTTON_1),
    ],
    axes: &[
        axis(0x00, X),
        axis(0x01, Y),
        axis(0x02, Z),
        axis(0x03, LTRIGGER),
        axis(0x04, RTRIGGER),
        axis(0x05, RZ),
        axis(0x10, HAT_X),
        axis(0x11, HAT_Y),
    ],
};

/// Generic.kl's keys above `KEY_F12`.
#[rustfmt::skip]
static GENERIC_KEYS: [(u16, i32); 197] = [
    (0x059, 217), // RO
    (0x05c, 214), // HENKAN
    (0x05d, 215), // KATAKANA_HIRAGANA
    (0x05e, 213), // MUHENKAN
    (0x05f, 159), // NUMPAD_COMMA
    (0x060, 160), // NUMPAD_ENTER
    (0x061, 114), // CTRL_RIGHT
    (0x062, 154), // NUMPAD_DIVIDE
    (0x063, 120), // SYSRQ
    (0x064, 58), // ALT_RIGHT
    (0x066, 122), // MOVE_HOME
    (0x067, 19), // DPAD_UP
    (0x068, 92), // PAGE_UP
    (0x069, 21), // DPAD_LEFT
    (0x06a, 22), // DPAD_RIGHT
    (0x06b, 123), // MOVE_END
    (0x06c, 20), // DPAD_DOWN
    (0x06d, 93), // PAGE_DOWN
    (0x06e, 124), // INSERT
    (0x06f, 112), // FORWARD_DEL
    (0x071, 164), // VOLUME_MUTE
    (0x072, 25), // VOLUME_DOWN
    (0x073, 24), // VOLUME_UP
    (0x074, 26), // POWER
    (0x075, 161), // NUMPAD_EQUALS
    (0x077, 121), // BREAK
    (0x078, 312), // RECENT_APPS
    (0x079, 159), // NUMPAD_COMMA
    (0x07a, 218), // KANA
    (0x07b, 212), // EISU
    (0x07c, 216), // YEN
    (0x07d, 117), // META_LEFT
    (0x07e, 118), // META_RIGHT
    (0x07f, 82), // MENU
    (0x080, 86), // MEDIA_STOP
    (0x085, 278), // COPY
    (0x087, 279), // PASTE
    (0x089, 277), // CUT
    (0x08b, 82), // MENU
    (0x08c, 210), // CALCULATOR
    (0x08e, 223), // SLEEP
    (0x08f, 224), // WAKEUP
    (0x096, 64), // EXPLORER
    (0x098, 324), // LOCK
    (0x09b, 65), // ENVELOPE
    (0x09c, 174), // BOOKMARK
    (0x09e, 4), // BACK
    (0x09f, 125), // FORWARD
    (0x0a0, 128), // MEDIA_CLOSE
    (0x0a1, 129), // MEDIA_EJECT
    (0x0a2, 129), // MEDIA_EJECT
    (0x0a3, 87), // MEDIA_NEXT
    (0x0a4, 85), // MEDIA_PLAY_PAUSE
    (0x0a5, 88), // MEDIA_PREVIOUS
    (0x0a6, 86), // MEDIA_STOP
    (0x0a7, 130), // MEDIA_RECORD
    (0x0a8, 89), // MEDIA_REWIND
    (0x0a9, 5), // CALL
    (0x0ab, 209), // MUSIC
    (0x0ac, 3), // HOME
    (0x0ad, 285), // REFRESH
    (0x0b1, 92), // PAGE_UP
    (0x0b2, 93), // PAGE_DOWN
    (0x0b3, 162), // NUMPAD_LEFT_PAREN
    (0x0b4, 163), // NUMPAD_RIGHT_PAREN
    (0x0b5, 320), // NEW
    (0x0b7, 326), // F13
    (0x0b8, 327), // F14
    (0x0b9, 328), // F15
    (0x0ba, 329), // F16
    (0x0bb, 330), // F17
    (0x0bc, 331), // F18
    (0x0bd, 332), // F19
    (0x0be, 333), // F20
    (0x0bf, 334), // F21
    (0x0c0, 335), // F22
    (0x0c1, 336), // F23
    (0x0c2, 337), // F24
    (0x0c8, 126), // MEDIA_PLAY
    (0x0c9, 127), // MEDIA_PAUSE
    (0x0cc, 83), // NOTIFICATION
    (0x0ce, 321), // CLOSE
    (0x0cf, 126), // MEDIA_PLAY
    (0x0d0, 90), // MEDIA_FAST_FORWARD
    (0x0d2, 323), // PRINT
    (0x0d4, 27), // CAMERA
    (0x0d5, 209), // MUSIC
    (0x0d7, 65), // ENVELOPE
    (0x0d9, 84), // SEARCH
    (0x0e0, 220), // BRIGHTNESS_DOWN
    (0x0e1, 221), // BRIGHTNESS_UP
    (0x0e2, 79), // HEADSETHOOK
    (0x0e4, 307), // KEYBOARD_BACKLIGHT_TOGGLE
    (0x0e5, 305), // KEYBOARD_BACKLIGHT_DOWN
    (0x0e6, 306), // KEYBOARD_BACKLIGHT_UP
    (0x0f8, 91), // MUTE
    (0x100, 188), // BUTTON_1
    (0x101, 189), // BUTTON_2
    (0x102, 190), // BUTTON_3
    (0x103, 191), // BUTTON_4
    (0x104, 192), // BUTTON_5
    (0x105, 193), // BUTTON_6
    (0x106, 194), // BUTTON_7
    (0x107, 195), // BUTTON_8
    (0x108, 196), // BUTTON_9
    (0x109, 197), // BUTTON_10
    (0x10a, 198), // BUTTON_11
    (0x10b, 199), // BUTTON_12
    (0x10c, 200), // BUTTON_13
    (0x10d, 201), // BUTTON_14
    (0x10e, 202), // BUTTON_15
    (0x10f, 203), // BUTTON_16
    (0x120, 188), // BUTTON_1
    (0x121, 189), // BUTTON_2
    (0x122, 190), // BUTTON_3
    (0x123, 191), // BUTTON_4
    (0x124, 192), // BUTTON_5
    (0x125, 193), // BUTTON_6
    (0x126, 194), // BUTTON_7
    (0x127, 195), // BUTTON_8
    (0x128, 196), // BUTTON_9
    (0x129, 197), // BUTTON_10
    (0x12a, 198), // BUTTON_11
    (0x12b, 199), // BUTTON_12
    (0x12c, 200), // BUTTON_13
    (0x12d, 201), // BUTTON_14
    (0x12e, 202), // BUTTON_15
    (0x12f, 203), // BUTTON_16
    (0x130, 96), // BUTTON_A
    (0x131, 97), // BUTTON_B
    (0x132, 98), // BUTTON_C
    (0x133, 99), // BUTTON_X
    (0x134, 100), // BUTTON_Y
    (0x135, 101), // BUTTON_Z
    (0x136, 102), // BUTTON_L1
    (0x137, 103), // BUTTON_R1
    (0x138, 104), // BUTTON_L2
    (0x139, 105), // BUTTON_R2
    (0x13a, 109), // BUTTON_SELECT
    (0x13b, 108), // BUTTON_START
    (0x13c, 110), // BUTTON_MODE
    (0x13d, 106), // BUTTON_THUMBL
    (0x13e, 107), // BUTTON_THUMBR
    (0x149, 310), // STYLUS_BUTTON_TERTIARY
    (0x14b, 308), // STYLUS_BUTTON_PRIMARY
    (0x14c, 309), // STYLUS_BUTTON_SECONDARY
    (0x161, 23), // DPAD_CENTER
    (0x16a, 172), // GUIDE
    (0x16e, 173), // DVR
    (0x170, 204), // LANGUAGE_SWITCH
    (0x172, 175), // CAPTIONS
    (0x174, 325), // FULLSCREEN
    (0x179, 170), // TV
    (0x18d, 208), // CALENDAR
    (0x18e, 183), // PROG_RED
    (0x18f, 184), // PROG_GREEN
    (0x190, 185), // PROG_YELLOW
    (0x191, 186), // PROG_BLUE
    (0x192, 166), // CHANNEL_UP
    (0x193, 167), // CHANNEL_DOWN
    (0x195, 229), // LAST_CHANNEL
    (0x1a2, 168), // ZOOM_IN
    (0x1a3, 169), // ZOOM_OUT
    (0x1ad, 207), // CONTACTS
    (0x1d0, 119), // FUNCTION
    (0x1d1, 111), // ESCAPE
    (0x1d2, 131), // F1
    (0x1d3, 132), // F2
    (0x1d4, 133), // F3
    (0x1d5, 134), // F4
    (0x1d6, 135), // F5
    (0x1d7, 136), // F6
    (0x1d8, 137), // F7
    (0x1d9, 138), // F8
    (0x1da, 139), // F9
    (0x1db, 140), // F10
    (0x1dc, 141), // F11
    (0x1dd, 142), // F12
    (0x1de, 8), // 1
    (0x1df, 9), // 2
    (0x1e0, 32), // D
    (0x1e1, 33), // E
    (0x1e2, 34), // F
    (0x1e3, 47), // S
    (0x1e4, 30), // B
    (0x20a, 17), // STAR
    (0x20b, 18), // POUND
    (0x210, 80), // FOCUS
    (0x244, 187), // APP_SWITCH
    (0x246, 231), // VOICE_ASSIST
    (0x247, 219), // ASSIST
    (0x249, 317), // EMOJI_PICKER
    (0x24a, 319), // DICTATE
    (0x290, 313), // MACRO_1
    (0x291, 314), // MACRO_2
    (0x292, 315), // MACRO_3
    (0x293, 316), // MACRO_4
];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tables_are_sorted() {
        for l in [
            &GENERIC,
            &XBOX,
            &XBOX_SERIES,
            &XBOX_ONE_S_BT,
            &XBOX_ONE_S_BT_OLD,
            &XBOX_ELITE,
            &PLAYSTATION,
            &DUALSHOCK4_OLD,
        ] {
            assert!(l.keys.windows(2).all(|w| w[0].0 < w[1].0));
        }
    }

    #[test]
    fn lookups() {
        // BTN_SOUTH, BTN_TL and BTN_MODE on a generic pad; unknown codes are 0.
        assert_eq!(GENERIC.key(0x130), BUTTON_A);
        assert_eq!(GENERIC.key(0x136), BUTTON_L1);
        assert_eq!(GENERIC.key(0x13c), BUTTON_MODE);
        assert_eq!(GENERIC.key(0x2ff), 0);
        assert_eq!(GENERIC.axis(0x0a).map(|a| a.axis), Some(LTRIGGER));
        // A DualSense's north and west buttons, and an Xbox stick's flat.
        let ds = for_device(0x054c, 0x0ce6, 0x8111);
        assert_eq!((ds.key(0x133), ds.key(0x134)), (BUTTON_Y, BUTTON_X));
        assert_eq!(for_device(0x054c, 0x05c4, 0).key(0x130), BUTTON_X);
        assert_eq!(for_device(0x054c, 0x05c4, 0x8111).key(0x130), BUTTON_A);
        assert_eq!(
            for_device(0x045e, 0x028e, 0x114)
                .axis(0)
                .and_then(|a| a.flat),
            Some(4096)
        );
        assert!(std::ptr::eq(for_device(0x1234, 0x5678, 1), &GENERIC));
    }
}
