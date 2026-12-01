//! What an installed app's native code runs as, from what its install recorded: the
//! libraries `droiduin install` extracted to `data/app/<pkg>/lib/` and the first line of
//! their `.stamp`, which says when ARM (`arm64-v8a`) libraries run through ARM translation
//! (the arm64 bridge). Shared by the CLI, which writes the stamp, and the hub, which shows it.

use std::{fs, path::Path};

/// The first line of a library dir's stamp when it holds the `arm64-v8a` libraries instead of
/// the device's, all run through the bridge.
pub const BRIDGED_STAMP: &str = "abi arm64-v8a\n";

/// The first line of a library dir's stamp when it holds the device's libraries and, in
/// `arm64/`, the `arm64-v8a` ones the device's set lacks, which run through the bridge.
pub const HYBRID_STAMP: &str = "abi x86_64+arm64-v8a\n";

/// What an app's native code runs as.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NativeCode {
    /// None: the app is all Java (or Kotlin) code.
    None,
    /// The device's own libraries (x86_64 on a PC).
    Native,
    /// ARM libraries only, all translated.
    Bridged,
    /// The device's libraries with some ARM ones translated.
    Hybrid,
}

impl NativeCode {
    /// Reads it for the app installed at `app_dir` (`Prefix::app_dir`): its stamp, no more.
    pub fn installed(app_dir: &Path) -> NativeCode {
        match fs::read_to_string(app_dir.join("lib/.stamp")) {
            Ok(stamp) => NativeCode::of_stamp(&stamp),
            // Extracted nothing: no stamp.
            Err(_) => NativeCode::None,
        }
    }

    /// What a library dir's stamp (its whole text) says.
    pub fn of_stamp(stamp: &str) -> NativeCode {
        if stamp.starts_with(BRIDGED_STAMP) {
            NativeCode::Bridged
        } else if stamp.starts_with(HYBRID_STAMP) {
            NativeCode::Hybrid
        } else {
            NativeCode::Native
        }
    }

    /// Whether any of it runs through ARM translation.
    pub fn translated(self) -> bool {
        matches!(self, NativeCode::Bridged | NativeCode::Hybrid)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_stamps_first_line_says_what_is_translated() {
        let libs = "libmain.so size=1 crc32=00000000\n";
        assert_eq!(NativeCode::of_stamp(libs), NativeCode::Native);
        let bridged = format!("{BRIDGED_STAMP}{libs}");
        assert_eq!(NativeCode::of_stamp(&bridged), NativeCode::Bridged);
        let hybrid = format!("{HYBRID_STAMP}{libs}arm64-v8a/libyoga.so size=1 crc32=0\n");
        assert_eq!(NativeCode::of_stamp(&hybrid), NativeCode::Hybrid);
        assert!(NativeCode::Bridged.translated() && NativeCode::Hybrid.translated());
        assert!(!NativeCode::Native.translated() && !NativeCode::None.translated());
        let none = std::env::temp_dir().join("droiduin-native-code-no-such-app");
        assert_eq!(NativeCode::installed(&none), NativeCode::None);
    }
}
