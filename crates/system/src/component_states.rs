//! The enabled states apps set on their own components at runtime
//! (`PackageManager.setComponentEnabledSetting`), AOSP's package restrictions for one user:
//! `data/app/<pkg>/component-states`. Only the broker writes it (apps can't write their app
//! dir, and Android's package manager owns this state too), when the app asks
//! ([`crate::am::SET_COMPONENT_STATES`]); the broker applies it over the component index
//! (`crate::index`), and apps read their own and the other packages' they see
//! (`framework/src/droiduin/app/PackageRecord.java`), so a provider an app enables reaches
//! other apps as on Android. It lasts across updates, and goes with an uninstall (the app
//! dir goes).
//!
//! Text: a `droiduin-component-states 1` line, then `<class>\t<state>` per component whose
//! state is set, `<state>` a `COMPONENT_ENABLED_STATE_*` other than the default (which
//! removes the line). Lines that don't parse are skipped.

use std::{collections::BTreeMap, fs, io, path::Path};

/// The file's name in the app dir.
pub const FILE: &str = "component-states";
const MAGIC: &str = "droiduin-component-states 1";

/// `PackageManager.COMPONENT_ENABLED_STATE_*`.
pub const DEFAULT: u8 = 0;
pub const ENABLED: u8 = 1;
/// `DISABLED`, `DISABLED_USER` and `DISABLED_UNTIL_USED`.
pub const LAST: u8 = 4;

/// The states set, by class name.
pub type States = BTreeMap<String, u8>;

/// Whether a component with `state` is enabled; `manifest` is its manifest's `enabled`.
pub fn enabled(state: u8, manifest: bool) -> bool {
    match state {
        DEFAULT => manifest,
        ENABLED => true,
        _ => false,
    }
}

/// The states stored in `app_dir`; none when there is no file (or it isn't one).
pub fn read(app_dir: &Path) -> States {
    let Ok(text) = fs::read_to_string(app_dir.join(FILE)) else {
        return States::new();
    };
    let mut lines = text.lines();
    if lines.next() != Some(MAGIC) {
        return States::new();
    }
    lines
        .filter_map(|line| {
            let (class, state) = line.split_once('\t')?;
            let state = state
                .parse()
                .ok()
                .filter(|s| (ENABLED..=LAST).contains(s))?;
            Some((class.to_owned(), state))
        })
        .collect()
}

/// Writes `states` to `app_dir`, replacing the file whole (a rename: readers never see half
/// a file); no states remove it.
pub fn write(app_dir: &Path, states: &States) -> io::Result<()> {
    let path = app_dir.join(FILE);
    if states.is_empty() {
        return match fs::remove_file(path) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
            _ => Ok(()),
        };
    }
    let mut text = String::with_capacity(MAGIC.len() + 1 + states.len() * 64);
    text.push_str(MAGIC);
    text.push('\n');
    for (class, state) in states {
        text.push_str(class);
        text.push('\t');
        text.push(char::from(b'0' + state));
        text.push('\n');
    }
    let tmp = app_dir.join(".component-states.tmp");
    fs::write(&tmp, text)?;
    fs::rename(tmp, path)
}

/// Whether `class` is a name the file can hold (no tab or line break).
pub fn valid_class(class: &str) -> bool {
    !class.is_empty() && !class.contains(['\t', '\n', '\r'])
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn states_round_trip_and_the_default_state_removes_the_file() {
        let dir = std::env::temp_dir().join(format!("component-states-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        assert!(read(&dir).is_empty());
        let mut states = States::new();
        states.insert("a.Provider".into(), ENABLED);
        states.insert("a.Receiver".into(), 2);
        write(&dir, &states).unwrap();
        assert_eq!(read(&dir), states);
        // A bad line and an out-of-range state are skipped.
        let text = fs::read_to_string(dir.join(FILE)).unwrap() + "junk\nb.X\t9\n";
        fs::write(dir.join(FILE), text).unwrap();
        assert_eq!(read(&dir), states);
        write(&dir, &States::new()).unwrap();
        assert!(!dir.join(FILE).exists());
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn the_default_state_is_the_manifests() {
        assert!(enabled(DEFAULT, true) && !enabled(DEFAULT, false));
        assert!(enabled(ENABLED, false));
        assert!(!enabled(2, true) && !enabled(3, true) && !enabled(4, true));
    }
}
