# Contributing to Droiduin

This guide is for developers who want to change Droiduin. For what Droiduin is, see the [README](README.md); for how to build and install it, [docs/building.md](docs/building.md).

## Development setup

Start from the [build requirements](docs/building.md#requirements). [`install.sh`](install.sh) lists the individual build steps; while developing, rerun only the ones for what you changed. You also need:

- `d8` from the same Android build-tools and the SDK platform's `android.jar` (`platforms/android-37.0`): they build the test APKs and the translator tests' dex;
- **cage** (a headless Wayland compositor), `dbus-daemon` and `ss` (iproute2), for the end-to-end tests;
- `clang` with `lld`, for the NDK test app (`tests/apks/ndk`);
- `cargo-deny` (`cargo install cargo-deny`), for the license check in `tests/gate.sh`;
- the `aarch64-unknown-linux-gnu` Rust target (`rustup target add aarch64-unknown-linux-gnu`), for the gate's ARM64 build check, `tests/aarch64.sh` (skipped without it; it downloads a Debian arm64 sysroot into `target/` once). x86_64 is the supported platform; the check only keeps the tree building for ARM64. `sh tests/aarch64.sh --test` also runs the NDK loader's unit tests under `qemu-aarch64-static`;
- optionally **weston**, for the floating-window checks in `tests/framework/windows.sh`, `prompt.sh`, `caption.sh` and `gl.sh` (skipped without it);
- optionally **kwin_wayland** (KDE Plasma), for `tests/framework/parent-windows.sh`, which checks that system dialogs and other apps' activities open as modal children of the app's window, and `tests/framework/pointer-capture.sh` (pointer lock and relative motion, which cage lacks; both skipped without it);
- `libclang`, only to regenerate the CEF bindings with `tools/cefgen`.

The Hub (`crates/hub`) and `tools/cefgen` are outside the workspace's default members (the Hub pulls in GPUI, about 500 crates): a plain `cargo build`, `cargo test` or `cargo clippy` skips them, so build, test and lint them with `-p hub` (`-p cefgen`).

You don't need `droiduin setup` while developing. `install` and `run` take `--framework target/framework`, and `DROIDUIN_ROOT` points them at a scratch prefix, so your real installation stays untouched:

```sh
DROIDUIN_ROOT=$PWD/target/dev XDG_DATA_HOME=$PWD/target/dev/xdg \
  target/release/droiduin run --framework target/framework path/to/app.apk
```

App logs go to stderr in logcat style (`I/Tag: message`), Java exceptions included. Apps started from the app menu or the Hub run with `run --log`, which sends the output through a writer process to `~/.droiduin/log/<package>.log` instead (`app_log.rs`; the directory is 0700, files 0600; earlier runs: `.log.1` and `.log.2`, none older than 7 days, `prefix::logs`). Every line written is redacted first (`redact.rs`: authorization and cookie headers, bearer, Google and JSON web tokens, fields named like `password`, `token`, `SID`, `secret`, and the name part of email addresses). By default the file keeps warnings and errors (`W/`, `E/`, `F/`, unprefixed lines), `I/droiduin:` lines and the first-frame line the Hub waits for; the other lines go through an in-memory ring of the last 400 that is written as crash context when the app crashes, stops responding or ends abnormally. Full logs keep every line and turn on Droiduin's own diagnostic lines (window, cursor and input events, frame and media statistics, timings, the WebView helper's `I/WebView: view <n>:` lines): `run --verbose`, `DROIDUIN_VERBOSE=1`, or the Hub's Full logs switches, which turn themselves off after 24 hours (`droiduin.full_logs_until` in the settings store for all apps, an app's `full_logs_until` in `permissions.toml`; `run` reads both). Off, Droiduin prints its warnings and errors and one-time notes such as the renderer and startup time; `Log.isLoggable` reports Android's default level, `INFO` (`DEBUG` with full logs on), so libraries' debug output stays out. Uninstall and clear data delete the app's logs; `droiduin setup` filters and redacts logs an older version wrote.

## Where to start

