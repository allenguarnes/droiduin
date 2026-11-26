//! The NDK's system font API (libandroid, API 29): `ASystemFontIterator` lists the system font
//! set and `AFontMatcher` picks the font of it for a text's first run, as
//! `android.graphics.fonts.SystemFonts` and Minikin's itemization do. Both come from the text
//! natives through [`Platform`](super::Platform) (`natives/graphics/text/system.rs`); an
//! `AFont*` is an owned copy of one font's file, collection index, style, locale and axes.
//!
//! Spec reference: NDK `android/system_fonts.h`, `android/font_matcher.h`, `android/font.h`
//! @ android-15.0.0_r36; `frameworks/base/native/android/system_fonts.cpp`.

use std::{
    ffi::{CStr, CString, c_char, c_void},
    ptr,
};

use super::platform;

/// A font of the system font set, as an `AFont*` describes it.
pub(crate) struct FontFile {
    pub path: CString,
    pub index: u32,
    pub weight: u16,
    pub italic: bool,
    /// The `fonts.xml` locale of its fallback family.
    pub locale: Option<CString>,
    /// Variation axis values as `(tag, value)`.
    pub axes: Vec<(u32, f32)>,
}

/// [`Platform::match_font`](super::Platform::match_font): the font of the system set for the
/// first run of a UTF-16 text in a family at a weight, italic or not, with comma-separated
/// locales, and the run's length.
pub(crate) type MatchFont = fn(&str, i32, bool, &str, &[u16]) -> Option<(FontFile, usize)>;

/// `AFONT_WEIGHT_NORMAL`.
const WEIGHT_NORMAL: u16 = 400;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ASystemFontIterator_open" => iterator_open as *const () as usize,
        b"ASystemFontIterator_next" => iterator_next as *const () as usize,
        b"ASystemFontIterator_close" => iterator_close as *const () as usize,
        b"AFontMatcher_create" => matcher_create as *const () as usize,
        b"AFontMatcher_destroy" => matcher_destroy as *const () as usize,
        b"AFontMatcher_setStyle" => matcher_set_style as *const () as usize,
        b"AFontMatcher_setLocales" => matcher_set_locales as *const () as usize,
        b"AFontMatcher_setFamilyVariant" => matcher_set_variant as *const () as usize,
        b"AFontMatcher_match" => matcher_match as *const () as usize,
        b"AFont_close" => font_close as *const () as usize,
        b"AFont_getFontFilePath" => font_path as *const () as usize,
        b"AFont_getWeight" => font_weight as *const () as usize,
        b"AFont_isItalic" => font_italic as *const () as usize,
        b"AFont_getLocale" => font_locale as *const () as usize,
        b"AFont_getCollectionIndex" => font_index as *const () as usize,
        b"AFont_getAxisCount" => font_axis_count as *const () as usize,
        b"AFont_getAxisTag" => font_axis_tag as *const () as usize,
        b"AFont_getAxisValue" => font_axis_value as *const () as usize,
        _ => return None,
    })
}

fn into_raw(font: FontFile) -> *mut c_void {
    Box::into_raw(Box::new(font)).cast()
}

/// # Safety
/// `f` is a live `AFont*`.
unsafe fn font<'a>(f: *const c_void) -> &'a FontFile {
    // SAFETY: per the contract.
    unsafe { &*f.cast::<FontFile>() }
}

/// An `ASystemFontIterator*`: the set's fonts not yet handed out.
fn iterator_open() -> *mut c_void {
    let fonts = platform().map_or_else(Vec::new, |p| (p.system_fonts)());
    Box::into_raw(Box::new(fonts.into_iter())).cast()
}

/// # Safety
/// `it` is a live `ASystemFontIterator*`.
unsafe extern "C" fn iterator_next(it: *mut c_void) -> *mut c_void {
    if it.is_null() {
        return ptr::null_mut();
    }
    // SAFETY: per the contract; made by `iterator_open`.
    let it = unsafe { &mut *it.cast::<std::vec::IntoIter<FontFile>>() };
    it.next().map_or(ptr::null_mut(), into_raw)
}

/// # Safety
/// `it` is null or a live `ASystemFontIterator*`, not used afterwards.
unsafe extern "C" fn iterator_close(it: *mut c_void) {
    if !it.is_null() {
        // SAFETY: per the contract; made by `iterator_open`.
        drop(unsafe { Box::from_raw(it.cast::<std::vec::IntoIter<FontFile>>()) });
    }
}

/// An `AFontMatcher*`: the style and locales to match with (`AFontMatcher_create`'s
/// defaults: normal weight, upright, no locales).
struct Matcher {
    weight: u16,
    italic: bool,
    /// Comma-separated BCP 47 tags.
    locales: String,
}

extern "C" fn matcher_create() -> *mut c_void {
    Box::into_raw(Box::new(Matcher {
        weight: WEIGHT_NORMAL,
        italic: false,
        locales: String::new(),
    }))
    .cast()
}

