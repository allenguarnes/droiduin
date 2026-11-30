// Copyright (C) 2009 The Android Open Source Project
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

// Derived from AOSP external/sqlite/android/PhoneNumberUtils.cpp,
// OldPhoneNumberUtils.cpp and sqlite3_android.cpp @ android-15.0.0_r36

//! The phone-number SQL functions every Android database has (AOSP
//! `register_android_functions`): `PHONE_NUMBERS_EQUAL(a, b[, strict[,
//! min_match]])`, which Contacts Storage's phone lookups, call log filters and
//! aggregation match numbers with, and `_PHONE_NUMBER_STRIPPED_REVERSED(n)`
//! of its legacy API. The comparisons work on bytes, as AOSP's C code does.

use std::ffi::{c_char, c_int};

use libsqlite3_sys as ffi;

/// The loose comparison's default number of trailing digits that must match.
const MIN_MATCH: usize = 7;
/// `_PHONE_NUMBER_STRIPPED_REVERSED`'s longest result (AOSP's buffer).
const STRIPPED_REVERSED_MAX: usize = 40;

/// Two-digit country calling codes (and their one-digit prefixes), indexed by
/// value (AOSP `two_length_country_code_map`).
const TWO_LENGTH_COUNTRY_CODES: [u8; 100] = {
    let mut map = [0u8; 100];
    let codes = [
        0, 1, 7, 20, 27, 28, 30, 31, 32, 33, 34, 36, 39, 40, 43, 44, 45, 46, 47, 48, 49, 51, 52,
        53, 54, 55, 56, 57, 58, 60, 61, 62, 63, 64, 65, 66, 81, 82, 83, 84, 86, 89, 90, 91, 92, 93,
        94, 95, 98,
    ];
    let mut i = 0;
    while i < codes.len() {
        map[codes[i]] = 1;
        i += 1;
    }
    map
};

fn is_country_calling_code(ccc: i32) -> bool {
    (1..100).contains(&ccc) && TWO_LENGTH_COUNTRY_CODES[ccc as usize] != 0
}

fn digit(c: u8) -> Option<i32> {
    c.is_ascii_digit().then(|| i32::from(c - b'0'))
}

fn is_dialable(c: u8) -> bool {
    c.is_ascii_digit() || matches!(c, b'*' | b'#' | b'+')
}

fn is_separator(c: u8) -> bool {
    !is_dialable(c) && !c.is_ascii_alphabetic()
}

/// The rest of `s` after its first digit, taken for a trunk prefix (AOSP
/// `tryGetTrunkPrefixOmittedStr`).
fn trunk_prefix_omitted(s: &[u8]) -> Option<&[u8]> {
    for (i, &c) in s.iter().enumerate() {
        if digit(c).is_some() {
            return Some(&s[i + 1..]);
        } else if is_dialable(c) {
            return None;
        }
    }
    None
}

/// The country calling code `s` starts with and the rest of `s` (AOSP
/// `tryGetCountryCallingCode`; only its first two digits matter).
fn country_calling_code(s: &[u8], accept_thailand_case: bool) -> Option<(i32, &[u8])> {
    let mut state = 0;
    let mut ccc = 0;
    for (i, &c) in s.iter().enumerate() {
        match state {
            0 => match c {
                b'+' => state = 1,
                b'0' => state = 2,
                b'1' if accept_thailand_case => state = 8,
                _ if is_dialable(c) => return None,
                _ => {}
            },
            2 => match c {
                b'0' => state = 3,
                b'1' => state = 4,
                _ if is_dialable(c) => return None,
                _ => {}
            },
            4 => match c {
                b'1' => state = 5,
                _ if is_dialable(c) => return None,
                _ => {}
            },
            1 | 3 | 5 | 6 | 7 => match digit(c) {
                Some(d) if d > 0 => {
                    ccc = ccc * 10 + d;
                    if ccc >= 100 || is_country_calling_code(ccc) {
                        return Some((ccc, &s[i + 1..]));
                    }
                    state = if matches!(state, 1 | 3 | 5) {
                        6
                    } else {
                        state + 1
                    };
                }
                _ if is_dialable(c) => return None,
                _ => {}
            },
            8 => match c {
                b'6' => state = 9,
                _ if is_dialable(c) => return None,
                _ => {}
            },
            9 => return (c == b'6').then(|| (66, &s[i + 1..])),
            _ => return None,
        }
    }
    None
}