The most useful contribution is **making a real app work**. Pick an app you care about (open-source apps from [F-Droid](https://f-droid.org) are the easiest), run it as above, and fix the first thing that breaks. A missing feature usually shows up in one of these ways:

| Symptom | Where the fix goes |
|---|---|
| `droiduin.NotImplemented: not implemented: android.foo.Bar#baz(...)` | `framework/src/android/foo/Bar.java`. Implement the member. Port it from AOSP when the logic is self-contained. If the class is still only a generated stub, copy it from `framework/gen/` first. |
| `NoClassDefFoundError` / `NoSuchMethodError` for an `android.*` or `java.*` member | For `android.*`: the framework. For a `java.*` member that Android has and the host JDK lacks, or that behaves differently on the JDK (HTTP streaming modes): a call redirect in `crates/dex2class/src/translate/codegen/redirect.rs` to a stand-in in `framework/src/droiduin/runtime/`. |
| `VerifyError` (one whose message starts with `droiduin:` names a method or class the translator couldn't handle, also listed in the install's warning), or wrong behavior that looks like miscompiled code | The translator (`crates/dex2class`). Reduce it to a small Java program and add it as a case in `tests/translate/cases/`. |
| An unresolved symbol while loading an app's `.so` | The bionic shim and NDK libraries in `crates/droiduin/src/ndk/`. |
| Wrong drawing, layout or text | The framework's views and `android.graphics`, or the Skia natives in `crates/droiduin/src/natives/graphics/`. |

To find many gaps at once, run the **compatibility survey**:

```sh
sh tests/compat/survey.sh                  # every app in tests/compat/apps.tsv
sh tests/compat/survey.sh org.example.app  # just one
```

It writes `target/compat/report.md`: whether each app starts and draws, plus a scan of each app's translated code for calls into members that still throw `NotImplemented`. Members that many apps call are the best places to start. To cover a new app, add it to `tests/compat/apps.tsv`.

To find crashes that only happen when you use an app, run the **UI explorer**. It runs each survey app headless, taps every control it can reach, scrolls each list and scroll view (a touch fling and a mouse wheel) and taps what comes into view, and records each crash with the steps that cause it (about 6 minutes for all apps, 4 at a time):

```sh
sh tests/compat/explore.sh                             # every app; report in target/compat/explore/report.md
sh tests/compat/explore.sh org.example.app             # just one
sh tests/compat/explore.sh --replay org.example.app 3  # rerun crash 3 after a fix, in about a second
sh tests/compat/explore.sh --confirm org.example.app 3 # the same with real Wayland input in a headless cage
sh tests/compat/explore.sh --apk app.apk org.example.app --seed <dir>  # one APK, with files copied into its data dir (e.g. preferences to skip onboarding)
```

The report ranks crash causes by how many apps they affect.

To find what apps' native code needs from Android before it crashes, run the **NDK scan**. It copies the x86_64 libraries of a set of APKs under `target/ndk-scan/corpus/`, checks every import the way the loader binds it (the bionic shim included), and ranks the imports and libraries that would not bind by how many apps need them, followed by a count of the Android paths and system properties the libraries mention:

```sh
sh tests/compat/ndk-scan.sh                                   # the survey's cached APKs
sh tests/compat/ndk-scan.sh dir-of-apks/ app.apk              # other APKs (a directory with split_*.apk is one app)
sh tests/compat/ndk-scan.sh --installed ~/.droiduin           # a prefix's installed apps, read only
```

The report is `target/ndk-scan/report.txt`.

Other good areas:

- **Desktop integration**: anything where an app should behave like a native Linux app and doesn't (portals, file pickers, notifications, window behavior).
- **Performance**: startup time, frame times and memory. `tests/bench/startup.sh` measures launch to first frame (warm, `--cold` (the first launch, on the base archive) or `--second` (the recording launch), several builds alternated launch by launch with `--variant`); `tests/bench/scroll.sh` measures scrolling and layered-view animation, and hiding and showing a window (`--hide`); `DROIDUIN_FRAMESTATS` records per-frame render times; `tests/bench/memory.sh` measures an app's settled memory and where it goes (Java heap, AOT cache, translated jar, APKs, native memory), headless or rendering in a headless cage, or hidden (`--hide`), under `target/bench/memory/<app>` or `--out <dir>`; `tests/bench/smaps-report.py` splits a saved smaps file by kind of mapping. `tests/bench/webview.sh` measures the WebView helper processes' memory and a heavy page's load and scroll times. `tests/bench/churn.sh` churns video decoders, bitmaps and direct buffers for minutes and reports malloc's arenas and what they keep.
- **Bug reports**: an issue with the app's name and version, where it came from, and the log of `droiduin run` is useful even without a fix.

### Making a change

1. Find the code (see [How the code is organized](#how-the-code-is-organized)), and look for an existing helper before writing a new one.
2. Fix it, and add a test at the cheapest tier that catches it (see [Testing](#testing)).
3. Rebuild what you touched: `cargo build --release` (`-p hub` for the Hub), and `sh framework/build.sh` for framework changes (its API check fails the build on mistakes in the public Android API).
4. Run the tests for the area you changed, then open a pull request (see [Submitting changes](#submitting-changes)).

## How the code is organized

```
crates/droiduin/    the droiduin CLI and runtime: JVM launcher (JNI), install, run, and the Rust natives
  src/natives/      JNI natives behind the android.* framework (graphics, display, resources, media, ...)
    graphics/       Skia drawing: render-node replay and the retained node tree (replay/, frame.rs), text shaping, Minikin's line breaking and hyphenation (text/)
  src/sandbox/      the app sandbox: namespaces and mounts, the network broker (net/, with Android VPN apps' tunnels in net/vpn/, the app's DNS resolver in net/dns/: Private DNS over TLS, custom servers, blocklists, the SOCKS5 client in net/socks.rs, and the activity log's recorder in net/activity.rs), the syscall filter, PipeWire restriction, confined helpers (confine.rs)
  src/cds/          the shared JDK+framework base archive (base.rs) beside the per-app AOT cache (cds.rs)
  src/doctor/       `droiduin doctor`: installation checks by group (host, installation, components, apps) and their safe fixes
  src/display/      Wayland windows, input, cursors, text input; Skia rendering on Vulkan/GL/shm
  src/audio/        audio output (PipeWire, or a null sink)
  src/ffmpeg/       MediaCodec (decoders, encoders), MediaExtractor and MediaMuxer over the system's FFmpeg (dlopen)
  src/ndk/          ELF loader and bionic shim for apps' x86_64 native libraries
  src/webview/      the app side of WebView (talks to droiduin-webview)
  src/a11y/         AT-SPI2 accessibility bridge
  src/camera/       webcam capture through the desktop's camera portal (Camera2 and Camera)
crates/dex2class/   the translator: dex -> JVM class files
  src/dex/          dex model, parser, instruction decoder
  src/class/        class file writer, bytecode assembler
  src/translate/    type inference, code generation, metadata mapping
crates/apk/         zero-copy parsers for Android's compiled resources (resources.arsc, binary XML), and APK signature verification (v1 JAR, v2/v3/v3.1 signing block)
crates/apigen/      generates android.* API stubs from AOSP API files, and checks the framework against them
crates/hub/         droiduin-hub, the GUI app manager (GPUI)
crates/webview/     droiduin-webview, the Chromium (CEF) helper process
crates/speech/      droiduin-speech, the text-to-speech helper (one per prefix, shared by all apps): its protocol, engine queues, pitch stage and engines (src/engine/: speech-dispatcher over SSIP, Kokoro through ONNX Runtime with its English front end and component installer, a test engine). The engines are behind the `engines` feature (on by default; the helper and the hub use it), so droiduin, which only talks the protocol, doesn't build ONNX Runtime's bindings
crates/prefix/      the ~/.droiduin layout, shared by the CLI and the hub (and the arm64 bridge component's checked archive install)
crates/settings/    Android global settings: the store, host desktop sync, the Material You palette; runtime permissions and the Networking page's settings (firewall.rs, dns.rs, proxy.rs: the HTTP and SOCKS proxies and the SOCKS login file, blocklist.rs: subscription lists' parsing and compiled format, and netlog.rs: the network activity log's file format, aggregation, caps and locking)
crates/gpu-driver/  limits the host's Vulkan loader and EGL (glvnd) to the drivers of the GPUs present, shared by the CLI and the hub
crates/dbus-lite/   a small blocking D-Bus client and service library
crates/system/      droiduin-system, the per-user Binder broker between apps (socket-activated), its wire protocol, its activity manager (cross-app components; component index format) and account manager, package visibility, and the Wayland security contexts of apps' display connections
framework/src/      Droiduin's android.* framework in Java (handwritten and AOSP-derived)
framework/gen/      generated API stubs (never committed)
framework/apache-http/ the org.apache.http.legacy shared library (AOSP external/apache-http), a jar beside framework.jar
framework/location-provider/ the com.android.location.provider shared library (AOSP frameworks/base/location/lib), a jar beside framework.jar
framework/window-extensions/ the androidx.window.extensions shared library (Jetpack WindowManager's window extensions: AOSP frameworks/base/libs/WindowManager/Jetpack and the androidx interfaces; Activity Embedding's split controller), a jar beside framework.jar; compile-only/ holds annotation stand-ins
framework/window-sidecar/ the androidx.window.sidecar shared library (the extensions' legacy predecessor), a jar beside framework.jar
framework/jdk-http/ the http: handler that extends the JDK's internal one (cleartext policy), compiled on its own
framework/res/      build of Android's system resources, with Droiduin's device overlay (overlay/: values a desktop window needs, such as zero status and navigation bar heights)
framework/calendar-provider/  Calendar Storage (com.android.providers.calendar): AOSP's CalendarProvider2, built as a code-less preinstalled system APK (target/framework/priv-app/) whose code is priv-app/CalendarProvider.jar beside it, installed in a prefix only while an app allowed the calendar needs it (`crates/droiduin/src/preinstalled.rs`); the same code runs as the private calendar store of an app allowed it privately, in that app's process (`PrivateStore`, `droiduin.app.PrivateStores` and `PrivateCalendar` for its alarms; moves between the stores: `StoreMove`, `crates/droiduin/src/private_stores.rs`, account owners: `droiduin.app.StoreOwners`)
framework/contacts-provider/  Contacts Storage (com.android.providers.contacts): AOSP's ContactsProvider2 and CallLogProvider, built the same way, its code priv-app/ContactsProvider.jar, installed only while an app allowed its contacts or call log needs it; the same code runs as the private contacts and call log stores of an app allowed them privately (`PrivateStore`, `StoreMove`)
framework/android-common/  AOSP's frameworks/ex/common classes, compiled into both providers' jars
framework/fonts/    fetch of the bundled fonts (those AOSP's fonts.xml names) and the hyphenation patterns
framework/aot-base.classlist  the classes in the shared startup archive (regenerate with tests/bench/aot-base-classes.sh)
bridge/            the arm64 bridge (ARM translation, experimental; not part of the normal build): the out-of-Soong build of Berberis' arm64 -> x86_64 runtime for a glibc host from pinned sources (build.sh, patches/, tools/), our glibc host layer, JNI entry library and the proxies that route guest NDK libraries to Droiduin's NDK shim (glibc_host/, glibc_host/proxy_ndk/), and the component packaging (package.sh: the archive the Hub's Components page installs, with a SHA256SUMS list it checks)
packaging/          the release packages (.deb, Arch package, tarball, with a bundled Java runtime) and their container smoke test; see Releases
tools/wl-inject/    test tool: drives an app inside a headless cage with real Wayland input (plus `kwin-input`, fake input for headless KWin when a test needs protocols cage lacks)
tools/cefgen/       generates the CEF C API bindings
tools/glgen/        generates the JNI side of android.opengl.GLES* from AOSP's GLES classes
tests/              end-to-end tests (framework/, hub/, translate/), benchmarks (bench/), the compatibility survey (compat/) and the visual-fidelity harness (fidelity/); see Testing
```

### Life of an app

1. **Install** (`crates/droiduin/src/install.rs`). The APK, or a base APK and its splits (`apk_set.rs`; from a `.apkm`/`.apks`/`.xapk` bundle, `bundle.rs` picks the ones for this device), is copied in and its signatures verified (`crates/apk/src/signing.rs` and `jar.rs`; `signers.rs` refuses an update signed by others; the user's per-install overrides, `--replace-signers`, `--as-unsigned` (which installs a copy stripped of a signature that doesn't verify) and `--allow-missing-native`, live there too and are never available to an app's install), parsed, `dex2class` translates every class in parallel to JVM bytecode in `classes.jar`, native libraries for the host's ABI (`device::ABI`) are extracted to the app dir's `lib/x86_64/` (Android's layout, `crates/prefix/src/native_code.rs`, which also moves an older install's flat `lib/` into it; `native_libs.rs` refuses native code for other ABIs only, or x86_64 code that is incomplete next to the app's ARM code or to the libraries its code loads, `dex2class::dex::loaded_libraries`; with ARM translation on, its `plan` takes the `arm64-v8a` libraries instead or beside them, for `arm64_bridge`, in `lib/arm64/`; `--allow-missing-native` overrides the latter), and, for an APK with a launcher activity, a desktop entry plus icons are written (the framework draws the icons from the APK's resources in a confined process, `icons.rs`, `droiduin confine`). An APK that requires a `<uses-library>` we don't ship fails to install. Translation is cached per APK and translator version. `--installer <pkg>` (internal) records the app that installed a package through its PackageInstaller.
2. **Run** (`run.rs`, `sandbox/`, `jvm.rs`, `cds.rs`). A `run --log` (the Hub, another app, the broker, desktop entries) first moves into a systemd scope of the app's own (`app_scope.rs`), unless the desktop already gave it one, so monitors count the app by itself and it outlives what started it. Before the JVM starts, `run` enters the app sandbox (user, mount, PID, IPC and UTS namespaces, `sandbox/mounts.rs`, with the app's own `/etc` identity files, `sandbox/identity.rs`; a network namespace of its own whose sockets a broker in `run` makes on the host, `sandbox/net/`; a syscall filter after Android's app policy, `sandbox/syscalls.rs`; a Wayland socket with a security context, so the compositor withholds its privileged globals, `crates/system/src/security_context.rs`, which the broker also uses for the display connections it hands to apps started without one; the framework then reports the Android paths the view maps, such as `/data/user/0/<pkg>` and `/storage/emulated/0`, never the prefix's, and shared storage gets Android's standard folders on first use, `sandbox/paths.rs`) and starts `droiduin sandbox-host`, which also opens the permission and account dialogs in a process of their own (`consent.rs`, `droiduin system-dialog`), which holds the real D-Bus connections behind a filter (`dbus_proxy.rs`) and does the app's few host requests. PID 1 of the namespace (or `run` itself without one) supervises the app's processes (`supervisor.rs`): one per `android:process` name of its activities, services and providers (up to 16), each with its own JVM, started on demand through `droiduin-system` (`droiduin run --background --process <name>`); a service with `android:isolatedProcess` gets a process per binding instance with an isolated uid, in a sandbox without the app's data, network or other processes (`--isolated`); manifest broadcast receivers run in their own `android:process` too, and an app's broadcasts reach its other processes through `droiduin-system`. Each app process then creates a HotSpot JVM through the JNI invocation API, with the framework jar, the shared library jars the app uses (`<uses-library>`, or org.apache.http.legacy below targetSdk 28) and the app jar. Startup maps a per-app JDK 25 AOT cache (`cds.rs`) of the JDK, framework and app classes, already loaded and linked: the first run maps a shared JDK+framework base archive instead (`cds/base.rs`, beside framework.jar, built in the background by `setup` or the first launch that finds it missing) and records nothing; the second run's main process records the app's cache and a detached `droiduin aot-cache` creates it after that run exits, in a sandbox of its own (`droiduin confine`, `sandbox/confine.rs`) that reads the app dir and writes only a fresh output dir; a launch during that creation waits for it, up to 10 s, then starts with the base archive.
3. **Framework** (`framework/src`). `android.*` classes are ours. They start from stubs that `apigen` generates from AOSP's public API files, so the full public API exists. Members we haven't implemented throw `droiduin.NotImplemented`.
4. **Natives** (`crates/droiduin/src/natives`). The framework calls into Rust for drawing (Skia), windows and input (Wayland), resources, audio, media, SQLite, D-Bus services and the NDK loader. Views draw through render nodes as on Android: each node's drawing is recorded on the app's thread, and the render thread keeps the node tree between frames, as hwui does, so a frame sends only the nodes that changed (`natives/graphics/frame.rs`) and replays them with Skia (`replay/`), on the GPU when available.
5. **Binder between apps** (`crates/system`, `framework/src/android/os/BinderTransport.java`). Calls within one process stay plain Java calls. A call to another app's binder, or to another process of the same app, goes through `droiduin-system`, a small per-user broker (one thread on epoll, started by a systemd socket unit or by the first app that needs it, gone when idle and no alarm is set). Each app gets its connection from trusted code (the sandbox host, `sandbox/host.rs`), and the broker stamps every call with the caller's uid, which `droiduin install` gives each package in `packages.list`, so an app can't pose as another. The broker also plays Android's activity manager for components across apps (`crates/system/src/broker/am/`): `droiduin install` writes each package's component index (`data/app/<pkg>/components`, `crates/droiduin/src/components.rs`), the broker resolves intents against it, enforces `exported`, permissions and package visibility, and starts a target app in the background (`droiduin run --background`) when needed; It keeps apps' `PendingIntent` alarms too (`am/alarms.rs`, Android's AlarmManagerService: timer descriptors in its epoll, the app started in the background when one fires, inexact alarms within their windows; App Standby quotas from each app's last foreground use and the Hub's per-app Background activity switch, which also keeps the broker from starting a restricted app for background work, in `am/standby.rs`; `droiduin stop`, `clear-data` and `uninstall` drop an app's alarms), saves them in `data/system/alarms` to restore after its own restart (an update is no boot), keeps Android's stopped state per package (`crates/prefix/src/stopped.rs`: a new install or `droiduin stop` marks it, launching or another app using it clears it; implicit broadcasts skip stopped apps), and sends `BOOT_COMPLETED`, one receiver at a time, when told the session started (`droiduin boot-completed`, run at login by the `droiduin-boot.service` unit `droiduin setup` writes, enabled only while an installed app receives `BOOT_COMPLETED`). The framework side is `droiduin.app.AmClient` (calls to it), `AppThread` (calls from it; idle exit, or staying cached: with the Hub's Background caching on, off by default, the broker keeps a few idle background processes in an LRU, `am/cached.rs`, `settings::background`) and the `Remote*` classes for services, broadcasts, providers and activities.

### Design principles

- **Own the stack.** Droiduin reimplements Android's framework instead of running Android. Dependencies are permissively licensed. Code derived from AOSP keeps its license header.
- **Go beyond Android.** Prefer designs Android can't use: translate once and cache, batch drawing across JNI, zero-copy buffers to Wayland, no zygote, and no binder round-trips within an app (Binder only between apps).
- **Fast by default, measured.** Hot paths are translation, per-frame rendering and the input loop. Optimize from release-build timings, and include before and after numbers.

## Code conventions

- **One responsibility per module.** Split by concept, not by line count. No grab-bag modules (`utils.rs`, `helpers.rs`, `common.rs`).
- **Reuse before writing.** Look for an existing helper in the crate first.
- **Minimal public surface.** Private or `pub(crate)` by default.
- **No speculative code.** No single-implementation traits, no config for constants, no scaffolding "for later", no dead code.
- **Each module starts with a `//!` comment** stating its purpose and the specs it follows.
- **`unsafe`** only for FFI or a measured win, always with a `// SAFETY:` comment.
- **Formatting and lints.** Code is `rustfmt`-clean (edition 2024). `cargo clippy --all-targets -- -D warnings` passes, and so does `cargo clippy -p hub --all-targets -- -D warnings`.
- **New dependencies** need a reason, a permissive license (`cargo deny check licenses` passes), and `default-features = false` with only the features needed.
- **skia-safe features** must match a published prebuilt Skia binary. Any other combination compiles Skia from source, which takes minutes per clean build.

### The `android.*` framework

- Handwritten classes keep the **full public API**. Start from the generated stub in `framework/gen/` and implement members. `framework/build.sh` runs `apigen check`, which fails the build on missing or changed API members.
- Mark intentional public members that aren't Android API `@droiduin.Internal`, or make them package-private.
- **AOSP-derived files** keep their Apache license header, add `// Derived from AOSP <path> @ android-15.0.0_r36`, and are listed in [NOTICE](NOTICE).
- Read AOSP sources from `https://android.googlesource.com/<project>/+/refs/tags/android-15.0.0_r36/<path>`. Don't copy GPL code from anywhere, including other Android compatibility projects.

## Testing

Run the cheapest test that can catch your change, and only the tests your change touches.

| Tier | What | Where | Cost |
|---|---|---|---|
| Unit | pure logic of one module | inline `#[cfg(test)] mod tests` | milliseconds |
| Integration | one crate's public behavior | `crates/<crate>/tests/*.rs` | seconds |
| End-to-end | translator semantics, the runtime with real apps | `tests/translate/run.sh`, `tests/dex/smoke.sh`, `tests/framework/*.sh` | tens of seconds each |
| Corpus | translation at real-world scale | `#[ignore]` tests | minutes |

```sh
cargo test -p dex2class --lib translate      # one module's unit tests
cargo test -p apk --test signing             # one integration test file
sh tests/translate/run.sh [case...]          # differential translator tests
sh tests/framework/views.sh                  # one end-to-end test
sh tests/gate.sh [--corpus] [-j N]           # everything: lints, all tests, framework build
```

- **The gate** builds everything once (end-to-end scripts build with `sh tests/build.sh <cargo args>`, which does nothing during a gate run, never with `cargo build` directly; a `binaries` step fails the gate if a binary changed mid-run), then runs the end-to-end scripts several at a time: by default a quarter of the CPU threads, fewer when memory is short (about 1 GiB per script, keeping 2 GiB free), at most 8. `-j N` or `DROIDUIN_GATE_JOBS` overrides that. Each script gets its own `XDG_DATA_HOME` and `XDG_RUNTIME_DIR`, and each test APK is built once per run. Logs and per-step times are in `target/gate/`. A step also waits to start while less than 3 GiB is available. A new end-to-end script writes its files under its own `target/framework-tests/<script>/` and treats shared build outputs (`target/framework`, `target/debug`) as read-only.

- **Translator semantics** go in `tests/translate/cases/`, not in new Rust end-to-end tests.
- **Startup classes.** `tests/framework/hello.sh` fails when the hello app's startup loads more than 3 framework classes not in `tests/framework/hello.classes`, and lists them. If the new classes are intended, refresh the list with the `cp` command the failure prints.
- **Strict translation.** Normally a method the translator can't handle becomes one that throws `VerifyError` (a class it can't write, one whose static initializer does), and the install only warns (`dex2class::translate::Fallback`). `DROIDUIN_TRANSLATE_STRICT=1` makes any such failure fail its class and the translation instead, as before. `tests/translate/run.sh` sets it, and the corpus test calls the strict `Translator::translate_class`, so translator regressions still fail loudly; set it yourself when working on the translator with real apps. It is an environment variable rather than a `translate` flag because install, run and the runtime dex loader all translate.
- **End-to-end tests** build small test APKs from `tests/apks/<app>/` and run them headless. Tests that need real pointer and keyboard input, or pixels, run the app inside a headless `cage` driven by `tools/wl-inject` (see `tests/framework/input.sh`); `--script -` reads steps from stdin as they arrive, for walking an app by hand through a FIFO.
- **ARM translation** (experimental, off by default: the Hub's Developer page turns it on, `droiduin.arm_translation` in `settings.toml`; the environment variable `DROIDUIN_ARM64_BRIDGE` overrides the setting, `0` for off). `sh bridge/build.sh && sh bridge/package.sh` builds the arm64 bridge component under `target/bridge/` (about 2 minutes; needs `clang`, `llvm-ar`, `llvm-strip`, `make`, `python3`, `zstd`, `git`, `curl`, `patch`, and network access for the pinned sources, the AOSP NDK API headers and Vulkan's `vk.xml`, fetched pinned by content hash, plus a pinned Go toolchain from go.dev, about 70 MB, that `bridge/tools/vulkan.sh` uses to generate the Vulkan proxy). `tests/compat/arm64-apps.sh` (opt-in) runs pinned ARM-only F-Droid apps through a built component. Digitalis' source and its guest prebuilts come from Digitalis first, then from the mirrors on the fork `allenguarnes/platform_frameworks_libs_binary_translation` (the same commit; a byte-identical release asset), whichever gives the pinned content (`bridge/tools/fetch.sh`; `sh bridge/tests/fetch.sh` tests the fallback offline; `DROIDUIN_BRIDGE_TEST_UPSTREAM` replaces Digitalis' address to try it for real). For users, `droiduin component build arm64-bridge` (`crates/droiduin/src/arm64_bridge/build.rs`; the Hub's **Build ARM translation** and `./install.sh --with-arm-translation` run it) checks those programs, builds from the prefix's copy of `bridge/` (`setup` installs it to `system/bridge/`) in `<prefix>/cache/arm64-bridge-build/` and installs the archive through `prefix::arm64_bridge`, the Hub's **Install from file…** path; `DROIDUIN_ARM_BUILD_STANDIN` runs a script in place of the build (tests). `tests/framework/arm64-bridge.sh` then runs an arm64-only test app (`tests/apks/arm64`) through it and an app with code for both ABIs (`tests/apks/hybrid`: x86_64 libraries natively, the arm64-only one translated); without the component built it only checks the bridge's scripts, which is what the gate does. Which libraries an install takes is decided in `crates/droiduin/src/native_libs.rs` (`plan`). `bridge/tests/ndktest/` runs plain arm64 NDK programs under the bridge's own runner (needs `bwrap`). `bridge/tests/insn/` builds Berberis' arm64 instruction suites as static musl programs and runs them in every translation mode against `qemu-aarch64-static` (needs it installed).
- **Compatibility survey** (`tests/compat/survey.sh`): runs a list of real F-Droid apps and classifies each one. It measures and never fails, so it isn't part of the gate.
- **UI explorer** (`tests/compat/explore.sh`): taps through the same apps and ranks the crashes it finds. Like the survey, it isn't part of the gate; `tests/framework/explore.sh` checks the explorer itself.
- **Visual fidelity** (`tests/fidelity/run.sh`): runs apps on a reference Android 15 emulator and on Droiduin at the same size and density, and compares what they show. Opt-in, not part of the gate; see [Visual fidelity](#visual-fidelity).
- **Fixtures** are small (under 100 KB) and checked in with a script that regenerates them. Large generated inputs are built under `target/`.
- **Update tests with behavior.** When behavior changes, update or delete its tests in the same commit. Delete duplicate tests and tests that only pin implementation details.

### Visual fidelity

Apps should look exactly as on an Android phone of the same size and density. `tests/fidelity/run.sh` measures that against a reference emulator:

```sh
sh tests/fidelity/emulator.sh start 540x960@192      # optional: run.sh starts each case's emulator itself
sh tests/fidelity/run.sh widgets                     # one app (a tests/apks name, <group>/<package>, user/<package> or an .apk)
sh tests/fidelity/run.sh --case 540x960@192 calc     # one size case
sh tests/fidelity/run.sh --side droiduin widgets     # after a framework change: Droiduin's side only, reusing the reference
sh tests/fidelity/run.sh --renderer vulkan widgets   # Droiduin on a GPU renderer (vulkan or gl) instead of raster
sh tests/fidelity/run.sh all                         # the corpus (about an hour)
sh tests/fidelity/emulator.sh stop 540x960@192
```

**The reference.** `emulator.sh` installs its own Android SDK (emulator, platform-tools, the Android 15 AOSP `default` x86_64 image, so the reference has stock AOSP framework values and no Google or Pixel overlays; about 2 GB, with `sdkmanager` from `~/Android/Sdk/cmdline-tools` or `PATH`) and AVDs under `target/fidelity/`, and never touches `~/Android/Sdk` or other AVDs. It needs KVM. The emulator runs headless (`-no-window`, SwiftShader), in airplane mode. Droiduin's side runs offline too, in a network namespace of its own. Each size case (540x960 at 192 dpi and 720x1280 at 320 dpi) has **its own AVD** whose display has that size and density, because zygote preloads the framework's drawables at the device density and preloaded drawables used on a display of another density round differently (button insets and padding came out a pixel or two off). `run.sh` runs one case at a time, starting that case's emulator and stopping it afterwards. The first boot of each sets it up (no animations, font scale 1, light mode, no lock screen, the same Material You seed as Droiduin's test prefix) and saves a snapshot that later boots load read-only. Apps run on an **overlay display** of the case's size and density, which has no status or navigation bar: the app's window is the whole display, as a Droiduin window is. The overlay below also carries Droiduin's device overlay (`framework/res/overlay/`), so apps that read the bar heights by name get zero on both sides. Every run starts the app with no data on both sides: `pm clear` on the emulator and `droiduin clear-data`, plus empty shared storage (pm clear and clear-data keep what apps wrote there). The emulator gives each app the special access Droiduin gives every app that asks (all-files access, exact alarms, full-screen notifications, overlays, system settings, and no battery optimization), so it doesn't open those prompts where Droiduin doesn't. Screenshots come from `screencap -d` with the overlay display's SurfaceFlinger id, the view tree from `dumpsys activity top` and the accessibility nodes (Compose included) from `uiautomator dump`. Test APKs are signed with a key under `target/fidelity/` for the emulator.

**The r36 overlay.** Every API 35 emulator image's framework resources are AOSP `android-15.0.0_r1`; Droiduin's are `android-15.0.0_r36`, as on current phones. In between, the DeviceDefault themes moved to Material 3 surface colors (`colorSurface`, `colorBackground`, accents, text colors, the `materialColor*` attributes and the `system_*` color defaults), the tooltip style changed, and so did a few layouts (time picker text input, `list_menu_item_icon`, `list_content_simple`). So that the reference shows what a current phone shows, `emulator.sh` installs a runtime resource overlay with r36's values on the emulator, enabled under the Material You palette and kept in the snapshot. `tests/fidelity/overlay/build.sh` generates it: `gen.py` diffs AOSP `core/res` at both tags and takes r36's definition of every changed resource except strings, in all its configurations, linked against the emulator's own `framework-res.apk`; it's signed with AOSP's public platform test key, which the test-keys image trusts. An overlay can only override what the image has, so r36's new resources aren't added (r1's code doesn't read them), resources that r36's values refer to and r1 lacks become the overlay's own, and a file that needs code r1 doesn't have (a view class no r1 layout uses, such as r36's notification close button) stays r1's. `target/fidelity/overlay/report.txt` lists what it carries and what it can't. When the overlay's sources change, the next `emulator.sh start` rebuilds it and re-saves that case's snapshot.

**Droiduin's side** runs the app in `tools/wl-inject`'s headless cage at the same size with `DROIDUIN_DENSITY_FACTOR` set to dpi/160, in a test prefix under `target/fidelity/` (a private D-Bus and runtime dir, microG when the input has it, and the WebView component linked from `target/cef-cache` or `DROIDUIN_FIDELITY_CEF` when there is one, since Android's apps get a working WebView). The app gets `-Ddroiduin.ui_dump=<dir>`: it writes the same two dumps on request (`droiduin.explore.UiDump`), and wl-inject's `run` step asks for them. By default cage renders with pixman, which takes no dmabufs, so Droiduin presents with its raster renderer. `--renderer vulkan` or `--renderer gl` runs cage on its GLES renderer instead, which takes dmabufs, and sets `DROIDUIN_RENDERER`, so Droiduin presents with that GPU renderer (the run fails if it fell back to another one); those reports go to `target/fidelity/report-<renderer>/`, and with `--side droiduin` the Android snapshots come from `target/fidelity/report/`. Not cage's Vulkan renderer: it blends translucent surfaces in linear light, so the shadows around popups and dialogs would look lighter than SurfaceFlinger shows them.

**Steps.** By default each app is captured once, 3 s after launch. `tests/fidelity/steps/<app>.steps` can launch another activity and tap, swipe, type and capture more (`tap-id`/`tap-text` find the view in a fresh dump on each side, so they work at every size); `run.sh --help` lists the steps. `widgets` (`tests/apks/widgets`) is a kitchen sink of the standard widgets, one page per step file.

**Reports** go to `target/fidelity/report/`: per app and case, the screenshots side by side with a difference image, every view whose bounds differ by more than 1 px (matched by class, id and position in the tree), views and accessibility nodes only one side has, SSIM and the share of differing pixels (after a small blur, so text anti-aliasing doesn't count). `index.html` lists every snapshot with its score; `gaps.tsv` aggregates, by view class, the differences no child, earlier sibling or parent explains (the views that measured differently), most widespread first. The real apps come from `target/fidelity-input/` (`<group>/<package>_<version>.apk` for any group, e.g. `compat/` or APKs downloaded from F-Droid's official repo into `fdroid/`; `user/<package>/base.apk` and splits; `DROIDUIN_FIDELITY_INPUT` names another directory); copies of your own apps there stay in the test prefixes, and you should never sign in to them.

### Keep tests off your desktop

Tests must never touch the desktop session they run in:

- **Use a scratch prefix and data dir.** Every `droiduin install` or `run` in a test sets both `DROIDUIN_ROOT` and `XDG_DATA_HOME` under `target/`. Otherwise test apps appear in your app menu.
- **Don't read host settings.** Set `DROIDUIN_HOST=none`, so settings come from the store only. Tests never change the host's own theme, fonts or input settings.
- **Keep sound off.** Set `DROIDUIN_AUDIO=null` (which also keeps text-to-speech off your desktop's speech-dispatcher; `tests/framework/tts.sh` points it at a fake one instead).
- **Drive input only in your own compositor.** Input goes only to a compositor the test started (`wl-inject` and cage), never the inherited `WAYLAND_DISPLAY`.
- **Give every process the test's display and bus.** That includes `droiduin-system`, microG and the other background apps the broker starts: run apps in `wl-inject`'s cage, or with `env -u WAYLAND_DISPLAY -u DISPLAY DROIDUIN_HOST=none`, a private D-Bus and an `XDG_RUNTIME_DIR` of your own. Otherwise a background app can open a window on your desktop.
- **Never give a test app your real files.** Keep storage access `private` in a test prefix (or share only folders under `target/`).
- **Keep secrets out of the desktop keyring.** Set `DROIDUIN_KEYRING=file`, so account secrets go to the prefix's file (`tests/gate.sh` sets it for every step).
- **Use a private D-Bus bus.** Tests that need D-Bus start their own bus with a config that allows no service activation (copy `tests/hub/bus.conf`), never the session bus.
- **Kill only what you started.** Kill processes by the PIDs your test started, never by name pattern.

Apps run sandboxed in tests too: a path an app reads or writes outside the prefix must be named on the command line (`-J-D…` options are bound read-write) or live outside your home. `tests/framework/sandbox.sh` checks the sandbox itself, `tests/framework/pipewire-access.sh` the restricted PipeWire connections (with a private PipeWire and WirePlumber; skipped without `pipewire`, `wireplumber`, `pw-cli` and `pw-metadata`), `tests/framework/netescape.sh` the network limits (test servers on host loopback must register as an app's through `tests/framework/app-server.sh`), `tests/framework/netrules.sh` the Networking page's settings applied to a running app (IP block rules over TCP and unconnected UDP, the network access switch; `tests/apks/netrules`), `tests/framework/vpn.sh` VPN apps (`tests/apks/vpn`: a VPN that answers its own packets and clients that probe their network; skipped without `/dev/net/tun` or unprivileged user namespaces), `tests/framework/dns.sh` the DNS resolver (`tests/apks/dns`, a probe that looks names up, against `tests/framework/dns-server.py`, plain and DNS-over-TLS test servers on loopback with a per-run test CA trusted through `SSL_CERT_FILE`: custom servers, blocked domains, Private DNS automatic and strict; skipped without `openssl`), `tests/framework/netlog.sh` the network activity log (the netrules probe looking up a name of a test DNS server: nothing recorded while off, connections named from lookups, rule-blocked connections and blocked lookups recorded, deleted when turned off), `tests/framework/proxy.sh` the proxies (`tests/apks/proxy`, a probe of Android's proxy APIs, `HttpURLConnection` and raw sockets, against `tests/framework/proxy-server.py`, a SOCKS5 server and an HTTP proxy on loopback that play the destinations; with `/dev/net/tun`, a VPN app's own connection and a covered app's tunnel too), `tests/framework/documents.sh` the document picker, `tests/framework/media.sh` the media store, `tests/framework/packages.sh` package archives, split APKs and bundles, PackageInstaller sessions, package visibility and uninstall confirmation, `tests/framework/microg.sh` microG's reserved package names and Google-signature rule with a stand-in GmsCore (`tests/apks/gms`), `tests/framework/microg-run.sh` (opt-in: it skips without microG's pinned APKs in `target/microg-dl` or `DROIDUIN_MICROG_APKS`; `--fetch` downloads them) real microG's Self-Check, a client of Google's binder protocol (`tests/apks/gmsclient`), Play licensing through microG's Companion (`tests/apks/lvlclient`) sign-in through microG's authenticator (`tests/apks/signin`) and the Google device check switch (`droiduin microg device-check`: microG's settings, and its check-in attempt once on) against `tests/framework/google-fake.py`, a local stand-in for Google's auth and licensing endpoints (Google's host names point at it inside the test only, with a per-run test CA), with no other network: everything after the download runs in a new network namespace with only a loopback and a dummy link (a default route that drops everything, so apps see a network) and the host resolver's sockets hidden, which the script checks before starting anything (run real microG only that way: it checks in with Google on its own), `tests/framework/accounts.sh` the account manager in `droiduin-system` (`crates/system/src/broker/am/accounts/`: store, keyring, authenticator calls between apps) with an authenticator app and a client (`tests/apks/accounts-auth`, `tests/apks/accounts-client`) and `droiduin accounts`, `tests/framework/autofill.sh` Android's autofill between a fixture password manager and a fixture login form (`tests/apks/autofill-provider`, `tests/apks/autofill-login`: choosing the service through Droiduin's dialog, filling, the provider's unlock activity, saving; the session host and pickers are in `framework/src/droiduin/autofill/`), `tests/framework/credentials.sh` Credential Manager between a fixture credential provider and a fixture app (`tests/apks/credential-provider`, `tests/apks/credential-client`: enabling the provider through Droiduin's dialog, passwords and passkeys picked in Droiduin's selector, the caller's verified signing certificate, the provider's unlock, creating a passkey, cancelling, clearing, a disabled provider; the provider host and request are in `framework/src/droiduin/credentials/`, the selector in `crates/droiduin/src/credential_selector.rs`), and `tests/framework/ipc.sh` Binder calls between two apps (`tests/apks/ipc-a`, `tests/apks/ipc-b`) through `droiduin-system`, and cross-app services, broadcasts, providers, URI grants, PendingIntents and activity results with `tests/apks/ipc-c`, a component-only app the broker starts in the background. `tests/compat/mihon.sh` (opt-in) runs Mihon against a local extension store, and `tests/compat/reddit.sh` (opt-in; `REDDIT_APKS` names a folder with Reddit's `base.apk` and splits) checks that Reddit reaches its welcome screen. The Hub's own tests (`tests/hub/smoke.sh`, `tests/hub/launch.sh`, `tests/hub/stop.sh`, `tests/hub/pages.sh`, `tests/hub/monitor.sh`, `tests/hub/open-by-default.sh`, `tests/hub/install-prompt.sh`) are opt-in too and run it in a headless cage.

### Useful environment variables

| Variable | Effect |
|---|---|
| `DROIDUIN_ROOT` | prefix directory (default `~/.droiduin`) |
| `DROIDUIN_JAVA_HOME` | the Java runtime apps run on, over a package's bundled one (`/usr/lib/droiduin/jre`), `JAVA_HOME` and `java` on `PATH` |
| `DROIDUIN_VERBOSE=1` | full logs: Droiduin's own diagnostic lines, and every line in `run --log` files (what `run --verbose` sets for the app, the framework and the WebView helper). End-to-end tests that check those lines export it |
| `DROIDUIN_HOST=none` | ignore the host desktop's settings (theme, fonts, accent), and reach no desktop notifications, media controls or location unless the variables below name a bus |
| `DROIDUIN_NOTIFICATIONS_BUS`, `DROIDUIN_MPRIS_BUS`, `DROIDUIN_GEOCLUE_BUS` = `<address>` | the bus for notifications, media controls (MPRIS) and location (GeoClue) instead of the desktop's (tests: a private bus with a fake service) |
| `DROIDUIN_AUDIO=null` | silent audio sink |
| `DROIDUIN_KEYRING=file` | account secrets in the prefix's 0600 file (`data/system_ce/0/accounts.secrets`, outside every app's view), never the desktop's Secret Service |
| `DROIDUIN_KEYRING_BUS=<address>` | the bus to look for a Secret Service on instead of the session bus (tests: a private bus with a fake one) |
| `DROIDUIN_RENDERER=vulkan\|gl\|raster` | force a renderer |
| `DROIDUIN_TRANSLATE_STRICT=1` | a method or class the translator can't handle fails the translation, instead of throwing `VerifyError` when used (see Testing) |
| `VK_LOADER_DRIVERS_SELECT`, `__EGL_VENDOR_LIBRARY_FILENAMES` | droiduin and the hub set them at start to the drivers of the GPUs present (`crates/gpu-driver`), unless you already steer driver choice (any of these, `VK_ICD_FILENAMES`, `VK_DRIVER_FILES`, `VK_LOADER_DRIVERS_DISABLE`, `__EGL_VENDOR_LIBRARY_DIRS`, PRIME offload such as `DRI_PRIME` or `__NV_PRIME_RENDER_OFFLOAD`): then they leave the loaders alone |
| `DROIDUIN_FRAMESTATS=<file>` | write per-frame render timings to a file |
| `DROIDUIN_CAPTION=always\|off` | force Droiduin's title bar on or off, over the Hub's title bar setting (`tools/wl-inject` starts apps with `off` unless set, so click coordinates don't include the bar) |
| `DROIDUIN_CAMERA_PERF=1` | print the camera pipeline's per-stage timings and frame rates every 2 s |
| `DROIDUIN_NO_USERNS=1` | run apps unsandboxed, as on a system without unprivileged user namespaces |
| `DROIDUIN_PORTAL_BUS=<address>` | the bus of the desktop portals apps use: file chooser, print and OpenURI (tests run fakes, `crates/dbus-lite/examples/fake_file_chooser` and `fake_open_uri_portal`); headless runs show no chooser and open no links without it |
| `DROIDUIN_ASSETLINKS_URL=<url>` | where App Link checks fetch a site's `assetlinks.json`, a template with `{host}` (tests serve them locally); default `https://{host}/.well-known/assetlinks.json` |
| `DROIDUIN_SPEECHD_SOCKET=<path>` | the speech-dispatcher socket text-to-speech uses (tests run a fake one, `crates/speech/examples/fake_speechd`). Without it, runs with `DROIDUIN_AUDIO=null` have no speech-dispatcher engine, so tests never speak through your desktop |
| `DROIDUIN_SPEECH_FAKE_ENGINE=1` | the speech helper also offers a test engine, "Droiduin test voices" (`crates/speech/src/engine/fake.rs`: a 0.25 s tone per word), so tests cover audio returned to apps without a model. The helper inherits it from the app that starts it; it is per prefix, so use a fresh prefix |
| `DROIDUIN_KOKORO_RELEASE=<file>` | stands in for the Natural voices' pinned downloads, one `name size sha256 url` line per file (`tests/hub/smoke.sh` serves three small files locally), for the hub's download and the helper's file check alike |
| `DROIDUIN_MICROG_RELEASE=<file>` | stands in for microG's pinned downloads on the Hub's Components page, one `<package> <size> <sha256> <url>` line per APK (`tests/hub/smoke.sh` serves a test-signed stand-in locally) |
| `DROIDUIN_MICROG_APKS=<dir>` | where `tests/framework/microg-run.sh` finds microG's pinned APKs (default `target/microg-dl`) |
| `DROIDUIN_MICROG_CERT_PIN=<sha256>` | replaces microG's pinned signing certificate (64 hex digits) for `droiduin install` and the framework's Google-signature rule, so tests can install test-signed stand-ins of `com.google.android.gms` (`tests/framework/microg.sh`) |
| `DROIDUIN_TEST_KOKORO=1` | `tests/framework/tts.sh` also speaks through Natural voices, when the component is installed in `target/kokoro-prefix` (`cargo run --release -p speech --example kokoro_say` downloads it there) |

### Debug properties

Pass these to `droiduin run` as `-J-D<property>=1` (or the value shown).

| Property | Effect |
|---|---|
| `droiduin.ui_dump` | `<dir>`: when `<dir>/request` appears (holding a name), write the windows' view trees (`<name>.views.txt`, `dumpsys activity top` format) and accessibility nodes (`<name>.a11y.xml`, `uiautomator dump` format), then delete the request; for `tests/fidelity` |
| `droiduin.dump_views` | `1`: log each window's view tree (classes, ids, bounds) after its first layout; `2`: also TextView text and checked states |
| `droiduin.no_layer_cache` | turn off layer caching: views with a layer record their drawing every frame and every layer is drawn again, to tell whether a drawing bug (stale or missing content) comes from the cache |
| `droiduin.dump_frame` | `<dir>` (an absolute path): dump frames to that directory, to see what an app draws. The next frame each window draws 10 s after the app's first frame (`droiduin.dump_frame_delay=<seconds>` changes that), and the next after each time you create a file named `dump-now` there, goes to `<dir>/frame-<n>/`: per window, `list-<id>.skp` (the frame as a Skia picture, with every layer drawn in place and the bitmaps embedded as PNG; open it in [Skia's debugger](https://debugger.skia.org)), `list-<id>.png` (that picture rendered) and `list-<id>.txt` (the frame's render nodes with their bounds, alpha, overlapping rendering, clips, elevation, layer and render effect). A window draws only when something changes, so hover or scroll it after a trigger. Off by default; the dump holds only what the window draws |
| `droiduin.native_stats` | `<seconds>`: every that many seconds, log one `I/droiduin: native memory:` line saying who holds the app's native memory: resident anonymous, file and shared memory; glibc malloc's arenas and mmapped blocks, split into in use and free but kept (`mallinfo2`); the bytes in use split into the app's own native code, bitmap pixels, Skia's caches, the JVM's own malloc and the rest (Droiduin's other natives, drivers, host libraries); the JVM's committed memory; anonymous memory outside malloc; the GPU cache and the WebView frame buffers. The app's native code is counted by allocator wrappers its libraries bind to when the property is set at startup (about 10 ns per malloc and free; nothing when off). It is an estimate: memory glibc allocates for the app (`asprintf`, `getline`) and the app then frees is subtracted without having been counted. The JVM figures need `-J-XX:NativeMemoryTracking=summary` too, and show `?` in a run that records the app's AOT cache (JDK 25 crashes reporting them then; that happens after changing `-J-XX:` flags or the framework): run the app once more with the same flags. Code: `crates/droiduin/src/natives/native_stats.rs`, `droiduin.runtime.NativeStats` |
| `droiduin.native_stats_trim` | `1`, with `droiduin.native_stats`: after each line, run a garbage collection, then `malloc_trim(0)`, and log what each gave back (dead bitmaps' pixels; freed memory glibc kept resident). It changes the app's memory behavior: use it to tell live memory from garbage and from retained free memory |

## Releases

Release packages are built by [`packaging/`](packaging/): `packaging/build.sh` builds everything once in an `ubuntu:24.04` container (glibc 2.39, the oldest supported base) after `packaging/deps.sh` installed the pinned toolchains (`packaging/versions.sh`), stages Droiduin under `/usr/lib/droiduin` with a jlink'd Temurin runtime (`packaging/jre-modules`), and writes the `.deb`, the Arch package, the tarball and `SHA256SUMS` to `target/pkg/out`. Their dependencies come from `packaging/deps`; packaging fails when a binary links a library missing there, or needs a newer glibc than 2.39.

- `packaging/container.sh` runs the same build on your machine in podman or docker.
- `packaging/smoke.sh` installs each package in a clean Ubuntu 24.04, Debian 13 and Arch container, runs `droiduin doctor` and a small F-Droid app to its first frame under a headless cage, and checks updating over an older package and that uninstalling keeps `~/.droiduin`. It is not part of `tests/gate.sh` (it downloads distribution packages and takes several minutes): run it before a release.
- Pushing a `v*` tag, or running the **Release** workflow by hand (`.github/workflows/release.yml`), builds the packages on GitHub Actions and uploads them to a **draft** release, published by hand after checking it.

A packaged `droiduin` finds its own files beside its binary (`prefix::system_install`: the `packaged` marker above `bin/`) and keeps only the user's state in the prefix, which the first command that uses it sets up (`setup::ensure_set_up`; `droiduin setup` for a source install).

## Submitting changes

- Use [Conventional Commits](https://www.conventionalcommits.org) (`feat(view): ...`, `fix(dex2class): ...`, `perf(display): ...`).
- Keep a change to one concern. Mention new AOSP-derived files so they can be added to `NOTICE`.
- Run the tests your change touches. Run `tests/gate.sh` before a change is merged, with `--corpus` for parser, type-inference or code-generation changes.
- For hot-path changes, include before and after timings from a release build.
- By contributing, you agree that your contributions are licensed under the [Apache License 2.0](LICENSE).
