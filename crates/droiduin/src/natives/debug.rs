//! `android.os.Debug` natives: the native heap's figures from glibc's `mallinfo2(3)`, as AOSP's
//! `android_os_Debug.cpp` takes them from bionic's `mallinfo`.

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JLongArray},
};

/// Binds `android.os.Debug.nNativeHeap`; nothing when the class path has no framework.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class("android/os/Debug") {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    env.register_native_methods(
        class,
        &[NativeMethod {
            name: "nNativeHeap".into(),
            sig: "([J)V".into(),
            fn_ptr: native_heap as *mut c_void,
        }],
    )
}

/// The native heap's size, allocated and free bytes into `out`: glibc's arena plus mmapped
/// chunks, the bytes in use (both), and the free bytes in the arena.
extern "system" fn native_heap<'l>(env: JNIEnv<'l>, _: JClass<'l>, out: JLongArray<'l>) {
    // SAFETY: mallinfo2(3) takes no arguments and returns a plain struct.
    let mi = unsafe { libc::mallinfo2() };
    let figures = [
        (mi.arena + mi.hblkhd) as i64,
        (mi.uordblks + mi.hblkhd) as i64,
        mi.fordblks as i64,
    ];
    // A null or short array leaves its exception pending.
    let _ = env.set_long_array_region(&out, 0, &figures);
}
