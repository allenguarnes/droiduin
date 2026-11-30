//! ELF TLS (`PT_TLS`) of loaded libraries: dynamic TLS only, as bionic gives `dlopen`ed
//! libraries, which is every app library.
//!
//! # Design
//!
//! The thread pointer stays glibc's. On x86_64, `%fs:0` points at glibc's TCB, whose first
//! word is its own address, as bionic's `TLS_SLOT_SELF` is, and both keep the stack guard at
//! `%fs:0x28` (bionic's `TLS_SLOT_STACK_GUARD`), so `-fstack-protector` code and
//! `%fs:0`-relative address arithmetic work unchanged. Bionic's other fixed slots
//! (`TLS_SLOT_THREAD_ID` at 0x8 ... `TLS_SLOT_BIONIC_TLS` at 0x48) overlay glibc's
//! `tcbhead_t` fields; only bionic's own libc and runtimes (ART, sanitizers) touch them,
//! and here libc is glibc. Static TLS below the thread pointer belongs to glibc too.
//!
//! On AArch64, `tpidr_el0` points at glibc's two-word TCB (the dtv, as bionic's
//! `TLS_SLOT_DTV`), followed by static TLS, the executable's block first. Bionic keeps its
//! slots 2 to 7 (`TLS_SLOT_APP` at 0x10, `TLS_SLOT_STACK_GUARD` at 0x28, ...
//! `TLS_SLOT_ART_THREAD_SELF` at 0x38) free by aligning executables' TLS segments to 64
//! bytes, but glibc fills such a gap with other libraries' small TLS blocks (libstdc++'s,
//! libgcc_s's). So the executable's TLS segment starts with 48 bytes of our own instead
//! (`.tbionic`, placed by the linker script `build.rs` adds), which glibc puts right after
//! its TCB for every thread, from a zero template: app code reads its stack guard there
//! (LLVM's Android target), 0 on every thread and constant as it must be, and Go keeps its
//! `g` in `TLS_SLOT_APP` as on Android. [`check_slots`] makes sure of the placement.
//!
//! Each library with a `PT_TLS` segment gets a module id ([`register`]); each thread gets a
//! block per module on first access, copied from the module's (relocated) template, found
//! through a per-thread vector (`dtv[module]`, `dtv[0]` its capacity) held in a `.tbss`
//! word of our own. Accesses reach it in three ways:
//! - general/local dynamic: `__tls_get_addr(&{module, offset})`, bound to [`GET_ADDR`];
//! - TLSDESC (`R_X86_64_TLSDESC` with `-mtls-dialect=gnu2`, `R_AARCH64_TLSDESC` always):
//!   the descriptor's function is [`TLSDESC`], which returns the variable's offset from the
//!   thread pointer and preserves every register but the result (`%rax`, `x0`);
//! - initial exec (`R_*_TPOFF64`/`TPREL`): refused, as bionic refuses it for `dlopen`ed
//!   libraries (no static TLS can be added to running threads).
//!
//! Both entry points have an assembly fast path (no call, no lock: two loads and a bounds
//! check); the first access of a module on a thread takes the slow path in Rust, which
//! allocates the block. Blocks are freed when the thread exits (a Rust thread-local
//! destructor, which glibc runs for threads native code creates too).
//!
//! Spec references: ELF Handling For Thread-Local Storage (Drepper), x86-64 psABI §4.4
//! (TLS relocations), "TLS descriptors for x86-64" (Oliva), AArch64 ELF ABI §5.7.12 (TLS
//! relocations); bionic `libc/platform/bionic/tls_defines.h`, `linker/linker_relocate.cpp`,
//! `linker/arch/arm64/tlsdesc_resolver.S` @ android-15.0.0_r36; glibc
//! `elf/dl-tls.c` (`_dl_determine_tlsoffset`).

use std::{
    alloc::{Layout, alloc_zeroed, dealloc},
    ptr,
    sync::{
        OnceLock,
        atomic::{AtomicUsize, Ordering},
    },
};

/// `tls_index` / a TLSDESC argument: a module id (1-based) and an offset in its block.
#[repr(C)]
pub(crate) struct TlsIndex {
    pub module: usize,
    pub offset: usize,
}

/// A `PT_TLS` template: its run-time address, sizes and alignment.
struct Module {
    image: usize,
    filesz: usize,
    layout: Layout,
}

