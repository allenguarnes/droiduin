<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/full-logo-vertical-dark.svg">
    <img src="assets/full-logo-vertical.svg" alt="Droiduin" width="240">
  </picture>
</p>

<p align="center"><b>Run Android apps on Linux as if they were Linux apps.</b></p>

<p align="center">
  <a href="#install">Install</a> ·
  <a href="#quick-start">Quick start</a> ·
  <a href="#what-works">What works</a> ·
  <a href="docs/compatibility.md">App compatibility</a> ·
  <a href="#limitations">Limitations</a> ·
  <a href="#using-droiduin">Usage</a> ·
  <a href="#reporting-a-problem">Report a problem</a> ·
  <a href="CONTRIBUTING.md">Contributing</a>
</p>

Droiduin runs Android apps (`.apk` files) directly on your Linux desktop. Each app gets its own window, its own entry in your app menu and its own icon in your taskbar. There is no virtual machine, no Android system running in the background and no container to start first. Droiduin converts each app once, when you install it, so after that it starts as quickly as any other desktop program.

> [!WARNING]
> **Droiduin is in early development.** It runs many real apps, but expect bugs, missing features and apps that don't start yet. Updates can change how things work, so back up app data you can't afford to lose. The app sandbox hasn't had an outside security review: don't rely on it to contain apps you don't trust. [Bug reports](#reporting-a-problem) are very welcome.

## Why Droiduin?

Most ways to run Android apps on Linux run a whole Android phone inside your computer and show its screen in a window. Droiduin rebuilds only the part of Android that apps talk to, and connects it straight to your desktop. An app under Droiduin:

- **opens in a normal window** you can resize, tile and move between workspaces;
- **joins your desktop:** app menu, file types and links, notifications, media keys, input methods, screen readers, dark mode, accent color and font size;
- **keeps your data to itself:** each app runs in a sandbox that hides your home folder and what identifies your computer (its name and ids, users, package database, hardware serials), and permissions get an extra answer, **Allow privately**, which gives the app stand-in data instead of yours;
- **sends nothing home:** Droiduin itself has **zero telemetry**, with no analytics, usage statistics, crash reporting or update checks. It goes online only to download what you ask for in the Hub (components, and the domain blocklists you subscribe to, refreshed daily) and for the link checks Android makes when an app is installed (App Links). What an app sends is up to the app, but the Hub can take an app's network access away or block the addresses and domains it reaches;
- **looks as it does on a phone**, drawn with Android's own layout, text and drawing code, on your GPU;
- **starts fast**, translated once at install and started from a ready-made snapshot;
- **needs no root, no kernel modules and no system image**.

### How it compares

| | Droiduin | Waydroid / Anbox | Emulators (Android Studio, Genymotion) |
|---|---|---|---|
| What runs | Just the app, as a Linux process | A full Android system in a container | A full Android system in a virtual machine |
| Setup | Install a program | Kernel modules (binder), an Android image, a background service | A VM image, hardware virtualization |
| Windows | One native window per app | Android's own windows, or one for the whole system | One phone-shaped window |
| Desktop integration | App menu, file types, notifications, media keys, input methods, screen readers, theme, printing | Partial, through Android's bridge | Minimal |
| Memory when idle | Nothing runs until you open an app | The Android system stays running | The VM stays running |
| Apps with ARM-only native code | Supported (64-bit ARM, via the ARM translation component in Droiduin Hub) | Supported with an extra ARM translation layer | Supported |
| Google Play services | In part, through microG | Possible with extra setup | Supported with Google images |

Waydroid and emulators run real Android, so more apps work on them today. Droiduin trades that for apps that feel native and start fast. It suits ordinary apps, such as most open-source apps on F-Droid, that you want to behave like the rest of your desktop. Android Translation Layer shares the "no Android system" idea; Droiduin instead translates apps to standard Java bytecode at install time and runs them on the regular OpenJDK runtime, with the rest written in Rust.

## Install

