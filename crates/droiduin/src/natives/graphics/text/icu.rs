//! ICU for `android.text` layouts, the work AOSP hands to minikin and ICU: line break
//! iterators (UAX #14, by locale and its line-break options) the word breaker drives, bidi
//! levels (UAX #9), locale tags with their likely subtags, the Unicode emoji properties
//! (UTS #51) font fallback and the word breaker follow, and the script, category, line-break
//! class and joining-type properties of letter spacing, shaping, word edges and hyphenation.
//!
//! Calls the ICU C API that Skia's prebuilt `skunicode_icu` links statically (unrenamed
//! symbols, the same ICU SkShaper and SkParagraph use), so there is no second ICU.

use std::ffi::{CStr, CString, c_char};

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
    fn ubrk_following(bi: *mut UBreakIterator, offset: i32) -> i32;
    fn ubrk_isBoundary(bi: *mut UBreakIterator, offset: i32) -> i8;
    fn ubrk_close(bi: *mut UBreakIterator);
    fn uloc_forLanguageTag(
        tag: *const c_char,
        locale_id: *mut c_char,
        capacity: i32,
        parsed_len: *mut i32,
        status: *mut i32,
    ) -> i32;
    fn uloc_canonicalize(
        locale_id: *const c_char,
        name: *mut c_char,
        capacity: i32,
        status: *mut i32,
    ) -> i32;
    fn uloc_addLikelySubtags(
        locale_id: *const c_char,
        out: *mut c_char,
        capacity: i32,
        status: *mut i32,
    ) -> i32;
    fn uloc_getISOCountries() -> *const *const c_char;
    fn uloc_toLanguageTag(
        locale_id: *const c_char,
        tag: *mut c_char,
        capacity: i32,
        strict: i8,
        status: *mut i32,
    ) -> i32;
    fn u_getIntPropertyValue(c: i32, which: i32) -> i32;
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
const UCHAR_EMOJI_MODIFIER: i32 = 59;
const UCHAR_EMOJI_MODIFIER_BASE: i32 = 60;
const UCHAR_EXTENDED_PICTOGRAPHIC: i32 = 64;
const UCHAR_JOINING_TYPE: i32 = 0x1007;
const UCHAR_LINE_BREAK: i32 = 0x1008;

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

/// UTS #51 `Emoji_Modifier`: the skin tone modifiers.
pub(crate) fn is_emoji_modifier(c: char) -> bool {
    has(c, UCHAR_EMOJI_MODIFIER)
}

