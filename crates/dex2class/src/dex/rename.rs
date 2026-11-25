//! Classes an app links against that the host JVM can't supply under their own name: Android
//! libcore's `sun.misc.BASE64Encoder`/`BASE64Decoder` live in a package the JDK's
//! `jdk.unsupported` module owns, so no class path can add them. References to them name the
//! framework's copies in `droiduin.runtime` instead.
//!
//! [`Dex::type_desc`](super::Dex::type_desc) applies the rename, so it reaches every name the
//! translator emits (class, member and descriptor references, declarations) or looks up on
//! the host; a type's identity (its string in the dex) is unchanged.

/// Renamed class descriptors and their replacements.
const RENAMES: &[(&str, &str)] = &[
    (
        "Lsun/misc/BASE64Decoder;",
        "Ldroiduin/runtime/BASE64Decoder;",
    ),
    (
        "Lsun/misc/BASE64Encoder;",
        "Ldroiduin/runtime/BASE64Encoder;",
    ),
];

/// Type descriptor `desc`, or an array of it, with a renamed class replaced; `None` when it
/// names none.
pub(super) fn rename(desc: &str) -> Option<String> {
    let elem = desc.trim_start_matches('[');
    if !elem.starts_with("Lsun/misc/") {
        return None;
    }
    let (_, to) = RENAMES.iter().find(|(from, _)| *from == elem)?;
    let dims = &desc[..desc.len() - elem.len()];
    Some([dims, to].concat())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn renames_classes_and_their_arrays_only() {
        assert_eq!(
            rename("Lsun/misc/BASE64Encoder;").as_deref(),
            Some("Ldroiduin/runtime/BASE64Encoder;")
        );
        assert_eq!(
            rename("[[Lsun/misc/BASE64Decoder;").as_deref(),
            Some("[[Ldroiduin/runtime/BASE64Decoder;")
        );
        for kept in ["Lsun/misc/Unsafe;", "Ljava/lang/String;", "[I", "I"] {
            assert_eq!(rename(kept), None, "{kept}");
        }
    }
}