// ponytail: a fixed table keeps the slow path lock-free; raise it if an app ships more
// than 64 libraries with ELF TLS.
const MAX_MODULES: usize = 64;
static MODULES: [OnceLock<Module>; MAX_MODULES] = [const { OnceLock::new() }; MAX_MODULES];
static COUNT: AtomicUsize = AtomicUsize::new(0);

/// Registers a mapped library's TLS template; returns its module id.
pub(crate) fn register(
    image: usize,
    filesz: usize,
    memsz: usize,
    align: usize,
) -> Result<usize, String> {
    if filesz > memsz {
        return Err("PT_TLS file size exceeds its memory size".into());
    }
    let layout =
        Layout::from_size_align(memsz.max(1), align.max(1)).map_err(|_| "bad PT_TLS alignment")?;
    let i = COUNT.fetch_add(1, Ordering::Relaxed);
    let slot = MODULES.get(i).ok_or("too many libraries with ELF TLS")?;
    let _ = slot.set(Module {
        image,
        filesz,
        layout,
    });
    Ok(i + 1)
}

#[cfg(target_arch = "x86_64")]
std::arch::global_asm!(
    // The calling thread's dtv pointer.
    ".section .tbss,\"awT\",@nobits",
    ".balign 8",
    "droiduin_ndk_dtv:",
    ".zero 8",
    ".text",
    // Address of this thread's dtv pointer.
    ".globl droiduin_ndk_dtv_slot",
    ".hidden droiduin_ndk_dtv_slot",
    "droiduin_ndk_dtv_slot:",
    "mov rax, qword ptr [rip + droiduin_ndk_dtv@GOTTPOFF]",
    "add rax, qword ptr fs:0",
    "ret",
    // void *__tls_get_addr(TlsIndex *ti)
    ".globl droiduin_ndk_tls_get_addr",
    ".hidden droiduin_ndk_tls_get_addr",
    "droiduin_ndk_tls_get_addr:",
    "mov rax, qword ptr [rip + droiduin_ndk_dtv@GOTTPOFF]",
    "mov rax, qword ptr fs:[rax]",
    "test rax, rax",
    "jz 1f",
    "mov rcx, qword ptr [rdi]",
    "cmp rcx, qword ptr [rax]",
    "ja 1f",
    "mov rax, qword ptr [rax + rcx*8]",
    "test rax, rax",
    "jz 1f",
    "add rax, qword ptr [rdi + 8]",
    "ret",
    "1:",
    "jmp {slow}",
    // TLSDESC function: %rax = &descriptor, whose second word is a TlsIndex*. Returns the
    // variable's address minus %fs:0 in %rax; every other register is preserved.
    ".globl droiduin_ndk_tlsdesc",
    ".hidden droiduin_ndk_tlsdesc",
    "droiduin_ndk_tlsdesc:",
    "push rcx",
    "push rdx",
    "mov rax, qword ptr [rax + 8]",
    "mov rcx, qword ptr [rip + droiduin_ndk_dtv@GOTTPOFF]",
    "mov rcx, qword ptr fs:[rcx]",
    "test rcx, rcx",
    "jz 2f",
    "mov rdx, qword ptr [rax]",
    "cmp rdx, qword ptr [rcx]",
    "ja 2f",
    "mov rcx, qword ptr [rcx + rdx*8]",
    "test rcx, rcx",
    "jz 2f",
    "add rcx, qword ptr [rax + 8]",
    "sub rcx, qword ptr fs:0",
    "mov rax, rcx",
    "pop rdx",
    "pop rcx",
    "ret",
    // Slow path: save the caller-saved registers and the whole extended state (XSAVE, all
    // components XCR0 enables), call the Rust slow path, restore.
    "2:",
    "push rbp",
    "mov rbp, rsp",
    "push rbx",
    "push rsi",
    "push rdi",
    "push r8",
    "push r9",
    "push r10",
    "push r11",
    "push rax",
    "mov eax, 13",
    "xor ecx, ecx",
    "cpuid",
    "sub rsp, rbx",
    "and rsp, -64",
    // XRSTOR faults on a nonzero reserved header; XSAVE writes only XSTATE_BV.
    "xor eax, eax",
    "mov qword ptr [rsp + 512], rax",
    "mov qword ptr [rsp + 520], rax",
    "mov qword ptr [rsp + 528], rax",
    "mov qword ptr [rsp + 536], rax",
    "mov qword ptr [rsp + 544], rax",
    "mov qword ptr [rsp + 552], rax",
    "mov qword ptr [rsp + 560], rax",
    "mov qword ptr [rsp + 568], rax",
    "mov eax, -1",
    "mov edx, -1",
    "xsave [rsp]",
    "mov rdi, qword ptr [rbp - 64]",
    "call {slow}",
    "mov qword ptr [rbp - 64], rax",
    "mov eax, -1",
    "mov edx, -1",
    "xrstor [rsp]",
    "mov rax, qword ptr [rbp - 64]",
    "sub rax, qword ptr fs:0",
    "lea rsp, [rbp - 56]",
    "pop r11",
    "pop r10",
    "pop r9",
    "pop r8",
    "pop rdi",
    "pop rsi",
    "pop rbx",
    "pop rbp",
    "pop rdx",
    "pop rcx",
    "ret",
    slow = sym get_addr_slow,
);

