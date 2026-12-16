//! Triggers by name: Android key codes by their `KeyEvent.KEYCODE_*` name without the prefix,
//! and the mouse buttons, which get codes above every key code. A layout's text names its
//! triggers this way (`#` and the number for a code without a name here); a marker shows a
//! shorter label, a punctuation key by what is printed on it.
//!
//! Spec: AOSP `KeyEvent` (`KEYCODE_*`).

/// The mouse buttons as triggers: codes above every Android key code.
pub const MOUSE_LEFT: i32 = 0x1_0000;
pub const MOUSE_RIGHT: i32 = MOUSE_LEFT + 1;
pub const MOUSE_MIDDLE: i32 = MOUSE_LEFT + 2;
pub const MOUSE_BACK: i32 = MOUSE_LEFT + 3;
pub const MOUSE_FORWARD: i32 = MOUSE_LEFT + 4;

/// The trigger of mouse button `button` (a Linux evdev code, `BTN_LEFT` = 0x110).
pub fn mouse_trigger(button: u32) -> Option<i32> {
    match button {
        0x110 => Some(MOUSE_LEFT),
        0x111 => Some(MOUSE_RIGHT),
        0x112 => Some(MOUSE_MIDDLE),
        // BTN_SIDE and BTN_BACK; BTN_EXTRA and BTN_FORWARD.
        0x113 | 0x116 => Some(MOUSE_BACK),
        0x114 | 0x115 => Some(MOUSE_FORWARD),
        _ => None,
    }
}

/// Triggers by name: Android key codes by their `KEYCODE_*` name, then the mouse buttons;
/// runs of consecutive codes from their first.
const RUNS: &[(i32, &[&str])] = &[
    (4, &["BACK"]),
    (
        7,
        &[
            "0",
            "1",
            "2",
            "3",
            "4",
            "5",
            "6",
            "7",
            "8",
            "9",
            "STAR",
            "POUND",
            "DPAD_UP",
            "DPAD_DOWN",
            "DPAD_LEFT",
            "DPAD_RIGHT",
            "DPAD_CENTER",
        ],
    ),
    (
        29,
        &[
            "A",
            "B",
            "C",
            "D",
            "E",
            "F",
            "G",
            "H",
            "I",
            "J",
            "K",
            "L",
            "M",
            "N",
            "O",
            "P",
            "Q",
            "R",
            "S",
            "T",
            "U",
            "V",
            "W",
            "X",
            "Y",
            "Z",
            "COMMA",
            "PERIOD",
            "ALT_LEFT",
            "ALT_RIGHT",
            "SHIFT_LEFT",
            "SHIFT_RIGHT",
            "TAB",
            "SPACE",
        ],
    ),
    (
        66,
        &[
            "ENTER",
            "DEL",
            "GRAVE",
            "MINUS",
            "EQUALS",
            "LEFT_BRACKET",
            "RIGHT_BRACKET",
            "BACKSLASH",
            "SEMICOLON",
            "APOSTROPHE",
            "SLASH",
        ],
    ),
    (82, &["MENU"]),
    (92, &["PAGE_UP", "PAGE_DOWN"]),
    (
        96,
        &[
            "BUTTON_A",
            "BUTTON_B",
            "BUTTON_C",
            "BUTTON_X",
            "BUTTON_Y",
            "BUTTON_Z",
            "BUTTON_L1",
            "BUTTON_R1",
            "BUTTON_L2",
            "BUTTON_R2",
            "BUTTON_THUMBL",
            "BUTTON_THUMBR",
            "BUTTON_START",
            "BUTTON_SELECT",
            "BUTTON_MODE",
            "ESCAPE",
            "FORWARD_DEL",
            "CTRL_LEFT",
            "CTRL_RIGHT",
            "CAPS_LOCK",
            "SCROLL_LOCK",
            "META_LEFT",
            "META_RIGHT",
        ],
    ),
    (122, &["MOVE_HOME", "MOVE_END", "INSERT"]),
    (
        131,
        &[
            "F1",
            "F2",
            "F3",
            "F4",
            "F5",
            "F6",
            "F7",
            "F8",
            "F9",
            "F10",
            "F11",
            "F12",
            "NUM_LOCK",
            "NUMPAD_0",
            "NUMPAD_1",
            "NUMPAD_2",
            "NUMPAD_3",
            "NUMPAD_4",
            "NUMPAD_5",
            "NUMPAD_6",
            "NUMPAD_7",
            "NUMPAD_8",
            "NUMPAD_9",
            "NUMPAD_DIVIDE",
            "NUMPAD_MULTIPLY",
            "NUMPAD_SUBTRACT",
            "NUMPAD_ADD",
            "NUMPAD_DOT",
            "NUMPAD_COMMA",
            "NUMPAD_ENTER",
            "NUMPAD_EQUALS",
        ],
    ),
    (
        188,
        &[
            "BUTTON_1",
            "BUTTON_2",
            "BUTTON_3",
            "BUTTON_4",
            "BUTTON_5",
            "BUTTON_6",
            "BUTTON_7",
            "BUTTON_8",
            "BUTTON_9",
            "BUTTON_10",
            "BUTTON_11",
            "BUTTON_12",
            "BUTTON_13",
            "BUTTON_14",
            "BUTTON_15",
            "BUTTON_16",
        ],
    ),
    (
        MOUSE_LEFT,
        &[
            "MOUSE_LEFT",
            "MOUSE_RIGHT",
            "MOUSE_MIDDLE",
            "MOUSE_BACK",
            "MOUSE_FORWARD",
        ],
    ),
];

