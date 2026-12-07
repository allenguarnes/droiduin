//! ART's string encoding on HotSpot's JNI: supplementary characters as 4-byte UTF-8.
//!
//! The JNI specification says `GetStringUTFChars`, `GetStringUTFLength` and
//! `GetStringUTFRegion` produce Modified UTF-8, where a character above U+FFFF is its two
//! surrogates, three bytes each. HotSpot does that. ART never has: a valid surrogate pair
//! comes out as one standard 4-byte sequence (U+0000 stays `C0 80` and an unpaired surrogate
//! stays three bytes), and `NewStringUTF` takes 4-byte sequences back. Android native code
//! is written against that: it hands the bytes to decoders of standard UTF-8, which stop at
//! an encoded surrogate (Hermes' `createStringFromUtf8` keeps only what came before it, so
//! a JSON text with an emoji reached `JSON.parse` cut short), and it passes standard UTF-8 to
//! `NewStringUTF`, which HotSpot reads as one character per byte of a 4-byte sequence.
//!
//! [`patch`] (installed with the rest of `jni_env`) makes the four functions ART's:
//! - `GetStringUTFChars`: HotSpot's own copy, with each encoded surrogate pair (six bytes)
//!   rewritten in place as its 4-byte sequence. The copy is HotSpot's allocation, so
//!   `ReleaseStringUTFChars` stays HotSpot's. A string without the lead byte of an encoded
//!   surrogate (`ED`) costs one scan of the copy.
//! - `GetStringUTFLength`: HotSpot's length less two bytes per valid pair; a string of
//!   one-byte characters only (the lengths agree) is not looked at.
//! - `GetStringUTFRegion`: the region's UTF-16, encoded as ART does, NUL-terminated.
//! - `NewStringUTF`: HotSpot's unless the bytes hold a 4-byte lead (`F0` and above); then
//!   ART's decoding, through `NewString`.
//!
//! The table is process-wide, so the JDK's and our own natives see ART's encoding too, as
//! every caller does on Android.
//!
//! Spec references: JNI specification ch. 4 ("String Operations"), ch. 3 ("Modified UTF-8
//! Strings"); ART `runtime/jni/jni_internal.cc` (`VisitUtf8Chars`, `NewStringUTFVisitor`,
//! `GetStringUTFChars`, `GetStringUTFLength`, `GetStringUTFRegion`) and
//! `libdexfile/dex/utf-inl.h` (`ConvertUtf16ToUtf8`) @ android-15.0.0_r36.

use std::{
    ffi::{CStr, c_char},
    sync::OnceLock,
};

use jni::sys::{JNIEnv, JNINativeInterface_, jboolean, jchar, jsize, jstring};

type GetChars = unsafe extern "system" fn(*mut JNIEnv, jstring, *mut jboolean) -> *const c_char;
type GetLength = unsafe extern "system" fn(*mut JNIEnv, jstring) -> jsize;
type NewUtf = unsafe extern "system" fn(*mut JNIEnv, *const c_char) -> jstring;

/// HotSpot's `GetStringUTFChars`, `GetStringUTFLength` and `NewStringUTF`.
static ORIGINAL: OnceLock<(GetChars, GetLength, NewUtf)> = OnceLock::new();

/// Points `table`'s four UTF-8 string functions at ours.
///
/// # Safety
/// `table` is the JVM's function table, about to be installed.
pub(super) unsafe fn patch(table: &mut JNINativeInterface_) -> Result<(), String> {
    let (Some(chars), Some(length), Some(new)) = (
        table.GetStringUTFChars,
        table.GetStringUTFLength,
        table.NewStringUTF,
    ) else {
        return Err("no GetStringUTFChars, GetStringUTFLength or NewStringUTF".into());
    };
    let _ = ORIGINAL.set((chars, length, new));
    table.GetStringUTFChars = Some(get_string_utf_chars);
    table.GetStringUTFLength = Some(get_string_utf_length);
    table.GetStringUTFRegion = Some(get_string_utf_region);
    table.NewStringUTF = Some(new_string_utf);
    Ok(())
}

unsafe extern "system" fn get_string_utf_chars(
    env: *mut JNIEnv,
    string: jstring,
    is_copy: *mut jboolean,
) -> *const c_char {
    // SAFETY: installed only after ORIGINAL was set; the caller's arguments, unchanged.
    let chars = unsafe { ORIGINAL.get().unwrap_unchecked().0(env, string, is_copy) };
    if chars.is_null() {
        return chars;
    }
    // SAFETY: HotSpot returns its own NUL-terminated copy, writable and ours until the
    // caller releases it; the rewrite only shortens it.
    unsafe {
        let len = CStr::from_ptr(chars).to_bytes().len();
        let bytes = std::slice::from_raw_parts_mut(chars.cast_mut().cast::<u8>(), len + 1);
        let kept = join_surrogates(&mut bytes[..len]);
        bytes[kept] = 0;
    }
    chars
}

