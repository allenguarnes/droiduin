# Credits

Droiduin is created and maintained by [Allen Guarnes](https://github.com/allenguarnes). It stands on the work of many people and projects, listed here by how Droiduin uses them. Their licenses and required notices are in [NOTICE](../NOTICE) and, for everything the release packages contain, in the packages' `THIRD-PARTY-NOTICES` file (written by [`packaging/third-party.sh`](../packaging/third-party.sh)). The logo's mascot is modified from the Android robot, used under CC BY 3.0 (see the README's [License](../README.md#license) section).

- [Built into Droiduin](#built-into-droiduin)
- [Downloaded on request, not bundled](#downloaded-on-request-not-bundled)
- [Loaded from your system](#loaded-from-your-system)
- [Building and testing](#building-and-testing)
- [Reference and related work](#reference-and-related-work)

## Built into Droiduin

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
- The many Rust crates listed in `Cargo.lock`, and every project named in [NOTICE](../NOTICE).

## Downloaded on request, not bundled

- **[Chromium Embedded Framework](https://bitbucket.org/chromiumembedded/cef)** and **[Chromium](https://www.chromium.org)**: the engine behind `WebView`. Droiduin Hub downloads the official CEF build and keeps its license and credits beside it.
- **[microG](https://microg.org)** by the microG Project Team (Apache-2.0): Google Play services for apps that need them; its APKs bundle Cronet (BSD-3-Clause), MapLibre Native (BSD-2-Clause), Conscrypt and OpenCV (Apache-2.0).
- **[Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M)** by hexgrad (Apache-2.0, in the [ONNX export](https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX) by onnx-community), run through **[ONNX Runtime](https://onnxruntime.ai)** by Microsoft (MIT) and [ort](https://github.com/pykeio/ort), with pronunciations from **[the CMU Pronouncing Dictionary](https://github.com/cmusphinx/cmudict)** (BSD-2-Clause): the natural text-to-speech voices.
- **[Berberis](https://android.googlesource.com/platform/frameworks/libs/binary_translation/)**, Android's binary translator (Apache-2.0), as maintained by the [Digitalis](https://github.com/DigitalisX64) project, with that project's builds of Android's ARM system libraries, [LLVM](https://llvm.org)'s libc++ and [{fmt}](https://fmt.dev), and type descriptions generated from the [Khronos Vulkan registry](https://github.com/KhronosGroup/Vulkan-Headers) (Apache-2.0 or MIT): the experimental ARM translation component, downloaded by the Hub in release packages or built from source.

## Loaded from your system

- **[FFmpeg](https://ffmpeg.org):** audio and video decoding, encoding and muxing.
- **[Fraunhofer FDK AAC](https://github.com/mstorsjo/fdk-aac)** (Android's own AAC decoder): xHE-AAC audio.
- **[PipeWire](https://pipewire.org):** audio output and input; the PulseAudio client library (libpulse) for sound in apps' web pages.
- **[Wayland](https://wayland.freedesktop.org)**, your graphics drivers ([Mesa](https://mesa3d.org) or your GPU vendor's) through EGL, OpenGL and the [Vulkan loader](https://github.com/KhronosGroup/Vulkan-Loader), **[fontconfig](https://www.freedesktop.org/wiki/Software/fontconfig/)** and **[FreeType](https://freetype.org)**.
- **[xkbcommon](https://xkbcommon.org/)** and [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config)'s layout list: the desktop keyboard's layouts as the input method's languages.
- Your desktop's services: [xdg-desktop-portal](https://flatpak.github.io/xdg-desktop-portal/), [speech-dispatcher](https://freebsoft.org/speechd), [GeoClue](https://gitlab.freedesktop.org/geoclue/geoclue), your Secret Service keyring and [systemd](https://systemd.io)'s user services.

## Building and testing

- **[Rust](https://www.rust-lang.org)** and Cargo; a JDK's `javac`; [Python](https://www.python.org).
- The **[Android SDK](https://developer.android.com/tools)**'s build-tools (`aapt2`, `d8`, `dexdump`), and its emulator with an AOSP system image as the reference for the look-alike tests.
- **[cage](https://github.com/cage-kiosk/cage)** and [wlroots](https://gitlab.freedesktop.org/wlroots/wlroots), [Weston](https://gitlab.freedesktop.org/wayland/weston) and [KWin](https://invent.kde.org/plasma/kwin): headless compositors for end-to-end tests.
- [bindgen](https://github.com/rust-lang/rust-bindgen) and [Clang](https://clang.llvm.org) (the CEF bindings and the ARM translation build), [GoogleTest](https://github.com/google/googletest) and [QEMU](https://www.qemu.org) (its instruction tests), and [cargo-deny](https://github.com/EmbarkStudios/cargo-deny) (license checks).
- **[F-Droid](https://f-droid.org)** and the developers of the open-source apps the compatibility tests run, such as [OpenCalc](https://github.com/Darkempire78/OpenCalc), [LibreSudoku](https://github.com/kaajjo/LibreSudoku) and [Rank My Favs](https://github.com/dessalines/rank-my-favs); the full list is [`tests/compat/apps.tsv`](../tests/compat/apps.tsv).

## Reference and related work

- **[Enjarify](https://github.com/google/enjarify)** (Google): a design reference for the dex translator's type inference. No code is used.
- **[Android Translation Layer](https://gitlab.com/android_translation_layer/android_translation_layer)**, a related project that also runs Android apps on Linux without an Android system. Droiduin uses none of its code.
- **[Waydroid](https://waydro.id)** and **[Anbox](https://anbox.io)**, which run a full Android system in a container, and Android Studio's and [Genymotion](https://www.genymotion.com)'s emulators, compared in the README's [How it compares](../README.md#how-it-compares).
