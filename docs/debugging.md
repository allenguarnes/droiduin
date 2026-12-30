# Debugging reference

For developers: how app logs work inside, the environment variables Droiduin reads, and the debug properties apps accept. Setup and workflow are in [CONTRIBUTING.md](../CONTRIBUTING.md); what users see of logs is in [docs/usage.md](usage.md#logs).

## Logs

A plain `droiduin run` writes the app's log to stderr in logcat style (`I/Tag: message`), Java exceptions included.

**Log files.** Apps started from the app menu or the Hub run with `run --log`. The output then goes through a writer process to `~/.droiduin/log/<package>.log` (`app_log.rs`).

- The directory is 0700, the files 0600.
- Earlier runs are kept as `.log.1` and `.log.2`, none older than 7 days (`prefix::logs`).
- Uninstall and clear data delete the app's logs. `droiduin setup` filters and redacts logs an older version wrote.
- How the last run ended goes in `data/data/<package>/.droiduin_exit` (`prefix::last_exit`): `status <n>`, a crash's `reason <text>` from the log, and `log none` when the run kept no log file (a plain `run`, or a log that couldn't be opened). The log file is then an earlier run's, so the Hub's crash card offers no log for that run.

**Redaction** (`redact.rs`). Every line is redacted before it is written: authorization and cookie headers; bearer, Google and JSON web tokens; fields named like `password`, `token`, `SID` or `secret`; and the name part of email addresses.

**What a log file keeps by default:**

- warnings and errors (`W/`, `E/`, `F/`, and unprefixed lines);
- `I/droiduin:` lines;
- the first-frame line the Hub waits for.

The other lines go through an in-memory ring of the last 400. The ring is written as crash context when the app crashes, stops responding or ends abnormally.

**Full logs** keep every line and turn on Droiduin's own diagnostic lines: window, cursor and input events, frame and media statistics, timings, and the WebView helper's `I/WebView: view <n>:` lines. Ways to turn them on:

- `run --verbose`, or `DROIDUIN_VERBOSE=1`;
- the Hub's Full logs switches, which turn themselves off after 24 hours. They are stored as `droiduin.full_logs_until` in the settings store (all apps) and an app's `full_logs_until` in `permissions.toml`; `run` reads both.

With full logs off, Droiduin prints its warnings and errors and one-time notes such as the renderer and startup time. `Log.isLoggable` reports Android's default level, `INFO` (`DEBUG` with full logs on), so libraries' debug output stays out.

## Environment variables

