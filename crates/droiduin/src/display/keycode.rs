//! Linux evdev key codes (what `wl_keyboard.key` carries) as Android key codes, for the
//! framework's `KeyEvent`s and the key mapping editor's triggers.
//!
//! Spec: `linux/input-event-codes.h`, AOSP `KeyEvent` (`KEYCODE_*`) and `Generic.kl`.

/// Android `KeyEvent.KEYCODE_*` for a Linux evdev key code (`input-event-codes.h`), 0
/// (`KEYCODE_UNKNOWN`) when unmapped. Escape is `KEYCODE_ESCAPE`; the framework falls back to
/// Back when the app does not handle it, as Android's key character map does.
pub fn android_keycode(evdev: u32) -> i32 {
    // Letter rows in evdev order: Q..P (16..25), A..L (30..38), Z..M (44..50).
    const QWERTY: [i32; 10] = [45, 51, 33, 46, 48, 53, 49, 37, 43, 44];
    const ASDF: [i32; 9] = [29, 47, 32, 34, 35, 36, 38, 39, 40];
    const ZXCV: [i32; 7] = [54, 52, 31, 50, 30, 42, 41];
    match evdev {
        1 => 111,                   // ESC -> ESCAPE
        2..=10 => evdev as i32 + 6, // 1..9 -> KEYCODE_1..9 (8..16)
        11 => 7,                    // 0
        12 => 69,                   // MINUS
        13 => 70,                   // EQUAL -> EQUALS
        14 => 67,                   // BACKSPACE -> DEL
        15 => 61,                   // TAB
        16..=25 => QWERTY[evdev as usize - 16],
        26 => 71,  // LEFTBRACE
        27 => 72,  // RIGHTBRACE
        28 => 66,  // ENTER
        29 => 113, // LEFTCTRL
        30..=38 => ASDF[evdev as usize - 30],
        39 => 74, // SEMICOLON
        40 => 75, // APOSTROPHE
        41 => 68, // GRAVE
        42 => 59, // LEFTSHIFT
        43 => 73, // BACKSLASH
        44..=50 => ZXCV[evdev as usize - 44],
        51 => 55,                     // COMMA
        52 => 56,                     // DOT -> PERIOD
        53 => 76,                     // SLASH
        54 => 60,                     // RIGHTSHIFT
        55 => 155,                    // KPASTERISK -> NUMPAD_MULTIPLY
        56 => 57,                     // LEFTALT
        57 => 62,                     // SPACE
        58 => 115,                    // CAPSLOCK
        59..=68 => evdev as i32 + 72, // F1..F10 -> 131..140
        69 => 143,                    // NUMLOCK
        70 => 116,                    // SCROLLLOCK
        71..=73 => evdev as i32 + 80, // KP7..KP9 -> NUMPAD_7..9 (151..153)
        74 => 156,                    // KPMINUS -> NUMPAD_SUBTRACT
        75..=77 => evdev as i32 + 73, // KP4..KP6 -> 148..150
        78 => 157,                    // KPPLUS -> NUMPAD_ADD
        79..=81 => evdev as i32 + 66, // KP1..KP3 -> 145..147
        82 => 144,                    // KP0
        83 => 158,                    // KPDOT
        87 => 141,                    // F11
        88 => 142,                    // F12
        96 => 160,                    // KPENTER
        97 => 114,                    // RIGHTCTRL
        98 => 154,                    // KPSLASH -> NUMPAD_DIVIDE
        99 => 120,                    // SYSRQ
        100 => 58,                    // RIGHTALT
        102 => 122,                   // HOME -> MOVE_HOME
        103 => 19,                    // UP -> DPAD_UP
        104 => 92,                    // PAGEUP
        105 => 21,                    // LEFT
        106 => 22,                    // RIGHT
        107 => 123,                   // END -> MOVE_END
        108 => 20,                    // DOWN
        109 => 93,                    // PAGEDOWN
        110 => 124,                   // INSERT
        111 => 112,                   // DELETE -> FORWARD_DEL
        113 => 164,                   // MUTE -> VOLUME_MUTE
        114 => 25,                    // VOLUMEDOWN
        115 => 24,                    // VOLUMEUP
        117 => 161,                   // KPEQUAL -> NUMPAD_EQUALS
        119 => 121,                   // PAUSE -> BREAK
        125 => 117,                   // LEFTMETA
        126 => 118,                   // RIGHTMETA
        127 => 82,                    // COMPOSE -> MENU
        _ => 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keycodes() {
        // Letters (A, M, Q, Z), digits, navigation and function keys.
        assert_eq!(android_keycode(30), 29);
        assert_eq!(android_keycode(50), 41);
        assert_eq!(android_keycode(16), 45);
        assert_eq!(android_keycode(44), 54);
        assert_eq!(android_keycode(2), 8);
        assert_eq!(android_keycode(10), 16);
        assert_eq!(android_keycode(11), 7);
        assert_eq!(android_keycode(1), 111); // Escape -> KEYCODE_ESCAPE (Back is a framework fallback)
        assert_eq!(android_keycode(28), 66);
        assert_eq!(android_keycode(103), 19);
        assert_eq!(android_keycode(59), 131);
        assert_eq!(android_keycode(88), 142);
        assert_eq!(android_keycode(71), 151);
        assert_eq!(android_keycode(75), 148);
        assert_eq!(android_keycode(79), 145);
        assert_eq!(android_keycode(500), 0);
    }
}
