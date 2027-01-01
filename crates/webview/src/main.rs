//! droiduin-webview: the Chromium (CEF) process behind an app's `android.webkit.WebView`s,
//! one per app process, so that Chromium never runs inside the app's JVM (no signal,
//! allocator or thread conflicts, and a crash stays here).
//!
//! ```text
//! droiduin-webview --api-version                 print the CEF Stable API version we use
//! droiduin-webview --check <cef dir>              exit 0 if <cef dir>/libcef.so supports it
//! droiduin-webview --fd <n> --data-dir <dir>       serve the app on inherited socket <n>
//! droiduin-webview --probe-sandbox                 (internal) see `sandbox`
//! ```
//!
//! `DROIDUIN_CEF_DIR` names the CEF component directory (libcef.so, resources, locales/), and
//! `DROIDUIN_FONTS_DIR` the bundled fonts that pages get as on Android (`fonts`). The
//! helper is also CEF's `browser_subprocess_path`: renderer, GPU and utility processes run
//! this binary again with `--type=...` and go straight to `cef_execute_process`. Renderers
//! run in Chromium's sandbox when the system allows it (`sandbox`); the zygote they fork from
//! first connects to the app's JavaScript bridge (`renderer`, `webview::bridge`).
//!
//! Chromium runs windowless (`OnPaint` into shared memory, see `paint`) on the headless Ozone
//! platform with the display variables removed, so it never connects to the desktop's
//! compositor; pages draw WebGL and WebGPU on the host's GPU when there is one (`gpu`);
//! passwords use the basic store; `DROIDUIN_AUDIO=null` mutes audio;
//! `webview::PROXY_ENV` names the HTTP proxy (`--proxy-server`, with `PROXY_BYPASS_ENV` as
//! `--proxy-bypass-list`), as Android's WebView follows the system's; pages capture from
//! the app's camera file (`webview::CAMERA_ENV`, `capture`). Sound plays and records through
//! the app's audio endpoint (`PULSE_SERVER`, set by the app), which Chromium's audio service
//! reaches from this process (not a utility process of its own, which would not inherit the
//! descriptor the endpoint's path goes through); its ALSA fallback gets the null device. The
//! helper exits when the app closes the socket, and with the app (`PR_SET_PDEATHSIG`).
//! It is the only browser process on its profile directory (`profile`).

mod browser;
mod capture;
mod cef;
mod cookies;
mod devtools;
mod diagnostics;
mod fonts;
mod gpu;
mod keys;
mod paint;
mod profile;
mod renderer;
mod resource;
mod sandbox;
mod server;
mod user_agent;
mod web_message;
mod webauthn;

use std::{
    os::{fd::FromRawFd, unix::net::UnixStream},
    path::{Path, PathBuf},
    process::ExitCode,
};

use webview::protocol::Event;

use crate::cef::{CefStr, MainArgs, Object, call, set_string, *};

const USAGE: &str =
    "usage: droiduin-webview --api-version | --check <cef dir> | --fd <n> --data-dir <dir>";

fn main() -> ExitCode {
    // Before any thread starts (CEF's included): Chromium must not find the desktop session.
    // SAFETY: single-threaded here.
    unsafe {
        std::env::remove_var("WAYLAND_DISPLAY");
        std::env::remove_var("DISPLAY");
    }
    let args: Vec<String> = std::env::args().skip(1).collect();
    if args.iter().any(|a| a.starts_with("--type=")) {
        return subprocess();
    }
    // SAFETY: still single-threaded.
    unsafe { gpu::decide() };
    match &args[..] {
        [flag] if flag == "--api-version" => {
            println!("{CEF_API_VERSION}");
            ExitCode::SUCCESS
        }
        [flag] if flag == "--probe-sandbox" => sandbox::probe(),
        [flag, dir] if flag == "--check" => match cef::load(Path::new(dir)) {
            Ok(_) => {
                println!("ok: {dir} supports CEF API version {CEF_API_VERSION}");
                ExitCode::SUCCESS
            }
            Err(e) => {
                eprintln!("droiduin-webview: {e}");
                ExitCode::FAILURE
            }
        },
        [f, fd, d, data] if f == "--fd" && d == "--data-dir" => match fd.parse() {
            Ok(fd) => {
                // Still single-threaded: this sets FONTCONFIG_FILE.
                fonts::configure(Path::new(data));
                serve(fd, Path::new(data))
            }
            Err(_) => usage(),
        },
        _ => usage(),
    }
}

fn usage() -> ExitCode {
    eprintln!("{USAGE}");
    ExitCode::from(2)
}

fn cef_dir() -> Result<PathBuf, String> {
    std::env::var_os("DROIDUIN_CEF_DIR")
        .filter(|d| !d.is_empty())
        .map(PathBuf::from)
        .ok_or_else(|| "DROIDUIN_CEF_DIR is not set".into())
}

