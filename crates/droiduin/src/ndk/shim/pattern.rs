//! POSIX pattern matching with bionic's (NetBSD-derived) ABI over glibc's implementations:
//! - `regex_t` is 32 bytes on bionic (64 on glibc): ours keeps a boxed glibc `regex_t` in
//!   its `re_g` field. `regmatch_t` offsets are `ssize_t` (8 bytes, glibc: 4) and the
//!   `REG_NOSUB`/`REG_NEWLINE` bits are swapped; translated. `REG_NOSPEC`/`REG_PEND` have no
//!   glibc counterpart and fail with `REG_INVARG`. Error codes 1..13 match.
//! - `glob_t` has bionic's own field order (`gl_matchc`, `gl_errfunc`, ...) and BSD flag
//!   and error numbers: `glob` runs glibc's into a glibc `glob_t` kept in a side table
//!   (`GLOB_APPEND` continues it, `globfree` frees it), whose path vector the app's
//!   `gl_pathv` points to. `GLOB_ALTDIRFUNC` fails with `GLOB_NOSYS`; `GLOB_QUOTE` is
//!   glibc's default and `GLOB_LIMIT` is ignored.
//! - `fnmatch`'s `FNM_NOESCAPE` (1) and `FNM_PATHNAME` (2) are swapped against glibc's;
//!   the other flags and the results match.
//!
//! Spec references: bionic `libc/include/regex.h`, `glob.h`, `fnmatch.h` @ android-15.0.0_r36.

use std::{
    ffi::{c_char, c_int},
    mem::MaybeUninit,
    sync::Mutex,
};

use ::libc::{glob_t, regex_t, regmatch_t, size_t};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"regcomp" => regcomp as *const () as usize,
        b"regexec" => regexec as *const () as usize,
        b"regerror" => regerror as *const () as usize,
        b"regfree" => regfree as *const () as usize,
        b"glob" => glob as *const () as usize,
        b"globfree" => globfree as *const () as usize,
        b"fnmatch" => fnmatch as *const () as usize,
        _ => return None,
    })
}

// ---- fnmatch ----

/// Bionic's `FNM_NOESCAPE`/`FNM_PATHNAME` bits swapped into glibc's.
fn fnmatch_flags(flags: c_int) -> c_int {
    (flags & !3) | (flags & 1) << 1 | (flags & 2) >> 1
}

/// # Safety
/// As `fnmatch`.
unsafe extern "C" fn fnmatch(pattern: *const c_char, s: *const c_char, flags: c_int) -> c_int {
    // SAFETY: per the contract.
    unsafe { ::libc::fnmatch(pattern, s, fnmatch_flags(flags)) }
}

// ---- regex ----

/// Bionic's `regex_t`.
#[repr(C)]
struct Regex {
    magic: c_int,
    nsub: size_t,
    endp: *const c_char,
    /// Ours: the glibc `regex_t`.
    g: *mut regex_t,
}

/// Bionic's `regmatch_t`.
#[repr(C)]
#[derive(Clone, Copy)]
struct Match {
    so: isize,
    eo: isize,
}

/// `MAGIC1` of NetBSD's regex: `('r' << 8) + 'e'`.
const MAGIC: c_int = 0x7265;
const REG_INVARG: c_int = 16;