Droiduin needs Linux on **x86_64** (64-bit Intel or AMD) with a **Wayland** desktop (GNOME, KDE Plasma, Sway, Hyprland, ...). The packages bring their own Java runtime. Download yours from the [Releases page](https://github.com/allenguarnes/droiduin/releases), then:

- **Ubuntu 24.04 or newer, Debian 13 or newer:**

  ```sh
  sudo apt install ./droiduin_0.5.0_amd64.deb
  ```

- **Arch Linux:**

  ```sh
  sudo pacman -U droiduin-0.5.0-1-x86_64.pkg.tar.zst
  ```

- **Steam Deck (SteamOS) and immutable distributions** (Bazzite, Fedora Silverblue, ...): unpack the release tarball into `~/.local` (no `sudo` required, survives OS updates), point the app-menu entry at `~/.local/bin/droiduin-hub` (desktop launchers on SteamOS don't include `~/.local/bin` on `PATH`), and add `~/.local/bin` to your shell `PATH`:

  ```sh
  mkdir -p ~/.local
  tar -xf droiduin-0.5.0-x86_64-linux.tar.zst -C ~/.local --strip-components 2
  sed -i "s|^Exec=droiduin-hub|Exec=$HOME/.local/bin/droiduin-hub|" ~/.local/share/applications/droiduin-hub.desktop
  ```

  On Steam Deck, apps run in Desktop Mode (KDE Plasma Wayland) as usual. For Game Mode, add `~/.local/bin/droiduin` to Steam as a non-Steam game with Launch Options `gamemode` (for Droiduin Hub) or `gamemode <package>` (for a specific app): it runs fullscreen in a nested KWin, since Game Mode's gamescope session does not expose Wayland to apps directly ([Command line](docs/usage.md#command-line)).

- **Other distributions** (glibc 2.39 or newer): the tarball installs into `/usr/local`. First install your distribution's PipeWire, Wayland, xkbcommon, fontconfig, FreeType, zlib and EGL/OpenGL ES (Mesa or your GPU driver); the `README` inside the tarball lists them.

  ```sh
  sudo tar -xf droiduin-0.5.0-x86_64-linux.tar.zst -C /usr/local --strip-components 2
  ```

  The tarball can't install the AppArmor profile the `.deb` brings. Where AppArmor restricts user namespaces (Ubuntu 24.04 and newer), the app sandbox needs it (without it, only apps you give Full access start), so use the `.deb` there.

Each release has a `SHA256SUMS` file. To check your download, run `sha256sum --check --ignore-missing SHA256SUMS` in the folder you downloaded to. To also verify its signed build provenance, run `gh attestation verify <file> --repo allenguarnes/droiduin` with the [GitHub CLI](https://cli.github.com). [What these checks prove](docs/security.md#verifying-a-droiduin-release).

To build it yourself instead, see [Building from source](#building-from-source).

**Containers:** install Droiduin on your system, not inside a Docker or Podman container with default settings. The app sandbox can't be set up there, so apps don't start.

### Optional libraries

Most apps want these. The `.deb` pulls them in where your distribution has them; on Arch they are optional dependencies: `sudo pacman -S --asdeps ffmpeg libpulse libfdk-aac vulkan-icd-loader`.

- **FFmpeg** 6.1 or newer (libavcodec 60 to 63): audio and video.
- **libpulse** (`libpulse.so.0`, part of most desktops): sound and the microphone in apps' web pages.
- **libfdk-aac** 2 or newer: xHE-AAC audio, used by Instagram reels (Ubuntu: multiverse; Debian: non-free).
- **Vulkan** (`libvulkan.so.1`): rendering through Vulkan.
- **Desktop libraries for the WebView engine** the Hub downloads: GLib, NSS, D-Bus, ATK and AT-SPI, CUPS, X11 (with Xcomposite, Xdamage, Xext, Xfixes, Xrandr and xcb), xkbcommon, GBM, Cairo, Pango, Expat, udev and ALSA. Full desktops have them; minimal installs can lack some (often ATK, AT-SPI, CUPS, Xcomposite, Xdamage). The packages don't pull these in. `droiduin doctor` names any that are missing.

### Updating and uninstalling

**Updating:** install the newer package the same way. Your apps and their data stay; the first app you open or install afterwards moves them to the new version (open apps keep running the old one until you restart them).

**Uninstalling:** remove the package (`sudo apt remove droiduin`, `sudo pacman -R droiduin`; for the tarball, the `README` inside it lists its files). Your apps and their data stay in `~/.droiduin` and their menu entries in `~/.local/share` (hidden from the menu while Droiduin is gone), so a later install finds them again. The broker's systemd user units in `~/.config/systemd/user` stay too, as packages can't remove per-user units; they no longer start from your next login. To remove everything, uninstall your apps first (`droiduin uninstall <package>`, or in the Hub), then delete `~/.droiduin` and the units:

```sh
systemctl --user disable --now droiduin-system.socket droiduin-boot.service
rm ~/.config/systemd/user/droiduin-system.socket ~/.config/systemd/user/droiduin-system.service \
    ~/.config/systemd/user/droiduin-boot.service
systemctl --user daemon-reload
```

## Quick start

```sh
droiduin doctor                     # checks that everything is in place
droiduin install SomeApp.apk        # adds the app to your app menu
```

Then open the app from your app menu. Or open **Droiduin Hub** to install and manage apps without a terminal.

## What works

Android 15 (API level 35) is the target, and apps built with classic views or Jetpack Compose both run. All 49 open-source F-Droid apps in our compatibility test start and draw their main screen, and larger apps such as Moon+ Reader Pro are checked end to end. In short:

- **Looks:** apps should look exactly as on an Android 15 phone of the same size and density; much of what they show is AOSP's own code, and any difference is treated as a bug. GPU drawing, animations, vector graphics, custom fonts, OpenGL ES and Vulkan games.
- **Windows:** resizable, with remembered sizes and per-app size modes, a title bar colored to match the app with a Back button, per-app Light/Dark theme overrides, large-screen layouts in wide windows, floating windows, and fullscreen **Steam Deck Game Mode** (`droiduin gamemode`). A display size and a render resolution (apps draw at up to twice the window's resolution, scaled down for sharper text and better video), for all apps or per app.
- **Games & input:** native Android game controllers (Xbox, DualShock 4, DualSense and generic pads) with hotplug and rumble; touch-input mode for touch-only games; and a live in-window **key-mapping editor** to bind keyboard keys, mouse buttons and controller buttons/sticks to taps, up to three on-screen joysticks, mouse-look or controller-stick camera, swipes, pinch-to-zoom, and recorded macros.
- **Media:** audio playback and recording, audio effects, video playback, and encoding and decoding through your system's FFmpeg, with hardware encoders and, where your GPU and compositor allow it, hardware video decoding.
- **Desktop:** notifications, clipboard, input methods, screen readers, location, dark mode and accent color, file and link handlers, app shortcuts, your desktop's file chooser and print dialog, the webcam, and text-to-speech.
- **Privacy:** Android's permissions, managed per app in the Hub, with **Allow privately** as the default answer, and a sandbox per app with limited access to your files, desktop and network.
- **Networking:** per-app network access, IP block rules, Private DNS, custom DNS and domain blocklists, HTTP and SOCKS5 proxies, an optional activity log, and Android VPN apps covering your Droiduin apps.
- **Installing:** APKs, split APKs and bundles (`.apkm`, `.apks`, `.xapk`) from the command line, the Hub or an app store running in Droiduin, such as Aurora Store, with signatures checked as Android checks them.
- **ARM64 apps:** apps whose native code is built only for 64-bit ARM phones (`arm64-v8a`) run through the [ARM translation](docs/features.md#arm-translation) component, a small download on Droiduin Hub's Components page. Translated code is somewhat slower than x86_64 code, which Droiduin uses whenever an app has it.
- **Apps together:** services, content providers, broadcasts and activities between apps; add-ons; background starts and alarms; a shared calendar and address book.
- **Password managers:** Android autofill and Credential Manager passwords and passkeys (checked with KeePassDX).
- **Web content:** `WebView` through Chromium, sandboxed, with WebGL and WebGPU.
- **Google Play services:** [microG](https://microg.org), installed from the Hub, with Google accounts, Google Sign-In in apps, Play Games accounts, push notifications (opt-in), fused location, and Play license checks.

The full list, with details, is in **[docs/features.md](docs/features.md)**. Confirmed working apps and games are listed in **[docs/compatibility.md](docs/compatibility.md)** (contributions welcome).

## Limitations

Not supported, yet or by design:

- **32-bit ARM native code** (`armeabi-v7a`). Apps whose native code exists only for 32-bit ARM don't install. 64-bit ARM (`arm64-v8a`) works through the [ARM translation](docs/features.md#arm-translation) component in Droiduin Hub.
- **Incomplete x86_64 builds.** App stores hand Droiduin some apps' x86_64 build with native code missing (X, for one), and Droiduin refuses it. [Install the app's ARM64 build instead](docs/features.md#arm-translation).
- **Some Google services:** Play Billing / in-app purchases aren't supported; Maps through microG is untested. (Google accounts, Google Sign-In in apps, Play Games accounts, opt-in push notifications, fused location and Play license checks work through microG.)
- **Play Integrity and SafetyNet** aren't expected to pass.
- **DRM-protected video.**
- **X11 sessions.** Droiduin needs a Wayland desktop.
- **ARM64 Linux** and other non-x86_64 hosts: planned, not a priority yet.

Smaller gaps are listed with each feature in [docs/features.md](docs/features.md).

## Using Droiduin

The essentials:

```sh
droiduin install SomeApp.apk         # also split APKs and .apkm, .apks, .xapk bundles
droiduin run com.example.someapp     # or open it from your app menu
droiduin gamemode com.example.someapp # Steam Deck Game Mode (omit package for Hub)
droiduin list                        # installed apps
droiduin stop com.example.someapp    # end a running app, even one that hangs
droiduin uninstall com.example.someapp   # --keep-data keeps its data
droiduin doctor                      # check the installation; --fix repairs what it can
droiduin component list              # installed components and their active versions
droiduin component install <name> <archive.tar.zst>   # a component you downloaded yourself
droiduin component remove <name>     # remove one and the apps it installed
```

**Droiduin Hub**, in your app menu, does all of this without a terminal: install apps (double-click an `.apk` or bundle), launch and stop them, manage permissions, network access, windows and other settings, watch resources, and download extra components (the WebView engine, natural voices, microG, ARM translation).

`droiduin component install` is for components the Hub has no download of. It takes an archive you downloaded — a `.tar.zst` holding one version directory, every file checked against its `SHA256SUMS` list — and installs the APKs under its `apps/` as packages the component owns; `droiduin component remove` uninstalls exactly those again. A component can declare in its manifest that it takes over another package's services.

Your apps and their data live in `~/.droiduin`, and their menu entries in `~/.local/share`.

The full command and Hub reference, where Droiduin keeps things, and its logs: **[docs/usage.md](docs/usage.md)**.

## Reporting a problem

1. **Run `droiduin doctor`.** It checks your system, the installation and your apps, and says what to do about each problem. `droiduin doctor --fix` repairs what Droiduin can rebuild by itself and removes stale source-install binaries shadowing a system package; it never deletes app data.
2. **Turn on full logs** for the app: its page in the Hub, **Advanced**, **Full logs** (or run `droiduin run --log --verbose <package>`). They turn off by themselves after a day.
3. **Reproduce the problem** and [open an issue](https://github.com/allenguarnes/droiduin/issues/new/choose) (the **An app doesn't work** form asks for all of this) with the app's name and version, your Linux distribution and desktop, and the app's log, `~/.droiduin/log/<package>.log`. If it crashed in native code, also attach `~/.droiduin/log/<package>.crash.txt`.

Logs and crash reports never leave your computer unless you attach them yourself. Passwords, tokens and email names are blanked out of logs, but the crash report isn't filtered: read both before you share them. More in [Logs](docs/usage.md#logs).

What the sandbox does and doesn't isolate, and where secrets are kept: **[docs/security.md](docs/security.md)**. Found a security problem? Please report it privately: see [SECURITY.md](SECURITY.md).

## How it works

```mermaid
flowchart TB
    apk["Android app (.apk)"]

    install["<b>Install</b>, once per app<br/><i>translate Android bytecode to Java bytecode,<br/>unpack resources and native libraries,<br/>add to the app menu and file handlers</i>"]

    subgraph run["The app's Linux processes (usually one)"]
        direction TB
        app["The app's code"]
        fw["Droiduin's Android framework<br/><i>android.* APIs, in Java</i>"]
        jvm["OpenJDK runtime<br/><i>with a pre-built startup snapshot</i>"]
        natives["Droiduin runtime, in Rust<br/><i>graphics · windows · input · audio · media<br/>native-code loader · desktop services</i>"]
        app --> fw --> natives
        app -. runs on .-> jvm
        fw -. runs on .-> jvm
    end

    web["WebView helper<br/><i>Chromium, in its own process</i>"]
    speech["Speech helper<br/><i>text-to-speech for all apps,<br/>in its own process</i>"]
    hub["Droiduin Hub<br/><i>install and manage apps, settings,<br/>WebView engine, voice and microG downloads</i>"]
    broker["Droiduin system service<br/><i>calls between apps, accounts,<br/>started when needed</i>"]

    subgraph desktop["Your Linux desktop"]
        direction LR
        wl["Wayland<br/>compositor"]
        gpu["GPU<br/>(Vulkan / OpenGL)"]
        snd["PipeWire<br/>(audio)"]
        dbus["Notifications, media controls,<br/>location, screen reader, speech service"]
    end

    apk --> install --> run
    hub -. installs .-> install
    fw <-->|web pages| web
    fw <-->|speech| speech
    fw <-->|other apps| broker
    speech -.-> dbus
    natives --> wl & gpu & snd & dbus
```

1. **Install.** Droiduin's translator rewrites the app's Android bytecode into standard Java bytecode, once, and unpacks its resources and icons.
2. **Run.** The regular OpenJDK runtime loads the translated app and Droiduin's own `android.*` framework. A startup snapshot shared by all apps makes the first start quick; a snapshot of the app itself, built after its second run, makes later starts quicker.
3. **Draw, listen, play.** The framework hands drawing, sound and desktop work to Droiduin's runtime, written in Rust: Skia (the graphics engine of Android and Chrome) on your GPU, Wayland windows and input, PipeWire audio, your system's FFmpeg, and your desktop's services over D-Bus.
4. **Native code.** Droiduin's own loader runs apps' x86_64 C and C++ libraries directly, translating Android's C library calls to Linux's.
5. **Web pages** run in a real Chromium engine (CEF), in a sandboxed process of its own, so a crash there can't take the app down.
6. **Apps together.** Calls between apps (a share, a service, an account) go through a small Droiduin system service, started when needed, which plays Android's activity and account managers and checks what each app may do.

## Building from source

Building from source gets you the newest code. You need JDK 25, Rust, Android SDK build-tools 36.0.0, Python 3 and the development packages of the libraries Droiduin links; [docs/building.md](docs/building.md) has the full list. Then, from a clone of this repository:

```sh
./install.sh
```

It builds Droiduin, installs it into `~/.droiduin` and adds Droiduin Hub to your app menu. Add `~/.droiduin/bin` to your `PATH`. To update, `git pull` and run `./install.sh` again.

## Contributing

Contributions are welcome, and the easiest place to start is an app you want to run. [CONTRIBUTING.md](CONTRIBUTING.md) covers the code layout, conventions and how to test changes.

## AI disclosure

Droiduin is developed with substantial help from AI, under the maintainer's direction:

- **Implementation:** most of the code, tests and documentation are written by Anthropic's Claude, working in Claude Code.
- **Planning and review:** a coordinating Claude agent splits the work into tasks, reviews each change, and merges it only after the full test suite passes.

The maintainer decides what Droiduin does and how it behaves, makes the design decisions, and decides what goes into each release. Since 2026-11-23, commits written with AI carry a `Co-Authored-By` line that names the model.

## Credits

Created and maintained by [Allen Guarnes](https://github.com/allenguarnes).

Droiduin stands on the work of many people and projects. Their licenses and required notices are in [NOTICE](NOTICE) and, for the release packages, in their `THIRD-PARTY-NOTICES` file.

### Built into Droiduin

- **[Android Open Source Project](https://source.android.com):** the Android API Droiduin implements, the framework classes it ports, its system resources, its fonts (those its `fonts.xml` names: Roboto, Droid Sans Mono, the Noto fonts for serif, other scripts and emoji, and Cutive Mono, Coming Soon, Dancing Script, Carrois Gothic SC and Source Sans Pro), its hyphenation patterns (by the many authors of the TeX hyphenation patterns), and parts of the libraries AOSP carries: Apache HttpComponents' legacy HTTP client (The Apache Software Foundation), Bouncy Castle and the XmlPull API.
- **[OpenJDK](https://openjdk.org):** the Java runtime every app runs on; the release packages bundle [Eclipse Temurin](https://adoptium.net)'s build, from the Eclipse Adoptium project.
- **[Skia](https://skia.org)**, through [rust-skia](https://github.com/rust-skia/rust-skia): all drawing and text, with the libraries built into it: [HarfBuzz](https://harfbuzz.github.io), [ICU](https://icu.unicode.org), [libpng](http://www.libpng.org), [libjpeg-turbo](https://libjpeg-turbo.org), [libwebp](https://chromium.googlesource.com/webm/libwebp), [zlib](https://zlib.net), [Expat](https://libexpat.github.io), [Wuffs](https://github.com/google/wuffs) and [Vulkan Memory Allocator](https://github.com/GPUOpen-LibrariesAndSDKs/VulkanMemoryAllocator).
- **[Unicode CLDR](https://cldr.unicode.org)** and ICU's data: locale data (list and relative-time patterns, number symbols, index characters) and time zone data.
- **[SQLite](https://sqlite.org)** (public domain), through [libsqlite3-sys](https://github.com/rusqlite/rusqlite): Android's database API.
- **[hayro](https://github.com/LaurenzV/hayro)** (Apache-2.0/MIT): PDF page rendering (Android's PdfRenderer).
- **[GPUI](https://www.gpui.rs)**, [gpui-component](https://github.com/longbridge/gpui-component) and the [Lucide](https://lucide.dev) icons: Droiduin Hub's interface.
- **[Smithay Client Toolkit](https://github.com/Smithay/client-toolkit)** and [wayland-rs](https://github.com/Smithay/wayland-rs): windows and input on Wayland.
- **[xkbcommon-rs](https://github.com/rust-x-bindings/xkbcommon-rs):** keyboard handling, through the system's xkbcommon.
- **[Material Color Utilities](https://github.com/material-foundation/material-color-utilities)** (Apache-2.0): the dynamic color palettes, ported.
- **[misaki](https://github.com/hexgrad/misaki)** by hexgrad (Apache-2.0): English phoneme conventions and rules for the natural voices, ported.
- **[Chromium Embedded Framework](https://bitbucket.org/chromiumembedded/cef)**'s C API headers, from which Droiduin's `WebView` bindings are generated.
- **[Outfit](https://github.com/Outfitio/Outfit-Fonts)** by Rodrigo Fuenzalida and the Outfit Project Authors: the typeface of the Droiduin logo.
- The many Rust crates listed in `Cargo.lock`, and every project named in [NOTICE](NOTICE).

### Everything else

Droiduin also downloads Chromium (CEF), microG, the Kokoro voices with ONNX Runtime, and Berberis for ARM translation on request; loads FFmpeg, PipeWire, Mesa and other libraries from your system; and is built and tested with Rust, the Android SDK, cage and more. **[docs/credits.md](docs/credits.md)** has the complete list.

## Support

If Droiduin has earned a spot on your desktop, you can back its development on [GitHub Sponsors](https://github.com/sponsors/allenguarnes) or [Buy Me a Coffee](https://buymeacoffee.com/allenguarnes). Trying apps and reporting what breaks helps just as much.

## License

Droiduin is licensed under the [Apache License 2.0](LICENSE). It includes code derived from the Android Open Source Project and other permissively licensed projects; see [NOTICE](NOTICE).

The Droiduin logo's mascot is modified from the Android robot. The Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the [Creative Commons 3.0 Attribution License](https://creativecommons.org/licenses/by/3.0/).

Android, Google Play, YouTube and Google Maps are trademarks of Google LLC. Droiduin is not affiliated with or endorsed by Google. Other names of products, apps and companies mentioned here are trademarks of their respective owners; they are named only to describe compatibility, and their owners do not endorse Droiduin.