#[cfg(target_arch = "aarch64")]
std::arch::global_asm!(
    // Bionic's TLS slots 2 to 7 (see the module docs).
    ".section .tbionic,\"awT\",@progbits",
    ".balign 8",
    ".globl droiduin_ndk_bionic_slots",
    ".hidden droiduin_ndk_bionic_slots",
    "droiduin_ndk_bionic_slots:",
    ".zero 48",
    // The calling thread's dtv pointer.
    ".section .tbss,\"awT\",@nobits",
    ".balign 8",
    "droiduin_ndk_dtv:",
    ".zero 8",
    ".text",
    // Address of this thread's dtv pointer.
    ".globl droiduin_ndk_dtv_slot",
    ".hidden droiduin_ndk_dtv_slot",
    "droiduin_ndk_dtv_slot:",
    "mrs x0, tpidr_el0",
    "adrp x1, :gottprel:droiduin_ndk_dtv",
    "ldr x1, [x1, :gottprel_lo12:droiduin_ndk_dtv]",
    "add x0, x0, x1",
    "ret",
    // void *__tls_get_addr(TlsIndex *ti)
    ".globl droiduin_ndk_tls_get_addr",
    ".hidden droiduin_ndk_tls_get_addr",
    "droiduin_ndk_tls_get_addr:",
    "mrs x3, tpidr_el0",
    "adrp x1, :gottprel:droiduin_ndk_dtv",
    "ldr x1, [x1, :gottprel_lo12:droiduin_ndk_dtv]",
    "ldr x1, [x3, x1]",
    "cbz x1, 1f",
    "ldr x2, [x0]",
    "ldr x4, [x1]",
    "cmp x2, x4",
    "b.hi 1f",
    "ldr x1, [x1, x2, lsl #3]",
    "cbz x1, 1f",
    "ldr x2, [x0, #8]",
    "add x0, x1, x2",
    "ret",
    "1:",
    "b {slow}",
    // TLSDESC function: x0 = &descriptor, whose second word is a TlsIndex*. Returns the
    // variable's address minus tpidr_el0 in x0; every other register is preserved (the
    // caller's own sequence clobbers x1 and x30).
    ".globl droiduin_ndk_tlsdesc",
    ".hidden droiduin_ndk_tlsdesc",
    "droiduin_ndk_tlsdesc:",
    "ldr x0, [x0, #8]",
    "stp x1, x2, [sp, #-32]!",
    "stp x3, x4, [sp, #16]",
    "mrs x4, tpidr_el0",
    "adrp x1, :gottprel:droiduin_ndk_dtv",
    "ldr x1, [x1, :gottprel_lo12:droiduin_ndk_dtv]",
    "ldr x1, [x4, x1]",
    "cbz x1, 2f",
    "ldr x2, [x0]",
    "ldr x3, [x1]",
    "cmp x2, x3",
    "b.hi 2f",
    "ldr x1, [x1, x2, lsl #3]",
    "cbz x1, 2f",
    "ldr x2, [x0, #8]",
    "add x1, x1, x2",
    "sub x0, x1, x4",
    "ldp x3, x4, [sp, #16]",
    "ldp x1, x2, [sp], #32",
    "ret",
    // Slow path, as bionic's: save the caller-saved registers but x18 (the platform
    // register) and all of q0..q31, call the Rust slow path, restore.
    "2:",
    "ldp x3, x4, [sp, #16]",
    "ldp x1, x2, [sp], #32",
    "sub sp, sp, #672",
    "stp x29, x30, [sp]",
    "mov x29, sp",
    "stp x1, x2, [sp, #16]",
    "stp x3, x4, [sp, #32]",
    "stp x5, x6, [sp, #48]",
    "stp x7, x8, [sp, #64]",
    "stp x9, x10, [sp, #80]",
    "stp x11, x12, [sp, #96]",
    "stp x13, x14, [sp, #112]",
    "stp x15, x16, [sp, #128]",
    "str x17, [sp, #144]",
    "stp q0, q1, [sp, #160]",
    "stp q2, q3, [sp, #192]",
    "stp q4, q5, [sp, #224]",
    "stp q6, q7, [sp, #256]",
    "stp q8, q9, [sp, #288]",
    "stp q10, q11, [sp, #320]",
    "stp q12, q13, [sp, #352]",
    "stp q14, q15, [sp, #384]",
    "stp q16, q17, [sp, #416]",
    "stp q18, q19, [sp, #448]",
    "stp q20, q21, [sp, #480]",
    "stp q22, q23, [sp, #512]",
    "stp q24, q25, [sp, #544]",
    "stp q26, q27, [sp, #576]",
    "stp q28, q29, [sp, #608]",
    "stp q30, q31, [sp, #640]",
    "bl {slow}",
    "mrs x1, tpidr_el0",
    "sub x0, x0, x1",
    "ldp q30, q31, [sp, #640]",
    "ldp q28, q29, [sp, #608]",
    "ldp q26, q27, [sp, #576]",
    "ldp q24, q25, [sp, #544]",
    "ldp q22, q23, [sp, #512]",
    "ldp q20, q21, [sp, #480]",
    "ldp q18, q19, [sp, #448]",
    "ldp q16, q17, [sp, #416]",
    "ldp q14, q15, [sp, #384]",
    "ldp q12, q13, [sp, #352]",
    "ldp q10, q11, [sp, #320]",
    "ldp q8, q9, [sp, #288]",
    "ldp q6, q7, [sp, #256]",
    "ldp q4, q5, [sp, #224]",
    "ldp q2, q3, [sp, #192]",
    "ldp q0, q1, [sp, #160]",
    "ldr x17, [sp, #144]",
    "ldp x15, x16, [sp, #128]",
    "ldp x13, x14, [sp, #112]",
    "ldp x11, x12, [sp, #96]",
    "ldp x9, x10, [sp, #80]",
    "ldp x7, x8, [sp, #64]",
    "ldp x5, x6, [sp, #48]",
    "ldp x3, x4, [sp, #32]",
    "ldp x1, x2, [sp, #16]",
    "ldp x29, x30, [sp]",
    "add sp, sp, #672",
    "ret",
    slow = sym get_addr_slow,
);