/// # Safety
/// `re` points to a bionic `regex_t`; `pattern` is NUL-terminated.
unsafe extern "C" fn regcomp(re: *mut Regex, pattern: *const c_char, flags: c_int) -> c_int {
    const EXTENDED: c_int = 0o1;
    const ICASE: c_int = 0o2;
    const NOSUB: c_int = 0o4;
    const NEWLINE: c_int = 0o10;
    if flags & !(EXTENDED | ICASE | NOSUB | NEWLINE) != 0 {
        return REG_INVARG;
    }
    let mut g = flags & (EXTENDED | ICASE);
    if flags & NOSUB != 0 {
        g |= ::libc::REG_NOSUB;
    }
    if flags & NEWLINE != 0 {
        g |= ::libc::REG_NEWLINE;
    }
    let boxed: *mut regex_t = Box::into_raw(Box::new(MaybeUninit::<regex_t>::uninit())).cast();
    // SAFETY: a fresh glibc regex_t for glibc's regcomp; `pattern` per the contract.
    let r = unsafe { ::libc::regcomp(boxed, pattern, g) };
    if r != 0 {
        // SAFETY: regcomp failed, so nothing in it needs regfree; the box is ours.
        drop(unsafe { Box::from_raw(boxed.cast::<MaybeUninit<regex_t>>()) });
        return match r {
            15 => 12, // REG_ESIZE: REG_ESPACE
            16 => 8,  // REG_ERPAREN: REG_EPAREN
            r => r,
        };
    }
    // SAFETY: per the contract; `boxed` was initialized by regcomp.
    unsafe {
        re.write(Regex {
            magic: MAGIC,
            // glibc's re_nsub follows six pointer-sized fields (private in the libc crate).
            nsub: *boxed.cast::<size_t>().add(6),
            endp: std::ptr::null(),
            g: boxed,
        })
    };
    0
}

/// # Safety
/// `re` was compiled by [`regcomp`]; `s` is NUL-terminated; `m` holds `n` matches.
unsafe extern "C" fn regexec(
    re: *const Regex,
    s: *const c_char,
    n: size_t,
    m: *mut Match,
    flags: c_int,
) -> c_int {
    // SAFETY: per the contract.
    let Some(re) = (unsafe { re.as_ref() }).filter(|r| r.magic == MAGIC && !r.g.is_null()) else {
        return REG_INVARG;
    };
    const STARTEND: c_int = 0o4;
    let n = if m.is_null() { 0 } else { n };
    let mut stack = [regmatch_t { rm_so: 0, rm_eo: 0 }; 16];
    let mut heap = Vec::new();
    let gm: &mut [regmatch_t] = if n <= stack.len() {
        &mut stack[..n.max(1)]
    } else {
        heap.resize(n, regmatch_t { rm_so: 0, rm_eo: 0 });
        &mut heap
    };
    if flags & STARTEND != 0 {
        // SAFETY: REG_STARTEND reads pmatch[0], which the caller provides.
        let first = unsafe { *m };
        if first.so < 0 || first.eo < first.so || first.eo > i32::MAX as isize {
            return REG_INVARG;
        }
        gm[0] = regmatch_t {
            rm_so: first.so as i32,
            rm_eo: first.eo as i32,
        };
    }
    // NOTBOL, NOTEOL and STARTEND have the same values in both.
    // SAFETY: a compiled glibc regex; `gm` holds at least `n` entries.
    let r = unsafe { ::libc::regexec(re.g, s, n, gm.as_mut_ptr(), flags & 0o7) };
    if r == 0 {
        for (i, g) in gm.iter().take(n).enumerate() {
            // SAFETY: the caller's `n` matches.
            unsafe {
                *m.add(i) = Match {
                    so: g.rm_so as isize,
                    eo: g.rm_eo as isize,
                }
            };
        }
    }
    r
}

/// # Safety
/// `re` is null or compiled by [`regcomp`]; `buf` holds `size` bytes.
unsafe extern "C" fn regerror(
    code: c_int,
    re: *const Regex,
    buf: *mut c_char,
    size: size_t,
) -> size_t {
    // SAFETY: per the contract.
    let g = unsafe { re.as_ref() }.map_or(std::ptr::null(), |r| r.g.cast_const());
    // SAFETY: glibc accepts a null regex and any code.
    unsafe { ::libc::regerror(code, g, buf, size) }
}

/// # Safety
/// `re` was compiled by [`regcomp`].
unsafe extern "C" fn regfree(re: *mut Regex) {
    // SAFETY: per the contract.
    let Some(re) = (unsafe { re.as_mut() }) else {
        return;
    };
    if re.magic != MAGIC || re.g.is_null() {
        return;
    }
    // SAFETY: the box regcomp made, freed once (`g` is cleared).
    unsafe {
        ::libc::regfree(re.g);
        drop(Box::from_raw(re.g.cast::<MaybeUninit<regex_t>>()));
    }
    re.g = std::ptr::null_mut();
    re.magic = 0;
}

// ---- glob ----

