//! `droiduin exec-native <executable> [args...]`: runs an app's bionic executable (a PIE
//! that apps ship as `lib*.so` in their native library directory and start with
//! `ProcessBuilder`) in this process, through our loader and shim instead of the kernel,
//! which cannot exec it (its `PT_INTERP` is `/system/bin/linker64`).
//!
//! The executable maps like a library ([`super::load`]: dependencies from its own
//! directory, relocation, `DT_INIT_ARRAY`), then its entry point runs on a fresh stack
//! laid out as the kernel lays out a process's: `argc`, `argv`, `envp`, an empty auxv.
//! Bionic's `_start` passes that block to `__libc_init` (ours, [`libc_init`]), which calls
//! `main` and exits with its status through glibc's `exit` (atexit handlers, stdio
//! flushed). The executable's own `.fini_array` does not run.
//!
//! The app's `LD_LIBRARY_PATH` for the program comes as `DROIDUIN_LD_LIBRARY_PATH`
//! (`droiduin.runtime.ProcessLauncher` renames it: under its own name the host's loader
//! would search it for this binary's libraries): its folders join the loader's search
//! directories, after the needing library's own, before the executable loads. The program
//! itself does not see the variable as `LD_LIBRARY_PATH`, so host programs it starts don't
//! either.
//!
//! Spec references: System V AMD64 ABI 3.4.1 (initial process stack; AArch64 Linux lays it
//! out the same); bionic `libc/arch-common/bionic/crtbegin.c`,
//! `libc/bionic/libc_init_dynamic.cpp` @ android-15.0.0_r36.

use std::{
    ffi::{CString, c_char, c_int, c_void},
    os::unix::ffi::OsStrExt,
    path::Path,
};

/// Stack for the executable's main thread (the kernel's default limit).
const STACK: usize = 8 << 20;

/// Loads `args[0]` and runs it with `args` as its argv; returns only on a load error.
pub(crate) fn run(args: &[String]) -> crate::Result<()> {
    let path = Path::new(
        args.first()
            .ok_or("usage: droiduin exec-native <executable> [args...]")?,
    );
    if let Some(dirs) = std::env::var_os("DROIDUIN_LD_LIBRARY_PATH") {
        super::add_search_dirs(&dirs);
    }
    let loaded = super::load(path)?;
    let entry = loaded.root.entry;
    if entry == loaded.root.bias {
        return Err(format!("{}: no entry point", path.display()).into());
    }
    unsafe extern "C" {
        static environ: *const *const c_char;
    }
    // Leaked: the process ends inside the executable.
    let argv: Vec<CString> = std::iter::once(CString::new(path.as_os_str().as_bytes()))
        .chain(args[1..].iter().map(|a| CString::new(a.as_bytes())))
        .collect::<Result<_, _>>()?;
    let mut block: Vec<usize> = Vec::with_capacity(argv.len() + 64);
    block.push(argv.len());
    block.extend(argv.iter().map(|a| a.as_ptr() as usize));
    block.push(0);
    // SAFETY: glibc's environ is a null-terminated array of C strings.
    let mut env = unsafe { environ };
    // SAFETY: as above.
    while !unsafe { *env }.is_null() {
        // SAFETY: as above, before the terminator.
        block.push(unsafe { *env } as usize);
        env = unsafe { env.add(1) };
    }
    block.extend([0, 0, 0]); // envp terminator, AT_NULL
    std::mem::forget(argv);

    // SAFETY: a fresh private mapping, never unmapped; the block goes at its top, 16-byte
    // aligned as the ABIs require of the initial stack pointer.
    unsafe {
        let stack = libc::mmap(
            std::ptr::null_mut(),
            STACK,
            libc::PROT_READ | libc::PROT_WRITE,
            libc::MAP_PRIVATE | libc::MAP_ANONYMOUS | libc::MAP_STACK | libc::MAP_NORESERVE,
            -1,
            0,
        );
        if stack == libc::MAP_FAILED {
            return Err("cannot map a stack".into());
        }
        let top = stack as usize + STACK;
        let sp = (top - block.len() * size_of::<usize>()) & !15;
        std::ptr::copy_nonoverlapping(block.as_ptr(), sp as *mut usize, block.len());
        // _start reads the block at the stack pointer and never returns. %rdx / x0 = 0: no
        // rtld_fini. The frame pointer and (AArch64) link register are 0: the outermost frame.
        #[cfg(target_arch = "x86_64")]
        std::arch::asm!(
            "mov rsp, {sp}",
            "xor ebp, ebp",
            "jmp {entry}",
            sp = in(reg) sp,
            entry = in(reg) entry,
            in("rdx") 0usize,
            options(noreturn),
        );
        #[cfg(target_arch = "aarch64")]
        std::arch::asm!(
            "mov sp, {sp}",
            "mov x29, xzr",
            "mov x30, xzr",
            "br x16",
            sp = in(reg) sp,
            in("x16") entry,
            in("x0") 0usize,
            options(noreturn),
        );
    }
}

type Main = unsafe extern "C" fn(c_int, *mut *mut c_char, *mut *mut c_char) -> c_int;

/// Bionic's `__libc_init` for a dynamic executable: `exit(main(argc, argv, envp))`.
///
/// # Safety
/// `raw_args` is the initial stack block [`run`] built; `main` is the executable's.
pub(crate) unsafe extern "C" fn libc_init(
    raw_args: *mut usize,
    _onexit: *const c_void,
    main: Main,
    _structors: *const c_void,
) -> ! {
    // SAFETY: per the contract: argc, then argc pointers and a null, then envp.
    unsafe {
        let argc = *raw_args;
        let argv = raw_args.add(1).cast::<*mut c_char>();
        let status = main(argc as c_int, argv, argv.add(argc + 1));
        libc::exit(status)
    }
}