/// Bionic's TLS slots 2 to 7, as offsets from `tpidr_el0`.
#[cfg(target_arch = "aarch64")]
const BIONIC_SLOTS: std::ops::Range<usize> = 0x10..0x40;

/// Checks that our `.tbionic` words are bionic's TLS slots: the linker put them first in
/// the executable's TLS segment and glibc that block right after its TCB.
#[cfg(target_arch = "aarch64")]
pub(crate) fn check_slots() -> Result<(), String> {
    let offset: usize;
    // SAFETY: loads the GOT entry that holds the symbol's offset from the thread pointer.
    unsafe {
        std::arch::asm!(
            "adrp {0}, :gottprel:droiduin_ndk_bionic_slots",
            "ldr {0}, [{0}, :gottprel_lo12:droiduin_ndk_bionic_slots]",
            out(reg) offset,
            options(nostack, readonly),
        )
    };
    if offset != BIONIC_SLOTS.start {
        return Err(format!(
            "bionic's TLS slots are at offset {offset:#x} of the thread pointer, not {:#x}",
            BIONIC_SLOTS.start
        ));
    }
    Ok(())
}

unsafe extern "C" {
    fn droiduin_ndk_dtv_slot() -> *mut *mut usize;
    fn droiduin_ndk_tls_get_addr();
    fn droiduin_ndk_tlsdesc();
}

/// Bionic's `__tls_get_addr`.
pub(crate) fn get_addr() -> usize {
    droiduin_ndk_tls_get_addr as *const () as usize
}

