//! `droiduin.runtime.NativeStats` natives: who holds the process's native memory, for the
//! `droiduin.native_stats` diagnostic. Off by default; with the property set (read once, at
//! registration, before any app library loads) the app's own native allocations are counted
//! (`ndk::shim::malloc`) and the render thread publishes its GPU cache size
//! ([`publish_gpu_cache`]). Off, nothing here runs.
//!
//! The figures come from glibc (`mallinfo2(3)`: what all arenas obtained from the kernel, what
//! is in use, what is free but kept), Skia (its CPU resource and glyph caches, the GPU context's
//! resource cache), the WebView frame buffers, and the kernel (`/proc/self/status` resident
//! anonymous, file and shared memory). Java adds bitmap pixels and the JVM's own native memory
//! tracking.

use std::{
    ffi::c_void,
    sync::atomic::{AtomicBool, AtomicI64, Ordering::Relaxed},
    time::Instant,
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JLongArray},
    sys::jlong,
};

use crate::ndk::shim;

static ON: AtomicBool = AtomicBool::new(false);
/// The GPU context's resource cache bytes, as of the last frame (-1: no GPU context yet).
static GPU_CACHE: AtomicI64 = AtomicI64::new(-1);

/// Whether the diagnostic is on (the render thread publishes its GPU cache only then).
pub(crate) fn on() -> bool {
    ON.load(Relaxed)
}

/// The render thread's GPU resource cache size in bytes, after a frame or purge.
pub(crate) fn publish_gpu_cache(bytes: usize) {
    GPU_CACHE.store(bytes as i64, Relaxed);
}

/// Binds `NativeStats`'s natives and, with `droiduin.native_stats` set, starts counting;
/// nothing when the class path has no framework.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class("droiduin/runtime/NativeStats") {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let key = env.new_string("droiduin.native_stats")?;
    let value = env
        .call_static_method(
            "java/lang/System",
            "getProperty",
            "(Ljava/lang/String;)Ljava/lang/String;",
            &[(&key).into()],
        )?
        .l()?;
    if !value.is_null() {
        let value: String = env.get_string(&value.into())?.into();
        if !value.is_empty() && value != "0" {
            ON.store(true, Relaxed);
            shim::track_malloc();
        }
    }
    env.register_native_methods(
        class,
        &[
            NativeMethod {
                name: "nSnapshot".into(),
                sig: "([J)V".into(),
                fn_ptr: snapshot as *mut c_void,
            },
            NativeMethod {
                name: "nTrim".into(),
                sig: "()J".into(),
                fn_ptr: trim as *mut c_void,
            },
        ],
    )
}

/// Fills `out` in `NativeStats.Field` order (bytes; -1 for a figure not available).
extern "system" fn snapshot<'l>(env: JNIEnv<'l>, _: JClass<'l>, out: JLongArray<'l>) {
    // SAFETY: mallinfo2(3) takes no arguments and returns a plain struct.
    let mi = unsafe { libc::mallinfo2() };
    let (anon, file, shmem) = resident();
    let figures = [
        shim::malloc_live_bytes().unwrap_or(-1),
        mi.arena as i64,
        mi.hblkhd as i64,
        mi.uordblks as i64,
        mi.fordblks as i64,
        mi.keepcost as i64,
        skia_safe::graphics::resource_cache_total_bytes_used() as i64,
        skia_safe::graphics::font_cache_used() as i64,
        GPU_CACHE.load(Relaxed),
        crate::webview::frames::mapped_bytes() as i64,
        anon,
        file,
        shmem,
    ];
    // A null or short array leaves its exception pending.
    let _ = env.set_long_array_region(&out, 0, &figures);
}

/// Runs `malloc_trim(0)`, returning the nanoseconds it took.
extern "system" fn trim<'l>(_: JNIEnv<'l>, _: JClass<'l>) -> jlong {
    let start = Instant::now();
    // SAFETY: malloc_trim(3) only returns free memory to the kernel.
    unsafe { libc::malloc_trim(0) };
    start.elapsed().as_nanos() as jlong
}

/// Resident anonymous, file-backed and shared memory in bytes (-1 each when unreadable).
fn resident() -> (i64, i64, i64) {
    let Ok(status) = std::fs::read_to_string("/proc/self/status") else {
        return (-1, -1, -1);
    };
    let field = |name: &str| {
        status
            .lines()
            .find_map(|l| l.strip_prefix(name))
            .and_then(|v| v.trim().strip_suffix("kB"))
            .and_then(|v| v.trim().parse::<i64>().ok())
            .map_or(-1, |kb| kb * 1024)
    };
    (field("RssAnon:"), field("RssFile:"), field("RssShmem:"))
}
