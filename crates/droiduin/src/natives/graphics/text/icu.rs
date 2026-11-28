//! ICU line breaking (UAX #14) and bidi levels (UAX #9) for `android.text` layouts, the work
//! AOSP hands to minikin and ICU, the Unicode emoji properties (UTS #51) font fallback
//! picks the emoji font by, and the script and control-character properties minikin's letter
//! spacing and shaping language follow.
//!
//! Calls the ICU C API that Skia's prebuilt `skunicode_icu` links statically (unrenamed
//! symbols, the same ICU SkShaper and SkParagraph use), so there is no second ICU. The line
//! break iterator is opened once per thread and re-pointed at each text.

use std::cell::Cell;
use std::ffi::c_char;

#[repr(C)]
struct UBreakIterator {
    _private: [u8; 0],
}

#[repr(C)]
struct UBiDi {
    _private: [u8; 0],
}

const UBRK_LINE: i32 = 2;
const UBRK_DONE: i32 = -1;

unsafe extern "C" {
    fn ubrk_open(
        kind: i32,
        locale: *const c_char,
        text: *const u16,
        len: i32,
        status: *mut i32,
    ) -> *mut UBreakIterator;
    fn ubrk_setText(bi: *mut UBreakIterator, text: *const u16, len: i32, status: *mut i32);
    fn ubrk_next(bi: *mut UBreakIterator) -> i32;
    fn ubidi_open() -> *mut UBiDi;
    fn ubidi_setPara(
        bidi: *mut UBiDi,
        text: *const u16,
        len: i32,
        para_level: u8,
        embedding_levels: *mut u8,
        status: *mut i32,
    );
    fn ubidi_getLevels(bidi: *mut UBiDi, status: *mut i32) -> *const u8;
    fn ubidi_getParaLevel(bidi: *const UBiDi) -> u8;
    fn ubidi_close(bidi: *mut UBiDi);
    fn u_hasBinaryProperty(c: i32, which: i32) -> i8;
    fn u_iscntrl(c: i32) -> i8;
    fn u_charType(c: i32) -> i8;
    fn uscript_getScript(c: i32, status: *mut i32) -> i32;
    fn uscript_getShortName(script: i32) -> *const c_char;
}

// ICU `UProperty` values (uchar.h).
const UCHAR_EMOJI: i32 = 57;
const UCHAR_EMOJI_PRESENTATION: i32 = 58;
const UCHAR_EXTENDED_PICTOGRAPHIC: i32 = 64;

/// Whether `c` has `property`.
fn has(c: char, property: i32) -> bool {
    // SAFETY: a pure lookup in ICU's compiled-in property tables.
    unsafe { u_hasBinaryProperty(c as i32, property) != 0 }
}

/// UTS #51 `Emoji`: has an emoji form (text or emoji presentation by default).
pub(crate) fn is_emoji(c: char) -> bool {
    has(c, UCHAR_EMOJI)
}

/// UTS #51 `Emoji_Presentation`: shown as emoji without a variation selector.
pub(crate) fn is_emoji_presentation(c: char) -> bool {
    has(c, UCHAR_EMOJI_PRESENTATION)
}

/// UTS #51 `Extended_Pictographic`: may continue a ZWJ sequence.
pub(crate) fn is_pictographic(c: char) -> bool {
    has(c, UCHAR_EXTENDED_PICTOGRAPHIC)
}

/// ICU's `u_iscntrl`: Cc, Cf, Zl and Zp characters (minikin skips them in letter spacing).
pub(crate) fn is_control(c: char) -> bool {
    // SAFETY: a pure lookup in ICU's compiled-in property tables.
    unsafe { u_iscntrl(c as i32) != 0 }
}

/// Whether `c` is a combining mark (general category Mn, Mc or Me).
pub(crate) fn is_mark(c: char) -> bool {
    // U_NON_SPACING_MARK, U_ENCLOSING_MARK, U_COMBINING_SPACING_MARK.
    // SAFETY: a pure lookup in ICU's compiled-in property tables.
    matches!(unsafe { u_charType(c as i32) }, 6..=8)
}

/// The ISO 15924 code of `c`'s script (`Zyyy` common, `Zinh` inherited, `Zzzz` unknown).
pub(crate) fn script(c: char) -> [u8; 4] {
    let mut status = 0;
    // SAFETY: pure lookups; the short name is a static NUL-terminated string or null.
    unsafe {
        let code = uscript_getScript(c as i32, &mut status);
        let name = uscript_getShortName(code);
        if failed(status) || name.is_null() {
            return *b"Zzzz";
        }
        let name = std::ffi::CStr::from_ptr(name).to_bytes();
        name.try_into().unwrap_or(*b"Zzzz")
    }
}

/// ICU error codes are > 0 (warnings < 0).
fn failed(status: i32) -> bool {
    status > 0
}

