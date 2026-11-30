//! Rust implementations of the framework's `native` methods, bound with `RegisterNatives`.
//! One submodule per Java area, each with its own `register`; [`register`] calls them all.

mod a11y;
mod account_chooser;
mod audio;
mod audio_fx;
mod audio_record;
mod autofill;
pub(crate) mod binder;
mod camera;
mod class_jar;
mod clipboard;
mod codec;
mod credentials;
mod debug;
mod dex_loader;
mod direct_buffers;
pub(crate) mod display;
pub(crate) mod documents;
mod egl;
mod encoder;
mod file_observer;
mod geoclue;
mod gl;
pub(crate) mod graphics;
mod host_intents;
mod jdk_files;
mod logcat;
mod mapping;
mod message_queue;
mod mpris;
mod muxer;
pub(crate) mod native_stats;
mod ndk;
pub(crate) mod network;
pub(crate) mod notifications;
mod os;
mod packages;
pub(crate) mod permissions;
mod pinned_shortcuts;
mod playback;
mod print;
mod processes;
mod renderscript;
pub(crate) mod resources;
mod settings;
mod speech;
mod sqlite;
mod surface;
mod system_properties;
mod vpn;
mod vulkan_features;
mod webview;

use std::{ffi::c_void, ptr};

use jni::{JNIEnv, NativeMethod, objects::JClass, sys};

/// Binds the `native` methods of each area and of `droiduin.Native` (framework/src).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    a11y::register(env)?;
    audio::register(env)?;
    audio_fx::register(env)?;
    audio_record::register(env)?;
    binder::register(env)?;
    camera::register(env)?;
    clipboard::register(env)?;
    codec::register(env)?;
    encoder::register(env)?;
    muxer::register(env)?;
    debug::register(env)?;
    native_stats::register(env)?;
    dex_loader::register(env)?;
    direct_buffers::register(env)?;
    display::register(env)?;
    documents::register(env)?;
    egl::register(env)?;
    file_observer::register(env)?;
    geoclue::register(env)?;
    gl::register(env)?;
    graphics::register(env)?;
    host_intents::register(env)?;
    jdk_files::register(env)?;
    logcat::register(env)?;
    message_queue::register(env)?;
    mpris::register(env)?;
    ndk::register(env)?;
    network::register(env)?;
    notifications::register(env)?;
    os::register(env)?;
    packages::register(env)?;
    permissions::register(env)?;
    account_chooser::register(env)?;
    pinned_shortcuts::register(env)?;
    autofill::register(env)?;
    credentials::register(env)?;
    playback::register(env)?;
    print::register(env)?;
    processes::register(env)?;
    renderscript::register(env)?;
    vpn::register(env)?;
    vulkan_features::register(env)?;
    resources::register(env)?;
    class_jar::register(env)?;
    settings::register(env)?;
    speech::register(env)?;
    sqlite::register(env)?;
    surface::register(env)?;
    system_properties::register(env)?;
    webview::register(env)?;
    env.register_native_methods(
        "droiduin/Native",
        &[NativeMethod {
            name: "hello".into(),
            sig: "()Ljava/lang/String;".into(),
            fn_ptr: native_hello as *mut c_void,
        }],
    )
}

extern "system" fn native_hello<'l>(env: JNIEnv<'l>, _: JClass<'l>) -> sys::jstring {
    env.new_string("Hello from Rust")
        .map_or(ptr::null_mut(), |s| s.into_raw())
}
