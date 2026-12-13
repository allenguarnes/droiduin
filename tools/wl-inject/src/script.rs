//! The step language: one command per line, whitespace-separated arguments,
//! `"..."` quoting (with `\"`, `\\`, `\n`, `\t` escapes). Lines starting
//! with `#` are comments.
//! Coordinates are output pixels.

use std::path::PathBuf;

use regex::Regex;

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Button {
    Left,
    Right,
    Middle,
    /// The side (thumb) button browsers use as Back.
    Side,
}

impl Button {
    /// The evdev button code (`linux/input-event-codes.h`).
    pub fn code(self) -> u32 {
        match self {
            Button::Left => 0x110,
            Button::Right => 0x111,
            Button::Middle => 0x112,
            Button::Side => 0x113,
        }
    }
}

#[derive(Debug)]
pub enum Step {
    Move(i32, i32),
    Click(i32, i32, Button),
    Down(i32, i32),
    Up,
    /// A left-button drag over `ms`, `hz` motion events a second (a mouse reports at
    /// 125-1000 Hz); a fast one ends in a fling.
    Drag {
        from: (i32, i32),
        to: (i32, i32),
        ms: u64,
        hz: u64,
    },
    /// A two-finger touchpad scroll at (`x`, `y`): `d` output px of finger-source axis
    /// motion (vertical, or `horizontal`; positive: down, right) over `ms` at `hz` events a
    /// second, then an axis stop (the fingers lift).
    Swipe {
        x: i32,
        y: i32,
        d: i32,
        horizontal: bool,
        ms: u64,
        hz: u64,
    },
    Scroll {
        x: i32,
        y: i32,
        dx: i32,
        dy: i32,
    },
    Key(String),
    KeyDown(String),
    KeyUp(String),
    Hold(String, u64),
    Type(String),
    /// Uploads a keymap of the comma-separated xkb layouts (`us,fr(azerty)`), one group each.
    Keymap(String),
    /// Makes the keymap's layout (group, from 0) the active one, as a layout switch does.
    Layout(u32),
    Wait(u64),
    WaitLog(Regex, u64),
    WaitExit(u64),
    Screenshot(PathBuf),
    /// Runs a host command (no shell) and waits for it; fails unless it exits 0. For test
    /// drivers that act outside the session between steps (e.g. asking the app for a dump).
    Run(Vec<String>),
    Resize(i32, i32),
    /// Output scale (wl_output.scale / fractional scale), as `--scale` sets at start.
    Scale(f64),
    /// The output pixel is the color, within `tol` per channel. With `ms` > 0 it is captured
    /// again until it is (or the ms pass): for a change the steps before started, in place of
    /// a fixed `wait` before a single check.
    ExpectPixel {
        x: i32,
        y: i32,
        rgb: [u8; 3],
        tol: u8,
        ms: u64,
    },
    /// Sets cage's selection (clipboard) to the text, as another client.
    ClipboardSet(String),
    /// Waits up to the ms for cage's selection to be the text.
    ExpectClipboard(String, u64),
    /// Whether an idle inhibitor holds back an idle timeout of the ms (`on`), or not.
    ExpectIdleInhibit(bool, u64),
    /// Whether later screenshots and pixel checks include the cursor (`on`); off at start.
    Cursor(bool),
    /// Enables (`on`) or disables the output: with it off, no surface is on screen and cage
    /// sends no frame callbacks (a hidden window).
    Output(bool),
    /// Asks cage to close the activated toplevel (else the newest), as Alt+F4 or a taskbar's
    /// Close does: cage sends it `xdg_toplevel.close`.
    CloseWindow,
}

/// A parsed step and the 1-based line it came from (for error messages).
pub struct Line {
    pub number: usize,
    pub text: String,
    pub step: Step,
}

/// Parses a script; blank lines and comments are skipped.
pub fn parse(src: &str) -> Result<Vec<Line>, String> {
    let mut out = Vec::new();
    for (i, text) in src.lines().enumerate() {
        if text.trim_start().starts_with('#') {
            continue;
        }
        let words = split(text).map_err(|e| format!("line {}: {e}", i + 1))?;
        if words.is_empty() {
            continue;
        }
        let step = parse_step(&words).map_err(|e| format!("line {}: {e}: {text}", i + 1))?;
        out.push(Line {
            number: i + 1,
            text: text.trim().to_string(),
            step,
        });
    }
    Ok(out)
}

