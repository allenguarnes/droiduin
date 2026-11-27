//! Bionic's unwinder (`_Unwind_*`, exported by its `libc.so` since API 30): the host's
//! `libgcc_s.so.1`, which implements the same Itanium C++ ABI unwinding interface (the
//! `_Unwind_Exception` and context layouts are the ABI's, so code built against LLVM's
//! libunwind runs on it). NDK libraries that do not carry an unwinder of their own (Rust's,
//! such as Tasks.org's `libetebase_jni.so`, and C++ linked without one) import these.
//!
//! libgcc_s finds a frame's FDE through glibc's `dl_iterate_phdr` and `_dl_find_object`,
//! which do not know our libraries. So once a library binds one of these names, every
//! library our loader maps ([`register_frames`]: those loaded so far, then each new one
//! before its initializers run) has its `.eh_frame` registered with libgcc_s's
//! `__register_frame`, which libgcc_s searches before the host's objects. A section without
//! its zero terminator (which libgcc_s walks to) is left out.
//!
//! Bionic's own `__register_frame`/`__deregister_frame` (LLVM libunwind's: one FDE per
//! call) are not forwarded: libgcc_s's take a whole section and would walk past one FDE.
//!
//! Spec references: Itanium C++ ABI, Exception Handling, Level I; LSB 5.0 "Exception Frames"
//! (`.eh_frame`, `.eh_frame_hdr` and the `DW_EH_PE_*` pointer encodings); bionic
//! `libc/libc.map.txt` @ android-15.0.0_r36 (the exported unwinder names).

use std::{
    ffi::c_void,
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicBool, Ordering},
    },
};

use crate::ndk::{
    elf::{PT_GNU_EH_FRAME, PT_LOAD},
    library::Library,
};

/// Bionic's x86_64 unwinder exports, less the frame registration pair.
const NAMES: &[&[u8]] = &[
    b"_Unwind_Backtrace",
    b"_Unwind_DeleteException",
    b"_Unwind_Find_FDE",
    b"_Unwind_FindEnclosingFunction",
    b"_Unwind_ForcedUnwind",
    b"_Unwind_GetCFA",
    b"_Unwind_GetDataRelBase",
    b"_Unwind_GetGR",
    b"_Unwind_GetIP",
    b"_Unwind_GetIPInfo",
    b"_Unwind_GetLanguageSpecificData",
    b"_Unwind_GetRegionStart",
    b"_Unwind_GetTextRelBase",
    b"_Unwind_RaiseException",
    b"_Unwind_Resume",
    b"_Unwind_Resume_or_Rethrow",
    b"_Unwind_SetGR",
    b"_Unwind_SetIP",
];

/// `libgcc_s.so.1`'s handle.
static LIBGCC: OnceLock<usize> = OnceLock::new();
/// Whether a library bound an unwinder function: frames get registered from then on.
static USED: AtomicBool = AtomicBool::new(false);
/// How many of the loaded libraries (in load order) [`register_frames`] has handled.
static REGISTERED: Mutex<usize> = Mutex::new(0);

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    if !name.starts_with(b"_Unwind_") || !NAMES.contains(&name) {
        return None;
    }
    let a = libgcc(name)?;
    USED.store(true, Ordering::Release);
    Some(a)
}

fn libgcc(name: &[u8]) -> Option<usize> {
    super::host_library_symbol(&LIBGCC, "libgcc_s.so.1", name)
}