/// # Safety
/// `m` is null or a live `AFontMatcher*`, not used afterwards.
unsafe extern "C" fn matcher_destroy(m: *mut c_void) {
    if !m.is_null() {
        // SAFETY: per the contract; made by `matcher_create`.
        drop(unsafe { Box::from_raw(m.cast::<Matcher>()) });
    }
}

/// # Safety
/// `m` is a live `AFontMatcher*`.
unsafe extern "C" fn matcher_set_style(m: *mut c_void, weight: u16, italic: bool) {
    // SAFETY: per the contract.
    let m = unsafe { &mut *m.cast::<Matcher>() };
    m.weight = weight;
    m.italic = italic;
}

/// # Safety
/// `m` is a live `AFontMatcher*`; `tags` null or a C string.
unsafe extern "C" fn matcher_set_locales(m: *mut c_void, tags: *const c_char) {
    // SAFETY: per the contract.
    let m = unsafe { &mut *m.cast::<Matcher>() };
    m.locales.clear();
    if !tags.is_null() {
        // SAFETY: per the contract.
        m.locales
            .push_str(&unsafe { CStr::from_ptr(tags) }.to_string_lossy());
    }
}

/// The family variant (compact or elegant scripts): Droiduin's fallback fonts have one
/// variant each, so it changes nothing.
extern "C" fn matcher_set_variant(_m: *mut c_void, _variant: u32) {}

/// The font for the first run of `text` in `family`, and the run's length in UTF-16 units in
/// `*run`; null for an empty text.
///
/// # Safety
/// `m` is a live `AFontMatcher*`; `family` null or a C string; `text` holds `len` units;
/// `run` null or writable.
unsafe extern "C" fn matcher_match(
    m: *const c_void,
    family: *const c_char,
    text: *const u16,
    len: u32,
    run: *mut u32,
) -> *mut c_void {
    // SAFETY: per the contract.
    let m = unsafe { &*m.cast::<Matcher>() };
    if text.is_null() || len == 0 {
        return ptr::null_mut();
    }
    // SAFETY: per the contract.
    let text = unsafe { std::slice::from_raw_parts(text, len as usize) };
    let family = if family.is_null() {
        std::borrow::Cow::Borrowed("sans-serif")
    } else {
        // SAFETY: per the contract.
        unsafe { CStr::from_ptr(family) }.to_string_lossy()
    };
    let Some((font, length)) = platform()
        .and_then(|p| (p.match_font)(&family, i32::from(m.weight), m.italic, &m.locales, text))
    else {
        return ptr::null_mut();
    };
    if !run.is_null() {
        // SAFETY: per the contract.
        unsafe { *run = length as u32 };
    }
    into_raw(font)
}

/// # Safety
/// `f` is null or a live `AFont*`, not used afterwards.
unsafe extern "C" fn font_close(f: *mut c_void) {
    if !f.is_null() {
        // SAFETY: per the contract; made by `into_raw`.
        drop(unsafe { Box::from_raw(f.cast::<FontFile>()) });
    }
}

/// # Safety
/// `f` is a live `AFont*`.
unsafe extern "C" fn font_path(f: *const c_void) -> *const c_char {
    // SAFETY: per the contract.
    unsafe { font(f) }.path.as_ptr()
}

/// # Safety
/// `f` is a live `AFont*`.
unsafe extern "C" fn font_weight(f: *const c_void) -> u16 {
    // SAFETY: per the contract.
    unsafe { font(f) }.weight
}

/// # Safety
/// `f` is a live `AFont*`.
unsafe extern "C" fn font_italic(f: *const c_void) -> bool {
    // SAFETY: per the contract.
    unsafe { font(f) }.italic
}

/// # Safety
/// `f` is a live `AFont*`.
unsafe extern "C" fn font_locale(f: *const c_void) -> *const c_char {
    // SAFETY: per the contract.
    unsafe { font(f) }
        .locale
        .as_ref()
        .map_or(ptr::null(), |l| l.as_ptr())
}

/// # Safety
/// `f` is a live `AFont*`.
unsafe extern "C" fn font_index(f: *const c_void) -> usize {
    // SAFETY: per the contract.
    unsafe { font(f) }.index as usize
}

/// # Safety
/// `f` is a live `AFont*`.
unsafe extern "C" fn font_axis_count(f: *const c_void) -> usize {
    // SAFETY: per the contract.
    unsafe { font(f) }.axes.len()
}

/// # Safety
/// `f` is a live `AFont*`; `i` below its axis count.
unsafe extern "C" fn font_axis_tag(f: *const c_void, i: u32) -> u32 {
    // SAFETY: per the contract.
    unsafe { font(f) }.axes.get(i as usize).map_or(0, |a| a.0)
}

/// # Safety
/// `f` is a live `AFont*`; `i` below its axis count.
unsafe extern "C" fn font_axis_value(f: *const c_void, i: u32) -> f32 {
    // SAFETY: per the contract.
    unsafe { font(f) }.axes.get(i as usize).map_or(0.0, |a| a.1)
}
