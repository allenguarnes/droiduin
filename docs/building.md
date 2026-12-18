# Building Droiduin from source

Building from source gets you the newest code. A source install lives in `~/.droiduin` beside your apps. Don't keep it alongside a package: `droiduin doctor` tells you when both are installed and which one runs.

## Requirements

- Linux on **x86_64** (64-bit Intel or AMD) with a **Wayland** desktop. Droiduin is developed and tested on x86_64 only.
- **JDK 25** or newer, with `javac` and `java` on your `PATH`. A source install runs apps on the JDK that `JAVA_HOME` names, else the `java` on your `PATH`; `DROIDUIN_JAVA_HOME` overrides both (and a package's bundled runtime). Apps started from the app menu look it up the same way, so set it for your whole desktop session, not only in a terminal.
- **Rust**, stable, through [rustup](https://rustup.rs).
- **Android SDK build-tools 36.0.0**, for `aapt2`, which builds Android's system resources. The build looks in `~/Android/Sdk/build-tools/36.0.0/`; set `ANDROID_HOME` (or `AAPT2`) if yours is elsewhere. Get it with Android Studio or `sdkmanager "build-tools;36.0.0"`.
- **Python 3**, to compile Android's hyphenation patterns (without it, text hyphenates only at soft hyphens).
- Development packages of the libraries Droiduin links: PipeWire, Wayland, xkbcommon, fontconfig, FreeType, EGL, OpenGL and OpenGL ES, and `clang` with libclang (for PipeWire's bindings). [`packaging/deps.sh`](../packaging/deps.sh) lists Ubuntu's package names.
- The [optional libraries](../README.md#optional-libraries) (FFmpeg, libpulse, libfdk-aac, Vulkan).
- A network connection for the first build: it downloads Android's API files, resources, fonts and hyphenation patterns from `android.googlesource.com` and caches them.

## Build and install

From a clone of this repository:

```sh
./install.sh
```

It builds Droiduin, installs it into `~/.droiduin` and adds Droiduin Hub to your app menu. Add `~/.droiduin/bin` to your `PATH` to use the `droiduin` command.

## Updating

```sh
git pull
./install.sh
```

It replaces the old installation in place; your apps and their data stay. It also restarts Droiduin's background processes and apps running only in the background, so they pick up the update. Apps you have open keep running and are listed for you to restart.

## ARM translation

`./install.sh --with-arm-translation` also builds and installs the experimental [ARM translation](features.md#arm-translation-experimental) component, as the Hub's **Build ARM translation** button does. The build takes a few minutes and needs **clang**, LLVM's tools (`llvm-ar`, `llvm-strip`), **make**, **zstd**, **git**, **curl**, **patch** and Python 3 (packages `clang llvm make zstd git curl patch` on Arch, Fedora, Debian and Ubuntu), plus a network connection: the first time, it downloads its pinned sources (about 50 MB) and a Go toolchain (about 70 MB) that generates part of the code. It checks for them first and names what is missing. Building it from a package install through the Hub needs the same.

`bridge/package.sh` builds an archive of the component that installs elsewhere with **Install from file…** on the Hub's Components page or `droiduin component install`.

For development (tests, layout, conventions), see [CONTRIBUTING.md](../CONTRIBUTING.md).
