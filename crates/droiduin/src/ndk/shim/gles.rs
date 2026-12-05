//! `libGLESv2`/`libGLESv3` for native code: the host's library as is ([`super::egl`] binds
//! it), except the entry points a host driver can't take the way apps call them on Android.
//!
//! - `glMaxShaderCompilerThreadsKHR` (GL_KHR_parallel_shader_compile; `...ARB` is the same
//!   function): one call at a time in the process. NVIDIA's driver (620.73) aborts with
//!   `free(): invalid pointer` when two threads, each with its own context current, are in it
//!   at the same time. Rive's renderer calls it whenever it resets its GL state, also while
//!   it is torn down, and an app with two Rive surfaces tears both down at once, each on its
//!   own thread (Spotify, leaving Home). GL allows the calls: contexts on different threads
//!   are independent.
//!
//! Spec: KHR_parallel_shader_compile.

use std::{
    ffi::CStr,
    sync::{Mutex, OnceLock, PoisonError},
};

type MaxShaderCompilerThreads = unsafe extern "C" fn(u32);

/// The host's functions (0: the driver has none), looked up once.
static HOST_KHR: OnceLock<usize> = OnceLock::new();
static HOST_ARB: OnceLock<usize> = OnceLock::new();

/// Held across the host's `glMaxShaderCompilerThreads*`.
static ONE_CALL: Mutex<()> = Mutex::new(());

/// Our entry point for `name`, when the host has the function.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    let (host, host_name, ours): (_, &CStr, MaxShaderCompilerThreads) = match name {
        b"glMaxShaderCompilerThreadsKHR" => (
            &HOST_KHR,
            c"glMaxShaderCompilerThreadsKHR",
            max_shader_compiler_threads_khr,
        ),
        b"glMaxShaderCompilerThreadsARB" => (
            &HOST_ARB,
            c"glMaxShaderCompilerThreadsARB",
            max_shader_compiler_threads_arb,
        ),
        _ => return None,
    };
    let host = *host.get_or_init(|| super::egl::host::<usize>(host_name).unwrap_or(0));
    (host != 0).then_some(ours as usize)
}

unsafe extern "C" fn max_shader_compiler_threads_khr(count: u32) {
    // SAFETY: bound only once the host's function was found (`lookup`).
    unsafe { one_at_a_time(host(&HOST_KHR), count) }
}

unsafe extern "C" fn max_shader_compiler_threads_arb(count: u32) {
    // SAFETY: as above.
    unsafe { one_at_a_time(host(&HOST_ARB), count) }
}

/// The host function `lookup` stored in `slot`.
///
/// # Safety
/// `slot` holds a function's address (not 0).
unsafe fn host(slot: &OnceLock<usize>) -> MaxShaderCompilerThreads {
    let a = slot.get().copied().unwrap_or(0);
    // SAFETY: per the contract, the address of the host's `glMaxShaderCompilerThreads*`.
    unsafe { std::mem::transmute::<usize, MaxShaderCompilerThreads>(a) }
}

/// Calls `host(count)` while no other thread is in such a call.
///
/// # Safety
/// `host` is a `glMaxShaderCompilerThreads*` of the host's GL.
unsafe fn one_at_a_time(host: MaxShaderCompilerThreads, count: u32) {
    let _one = ONE_CALL.lock().unwrap_or_else(PoisonError::into_inner);
    // SAFETY: per the contract; the driver checks the thread's context itself.
    unsafe { host(count) }
}

#[cfg(test)]
mod tests {
    use std::{
        sync::atomic::{AtomicBool, AtomicU32, Ordering::SeqCst},
        time::Duration,
    };

    use super::*;

    static INSIDE: AtomicBool = AtomicBool::new(false);
    static OVERLAPS: AtomicU32 = AtomicU32::new(0);
    static CALLS: AtomicU32 = AtomicU32::new(0);

    /// A driver function that counts the calls that found another one running.
    unsafe extern "C" fn driver(count: u32) {
        if INSIDE.swap(true, SeqCst) {
            OVERLAPS.fetch_add(1, SeqCst);
        }
        std::thread::sleep(Duration::from_millis(5));
        CALLS.fetch_add(count, SeqCst);
        INSIDE.store(false, SeqCst);
    }

    #[test]
    fn calls_from_several_threads_never_overlap() {
        std::thread::scope(|s| {
            for _ in 0..4 {
                s.spawn(|| {
                    for _ in 0..5 {
                        // SAFETY: `driver` has the function's signature.
                        unsafe { one_at_a_time(driver, 2) };
                    }
                });
            }
        });
        assert_eq!(CALLS.load(SeqCst), 40);
        assert_eq!(OVERLAPS.load(SeqCst), 0);
    }

    #[test]
    fn other_names_stay_the_hosts() {
        assert_eq!(lookup(b"glCompileShader"), None);
        assert_eq!(lookup(b"glMaxShaderCompilerThreads"), None);
    }
}