/// The function of a dynamic TLSDESC descriptor whose argument is a `TlsIndex*`.
pub(crate) fn tlsdesc() -> usize {
    droiduin_ndk_tlsdesc as *const () as usize
}

/// Frees the thread's blocks when it exits.
struct Guard;

impl Drop for Guard {
    fn drop(&mut self) {
        // SAFETY: the calling thread's own slot; the blocks were allocated by
        // `get_addr_slow` with their module's layout, the dtv with `dtv_layout`.
        unsafe {
            let slot = droiduin_ndk_dtv_slot();
            let dtv = *slot;
            if dtv.is_null() {
                return;
            }
            *slot = ptr::null_mut();
            let cap = *dtv;
            for m in 1..=cap {
                let block = *dtv.add(m) as *mut u8;
                if let (false, Some(module)) = (block.is_null(), MODULES[m - 1].get()) {
                    dealloc(block, module.layout);
                }
            }
            dealloc(dtv.cast(), dtv_layout(cap));
        }
    }
}

thread_local! {
    static GUARD: Guard = const { Guard };
}

fn dtv_layout(cap: usize) -> Layout {
    Layout::array::<usize>(cap + 1).unwrap()
}

/// The first access to `ti.module` on this thread: grows the dtv, allocates and
/// initializes the block. Aborts on a bad module or allocation failure, as bionic does.
///
/// # Safety
/// `ti` points to a `TlsIndex` the loader wrote.
unsafe extern "C" fn get_addr_slow(ti: *const TlsIndex) -> *mut u8 {
    // SAFETY: per the contract.
    let ti = unsafe { &*ti };
    let Some(module) = ti
        .module
        .checked_sub(1)
        .and_then(|i| MODULES.get(i))
        .and_then(OnceLock::get)
    else {
        eprintln!("F/droiduin: TLS access to unknown module {}", ti.module);
        std::process::abort();
    };
    // SAFETY: this thread's own slot and dtv, which only this thread touches.
    unsafe {
        let slot = droiduin_ndk_dtv_slot();
        let mut dtv = *slot;
        let cap = if dtv.is_null() { 0 } else { *dtv };
        if cap < ti.module {
            let new_cap = COUNT.load(Ordering::Relaxed).clamp(ti.module, MAX_MODULES);
            let grown = alloc_zeroed(dtv_layout(new_cap)) as *mut usize;
            if grown.is_null() {
                std::alloc::handle_alloc_error(dtv_layout(new_cap));
            }
            *grown = new_cap;
            if !dtv.is_null() {
                ptr::copy_nonoverlapping(dtv.add(1), grown.add(1), cap);
                dealloc(dtv.cast(), dtv_layout(cap));
            } else {
                // Registers the exit destructor; after it ran (late TLS access from another
                // destructor), the new blocks leak.
                let _ = GUARD.try_with(|_| {});
            }
            dtv = grown;
            *slot = dtv;
        }
        let mut block = *dtv.add(ti.module) as *mut u8;
        if block.is_null() {
            block = alloc_zeroed(module.layout);
            if block.is_null() {
                std::alloc::handle_alloc_error(module.layout);
            }
            ptr::copy_nonoverlapping(module.image as *const u8, block, module.filesz);
            *dtv.add(ti.module) = block as usize;
        }
        block.add(ti.offset)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[repr(C, align(32))]
    struct Template([u8; 48]);

    type GetAddr = unsafe extern "C" fn(*const TlsIndex) -> *mut u8;

    #[test]
    fn blocks_are_per_thread_copies_of_the_template() {
        static TEMPLATE: Template = Template([7; 48]);
        let module = register(ptr::from_ref(&TEMPLATE) as usize, 16, 48, 32).unwrap();
        // SAFETY: the assembly entry has this C signature.
        let get: GetAddr = unsafe { std::mem::transmute(get_addr()) };
        let ti = TlsIndex { module, offset: 8 };
        // SAFETY: a registered module; offsets within its 48 bytes.
        let (a, again) = unsafe { (get(&ti), get(&ti)) };
        assert_eq!(a, again);
        assert_eq!((a as usize - 8) % 32, 0);
        // SAFETY: inside this thread's block.
        unsafe {
            assert_eq!((*a, *a.add(8)), (7, 0));
            *a = 42;
        }
        let other = std::thread::spawn(move || {
            // SAFETY: as above, on another thread.
            let b = unsafe { get(&TlsIndex { module, offset: 8 }) };
            (b as usize, unsafe { *b })
        })
        .join()
        .unwrap();
        assert_ne!(other.0, a as usize);
        assert_eq!(other.1, 7);
        // SAFETY: still this thread's block.
        assert_eq!(unsafe { *get(&ti) }, 42);
    }

    #[cfg(target_arch = "x86_64")]
    #[test]
    fn tlsdesc_returns_the_offset_from_the_thread_pointer() {
        static TEMPLATE: Template = Template([3; 48]);
        let module = register(ptr::from_ref(&TEMPLATE) as usize, 48, 48, 8).unwrap();
        let ti = TlsIndex { module, offset: 4 };
        let desc = [tlsdesc(), ptr::from_ref(&ti) as usize];
        let (off, tp, keep): (usize, usize, u64);
        // SAFETY: the TLSDESC calling convention: %rax = descriptor; only %rax changes.
        unsafe {
            std::arch::asm!(
                "mov r11, 0x1234",
                // Step over the red zone before pushing a return address.
                "sub rsp, 128",
                "call qword ptr [rax]",
                "add rsp, 128",
                "mov {keep}, r11",
                "mov {tp}, qword ptr fs:0",
                keep = out(reg) keep,
                tp = out(reg) tp,
                inout("rax") desc.as_ptr() => off,
                out("r11") _,
            );
        }
        assert_eq!(keep, 0x1234);
        let addr = tp.wrapping_add(off) as *const u8;
        // SAFETY: the block's byte at offset 4, from the template.
        assert_eq!(unsafe { *addr }, 3);
        // SAFETY: the C entry agrees.
        let get: GetAddr = unsafe { std::mem::transmute(get_addr()) };
        assert_eq!(unsafe { get(&ti) } as *const u8, addr);
    }
    #[cfg(target_arch = "aarch64")]
    #[test]
    fn tlsdesc_returns_the_offset_from_the_thread_pointer() {
        static TEMPLATE: Template = Template([3; 48]);
        let module = register(ptr::from_ref(&TEMPLATE) as usize, 48, 48, 8).unwrap();
        let ti = TlsIndex { module, offset: 4 };
        let desc = [tlsdesc(), ptr::from_ref(&ti) as usize];
        let (off, tp, keep, keep_v): (usize, usize, u64, u64);
        // SAFETY: the TLSDESC calling convention: x0 = descriptor; only x0 changes (and the
        // x1 and x30 of the calling sequence). The first call takes the slow path.
        unsafe {
            std::arch::asm!(
                "mov x2, #0x1234",
                "fmov d16, x2",
                "ldr x1, [x0]",
                "blr x1",
                "mov {keep}, x2",
                "fmov {keep_v}, d16",
                "mrs {tp}, tpidr_el0",
                keep = out(reg) keep,
                keep_v = out(reg) keep_v,
                tp = out(reg) tp,
                inout("x0") desc.as_ptr() => off,
                out("x1") _,
                out("x2") _,
                out("v16") _,
                out("x30") _,
            );
        }
        assert_eq!((keep, keep_v), (0x1234, 0x1234));
        let addr = tp.wrapping_add(off) as *const u8;
        // SAFETY: the block's byte at offset 4, from the template.
        assert_eq!(unsafe { *addr }, 3);
        // SAFETY: the C entry agrees.
        let get: GetAddr = unsafe { std::mem::transmute(get_addr()) };
        assert_eq!(unsafe { get(&ti) } as *const u8, addr);
    }

    #[cfg(target_arch = "aarch64")]
    #[test]
    fn bionic_slots_are_ours_and_zero() {
        check_slots().unwrap();
        let fresh = std::thread::spawn(|| {
            let tp: usize;
            // SAFETY: reads the thread pointer register.
            unsafe { std::arch::asm!("mrs {}, tpidr_el0", out(reg) tp, options(nomem, nostack)) };
            // SAFETY: the slots are mapped words of this thread's TLS area.
            BIONIC_SLOTS
                .step_by(8)
                .map(|o| unsafe { *((tp + o) as *const usize) })
                .collect::<Vec<_>>()
        });
        assert_eq!(fresh.join().unwrap(), [0; 6]);
    }
}