/// Whether `s[..=i]` is at most one digit (a trunk prefix) among separators
/// (AOSP `checkPrefixIsIgnorable`).
fn prefix_is_ignorable(s: &[u8], i: isize) -> bool {
    let mut trunk_prefix_read = false;
    for j in (0..=i).rev() {
        let c = s[j as usize];
        if digit(c).is_some() {
            if trunk_prefix_read {
                return false;
            }
            trunk_prefix_read = true;
        } else if is_dialable(c) {
            return false;
        }
    }
    true
}

/// AOSP `phone_number_compare_inter`.
fn compare_inter(org_a: &[u8], org_b: &[u8], accept_thailand_case: bool) -> bool {
    let mut a = org_a;
    let mut b = org_b;
    let ccc_a = country_calling_code(a, accept_thailand_case);
    let ccc_b = country_calling_code(b, accept_thailand_case);
    let mut both_have_ccc = false;
    let mut may_ignore_prefix = true;
    let mut trunk_prefix_omitted_a = false;
    let mut trunk_prefix_omitted_b = false;
    match (ccc_a, ccc_b) {
        (Some((ca, ra)), Some((cb, rb))) => {
            if ca != cb {
                return false;
            }
            may_ignore_prefix = false;
            both_have_ccc = true;
            (a, b) = (ra, rb);
        }
        (None, None) => may_ignore_prefix = false,
        _ => {
            match ccc_a {
                Some((_, ra)) => a = ra,
                None => {
                    a = trunk_prefix_omitted(a).unwrap_or(a);
                    trunk_prefix_omitted_a = true;
                }
            }
            match ccc_b {
                Some((_, rb)) => b = rb,
                None => {
                    b = trunk_prefix_omitted(b).unwrap_or(b);
                    trunk_prefix_omitted_b = true;
                }
            }
        }
    }

    let mut i_a = a.len() as isize - 1;
    let mut i_b = b.len() as isize - 1;
    while i_a >= 0 && i_b >= 0 {
        let mut skip = false;
        let (ch_a, ch_b) = (a[i_a as usize], b[i_b as usize]);
        if is_separator(ch_a) {
            i_a -= 1;
            skip = true;
        }
        if is_separator(ch_b) {
            i_b -= 1;
            skip = true;
        }
        if !skip {
            if ch_a != ch_b {
                return false;
            }
            i_a -= 1;
            i_b -= 1;
        }
    }

    if may_ignore_prefix {
        let ignorable_a = prefix_is_ignorable(a, i_a);
        if (trunk_prefix_omitted_a && i_a >= 0) || !ignorable_a {
            return accept_thailand_case && compare_inter(org_a, org_b, false);
        } else if ignorable_a && trunk_prefix_omitted_b {
            let cmp_prefixes = i_a == 0 && is_dialable(a[0]);
            if cmp_prefixes && org_b.first() != Some(&a[0]) {
                return false;
            }
        }
        let ignorable_b = prefix_is_ignorable(b, i_b);
        if (trunk_prefix_omitted_b && i_b >= 0) || !ignorable_b {
            return accept_thailand_case && compare_inter(org_a, org_b, false);
        } else if ignorable_b && trunk_prefix_omitted_a {
            let cmp_prefixes = i_b == 0 && is_dialable(b[0]);
            if cmp_prefixes && org_a.first() != Some(&b[0]) {
                return false;
            }
        }
    } else {
        // A '1' (the North American trunk prefix) may be left over once.
        let mut may_be_namp = !both_have_ccc;
        for rest in [&a[..(i_a + 1) as usize], &b[..(i_b + 1) as usize]] {
            for &c in rest.iter().rev() {
                if is_dialable(c) {
                    if may_be_namp && c == b'1' {
                        may_be_namp = false;
                    } else {
                        return false;
                    }
                }
            }
        }
    }
    true
}

