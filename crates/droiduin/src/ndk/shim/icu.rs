//! Android's ICU4C libraries: `libicuuc.so` and `libicui18n.so` (platform libraries in
//! `/system/lib64` that apps `dlopen` by name or by that path, as SQLite builds with ICU
//! collation do), and the NDK's `libicu.so` (API 31) over both. They are the host's ICU.
//!
//! ICU renames every C function with its major version (`ucol_open` is `ucol_open_75` on
//! Android 15 and `ucol_open_78` in a host's ICU 78); the NDK's `libicu.so` exports the
//! plain names. Apps that load the platform libraries find the suffix themselves (from
//! `android.icu.util.VersionInfo.ICU_VERSION`, or the library file's symbol names) and ask
//! for `<name>_<major>` with whatever major they found. So a name binds with the host's
//! suffix in place of any it has: ICU's stable C API keeps its signatures across majors
//! (which is what lets Android ship it unversioned in `libicu.so`).
//!
//! Without an ICU on the host the libraries are missing, as they would be on a system
//! that does not ship them: `dlopen` fails and the app takes its own fallback.
//!
//! Spec references: ICU4C `common/unicode/urename.h` and `uvernum.h` (`U_ICU_ENTRY_POINT_RENAME`);
//! NDK `libicu.map.txt` and bionic `linker/ld.config.format.md` (the platform's ICU in
//! `/system/lib64` reached by path) @ android-15.0.0_r36.

use std::{
    ffi::{CString, c_void},
    sync::OnceLock,
};

/// The bionic names of the ICU libraries.
pub(super) const NAMES: [&str; 3] = ["libicuuc.so", "libicui18n.so", "libicu.so"];

/// The oldest and newest ICU majors looked for on the host (ICU 60 is from 2017).
const MAJORS: std::ops::RangeInclusive<u32> = 60..=120;

/// The host's ICU: its common and i18n libraries' handles, and its major version.
struct Host {
    uc: usize,
    i18n: usize,
    major: u32,
}

/// The host's ICU, opened once; `None` when it has none.
fn host() -> Option<&'static Host> {
    static HOST: OnceLock<Option<Host>> = OnceLock::new();
    HOST.get_or_init(|| {
        MAJORS.rev().find_map(|major| {
            let uc = open(&format!("libicuuc.so.{major}"))?;
            let i18n = open(&format!("libicui18n.so.{major}"))?;
            Some(Host { uc, i18n, major })
        })
    })
    .as_ref()
}

fn open(soname: &str) -> Option<usize> {
    let name = CString::new(soname).ok()?;
    // SAFETY: dlopen of a host system library by soname; it stays loaded.
    let h = unsafe { ::libc::dlopen(name.as_ptr(), ::libc::RTLD_NOW | ::libc::RTLD_LOCAL) };
    (!h.is_null()).then_some(h as usize)
}

/// Whether the host has an ICU for these libraries to stand for.
pub(super) fn available() -> bool {
    host().is_some()
}

/// `name` without a trailing ICU version suffix (`_` and digits).
fn unversioned(name: &[u8]) -> &[u8] {
    let digits = name.iter().rev().take_while(|b| b.is_ascii_digit()).count();
    match name.len().checked_sub(digits + 1) {
        Some(i) if digits > 0 && name[i] == b'_' => &name[..i],
        _ => name,
    }
}

/// What `name` (plain or with any major's suffix) binds to in the host's ICU.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    let host = host()?;
    let find = |sym: &[u8]| {
        let sym = CString::new(sym).ok()?;
        [host.uc, host.i18n].into_iter().find_map(|h| {
            // SAFETY: dlsym on a handle dlopen returned.
            let a = unsafe { ::libc::dlsym(h as *mut c_void, sym.as_ptr()) } as usize;
            (a != 0).then_some(a)
        })
    };
    let suffixed = |base: &[u8]| {
        let mut s = base.to_vec();
        s.extend_from_slice(format!("_{}", host.major).as_bytes());
        find(&s)
    };
    let base = unversioned(name);
    suffixed(base)
        // A name that ends in digits of its own, and an ICU built without renaming.
        .or_else(|| (base.len() != name.len()).then(|| suffixed(name)).flatten())
        .or_else(|| find(base))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn version_suffixes_come_off() {
        assert_eq!(unversioned(b"ucol_open_75"), b"ucol_open");
        assert_eq!(unversioned(b"ucol_open"), b"ucol_open");
        assert_eq!(unversioned(b"u_strToUTF8"), b"u_strToUTF8");
        assert_eq!(unversioned(b"_75"), b"");
        assert_eq!(unversioned(b"75"), b"75");
    }

    /// Any major's name, and the plain one, bind to the host's function.
    #[test]
    fn names_bind_with_the_host_suffix() {
        if !available() {
            return; // no ICU on this host
        }
        // dlopen("/system/lib64/libicuuc.so") finds the virtual library by its file name.
        assert!(NAMES.iter().all(|n| super::super::system_lib(n).is_some()));
        let plain = lookup(b"u_foldCase").expect("u_foldCase");
        assert_eq!(lookup(b"u_foldCase_75"), Some(plain));
        assert_eq!(lookup(b"u_foldCase_68"), Some(plain));
        assert!(lookup(b"ucol_open_75").is_some(), "i18n functions");
        assert!(lookup(b"no_such_function_75").is_none());
        // SAFETY: u_foldCase(UChar32, uint32_t options) folds a code point.
        let fold: extern "C" fn(i32, u32) -> i32 = unsafe { std::mem::transmute(plain) };
        assert_eq!(fold('A' as i32, 0), 'a' as i32);
    }
}