thread_local! {
    // ponytail: one iterator per thread, never closed (threads that lay out text live long).
    static LINE: Cell<*mut UBreakIterator> = const { Cell::new(std::ptr::null_mut()) };
}

/// Appends to `out` every offset in `(0, text.len()]` where a line may break (the line before
/// it ends there). Returns `false` if ICU failed, with `out` holding only `text.len()`.
pub(crate) fn line_breaks(text: &[u16], out: &mut Vec<i32>) -> bool {
    let Ok(len) = i32::try_from(text.len()) else {
        return false;
    };
    let ok = LINE.with(|line| {
        let mut status = 0;
        let mut bi = line.get();
        // SAFETY: `bi` is null or an iterator this thread opened; ICU reads `text[..len]` only
        // during the calls below, while the slice is borrowed.
        unsafe {
            if bi.is_null() {
                bi = ubrk_open(UBRK_LINE, c"en".as_ptr(), text.as_ptr(), len, &mut status);
                if failed(status) || bi.is_null() {
                    return false;
                }
                line.set(bi);
            } else {
                ubrk_setText(bi, text.as_ptr(), len, &mut status);
                if failed(status) {
                    return false;
                }
            }
            loop {
                let b = ubrk_next(bi);
                if b == UBRK_DONE {
                    break;
                }
                out.push(b);
            }
        }
        true
    });
    if !ok || out.last() != Some(&len) {
        out.push(len);
    }
    ok
}

/// Resolves bidi levels of a paragraph into `levels` (one per unit). `para` is the paragraph
/// level: 0 LTR, 1 RTL, `0xFE`/`0xFF` from the first strong character defaulting to LTR/RTL.
/// Returns the resolved paragraph level, or `None` if ICU failed.
pub(crate) fn bidi_levels(text: &[u16], para: u8, levels: &mut Vec<u8>) -> Option<u8> {
    let len = i32::try_from(text.len()).ok()?;
    levels.clear();
    // SAFETY: the UBiDi object is opened and closed here; ICU reads `text` during setPara and
    // getLevels points into the object, copied out before closing.
    unsafe {
        let bidi = ubidi_open();
        if bidi.is_null() {
            return None;
        }
        let mut status = 0;
        ubidi_setPara(
            bidi,
            text.as_ptr(),
            len,
            para,
            std::ptr::null_mut(),
            &mut status,
        );
        let mut level = None;
        if !failed(status) {
            let p = ubidi_getLevels(bidi, &mut status);
            if !failed(status) && (!p.is_null() || len == 0) {
                if len > 0 {
                    levels.extend_from_slice(std::slice::from_raw_parts(p, text.len()));
                }
                level = Some(ubidi_getParaLevel(bidi));
            }
        }
        ubidi_close(bidi);
        level
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn line_break_opportunities() {
        let text: Vec<u16> = "Hello world, again\nnext".encode_utf16().collect();
        let mut out = Vec::new();
        assert!(line_breaks(&text, &mut out));
        // After "Hello ", "world, ", "again\n" and at the end.
        assert_eq!(out, vec![6, 13, 19, 23]);
        out.clear();
        assert!(line_breaks(&[], &mut out));
        assert_eq!(out, vec![0]);
    }

    #[test]
    fn emoji_properties() {
        assert!(is_emoji('\u{2764}') && !is_emoji_presentation('\u{2764}'));
        assert!(is_emoji_presentation('\u{1F602}') && is_pictographic('\u{1F602}'));
        assert!(is_emoji('1') && !is_emoji_presentation('1') && !is_pictographic('1'));
        assert!(!is_emoji('a') && !is_pictographic('\u{200D}'));
    }

    #[test]
    fn scripts_and_controls() {
        assert_eq!(&script('a'), b"Latn");
        assert_eq!(&script('\u{0627}'), b"Arab");
        assert_eq!(&script(' '), b"Zyyy");
        assert_eq!(&script('\u{4E00}'), b"Hani");
        assert!(is_control('\n') && is_control('\u{200D}') && !is_control('a'));
        assert!(is_mark('\u{0E31}') && is_mark('\u{0301}') && !is_mark('a'));
    }

    #[test]
    fn bidi_paragraph_levels() {
        let text: Vec<u16> = "ab \u{05D0}\u{05D1}".encode_utf16().collect();
        let mut levels = Vec::new();
        assert_eq!(bidi_levels(&text, 0xFE, &mut levels), Some(0));
        assert_eq!(levels, vec![0, 0, 0, 1, 1]);
        let he: Vec<u16> = "\u{05D0} ab".encode_utf16().collect();
        assert_eq!(bidi_levels(&he, 0xFE, &mut levels), Some(1));
        assert_eq!(levels, vec![1, 1, 2, 2]);
    }
}
