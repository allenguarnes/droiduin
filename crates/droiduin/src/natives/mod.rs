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
mod gamepad;
mod geoclue;
mod gl;
pub(crate) mod graphics;
mod host_intents;
mod jdk_files;
mod keystore;
mod local_socket;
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
mod reflective_access;
mod remote_surface;
mod renderscript;
pub(crate) mod resources;
mod sensors;
mod settings;
mod speech;
mod sqlite;
mod surface;
mod system_properties;
mod vpn;
mod vulkan_features;
mod webview;
mod zip_index;

use std::{ffi::c_void, ptr};

use jni::{JNIEnv, NativeMethod, objects::JClass, sys};

/// Binds the `native` methods of the areas every app uses, and of `droiduin.Native`
/// (framework/src), whose `bind` binds the others' as their class initializes ([`bind`]).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    binder::register(env)?;
    native_stats::register(env)?;
    dex_loader::register(env)?;
    direct_buffers::register(env)?;
    display::register(env)?;
    graphics::register(env)?;
    host_intents::register(env)?;
    jdk_files::register(env)?;
    logcat::register(env)?;
    message_queue::register(env)?;
    ndk::register(env)?;
    network::register(env)?;
    os::register(env)?;
    packages::register(env)?;
    permissions::register(env)?;
    processes::register(env)?;
    reflective_access::register(env)?;
    resources::register(env)?;
    class_jar::register(env)?;
    settings::register(env)?;
    system_properties::register(env)?;
    env.register_native_methods(
        "droiduin/Native",
        &[
            NativeMethod {
                name: "hello".into(),
                sig: "()Ljava/lang/String;".into(),
                fn_ptr: native_hello as *mut c_void,
            },
            NativeMethod {
                name: "bind0".into(),
                sig: "(Ljava/lang/Class;)V".into(),
                fn_ptr: native_bind as *mut c_void,
            },
        ],
    )
}

/// Binds the natives of the class named `name` (`java.lang.Class.getName` form), if it is
/// one whose natives [`register`] leaves to its own initialization: a feature class most apps
/// never use. Finding these at startup would load, link and initialize each of them (and the
/// classes its verification loads) in every app, and record them all in its AOT cache. Each
/// call binds that one class only: finding another class from a static initializer could
/// deadlock with a thread initializing that one. False for any other class.
fn bind(env: &mut JNIEnv, name: &str) -> jni::errors::Result<bool> {
    match name {
        "droiduin.a11y.AtSpi" => a11y::register(env)?,
        "droiduin.app.AccountChooser" => account_chooser::register(env)?,
        "android.media.NativeAudio" => audio::register(env)?,
        "android.media.audiofx.NativeEffects" => audio_fx::register(env)?,
        "android.media.NativeAudioRecord" => audio_record::register(env)?,
        "droiduin.app.AutofillServices" => autofill::register(env)?,
        "android.hardware.camera2.impl.CameraNative" => camera::register(env)?,
        "droiduin.display.Clipboard" => clipboard::register(env)?,
        "android.media.NativeCodec" => codec::register(env)?,
        "droiduin.credentials.CredentialProviders" => credentials::register(env)?,
        "android.os.Debug" => debug::register(env)?,
        "droiduin.app.HostDocuments" => documents::register(env)?,
        "android.opengl.EGL14" => egl::register(env)?,
        "android.graphics.SurfaceTexture" => egl::register_surface_texture(env)?,
        "android.media.NativeEncoder" => encoder::register(env)?,
        "android.os.FileObserver$ObserverThread" => file_observer::register(env)?,
        "droiduin.display.Gamepads" => gamepad::register(env)?,
        "droiduin.location.HostLocation" => geoclue::register(env)?,
        "android.opengl.GLUtils" => gl::register_glutils(env)?,
        "droiduin.media.Mpris" => mpris::register(env)?,
        "android.media.NativeMuxer" => muxer::register(env)?,
        "android.app.NotificationManager" => notifications::register(env)?,
        "droiduin.app.PinnedShortcuts" => pinned_shortcuts::register(env)?,
        "droiduin.media.Playback" => playback::register(env)?,
        "android.print.PrintSpooler" => print::register(env)?,
        "android.renderscript.Intrinsics" => renderscript::register(env)?,
        "droiduin.security.Keystore$HostKey" => keystore::register(env)?,
        "android.hardware.SensorManager" => sensors::register(env)?,
        "droiduin.speech.SpeechConnection" => speech::register(env)?,
        "droiduin.display.RemoteSurface" => remote_surface::register(env)?,
        "droiduin.display.Subsurface" => surface::register(env)?,
        "android.net.LocalSocketImpl" => local_socket::register(env)?,
        "android.net.VpnService" => vpn::register(env)?,
        "droiduin.app.VulkanFeatures" => vulkan_features::register(env)?,
        "android.webkit.WebViewHost" => webview::register(env)?,
        "android.database.sqlite.SQLiteConnection" => sqlite::register_connection(env)?,
        "android.database.sqlite.SQLiteRawStatement" => sqlite::register_raw_statement(env)?,
        "android.database.sqlite.SQLiteGlobal" => sqlite::register_global(env)?,
        "android.app.NativeActivity" => ndk::register_native_activity(env)?,
        _ => {
            return Ok(gl::register_class(env, name)?
                || graphics::bind(env, name)?
                || crate::ndk::shim::bind(env, name)?);
        }
    }
    Ok(true)
}

/// `droiduin.Native.bind(Class)`, from the static initializer of a class [`bind`] knows:
/// binds its natives, or throws `UnsatisfiedLinkError` (failing its initialization).
extern "system" fn native_bind<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, class: JClass<'l>) {
    let name = match env
        .call_method(&class, "getName", "()Ljava/lang/String;", &[])
        .and_then(|v| v.l())
        .and_then(|s| env.get_string(&s.into()).map(String::from))
    {
        Ok(name) => name,
        Err(_) => return, // Its exception is pending.
    };
    let message = match bind(&mut env, &name) {
        Ok(true) => return,
        Ok(false) => format!("no natives to bind for {name}"),
        Err(jni::errors::Error::JavaException) => return,
        Err(e) => format!("binding the natives of {name}: {e}"),
    };
    let _ = env.throw_new("java/lang/UnsatisfiedLinkError", message);
}

extern "system" fn native_hello<'l>(env: JNIEnv<'l>, _: JClass<'l>) -> sys::jstring {
    env.new_string("Hello from Rust")
        .map_or(ptr::null_mut(), |s| s.into_raw())
}