/// AOSP `phone_number_compare_strict`.
pub(super) fn compare_strict(a: &[u8], b: &[u8]) -> bool {
    compare_inter(a, b, true)
}

fn is_non_separator(c: u8) -> bool {
    is_dialable(c)
}

/// Whether `a` is an international prefix among separators (AOSP
/// `matchIntlPrefix`).
fn match_intl_prefix(a: &[u8]) -> bool {
    let mut state = 0;
    for &c in a {
        match state {
            0 => match c {
                b'+' => state = 1,
                b'0' => state = 2,
                _ if is_non_separator(c) => return false,
                _ => {}
            },
            2 => match c {
                b'0' => state = 3,
                b'1' => state = 4,
                _ if is_non_separator(c) => return false,
                _ => {}
            },
            4 => match c {
                b'1' => state = 5,
                _ if is_non_separator(c) => return false,
                _ => {}
            },
            _ if is_non_separator(c) => return false,
            _ => {}
        }
    }
    matches!(state, 1 | 3 | 5)
}

/// Whether `a` is a non-US trunk prefix '0' among separators (AOSP
/// `matchTrunkPrefix`).
fn match_trunk_prefix(a: &[u8]) -> bool {
    let mut found = false;
    for &c in a {
        if c == b'0' && !found {
            found = true;
        } else if is_non_separator(c) {
            return false;
        }
    }
    found
}

/// Whether `a` is an international prefix and a country code of up to three
/// digits (AOSP `matchIntlPrefixAndCC`).
fn match_intl_prefix_and_cc(a: &[u8]) -> bool {
    let mut state = 0;
    for &c in a {
        match state {
            0 => match c {
                b'+' => state = 1,
                b'0' => state = 2,
                _ if is_non_separator(c) => return false,
                _ => {}
            },
            2 => match c {
                b'0' => state = 3,
                b'1' => state = 4,
                _ if is_non_separator(c) => return false,
                _ => {}
            },
            4 => match c {
                b'1' => state = 5,
                _ if is_non_separator(c) => return false,
                _ => {}
            },
            1 | 3 | 5 => match c {
                _ if c.is_ascii_digit() => state = 6,
                _ if is_non_separator(c) => return false,
                _ => {}
            },
            6 | 7 => match c {
                _ if c.is_ascii_digit() => state += 1,
                _ if is_non_separator(c) => return false,
                _ => {}
            },
            _ if is_non_separator(c) => return false,
            _ => {}
        }
    }
    matches!(state, 6..=8)
}

