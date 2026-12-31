# Contributing to Droiduin

This guide is for developers who want to change Droiduin. For what Droiduin is, see the [README](README.md). For a plain build and install, see [docs/building.md](docs/building.md).

Reference pages:

- [docs/testing.md](docs/testing.md): the gate, every end-to-end test, ARM translation and visual fidelity.
- [docs/debugging.md](docs/debugging.md): logs, environment variables and debug properties.
- [docs/compatibility.md](docs/compatibility.md): confirmed working apps and games, and how to add entries via PR.

## Development setup

Start from the [build requirements](docs/building.md#requirements). For development you also need:

| Tool | Needed for |
|---|---|
| `d8` from the same Android build-tools, and the SDK platform's `android.jar` (`platforms/android-37.0`) | building the test APKs and the translator tests' dex |
| **cage** (a headless Wayland compositor), `dbus-daemon`, `ss` (iproute2) | the end-to-end tests |
| `clang` with `lld` | the NDK test app (`tests/apks/ndk`) |
| `cargo-deny` (`cargo install cargo-deny`) | the license check in `tests/gate.sh` |
| the `aarch64-unknown-linux-gnu` Rust target (`rustup target add aarch64-unknown-linux-gnu`) | the gate's ARM64 build check, `tests/aarch64.sh` (see below) |
| **weston** (optional) | the floating-window checks in `tests/framework/windows.sh`, `prompt.sh`, `caption.sh` and `gl.sh` |
| **kwin_wayland** (optional, KDE Plasma) | `tests/framework/parent-windows.sh` (system dialogs and other apps' activities open as modal children of the app's window) and `tests/framework/pointer-capture.sh` and the mouse-look part of `keystick.sh` (pointer lock and relative motion, which cage lacks) |
| `libclang` | only for regenerating the CEF bindings with `tools/cefgen` |

Tests whose optional tool is missing are skipped.

**ARM64 build check.** x86_64 is the supported platform; `tests/aarch64.sh` only keeps the tree building for ARM64. It is skipped without the Rust target, and downloads a Debian arm64 sysroot into `target/` once. `sh tests/aarch64.sh --test` also runs the NDK loader's unit tests under `qemu-aarch64-static`.

**The Hub and cefgen are outside the default workspace members.** The Hub (`crates/hub`) pulls in GPUI, about 500 crates. A plain `cargo build`, `cargo test` or `cargo clippy` skips both, so pass `-p hub` or `-p cefgen`.

## Build and run

[`install.sh`](install.sh) lists the individual build steps. While developing, rerun only the ones for what you changed:

```sh
cargo build --release            # the runtime crates
cargo build --release -p hub     # Droiduin Hub
sh framework/build.sh            # the android.* framework (its API check fails the build on mistakes in the public Android API)
```

You don't need `droiduin setup`. `install` and `run` take `--framework target/framework`, and `DROIDUIN_ROOT` points them at a scratch prefix, so your real installation stays untouched:

```sh
DROIDUIN_ROOT=$PWD/target/dev XDG_DATA_HOME=$PWD/target/dev/xdg \
  target/release/droiduin run --framework target/framework path/to/app.apk
```

App logs go to stderr in logcat style (`I/Tag: message`), Java exceptions included. `run --verbose` (or `DROIDUIN_VERBOSE=1`) adds every line and Droiduin's own diagnostics. For log files, filtering and redaction, see [Logs](docs/debugging.md#logs).

## Where to start

The most useful contribution is **making a real app work**. Pick an app you care about (open-source apps from [F-Droid](https://f-droid.org) are the easiest), run it as above, and fix the first thing that breaks. A missing feature usually shows up as one of these:

| Symptom | Where the fix goes |
|---|---|
| `droiduin.NotImplemented: not implemented: android.foo.Bar#baz(...)` | `framework/src/android/foo/Bar.java`. Implement the member; port it from AOSP when the logic is self-contained. If the class is still only a generated stub, copy it from `framework/gen/` first. |
| `NoClassDefFoundError` / `NoSuchMethodError` for an `android.*` or `java.*` member | For `android.*`: the framework. For a `java.*` member that Android has and the host JDK lacks, or that behaves differently on the JDK (HTTP streaming modes): a call redirect in `crates/dex2class/src/translate/codegen/redirect.rs` to a stand-in in `framework/src/droiduin/runtime/`. |
| `VerifyError`, or wrong behavior that looks like miscompiled code | The translator (`crates/dex2class`). A `VerifyError` whose message starts with `droiduin:` names a method or class the translator couldn't handle; the install's warning lists it too. Reduce it to a small Java program and add it as a case in `tests/translate/cases/`. |
| An unresolved symbol while loading an app's `.so` | The bionic shim and NDK libraries in `crates/droiduin/src/ndk/`. |
| Wrong drawing, layout or text | The framework's views and `android.graphics`, or the Skia natives in `crates/droiduin/src/natives/graphics/`. |

### Finding gaps across many apps

**Compatibility survey.** Runs the apps in `tests/compat/apps.tsv` and writes `target/compat/report.md`: whether each app starts and draws, plus a scan of its translated code for calls into members that still throw `NotImplemented`. Members that many apps call are the best places to start. To cover a new app, add it to `apps.tsv`.

```sh
sh tests/compat/survey.sh                  # every app
sh tests/compat/survey.sh org.example.app  # just one
```

**UI explorer.** Finds crashes that only happen when you use an app. It runs each survey app headless, taps every control it can reach, scrolls each list and scroll view (a touch fling and a mouse wheel), taps what comes into view, and records each crash with the steps that cause it. The report ranks crash causes by how many apps they affect. All apps take about 6 minutes, 4 at a time.

```sh
sh tests/compat/explore.sh                             # every app; report in target/compat/explore/report.md
sh tests/compat/explore.sh org.example.app             # just one
sh tests/compat/explore.sh --replay org.example.app 3  # rerun crash 3 after a fix, in about a second
sh tests/compat/explore.sh --confirm org.example.app 3 # the same with real Wayland input in a headless cage
sh tests/compat/explore.sh --apk app.apk org.example.app --seed <dir>  # one APK, with files copied into its data dir (e.g. preferences to skip onboarding)
```

**NDK scan.** Finds what apps' native code needs from Android before it crashes. It copies the x86_64 libraries of a set of APKs under `target/ndk-scan/corpus/` and checks every import the way the loader binds it (bionic shim included). The report, `target/ndk-scan/report.txt`, ranks the imports and libraries that would not bind by how many apps need them, then counts the Android paths and system properties the libraries mention.

```sh
sh tests/compat/ndk-scan.sh                          # the survey's cached APKs
sh tests/compat/ndk-scan.sh dir-of-apks/ app.apk     # other APKs (a directory with split_*.apk is one app)
sh tests/compat/ndk-scan.sh --installed ~/.droiduin  # a prefix's installed apps, read only
```

### Other good areas

- **Desktop integration:** anything where an app should behave like a native Linux app and doesn't (portals, file pickers, notifications, window behavior).
- **Performance:** startup time, frame times and memory. See the benchmarks below.
- **Bug reports:** see [Reporting a problem](README.md#reporting-a-problem). A good report is useful even without a fix.

| Benchmark | Measures |
|---|---|
| `tests/bench/startup.sh` | launch to first frame: warm, `--cold` (the first launch, on the base archive) or `--second` (the recording launch); `--variant` alternates several builds launch by launch |
| `tests/bench/scroll.sh` | scrolling and layered-view animation; `--hide`: hiding and showing a window |
| `tests/bench/memory.sh` | an app's settled memory and where it goes (Java heap, AOT cache, translated jar, APKs, native memory), headless, rendering in a headless cage, or hidden (`--hide`); output under `target/bench/memory/<app>` or `--out <dir>` |
| `tests/bench/smaps-report.py` | splits a saved smaps file by kind of mapping |
| `tests/bench/webview.sh` | the WebView helper processes' memory, and a heavy page's load and scroll times |
| `tests/bench/churn.sh` | churns video decoders, bitmaps and direct buffers for minutes, and reports malloc's arenas and what they keep |
| `DROIDUIN_FRAMESTATS=<file>` | per-frame render times of any run |

## How the code is organized

```
crates/droiduin/      the droiduin CLI and runtime: JVM launcher (JNI), install, run, Rust natives
  src/natives/        JNI natives behind the android.* framework (graphics, display, resources, media, ...)
    graphics/         Skia drawing: render-node replay and the retained node tree (replay/, frame.rs);
                      text shaping, Minikin's line breaking and hyphenation (text/)
  src/sandbox/        the app sandbox (see below)
  src/cds/            the shared JDK+framework base archive (base.rs) beside the per-app AOT cache (cds.rs)
  src/doctor/         `droiduin doctor`: checks by group (host, installation, components, apps) and their safe fixes
  src/display/        Wayland windows, input, cursors, text input; Skia rendering on Vulkan/GL/shm
  src/audio/          audio output (PipeWire, or a null sink)
  src/ffmpeg/         MediaCodec (decoders, encoders), MediaExtractor and MediaMuxer over the system's FFmpeg (dlopen)
  src/ndk/            ELF loader and bionic shim for apps' x86_64 native libraries
  src/webview/        the app side of WebView (talks to droiduin-webview)
  src/a11y/           AT-SPI2 accessibility bridge
  src/camera/         webcam capture through the desktop's camera portal (Camera2 and Camera)
crates/dex2class/     the translator: dex -> JVM class files
  src/dex/            dex model, parser, instruction decoder
  src/class/          class file writer, bytecode assembler
  src/translate/      type inference, code generation, metadata mapping
crates/apk/           zero-copy parsers for compiled resources (resources.arsc, binary XML);
                      APK signature verification (v1 JAR, v2/v3/v3.1 signing block)
crates/apigen/        generates android.* API stubs from AOSP API files, and checks the framework against them
crates/hub/           droiduin-hub, the GUI app manager (GPUI)
crates/webview/       droiduin-webview, the Chromium (CEF) helper process
crates/speech/        droiduin-speech, the text-to-speech helper (see below)
crates/prefix/        the ~/.droiduin layout, shared by the CLI and the Hub
                      (and every component's checked archive install, `droiduin component install`)
crates/settings/      Android global settings (see below)
crates/gpu-driver/    limits the host's Vulkan loader and EGL (glvnd) to the drivers of the GPUs present,
                      and picks NVIDIA's EGL Wayland platform (egl-wayland over egl-wayland2)
crates/dbus-lite/     a small blocking D-Bus client and service library
crates/system/        droiduin-system, the per-user Binder broker between apps (see Life of an app)
framework/src/        Droiduin's android.* framework in Java (handwritten and AOSP-derived)
framework/gen/        generated API stubs (never committed)
framework/res/        build of Android's system resources, with Droiduin's device overlay (overlay/)
framework/fonts/      fetch of the bundled fonts (those AOSP's fonts.xml names) and the hyphenation patterns
framework/aot-base.classlist   the classes in the shared startup archive (regenerate with tests/bench/aot-base-classes.sh)
framework/<library>/  shared libraries and system providers (see below)
bridge/               the arm64 bridge (ARM translation; not part of the normal build,
                      the release build publishes its archive)
packaging/            the release packages and their container smoke test (see Releases)
tools/wl-inject/      test tool: drives an app inside a headless cage with real Wayland input
tools/cefgen/         generates the CEF C API bindings
tools/glgen/          generates the JNI side of android.opengl.GLES* from AOSP's GLES classes
tests/                end-to-end tests (framework/, hub/, translate/), benchmarks (bench/),
                      the compatibility survey (compat/) and the visual-fidelity harness (fidelity/)
```

More detail on the larger parts:

- **`crates/droiduin/src/sandbox/`:** namespaces and mounts; the syscall filter; PipeWire restriction; confined helpers (`confine.rs`); and the network broker in `net/`:
  - Android VPN apps' tunnels (`net/vpn/`);
  - the app's DNS resolver (`net/dns/`): Private DNS over TLS, custom servers, blocklists;
  - the SOCKS5 client (`net/socks.rs`);
  - the activity log's recorder (`net/activity.rs`).
- **`crates/speech/`:** one helper per prefix, shared by all apps. It holds the protocol, engine queues, pitch stage and engines (`src/engine/`): speech-dispatcher over SSIP, Kokoro through ONNX Runtime (with its English front end and component installer), and a test engine. The engines are behind the `engines` feature (on by default; the helper and the Hub use it), so `droiduin`, which only talks the protocol, doesn't build ONNX Runtime's bindings.
- **`crates/settings/`:** the store, host desktop sync, the Material You palette, runtime permissions, and the Networking page's settings:
  - `firewall.rs`, `dns.rs`;
  - `proxy.rs`: the HTTP and SOCKS proxies and the SOCKS login file;
  - `blocklist.rs`: subscription lists' parsing and compiled format;
  - `netlog.rs`: the network activity log's file format, aggregation, caps and locking.
- **`crates/system/`:** the broker (socket-activated), its wire protocol, its activity manager (cross-app components; component index format) and account manager, package visibility, and the Wayland security contexts of apps' display connections.
- **`framework/res/overlay/`:** values a desktop window needs, such as zero status and navigation bar heights.
- **Shared libraries,** each a jar beside `framework.jar`:
  - `framework/apache-http/`: `org.apache.http.legacy` (AOSP external/apache-http);
  - `framework/location-provider/`: `com.android.location.provider` (AOSP frameworks/base/location/lib);
  - `framework/window-extensions/`: `androidx.window.extensions`, Jetpack WindowManager's window extensions (AOSP frameworks/base/libs/WindowManager/Jetpack and the androidx interfaces; Activity Embedding's split controller). `compile-only/` holds annotation stand-ins;
  - `framework/window-sidecar/`: `androidx.window.sidecar`, the extensions' legacy predecessor.
- **`framework/jdk-http/`:** the `http:` handler that extends the JDK's internal one (cleartext policy), compiled on its own.
- **System providers,** each built as a code-less preinstalled system APK in `target/framework/priv-app/`, its code in a jar beside it:
  - `framework/calendar-provider/`: Calendar Storage (`com.android.providers.calendar`), AOSP's CalendarProvider2; code in `priv-app/CalendarProvider.jar`;
  - `framework/contacts-provider/`: Contacts Storage (`com.android.providers.contacts`), AOSP's ContactsProvider2 and CallLogProvider; code in `priv-app/ContactsProvider.jar`;
  - `framework/android-common/`: AOSP's frameworks/ex/common classes, compiled into both providers' jars.

  A provider is installed in a prefix only while an app allowed the calendar (or contacts or call log) needs it (`crates/droiduin/src/preinstalled.rs`). The same code also runs as the private store of an app allowed them privately, in that app's process: `PrivateStore`, `droiduin.app.PrivateStores`, and `PrivateCalendar` for its alarms. Moves between the stores: `StoreMove` and `crates/droiduin/src/private_stores.rs`. Account owners: `droiduin.app.StoreOwners`.
- **`bridge/`:** the out-of-Soong build of Berberis' arm64 -> x86_64 runtime for a glibc host from pinned sources (`build.sh`, `patches/`, `tools/`); our glibc host layer, JNI entry library and the proxies that route guest NDK libraries to Droiduin's NDK shim (`glibc_host/`, `glibc_host/proxy_ndk/`); and the component packaging (`package.sh`: the archive the Hub's Components page installs, with a `SHA256SUMS` list it checks). The release build publishes that archive, and the Hub it builds downloads it (`DROIDUIN_ARM_COMPONENT`, below).
- **`droiduin-integrity` (a separate repository):** the Play Integrity component example: `package.sh` there builds a standalone archive and a microG-coexisting one (they differ only in which services its `droiduin.overlay` claims), both installed by `droiduin component install`; `tests/framework/play-integrity.sh` checks them end to end when `DROIDUIN_INTEGRITY_ARCHIVE` and `DROIDUIN_INTEGRITY_ARCHIVE_MICROG` point at the two archives (the microG phase additionally needs microG's release APKs, as `tests/framework/microg-run.sh` uses them); it skips without the variables.
- **`tools/wl-inject/`** also has `kwin-input`, fake input for headless KWin when a test needs protocols cage lacks.

### Life of an app

The [README](README.md#how-it-works) has the overview; this is where each step lives in the code.

**1. Install** (`crates/droiduin/src/install.rs`)

- **Input:** an APK, or a base APK and its splits (`apk_set.rs`). For a `.apkm`/`.apks`/`.xapk` bundle, `bundle.rs` picks the splits for this device.
- **Signatures** are verified (`crates/apk/src/signing.rs` and `jar.rs`). `signers.rs` refuses an update signed by others. The user's per-install overrides live there too, and are never available to an app's install: `--replace-signers`, `--as-unsigned` (installs a copy stripped of a signature that doesn't verify) and `--allow-missing-native`.
- **Translation:** `dex2class` translates every class in parallel to JVM bytecode in `classes.jar`. It is cached per APK and translator version.
- **Native libraries** for the host's ABI (`device::ABI`) go to the app dir's `lib/x86_64/`, Android's layout (`crates/prefix/src/native_code.rs`, which also moves an older install's flat `lib/` into it).
  - `native_libs.rs` refuses native code for other ABIs only, and x86_64 code that is incomplete next to the app's ARM code or to the libraries its code loads (`dex2class::dex::loaded_libraries`). `--allow-missing-native` overrides the latter.
  - With ARM translation on, its `plan` takes the `arm64-v8a` libraries instead or beside them, into `lib/arm64/`, for `arm64_bridge`.
- **Desktop entry:** for an APK with a launcher activity, a desktop entry and icons are written. The framework draws the icons from the APK's resources in a confined process (`icons.rs`, `droiduin confine`).
- An APK that requires a `<uses-library>` we don't ship fails to install.
- `--installer <pkg>` (internal) records the app that installed a package through its PackageInstaller.

**2. Run** (`run.rs`, `sandbox/`, `jvm.rs`, `cds.rs`)

- **Scope:** a `run --log` (from the Hub, another app, the broker or a desktop entry) first moves into a systemd scope of the app's own (`app_scope.rs`), unless the desktop already gave it one. Monitors then count the app by itself, and it outlives what started it.
- **Sandbox:** before the JVM starts, `run` enters the app sandbox:
  - user, mount, PID, IPC and UTS namespaces (`sandbox/mounts.rs`), with the app's own `/etc` identity files (`sandbox/identity.rs`);
  - a network namespace of its own, whose sockets a broker in `run` makes on the host (`sandbox/net/`);
  - a syscall filter after Android's app policy (`sandbox/syscalls.rs`);
  - a Wayland socket with a security context, so the compositor withholds its privileged globals (`crates/system/src/security_context.rs`; the broker also uses it for display connections it hands to apps started without one);
  - Android paths: the framework reports the paths the view maps, such as `/data/user/0/<pkg>` and `/storage/emulated/0`, never the prefix's. Shared storage gets Android's standard folders on first use (`sandbox/paths.rs`).
  - It fails closed: when any of this can't be set up, an app without Full access isn't started. `run` exits with the reason and records it as the app's last exit, which the Hub shows (`sandbox::refusal`).
- **Sandbox host:** `run` starts `droiduin sandbox-host`. It holds the real D-Bus connections behind a filter (`dbus_proxy.rs`), does the app's few host requests, and opens the permission and account dialogs in a process of their own (`consent.rs`, `droiduin system-dialog`).
- **Processes:** PID 1 of the namespace (or `run` itself without one) supervises the app's processes (`supervisor.rs`):
  - one per `android:process` name of its activities, services and providers (up to 16), each with its own JVM, started on demand through `droiduin-system` (`droiduin run --background --process <name>`);
  - a service with `android:isolatedProcess` gets a process per binding instance, with an isolated uid, in a sandbox without the app's data, network or other processes (`--isolated`);
  - manifest broadcast receivers run in their own `android:process` too; an app's broadcasts reach its other processes through `droiduin-system`.
- **JVM:** each app process creates a HotSpot JVM through the JNI invocation API, with the framework jar, the shared library jars the app uses (`<uses-library>`, or `org.apache.http.legacy` below targetSdk 28) and the app jar.
- **Startup cache** (`cds.rs`): startup maps a per-app JDK 25 AOT cache of the JDK, framework and app classes, already loaded and linked.
  - The first run maps a shared JDK+framework base archive instead (`cds/base.rs`, beside `framework.jar`, built in the background by `setup` or by the first launch that finds it missing) and records nothing.
  - The second run's main process records the app's cache. After that run exits, a detached `droiduin aot-cache` creates it, in a sandbox of its own (`droiduin confine`, `sandbox/confine.rs`) that reads the app dir and writes only a fresh output dir.
  - A launch during that creation waits for it, up to 10 s, then starts with the base archive.

**3. Framework** (`framework/src`)

`android.*` classes are ours. They start from stubs that `apigen` generates from AOSP's public API files, so the full public API exists. Members we haven't implemented throw `droiduin.NotImplemented`.

**4. Natives** (`crates/droiduin/src/natives`)

The framework calls into Rust for drawing (Skia), windows and input (Wayland), resources, audio, media, SQLite, D-Bus services and the NDK loader. Views draw through render nodes as on Android: each node's drawing is recorded on the app's thread, and the render thread keeps the node tree between frames, as hwui does. A frame sends only the nodes that changed (`natives/graphics/frame.rs`) and replays them with Skia (`replay/`), on the GPU when available.

**5. Binder between apps** (`crates/system`, `framework/src/android/os/BinderTransport.java`)

- **Calls:** calls within one process stay plain Java calls. A call to another app's binder, or to another process of the same app, goes through `droiduin-system`. It is a small per-user broker: one thread on epoll, started by a systemd socket unit or by the first app that needs it, gone when idle and no alarm is set.
- **Identity:** each app gets its connection from trusted code (the sandbox host, `sandbox/host.rs`). The broker stamps every call with the caller's uid, which `droiduin install` gives each package in `packages.list`, so an app can't pose as another.
- **Activity manager** (`crates/system/src/broker/am/`): the broker plays Android's activity manager for components across apps. `droiduin install` writes each package's component index (`data/app/<pkg>/components`, `crates/droiduin/src/components.rs`). The broker resolves intents against it, enforces `exported`, permissions and package visibility, and starts a target app in the background (`droiduin run --background`) when needed.
- **Service redirection** (`am/packages.rs`): the broker collects overlays only from packages installed by `droiduin component install` (its installer is recorded as `droiduin-component`). Such a package declares them with `<application>` meta-data `droiduin.overlay`: `;`-separated `<package>|<action>` pairs, read into the component index by `crates/droiduin/src/components.rs`. For a bind naming the target package and one of those actions, the component's own enabled service whose filter takes the action answers instead of the target's, whatever the target's manifest says. A candidate applies when the caller sees the target package under the normal visibility rules (`crates/system/src/visibility.rs`: `<queries>` entries, `QUERY_ALL_PACKAGES`, targetSdk < 30, prior interaction, installer relations), or the target is not installed at all; the caller never needs to know the component's name. Binds made with no caller (the system's own) see all overlays.
- **Component signatures** (`framework/src/droiduin/app/PackageSigners.java`): a component-installed package with exactly one signer and no signing history presents Google's certificate instead of its own when it requests `FAKE_PACKAGE_SIGNATURE` and its `fake-signature` meta-data hashes to that certificate (SHA-1 `38918a453d07199354f8b19af05ec6562ced5788`, the only certificate ever presented). microG's packages must additionally match the Google certificate pinned when the install fetched them; any other component's own certificate is good enough. The framework trusts the directory the install owns, so this needs no network check.
- **Alarms** (`am/alarms.rs`, after Android's AlarmManagerService): apps' `PendingIntent` alarms are timer descriptors in the broker's epoll. When one fires, the app is started in the background; inexact alarms fire within their windows. The broker saves alarms in `data/system/alarms` and restores them after its own restart (an update is no boot). `droiduin stop`, `clear-data` and `uninstall` drop an app's alarms.
- **App Standby** (`am/standby.rs`): quotas come from each app's last foreground use and the Hub's per-app Background activity switch, which also keeps the broker from starting a restricted app for background work. The supervisor (`crates/droiduin/src/supervisor.rs`) ends every process of a restricted app once it has had no window for 10 s.
- **Stopped state** (`crates/prefix/src/stopped.rs`): kept per package, as on Android. A new install or `droiduin stop` sets it; launching the app or another app using it clears it. Implicit broadcasts skip stopped apps.
- **Boot:** the broker sends `BOOT_COMPLETED`, one receiver at a time, when told the session started (`droiduin boot-completed`). The `droiduin-boot.service` unit that `droiduin setup` writes runs it at login, waiting until the graphical session is ready (`login_session.rs`), and is enabled only while an installed app receives `BOOT_COMPLETED`.
- **Framework side:** `droiduin.app.AmClient` (calls to the broker), `AppThread` (calls from it: idle exit, or staying cached) and the `Remote*` classes for services, broadcasts, providers and activities. With the Hub's Background caching on (off by default), the broker keeps a few idle background processes in an LRU (`am/cached.rs`, `settings::background`).

### Design principles

- **Own the stack.** Droiduin reimplements Android's framework instead of running Android. Dependencies are permissively licensed. Code derived from AOSP keeps its license header.
- **Go beyond Android.** Prefer designs Android can't use: translate once and cache, batch drawing across JNI, zero-copy buffers to Wayland, no zygote, and no binder round-trips within an app (Binder only between apps).
- **Fast by default, measured.** Hot paths are translation, per-frame rendering and the input loop. Optimize from release-build timings, and include before and after numbers.

## Making a change

1. Find the code (see [How the code is organized](#how-the-code-is-organized)), and look for an existing helper before writing a new one.
2. Fix it, and add a test at the cheapest tier that catches it (see [Testing](#testing)).
3. Rebuild what you touched (see [Build and run](#build-and-run)).
4. Run the tests for the area you changed, then open a pull request (see [Submitting changes](#submitting-changes)).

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

- **Translator semantics** go in `tests/translate/cases/`, not in new Rust end-to-end tests.
- **End-to-end tests** build small test APKs from `tests/apks/<app>/` and run them headless. Tests that need real pointer and keyboard input, or pixels, run the app inside a headless `cage` driven by `tools/wl-inject` (see `tests/framework/input.sh`). `--script -` reads steps from stdin as they arrive, for walking an app by hand through a FIFO.
- **Component end-to-end tests.** `tests/framework/overlay.sh` installs a component (`tests/apks/overlay-provider`) with `droiduin component install` and checks its `droiduin.overlay` service redirections, the component signature rule and `droiduin component remove`, with a target app (`tests/apks/overlay-target`) and a client app (`tests/apks/overlay-client`). `tests/framework/play-integrity.sh` (client `tests/apks/integrity`) checks the `droiduin-integrity` repository's component the same way.
- **New end-to-end scripts** build with `sh tests/build.sh <cargo args>`, never `cargo build` directly, write their files under their own `target/framework-tests/<script>/`, and treat shared build outputs (`target/framework`, `target/debug`) as read-only. See [The gate](docs/testing.md#the-gate).
- **Startup classes.** `tests/framework/hello.sh` fails when the hello app's startup loads more than 3 framework classes not in `tests/framework/hello.classes`, and lists them. If the new classes are intended, refresh the list with the `cp` command the failure prints.
- **Strict translation.** Normally a method the translator can't handle becomes one that throws `VerifyError` (for a class it can't write, its static initializer does), and the install only warns (`dex2class::translate::Fallback`). `DROIDUIN_TRANSLATE_STRICT=1` makes any such failure fail its class and the translation instead. `tests/translate/run.sh` sets it, and the corpus test calls the strict `Translator::translate_class`, so translator regressions still fail loudly. Set it yourself when working on the translator with real apps. It is an environment variable rather than a `translate` flag because install, run and the runtime dex loader all translate.
- **Fixtures** are small (under 100 KB) and checked in with a script that regenerates them. Large generated inputs are built under `target/`.
- **Update tests with behavior.** When behavior changes, update or delete its tests in the same commit. Delete duplicate tests and tests that only pin implementation details.

**Not part of the gate:** the [compatibility survey and UI explorer](#finding-gaps-across-many-apps) measure and never fail (`tests/framework/explore.sh` checks the explorer itself). [Visual fidelity](docs/testing.md#visual-fidelity) (`tests/fidelity/run.sh`) compares apps against a reference Android 15 emulator. Several end-to-end tests are opt-in; [docs/testing.md](docs/testing.md#end-to-end-tests-by-area) lists them all.

### Keep tests off your desktop

Tests must never touch the desktop session they run in:

- **Use a scratch prefix and data dir.** Every `droiduin install` or `run` in a test sets both `DROIDUIN_ROOT` and `XDG_DATA_HOME` under `target/`. Otherwise test apps appear in your app menu.
- **Don't read host settings.** Set `DROIDUIN_HOST=none`, so settings come from the store only. Tests never change the host's own theme, fonts or input settings.
- **Keep sound off.** Set `DROIDUIN_AUDIO=null`. This also keeps text-to-speech off your desktop's speech-dispatcher (`tests/framework/tts.sh` points it at a fake one instead).
- **Drive input only in your own compositor.** Input goes only to a compositor the test started (`wl-inject` and cage), never the inherited `WAYLAND_DISPLAY`.
- **Give every process the test's display and bus,** including `droiduin-system`, microG and the other background apps the broker starts. Run apps in `wl-inject`'s cage, or with `env -u WAYLAND_DISPLAY -u DISPLAY DROIDUIN_HOST=none`, a private D-Bus and an `XDG_RUNTIME_DIR` of your own. Otherwise a background app can open a window on your desktop.
- **Never give a test app your real files.** Keep storage access `private` in a test prefix (or share only folders under `target/`).
- **Keep secrets out of the desktop keyring.** Set `DROIDUIN_KEYRING=file`, so account secrets go to the prefix's file (`tests/gate.sh` sets it for every step).
- **Use a private D-Bus bus.** Tests that need D-Bus start their own bus with a config that allows no service activation (copy `tests/hub/bus.conf`), never the session bus.
- **Kill only what you started.** Kill processes by the PIDs your test started, never by name pattern.

Apps run sandboxed in tests too. A path an app reads or writes outside the prefix must be named on the command line (`-J-D…` options are bound read-write) or live outside your home.

## Submitting changes

- Use [Conventional Commits](https://www.conventionalcommits.org) (`feat(view): ...`, `fix(dex2class): ...`, `perf(display): ...`).
- Keep a change to one concern. Mention new AOSP-derived files so they can be added to `NOTICE`.
- Run the tests your change touches. Run `tests/gate.sh` before a change is merged, with `--corpus` for parser, type-inference or code-generation changes.
- For hot-path changes, include before and after timings from a release build.
- By contributing, you agree that your contributions are licensed under the [Apache License 2.0](LICENSE).

## Releases

[`packaging/`](packaging/) builds the release packages:

1. `packaging/deps.sh` installs the pinned toolchains (`packaging/versions.sh`) in an `ubuntu:24.04` container (glibc 2.39, the oldest supported base), with Clang from apt.llvm.org for ARM translation's component (its libc++ needs a newer Clang than Ubuntu's).
2. `packaging/build.sh` builds everything once there and stages Droiduin under `/usr/lib/droiduin` with a jlink'd Temurin runtime (`packaging/jre-modules`). It first builds ARM translation's component archive (`bridge/build.sh`, `bridge/package.sh`) and gives the Hub's build its SHA-256, size and file name (`DROIDUIN_ARM_COMPONENT`): the Hub's **Download** fetches the archive from the release of its own version and installs it only if both match. A Hub built without it (any build from source) offers no download.
3. It writes the `.deb`, the Arch package, the tarball, the component archive (with its `.sha256`) and `SHA256SUMS` of them all to `target/pkg/out`.

The packages' dependencies come from `packaging/deps`. Packaging fails when a binary links a library missing there, or needs a newer glibc than 2.39.

- `packaging/container.sh` runs the same build on your machine in podman or docker.
- `packaging/smoke.sh` installs each package in a clean Ubuntu 24.04, Debian 13 and Arch container, runs `droiduin doctor` and a small F-Droid app to its first frame under a headless cage, and checks updating over an older package and that uninstalling keeps `~/.droiduin`. It downloads distribution packages and takes several minutes, so it isn't part of `tests/gate.sh`: run it before a release.
- Pushing a `v*` tag, or running the **Release** workflow by hand (`.github/workflows/release.yml`), builds the packages on GitHub Actions and uploads them to a **draft** release, published by hand after checking it.

A packaged `droiduin` finds its own files beside its binary (`prefix::system_install`: the `packaged` marker above `bin/`) and keeps only the user's state in the prefix. The first command that uses the prefix sets it up (`setup::ensure_set_up`; `droiduin setup` for a source install).

## Reference

- [Environment variables](docs/debugging.md#environment-variables): the prefix, renderer, host integration, test stand-ins.
- [Debug properties](docs/debugging.md#debug-properties): view and frame dumps, layer cache, native memory statistics.