| Variable | Effect |
|---|---|
| `DROIDUIN_ROOT` | prefix directory (default `~/.droiduin`) |
| `DROIDUIN_JAVA_HOME` | the Java runtime apps run on, over a package's bundled one (`/usr/lib/droiduin/jre`), `JAVA_HOME` and `java` on `PATH` |
| `DROIDUIN_VERBOSE=1` | full logs: Droiduin's own diagnostic lines, and every line in `run --log` files (what `run --verbose` sets for the app, the framework and the WebView helper). End-to-end tests that check those lines export it |
| `DROIDUIN_HOST=none` | ignore the host desktop's settings (theme, fonts, accent), and reach no desktop notifications, media controls or location unless the variables below name a bus |
| `DROIDUIN_NOTIFICATIONS_BUS`, `DROIDUIN_MPRIS_BUS`, `DROIDUIN_GEOCLUE_BUS` = `<address>` | the bus for notifications, media controls (MPRIS) and location (GeoClue) instead of the desktop's (tests: a private bus with a fake service) |
| `DROIDUIN_AUDIO=null` | silent audio sink |
| `DROIDUIN_VIDEO_DECODE=software` | no hardware video decoding: no hardware decoder is listed to apps or opened (any other value changes nothing). Without it, the diagnostic lines of a hardware decoder say once per decoder which API decodes (`MediaCodec: h264 decodes with vaapi`) and where its frames go (to the compositor, to the renderer for a `TextureView`, or to the app's GLES for a `SurfaceTexture` it samples), that it starts in software while the GPU's decoder opens or, where the last one was slow to set up, is set up (the GPU decodes the same video in the background and takes over once it has caught up), or why it decodes in software |
| `DROIDUIN_KEYRING=file\|tpm` | `file`: account secrets in the prefix's 0600 file (`data/system_ce/0/accounts.secrets`, outside every app's view) and no key for apps' Android Keystores (written unencrypted; an encrypted one can't be read), never the desktop's Secret Service or TPM. `tpm`: prefer sealing new Android Keystore keys to `/dev/tpmrm0` (`data/system/keystore-tpm/<pkg>.tpm`) instead of the desktop's Secret Service (existing Secret Service Keystores keep using the keyring) |
| `DROIDUIN_KEYRING_BUS=<address>` | the bus to look for a Secret Service on instead of the session bus (tests: a private bus with a fake one) |
| `DROIDUIN_AUTH_BUS=<address>` | the bus to look for Polkit and `fprintd` on instead of the system bus for `KeyguardManager` and `BiometricPrompt` (tests: a private bus with fake services) |
| `DROIDUIN_RENDERER=vulkan\|gl\|raster` | force a renderer |
| `DROIDUIN_DENSITY_FACTOR=<number>` | the display size factor (density), over the app's own and the Hub's **Display size**: `1.25` makes everything in apps a quarter bigger. Values that are not a number above 0 are ignored |
| `DROIDUIN_RENDER_SCALE=<number>` | the render resolution, over the app's own and the Hub's **Render resolution**: `2` makes apps draw twice the window's pixels each way, scaled down to the window by the compositor. Held to 1 to 2; values that are not a number are ignored. No effect on a compositor without `wp_viewporter` (the log says so once) |
| `DROIDUIN_TRANSLATE_STRICT=1` | a method or class the translator can't handle fails the translation, instead of throwing `VerifyError` when used (see [Testing](../CONTRIBUTING.md#testing)) |
| `VK_LOADER_DRIVERS_SELECT`, `__EGL_VENDOR_LIBRARY_FILENAMES` | droiduin and the Hub set them at start to the drivers of the GPUs present (`crates/gpu-driver`), unless you already steer driver choice (any of these, `VK_ICD_FILENAMES`, `VK_DRIVER_FILES`, `VK_LOADER_DRIVERS_DISABLE`, `__EGL_VENDOR_LIBRARY_DIRS`, PRIME offload such as `DRI_PRIME` or `__NV_PRIME_RENDER_OFFLOAD`): then they leave the loaders alone |
| `__EGL_EXTERNAL_PLATFORM_CONFIG_FILENAMES` | on an NVIDIA GPU where both egl-wayland2 and egl-wayland are installed, droiduin sets it at an app's start to every EGL external platform manifest (`/etc/egl/egl_external_platform.d`, `/usr/share/egl/egl_external_platform.d`) but egl-wayland2's, so NVIDIA's EGL presents through egl-wayland (`crates/gpu-driver/src/wayland_platform.rs`): egl-wayland2 (1.0.2) reports a window surface asked for `EGL_GL_COLORSPACE_SRGB_KHR` as sRGB but leaves it unencoded, so games in linear color space (Unity's) look dark. With egl-wayland2 alone the app's log has `W/droiduin: NVIDIA's EGL has egl-wayland2 only, …`: install egl-wayland. Setting it or `__EGL_EXTERNAL_PLATFORM_CONFIG_DIRS` yourself leaves the choice to you |
| `DROIDUIN_FRAMESTATS=<file>` | write per-frame render timings to a file (the window renderer's frames; for a game's own, see the next one) |
| `DROIDUIN_FRAME_STATS=1` | print frame rate, frame times and hitches of each surface an app draws with OpenGL ES, about once a second (see [Frame statistics](#frame-statistics)); any value but empty and `0` turns it on |
| `DROIDUIN_CAPTION=always\|off` | force Droiduin's title bar on or off, over the Hub's title bar setting (`tools/wl-inject` starts apps with `off` unless set, so click coordinates don't include the bar); `off` also hides the Hub's own title bar, which it draws where the desktop leaves decorations to apps (GNOME) |
| `DROIDUIN_CAMERA_PERF=1` | print the camera pipeline's per-stage timings and frame rates every 2 s |
| `DROIDUIN_NO_USERNS=1` | run apps unsandboxed, as with Full access on a system without unprivileged user namespaces (tests; such a system starts only apps with Full access) |
| `DROIDUIN_MEMORY_LIMIT=<MiB\|none>` | override the per-app systemd scope memory cap (`0` or `none` disables it; default is 75% `MemoryHigh` / 85% `MemoryMax` of host RAM) |
| `DROIDUIN_TASKS_LIMIT=<n\|none>` | override the per-app systemd scope `TasksMax` cap (`0` or `none` disables it; default 4096) |
| `DROIDUIN_SYSTEMD_BUS=<address>` | the bus to talk to `org.freedesktop.systemd1` on instead of the session bus (tests: a private bus with a fake systemd manager) |
| `DROIDUIN_PORTAL_BUS=<address>` | the bus of the desktop portals apps use: file chooser, print and OpenURI (tests run fakes, `crates/dbus-lite/examples/fake_file_chooser` and `fake_open_uri_portal`); headless runs show no chooser and open no links without it |
| `DROIDUIN_ASSETLINKS_URL=<url>` | where App Link checks fetch a site's `assetlinks.json`, a template with `{host}` (tests serve them locally); default `https://{host}/.well-known/assetlinks.json` |
| `DROIDUIN_SPEECHD_SOCKET=<path>` | the speech-dispatcher socket text-to-speech uses (tests run a fake one, `crates/speech/examples/fake_speechd`). Without it, runs with `DROIDUIN_AUDIO=null` have no speech-dispatcher engine, so tests never speak through your desktop |
| `DROIDUIN_SPEECH_FAKE_ENGINE=1` | the speech helper also offers a test engine, "Droiduin test voices" (`crates/speech/src/engine/fake.rs`: a 0.25 s tone per word), so tests cover audio returned to apps without a model. The helper inherits it from the app that starts it; it is per prefix, so use a fresh prefix |
| `DROIDUIN_KOKORO_RELEASE=<file>` | stands in for the Natural voices' pinned downloads, one `name size sha256 url` line per file (`tests/hub/smoke.sh` serves three small files locally), for the Hub's download and the helper's file check alike |
| `DROIDUIN_MICROG_RELEASE=<file>` | stands in for microG's pinned downloads on the Hub's Components page, one `<package> <size> <sha256> <url>` line per APK (`tests/hub/smoke.sh` serves a test-signed stand-in locally) |
| `DROIDUIN_MICROG_APKS=<dir>` | where `tests/framework/microg-run.sh` finds microG's pinned APKs (default `target/microg-dl`) |
| `DROIDUIN_MICROG_CERT_PIN=<sha256>` | replaces microG's pinned signing certificate (64 hex digits) for `droiduin install` and the framework's Google-signature rule, so tests can install test-signed stand-ins of `com.google.android.gms` (`tests/framework/microg.sh`) |
| `DROIDUIN_TEST_GAMEPADS=<dir>` | `tests/framework/gamepad.sh`, `keytap.sh` and `keystick.sh`: game controllers are read from `event<N>` FIFOs in `<dir>`, each with its capabilities in `event<N>.caps`, instead of `/dev/input` |
| `DROIDUIN_TEST_GPU_DELAY_MS=<ms>` | holds the GPU renderer's takeover back by that long, so windows can open and close while raster draws (`tests/framework/popup.sh` section 2f) |
| `DROIDUIN_TEST_KOKORO=1` | `tests/framework/tts.sh` also speaks through Natural voices, when the component is installed in `target/kokoro-prefix` (`cargo run --release -p speech --example kokoro_say` downloads it there) |

