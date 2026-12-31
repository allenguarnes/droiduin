# Testing reference

Details behind [Testing in CONTRIBUTING.md](../CONTRIBUTING.md#testing): how the gate runs, what each end-to-end test covers, ARM translation, and the visual-fidelity harness.

## The gate

`sh tests/gate.sh [--corpus] [-j N]` runs lints, all tests and the framework build.

- **One build.** The gate builds everything once. End-to-end scripts build with `sh tests/build.sh <cargo args>`, which does nothing during a gate run, never with `cargo build` directly. A `binaries` step fails the gate if a binary changed mid-run.
- **Parallel scripts.** The end-to-end scripts run several at a time: by default a quarter of the CPU threads, fewer when memory is short (about 1 GiB per script, keeping 2 GiB free), at most 8. `-j N` or `DROIDUIN_GATE_JOBS` overrides that. A step also waits to start while less than 3 GiB is available.
- **Isolation.** Each script gets its own `XDG_DATA_HOME` and `XDG_RUNTIME_DIR`. The gate sets `DROIDUIN_KEYRING=file` for every step.
- **Test APKs** are built once per run.
- **Logs** and per-step times are in `target/gate/`.
- **New end-to-end scripts** write their files under their own `target/framework-tests/<script>/` and treat shared build outputs (`target/framework`, `target/debug`) as read-only.

## End-to-end tests by area

Most scripts are in `tests/framework/` and run in the gate; the opt-in ones are listed after them. Apps run sandboxed here too: a path an app reads or writes outside the prefix must be named on the command line (`-J-D…` options are bound read-write) or live outside your home, `/etc`, `/var`, `/opt` and `/sys`, of which apps see only what they use (`crates/droiduin/src/sandbox/exposed.rs`).

### Sandbox and networking

| Script | Checks | Notes |
|---|---|---|
| `sandbox.sh` | the sandbox itself | |
| `pipewire-access.sh` | the restricted PipeWire connections | a private PipeWire and WirePlumber; skipped without `pipewire`, `wireplumber`, `pw-cli` and `pw-metadata` |
| `netescape.sh` | the network limits | test servers on host loopback must register as an app's through `tests/framework/app-server.sh` |
| `netrules.sh` | the Networking page's settings applied to a running app: IP block rules over TCP and unconnected UDP, the network access switch | `tests/apks/netrules` |
| `vpn.sh` | VPN apps | `tests/apks/vpn`: a VPN that answers its own packets, and clients that probe their network. Skipped without `/dev/net/tun` or unprivileged user namespaces |
| `dns.sh` | the DNS resolver: custom servers, blocked domains, Private DNS automatic and strict | `tests/apks/dns`, a probe that looks names up, against `tests/framework/dns-server.py`: plain and DNS-over-TLS test servers on loopback, with a per-run test CA trusted through `SSL_CERT_FILE`. Skipped without `openssl` |
| `netlog.sh` | the network activity log: nothing recorded while off; connections named from lookups; rule-blocked connections and blocked lookups recorded; deleted when turned off | the netrules probe looking up a name of a test DNS server |
| `proxy.sh` | the proxies | `tests/apks/proxy`, a probe of Android's proxy APIs, `HttpURLConnection` and raw sockets, against `tests/framework/proxy-server.py` (a SOCKS5 server and an HTTP proxy on loopback that play the destinations). With `/dev/net/tun`, also a VPN app's own connection and a covered app's tunnel |

### Apps, packages and system services

| Script | Checks | Notes |
|---|---|---|
| `gamepad.sh` | game controllers: what apps see of a pad, its buttons and axes, the D-pad and A fallbacks for focus and clicks, hotplug | fake controllers fed through `DROIDUIN_TEST_GAMEPADS` (never uinput) to `tests/apks/gamepad` |
| `keytap.sh` | key mapping: bound keys and a controller button as fingers (multi-touch, no key repeat), the editor in the app's window (taps), hints, the window locked to the layout's ratio, live changes from the menu and the settings file | keys from wl-inject and a fake controller to `tests/apks/keytap`, which logs every touch and key |
| `keystick.sh` | key mapping's joystick and mouse-look: the joystick's finger by keys (eight directions, a tap beside it) and by a controller's stick (at rest for the app), the D-pad hat as keys, two joysticks as two fingers and an inverted stick, the look turned by a controller stick (from the anchor, starting over out of reach, lifted at rest, its speed), the editor's joysticks (a second one, its controller stick and Invert Y), mouse-look and mouse-button binding, Rotate off under the lock; in a headless KWin (skipped without `kwin_wayland`), mouse-look's pointer lock, drag from the anchor, starting over out of reach and after a pause, button and key taps beside it, a mouse button's macro, the release of a button held when it started, and its three ends | keys from wl-inject and a fake controller to `tests/apks/keytap`; relative mouse motion from `kwin-input` |
| `keygesture.sh` | key mapping's gestures: a swipe from A to B in its time (once per press, beside a held tap), the pinch's two symmetric fingers by its keys and by Ctrl+wheel (the plain wheel still the app's), a macro's steps in order with its waits (once per press, a press meanwhile ignored), the editor's swipe, pinch and macro recording (with Undo), and hints for every kind of control (pixel checks) | keys, wheel and pointer from wl-inject to `tests/apks/keytap`, which logs every touch with its time |
| `gamepad-tester.sh` | the Gamepad Tester with a fake controller | `tests/apks/gamepad-tester`: devices, a live drawing of the pad, an event log and a navigation test of the framework's fallbacks. It uses only public APIs, so the same APK on a phone shows what a phone gets |
| `documents.sh` | the document picker | |
| `picker.sh` | picture and video picks (`ACTION_PICK`): the desktop's file chooser, the app chosen to pick (and the chooser when it is not installed), and another app's picker by name with its result's URI grant | `tests/apks/picker-a` (asks), `tests/apks/picker-b` (a gallery) |
| `media.sh` | the media store | |
| `packages.sh` | package archives, split APKs and bundles, PackageInstaller sessions, APK install intents and self-updates, package visibility, uninstall confirmation | |
| `overlay.sh` | service redirects through a component: `droiduin component install` and `component remove`, a `droiduin.overlay` meta-data taking the target's services, the component signature rule | `tests/apks/overlay-provider` (the component), `tests/apks/overlay-target` (the overlaid app), `tests/apks/overlay-client` (binds the redirected services) |
| `play-integrity.sh` | a Play Integrity component answering its client's binds end to end, standalone and beside an installed microG | `tests/apks/integrity` (the client). Skipped without `DROIDUIN_INTEGRITY_ARCHIVE`; the microG phase additionally needs `DROIDUIN_INTEGRITY_ARCHIVE_MICROG` and microG's release APKs. The two archives are built by the separate `droiduin-integrity` repository's `package.sh` |
| `microg.sh` | microG's reserved package names and Google-signature rule | a stand-in GmsCore (`tests/apks/gms`) |
| `accounts.sh` | the account manager in `droiduin-system` (`crates/system/src/broker/am/accounts/`: store, keyring, authenticator calls between apps) and `droiduin accounts` | an authenticator app and a client (`tests/apks/accounts-auth`, `tests/apks/accounts-client`) |
| `autofill.sh` | Android's autofill: choosing the service through Droiduin's dialog, filling, the provider's unlock activity, saving | a fixture password manager and login form (`tests/apks/autofill-provider`, `tests/apks/autofill-login`). The session host and pickers are in `framework/src/droiduin/autofill/` |
| `credentials.sh` | Credential Manager: enabling the provider through Droiduin's dialog, passwords and passkeys picked in Droiduin's selector, the caller's verified signing certificate, the provider's unlock, a locked vault shaped as Bitwarden's asked as ChatGPT asks (a prepared request and its queries; a trampoline activity, a master password prompt, a failing passkey, the vault's window closed, the provider's process gone), creating a passkey, cancelling, clearing, a disabled provider | a fixture provider and app (`tests/apks/credential-provider`, `tests/apks/credential-client`). Provider host and request: `framework/src/droiduin/credentials/`; selector: `crates/droiduin/src/credential_selector.rs` |
| `ipc.sh` | Binder calls between two apps through `droiduin-system`; cross-app services, broadcasts, providers, URI grants, PendingIntents and activity results | `tests/apks/ipc-a`, `tests/apks/ipc-b`, and `tests/apks/ipc-c`, a component-only app the broker starts in the background |
| `explore.sh` | the [UI explorer](../CONTRIBUTING.md#finding-gaps-across-many-apps) itself | |

### Opt-in tests

These don't run in the gate, or skip there unless you supply what they need.

- **`tests/framework/microg-run.sh`** runs real microG. It skips without microG's pinned APKs in `target/microg-dl` or `DROIDUIN_MICROG_APKS`; `--fetch` downloads them. It checks:
  - microG's Self-Check;
  - a client of Google's binder protocol (`tests/apks/gmsclient`);
  - Play licensing through microG's Companion (`tests/apks/lvlclient`);
  - sign-in through microG's authenticator (`tests/apks/signin`);
  - the Google device check switch (`droiduin microg device-check`: microG's settings, and its check-in attempt once on);
  - push notifications (`droiduin microg push`, `tests/apks/pushclient`: registration and push delivery waking a closed app).

  Google's endpoints are played by `tests/framework/google-fake.py`, a local stand-in for Google's auth and licensing endpoints. Google's host names point at it inside the test only, with a per-run test CA. There is no other network: everything after the download runs in a new network namespace with only a loopback and a dummy link (a default route that drops everything, so apps see a network), with the host resolver's sockets hidden. The script checks this before starting anything. Run real microG only that way: it checks in with Google on its own.
- **`tests/compat/mihon.sh`** runs Mihon against a local extension store.
- **`tests/compat/reddit.sh`** checks that Reddit reaches its welcome screen. `REDDIT_APKS` names a folder with Reddit's `base.apk` and splits.
- **`tests/compat/arm64-apps.sh`** runs pinned ARM-only F-Droid apps through a built [ARM translation](#arm-translation) component.
- **The Hub's tests** run it in a headless cage: `tests/hub/smoke.sh`, `launch.sh`, `stop.sh`, `pages.sh`, `monitor.sh`, `open-by-default.sh`, `install-prompt.sh`, `keyedit.sh` (the app page's Edit key mapping button starts the app and opens its editor).
- **`tests/fidelity/run.sh`**: see [Visual fidelity](#visual-fidelity).

## ARM translation

ARM translation is on by default. The Hub's Advanced page turns it off (`arm_translation = "off"` under `[droiduin]` in `settings.toml`). `DROIDUIN_ARM64_BRIDGE` overrides the setting (`0` for off, anything else for on). It does nothing until its component is installed. User-facing build steps and requirements are in [docs/building.md](building.md#arm-translation).

**Building the component by hand.** `sh bridge/build.sh && sh bridge/package.sh` builds it under `target/bridge/`, in about 2 minutes. Besides the programs `install.sh --with-arm-translation` needs, it fetches the AOSP NDK API headers and Vulkan's `vk.xml`, pinned by content hash. The pinned Go toolchain (from go.dev) is used by `bridge/tools/vulkan.sh` to generate the Vulkan proxy.

**Sources.** Digitalis' source and its guest prebuilts come from Digitalis first, then from the mirrors on the fork `allenguarnes/platform_frameworks_libs_binary_translation` (the same commit; a byte-identical release asset), whichever gives the pinned content (`bridge/tools/fetch.sh`).

- `sh bridge/tests/fetch.sh` tests the fallback offline.
- `DROIDUIN_BRIDGE_TEST_UPSTREAM` replaces Digitalis' address to try it for real.

**The user's build path.** `droiduin component build arm64-bridge` (`crates/droiduin/src/arm64_bridge/build.rs`) is what the Hub's **Build ARM translation** and `./install.sh --with-arm-translation` run. It checks for the programs it needs, builds from the prefix's copy of `bridge/` (`setup` installs it to `system/bridge/`) in `<prefix>/cache/arm64-bridge-build/`, and installs the archive through `prefix::arm64_bridge`, which unpacks and checks it the way `crates/prefix/src/components.rs` does for every component archive, the same check as the Hub's **Install from file…** and `droiduin component install`. `DROIDUIN_ARM_BUILD_STANDIN` runs a script in place of the build (for tests).

**The download path.** A release build's Hub carries the SHA-256, size and name of the archive `packaging/build.sh` made (`DROIDUIN_ARM_COMPONENT`, read at compile time) and downloads it from the same release; a Hub built with plain `cargo build` has no download. `DROIDUIN_ARM_COMPONENT_DOWNLOAD=<file>` names a file with one `<sha256> <size> <url>` line that stands in for it (`tests/hub/smoke.sh`).

**Tests.**

- `tests/framework/arm64-bridge.sh` runs an arm64-only test app (`tests/apks/arm64`) through the built component, and an app with code for both ABIs (`tests/apks/hybrid`: x86_64 libraries natively, the arm64-only one translated). Without the component built it only checks the bridge's scripts, which is what the gate does.
- `bridge/tests/ndktest/` runs plain arm64 NDK programs under the bridge's own runner (needs `bwrap`).
- `bridge/tests/insn/` builds Berberis' arm64 instruction suites as static musl programs and runs them in every translation mode against `qemu-aarch64-static` (needs it installed).

Which libraries an install takes is decided in `crates/droiduin/src/native_libs.rs` (`plan`).

## Visual fidelity

Apps should look exactly as on an Android phone of the same size and density. `tests/fidelity/run.sh` runs apps on a reference Android 15 emulator and on Droiduin at the same size and density, and compares what they show. It is opt-in, not part of the gate.

```sh
sh tests/fidelity/emulator.sh start 540x960@200      # optional: run.sh starts each case's emulator itself
sh tests/fidelity/run.sh widgets                     # one app (a tests/apks name, <group>/<package>, user/<package> or an .apk)
sh tests/fidelity/run.sh --case 540x960@200 calc     # one size case
sh tests/fidelity/run.sh --side droiduin widgets     # after a framework change: Droiduin's side only, reusing the reference
sh tests/fidelity/run.sh --renderer vulkan widgets   # Droiduin on a GPU renderer (vulkan or gl) instead of raster
sh tests/fidelity/run.sh all                         # the corpus (about an hour)
sh tests/fidelity/emulator.sh stop 540x960@200
```

### The reference emulator

- **Its own SDK.** `emulator.sh` installs its own Android SDK and AVDs under `target/fidelity/`, and never touches `~/Android/Sdk` or other AVDs. The SDK has the emulator, platform-tools and the Android 15 AOSP `default` x86_64 image, so the reference has stock AOSP framework values and no Google or Pixel overlays. It takes about 2 GB, with `sdkmanager` from `~/Android/Sdk/cmdline-tools` or `PATH`. It needs KVM.
- **Offline.** The emulator runs headless (`-no-window`, SwiftShader), in airplane mode. Droiduin's side runs offline too, in a network namespace of its own.
- **One AVD per size case.** The cases are 540x960 at 200 dpi and 720x1280 at 320 dpi. Each has its own AVD whose display has that size and density: zygote preloads the framework's drawables at the device density, and preloaded drawables used on a display of another density round differently (button insets and padding came out a pixel or two off). `run.sh` runs one case at a time, starting that case's emulator and stopping it afterwards.
- **First boot.** The first boot of each AVD sets it up (no animations, font scale 1, light mode, no lock screen, the same Material You seed as Droiduin's test prefix) and saves a snapshot that later boots load read-only.
- **Overlay display.** Apps run on an overlay display of the case's size and density, which has no status or navigation bar: the app's window is the whole display, as a Droiduin window is. The r36 overlay below also carries Droiduin's device overlay (`framework/res/overlay/`), so apps that read the bar heights by name get zero on both sides.
- **Clean state.** Every run starts the app with no data on both sides: `pm clear` on the emulator and `droiduin clear-data`, plus empty shared storage (both keep what apps wrote there).
- **Special access.** The emulator gives each app the special access Droiduin gives every app that asks (all-files access, exact alarms, full-screen notifications, overlays, system settings, no battery optimization), so it doesn't open those prompts where Droiduin doesn't.
- **Capture.** Screenshots come from `screencap -d` with the overlay display's SurfaceFlinger id, the view tree from `dumpsys activity top`, and the accessibility nodes (Compose included) from `uiautomator dump`.
- **Signing.** Test APKs are signed for the emulator with a key under `target/fidelity/`.

### The r36 overlay

Every API 35 emulator image's framework resources are AOSP `android-15.0.0_r1`; Droiduin's are `android-15.0.0_r36`, as on current phones. In between, these changed:

- the DeviceDefault themes moved to Material 3 surface colors (`colorSurface`, `colorBackground`, accents, text colors, the `materialColor*` attributes and the `system_*` color defaults);
- the tooltip style;
- a few layouts (time picker text input, `list_menu_item_icon`, `list_content_simple`).

So that the reference shows what a current phone shows, `emulator.sh` installs a runtime resource overlay with r36's values on the emulator, enabled under the Material You palette and kept in the snapshot.

`tests/fidelity/overlay/build.sh` generates it. `gen.py` diffs AOSP `core/res` at both tags and takes r36's definition of every changed resource except strings, in all its configurations, linked against the emulator's own `framework-res.apk`. It is signed with AOSP's public platform test key, which the test-keys image trusts.

An overlay can only override what the image has:

- r36's new resources aren't added (r1's code doesn't read them);
- resources that r36's values refer to and r1 lacks become the overlay's own;
- a file that needs code r1 doesn't have stays r1's (for example, a view class no r1 layout uses, such as r36's notification close button).

`target/fidelity/overlay/report.txt` lists what it carries and what it can't. When the overlay's sources change, the next `emulator.sh start` rebuilds it and re-saves that case's snapshot.

### Droiduin's side

- **Where it runs.** The app runs in `tools/wl-inject`'s headless cage at the same size, with `DROIDUIN_DENSITY_FACTOR` set to dpi/160 (Droiduin snaps every density to the nearest `DisplayMetrics.DENSITY_*` bucket, as phones ship, so a case gets exactly its dpi only when that dpi is a bucket), in a test prefix under `target/fidelity/`. The prefix has a private D-Bus and runtime dir, microG when the input has it, and the WebView component linked from `target/cef-cache` or `DROIDUIN_FIDELITY_CEF` when there is one (Android's apps get a working WebView).
- **Dumps.** The app gets `-Ddroiduin.ui_dump=<dir>`: it writes the same two dumps on request (`droiduin.explore.UiDump`), and wl-inject's `run` step asks for them.
- **Renderer.** By default cage renders with pixman, which takes no dmabufs, so Droiduin presents with its raster renderer. `--renderer vulkan` or `--renderer gl` runs cage on its GLES renderer instead, which takes dmabufs, and sets `DROIDUIN_RENDERER`, so Droiduin presents with that GPU renderer. The run fails if it fell back to another one. Those reports go to `target/fidelity/report-<renderer>/`; with `--side droiduin`, the Android snapshots come from `target/fidelity/report/`.
- **Not cage's Vulkan renderer:** it blends translucent surfaces in linear light, so the shadows around popups and dialogs would look lighter than SurfaceFlinger shows them.

### Steps

By default each app is captured once, 3 s after launch. `tests/fidelity/steps/<app>.steps` can launch another activity, and tap, swipe, type and capture more. `tap-id` and `tap-text` find the view in a fresh dump on each side, so they work at every size. `run.sh --help` lists the steps. `widgets` (`tests/apks/widgets`) is a kitchen sink of the standard widgets, one page per step file.

### Reports

Reports go to `target/fidelity/report/`. Per app and case:

- the screenshots side by side, with a difference image;
- every view whose bounds differ by more than 1 px (matched by class, id and position in the tree);
- views and accessibility nodes only one side has;
- SSIM and the share of differing pixels (after a small blur, so text anti-aliasing doesn't count).

`index.html` lists every snapshot with its score. `gaps.tsv` aggregates, by view class, the differences no child, earlier sibling or parent explains (the views that measured differently), most widespread first.

### Real apps

Real apps come from `target/fidelity-input/`, or the directory `DROIDUIN_FIDELITY_INPUT` names:

- `<group>/<package>_<version>.apk` for any group, e.g. `compat/`, or APKs downloaded from F-Droid's official repo into `fdroid/`;
- `user/<package>/base.apk` and its splits.

Copies of your own apps there stay in the test prefixes. Never sign in to them.
