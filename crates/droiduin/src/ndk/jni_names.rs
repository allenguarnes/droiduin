//! Decoding JNI native method symbol names (`Java_<class>_<method>[__<args>]`) back into
//! the class, method name and, for overloaded methods, argument descriptor.
//!
//! Spec reference: JNI specification ch. 2 "Resolving Native Method Names": `/` becomes
//! `_`, and `_1` = `_`, `_2` = `;`, `_3` = `[`, `_0xxxx` = the UTF-16 unit xxxx. An
//! unescaped `_` separates path segments and the method name; `__` starts the argument
//! descriptor of the long form, unless an escape that can't start one follows (`_0`..`_2`:
//! a name segment starting with `_`, as gomobile's `go.Universe._init`). Java identifiers
//! never start with a digit, so `_0`..`_3` are never separators.

/// A decoded `Java_` symbol.
#[derive(Debug, PartialEq)]
pub(crate) struct JniName {
    /// Internal class name (`com/example/Foo`).
    pub class: String,
    pub method: String,
    /// The argument descriptor without parentheses (`ILjava/lang/String;`), long form only.
    pub args: Option<String>,
}

/// Decodes `symbol`, or `None` if it is not a well-formed `Java_` name.
pub(crate) fn decode(symbol: &str) -> Option<JniName> {
    let rest = symbol.strip_prefix("Java_")?;
    let (names, args) = match find_double_underscore(rest) {
        Some(i) => (&rest[..i], Some(unescape(&rest[i + 2..], '/')?)),
        None => (rest, None),
    };
    let mut parts = split_segments(names)?;
    let method = parts.pop()?;
    if parts.is_empty() {
        return None;
    }
    Some(JniName {
        class: parts.join("/"),
        method,
        args,
    })
}

/// The index of the `__` separating names from the argument descriptor.
fn find_double_underscore(s: &str) -> Option<usize> {
    let b = s.as_bytes();
    let mut i = 0;
    while i + 1 < b.len() {
        if b[i] == b'_' {
            // `__` then `0`..`2` is a separator then an escape (`Universe__1init`: the
            // method `_init`): no argument descriptor starts with a Unicode escape, `_`
            // or `;`.
            if b[i + 1] == b'_' && !matches!(b.get(i + 2), Some(b'0'..=b'2')) {
                return Some(i);
            }
            // Skip the escape's code character so `_1_` is not misread.
            i += 2;
            continue;
        }
        i += 1;
    }
    None
}

/// The unescaped segments of the class path and method name.
fn split_segments(s: &str) -> Option<Vec<String>> {
    let mut out = Vec::new();
    let mut start = 0;
    let b = s.as_bytes();
    let mut i = 0;
    while i < b.len() {
        if b[i] == b'_' && !matches!(b.get(i + 1), Some(b'0'..=b'3')) {
            out.push(unescape(&s[start..i], '_')?);
            start = i + 1;
        } else if b[i] == b'_' {
            i += 1; // the escape code
        }
        i += 1;
    }
    out.push(unescape(&s[start..], '_')?);
    out.iter().all(|p| !p.is_empty()).then_some(out)
}

/// Decodes the escapes of `s`; a bare `_` becomes `sep`.
fn unescape(s: &str, sep: char) -> Option<String> {
    let mut out = String::with_capacity(s.len());
    let mut chars = s.chars();
    let mut units: Vec<u16> = Vec::new();
    while let Some(c) = chars.next() {
        if c != '_' {
            out.push(c);
            continue;
        }
        let rest = chars.as_str();
        match rest.as_bytes().first() {
            Some(b'1') => out.push('_'),
            Some(b'2') => out.push(';'),
            Some(b'3') => out.push('['),
            Some(b'0') => {
                let hex = rest.get(1..5)?;
                units.clear();
                units.push(u16::from_str_radix(hex, 16).ok()?);
                out.extend(
                    char::decode_utf16(units.iter().copied()).map(|c| c.unwrap_or('\u{fffd}')),
                );
                chars = rest[5..].chars();
                continue;
            }
            _ => {
                out.push(sep);
                continue;
            }
        }
        chars = rest[1..].chars();
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn name(class: &str, method: &str, args: Option<&str>) -> Option<JniName> {
        Some(JniName {
            class: class.into(),
            method: method.into(),
            args: args.map(Into::into),
        })
    }

    #[test]
    fn decodes_short_and_long_forms() {
        assert_eq!(
            decode("Java_com_shockwave_pdfium_PdfiumCore_nativeOpenDocument"),
            name(
                "com/shockwave/pdfium/PdfiumCore",
                "nativeOpenDocument",
                None
            )
        );
        assert_eq!(
            decode("Java_p_Cls_f__ILjava_lang_String_2_3B"),
            name("p/Cls", "f", Some("ILjava/lang/String;[B"))
        );
        // A long form with no arguments.
        assert_eq!(decode("Java_p_Cls_f__"), name("p/Cls", "f", Some("")));
    }

    #[test]
    fn decodes_escapes() {
        assert_eq!(
            decode(
                "Java_androidx_graphics_path_PathIteratorPreApi34Impl_createInternalPathIterator"
            ),
            name(
                "androidx/graphics/path/PathIteratorPreApi34Impl",
                "createInternalPathIterator",
                None
            )
        );
        assert_eq!(
            decode("Java_my_1pkg_Outer_00024Inner_do_1it"),
            name("my_pkg/Outer$Inner", "do_it", None)
        );
    }

    #[test]
    fn decodes_names_starting_with_underscore() {
        assert_eq!(
            decode("Java_go_Universe__1init"),
            name("go/Universe", "_init", None)
        );
        assert_eq!(
            decode("Java_go_Seq__1_1init__I"),
            name("go/Seq", "__init", Some("I"))
        );
    }

    #[test]
    fn rejects_malformed_names() {
        assert_eq!(decode("JNI_OnLoad"), None);
        assert_eq!(decode("Java_onlymethod"), None);
        assert_eq!(decode("Java_a__I"), None);
        assert_eq!(decode("Java_p_C_m_0zz"), None);
    }
}