/// AOSP `phone_number_compare_loose_with_minmatch`: the numbers' last
/// `min_match` dialable characters match, and what is left over is a
/// trunk or international prefix.
pub(super) fn compare_loose(a: &[u8], b: &[u8], min_match: usize) -> bool {
    if a.is_empty() || b.is_empty() {
        return false;
    }
    let mut ia = a.len() as isize - 1;
    let mut ib = b.len() as isize - 1;
    let mut matched = 0;
    let (mut separators_a, mut separators_b) = (0, 0);
    while ia >= 0 && ib >= 0 {
        let mut skip = false;
        let ca = a[ia as usize];
        if !is_non_separator(ca) {
            ia -= 1;
            skip = true;
            separators_a += 1;
        }
        let cb = b[ib as usize];
        if !is_non_separator(cb) {
            ib -= 1;
            skip = true;
            separators_b += 1;
        }
        if !skip {
            if cb != ca {
                break;
            }
            ia -= 1;
            ib -= 1;
            matched += 1;
        }
    }
    if matched < min_match {
        // As many dialable characters on both sides, all matched: 404-04 and 40404.
        let (len_a, len_b) = (a.len() - separators_a, b.len() - separators_b);
        return len_a == len_b && len_a == matched;
    }
    if ia < 0 || ib < 0 {
        return true;
    }
    let (rest_a, rest_b) = (&a[..(ia + 1) as usize], &b[..(ib + 1) as usize]);
    if match_intl_prefix(rest_a) && match_intl_prefix(rest_b) {
        return true;
    }
    if match_trunk_prefix(rest_a) && match_intl_prefix_and_cc(rest_b) {
        return true;
    }
    if match_trunk_prefix(rest_b) && match_intl_prefix_and_cc(rest_a) {
        return true;
    }
    // A country's local extra digit (France, Russia) when one side starts with '+'.
    let (a_plus, b_plus) = (a[0] == b'+', b[0] == b'+');
    let a_ignore = a_plus && (0..=1).contains(&(ia - ib));
    let b_ignore = b_plus && (0..=1).contains(&(ib - ia));
    ia < 4 && ib < 4 && (a_ignore || b_ignore) && !(a_plus && b_plus)
}

/// AOSP `phone_number_stripped_reversed_inter`: the dialable characters of
/// `n` reversed, one `+` kept; a `,` or `;` (pause, wait) drops what came
/// after it.
pub(super) fn stripped_reversed(n: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(STRIPPED_REVERSED_MAX);
    let mut seen_plus = false;
    for &c in n.iter().rev() {
        match c {
            b'0'..=b'9' | b'*' | b'#' | b'N' => {
                if out.len() < STRIPPED_REVERSED_MAX {
                    out.push(c);
                }
            }
            b'+' if !seen_plus => {
                if out.len() < STRIPPED_REVERSED_MAX {
                    out.push(c);
                }
                seen_plus = true;
            }
            b',' | b';' => out.clear(),
            _ => {}
        }
    }
    out
}

/// The text of argument `i`, or `None` for SQL NULL.
///
/// # Safety
/// `argv` must hold at least `i + 1` protected values of a live call.
unsafe fn text<'a>(argv: *mut *mut ffi::sqlite3_value, i: usize) -> Option<&'a [u8]> {
    // SAFETY: guaranteed by the caller; text is read before its length.
    unsafe {
        let v = *argv.add(i);
        let p = ffi::sqlite3_value_text(v);
        if p.is_null() {
            return None;
        }
        Some(std::slice::from_raw_parts(
            p,
            ffi::sqlite3_value_bytes(v) as usize,
        ))
    }
}

unsafe extern "C" fn phone_numbers_equal(
    ctx: *mut ffi::sqlite3_context,
    argc: c_int,
    argv: *mut *mut ffi::sqlite3_value,
) {
    // SAFETY: SQLite passes `argc` (2 to 4, as registered) arguments.
    unsafe {
        let (Some(a), Some(b)) = (text(argv, 0), text(argv, 1)) else {
            ffi::sqlite3_result_null(ctx);
            return;
        };
        let strict = argc >= 3 && ffi::sqlite3_value_int(*argv.add(2)) != 0;
        let min_match = match argc {
            4 if !strict => ffi::sqlite3_value_int(*argv.add(3)),
            _ => 0,
        };
        let equal = if strict {
            compare_strict(a, b)
        } else if min_match > 0 {
            compare_loose(a, b, min_match as usize)
        } else {
            compare_loose(a, b, MIN_MATCH)
        };
        ffi::sqlite3_result_int(ctx, c_int::from(equal));
    }
}

unsafe extern "C" fn phone_number_stripped_reversed(
    ctx: *mut ffi::sqlite3_context,
    _argc: c_int,
    argv: *mut *mut ffi::sqlite3_value,
) {
    // SAFETY: SQLite passes one argument, as registered; SQLITE_TRANSIENT copies.
    unsafe {
        let Some(n) = text(argv, 0) else {
            ffi::sqlite3_result_null(ctx);
            return;
        };
        let out = stripped_reversed(n);
        ffi::sqlite3_result_text(
            ctx,
            out.as_ptr().cast::<c_char>(),
            out.len() as c_int,
            ffi::SQLITE_TRANSIENT(),
        );
    }
}

