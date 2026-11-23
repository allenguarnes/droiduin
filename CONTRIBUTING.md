# Contributing to Droiduin

This guide is for people who want to build Droiduin, understand how it is put together, or change it. For what Droiduin is, see the [README](README.md).

## Building

### Requirements

- Linux on x86_64 with a Wayland session.
- **Rust** stable (edition 2024), through [rustup](https://rustup.rs).
- **JDK 21**: `javac` and `java` on `PATH`, or `JAVA_HOME` set. The runtime loads `$JAVA_HOME/lib/server/libjvm.so`.
- **Android SDK build-tools 36.0.0**: `aapt2` builds Android's system resources, and `d8` builds the test APKs. The scripts look in `~/Android/Sdk/build-tools/36.0.0/`; set `ANDROID_HOME` or `AAPT2` to point elsewhere.
- Optional at run time:
  - **FFmpeg** (libavcodec 61, 62 or 63) for media decoding. It is loaded with `dlopen`, never linked.
  - **PipeWire** for audio. Without it, audio goes to a silent sink.
- For the end-to-end tests: **cage** (a headless Wayland compositor) and `dbus-daemon`.
- To regenerate the CEF bindings only: `libclang`.

The framework build fetches Android's API files, resources and fonts from `android.googlesource.com` (tag `android-15.0.0_r36`) the first time and caches them under `target/aosp/`.

### Steps

```sh
cargo build --release                 # droiduin, droiduin-webview and the libraries
cargo build --release -p hub          # droiduin-hub (GPUI; kept out of the default build)
sh framework/build.sh                 # target/framework/framework.jar
sh framework/res/build.sh             # target/framework/framework-res.apk
sh framework/fonts/build.sh           # target/framework/fonts/
target/release/droiduin setup         # install into ~/.droiduin
```

`droiduin setup` copies `droiduin`, `droiduin-webview` and `droiduin-hub` into `~/.droiduin/bin`, and the framework into `~/.droiduin/system/framework`. It adds a desktop entry for the hub. Add `~/.droiduin/bin` to your `PATH`. Running `setup` again replaces the installation in place.

For a smaller, optimized hub binary, build it with `cargo build --profile hub -p hub` (output in `target/hub/`).

During development you can skip `setup`. `install` and `run` take `--framework target/framework`, and `DROIDUIN_ROOT` points them at a scratch prefix:

```sh
DROIDUIN_ROOT=$PWD/target/dev XDG_DATA_HOME=$PWD/target/dev/xdg \
  target/release/droiduin run --framework target/framework path/to/app.apk
```

## How the code is organized

```
crates/droiduin/    the droiduin CLI and runtime: JVM launcher (JNI), install, run, and the Rust natives
  src/natives/      JNI natives behind the android.* framework (graphics, display, resources, media, ...)
  src/display/      Wayland windows, input, cursors, text input; Skia rendering on Vulkan/GL/shm
  src/audio/        audio output (PipeWire, or a null sink)
  src/ffmpeg/       MediaCodec and MediaExtractor over the system's FFmpeg (dlopen)
  src/ndk/          ELF loader and bionic shim for apps' x86_64 native libraries
  src/webview/      the app side of WebView (talks to droiduin-webview)
  src/a11y/         AT-SPI2 accessibility bridge
crates/dex2class/   the translator: dex -> JVM class files
  src/dex/          dex model, parser, instruction decoder
  src/class/        class file writer, bytecode assembler
  src/translate/    type inference, code generation, metadata mapping
crates/apk/         zero-copy parsers for Android's compiled resources (resources.arsc, binary XML)
crates/apigen/      generates android.* API stubs from AOSP API files, and checks the framework against them
crates/hub/         droiduin-hub, the GUI app manager (GPUI)
crates/webview/     droiduin-webview, the Chromium (CEF) helper process
crates/prefix/      the ~/.droiduin layout, shared by the CLI and the hub
crates/settings/    Android global settings: the store, host desktop sync, the Material You palette
crates/dbus-lite/   a small blocking D-Bus client and service library
framework/src/      Droiduin's android.* framework in Java (handwritten and AOSP-derived)
framework/gen/      generated API stubs (never committed)
framework/res/      build of Android's system resources
framework/fonts/    fetch of the bundled fonts
tools/wl-inject/    test tool: drives an app inside a headless cage with real Wayland input
tools/cefgen/       generates the CEF C API bindings
tools/glgen/        generates the JNI side of android.opengl.GLES* from AOSP's GLES classes
tests/              end-to-end tests (see Testing)
```

### Life of an app

1. **Install** (`crates/droiduin/src/install.rs`). The APK is parsed, `dex2class` translates every class in parallel to JVM bytecode in `classes.jar`, x86_64 native libraries are extracted, and a desktop entry plus icons are written. Translation is cached per APK and translator version.
2. **Run** (`run.rs`, `jvm.rs`, `cds.rs`). The launcher creates a HotSpot JVM through the JNI invocation API, with the framework and app jars. Startup uses a shared class-data archive (CDS) for the framework and a per-app dynamic archive, created on the first run.
3. **Framework** (`framework/src`). `android.*` classes are ours. They start from stubs that `apigen` generates from AOSP's public API files, so the full public API exists. Members we haven't implemented throw `droiduin.NotImplemented`.
4. **Natives** (`crates/droiduin/src/natives`). The framework calls into Rust for drawing (Skia), windows and input (Wayland), resources, audio, media, SQLite, D-Bus services and the NDK loader. Drawing is recorded on the app's thread and replayed on a render thread, on the GPU when available.

### Design principles

- **Own the stack.** Droiduin reimplements Android's framework instead of running Android. Dependencies are permissively licensed. Code derived from AOSP keeps its license header.
- **Go beyond Android.** Prefer designs Android can't use: translate once and cache, batch drawing across JNI, zero-copy buffers to Wayland, no zygote and no binder.
- **Fast by default, measured.** Hot paths are translation, per-frame rendering and the input loop. Optimize from release-build timings, and include before and after numbers.

## Code conventions

- **One responsibility per module.** Split by concept, not by line count. No grab-bag modules (`utils.rs`, `helpers.rs`, `common.rs`).
- **Reuse before writing.** Look for an existing helper in the crate first.
- **Minimal public surface.** Private or `pub(crate)` by default.
- **No speculative code.** No single-implementation traits, no config for constants, no scaffolding "for later", no dead code.
- **Each module starts with a `//!` comment** stating its purpose and the specs it follows.
- **`unsafe`** only for FFI or a measured win, always with a `// SAFETY:` comment.
- **Formatting and lints.** Code is `rustfmt`-clean (edition 2024). `cargo clippy --all-targets -- -D warnings` passes.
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
sh tests/gate.sh [--corpus]                  # everything: lints, all tests, framework build
```

- **Translator semantics** go in `tests/translate/cases/`, not in new Rust end-to-end tests.
- **End-to-end tests** build small test APKs from `tests/apks/<app>/` and run them headless. Tests that need real pointer and keyboard input, or pixels, run the app inside a headless `cage` driven by `tools/wl-inject` (see `tests/framework/input.sh`).
- **Compatibility survey** (`tests/compat/survey.sh`): runs a list of real F-Droid apps and classifies each one. It measures and never fails, so it isn't part of the gate.
- **Fixtures** are small (under 100 KB) and checked in with a script that regenerates them. Large generated inputs are built under `target/`.
- **Update tests with behavior.** When behavior changes, update or delete its tests in the same commit. Delete duplicate tests and tests that only pin implementation details.

### Keep tests off your desktop

Tests must never touch the desktop session they run in:

- **Use a scratch prefix and data dir.** Every `droiduin install` or `run` in a test sets both `DROIDUIN_ROOT` and `XDG_DATA_HOME` under `target/`. Otherwise test apps appear in your app menu.
- **Don't read host settings.** Set `DROIDUIN_HOST=none`, so settings come from the store only. Tests never change the host's own theme, fonts or input settings.
- **Keep sound off.** Set `DROIDUIN_AUDIO=null`.
- **Drive input only in your own compositor.** Input goes only to a compositor the test started (`wl-inject` and cage), never the inherited `WAYLAND_DISPLAY`.
- **Use a private D-Bus bus.** Tests that need D-Bus start their own bus with a config that allows no service activation (copy `tests/hub/bus.conf`), never the session bus.
- **Kill only what you started.** Kill processes by the PIDs your test started, never by name pattern.

### Useful environment variables

| Variable | Effect |
|---|---|
| `DROIDUIN_ROOT` | prefix directory (default `~/.droiduin`) |
| `DROIDUIN_HOST=none` | ignore the host desktop's settings (theme, fonts, accent) |
| `DROIDUIN_AUDIO=null` | silent audio sink |
| `DROIDUIN_RENDERER=vulkan\|gl\|raster` | force a renderer |
| `DROIDUIN_FRAMESTATS=<file>` | write per-frame render timings to a file |

## Submitting changes

- Use [Conventional Commits](https://www.conventionalcommits.org) (`feat(view): ...`, `fix(dex2class): ...`, `perf(display): ...`).
- Keep a change to one concern. Mention new AOSP-derived files so they can be added to `NOTICE`.
- Run the tests your change touches. Run `tests/gate.sh` before a change is merged, with `--corpus` for parser, type-inference or code-generation changes.
- For hot-path changes, include before and after timings from a release build.
- By contributing, you agree that your contributions are licensed under the [Apache License 2.0](LICENSE).
