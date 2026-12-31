//! What an app's native code runs as, in plain words: on the install prompt, from the
//! decision `droiduin inspect` reports (its `native-code` line, the one `droiduin install`
//! makes), and on an installed app's page and in the Apps list and grid, from what its
//! install recorded (`prefix::native_code`). Built for PCs (x86_64) is the norm; ARM code
//! runs translated (ARM translation, Components → ARM translation), which may be slower and
//! less compatible.

use gpui::ParentElement as _;
use gpui_component::{Sizable as _, tag::Tag};
use prefix::native_code::NativeCode;

use crate::ui::Row;

/// What `droiduin inspect` says installing would run the app's native code as.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Planned {
    Runs(NativeCode),
    /// ARM code only (or the rest of it), and ARM translation is not installed, or off: the
    /// install is refused.
    NeedsArmTranslation,
}

impl Planned {
    /// Reads `inspect`'s `native-code` value.
    pub fn parse(value: &str) -> Option<Planned> {
        Some(match value {
            "none" => Planned::Runs(NativeCode::None),
            "x86_64" => Planned::Runs(NativeCode::Native),
            "arm64-v8a" => Planned::Runs(NativeCode::Bridged),
            "hybrid" => Planned::Runs(NativeCode::Hybrid),
            "needs-arm-translation" => Planned::NeedsArmTranslation,
            _ => return None,
        })
    }

    /// The install prompt's row.
    pub fn row(self) -> Row {
        Row::new(LABEL).description(match self {
            Planned::Runs(code) => describe(code),
            Planned::NeedsArmTranslation => {
                "Needs ARM translation, which isn't installed or is turned off: all or part of \
                 its native code is built for ARM only. Install it in Components → ARM \
                 translation (its switch is in Advanced), then open this file again."
            }
        })
    }
}

const LABEL: &str = "Architecture";

/// An installed app's row on its page.
pub fn row(code: NativeCode) -> Row {
    Row::new(LABEL).description(describe(code))
}

fn describe(code: NativeCode) -> &'static str {
    match code {
        NativeCode::Native => "x86_64: built for PCs.",
        NativeCode::Bridged => {
            "ARM (translated): built for ARM only, so Droiduin translates its native code. It \
             may run slower and less reliably than a build for PCs (x86_64)."
        }
        NativeCode::Hybrid => {
            "Mixed: built for PCs (x86_64), with some ARM libraries translated. Those parts \
             may run slower."
        }
        NativeCode::None => "None: no native code, so it runs on any computer.",
    }
}

/// The badge of an app that runs translated ARM code, in the Apps list and grid and on its
/// page; others have none.
pub fn tag(code: NativeCode) -> Option<Tag> {
    code.translated()
        .then(|| Tag::warning().small().outline().child("ARM"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_inspects_words_and_badges_translated_code_only() {
        let all = [
            "none",
            "x86_64",
            "arm64-v8a",
            "hybrid",
            "needs-arm-translation",
        ];
        let parsed: Vec<_> = all.iter().filter_map(|v| Planned::parse(v)).collect();
        assert_eq!(
            parsed,
            [
                Planned::Runs(NativeCode::None),
                Planned::Runs(NativeCode::Native),
                Planned::Runs(NativeCode::Bridged),
                Planned::Runs(NativeCode::Hybrid),
                Planned::NeedsArmTranslation,
            ]
        );
        assert_eq!(Planned::parse("mips"), None);
        let badged = [
            NativeCode::None,
            NativeCode::Native,
            NativeCode::Bridged,
            NativeCode::Hybrid,
        ]
        .map(|c| tag(c).is_some());
        assert_eq!(badged, [false, false, true, true]);
    }
}