/// A renderer, GPU or utility process.
fn subprocess() -> ExitCode {
    let code = (|| {
        cef::load(&cef_dir()?)?;
        if std::env::args().any(|a| a == "--type=zygote") {
            renderer::connect_broker();
        }
        let args = MainArgs::from_env();
        let app = new_app();
        // SAFETY: the app reference is CEF's; args live across the call.
        Ok::<_, String>(unsafe {
            cef::lib().cef_execute_process(&args.raw, app, std::ptr::null_mut())
        })
    })();
    match code {
        Ok(code) => ExitCode::from(code.clamp(0, 255) as u8),
        Err(e) => {
            eprintln!("droiduin-webview: {e}");
            ExitCode::FAILURE
        }
    }
}

/// The browser process, serving the app on socket `fd`.
fn serve(fd: i32, data_dir: &Path) -> ExitCode {
    // Die with the app even if the socket outlives it somehow.
    _ = rustix::process::set_parent_process_death_signal(Some(rustix::process::Signal::TERM));
    if rustix::process::getppid().is_none_or(|p| p.as_raw_nonzero().get() == 1) {
        return ExitCode::FAILURE;
    }
    // SAFETY: the app passed this descriptor to us; nothing else owns it.
    let socket = unsafe { UnixStream::from_raw_fd(fd) };
    let (helper, requests) = match server::connect(socket) {
        Ok(h) => h,
        Err(e) => {
            eprintln!("droiduin-webview: {e}");
            return ExitCode::FAILURE;
        }
    };
    // Held until this process exits: the profile is ours alone (`profile`).
    let profile = std::fs::create_dir_all(data_dir)
        .map_err(|e| format!("{}: {e}", data_dir.display()))
        .and_then(|()| profile::lock(data_dir));
    let (_profile, owner) = match profile {
        Ok(locks) => locks,
        Err(error) => {
            eprintln!("droiduin-webview: {error}");
            helper.send(&Event::Ready { error });
            return ExitCode::FAILURE;
        }
    };
    if let Err(error) = initialize(data_dir) {
        eprintln!("droiduin-webview: {error}");
        helper.send(&Event::Ready { error });
        return ExitCode::FAILURE;
    }
    if let Err(e) = server::listen(requests, owner) {
        eprintln!("droiduin-webview: {e}");
        return ExitCode::FAILURE;
    }
    // Ready once the cookie store answers: the app's cookie calls wait longer until then.
    cookies::load(|| {
        server::helper().send(&Event::Ready {
            error: String::new(),
        })
    });
    // SAFETY: on the thread that initialized CEF.
    unsafe {
        cef::lib().cef_run_message_loop();
        cef::lib().cef_shutdown();
    }
    ExitCode::SUCCESS
}

fn initialize(data_dir: &Path) -> Result<(), String> {
    let dir = cef_dir()?;
    let cef = cef::load(&dir)?;
    // Before CEF reads the command line: the switches depend on it.
    let sandboxed = match sandbox::detect() {
        Ok(()) => {
            eprintln!("webview: renderers run in Chromium's namespace sandbox");
            true
        }
        Err(why) => {
            eprintln!(
                "webview: Chromium's sandbox is unavailable ({why}); renderers run unsandboxed, so remote web content is refused"
            );
            false
        }
    };
    let args = MainArgs::from_env();
    // SAFETY: the browser process: returns -1 at once.
    let code = unsafe { cef.cef_execute_process(&args.raw, new_app(), std::ptr::null_mut()) };
    if code >= 0 {
        return Err(format!(
            "cef_execute_process returned {code} in the browser process"
        ));
    }
    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    let mut settings = cef_settings_t {
        size: size_of::<cef_settings_t>(),
        no_sandbox: i32::from(!sandboxed),
        windowless_rendering_enabled: 1,
        persist_session_cookies: 1,
        log_severity: LOGSEVERITY_ERROR,
        background_color: 0xffff_ffff,
        ..Default::default()
    };
    let path = |p: &Path| p.to_string_lossy().into_owned();
    set_string(&mut settings.browser_subprocess_path, &path(&exe));
    set_string(&mut settings.root_cache_path, &path(data_dir));
    set_string(&mut settings.cache_path, &path(data_dir));
    set_string(&mut settings.resources_dir_path, &path(&dir));
    set_string(&mut settings.locales_dir_path, &path(&dir.join("locales")));
    // SAFETY: settings and args are read during the call; CEF takes the app reference.
    let ok = unsafe { cef.cef_initialize(&args.raw, &settings, new_app(), std::ptr::null_mut()) };
    for field in [
        &mut settings.browser_subprocess_path,
        &mut settings.root_cache_path,
        &mut settings.cache_path,
        &mut settings.resources_dir_path,
        &mut settings.locales_dir_path,
    ] {
        cef::clear_string(field);
    }
    if ok == 0 {
        return Err("cef_initialize failed".into());
    }
    Ok(())
}

