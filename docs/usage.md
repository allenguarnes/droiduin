# Using Droiduin

The command line, Droiduin Hub, where Droiduin keeps things, and its logs. The [README](../README.md#using-droiduin) has the essentials; [Security](security.md) covers what apps can and can't reach.

## Command line

```sh
droiduin install SomeApp.apk          # translate the app and add it to your app menu
droiduin install base.apk split_config.xxhdpi.apk   # an app delivered as split APKs
droiduin install SomeApp.apkm         # a bundle (.apkm, .apks, .xapk)
droiduin inspect SomeApp.apk          # what installing would do, installing nothing
droiduin run com.example.someapp      # or open it from your app menu
droiduin list                         # installed apps
droiduin stop com.example.someapp     # end a running app, even one that hangs
droiduin clear-data com.example.someapp
droiduin uninstall com.example.someapp   # --keep-data keeps its data
droiduin accounts                     # accounts apps added; accounts remove <type> <name>
droiduin microg device-check          # prints on or off; device-check on|off sets it
droiduin microg push                  # prints on or off; push on|off sets push notifications
droiduin component build arm64-bridge # build the experimental ARM translation component
droiduin component list               # installed components and their active versions
droiduin component install <name> <archive.tar.zst> # install a component archive you downloaded
droiduin component remove <name>                    # remove one and the apps it installed
droiduin doctor                       # check the installation; --fix repairs what it can
droiduin gamemode com.example.someapp # Steam Deck Game Mode; no package opens the Hub
```

Run `droiduin` on its own to list every command and option.

- **`install`** takes an APK, a base APK and its splits in any order, or a bundle. Flags that override a refusal, for this install only: `--as-unsigned`, `--replace-signers` and `--allow-missing-native` (see [Installing apps](features.md#installing-apps)).
- **`inspect`** prints one `key value` line each: the package and version, its permissions, its native libraries per ABI and how they would run, a recognized [protection library](features.md#installing-apps), signature problems, and why the install would be refused, if it would.
- **`run`** takes `--log` to write the app's output to its [log file](#logs) (as the app menu does) and `--verbose` for full logs. With an app already running, it raises its window.
- **`gamemode`** runs an app (with `run`'s intent options after the package) or, with no package or `--hub`, Droiduin Hub, fullscreen inside a nested KWin (`kwin_wayland`) on the X11 display. It is for Steam Deck Game Mode, whose gamescope session has no Wayland display for apps: add `droiduin gamemode <package>` to Steam as a non-Steam game. The app's output goes to its [log file](#logs), and Steam's **Exit Game** stops the app. KWin uses a temporary settings folder, so your KDE settings stay untouched. A plain `droiduin run` in Game Mode refuses to start and points here.
- **`doctor`** checks your system (Java, Wayland, the GPU's drivers, FFmpeg, PipeWire, libpulse, user namespaces and the sandbox, the keyring, Polkit, the location service), the installation, the Hub's components and your apps (also which have Full access, and whether their encrypted keystores can be opened), and says what to do about each problem. `--fix` repairs what Droiduin can rebuild by itself (menu entries, stale caches, missing folders) and removes stale source-install binaries shadowing a system package; it never deletes app data. `--json` prints the result as JSON.
- **`component install`** unpacks a component archive you downloaded (a `.tar.zst` of one version-named directory, every file checked against its `SHA256SUMS` list before it becomes the active version) into `components/<name>`; the APKs under its `apps/` install as packages the component owns. The bridge component's archive is such an archive: the Hub's download, **Build ARM translation** and **Install from file…** all install through the same unpacking and checking, and `droiduin component install` is that entry point on the command line, for any component. **`component remove`** uninstalls exactly the packages a `component install` recorded, then removes the component's versions.

## Droiduin Hub

Open **Droiduin Hub** from your app menu, or double-click an `.apk`, `.apkm`, `.apks` or `.xapk` file. Its pages:

| Page | What it does |
|---|---|
| **Apps** | Installed apps as a list or grid, with sorting and filters; launch, force stop, and see whether each is launching, running, crashed (with the reason and its log) or didn't start (its sandbox could not be set up). Apps running translated ARM code have an **ARM** badge. Each app's page has its architecture, permissions, theme, network access, links, files it may open, pinned shortcuts, a protection library notice, its signing certificate's SHA-256 fingerprint and how its Android Keystore is protected on disk (under **Security**), and under **Advanced** its memory limit (512 MB by default, as Android gives apps that ask for a large heap), the answer new permission requests get, the location apps allowed privately see, and **Full logs**. |
| **Monitor** | CPU, memory and threads per app and per process with a one-minute graph, and storage with **Clear cache**, for all apps or only running ones (measured only while the page is open). |
| **Privacy** | What new permission requests get, the location apps allowed privately see (typed as coordinates, or pasted as a Google Maps, OpenStreetMap or `geo:` link), each permission and the apps that use it (the Location card says when your computer has no location service), the folders apps may share, the sandbox's status, and the default device identity. |
| **Passwords & passkeys** | The autofill service and Credential Manager providers ([Password managers](features.md#password-managers)). |
| **Networking** | Connection, VPN app, network access, block rules, DNS, proxies and the activity log ([Networking](features.md#networking)). |
| **Links** | Which app opens links that several apps accept, and whether your desktop's file chooser or an installed app picks pictures, videos and files for apps ([Desktop integration](features.md#desktop-integration)). |
| **Appearance** | Android settings such as dark mode and font size. The Hub follows your dark mode and accent color, and tints its window with the accent unless you turn that off here. |
| **Windows** | Default window sizes and size modes, the title bar, the Back shortcuts, and **Display size** and **Render resolution** ([Windows](features.md#windows-and-title-bar), [Graphics](features.md#graphics-and-looks)). |
| **Speech** | Text-to-speech engine, voice, rate and pitch ([Text-to-speech](features.md#text-to-speech)). |
| **Google Play services** | Your Google accounts, the Google device check and push notifications, while microG is installed ([microG](features.md#google-play-services-microg)). |
| **Advanced** | Animation scales, the renderer, full logs for all apps, whether apps may run in the background by default, Background caching, and the experimental ARM translation switch. |
| **Components** | Download, update and remove the WebView engine, Natural voices, microG and the ARM translation component. |
| **Diagnostics** | What `droiduin doctor` finds, with a **Fix problems** button. |

When you install an app, the Hub first shows what it is, its version, whether it updates an installed app, what its native code runs as (built for PCs, ARM translated, a mix, or none; for a bundle, the parts picked for your PC), its permissions, any signature warning and any protection library. It installs only once you confirm, and says up front when it can't.

## Where Droiduin keeps things

- **Your apps, their data, caches, components and logs:** `~/.droiduin`, created the first time you use Droiduin. A source install also lives there.
- **Menu entries and icons:** `~/.local/share`.
- **Droiduin itself**, from a package: `/usr/lib/droiduin` (the tarball: `/usr/local/lib/droiduin`), read-only.

`DROIDUIN_ROOT` and `XDG_DATA_HOME` move the first two, for example to try Droiduin in a separate place.

## Logs

Each app's log is `~/.droiduin/log/<package>.log`; the two runs before the latest are in `.log.1` and `.log.2`. Nothing older than a week is kept, only you can read them, and they are deleted when you uninstall the app or clear its data.

Apps started from the Hub or the app menu keep a log. `droiduin run <package>` in a terminal doesn't: the output goes to the terminal. If such a run crashes, the Hub says the run was started without a log rather than showing an earlier run's. Use `droiduin run --log <package>` to keep one.

- **By default** the log keeps little, like Android's logcat: the app's warnings and errors, Droiduin's start and exit lines, and, when the app crashes or stops responding, the lines of every level that led up to it.
- **Full logs** keep every line the app logs, plus Droiduin's own diagnostics (windows, input, frame timings, WebView page loads). Turn them on for one app (its Hub page, **Advanced**) or all apps (the Hub's **Advanced** page), or run `droiduin run --log --verbose <package>`. They turn themselves off after a day.
- **Native crashes:** `<package>.crash.txt` is the Java VM's report of the app's last native crash (library and function, threads, registers and memory map). A later crash replaces it. The log names it on its `crash report:` line.
- **Redaction:** passwords and sign-in tokens (authorization headers, cookies, Google and OAuth tokens, fields named like `password` or `token`) and the name part of email addresses are blanked out before anything is written to the log. The crash report isn't filtered. Read both before you share them.