/// Registers the functions on `db` (see the module docs).
pub(super) fn register(db: *mut ffi::sqlite3) -> c_int {
    type Func =
        unsafe extern "C" fn(*mut ffi::sqlite3_context, c_int, *mut *mut ffi::sqlite3_value);
    let functions: [(&std::ffi::CStr, c_int, Func); 4] = [
        (c"PHONE_NUMBERS_EQUAL", 2, phone_numbers_equal),
        (c"PHONE_NUMBERS_EQUAL", 3, phone_numbers_equal),
        (c"PHONE_NUMBERS_EQUAL", 4, phone_numbers_equal),
        (
            c"_PHONE_NUMBER_STRIPPED_REVERSED",
            1,
            phone_number_stripped_reversed,
        ),
    ];
    for (name, argc, f) in functions {
        // SAFETY: `db` is an open handle (caller); the name is a static C string.
        let rc = unsafe {
            ffi::sqlite3_create_function_v2(
                db,
                name.as_ptr(),
                argc,
                ffi::SQLITE_UTF8 | ffi::SQLITE_DETERMINISTIC,
                std::ptr::null_mut(),
                Some(f),
                None,
                None,
                None,
            )
        };
        if rc != ffi::SQLITE_OK {
            return rc;
        }
    }
    ffi::SQLITE_OK
}

#[cfg(test)]
mod tests {
    use super::*;

    // Cases from AOSP's PhoneNumberUtilsTest.cpp and OldPhoneNumberUtilsTest.cpp.
    #[test]
    fn strict_comparison_follows_country_codes_and_trunk_prefixes() {
        let eq = |a: &str, b: &str| compare_strict(a.as_bytes(), b.as_bytes());
        assert!(eq("", ""));
        assert!(eq("999", "999"));
        assert!(!eq("119", "110"));
        assert!(eq("650-253-0000", "6502530000"));
        assert!(eq("650-253-0000", "1 650 253 0000"));
        assert!(eq("+1 650-253-0000", "6502530000"));
        assert!(eq("+81-90-1234-5678", "090-1234-5678"));
        assert!(!eq("+81-90-1234-5678", "+82-90-1234-5678"));
        assert!(!eq("090-1234-5678", "90-1234-5678"));
        assert!(eq("+79161234567", "89161234567"));
        assert!(eq("+33123456789", "0123456789"));
        assert!(eq("+17005554141", "011 1 7005554141"));
        assert!(!eq("+17005554141", "011 11 7005554141"));
        assert!(eq("16610001234", "6610001234"));
    }

    #[test]
    fn loose_comparison_matches_the_last_digits() {
        let eq = |a: &str, b: &str| compare_loose(a.as_bytes(), b.as_bytes(), MIN_MATCH);
        assert!(!eq("", ""));
        assert!(eq("999", "999"));
        assert!(!eq("119", "110"));
        assert!(eq("650-253-0000", "+1 (650) 253-0000"));
        assert!(eq("+1 650-253-0000", "1-650-253-0000"));
        assert!(eq("+44 207 792 3490", "00 207 792 3490"));
        assert!(eq("404-04", "40404"));
        assert!(!eq("5551212", "5551213"));
        assert!(eq("+33 1 23 45 67 89", "01 23 45 67 89"));
    }

    #[test]
    fn stripped_reversed_keeps_dialable_characters() {
        assert_eq!(stripped_reversed(b"+1 (650) 253-0000"), b"00003520561+");
        // The number before its first pause.
        assert_eq!(stripped_reversed(b"123,456"), b"321");
        assert_eq!(stripped_reversed(b"++12"), b"21+");
    }
}
