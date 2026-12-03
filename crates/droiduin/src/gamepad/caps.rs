//! What an evdev node can report (its keys, absolute axes, force feedback and identity), and
//! the one test of
//! whether Droiduin may read it at all: [`Caps::is_game_controller`].
//!
//! Caps come from sysfs (`/sys/class/input/eventN/device`, read without opening the node),
//! then from the opened node's own `EVIOCG*` ioctls ([`super::node`]); between processes
//! (the sandbox host to the app) and from the test hook they travel as text
//! ([`Caps::to_text`], [`Caps::parse`]). Spec: linux/input-event-codes.h, linux/input.h.

/// `KEY_CNT`: key and button codes are below it.
const KEY_CNT: usize = 0x300;
/// `ABS_CNT`.
pub(crate) const ABS_CNT: usize = 0x40;
/// `ABS_MT_SLOT`: from here on, multi-touch axes (a touch screen or touchpad).
const ABS_MT_SLOT: usize = 0x2f;
/// `FF_CNT`.
pub(crate) const FF_CNT: usize = 0x80;
/// `FF_RUMBLE`: the force feedback effect Android plays (AOSP EventHub's vibrator class).
const FF_RUMBLE: usize = 0x50;

/// `input_absinfo`.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(crate) struct AbsInfo {
    pub(crate) min: i32,
    pub(crate) max: i32,
    pub(crate) fuzz: i32,
    pub(crate) flat: i32,
    pub(crate) resolution: i32,
}

#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Caps {
    pub(crate) name: String,
    /// `uniq`: a serial number or Bluetooth address, often empty.
    pub(crate) uniq: String,
    pub(crate) bus: u16,
    pub(crate) vendor: u16,
    pub(crate) product: u16,
    pub(crate) version: u16,
    /// `EV_KEY` codes, one bit each.
    pub(crate) keys: [u64; KEY_CNT / 64],
    /// `EV_ABS` axes the node has; the info is zero until read from the open node.
    pub(crate) abs: [Option<AbsInfo>; ABS_CNT],
    /// `EV_REL` codes, one bit each.
    pub(crate) rel: u64,
    /// `EV_FF` effects and features, one bit each.
    pub(crate) ff: u128,
}

impl Default for Caps {
    fn default() -> Caps {
        Caps {
            name: String::new(),
            uniq: String::new(),
            bus: 0,
            vendor: 0,
            product: 0,
            version: 0,
            keys: [0; KEY_CNT / 64],
            abs: [None; ABS_CNT],
            rel: 0,
            ff: 0,
        }
    }
}

/// `KEY_ESC..=KEY_F12`: every key that types, edits or chords on a keyboard.
const KEYBOARD_KEYS: (usize, usize) = (1, 88);
/// `BTN_MISC..BTN_MOUSE`, `BTN_JOYSTICK..BTN_DIGI`: AOSP EventHub's gamepad buttons.
const GAMEPAD_BUTTONS: [(usize, usize); 2] = [(0x100, 0x10f), (0x120, 0x13f)];
/// `BTN_MOUSE..BTN_JOYSTICK` (mouse buttons), `BTN_DIGI..BTN_WHEEL` (pens, touch, fingers).
const POINTER_BUTTONS: [(usize, usize); 2] = [(0x110, 0x11f), (0x140, 0x14f)];

impl Caps {
    pub(crate) fn has_key(&self, code: usize) -> bool {
        code < KEY_CNT && self.keys[code / 64] & (1 << (code % 64)) != 0
    }

    fn any_key(&self, (first, last): (usize, usize)) -> bool {
        (first..=last).any(|c| self.has_key(c))
    }

    /// Whether the node is a game controller and nothing else, the only nodes Droiduin ever
    /// reads: gamepad or joystick buttons (as AOSP EventHub counts them) and an absolute axis,
    /// with no keyboard key, no mouse, pen or touch button, no relative axis (a mouse) and no
    /// multi-touch axis. A keyboard or pointing device would let an app log what the user
    /// types and does in other windows; this is that boundary.
    pub(crate) fn is_game_controller(&self) -> bool {
        GAMEPAD_BUTTONS.iter().any(|&r| self.any_key(r))
            && self.abs[..ABS_MT_SLOT].iter().any(Option::is_some)
            && !self.any_key(KEYBOARD_KEYS)
            && !POINTER_BUTTONS.iter().any(|&r| self.any_key(r))
            && self.rel == 0
            && self.abs[ABS_MT_SLOT..].iter().all(Option::is_none)
    }