/// Bionic's `glob_t`.
#[repr(C)]
struct Glob {
    pathc: size_t,
    matchc: size_t,
    offs: size_t,
    flags: c_int,
    pathv: *mut *mut c_char,
    errfunc: usize,
    closedir: usize,
    readdir: usize,
    opendir: usize,
    lstat: usize,
    stat: usize,
}

/// Bionic `GLOB_*` flag, glibc flag (0: accepted, no glibc counterpart).
const GLOB_FLAGS: [(c_int, c_int); 12] = [
    (0x0001, ::libc::GLOB_APPEND),
    (0x0002, ::libc::GLOB_DOOFFS),
    (0x0004, ::libc::GLOB_ERR),
    (0x0008, ::libc::GLOB_MARK),
    (0x0010, ::libc::GLOB_NOCHECK),
    (0x0020, ::libc::GLOB_NOSORT),
    (0x2000, ::libc::GLOB_NOESCAPE),
    (0x0080, 1 << 10), // GLOB_BRACE
    (0x0200, 1 << 11), // GLOB_NOMAGIC
    (0x0400, 0),       // GLOB_QUOTE
    (0x0800, 1 << 12), // GLOB_TILDE
    (0x1000, 0),       // GLOB_LIMIT
];
const GLOB_MAGCHAR: c_int = 0x0100;
const GLOB_NOSYS: c_int = -4;

/// The glibc `glob_t` behind each bionic one, by address.
// ponytail: a linear table under a lock; glob is not a hot path.
struct Globs(Vec<(usize, Box<glob_t>)>);

// SAFETY: the glob_t pointers are only used under the lock.
unsafe impl Send for Globs {}

static GLOBS: Mutex<Globs> = Mutex::new(Globs(Vec::new()));

/// # Safety
/// As `glob`, with bionic's `glob_t` and flags.
unsafe extern "C" fn glob(
    pattern: *const c_char,
    flags: c_int,
    errfunc: Option<extern "C" fn(*const c_char, c_int) -> c_int>,
    out: *mut Glob,
) -> c_int {
    // SAFETY: per the contract.
    let Some(out) = (unsafe { out.as_mut() }) else {
        return GLOB_NOSYS;
    };
    let mut g_flags = 0;
    let mut left = flags & !GLOB_MAGCHAR;
    for &(b, g) in &GLOB_FLAGS {
        if flags & b != 0 {
            g_flags |= g;
            left &= !b;
        }
    }
    if left != 0 {
        return GLOB_NOSYS; // GLOB_ALTDIRFUNC or unknown bits
    }
    let key = std::ptr::from_mut(out) as usize;
    let mut globs = GLOBS.lock().unwrap_or_else(|e| e.into_inner());
    let at = globs.0.iter().position(|(k, _)| *k == key);
    let append = flags & 0x0001 != 0;
    let mut g = match (at, append) {
        (Some(i), true) => globs.0.swap_remove(i).1,
        (at, _) => {
            if let Some(i) = at {
                // A reused glob_t without globfree: leaked, as bionic leaks it.
                std::mem::forget(globs.0.swap_remove(i));
            }
            g_flags &= !::libc::GLOB_APPEND;
            // SAFETY: zeroed is an empty glibc glob_t.
            Box::new(unsafe { std::mem::zeroed::<glob_t>() })
        }
    };
    g.gl_offs = out.offs;
    let before = g.gl_pathc;
    // SAFETY: per the contract; `g` is a glibc glob_t from glibc or zeroed.
    let r = unsafe { ::libc::glob(pattern, g_flags, errfunc, &mut *g) };
    out.pathc = g.gl_pathc;
    out.matchc = g.gl_pathc - before;
    out.pathv = g.gl_pathv;
    out.flags = flags & !GLOB_MAGCHAR
        | if g.gl_flags & (1 << 8) != 0 {
            GLOB_MAGCHAR
        } else {
            0
        };
    globs.0.push((key, g));
    match r {
        0 => 0,
        ::libc::GLOB_NOSPACE => -1,
        ::libc::GLOB_ABORTED => -2,
        ::libc::GLOB_NOMATCH => -3,
        _ => GLOB_NOSYS,
    }
}