unsafe extern "system" fn get_string_utf_length(env: *mut JNIEnv, string: jstring) -> jsize {
    // SAFETY: as in `get_string_utf_chars`. Between the critical calls no other JNI
    // function is called; the characters are read within the string's length.
    unsafe {
        let modified = ORIGINAL.get().unwrap_unchecked().1(env, string);
        let f = &**env;
        if string.is_null() || modified == f.GetStringLength.unwrap_unchecked()(env, string) {
            return modified;
        }
        let units = f.GetStringLength.unwrap_unchecked()(env, string) as usize;
        let chars = f.GetStringCritical.unwrap_unchecked()(env, string, std::ptr::null_mut());
        if chars.is_null() {
            return modified;
        }
        let pairs = surrogate_pairs(std::slice::from_raw_parts(chars, units));
        f.ReleaseStringCritical.unwrap_unchecked()(env, string, chars);
        modified - 2 * pairs as jsize
    }
}

unsafe extern "system" fn get_string_utf_region(
    env: *mut JNIEnv,
    string: jstring,
    start: jsize,
    len: jsize,
    buf: *mut c_char,
) {
    // SAFETY: `GetStringRegion` checks the range against the string (and throws as ART
    // does); `buf` has room for the region's encoding and a NUL by the function's contract.
    unsafe {
        let f = &**env;
        let mut units = vec![0u16; len.max(0) as usize];
        f.GetStringRegion.unwrap_unchecked()(env, string, start, len, units.as_mut_ptr());
        if f.ExceptionCheck.unwrap_unchecked()(env) != 0 || buf.is_null() {
            return;
        }
        let mut out = buf.cast::<u8>();
        encode(&units, |b| {
            out.write(b);
            out = out.add(1);
        });
        out.write(0);
    }
}

unsafe extern "system" fn new_string_utf(env: *mut JNIEnv, utf: *const c_char) -> jstring {
    // SAFETY: installed only after ORIGINAL was set; `utf` is NUL-terminated when not null.
    unsafe {
        let original = ORIGINAL.get().unwrap_unchecked().2;
        if utf.is_null() {
            return original(env, utf);
        }
        let bytes = CStr::from_ptr(utf).to_bytes();
        if !bytes.iter().any(|&b| b >= 0xf0) {
            return original(env, utf);
        }
        let units = decode(bytes);
        (**env).NewString.unwrap_unchecked()(env, units.as_ptr(), units.len() as jsize)
    }
}

/// Whether `b` starts with a surrogate in the given range of second bytes, as Modified
/// UTF-8 encodes it (`ED A0..AF xx` a lead, `ED B0..BF xx` a trail).
fn encoded_surrogate(b: &[u8], second: std::ops::RangeInclusive<u8>) -> bool {
    b.len() >= 3 && b[0] == 0xed && second.contains(&b[1])
}

/// Rewrites every surrogate pair encoded as two 3-byte sequences into the 4-byte sequence of
/// its code point, in place; the length of the result.
fn join_surrogates(bytes: &mut [u8]) -> usize {
    let Some(first) = bytes.iter().position(|&b| b == 0xed) else {
        return bytes.len();
    };
    let (mut read, mut write) = (first, first);
    while read < bytes.len() {
        let rest = &bytes[read..];
        if encoded_surrogate(rest, 0xa0..=0xaf) && encoded_surrogate(&rest[3..], 0xb0..=0xbf) {
            let lead = (u32::from(rest[1]) & 0x0f) << 6 | u32::from(rest[2]) & 0x3f;
            let trail = (u32::from(rest[4]) & 0x0f) << 6 | u32::from(rest[5]) & 0x3f;
            let code_point = 0x10000 + (lead << 10 | trail);
            bytes[write] = 0xf0 | (code_point >> 18) as u8;
            bytes[write + 1] = 0x80 | (code_point >> 12 & 0x3f) as u8;
            bytes[write + 2] = 0x80 | (code_point >> 6 & 0x3f) as u8;
            bytes[write + 3] = 0x80 | (code_point & 0x3f) as u8;
            read += 6;
            write += 4;
        } else {
            bytes[write] = bytes[read];
            read += 1;
            write += 1;
        }
    }
    write
}

fn is_lead(unit: jchar) -> bool {
    unit & 0xfc00 == 0xd800
}

fn is_trail(unit: jchar) -> bool {
    unit & 0xfc00 == 0xdc00
}

/// The valid surrogate pairs in `units`: each is two bytes shorter in ART's encoding.
fn surrogate_pairs(units: &[jchar]) -> usize {
    let (mut pairs, mut i) = (0, 0);
    while i + 1 < units.len() {
        if is_lead(units[i]) && is_trail(units[i + 1]) {
            pairs += 1;
            i += 1;
        }
        i += 1;
    }
    pairs
}