    /// Sets the bits of a sysfs capability mask (`capabilities/key`): hex words of the
    /// kernel's `unsigned long`, most significant first, separated by spaces.
    pub(crate) fn sysfs_bits(mask: &str, mut set: impl FnMut(usize)) {
        for (word, hex) in mask.split_whitespace().rev().enumerate() {
            let Ok(bits) = u64::from_str_radix(hex, 16) else {
                continue;
            };
            for bit in 0..64 {
                if bits & (1 << bit) != 0 {
                    set(word * 64 + bit);
                }
            }
        }
    }

    /// Whether the node can rumble (AOSP EventHub's `InputDeviceClass::VIBRATOR`).
    pub(crate) fn has_rumble(&self) -> bool {
        self.ff & (1 << FF_RUMBLE) != 0
    }

    pub(crate) fn set_ff(&mut self, code: usize) {
        if code < FF_CNT {
            self.ff |= 1 << code;
        }
    }

    pub(crate) fn set_key(&mut self, code: usize) {
        if code < KEY_CNT {
            self.keys[code / 64] |= 1 << (code % 64);
        }
    }

    /// The text form: one `field value` line each (`abs` once per axis, `key`/`rel`/`ff`
    /// codes in hex). Names lose control characters, so each field stays on its line.
    pub(crate) fn to_text(&self) -> String {
        use std::fmt::Write as _;
        let clean = |s: &str| s.replace(|c: char| c.is_control(), " ");
        let mut t = format!(
            "name {}\nuniq {}\nid {:x} {:x} {:x} {:x}\nkey",
            clean(&self.name),
            clean(&self.uniq),
            self.bus,
            self.vendor,
            self.product,
            self.version
        );
        for code in (0..KEY_CNT).filter(|&c| self.has_key(c)) {
            let _ = write!(t, " {code:x}");
        }
        t.push_str("\nrel");
        for code in (0..64).filter(|c| self.rel & (1 << c) != 0) {
            let _ = write!(t, " {code:x}");
        }
        t.push_str("\nff");
        for code in (0..FF_CNT).filter(|c| self.ff & (1 << c) != 0) {
            let _ = write!(t, " {code:x}");
        }
        for (code, a) in self.abs.iter().enumerate() {
            if let Some(a) = a {
                let _ = write!(
                    t,
                    "\nabs {code:x} {} {} {} {} {}",
                    a.min, a.max, a.fuzz, a.flat, a.resolution
                );
            }
        }
        t.push('\n');
        t
    }

    /// Reads [`Caps::to_text`]'s form; unknown lines are skipped.
    pub(crate) fn parse(text: &str) -> Caps {
        let mut caps = Caps::default();
        let hex = |s: &str| u16::from_str_radix(s, 16).unwrap_or(0);
        for line in text.lines() {
            let (field, value) = line.split_once(' ').unwrap_or((line, ""));
            let mut words = value.split_whitespace();
            match field {
                "name" => caps.name = value.to_owned(),
                "uniq" => caps.uniq = value.to_owned(),
                "id" => {
                    let mut next = || words.next().map_or(0, hex);
                    (caps.bus, caps.vendor, caps.product, caps.version) =
                        (next(), next(), next(), next());
                }
                "key" => words.for_each(|w| caps.set_key(hex(w).into())),
                "rel" => {
                    words.for_each(|w| caps.rel |= 1u64.checked_shl(hex(w).into()).unwrap_or(0))
                }
                "ff" => words.for_each(|w| caps.set_ff(hex(w).into())),
                "abs" => {
                    let code: usize = words.next().map_or(ABS_CNT, |w| hex(w).into());
                    let mut next = || words.next().and_then(|w| w.parse().ok()).unwrap_or(0);
                    if code < ABS_CNT {
                        caps.abs[code] = Some(AbsInfo {
                            min: next(),
                            max: next(),
                            fuzz: next(),
                            flat: next(),
                            resolution: next(),
                        });
                    }
                }
                _ => {}
            }
        }
        caps
    }
}