/// # Safety
/// `out` was filled by [`glob`].
unsafe extern "C" fn globfree(out: *mut Glob) {
    let key = out as usize;
    let g = {
        let mut globs = GLOBS.lock().unwrap_or_else(|e| e.into_inner());
        let Some(i) = globs.0.iter().position(|(k, _)| *k == key) else {
            return;
        };
        globs.0.swap_remove(i).1
    };
    let mut g = g;
    // SAFETY: glibc's own glob_t; per the contract `out` is writable.
    unsafe {
        ::libc::globfree(&mut *g);
        (*out).pathc = 0;
        (*out).matchc = 0;
        (*out).pathv = std::ptr::null_mut();
    }
}

#[cfg(test)]
mod tests {
    use std::ffi::CStr;

    use super::*;

    #[test]
    fn fnmatch_takes_bionic_flags() {
        const NOESCAPE: c_int = 1;
        const PATHNAME: c_int = 2;
        // SAFETY: NUL-terminated strings.
        let m = |p: &CStr, s: &CStr, f| unsafe { fnmatch(p.as_ptr(), s.as_ptr(), f) };
        assert_eq!(m(c"a*", c"a/b", 0), 0);
        assert_eq!(m(c"a*", c"a/b", PATHNAME), ::libc::FNM_NOMATCH);
        assert_eq!(m(c"a\\*", c"a*", 0), 0);
        assert_eq!(m(c"a\\*", c"a\\x", NOESCAPE), 0);
        assert_eq!(m(c"a\\*", c"a\\x", 0), ::libc::FNM_NOMATCH);
    }

    #[test]
    fn regex_compiles_and_matches_with_wide_offsets() {
        // SAFETY: zeroed is a valid bionic regex_t to fill.
        let mut re: Regex = unsafe { std::mem::zeroed() };
        let mut m = [Match { so: -2, eo: -2 }; 3];
        // SAFETY: valid strings and buffers.
        unsafe {
            assert_eq!(regcomp(&mut re, c"([a-z]+)-([0-9]+)".as_ptr(), 0o1), 0);
            assert_eq!(re.nsub, 2);
            assert_eq!(
                regexec(&re, c"id: abc-42!".as_ptr(), 3, m.as_mut_ptr(), 0),
                0
            );
            assert_eq!(
                regexec(&re, c"nothing".as_ptr(), 0, std::ptr::null_mut(), 0),
                1
            );
            regfree(&mut re);
            assert_eq!(regcomp(&mut re, c"(".as_ptr(), 0o1), 8); // REG_EPAREN
            let mut buf = [0 as c_char; 64];
            assert!(regerror(1, std::ptr::null(), buf.as_mut_ptr(), 64) > 0);
        }
        assert_eq!((m[0].so, m[0].eo), (4, 10));
        assert_eq!((m[1].so, m[1].eo), (4, 7));
        assert_eq!((m[2].so, m[2].eo), (8, 10));
    }

    #[test]
    fn glob_fills_bionic_glob_t() {
        let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("src/ndk/shim");
        let pattern = std::ffi::CString::new(format!("{}/[ps]*.rs", dir.display())).unwrap();
        // SAFETY: zeroed is a valid bionic glob_t.
        let mut g: Glob = unsafe { std::mem::zeroed() };
        // SAFETY: valid pattern and glob_t; freed below.
        unsafe {
            assert_eq!(glob(pattern.as_ptr(), 0, None, &mut g), 0);
            let names: Vec<String> = (0..g.pathc)
                .map(|i| {
                    let p = CStr::from_ptr(*g.pathv.add(i)).to_string_lossy();
                    p.rsplit('/').next().unwrap().to_owned()
                })
                .collect();
            assert!(names.contains(&"pattern.rs".to_owned()), "{names:?}");
            assert_eq!(g.matchc, g.pathc);
            assert_ne!(g.flags & GLOB_MAGCHAR, 0);
            globfree(&mut g);
            assert!(g.pathv.is_null());
            assert_eq!(
                glob(c"/nonexistent-droiduin/*".as_ptr(), 0, None, &mut g),
                -3
            );
            globfree(&mut g);
            assert_eq!(glob(c"*".as_ptr(), 0x0040, None, &mut g), GLOB_NOSYS);
        }
    }
}
