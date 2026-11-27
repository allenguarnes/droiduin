//! The virtual keyboard's xkb keymap (US, or the layouts a `keymap` step names): compiles it
//! with xkbcommon, maps keysym names and characters to evdev keycodes (in the first layout),
//! and tracks the modifier and layout state the virtual keyboard must report.

use xkbcommon::xkb;

/// Where a keysym lives in the keymap.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Key {
    /// evdev code (xkb keycode - 8).
    pub code: u32,
    /// Needs Shift (shift level 1).
    pub shift: bool,
}

pub struct Keymap {
    keymap: xkb::Keymap,
    state: xkb::State,
    shift: Key,
}

/// Serialized modifier state, as `zwp_virtual_keyboard_v1.modifiers` wants it.
pub struct Mods {
    pub depressed: u32,
    pub latched: u32,
    pub locked: u32,
    pub group: u32,
}

impl Keymap {
    /// Compiles `evdev/pc105/us` with explicit names, so `XKB_DEFAULT_*`
    /// from the environment can't change the layout.
    pub fn us() -> Result<Keymap, String> {
        Keymap::new("us")
    }

    /// Compiles `evdev/pc105` with `layouts`, comma-separated xkb layouts with optional
    /// variants (`us,fr(azerty)`), one group each.
    pub fn new(layouts: &str) -> Result<Keymap, String> {
        let (mut layout, mut variant) = (Vec::new(), Vec::new());
        for l in layouts.split(',') {
            let (name, v) = match l.split_once('(') {
                Some((name, v)) => (name, v.strip_suffix(')').ok_or("unclosed variant")?),
                None => (l, ""),
            };
            layout.push(name);
            variant.push(v);
        }
        let ctx = xkb::Context::new(xkb::CONTEXT_NO_FLAGS);
        let keymap = xkb::Keymap::new_from_names(
            &ctx,
            "evdev",
            "pc105",
            &layout.join(","),
            &variant.join(","),
            Some(String::new()),
            xkb::KEYMAP_COMPILE_NO_FLAGS,
        )
        .ok_or_else(|| format!("xkbcommon could not compile the {layouts} keymap"))?;
        let state = xkb::State::new(&keymap);
        let mut km = Keymap {
            keymap,
            state,
            shift: Key {
                code: 0,
                shift: false,
            },
        };
        km.shift = km.by_name("Shift_L")?;
        Ok(km)
    }

    /// The keymap text to upload (NUL-terminated, as the protocol requires).
    pub fn text(&self) -> String {
        let mut s = self.keymap.get_as_string(xkb::KEYMAP_FORMAT_TEXT_V1);
        s.push('\0');
        s
    }

    pub fn shift(&self) -> Key {
        self.shift
    }

    /// Looks up an xkb keysym name (`Return`, `a`, `F1`, ...).
    pub fn by_name(&self, name: &str) -> Result<Key, String> {
        let sym = xkb::keysym_from_name(name, xkb::KEYSYM_NO_FLAGS);
        if sym.raw() == xkb::keysyms::KEY_NoSymbol {
            return Err(format!("unknown keysym name {name}"));
        }
        self.find(sym)
            .ok_or_else(|| format!("keysym {name} is not on the us keymap"))
    }

    /// Looks up the key that types `c`.
    pub fn by_char(&self, c: char) -> Result<Key, String> {
        let sym = match c {
            '\n' => xkb::Keysym::from(xkb::keysyms::KEY_Return),
            '\t' => xkb::Keysym::from(xkb::keysyms::KEY_Tab),
            c => xkb::utf32_to_keysym(c as u32),
        };
        self.find(sym)
            .ok_or_else(|| format!("{c:?} is not on the us keymap"))
    }

    /// First key in layout 0 that produces `sym` at level 0 or 1 (Shift).
    fn find(&self, sym: xkb::Keysym) -> Option<Key> {
        let (min, max) = (
            self.keymap.min_keycode().raw(),
            self.keymap.max_keycode().raw(),
        );
        for level in 0..2 {
            for kc in min..=max {
                let syms = self.keymap.key_get_syms_by_level(kc.into(), 0, level);
                if syms.contains(&sym) {
                    return Some(Key {
                        code: kc - 8,
                        shift: level == 1,
                    });
                }
            }
        }
        None
    }

    /// Records a key press or release and returns the new modifier state.
    pub fn update(&mut self, code: u32, pressed: bool) -> Mods {
        let dir = if pressed {
            xkb::KeyDirection::Down
        } else {
            xkb::KeyDirection::Up
        };
        self.state.update_key((code + 8).into(), dir);
        self.mods()
    }

    /// Locks layout `group` (as a layout switch shortcut does) and returns the new state.
    pub fn lock_layout(&mut self, group: u32) -> Result<Mods, String> {
        if group >= self.keymap.num_layouts() {
            return Err(format!("the keymap has no layout {group}"));
        }
        let m = self.mods();
        self.state
            .update_mask(m.depressed, m.latched, m.locked, 0, 0, group);
        Ok(self.mods())
    }

    fn mods(&self) -> Mods {
        Mods {
            depressed: self.state.serialize_mods(xkb::STATE_MODS_DEPRESSED),
            latched: self.state.serialize_mods(xkb::STATE_MODS_LATCHED),
            locked: self.state.serialize_mods(xkb::STATE_MODS_LOCKED),
            group: self.state.serialize_layout(xkb::STATE_LAYOUT_EFFECTIVE),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn looks_up_us_keys() {
        let mut km = Keymap::us().unwrap();
        // evdev codes from linux/input-event-codes.h.
        assert_eq!(
            km.by_name("a").unwrap(),
            Key {
                code: 30,
                shift: false
            }
        );
        assert_eq!(
            km.by_name("Return").unwrap(),
            Key {
                code: 28,
                shift: false
            }
        );
        assert_eq!(
            km.by_name("Escape").unwrap(),
            Key {
                code: 1,
                shift: false
            }
        );
        assert_eq!(
            km.by_name("F1").unwrap(),
            Key {
                code: 59,
                shift: false
            }
        );
        assert_eq!(
            km.by_char('A').unwrap(),
            Key {
                code: 30,
                shift: true
            }
        );
        assert_eq!(
            km.by_char('!').unwrap(),
            Key {
                code: 2,
                shift: true
            }
        );
        assert_eq!(
            km.by_char(' ').unwrap(),
            Key {
                code: 57,
                shift: false
            }
        );
        assert!(km.by_name("NoSuchKey").is_err());
        assert!(km.by_char('é').is_err());
        let shift = km.shift().code;
        assert_ne!(km.update(shift, true).depressed, 0);
        assert_eq!(km.update(shift, false).depressed, 0);
        assert!(km.text().ends_with('\0'));
    }

    #[test]
    fn locks_a_layout() {
        let mut km = Keymap::new("us,fr(azerty)").unwrap();
        assert!(km.text().contains("\"French (AZERTY)\""));
        assert_eq!(km.lock_layout(1).unwrap().group, 1);
        assert!(km.lock_layout(2).is_err());
        assert_eq!(km.lock_layout(0).unwrap().group, 0);
    }
}