fn parse_step(w: &[String]) -> Result<Step, String> {
    let args = &w[1..];
    let n = |i: usize| -> Result<i32, String> {
        let s = args.get(i).ok_or("missing argument")?;
        s.parse().map_err(|_| format!("not an integer: {s}"))
    };
    let ms = |i: usize, default: Option<u64>| -> Result<u64, String> {
        match (args.get(i), default) {
            (Some(s), _) => s.parse().map_err(|_| format!("not a duration in ms: {s}")),
            (None, Some(d)) => Ok(d),
            (None, None) => Err("missing duration".into()),
        }
    };
    let name = |i: usize| -> Result<String, String> {
        args.get(i)
            .cloned()
            .ok_or_else(|| "missing key name".into())
    };
    let (min, max, step) = match w[0].as_str() {
        "move" => (2, 2, Step::Move(n(0)?, n(1)?)),
        "click" => {
            let button = match args.get(2).map(String::as_str) {
                None | Some("left") => Button::Left,
                Some("right") => Button::Right,
                Some("middle") => Button::Middle,
                Some("side") => Button::Side,
                Some(b) => return Err(format!("unknown button: {b}")),
            };
            (2, 3, Step::Click(n(0)?, n(1)?, button))
        }
        "down" => (2, 2, Step::Down(n(0)?, n(1)?)),
        "up" => (0, 0, Step::Up),
        "drag" => (
            4,
            6,
            Step::Drag {
                from: (n(0)?, n(1)?),
                to: (n(2)?, n(3)?),
                ms: ms(4, Some(200))?,
                hz: ms(5, Some(60))?,
            },
        ),
        "swipe" | "hswipe" => (
            3,
            5,
            Step::Swipe {
                x: n(0)?,
                y: n(1)?,
                d: n(2)?,
                horizontal: w[0] == "hswipe",
                ms: ms(3, Some(200))?,
                hz: ms(4, Some(120))?,
            },
        ),
        "scroll" => (
            4,
            4,
            Step::Scroll {
                x: n(0)?,
                y: n(1)?,
                dx: n(2)?,
                dy: n(3)?,
            },
        ),
        "key" => (1, 1, Step::Key(name(0)?)),
        "keydown" => (1, 1, Step::KeyDown(name(0)?)),
        "keyup" => (1, 1, Step::KeyUp(name(0)?)),
        "hold" => (2, 2, Step::Hold(name(0)?, ms(1, None)?)),
        "type" => (
            1,
            1,
            Step::Type(args.first().cloned().ok_or("missing text")?),
        ),
        "keymap" => (
            1,
            1,
            Step::Keymap(args.first().cloned().ok_or("missing layouts")?),
        ),
        "layout" => (
            1,
            1,
            Step::Layout(
                args.first()
                    .and_then(|s| s.parse().ok())
                    .ok_or("layout: expected a group number")?,
            ),
        ),
        "wait" => (1, 1, Step::Wait(ms(0, None)?)),
        "clipboard-set" => (
            1,
            1,
            Step::ClipboardSet(args.first().cloned().ok_or("missing text")?),
        ),
        "expect-clipboard" => (
            1,
            2,
            Step::ExpectClipboard(
                args.first().cloned().ok_or("missing text")?,
                ms(1, Some(5_000))?,
            ),
        ),
        "expect-idle-inhibit" => {
            let on = match args.first().map(String::as_str) {
                Some("on") => true,
                Some("off") => false,
                _ => return Err("expect-idle-inhibit: on or off".into()),
            };
            (1, 2, Step::ExpectIdleInhibit(on, ms(1, Some(500))?))
        }
        "cursor" => {
            let on = match args.first().map(String::as_str) {
                Some("on") => true,
                Some("off") => false,
                _ => return Err("cursor: on or off".into()),
            };
            (1, 1, Step::Cursor(on))
        }
        "output" => {
            let on = match args.first().map(String::as_str) {
                Some("on") => true,
                Some("off") => false,
                _ => return Err("output: on or off".into()),
            };
            (1, 1, Step::Output(on))
        }
        "resize" => (2, 2, Step::Resize(n(0)?, n(1)?)),
        "close-window" => (0, 0, Step::CloseWindow),
        "scale" => (
            1,
            1,
            Step::Scale(
                args.first()
                    .and_then(|s| s.parse().ok())
                    .filter(|s: &f64| *s > 0.0)
                    .ok_or("scale: expected a positive number")?,
            ),
        ),
        "wait-log" => {
            let re = args.first().ok_or("missing regex")?;
            let re = Regex::new(re).map_err(|e| format!("bad regex: {e}"))?;
            (1, 2, Step::WaitLog(re, ms(1, Some(10_000))?))
        }
        "wait-exit" => (0, 1, Step::WaitExit(ms(0, Some(10_000))?)),
        "run" => (1, usize::MAX, Step::Run(args.to_vec())),
        "screenshot" => (
            1,
            1,
            Step::Screenshot(args.first().ok_or("missing path")?.into()),
        ),
        "expect-pixel" => {
            let hex = args.get(2).ok_or("missing color")?;
            let rgb = parse_color(hex).ok_or_else(|| format!("not a #RRGGBB color: {hex}"))?;
            let tol = match args.get(3) {
                Some(t) => t
                    .parse()
                    .map_err(|_| format!("not a tolerance 0-255: {t}"))?,
                None => 0,
            };
            (
                3,
                5,
                Step::ExpectPixel {
                    x: n(0)?,
                    y: n(1)?,
                    rgb,
                    tol,
                    ms: ms(4, Some(0))?,
                },
            )
        }
        c => return Err(format!("unknown command {c}")),
    };
    if args.len() < min || args.len() > max {
        return Err(format!("{} takes {min}..={max} arguments", w[0]));
    }
    Ok(step)
}