/// ART's `ConvertUtf16ToUtf8` as its JNI uses it: U+0000 in two bytes, a valid surrogate
/// pair in four, an unpaired surrogate in three.
fn encode(units: &[jchar], mut append: impl FnMut(u8)) {
    let mut i = 0;
    while i < units.len() {
        let unit = u32::from(units[i]);
        if unit != 0 && unit < 0x80 {
            append(unit as u8);
        } else if unit < 0x800 {
            append(0xc0 | (unit >> 6) as u8);
            append(0x80 | (unit & 0x3f) as u8);
        } else if is_lead(units[i]) && units.get(i + 1).is_some_and(|&t| is_trail(t)) {
            let code_point = 0x10000 + ((unit & 0x3ff) << 10 | u32::from(units[i + 1]) & 0x3ff);
            i += 1;
            append(0xf0 | (code_point >> 18) as u8);
            append(0x80 | (code_point >> 12 & 0x3f) as u8);
            append(0x80 | (code_point >> 6 & 0x3f) as u8);
            append(0x80 | (code_point & 0x3f) as u8);
        } else {
            append(0xe0 | (unit >> 12) as u8);
            append(0x80 | (unit >> 6 & 0x3f) as u8);
            append(0x80 | (unit & 0x3f) as u8);
        }
        i += 1;
    }
}

/// ART's `NewStringUTF` decoding (`VisitUtf8Chars`): the lead byte alone decides a
/// sequence's length, continuation bytes are not checked, a 4-byte sequence becomes a
/// surrogate pair, and a sequence cut off by the end becomes one `?`.
fn decode(bytes: &[u8]) -> Vec<jchar> {
    let mut units = Vec::with_capacity(bytes.len());
    let mut rest = bytes;
    while let Some(&lead) = rest.first() {
        let len = match lead {
            0x00..=0x7f => 1,
            _ if lead & 0x20 == 0 => 2,
            _ if lead & 0x10 == 0 => 3,
            _ => 4,
        };
        if rest.len() < len {
            units.push(jchar::from(b'?'));
            break;
        }
        let bits = |i: usize| u32::from(rest[i]) & 0x3f;
        let lead = u32::from(lead);
        match len {
            1 => units.push(lead as jchar),
            2 => units.push(((lead & 0x1f) << 6 | bits(1)) as jchar),
            3 => units.push(((lead & 0x0f) << 12 | bits(1) << 6 | bits(2)) as jchar),
            _ => {
                let code_point = (lead & 0x0f) << 18 | bits(1) << 12 | bits(2) << 6 | bits(3);
                let offset = code_point.wrapping_sub(0x10000);
                units.push((0xd800 | offset >> 10 & 0x3ff) as jchar);
                units.push((0xdc00 | offset & 0x3ff) as jchar);
            }
        }
        rest = &rest[len..];
    }
    units
}

#[cfg(test)]
mod tests {
    use super::*;

    /// "a", U+1F600 as HotSpot encodes it, "é", U+0000, an unpaired lead, "z".
    const MODIFIED: &[u8] = b"a\xed\xa0\xbd\xed\xb8\x80\xc3\xa9\xc0\x80\xed\xa0\xbdz";
    /// The same string as ART encodes it.
    const ART: &[u8] = b"a\xf0\x9f\x98\x80\xc3\xa9\xc0\x80\xed\xa0\xbdz";
    const UNITS: &[jchar] = &[0x61, 0xd83d, 0xde00, 0xe9, 0, 0xd83d, 0x7a];

    #[test]
    fn hotspot_surrogate_pairs_become_four_byte_sequences() {
        let mut bytes = MODIFIED.to_vec();
        let len = join_surrogates(&mut bytes);
        assert_eq!(&bytes[..len], ART);
        // Nothing to join: untouched, CJK (lead bytes E3..E9) and U+D7FF (ED 9F BF) included.
        for same in ["plain", "日本語 \u{d7ff}", ""] {
            let mut bytes = same.as_bytes().to_vec();
            let len = join_surrogates(&mut bytes);
            assert_eq!(&bytes[..len], same.as_bytes());
        }
    }

    #[test]
    fn length_and_region_match_the_joined_bytes() {
        assert_eq!(MODIFIED.len() - 2 * surrogate_pairs(UNITS), ART.len());
        assert_eq!(
            surrogate_pairs(&[0xdc00, 0xd800, 0xd800, 0xdc00, 0xdc00]),
            1
        );
        let mut out = Vec::new();
        encode(UNITS, |b| out.push(b));
        assert_eq!(out, ART);
    }

    #[test]
    fn four_byte_input_decodes_as_art_does() {
        assert_eq!(decode(ART), UNITS);
        assert_eq!(decode("😀".as_bytes()), [0xd83d, 0xde00]);
        // Cut off by the end: one replacement character.
        assert_eq!(decode(b"ok\xf0\x9f"), [0x6f, 0x6b, 0x3f]);
    }
}