/// UTS #51 `Emoji_Modifier_Base`, plus the two characters Emoji 4.0 took out of it that
/// minikin keeps (handshake, wrestlers: fonts and text still treat them as bases).
pub(crate) fn is_emoji_modifier_base(c: char) -> bool {
    matches!(c, '\u{1F91D}' | '\u{1F93C}') || has(c, UCHAR_EMOJI_MODIFIER_BASE)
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

/// `c`'s general category, ICU's `UCharCategory` (12 `Zs`, 15 `Cc`, 19..=23, 28 and 29 the
/// punctuation categories).
pub(crate) fn category(c: char) -> u8 {
    // SAFETY: a pure lookup in ICU's compiled-in property tables.
    unsafe { u_charType(c as i32) as u8 }
}

/// `c`'s UAX #14 line break class, ICU's `ULineBreak`.
pub(crate) fn line_break_class(c: char) -> i32 {
    // SAFETY: a pure lookup in ICU's compiled-in property tables.
    unsafe { u_getIntPropertyValue(c as i32, UCHAR_LINE_BREAK) }
}

/// `c`'s Arabic joining type, ICU's `UJoiningType` (0 non-joining, 1 join causing, 2 dual,
/// 3 left, 4 right, 5 transparent).
pub(crate) fn joining_type(c: char) -> u8 {
    // SAFETY: a pure lookup in ICU's compiled-in property tables.
    unsafe { u_getIntPropertyValue(c as i32, UCHAR_JOINING_TYPE) as u8 }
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

/// An ICU line break iterator, closed on drop.
pub(crate) struct LineIter(*mut UBreakIterator);

impl LineIter {
    /// A line break iterator for the ICU locale id `locale` (keywords such as `@lb=loose`
    /// pick the rule variant); `None` if ICU failed.
    pub(crate) fn open(locale: &CStr) -> Option<Self> {
        let mut status = 0;
        // SAFETY: ICU copies what it needs of the NUL-terminated locale id; no text yet.
        let bi = unsafe { ubrk_open(UBRK_LINE, locale.as_ptr(), std::ptr::null(), 0, &mut status) };
        if failed(status) || bi.is_null() {
            if !bi.is_null() {
                // SAFETY: opened above and not used again.
                unsafe { ubrk_close(bi) };
            }
            return None;
        }
        Some(Self(bi))
    }

    /// Points the iterator at `text`, which must stay alive and unchanged while it is used
    /// (until the next `set_text`).
    ///
    /// # Safety
    /// ICU keeps `text`'s pointer: callers must not move or free the buffer, nor call
    /// [`Self::following`], [`Self::next`] or [`Self::is_boundary`] after it is gone.
    pub(crate) unsafe fn set_text(&mut self, text: &[u16]) -> bool {
        let Ok(len) = i32::try_from(text.len()) else {
            return false;
        };
        let mut status = 0;
        // SAFETY: the iterator is open; the caller keeps `text` alive while it is in use.
        unsafe { ubrk_setText(self.0, text.as_ptr(), len, &mut status) };
        !failed(status)
    }

    /// The first boundary after `offset`, or -1 (`UBRK_DONE`).
    pub(crate) fn following(&mut self, offset: i32) -> i32 {
        // SAFETY: the iterator is open and its text alive (`set_text`'s contract).
        unsafe { ubrk_following(self.0, offset) }
    }

    /// The boundary after the current one, or -1 (`UBRK_DONE`).
    pub(crate) fn next(&mut self) -> i32 {
        // SAFETY: as for `following`.
        let b = unsafe { ubrk_next(self.0) };
        if b == UBRK_DONE { -1 } else { b }
    }

    /// Whether `offset` is a boundary (also moves the iterator there or after it).
    pub(crate) fn is_boundary(&mut self, offset: i32) -> bool {
        // SAFETY: as for `following`.
        unsafe { ubrk_isBoundary(self.0, offset) != 0 }
    }
}

impl Drop for LineIter {
    fn drop(&mut self) {
        // SAFETY: opened by `open`, closed once.
        unsafe { ubrk_close(self.0) };
    }
}

/// The ICU locale id of the BCP 47 `tag` (`ja-JP-u-lb-loose` gives `ja_JP@lb=loose`).
pub(crate) fn locale_id(tag: &str) -> Option<CString> {
    let tag = CString::new(tag).ok()?;
    let mut buf = [0 as c_char; 160];
    let mut status = 0;
    // SAFETY: ICU writes at most `buf.len()` bytes; the tag is NUL-terminated.
    let n = unsafe {
        uloc_forLanguageTag(
            tag.as_ptr(),
            buf.as_mut_ptr(),
            buf.len() as i32,
            std::ptr::null_mut(),
            &mut status,
        )
    };
    terminated(&buf, n, status).map(CString::from)
}

/// The BCP 47 tag of `tag` canonicalized with its likely subtags added (`en-US` gives
/// `en-Latn-US`, `ja` gives `ja-Jpan-JP`), as minikin's locale list cache resolves paint
/// locales; `None` if ICU fails.
///
/// Common languages alone or with a country take [`LIKELY`] instead of ICU: its likely
/// subtags data, about 0.34 MB once loaded, then never needs loading for the usual default
/// locale.
pub(crate) fn likely_tag(tag: &str) -> Option<String> {
    known_likely_tag(tag).or_else(|| icu_likely_tag(tag))
}

/// Languages whose likely script is the same with every ISO 3166 country, with that script
/// and the language's likely country: what `uloc_addLikelySubtags` gives `ll` and `ll-CC`
/// (the tests check every pair against ICU).
const LIKELY: [(&str, &str, &str); 20] = [
    ("cs", "Latn", "CZ"),
    ("da", "Latn", "DK"),
    ("de", "Latn", "DE"),
    ("en", "Latn", "US"),
    ("es", "Latn", "ES"),
    ("fi", "Latn", "FI"),
    ("fr", "Latn", "FR"),
    ("id", "Latn", "ID"),
    ("it", "Latn", "IT"),
    ("ja", "Jpan", "JP"),
    ("ko", "Kore", "KR"),
    ("nb", "Latn", "NO"),
    ("nl", "Latn", "NL"),
    ("pl", "Latn", "PL"),
    ("pt", "Latn", "BR"),
    ("ru", "Cyrl", "RU"),
    ("sv", "Latn", "SE"),
    ("tr", "Latn", "TR"),
    ("uk", "Cyrl", "UA"),
    ("vi", "Latn", "VN"),
];

/// [`likely_tag`] of `ll` or `ll-CC` (`CC` a current ISO 3166 country) for a language of
/// [`LIKELY`], without ICU's data; `None` for any other tag.
fn known_likely_tag(tag: &str) -> Option<String> {
    let (lang, country) = match tag.split_once('-') {
        Some((lang, country)) => (lang, Some(country)),
        None => (tag, None),
    };
    let &(_, script, likely) = LIKELY.iter().find(|(l, _, _)| *l == lang)?;
    let country = match country {
        None => likely,
        Some(c) if iso_countries().any(|i| i.to_bytes() == c.as_bytes()) => c,
        Some(_) => return None,
    };
    Some(format!("{lang}-{script}-{country}"))
}

/// ICU's current ISO 3166 country codes (a compiled-in list: no data is loaded).
fn iso_countries() -> impl Iterator<Item = &'static CStr> {
    // SAFETY: ICU returns a static array of NUL-terminated strings ending in a null pointer.
    let list = unsafe { uloc_getISOCountries() };
    (0..)
        // SAFETY: indices up to the terminating null pointer are in the array.
        .map(move |i| unsafe { *list.add(i) })
        .take_while(|p| !p.is_null())
        // SAFETY: each entry is a static NUL-terminated string.
        .map(|p| unsafe { CStr::from_ptr(p) })
}

/// [`likely_tag`] through ICU (`uloc_canonicalize` and `uloc_addLikelySubtags`).
fn icu_likely_tag(tag: &str) -> Option<String> {
    let id = locale_id(tag)?;
    let mut canon = [0 as c_char; 160];
    let mut likely = [0 as c_char; 160];
    let mut out = [0 as c_char; 160];
    let mut status = 0;
    // SAFETY: each call reads a NUL-terminated id and writes at most its buffer's length.
    unsafe {
        let n = uloc_canonicalize(id.as_ptr(), canon.as_mut_ptr(), 160, &mut status);
        let canon = terminated(&canon, n, status)?;
        let n = uloc_addLikelySubtags(canon.as_ptr(), likely.as_mut_ptr(), 160, &mut status);
        let likely = terminated(&likely, n, status)?;
        let n = uloc_toLanguageTag(likely.as_ptr(), out.as_mut_ptr(), 160, 0, &mut status);
        Some(terminated(&out, n, status)?.to_str().ok()?.to_owned())
    }
}

/// `buf` as a C string if ICU succeeded and NUL-terminated `n` bytes into it.
fn terminated(buf: &[c_char], n: i32, status: i32) -> Option<&CStr> {
    // U_STRING_NOT_TERMINATED_WARNING (-124) means the result filled the buffer.
    if failed(status) || status == -124 || n < 0 || n as usize >= buf.len() {
        return None;
    }
    // SAFETY: `c_char` and `u8` have the same layout; ICU wrote a NUL at `n`.
    CStr::from_bytes_until_nul(unsafe { &*(buf as *const [c_char] as *const [u8]) }).ok()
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
    fn line_break_iterator() {
        let text: Vec<u16> = "Hello world, again\nnext".encode_utf16().collect();
        let mut it = LineIter::open(c"en").unwrap();
        // SAFETY: `text` outlives the iterator's use below.
        assert!(unsafe { it.set_text(&text) });
        // After "Hello ", "world, ", "again\n" and at the end.
        assert_eq!(it.following(0), 6);
        assert_eq!(
            [it.next(), it.next(), it.next(), it.next()],
            [13, 19, 23, -1]
        );
        assert!(it.is_boundary(13) && !it.is_boundary(14));
    }

    #[test]
    fn known_likely_tags_match_icu() {
        let countries: Vec<&str> = iso_countries().map(|c| c.to_str().unwrap()).collect();
        assert!(countries.len() > 200 && countries.contains(&"US"));
        for (lang, _, _) in LIKELY {
            for tag in std::iter::once(lang.to_owned())
                .chain(countries.iter().map(|c| format!("{lang}-{c}")))
            {
                assert_eq!(known_likely_tag(&tag), icu_likely_tag(&tag), "{tag}");
            }
        }
        // Other tags go to ICU.
        for tag in [
            "zh-TW",
            "en-us",
            "en-419",
            "en-YU",
            "en-Latn-US",
            "de-DE-1901",
            "sr",
        ] {
            assert_eq!(known_likely_tag(tag), None, "{tag}");
        }
    }

    #[test]
    fn locale_tags() {
        assert_eq!(likely_tag("en-US").as_deref(), Some("en-Latn-US"));
        assert_eq!(likely_tag("ja").as_deref(), Some("ja-Jpan-JP"));
        assert_eq!(likely_tag("de-DE-1901").as_deref(), Some("de-Latn-DE-1901"));
        assert_eq!(
            locale_id("ja-JP-u-lb-loose").unwrap().as_c_str(),
            c"ja_JP@lb=loose"
        );
    }

    #[test]
    fn line_break_properties() {
        // ULineBreak: OP 20, QU 23; UCharCategory: Zs 12, Po 23.
        assert_eq!(line_break_class('('), 20);
        assert_eq!(line_break_class('"'), 23);
        assert_eq!((category(' '), category('.')), (12, 23));
        assert_eq!(joining_type('\u{0628}'), 2);
        assert!(is_emoji_modifier('\u{1F3FB}') && is_emoji_modifier_base('\u{1F44D}'));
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