Variables for one area are described with it: `DROIDUIN_GATE_JOBS` in [The gate](testing.md#the-gate), the `DROIDUIN_ARM*`/`DROIDUIN_BRIDGE*` ones in [ARM translation](testing.md#arm-translation), and the `DROIDUIN_FIDELITY_*` ones in [Visual fidelity](testing.md#visual-fidelity).

### Frame statistics

With `DROIDUIN_FRAME_STATS=1`, each `SurfaceView` surface an app presents with `eglSwapBuffers` (most games) prints about one line a second to the app's log, to tell where its dropped frames come from:

```
I/droiduin: frame-stats fps=59.8 n=60 total=16.6/17.1/33.2/41.5ms (app=4.2/8.1/28.4 wait=11.8/12.4/16.2 driver=0.4/0.9/3.1) hitches(>25ms)=2 (>50ms)=0
```

| Field | Meaning |
|---|---|
| `fps`, `n` | frames per second since the last line, and how many frames the line covers |
| `total` | time from the end of one swap to the end of the next: 50th, 95th and 99th percentile, and the longest |
| `app` | from the end of a swap to the start of the next: the app's own work, translated ARM code and GL calls included (50th and 95th percentile, longest; the same for the next two) |
| `wait` | waiting for the compositor to ask for the next frame; 0 at swap interval 0. It ends after 20 ms without an answer (1 s in a hidden window) |
| `driver` | inside the driver's `eglSwapBuffers` |
| `hitches` | frames whose `total` is over 25 ms, and over 50 ms (those count in both) |

- The percentiles of each field are taken separately, so they don't add up to those of `total`. Time in no field is mostly waiting for the surface's lock, which the main thread holds while it moves or resizes the surface.
- A line comes only with a swap. An app that stops drawing (paused, or drawing on demand) shows the gap as one long `app` time and a hitch.
- Vulkan apps, headless runs and `TextureView` surfaces print nothing: their frames don't pass through this code.
- Code: `crates/droiduin/src/display/frame_stats.rs`.

## Debug properties

Pass these to `droiduin run` as `-J-D<property>=1` (or the value shown).

| Property | Effect |
|---|---|
| `droiduin.ui_dump` | `<dir>`: when `<dir>/request` appears (holding a name), write the windows' view trees (`<name>.views.txt`, `dumpsys activity top` format) and accessibility nodes (`<name>.a11y.xml`, `uiautomator dump` format), then delete the request. Used by `tests/fidelity` |
| `droiduin.dump_views` | `1`: log each window's view tree (classes, ids, bounds) after its first layout; `2`: also TextView text and checked states |
| `droiduin.no_layer_cache` | turn off layer caching: views with a layer record their drawing every frame, and every layer is drawn again. Tells whether a drawing bug (stale or missing content) comes from the cache |
| `droiduin.dump_frame` | `<dir>` (an absolute path): dump frames there, to see what an app draws (see below) |
| `droiduin.native_stats` | `<seconds>`: periodically log who holds the app's native memory (see below) |
| `droiduin.native_stats_trim` | `1`, with `droiduin.native_stats`: after each line, run a garbage collection, then `malloc_trim(0)`, and log what each gave back (dead bitmaps' pixels; freed memory glibc kept resident). It changes the app's memory behavior: use it to tell live memory from garbage and from retained free memory |

### Frame dumps

With `droiduin.dump_frame=<dir>`, these frames go to `<dir>/frame-<n>/`:

- the next frame each window draws 10 s after the app's first frame (`droiduin.dump_frame_delay=<seconds>` changes the delay);
- the next frame after each time you create a file named `dump-now` in `<dir>`.

Per window, a dump has:

- `list-<id>.skp`: the frame as a Skia picture, with every layer drawn in place and the bitmaps embedded as PNG. Open it in [Skia's debugger](https://debugger.skia.org);
- `list-<id>.png`: that picture rendered;
- `list-<id>.txt`: the frame's render nodes with their bounds, alpha, overlapping rendering, clips, elevation, layer and render effect.

A window draws only when something changes, so hover or scroll it after a trigger. Off by default; the dump holds only what the window draws.

### Native memory statistics

With `droiduin.native_stats=<seconds>`, every that many seconds the app logs one `I/droiduin: native memory:` line with:

- resident anonymous, file and shared memory;
- glibc malloc's arenas and mmapped blocks, split into in use and free but kept (`mallinfo2`);
- the bytes in use, split into the app's own native code, bitmap pixels, Skia's caches, the JVM's own malloc, and the rest (Droiduin's other natives, drivers, host libraries);
- the JVM's committed memory;
- anonymous memory outside malloc;
- the GPU cache and the WebView frame buffers.

Notes:

- The app's native code is counted by allocator wrappers its libraries bind to when the property is set at startup (about 10 ns per malloc and free; nothing when off).
- It is an estimate: memory glibc allocates for the app (`asprintf`, `getline`) and the app then frees is subtracted without having been counted.
- The JVM figures also need `-J-XX:NativeMemoryTracking=summary`. They show `?` in a run that records the app's AOT cache, because JDK 25 crashes reporting them then; that happens after changing `-J-XX:` flags or the framework. Run the app once more with the same flags.
- Code: `crates/droiduin/src/natives/native_stats.rs`, `droiduin.runtime.NativeStats`.
