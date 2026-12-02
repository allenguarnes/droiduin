//! Key mapping: an app's layout of keys bound to points of its window, for games made for
//! touchscreens. Pressing a bound key touches its point (the runtime makes the touch).
//!
//! A [`KeyLayout`] is the content area's aspect ratio it was made at and its [`KeyTap`]s: a
//! trigger (an Android key code: a keyboard key, or a game controller's button) and a point
//! as fractions (0..1) of the content area. A trigger has one point. While the app's key
//! mapping is on, its window is locked to that ratio, so the fractions stay where the user
//! put them.
//!
//! In the permissions file a layout is one readable value, the ratio then each tap as
//! `KEY@x,y`, keys by their `KeyEvent.KEYCODE_*` name without the prefix (`#` and the number
//! for a code without a name here):
//!
//! ```toml
//! key_layout = "9:16 A@0.25,0.8 SPACE@0.5,0.9 BUTTON_A@0.8,0.75"
//! ```
//!
//! Spec: AOSP `KeyEvent` (`KEYCODE_*`).

use std::fmt::Write as _;

/// One key bound to one point.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct KeyTap {
    /// The trigger: an Android key code (`KeyEvent.KEYCODE_*`).
    pub key: i32,
    /// The point, fractions of the content area's width and height.
    pub x: f32,
    pub y: f32,
}

/// An app's bound keys, and the content area's shape (width : height) they were placed at.
#[derive(Debug, Clone, PartialEq)]
pub struct KeyLayout {
    pub ratio: (u32, u32),
    pub taps: Vec<KeyTap>,
}

impl KeyLayout {
    /// The layout `text` holds; `None` when its ratio is missing or malformed. Taps that
    /// don't parse are dropped, and a key bound twice keeps its last point.
    pub fn parse(text: &str) -> Option<KeyLayout> {
        let mut tokens = text.split_whitespace();
        let (w, h) = tokens.next()?.split_once(':')?;
        let ratio = (w.parse().ok()?, h.parse().ok()?);
        if ratio.0 == 0 || ratio.1 == 0 {
            return None;
        }
        let mut layout = KeyLayout {
            ratio,
            taps: Vec::new(),
        };
        for token in tokens {
            let tap = (|| {
                let (key, at) = token.split_once('@')?;
                let (x, y) = at.split_once(',')?;
                let (x, y): (f32, f32) = (x.parse().ok()?, y.parse().ok()?);
                (x.is_finite() && y.is_finite()).then_some((code(key)?, x, y))
            })();
            if let Some((key, x, y)) = tap {
                layout.bind(key, x, y);
            }
        }
        Some(layout)
    }

    /// The value [`Self::parse`] reads back.
    pub fn format(&self) -> String {
        let mut out = format!("{}:{}", self.ratio.0, self.ratio.1);
        for t in &self.taps {
            out.push(' ');
            match name(t.key) {
                Some(n) => out.push_str(n),
                None => {
                    let _ = write!(out, "#{}", t.key);
                }
            }
            let _ = write!(out, "@{},{}", fraction(t.x), fraction(t.y));
        }
        out
    }

    /// Binds `key` to the point (`x`, `y`), clamped into the content area; a key already
    /// bound moves there.
    pub fn bind(&mut self, key: i32, x: f32, y: f32) {
        let tap = KeyTap {
            key,
            x: x.clamp(0.0, 1.0),
            y: y.clamp(0.0, 1.0),
        };
        match self.taps.iter_mut().find(|t| t.key == key) {
            Some(t) => *t = tap,
            None => self.taps.push(tap),
        }
    }

    /// The point `key` is bound to in a content area of `size`, in its units.
    pub fn point(&self, key: i32, size: (f32, f32)) -> Option<(f32, f32)> {
        let t = self.taps.iter().find(|t| t.key == key)?;
        Some((t.x * size.0, t.y * size.1))
    }
}

/// A fraction with four decimals at most (a tenth of a px on a 1000 px side).
fn fraction(v: f32) -> String {
    let s = format!("{v:.4}");
    let s = s.trim_end_matches('0').trim_end_matches('.');
    s.to_owned()
}

/// Android key codes by `KEYCODE_*` name: runs of consecutive codes from their first.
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
];

/// `key`'s `KEYCODE_*` name without the prefix, when it has one here.
fn name(key: i32) -> Option<&'static str> {
    RUNS.iter().find_map(|&(first, names)| {
        let i = usize::try_from(key.checked_sub(first)?).ok()?;
        names.get(i).copied()
    })
}

/// The key code a layout names `text`: a name, or `#` and a positive number.
fn code(text: &str) -> Option<i32> {
    for &(first, names) in RUNS {
        if let Some(i) = names.iter().position(|n| *n == text) {
            return Some(first + i as i32);
        }
    }
    text.strip_prefix('#')?.parse().ok().filter(|k| *k > 0)
}

/// What a marker shows for `key`: "A", "Space", "Up", "Pad A", "Shift Left"; "Key 300" for a
/// code without a name.
pub fn key_label(key: i32) -> String {
    let Some(name) = name(key) else {
        return format!("Key {key}");
    };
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
    fn a_layout_reads_back_as_written() {
        let text = "9:16 A@0.25,0.8 SPACE@0.5,0.9 BUTTON_A@0.8125,0.75 #300@1,0";
        let layout = KeyLayout::parse(text).unwrap();
        assert_eq!(layout.ratio, (9, 16));
        let keys: Vec<i32> = layout.taps.iter().map(|t| t.key).collect();
        assert_eq!(keys, [29, 62, 96, 300]);
        assert_eq!((layout.taps[2].x, layout.taps[2].y), (0.8125, 0.75));
        assert_eq!(layout.format(), text);
        assert_eq!(KeyLayout::parse("16:9").unwrap().format(), "16:9");
    }

    #[test]
    fn a_broken_layout_keeps_what_parses() {
        // No ratio: no layout.
        assert_eq!(KeyLayout::parse(""), None);
        assert_eq!(KeyLayout::parse("A@0.5,0.5"), None);
        assert_eq!(KeyLayout::parse("0:16 A@0.5,0.5"), None);
        // Unknown names and broken points are dropped; points are clamped into the area.
        let layout = KeyLayout::parse("3:4 NOPE@0.1,0.1 A@x,0.5 B@0.5 C@1.5,-2 D@nan,0").unwrap();
        assert_eq!(layout.format(), "3:4 C@1,0");
    }

    #[test]
    fn a_key_has_one_point() {
        let mut layout = KeyLayout::parse("9:16 A@0.1,0.1 B@0.2,0.2 A@0.3,0.3").unwrap();
        assert_eq!(layout.format(), "9:16 A@0.3,0.3 B@0.2,0.2");
        layout.bind(30, 0.75, 0.5);
        assert_eq!(layout.format(), "9:16 A@0.3,0.3 B@0.75,0.5");
    }

    #[test]
    fn points_scale_with_the_content() {
        let layout = KeyLayout::parse("9:16 A@0.25,0.75").unwrap();
        assert_eq!(layout.point(29, (400.0, 800.0)), Some((100.0, 600.0)));
        assert_eq!(layout.point(29, (1080.0, 1920.0)), Some((270.0, 1440.0)));
        assert_eq!(layout.point(30, (400.0, 800.0)), None);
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
}
