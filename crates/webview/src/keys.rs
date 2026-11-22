//! Android key codes (`KeyEvent.KEYCODE_*`) to the Windows virtual-key codes CEF's key events
//! carry on every platform (Chromium `ui/events/keycodes/keyboard_codes_posix.h`), and Android
//! meta state to CEF event flags.

use webview::protocol::meta;

use crate::cef::{
    EVENTFLAG_ALT_DOWN, EVENTFLAG_COMMAND_DOWN, EVENTFLAG_CONTROL_DOWN, EVENTFLAG_SHIFT_DOWN,
};

/// CEF event flags for Android `meta` state.
pub fn modifiers(m: u32) -> u32 {
    let mut flags = 0;
    for (bit, flag) in [
        (meta::SHIFT, EVENTFLAG_SHIFT_DOWN),
        (meta::CTRL, EVENTFLAG_CONTROL_DOWN),
        (meta::ALT, EVENTFLAG_ALT_DOWN),
        (meta::META, EVENTFLAG_COMMAND_DOWN),
    ] {
        if m & bit != 0 {
            flags |= flag;
        }
    }
    flags
}

/// The virtual-key code for an Android key code; 0 for keys without one.
pub fn windows_key_code(key: u32) -> i32 {
    match key {
        7..=16 => 0x30 + (key as i32 - 7),      // KEYCODE_0..9
        29..=54 => 0x41 + (key as i32 - 29),    // KEYCODE_A..Z
        131..=142 => 0x70 + (key as i32 - 131), // KEYCODE_F1..F12
        144..=153 => 0x60 + (key as i32 - 144), // KEYCODE_NUMPAD_0..9
        19 => 0x26,                             // DPAD_UP
        20 => 0x28,                             // DPAD_DOWN
        21 => 0x25,                             // DPAD_LEFT
        22 => 0x27,                             // DPAD_RIGHT
        55 => 0xBC,                             // COMMA
        56 => 0xBE,                             // PERIOD
        57 | 58 => 0x12,                        // ALT_LEFT/RIGHT
        59 | 60 => 0x10,                        // SHIFT_LEFT/RIGHT
        61 => 0x09,                             // TAB
        62 => 0x20,                             // SPACE
        66 | 160 => 0x0D,                       // ENTER, NUMPAD_ENTER
        67 => 0x08,                             // DEL (backspace)
        68 => 0xC0,                             // GRAVE
        69 => 0xBD,                             // MINUS
        70 => 0xBB,                             // EQUALS
        71 => 0xDB,                             // LEFT_BRACKET
        72 => 0xDD,                             // RIGHT_BRACKET
        73 => 0xDC,                             // BACKSLASH
        74 => 0xBA,                             // SEMICOLON
        75 => 0xDE,                             // APOSTROPHE
        76 => 0xBF,                             // SLASH
        92 => 0x21,                             // PAGE_UP
        93 => 0x22,                             // PAGE_DOWN
        111 => 0x1B,                            // ESCAPE
        112 => 0x2E,                            // FORWARD_DEL
        113 | 114 => 0x11,                      // CTRL_LEFT/RIGHT
        115 => 0x14,                            // CAPS_LOCK
        117 | 118 => 0x5B,                      // META_LEFT/RIGHT
        122 => 0x24,                            // MOVE_HOME
        123 => 0x23,                            // MOVE_END
        124 => 0x2D,                            // INSERT
        _ => 0,
    }
}

/// The character a key types as CEF expects it: Enter types a carriage return.
pub fn character(key: u32, unicode: u32) -> u16 {
    match key {
        66 | 160 => 0x0D,
        _ => u16::try_from(unicode).unwrap_or(0),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn maps_letters_digits_and_editing_keys() {
        assert_eq!(windows_key_code(29), 0x41); // A
        assert_eq!(windows_key_code(54), 0x5A); // Z
        assert_eq!(windows_key_code(7), 0x30);
        assert_eq!(windows_key_code(67), 0x08);
        assert_eq!(windows_key_code(66), 0x0D);
        assert_eq!(windows_key_code(0), 0);
        assert_eq!(character(66, 10), 13);
        assert_eq!(character(29, 'a' as u32), 'a' as u16);
        assert_eq!(
            modifiers(meta::SHIFT | meta::CTRL),
            EVENTFLAG_SHIFT_DOWN | EVENTFLAG_CONTROL_DOWN
        );
    }
}