/// `key`'s `KEYCODE_*` name without the prefix, when it has one here.
pub(super) fn name(key: i32) -> Option<&'static str> {
    RUNS.iter().find_map(|&(first, names)| {
        let i = usize::try_from(key.checked_sub(first)?).ok()?;
        names.get(i).copied()
    })
}

/// The key code a layout names `text`: a name, or `#` and a positive number.
pub(super) fn code(text: &str) -> Option<i32> {
    for &(first, names) in RUNS {
        if let Some(i) = names.iter().position(|n| *n == text) {
            return Some(first + i as i32);
        }
    }
    text.strip_prefix('#')?.parse().ok().filter(|k| *k > 0)
}

/// What is printed on the key named `name`, for the keys whose `KEYCODE_*` name says
/// something else: the punctuation keys (as a US keyboard prints them), and the two keys
/// Android names after what they delete.
fn printed(name: &str) -> Option<&'static str> {
    Some(match name {
        // With its other glyph: a backquote alone is too small to make out on a marker.
        "GRAVE" => "` ~",
        "MINUS" => "-",
        "EQUALS" => "=",
        "LEFT_BRACKET" => "[",
        "RIGHT_BRACKET" => "]",
        "BACKSLASH" => "\\",
        "SEMICOLON" => ";",
        "APOSTROPHE" => "'",
        "SLASH" => "/",
        "COMMA" => ",",
        "PERIOD" => ".",
        "STAR" => "*",
        "POUND" => "#",
        "DEL" => "Backspace",
        "FORWARD_DEL" => "Delete",
        "NUMPAD_DIVIDE" => "Numpad /",
        "NUMPAD_MULTIPLY" => "Numpad *",
        "NUMPAD_SUBTRACT" => "Numpad -",
        "NUMPAD_ADD" => "Numpad +",
        "NUMPAD_DOT" => "Numpad .",
        "NUMPAD_COMMA" => "Numpad ,",
        "NUMPAD_EQUALS" => "Numpad =",
        _ => return None,
    })
}