/// Our `cef_app_t`: adds the isolation switches to every process's command line, and
/// handles renderers (`renderer`).
///
/// Without a renderer sandbox, remote content is refused (`sandbox`). Page loads and
/// subresources go through the request handler (`resource`), but WebSockets (and other
/// network-service connections, such as WebTransport) do not: so the browser process also
/// maps every host name, IP literals included, to "not found" (`--host-resolver-rules`, which
/// Chromium hands to its network service), and every network connection fails before a
/// socket opens.
fn new_app() -> *mut cef_app_t {
    Object::create(
        cef_app_t {
            on_before_command_line_processing: Some(on_before_command_line_processing),
            get_render_process_handler: Some(get_render_process_handler),
            ..Default::default()
        },
        (),
    )
}

unsafe extern "C" fn get_render_process_handler(
    _: *mut cef_app_t,
) -> *mut cef_render_process_handler_t {
    renderer::handler()
}

unsafe extern "C" fn on_before_command_line_processing(
    _: *mut cef_app_t,
    process_type: *const cef_string_t,
    command_line: *mut cef_command_line_t,
) {
    let proxy = std::env::var(webview::PROXY_ENV).ok();
    let bypass = std::env::var(webview::PROXY_BYPASS_ENV).ok();
    let gpu = gpu::enabled();
    let features = format!("NetworkServiceInProcess2{}", gpu::features(gpu));
    let mut switches = vec![
        ("ozone-platform", "headless"),
        ("password-store", "basic"),
        // HTTP authentication goes to our request handler (the app's
        // onReceivedHttpAuthRequest), not Chrome's own login prompt.
        ("disable-chrome-login-prompt", ""),
    ];
    if std::env::var_os("DROIDUIN_AUDIO").is_some_and(|a| a == "null") {
        switches.push(("mute-audio", ""));
    }
    let process_type = cef::string(process_type);
    if process_type.is_empty() {
        // Android's WebView runs no extensions and has no browser sign-in. Chrome's would
        // reach pages: extensions the system installs for every Chromium (from
        // /usr/share/chromium/extensions, such as a desktop's browser integration, whose
        // content scripts run in every frame), component extensions that pages on Google's
        // sites can message, and account-consistency headers on Google's sign-in pages.
        switches.extend([
            ("disable-extensions", ""),
            ("disable-component-extensions-with-background-pages", ""),
            ("disable-default-apps", ""),
            ("allow-browser-signin", "false"),
            // Nor FedCM (`IdentityCredential`): with no account chooser to show, a page's
            // `navigator.credentials.get({identity})` could wait forever. Audio in this
            // process (see the module docs); video capture in its own, where `capture` puts
            // the camera file (in this process its switch would fake the microphone too).
            // No spare renderer kept ready for the next site, as in Android's WebView: it
            // cost ~22 MB PSS all along for a saving only on navigations to a new site.
            // Nor the GPU process's start-up probe of WebGPU support (for metrics only,
            // which CEF never reports): it initializes Dawn on the host's Vulkan drivers,
            // ~24 MB private, before any page asks for WebGPU.
            (
                "disable-features",
                "FedCm,AudioServiceOutOfProcess,RunVideoCaptureServiceInBrowserProcess,\
                 SpareRendererForSitePerProcess,CollectWebGPUSupportMetrics",
            ),
            // The network service in this process, as in Android's WebView: on Linux its
            // own process is unsandboxed anyway (`--service-sandbox-type=none`), so it
            // only cost memory (~50 MB PSS). Then what the GPU needs (`gpu`).
            ("enable-features", &features),
            // Should the app's endpoint be missing, no sound card either.
            ("alsa-input-device", "null"),
            ("alsa-output-device", "null"),
            // No scrollbars of Chromium's own, as in Android's WebView: Chromium's classic
            // desktop ones would take 15 px of the page's width.
            ("hide-scrollbars", ""),
            // Nor WebAuthn (no `PublicKeyCredential`), as Android's WebView unless the app
            // opts in: see `webauthn`.
            ("disable-blink-features", "WebAuth"),
        ]);
        if let Some(server) = proxy.as_deref() {
            switches.push(("proxy-server", server));
            if let Some(bypass) = bypass.as_deref().filter(|b| !b.is_empty()) {
                switches.push(("proxy-bypass-list", bypass));
            }
        }
        // The browser process knows whether renderers are sandboxed.
        if !sandbox::remote_allowed() {
            switches.push(("host-resolver-rules", "MAP * ~NOTFOUND"));
        }
    }
    switches.extend_from_slice(gpu::switches(gpu));
    let capture = capture::switches(&process_type, command_line);
    switches.extend(capture.iter().map(|(n, v)| (*n, v.as_str())));
    for (name, value) in switches {
        let name = CefStr::new(name);
        if value.is_empty() {
            call!(command_line, append_switch, name.as_ptr());
        } else {
            let value = CefStr::new(value);
            call!(
                command_line,
                append_switch_with_value,
                name.as_ptr(),
                value.as_ptr()
            );
        }
    }
    // SAFETY: a callback argument; ours to release.
    drop(unsafe { cef::Ref::own(command_line) });
}