fn parse_color(s: &str) -> Option<[u8; 3]> {
    let hex = s.strip_prefix('#')?;
    if hex.len() != 6 {
        return None;
    }
    let v = u32::from_str_radix(hex, 16).ok()?;
    Some([(v >> 16) as u8, (v >> 8) as u8, v as u8])
}

/// Splits a line into words; `"..."` is one word with escapes resolved.
fn split(line: &str) -> Result<Vec<String>, String> {
    let mut words = Vec::new();
    let mut chars = line.chars().peekable();
    loop {
        while chars.next_if(|c| c.is_whitespace()).is_some() {}
        match chars.peek() {
            None => return Ok(words),
            Some('"') => {
                chars.next();
                let mut w = String::new();
                loop {
                    match chars.next() {
                        None => return Err("unterminated string".into()),
                        Some('"') => break,
                        Some('\\') => w.push(match chars.next() {
                            Some('n') => '\n',
                            Some('t') => '\t',
                            Some(c @ ('"' | '\\')) => c,
                            Some(c) => return Err(format!("unknown escape \\{c}")),
                            None => return Err("unterminated string".into()),
                        }),
                        Some(c) => w.push(c),
                    }
                }
                words.push(w);
            }
            Some(_) => {
                let mut w = String::new();
                while let Some(c) = chars.next_if(|c| !c.is_whitespace()) {
                    w.push(c);
                }
                words.push(w);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn one(src: &str) -> Step {
        let mut v = parse(src).unwrap();
        assert_eq!(v.len(), 1);
        v.pop().unwrap().step
    }

    #[test]
    fn parses_every_command() {
        let src = r##"
            # comment
            move 1 2
            click 3 4
            click 3 4 right
            down 5 6
            up
            drag 1 2 3 4
            drag 1 2 3 4 50
            drag 1 2 3 4 50 500
            swipe 10 20 -300
            scroll 10 20 0 -3
            key Return
            keydown Shift_L
            keyup Shift_L
            hold a 600
            type "say \"hi\"\n"
            wait 100
            wait-log "D/Input: click [0-9]+" 5000
            wait-exit
            screenshot out/a.png
            expect-pixel 640 360 #1a2B3c 4
            expect-pixel 1 2 #ffffff 0 3000
            clipboard-set "from host"
            expect-clipboard copied 2000
            expect-idle-inhibit on 300
        "##;
        let lines = parse(src).unwrap();
        assert_eq!(lines.len(), 24);
        assert_eq!(lines[0].number, 3);
        assert!(matches!(lines[2].step, Step::Click(3, 4, Button::Right)));
        assert!(matches!(
            lines[5].step,
            Step::Drag {
                ms: 200,
                hz: 60,
                ..
            }
        ));
        assert!(matches!(
            lines[7].step,
            Step::Drag {
                ms: 50,
                hz: 500,
                ..
            }
        ));
        assert!(matches!(
            lines[8].step,
            Step::Swipe {
                d: -300,
                horizontal: false,
                ms: 200,
                hz: 120,
                ..
            }
        ));
        assert!(matches!(lines[9].step, Step::Scroll { dx: 0, dy: -3, .. }));
        assert!(matches!(&lines[13].step, Step::Hold(k, 600) if k == "a"));
        assert!(matches!(&lines[14].step, Step::Type(t) if t == "say \"hi\"\n"));
        assert!(
            matches!(&lines[16].step, Step::WaitLog(re, 5000) if re.is_match("D/Input: click 12"))
        );
        assert!(matches!(lines[17].step, Step::WaitExit(10_000)));
        assert!(matches!(
            lines[19].step,
            Step::ExpectPixel {
                rgb: [0x1a, 0x2b, 0x3c],
                tol: 4,
                ms: 0,
                ..
            }
        ));
        assert!(matches!(
            lines[20].step,
            Step::ExpectPixel {
                tol: 0,
                ms: 3000,
                ..
            }
        ));
        assert!(matches!(&lines[21].step, Step::ClipboardSet(t) if t == "from host"));
        assert!(matches!(&lines[22].step, Step::ExpectClipboard(t, 2000) if t == "copied"));
        assert!(matches!(lines[23].step, Step::ExpectIdleInhibit(true, 300)));
    }

    #[test]
    fn defaults() {
        assert!(matches!(one("click 1 2"), Step::Click(1, 2, Button::Left)));
        assert!(matches!(one("wait-log x"), Step::WaitLog(_, 10_000)));
        assert!(matches!(one("run touch \"a b\""), Step::Run(a) if a == ["touch", "a b"]));
        assert!(parse("run").is_err());
        assert!(matches!(
            one("expect-clipboard x"),
            Step::ExpectClipboard(_, 5_000)
        ));
        assert!(matches!(
            one("expect-pixel 1 2 #ffffff"),
            Step::ExpectPixel { tol: 0, ms: 0, .. }
        ));
        assert!(matches!(one("type \"# not a comment\""), Step::Type(t) if t == "# not a comment"));
        assert!(matches!(
            one("expect-idle-inhibit off"),
            Step::ExpectIdleInhibit(false, 500)
        ));
        assert!(matches!(one("cursor on"), Step::Cursor(true)));
        assert!(matches!(one("output off"), Step::Output(false)));
        assert!(matches!(one("close-window"), Step::CloseWindow));
        assert!(parse("  # comment").unwrap().is_empty());
    }

    #[test]
    fn rejects_bad_input() {
        for bad in [
            "jump 1 2",
            "move 1",
            "move 1 2 3",
            "move x 2",
            "click 1 2 thumb",
            "up 1",
            "hold a",
            "type \"open",
            "type \"bad \\q\"",
            "wait-log \"(\"",
            "expect-pixel 1 2 fff",
            "expect-pixel 1 2 #ffffff 300",
            "expect-pixel 1 2 #ffffff 4 soon",
            "expect-pixel 1 2 #ffffff 4 100 7",
            "clipboard-set",
            "expect-clipboard x y",
            "expect-idle-inhibit",
            "expect-idle-inhibit maybe",
            "cursor",
            "cursor yes",
            "output",
        ] {
            assert!(parse(bad).is_err(), "accepted: {bad}");
        }
        let err = parse("move 1 2\nbogus").err().unwrap();
        assert!(err.starts_with("line 2:"), "{err}");
    }
}