/// Registers the `.eh_frame` of every library in `libs` (all loaded libraries, in load
/// order) not registered yet, once any library uses the unwinder.
pub(crate) fn register_frames(libs: &[&'static Library]) {
    if !USED.load(Ordering::Acquire) {
        return;
    }
    let Some(register) = libgcc(b"__register_frame") else {
        return;
    };
    // SAFETY: libgcc_s's `void __register_frame(void *begin)`.
    let register: unsafe extern "C" fn(*const c_void) = unsafe { std::mem::transmute(register) };
    let mut done = REGISTERED.lock().unwrap_or_else(|e| e.into_inner());
    for lib in libs.iter().skip(*done) {
        if let Some(eh_frame) = eh_frame(lib) {
            // SAFETY: a terminated `.eh_frame` in this library's mapping, which is never
            // unmapped.
            unsafe { register(eh_frame as *const c_void) };
        }
    }
    *done = libs.len().max(*done);
}

/// The start of `lib`'s `.eh_frame`, from its `.eh_frame_hdr`, if the section is non-empty
/// and ends with its zero terminator inside the same segment.
fn eh_frame(lib: &Library) -> Option<usize> {
    let hdr_ph = lib.phdrs.iter().find(|p| p.kind == PT_GNU_EH_FRAME)?;
    let hdr = lib.bias + hdr_ph.vaddr as usize;
    // SAFETY: the header is inside a mapped, readable segment of `lib` (its PT_LOAD covers
    // PT_GNU_EH_FRAME); the reads below stay within the segment they check against.
    let [version, enc] = unsafe { std::ptr::read_unaligned(hdr as *const [u8; 2]) };
    if version != 1 {
        return None;
    }
    let field = hdr + 4;
    // SAFETY (the three reads): the encoded pointer follows the 4 header bytes, inside the
    // same segment.
    let value = match enc & 0x0f {
        // DW_EH_PE_absptr, udata8, sdata8
        0x00 | 0x04 | 0x0c => unsafe { std::ptr::read_unaligned(field as *const u64) },
        // DW_EH_PE_udata4
        0x03 => u64::from(unsafe { std::ptr::read_unaligned(field as *const u32) }),
        // DW_EH_PE_sdata4
        0x0b => i64::from(unsafe { std::ptr::read_unaligned(field as *const i32) }) as u64,
        _ => return None,
    };
    let start = match enc & 0x70 {
        // absolute, or DW_EH_PE_pcrel
        0x00 => value as usize,
        0x10 => field.wrapping_add(value as usize),
        _ => return None,
    };
    let seg = lib.phdrs.iter().find(|p| {
        p.kind == PT_LOAD && {
            let lo = lib.bias + p.vaddr as usize;
            (lo..lo + p.filesz as usize).contains(&start)
        }
    })?;
    let end = lib.bias + (seg.vaddr + seg.filesz) as usize;
    terminated(start, end).then_some(start)
}

/// Whether the CIE/FDE records from `start` reach a zero length word before `end`, and the
/// section is not empty.
fn terminated(start: usize, end: usize) -> bool {
    let mut at = start;
    while at + 4 <= end {
        // SAFETY: inside the mapped segment [start, end).
        let len = unsafe { std::ptr::read_unaligned(at as *const u32) };
        if len == 0 {
            return at != start;
        }
        let next = if len == u32::MAX {
            if at + 12 > end {
                return false;
            }
            // SAFETY: as above, checked against `end`.
            let len64 = unsafe { std::ptr::read_unaligned((at + 4) as *const u64) };
            (at + 12).checked_add(len64 as usize)
        } else {
            (at + 4).checked_add(len as usize)
        };
        match next {
            Some(n) if n <= end => at = n,
            _ => return false,
        }
    }
    false
}

#[cfg(test)]
mod tests {
    use super::*;

    fn record(body: usize) -> Vec<u8> {
        let mut r = (body as u32).to_le_bytes().to_vec();
        r.resize(4 + body, 0xaa);
        r
    }

    #[test]
    fn a_section_must_end_with_its_terminator() {
        let mut ok = record(20);
        ok.extend(record(12));
        ok.extend([0; 4]);
        let p = ok.as_ptr() as usize;
        assert!(terminated(p, p + ok.len()));
        // Cut before the terminator: the walk runs off the segment.
        assert!(!terminated(p, p + ok.len() - 4));
        // A length past the end.
        let mut bad = record(8);
        bad.extend(0x1000u32.to_le_bytes());
        let p = bad.as_ptr() as usize;
        assert!(!terminated(p, p + bad.len()));
        // Empty: nothing to register.
        let empty = [0u8; 4];
        let p = empty.as_ptr() as usize;
        assert!(!terminated(p, p + 4));
    }

    #[test]
    fn only_bionic_unwinder_names_bind() {
        assert!(lookup(b"_Unwind_RaiseException").is_some());
        assert!(lookup(b"_Unwind_Backtrace").is_some());
        assert_eq!(lookup(b"_Unwind_VRS_Get"), None); // arm only
        assert_eq!(lookup(b"__register_frame"), None);
        assert_eq!(lookup(b"malloc"), None);
    }
}