/// An Xbox 360 pad as xpad reports it.
#[cfg(test)]
pub(crate) const XBOX: &str = "name Microsoft X-Box 360 pad\nuniq \nid 3 45e 28e 114\n\
        key 130 131 133 134 136 137 13a 13b 13c 13d 13e\nrel\n\
        abs 0 -32768 32767 16 128 0\nabs 1 -32768 32767 16 128 0\nabs 2 0 255 0 0 0\n\
        abs 3 -32768 32767 16 128 0\nabs 4 -32768 32767 16 128 0\nabs 5 0 255 0 0 0\n\
        abs 10 -1 1 0 0 0\nabs 11 -1 1 0 0 0\n";

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn text_round_trips() {
        let caps = Caps::parse(XBOX);
        assert_eq!(caps.name, "Microsoft X-Box 360 pad");
        assert_eq!((caps.bus, caps.vendor, caps.product), (3, 0x45e, 0x28e));
        assert!(caps.has_key(0x130) && !caps.has_key(0x132));
        assert_eq!(caps.abs[0x10].map(|a| a.min), Some(-1));
        assert_eq!(Caps::parse(&caps.to_text()), caps);
        assert!(!caps.has_rumble());
        // FF_RUMBLE, FF_PERIODIC, FF_GAIN, as xpad reports them.
        let caps = Caps::parse(&format!("{XBOX}ff 50 51 60\n"));
        assert!(caps.has_rumble() && caps.is_game_controller());
        assert_eq!(caps.ff.count_ones(), 3);
        assert_eq!(Caps::parse(&caps.to_text()), caps);
        assert!(!Caps::parse(&format!("{XBOX}ff 51 60\n")).has_rumble());
    }

    #[test]
    fn game_controllers_only() {
        assert!(Caps::parse(XBOX).is_game_controller());
        let with = |line: &str| Caps::parse(&format!("{XBOX}{line}\n")).is_game_controller();
        // A keyboard key (KEY_A), a mouse button, a pen, a mouse's motion, touch axes.
        assert!(!with("key 1e"));
        assert!(!with("key 1"));
        assert!(!with("key 110"));
        assert!(!with("key 14a"));
        assert!(!with("rel 0"));
        assert!(!with("abs 35 0 100 0 0 0"));
        // Buttons a pad may have beyond the gamepad range keep it a pad (KEY_BACK, KEY_RECORD).
        assert!(with("key 9e a7"));
        // A keyboard: keys but no gamepad buttons or axes.
        assert!(!Caps::parse("key 1 2 3 1e 1f\n").is_game_controller());
        // A pad's motion sensors: axes, no buttons.
        assert!(!Caps::parse("abs 0 -100 100 0 0 0\n").is_game_controller());
        // Buttons but no axis.
        assert!(!Caps::parse("key 130 131\n").is_game_controller());
    }

    #[test]
    fn sysfs_masks() {
        let mut caps = Caps::default();
        // KEY_ESC (word 0, bit 1) and BTN_SOUTH (0x130: word 4, bit 48), as sysfs lists them.
        Caps::sysfs_bits("1000000000000 0 0 0 2", |c| caps.set_key(c));
        assert!(caps.has_key(1) && caps.has_key(0x130));
        assert_eq!(caps.keys.iter().map(|w| w.count_ones()).sum::<u32>(), 2);
        // capabilities/ff of an xpad pad: FF_RUMBLE, FF_PERIODIC, FF_SQUARE, FF_TRIANGLE,
        // FF_SINE (word 1, bits 16, 17, 24, 25, 26) and FF_GAIN (word 1, bit 32).
        let mut caps = Caps::default();
        Caps::sysfs_bits("107030000 0", |c| caps.set_ff(c));
        assert!(caps.has_rumble());
        assert_eq!(caps.ff.count_ones(), 6);
    }
}