/// What a marker shows for `key`: "A", "Space", "Up", "Pad A", "Shift Left", "LMB", "Mouse Back",
/// a punctuation key as it is printed ("` ~", "["); "Key 300" for a code without a name.
pub fn key_label(key: i32) -> String {
    let Some(name) = name(key) else {
        return format!("Key {key}");
    };
    if let Some(printed) = printed(name) {
        return printed.into();
    }
    // A marker has room for a short word a line: the mouse buttons by their usual initials.
    match key {
        MOUSE_LEFT => return "LMB".into(),
        MOUSE_RIGHT => return "RMB".into(),
        MOUSE_MIDDLE => return "MMB".into(),
        _ => {}
    }
    let (prefix, rest) = if let Some(rest) = name.strip_prefix("BUTTON_") {
        ("Pad ", rest)
    } else if let Some(rest) = name.strip_prefix("DPAD_") {
        ("", rest)
    } else {
        ("", name)
    };
    // Words in title case; a letter, a digit or a short code (F1, L1) stays as it is.
    let words: Vec<String> = rest
        .split('_')
        .map(|w| {
            let short = w.len() <= 2 && w.chars().any(|c| c.is_ascii_digit());
            if w.len() == 1 || short {
                w.to_owned()
            } else {
                w[..1].to_owned() + &w[1..].to_ascii_lowercase()
            }
        })
        .collect();
    format!("{prefix}{}", words.join(" "))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mouse_buttons_are_triggers() {
        assert_eq!(mouse_trigger(0x110), Some(MOUSE_LEFT));
        assert_eq!(mouse_trigger(0x111), Some(MOUSE_RIGHT));
        assert_eq!(mouse_trigger(0x112), Some(MOUSE_MIDDLE));
        assert_eq!(mouse_trigger(0x116), Some(MOUSE_BACK));
        assert_eq!(mouse_trigger(0x115), Some(MOUSE_FORWARD));
        assert_eq!(mouse_trigger(0x120), None);
        assert_eq!(name(MOUSE_MIDDLE), Some("MOUSE_MIDDLE"));
        assert_eq!(code("MOUSE_FORWARD"), Some(MOUSE_FORWARD));
        assert_eq!(key_label(MOUSE_LEFT), "LMB");
        assert_eq!(key_label(MOUSE_MIDDLE), "MMB");
        assert_eq!(key_label(MOUSE_FORWARD), "Mouse Forward");
    }

    #[test]
    fn names_follow_keyevent() {
        // Spot checks against KeyEvent.KEYCODE_* across every run.
        for (key, n) in [
            (4, "BACK"),
            (7, "0"),
            (23, "DPAD_CENTER"),
            (29, "A"),
            (54, "Z"),
            (62, "SPACE"),
            (66, "ENTER"),
            (76, "SLASH"),
            (82, "MENU"),
            (93, "PAGE_DOWN"),
            (96, "BUTTON_A"),
            (110, "BUTTON_MODE"),
            (111, "ESCAPE"),
            (118, "META_RIGHT"),
            (124, "INSERT"),
            (131, "F1"),
            (142, "F12"),
            (144, "NUMPAD_0"),
            (161, "NUMPAD_EQUALS"),
            (188, "BUTTON_1"),
            (203, "BUTTON_16"),
        ] {
            assert_eq!(name(key), Some(n));
            assert_eq!(code(n), Some(key));
        }
        assert_eq!(name(63), None);
        assert_eq!(code("#63"), Some(63));
        assert_eq!(code("63"), None);
        assert_eq!(code("#-4"), None);
    }

    #[test]
    fn labels_are_short() {
        assert_eq!(key_label(29), "A");
        assert_eq!(key_label(8), "1");
        assert_eq!(key_label(62), "Space");
        assert_eq!(key_label(19), "Up");
        assert_eq!(key_label(59), "Shift Left");
        assert_eq!(key_label(131), "F1");
        assert_eq!(key_label(96), "Pad A");
        assert_eq!(key_label(102), "Pad L1");
        assert_eq!(key_label(108), "Pad Start");
        assert_eq!(key_label(145), "Numpad 1");
        assert_eq!(key_label(300), "Key 300");
    }

    #[test]
    fn punctuation_keys_show_what_is_printed_on_them() {
        for (name, label) in [
            ("GRAVE", "` ~"),
            ("MINUS", "-"),
            ("EQUALS", "="),
            ("LEFT_BRACKET", "["),
            ("RIGHT_BRACKET", "]"),
            ("BACKSLASH", "\\"),
            ("SEMICOLON", ";"),
            ("APOSTROPHE", "'"),
            ("SLASH", "/"),
            ("COMMA", ","),
            ("PERIOD", "."),
            ("STAR", "*"),
            ("POUND", "#"),
            ("NUMPAD_ADD", "Numpad +"),
            ("NUMPAD_DIVIDE", "Numpad /"),
            // Android's DEL is the Backspace key.
            ("DEL", "Backspace"),
            ("FORWARD_DEL", "Delete"),
        ] {
            assert_eq!(key_label(code(name).unwrap()), label, "{name}");
        }
        assert_eq!(printed("NUMPAD_ENTER"), None);
    }
}
