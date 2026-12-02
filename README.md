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
  <a href="#what-works-today">What works</a> ·
  <a href="#limitations">Limitations</a> ·
  <a href="#using-droiduin">Usage</a> ·
  <a href="#reporting-a-problem">Report a problem</a> ·
  <a href="CONTRIBUTING.md">Contributing</a>
</p>

Droiduin takes an Android app (an `.apk` file) and runs it directly on your Linux desktop. Each app gets its own window, its own entry in your app menu and its own icon in your taskbar. There is nothing in between: no virtual machine, no Android system running in the background, no container to start first.

Droiduin converts each app once, when you install it, into something your computer already knows how to run. After that, an app starts as quickly as any other desktop program.

> [!WARNING]
> **Droiduin is in early development.** It runs many real apps today, but it is not finished:
>
> - Expect bugs, missing features and apps that don't start yet.
> - Updates can change how things work. Back up app data you can't afford to lose.
> - The app sandbox hasn't had an outside security review. Don't rely on it to contain apps you don't trust.
>
> Bug reports are very welcome: see [Reporting a problem](#reporting-a-problem).

## Why Droiduin?

Most ways to run Android apps on Linux run a *whole Android phone* inside your computer and show its screen in a window. Droiduin doesn't. It rebuilds only the part of Android that apps talk to, and connects it straight to your Linux desktop.

An Android app under Droiduin:

- **opens in a normal window** that you can resize, tile and move between workspaces;
- **shows up in your app menu**, opens the file types and links it handles, and lists its shortcuts as menu actions;
- **uses your desktop's services**: notifications, media keys and controls, your input method, your screen reader, your dark mode, accent color and font size;
- **keeps your personal data to itself**: each app runs in a sandbox that hides your home folder. Android's permissions get an extra answer, **Allow privately**: the app works as if allowed, but gets stand-in data you control (a place you pick instead of your location, a calendar, contacts, call log and storage of its own that no other app sees instead of your folders). For the calendar, contacts and call log, **Allow** shares Droiduin's own calendar, address book or call log with your other allowed apps (never your desktop's calendars or contacts), and **Allow privately** gives the app its own; switching keeps both, and the app's page in Droiduin Hub can move its calendars, contacts or call log from one to the other (the shared call log belongs to no app, so all of it moves);
- **looks as it does on a phone**, because Droiduin draws it with Android's own layout, text and drawing code;
- **starts fast**, because the app is translated once at install time and the Java runtime keeps a ready-made snapshot of it;
- **draws with your GPU** (Vulkan, or OpenGL as a fallback);
- **needs no root, no kernel modules and no system image**.

### How it compares

| | Droiduin | Waydroid / Anbox | Emulators (Android Studio, Genymotion) |
|---|---|---|---|
| What runs | Just the app, as a Linux process | A full Android system in a container | A full Android system in a virtual machine |
| Setup | Install a program | Kernel modules (binder), an Android image, a background service | A VM image, hardware virtualization |
| Windows | One native window per app | Android's own windows, or one window for the whole system | One phone-shaped window |
| Desktop integration | App menu, file types, notifications, media keys, input methods, screen readers, theme, printing | Partial, through Android's bridge | Minimal |
| Memory when idle | Nothing runs until you open an app | The Android system stays running | The VM stays running |
| Apps with ARM-only native code | Experimental, off by default (ARM translation, built from source) | Supported with an extra ARM translation layer | Supported |
| Google Play Services | In part, through microG from the Hub | Possible with extra setup | Supported with Google images |

Waydroid and emulators run *real Android*, so more apps work on them today. Droiduin trades that for apps that feel native and start fast. It is the right tool if the apps you care about are ordinary apps (for example, most open-source apps on F-Droid) and you want them to behave like the rest of your desktop.

Other projects, such as Android Translation Layer, share the "no Android system" idea. Droiduin's own approach is to translate apps to standard Java bytecode at install time and run them on the regular OpenJDK runtime, with the rest written in Rust.

## Install

Droiduin needs Linux on **x86_64** (64-bit Intel or AMD) with a **Wayland** desktop (GNOME, KDE Plasma, Sway, Hyprland, ...). Its packages bring their own Java runtime; your distribution provides the rest.

Download the package for your distribution from the [Releases page](https://github.com/allenguarnes/droiduin/releases), then:

- **Ubuntu 24.04 or newer, Debian 13 or newer:**

  ```sh
  sudo apt install ./droiduin_0.1.0_amd64.deb
  ```

- **Arch Linux:**

  ```sh
  sudo pacman -U droiduin-0.1.0-1-x86_64.pkg.tar.zst
  ```

- **Other distributions** (glibc 2.39 or newer): the tarball installs into `/usr/local`. Install your distribution's packages of PipeWire, Wayland, xkbcommon, fontconfig, FreeType, zlib and EGL/OpenGL ES (Mesa or your GPU driver) first; the `README` inside the tarball lists them.

  ```sh
  sudo tar -xf droiduin-0.1.0-x86_64-linux.tar.zst -C /usr/local --strip-components 2
  ```

  The tarball can't install the AppArmor profile the `.deb` brings, which the app sandbox needs where AppArmor restricts user namespaces (Ubuntu 24.04 and newer): there, use the `.deb`.

Optional, but most apps want them. The `.deb` pulls them in (as Recommends) where your distribution has them; on Arch they are optional dependencies, which `sudo pacman -S --asdeps ffmpeg libpulse` installs:

- **FFmpeg** 6.1 or newer (libavcodec 60, 61, 62 or 63), for audio and video;
- **libpulse** (`libpulse.so.0`, part of most desktops), for sound and the microphone in apps' web pages;
- **libfdk-aac** 2 or newer, for xHE-AAC audio (used by Instagram reels; on Ubuntu it is in the multiverse component, on Debian in non-free);
- **Vulkan** (`libvulkan.so.1`), for rendering through Vulkan.

**Check the download.** Each release has a `SHA256SUMS` file. In the folder you downloaded to:

```sh
sha256sum --check --ignore-missing SHA256SUMS
```

**Updating.** Install the newer package the same way. Your apps and their data stay: the first app you open or install afterwards moves them to the new version (open apps keep running the old one until you restart them).

**Uninstalling.** Remove the package (`sudo apt remove droiduin`, `sudo pacman -R droiduin`; for the tarball, the `README` inside it lists its files). Your apps and their data stay in `~/.droiduin`, and their menu entries in `~/.local/share`, so a later install finds them again. To remove everything, uninstall your apps before the package (`droiduin uninstall <package>`, or in the Hub), then delete `~/.droiduin`.

[Building from source](#building-from-source) is the other way to install Droiduin, and the way to get the newest code.

## Quick start

After [installing](#install):

```sh
droiduin doctor                     # checks that everything is in place
droiduin install SomeApp.apk        # adds the app to your app menu
```

Then open the app from your app menu, or open **Droiduin Hub** to install and manage apps without a terminal.

## What works today

- **Real apps.** In our compatibility test of 49 open-source apps from F-Droid, all 49 start and draw their main screen: calculators, note-taking apps, music players, podcast and radio apps, file managers and more. Some larger apps are checked end to end, such as the e-book reader Moon+ Reader Pro.
- **Android 15 (API level 35)** is the target. Apps built with classic Android views and with Jetpack Compose both run.
- **Graphics:** GPU drawing, animations, vector graphics, custom fonts, and OpenGL ES and Vulkan games.
- **Looks like Android:** an app should look exactly as it does on an Android 15 phone of the same size and density. Much of what apps show is AOSP's own code, and text is measured with the fonts Android ships. A difference from Android is treated as a bug.
- **Windows:** resizable windows with remembered sizes, per-app size modes, a title bar colored to match the app with a Back button, apps' large-screen layouts in wide windows (two activities side by side), and floating windows for apps that draw over other apps.
- **Media:** audio playback and recording, audio effects, video playback, and video and audio decoding and encoding through your system's FFmpeg, using your GPU's hardware encoders when they work.
- **Desktop:** notifications, clipboard, input methods, screen readers, location, dark mode and accent color, file and link handlers, app shortcuts, your desktop's file chooser and print dialog, and the webcam.
- **Privacy and sandbox:** Android's runtime permissions, managed per app in the Hub, with **Allow privately** as the default answer. Each app runs in a sandbox of its own, with limited access to your files, your desktop and your network.
- **Installing apps:** single APKs, split APKs and bundle files (`.apkm`, `.apks`, `.xapk`), from the command line, the Hub or an app store running in Droiduin, such as Aurora Store. Signatures are checked as Android checks them.
- **Apps working together:** apps can use each other's services, content providers, broadcasts and activities, as Android allows. Apps with add-ons (Mihon's extensions, for example) can install them once you allow it.
- **VPN apps:** an Android VPN app carries the traffic of your other Droiduin apps once you allow it, never your PC's own. Without one, your PC's own VPN covers Droiduin apps as it covers any program.
- **Password managers:** Android's autofill. The password manager you choose in the Hub (or that asks for it, once you confirm) fills usernames and passwords into other apps' sign-in forms, unlocks with its own screen, and offers to save new logins. Checked with KeePassDX. Passwords and passkeys through Android 14's Credential Manager too, from the password managers you turn on, picked in a selector of Droiduin's own.
- **Networking controls:** the Hub's **Networking** page shows the connection your apps see and the running VPN app, turns each app's network access off or on, blocks IP addresses and ranges for all apps or one app, and sets the DNS your apps use: Android's Private DNS (encrypted DNS over TLS, automatic or with a provider you choose), your own DNS servers, and domains blocked by name or by subscription lists, as ad blockers do. It also sets Android's HTTP proxy, as on a phone's Wi-Fi network, and a SOCKS5 proxy that carries every app connection, and keeps an optional log of what each app connects to and looks up (off by default), with one-click blocking from it.
- **Web content:** `WebView` through Chromium, in a sandboxed process of its own, with WebGL and WebGPU on your GPU (none without one, as on Android).
- **Google Play services:** [microG](https://microg.org), installed from the Hub, with Google accounts and Play license checks.
- **Text-to-speech:** through your desktop's speech service, or Droiduin's own natural voices (a separate download).

Expand a section below for the details.

<details>
<summary><b>Windows and title bar</b></summary>

- **Window sizes:** apps open at a default size you choose in the Hub and remember their last size. A default size mode applies to all apps (automatic, resizable, a locked size or a locked ratio), and each app can override it. One button resets every app's own size mode and remembered size. The sizes and ratios offered, and those in the title bar's size menu, are your own editable lists. Screens made for one orientation keep their shape, with bars only when the desktop holds the window at another size (maximized, tiled). Where the desktop holds every window's size (Hyprland), a window you resize by dragging its edge takes the size you drag it to, without bars. Choosing a size in the title bar's size menu restarts the app at that size, keeping its place (as Android's per-app aspect ratio setting restarts it); dragging the window's edge resizes it live. An app whose first screen is a small dialog opens in a window of that dialog's size, and in a normal window once it has led to the full app.
- **Large screens:** apps built with Jetpack WindowManager get Android's window extensions library, as on a tablet or foldable. Apps that place two activities side by side (Activity Embedding: a list and its details, for example) do so in one window when it is wide enough for their rules, and show one again when you make it narrower. Apps also see their correct window size and, normally, no fold.
- **Foldable preview:** the title bar's size menu can turn on a Foldable preview, off by default, to see how an app looks on a book-style foldable: the window takes a Pixel Fold-style inner screen size, and apps are told about a hinge down its middle, flat or half-opened (the menu's Half-opened entry). It is never remembered; turning it off, or choosing a size mode, returns the window to normal.
- **Floating windows:** apps that draw over other apps (floating video players, chat heads) get desktop windows of their own that stay open after the app's main window closes. "Display over other apps" is always allowed, since any desktop window can sit over others. Wayland gives apps no way to keep a window on top; your desktop's window menu can.
- **Starting window:** apps open at once with their splash screen or theme background, as on Android, until their first frame.
- **Title bar and Back:** Droiduin draws its own title bar on app windows, colored to match the app: a Back button, a size menu (size modes, locked ratios, Foldable preview, Mouse or Touch input, Rotate, App info) and the window buttons. Back also works with Esc, Alt+Left, the mouse's back button and a two-finger swipe toward the left on a touchpad, each switchable in the Hub. The Hub can also give you your desktop's own title bar instead, or Droiduin's even on desktops that insist on their own (Hyprland, which draws none).
- **Touch input:** a per-app switch in the Hub and in the title bar's menu (Input: Mouse or Touch), off by default, makes the left mouse button a finger on a touchscreen, for games made for touchscreens: clicks are taps and drags are swipes. Other buttons, the wheel and the keyboard stay as they are.
- **Closing:** closing a window quits the app, as removing it from Android's recents does. An app that doesn't close or stops responding gets a Wait / Force quit prompt.

</details>

<details>
<summary><b>Graphics and looks</b></summary>

Views draw through render nodes, with Android's shadows and drawing order. Much of what apps show is AOSP's own code: text (TextView, Minikin's line breaking and hyphenation, text selection and its toolbar), toolbars, lists, scroll views, window decorations, dialogs, ripples and Android 12+ toasts. Text is measured as Android measures it, with the fonts Android ships. A test harness compares apps with a stock Android emulator, and a difference it finds is treated as a bug.

OpenGL ES and Vulkan games run through Droiduin's native-code loader.

</details>

<details>
<summary><b>Media</b></summary>

- Audio playback and recording, through PipeWire.
- Android's audio effects: equalizer and its presets, bass boost, virtualizer, loudness enhancer, reverb, visualizer.
- Video and audio decoding and encoding through your system's FFmpeg, with the encoders its build has. Hardware encoders (NVENC, Vulkan Video, VA-API or Intel QSV) are used first when they actually encode on your GPU.
- MP4, WebM, 3GP and Ogg writing (MediaMuxer, MediaRecorder).
- Video playback (MediaPlayer, VideoView).
- xHE-AAC audio through your system's libfdk-aac.
- Media controls on your desktop.

</details>

<details>
<summary><b>Desktop integration</b></summary>

- **App menu:** adaptive icons as rounded squares. App shortcuts show as menu actions. Shortcuts an app pins ("Add to home screen") become menu entries of their own once you confirm in a Droiduin dialog; they update and hide as the app changes or disables them, and the app's page in the Hub lists them with a Remove button.
- **Notifications, clipboard, location** (GeoClue), **dark mode and accent color**.
- **Input methods:** IBus and Fcitx (not yet in in-app web pages).
- **Screen readers** through AT-SPI.
- **File handlers:** an app is offered for its file types only while no other program on your desktop opens them, or when you turn on Open supported files on its page in the Hub. It never becomes your default.
- **Links:** a link opens in the Droiduin app that accepts its address. A web link opens in an app only if its site confirms that app (Android's App Links) or you chose that app for the site in its Open by default section in the Hub; otherwise it opens in your desktop's program for it. The Hub sets the default for links several apps accept.
- **Files and folders:** opening and saving files and picking folders go through your desktop's file chooser (Android's document picker). An app keeps access only to what you picked, and the Hub lists it per app with a Remove button.
- **Printing** through your desktop's print dialog (Android's print APIs, WebView pages included).
- **Camera:** the PC's webcam through Android's camera APIs (Camera2, which CameraX uses, and the older Camera), reached through your desktop's camera portal, with autofocus when your webcam has it. Allowed privately, apps see a placeholder picture instead of your camera; a PC without a webcam still offers that placeholder camera, as every phone has one.
- **Network status:** apps see the PC's real connection (Ethernet, Wi-Fi, a VPN, or none when offline) and are told when it changes. Wi-Fi shows as on when the PC has a wireless adapter that isn't switched off. Only apps you allow to use your location see the Wi-Fi network's name. Connections are always reported as unmetered. An app a Droiduin VPN app covers sees that VPN as its network instead. Apps' network security settings apply as on Android: apps made for Android 9 or later use unencrypted `http://` only where they say so, and their own trusted certificates and pins are enforced (not yet inside in-app web pages).
- **Per-app languages:** an app can follow the desktop language or use its own, chosen in the app's own language picker (Android 13+) or on its page in the Hub. The choice is kept across restarts and applies right away.

</details>

<details>
<summary><b>Privacy and sandbox</b></summary>

**Permissions.** Android's runtime permissions are managed in Droiduin Hub per app and per permission. Permission requests, the account chooser and other confirmations (an app installing another app, using an account another app added, adding a shortcut to your menu, or a password manager becoming your autofill service) open in a Droiduin window outside the app, so the app can't answer them for you. New requests are allowed privately by default (stand-in data instead of yours); you can choose to be asked each time or to deny them. Taking a permission back stops the app, as on Android.

**Sandbox.** Each app runs in a sandbox of its own. It needs unprivileged user namespaces; where the system turns them off (for example Ubuntu's AppArmor restriction), apps run without it and the Hub says so. A per-app **Full access** switch turns it off.

- *Files:* an app sees only its own files (its installed code read-only, and the code of the add-ons it can see), not your home folder. Apps you allow to use photos, media and files see the folders you share: by default your Downloads, Documents, Pictures, Music and Videos; the Hub lets you pick other folders or none. Their photo, video and music libraries (Android's media store) list what is in those folders, kept current as files change. Apps allowed privately see only their own storage there, and apps you deny see only what they saved themselves. An app can add photos and other files to your folders and change or delete what it added, never your other files. A file you open with an app is passed in on its own.
- *What apps see of your PC:* Android's own paths (`/storage/emulated/0`, `/data/user/0/<app>`), not where the files are on your PC; an Android-style environment and user name rather than yours; and a machine ID of their own. Their shared storage starts with Android's standard folders (Download, DCIM, Pictures, Music and the others). The rest of the system is read-only to apps, and its logs and your programs' crash dumps are hidden. Apps can't make the system calls Android blocks for apps (mounting, kernel keyrings, `io_uring` and the like). Droiduin's own helpers that read what an app wrote or what an APK contains (drawing icons at install, building an app's startup snapshot, re-encoding album art for your desktop's media controls) run confined too.
- *Desktop:* an app talks over D-Bus only to the services it uses (notifications, media controls, accessibility, the settings portal; location only when you allow it). Where your desktop supports Wayland security contexts (KDE, wlroots compositors, Hyprland, niri), apps get none of its privileged features (screen capture, typing into other windows, reading the clipboard in the background); elsewhere the Hub warns. Audio and the camera go through PipeWire connections the sandbox restricts: an app plays its own sound, records the microphone only when you allow it (Allow privately records silence), sees your camera only when you allow it, and never reaches other apps' audio, your other devices or their volume.
- *Network:* apps reach the internet and your local network only with Android's INTERNET permission, and never your PC's own services (its loopback and addresses), only their own and other apps' servers and an HTTP proxy you set. Raw and other unusual socket types are refused. On the Hub's **Networking** page (and each app's page) you can take an app's network access away, as GrapheneOS's Network permission does: the app stops if it runs, and then can't connect anywhere; turning it back on applies at once. Apps that don't ask for the INTERNET permission have no network and no switch. Block rules (an IPv4 or IPv6 address or range, optionally only TCP or UDP and a port or port range) apply to all apps or one app: connections to a blocked address fail at once as "no route to host", and so do UDP datagrams an app sends to it without connecting, also for apps a VPN app covers. Changes reach running apps at once. Neither the switch nor the rules apply to apps with Full access. Apps see only a generic `wlan0` interface (and `tun0` while a VPN app covers them) and `localhost` as the host name, never your PC's network interfaces, their names or hardware addresses.
- *DNS:* every lookup an app makes goes through Droiduin's own resolver (one per running app, inside its sandbox), so the **Networking** page's DNS settings hold for all of them (in-app web pages aren't tested with it yet). **Private DNS** works as on Android: *Automatic* (the default) encrypts lookups with DNS over TLS when your DNS servers offer it and sends them unencrypted otherwise; a *provider host name* (such as `dns.google` or `one.one.one.one`) sends every lookup encrypted to that provider only, its certificate checked against your system's trusted certificates, and lookups fail when it can't be reached; *Off* sends them unencrypted. **Custom DNS servers** replace your PC's. Apps a VPN app covers use the VPN's DNS servers, except that a Private DNS provider still applies, as on Android, so VPN apps that filter DNS (local ad blockers) don't see those lookups; the Hub warns about that. **Blocked domains** (a name, or `*.example.com` for a domain and every name under it) and **blocklist subscriptions** (lists in hosts or plain-domain format at an `https://` address, downloaded by the Hub, never by apps, and refreshed daily while it runs) answer `0.0.0.0` so connections fail at once, for every app (VPN-covered ones too) except those you exempt; so does a lookup whose answer goes through a blocked name as an alias (a CNAME, as trackers hide behind a site's own names). They cover the lookups that go through Droiduin's resolver: an app that asks a DNS server of its own directly (on port 53, or encrypted with DNS over HTTPS or TLS, as some browsers do) gets past them and the other DNS settings, though not past the IP block rules. Changes apply to running apps at their next lookup. Apps with Full access, and every app on Linux older than 5.14, use your PC's DNS directly instead.
- *Proxy:* the **Networking** page's **HTTP proxy** is Android's (a Wi-Fi network's *Manual* proxy: host, port and the hosts that bypass it). Apps that use the system proxy (`HttpURLConnection`, most HTTP libraries) and in-app web pages (not tested yet) connect through it; apps that ignore it connect directly, as on Android. Apps see it through `ConnectivityManager.getDefaultProxy()`, the network's link properties, the `http.proxyHost`/`http.proxyPort`/`http.nonProxyHosts` properties and the `PROXY_CHANGE` broadcast; a change reaches running apps at once, and in-app web pages from the app's next start. Proxy auto-config (PAC) URLs aren't supported. The proxy may run on your PC itself (such as `127.0.0.1:8080`), which apps otherwise can't reach. The **SOCKS5 proxy** (off by default; optional user name and password, which are kept in a file only the Hub and Droiduin read, never apps) carries every TCP connection your apps make through your PC's network, including a VPN app's own connection, but not the traffic inside a VPN app's tunnel or connections to your PC itself. Apps don't need to support proxies for it. When it can't be reached, or refuses, connections fail rather than go around it. A SOCKS5 proxy carries TCP only, so while it is set, **Block traffic the proxy can't carry** (on by default) refuses your apps' UDP and ping traffic (calls, QUIC, games) instead of letting it go out directly; apps then usually fall back to TCP. DNS lookups through Droiduin's resolver still go out directly (the resolver asks your DNS servers itself), and traffic inside a VPN app's tunnel isn't affected. Turned off, UDP goes out directly. It doesn't apply to apps with Full access.
- *Activity log:* off by default. Turned on in the **Networking** page's **Activity** section, for all apps or one (an app's page links to it), Droiduin records the app's connections and UDP sends (address, port, TCP or UDP, the host name when the app looked it up through Droiduin's resolver, whether it was allowed, blocked by a rule, refused, failed or blocked for lack of network access, and whether it went through a VPN app or the SOCKS proxy) and its DNS lookups (name, type, the addresses answered, or blocked). Repeats are counted, not listed one by one. The log stays on your PC, in a folder of the prefix only your user can read (`data/system/netlog/`), outside every app's view: apps can't read their own log or another's, nor tell whether they are logged. Entries are kept 7 days, at most 2000 per app. From an app's log you can block an address for that app or a domain for all apps, filter to blocked entries and clear the log; turning the log off deletes what it recorded. It doesn't cover apps with Full access, or lookups that don't go through Droiduin's resolver (Linux older than 5.14).
- *VPN apps:* a VPN app (Android's `VpnService`) covers only Droiduin apps, as on Android it covers only the phone's apps: the apps it chooses (all but itself, by default) connect through its tunnel and use its DNS servers (in-app web pages aren't tested through a VPN yet), while the VPN app's own connections and the rest of your PC's traffic go out as before. It needs no root and changes nothing in your PC's network: its tunnel lives in a network space of Droiduin's own. It needs Linux 5.14 or newer. You allow each VPN app once, in a Droiduin window; its page in the Hub takes that back, which stops its VPN. One VPN app runs at a time, and a new one stops the last. Ad blockers that work as a local VPN (DNS filters) work the same way; ad blockers that edit the hosts file need root on Android and don't work. Always-on VPN and blocking connections without a VPN aren't available yet, and apps with Full access aren't covered. When no Droiduin VPN app is on, your PC's own VPN, if any, covers Droiduin apps.

**Keys.** Android's app keystore (`AndroidKeyStore`) keeps each app's keys in its own data folder. They aren't backed by secure hardware: the sandbox and file permissions protect them.

**Device identity.** Apps see a Droiduin device by default. For apps that only work on phones they recognize (some app stores, for one), the Hub can present a real phone profile (Google Pixel 9, Samsung Galaxy S24, OnePlus 13) per app, or as the default. It's opt-in and changes only the device name and build details apps read: it doesn't pass Play Integrity or other hardware attestation.

</details>

<details>
<summary><b>Installing apps and signatures</b></summary>

- **Split APKs:** apps delivered as a base APK plus splits (as Google Play delivers them) install from the command line or from an app store running in Droiduin, such as Aurora Store. Bundle files from APK sites install directly too: `.apkm` (APKMirror), `.apks` (SAI, bundletool) and `.xapk` (APKPure, with its OBB expansion files). Droiduin picks the native code split for x86_64 and every screen density and language split. A bundle with ARM native code only is refused with a message saying so while ARM translation is off; with it on, its ARM code is translated. Older, encrypted `.apkm` files are not supported.
- **Signatures:** APKs are checked as Android checks them (v1 to v3.1 signatures, key rotation included). An APK whose signature doesn't verify doesn't install, and an update signed by anyone other than the installed app's developer is refused. Unsigned APKs, such as your own test builds, still install, and the Hub warns that nothing proves who made them.
- **Overriding a refusal, for one install only:**
  - install a file whose signature doesn't verify (say, a modded APK) **as unsigned**, so it claims no developer's identity, updates or permissions (`droiduin install --as-unsigned`);
  - **replace** an app with an update signed by someone else and keep its data, accounts and permissions, which a look-alike app could steal (`droiduin install --replace-signers`).
  - install an app whose x86_64 native code is incomplete (see [Limitations](#limitations)); it crashes if it loads a missing library (`droiduin install --allow-missing-native`, command line only).

  In the Hub, each signature override takes a risk notice and a second, final confirmation. Apps installing other apps (an app store) never get these overrides, and only the Hub's Components page installs microG's packages.

</details>

<details>
<summary><b>Apps working together and add-ons</b></summary>

- **Add-ons:** an app can read APK files and install packages through Android's PackageInstaller once you turn on its **Install other apps** switch in the Hub (Mihon's source extensions, for example). The first time it installs a new package Droiduin asks you; updates of what it installed don't ask. Add-ons get no menu entry, and apps see other installed apps only as Android 11+ allows. An app can open another installed app it sees (an app store's **Open** button), and uninstall the apps it installed after you confirm.
- **Between apps:** an app can use another installed app's exported services (bind, start, stop), broadcast receivers (including ordered broadcasts), content providers (queries, changes and files, with their permissions and the access an app grants to a single item) and activities with results, and send the other app's `PendingIntent`s, as Android allows between apps. Content observers see other apps' changes to a provider they may read. **Calendar Storage** and **Contacts Storage** come with Droiduin, installed once you allow an app the calendar, or its contacts or call log (Allow, not Allow privately), and offered for removal, with their data or not, when you uninstall the last app using them: one calendar store and one address book (with the call log) all your Droiduin apps share once you allow them calendar, contacts or call log access (never your desktop's calendars or contacts; an app allowed them privately keeps its own instead), with repeating events and reminders, and contacts joined across accounts, searchable, with photos; sync apps such as DAVx5 can fill them.
- **Background work:** an app that isn't running starts in the background, without a window, for what another app asks of it, or when an alarm it set goes off (reminders, timers, scheduled syncs). It ends again once it has nothing left to do; with **Background caching** on (Hub → Developer, off by default) it stays ready for a while instead, as a phone keeps recently used apps cached, so it starts again instantly, at the cost of the memory of a whole Java runtime per app (up to four apps for ten minutes each by default, none when free memory runs low). Alarms go off as on Android: an inexact one (most of them) within its window rather than at the exact time, batched with others, and an app you haven't used in a while gets fewer, as Android's App Standby allows (no limit within 12 hours of last using it, then 10 an hour, 2 an hour after a day, 1 an hour after two days, 1 a day after eight; alarm clocks, the allow-while-idle exact alarms of apps that request the exact-alarm permission, and Droiduin's own components are exempt). An app's **Background activity** switch on its Hub page (on by default; Android's "Allow background usage") turned off keeps it from starting by itself: no alarm, push message, broadcast or service start from another app starts it, and what it scheduled waits until you open it. Force stopping an app, clearing its data or uninstalling it cancels its alarms, as on Android. Alarms survive an update of Droiduin (it isn't a reboot, so no app is started for it). When you log in, apps that ask for it are told the device started, as on a phone, so they set their alarms again, one app at a time; an app you never opened since installing it, or force stopped, is left alone until you open it (Android's stopped state). As on Android 8 and later, the services an app started for itself stop a minute after it's no longer in use, unless it shows an ongoing notification (a music player, a download).
- **Updates:** `./install.sh` restarts Droiduin's background processes and the apps running only in the background, so they pick up the update. Apps you have open keep running and are listed to restart.

</details>

<details>
<summary><b>Password managers (autofill and passkeys)</b></summary>

Android's autofill framework works between apps as on a phone, so any password manager with an Android autofill service can fill your other apps' sign-in forms (KeePassDX, from F-Droid, is checked end to end; Bitwarden, Proton Pass and others use the same framework but are untested).

- **Choosing it:** Droiduin Hub's **Passwords & passkeys** page lists the installed apps that offer an autofill service; one serves every app, and by default there is none. A password manager can also ask from its own screens (Android's "Set as autofill service"); Droiduin then asks you in a Droiduin dialog over the app, outside the app's process.
- **Filling:** when you enter a field of a sign-in form, the password manager gets the form's structure and its logins show in a list; picking one fills the username and password, highlighted as on Android. A login behind the password manager's lock opens its unlock screen first. When you sign in with new or changed details, it offers to save them.
- **Where the list shows:** Android shows the list under the field. It belongs to the password manager, never to the app being filled, so here it is a window of the password manager's own, which your desktop places (Wayland lets no app place another app's window); the save prompt too. The app being filled can't read or click either.
- **What the password manager sees:** only the form you are filling, while you fill it, with the app's real package name (an app can't pretend to be another); what you typed into a field is left out until you choose to save. Droiduin's own windows and the Hub are never filled.
- **Passwords and passkeys (Credential Manager):** apps that sign in with Android 14's Credential Manager (directly or through androidx.credentials) get passwords and passkeys from the password managers you turn on in the same Hub page, under **Passwords, passkeys & accounts**: any number of them, one the primary, none by default. A password manager can ask to be turned on from its own screens; Droiduin asks you first.
- **Picking a sign-in:** each request goes to the password managers you turned on; their entries (your saved sign-ins, an "unlock" for a locked vault) show in a selector of Droiduin's own, a window outside the app, which the app can't read or click. The app never sees the entries, only the sign-in you pick, which the password manager hands over from its own screen (asking for its master password first if it needs it). Creating a passkey or saving a password works the same way. Cancelling gives the app Android's "user cancelled" answer, and with nothing to offer it gets "no credentials", as on a phone.
- **Who is asking:** the password manager learns the asking app's real package name and its signing certificate as Droiduin verified it at install, the identity it checks against a website's Digital Asset Links before handing out a passkey; an app can't pretend to be another. The cryptography is the password manager's own. Checked with fixture apps end to end; KeePassDX's passkey provider answers and opens its passkey screen (a full passkey sign-in with a KeePassDX database is untested).
- **Not done yet:** suggestions in the keyboard (Android's inline suggestions), autofill in in-app web pages (WebView), passkeys for websites in browsers and in-app web pages (a browser speaking for a website needs a privilege no app has here), Credential Manager entries in the autofill list (Android 14's autofill integration), credentials from another device, and Credential Manager's registry of credential descriptions (off, as on stock Android).

</details>

<details>
<summary><b>Google Play services (microG)</b></summary>

Droiduin Hub's **Components** page downloads and installs [microG](https://microg.org)'s Services and Companion, free stand-ins for Google Play services and the Play Store. They come from microG's own releases, checked against their pinned checksums and microG's signing certificate. A notice first explains what microG is, and that it registers your computer with Google only if you turn on the Google device check afterwards.

- **Finding microG:** apps that look for Google Play services find it, even apps that don't declare it in their manifest's `<queries>`, as on a phone. Droiduin shows them Google's signature for this microG only (as Android ROMs with signature spoofing do), never for another package or another copy. Only the Hub can install packages under these names.
- **What runs:** microG's settings and Self-Check open (signature spoofing and both packages pass). Apps reach microG's services through Google's client protocol, with microG started in the background when an app binds it, and read its Gservices settings. Apps can use Android's `com.android.location.provider` library (microG requires it), but the location providers they make with it don't feed other apps' locations: apps get theirs from your desktop.
- **Accounts:** apps share accounts through Droiduin's account manager, as on Android. It keeps passwords and tokens in your desktop's keyring (GNOME Keyring, KDE Wallet or KeePassXC; a file only you can read when there is none). While microG is installed, the Hub has a **Google Play services** page (also reached from microG's entry on the Components page) with your Google accounts, Remove and Add account (microG's own sign-in screen).
- **Google device check:** a switch on that page, off by default. Turning it on turns on microG's DroidGuard and SafetyNet (microG then downloads and runs Google's device-checking code when an app asks for a check) and its device registration (microG registers your computer with Google as a device, at once and from then on, and gets an Android ID). Turning it off turns all of that off again. Apps such as YouTube ask for this check to keep playing. `droiduin microg device-check on|off` does the same from a terminal.
- **Tested only against a local stand-in for Google:** signing in, Play license checks (through microG's Companion) and the device check. Whether Google's own servers accept them, and whether YouTube then keeps playing, is not confirmed yet.
- **Not done yet:** Google Sign-In in other apps, push messages, location and maps through microG.

</details>

<details>
<summary><b>Text-to-speech</b></summary>

Android's `TextToSpeech` speaks through your desktop's speech service (speech-dispatcher), shown to apps as the engine "Droiduin System voices" with that service's voices. It supports queued sentences, stopping, speech rate, pitch, volume and voice choice, and the per-sentence and per-word progress e-book readers use to follow along. It needs speech-dispatcher running (most desktops start it on demand); without it apps see no engine. It can't save speech to a file, since your desktop's service plays the sound itself.

A second engine, "Droiduin Natural voices" (Kokoro-82M: 28 English voices, American and British, run on your CPU from a separate download of about 200 MB), plays in the app itself. It can also save speech to a file and follows the app's volume; Droiduin shifts its pitch, which the model can't. Download, update and remove it on Droiduin Hub's **Components** page. The **Speech** page's "Get Natural voices" takes you there, and so do apps that ask to install voice data.

On the **Speech** page you choose the default engine and the voice, speech rate and pitch apps get when they don't set their own (as Android's text-to-speech settings do), with a button to listen to them. Natural voices appear there once downloaded. Apps that open Android's text-to-speech settings land on that page.

</details>

## Limitations

Not supported, yet or by design:

- **Apps whose native code exists only for ARM.** Droiduin runs native code for x86_64. ARM translation is experimental and off by default: installing an app with ARM-only native code is then refused with a message saying so, as Android refuses it, whether from the command line, the Hub or an app store. So is an app whose x86_64 native code is incomplete: some of its libraries exist for ARM only (its ARM code has libraries its x86_64 code lacks, or, when an app store delivers only the x86_64 split, that split has none of the libraries the app's code loads). Such apps, X among them, would crash. `droiduin inspect` shows the libraries per ABI, and `droiduin install --allow-missing-native` installs such an app anyway.
- **ARM translation is experimental.** The Hub's **Developer** page has an **Experimental** section with an **ARM translation** switch. It needs the ARM translation component, which has no download yet: turn the switch on, then build it on your computer with **Build ARM translation** on the Hub's **Components** page (the component is listed there only while the switch is on), or with `./install.sh --with-arm-translation` (a few minutes; see [Requirements](#requirements) for what the build needs). An archive built elsewhere (`bridge/package.sh`) installs with **Install from file…** there. With both, Droiduin still presents itself as an x86_64 device first (it lists `x86_64,arm64-v8a`), prefers an app's x86_64 libraries whenever they are complete, runs an app with 64-bit ARM (`arm64-v8a`) code only through the translator, and for an app whose x86_64 code is incomplete installs the missing ARM libraries beside the x86_64 ones and translates only those. If the two can't be mixed (a library of one needs a library the app has only for the other), all of the app's ARM code is translated, or the install is refused when neither set is complete. Translated code is slower and 32-bit ARM code is not translated. ARM-only games and apps from F-Droid built with Godot, LÖVE, libGDX, SDL, Bevy (Vulkan), Qt and libVLC reach their main screens, games at full frame rate; the ARM versions of the camera, MIDI and some other system libraries are still missing. An app installed this way doesn't start while the switch is off or the component is removed.
- **An app store's x86_64 download can be incomplete** (X's is: it holds one shared library, the rest exists for ARM only). Google Play picks one set of native libraries per device, the first of the device's ABIs the app has anything for, so a store offers Droiduin that x86_64 set and nothing else; Android devices with x86 processors get the same download. Droiduin refuses it and says so. With ARM translation on, install the app's ARM build instead: an `arm64-v8a` or universal APK file or bundle, or from a store app that lets you choose the device it presents to Google Play, set to an ARM-only device (Aurora Store has device spoofing for this; not yet tested with Droiduin).
- **Google Play services features that need Google's servers:** Google Sign-In in apps, Firebase push messages, Google Maps and location aren't done yet. Signing in to Google through microG and Play license checks are done but untested against Google's real servers.
- **Play Integrity and SafetyNet** checks aren't expected to pass. microG's Google device check can be turned on in the Hub, but it is untested against Google's servers.
- **DRM-protected video.**
- **X11 sessions.** Droiduin needs a Wayland desktop.
- **ARM64 Linux** and other non-x86_64 hosts. They are planned, but not a priority yet.

## How it works

```mermaid
flowchart TB
    apk["📦 Android app (.apk)"]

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

1. **Install.** Android apps are written for Android's own virtual machine. Droiduin's translator rewrites the app's code into standard Java bytecode, once, and saves the result. It also unpacks the app's resources and icons and adds the app to your desktop's menu.
2. **Run.** Droiduin starts the regular OpenJDK Java runtime, loads the translated app, and loads Droiduin's own version of Android's framework, the `android.*` APIs every app is built on. A ready-made startup snapshot of Java and the framework, shared by all apps, makes the first start quick. A snapshot of the app itself, recorded on its second run and built in the background after it closes, makes later starts quicker.
3. **Draw, listen, play.** When the app draws a button, plays a sound or shows a notification, the framework hands the work to Droiduin's runtime, written in Rust. The runtime draws with Skia (the graphics engine Android and Chrome use) on your GPU, opens Wayland windows, reads your keyboard, mouse and touch input, plays audio through PipeWire, decodes and encodes video with your system's FFmpeg, and talks to your desktop's services over D-Bus.
4. **Native code.** Many apps ship parts written in C or C++. Droiduin has its own loader that runs these x86_64 libraries directly, translating Android's C library calls to Linux's.
5. **Web pages.** Apps that show web content get a real Chromium engine (CEF), kept in its own sandboxed process so a crash there can't take the app down. The Hub downloads it and keeps it up to date.
6. **Apps together.** When one app calls on another (a share, a service, an account), the call goes through a small Droiduin system service, started when needed. It plays Android's activity manager and account manager and checks what each app may do.

## Building from source

Building from source gets you the newest code. The source install lives in `~/.droiduin` beside your apps; don't keep it together with a package: `droiduin doctor` tells you when both are installed and which one runs.

### Requirements

- Linux on **x86_64** (64-bit Intel or AMD), with a **Wayland** desktop (GNOME, KDE Plasma, Sway, Hyprland, ...). Droiduin is developed and tested on x86_64 only.
- **JDK 25** or newer, with `javac` and `java` on your `PATH`. A source install runs apps on the JDK that `JAVA_HOME` names, else the one of `java` on your `PATH` (`DROIDUIN_JAVA_HOME` overrides both, and a package's own runtime). Apps started from the app menu look it up the same way, so set it for your whole desktop session, not only in a terminal.
- **Rust**, stable, through [rustup](https://rustup.rs).
- **Android SDK build-tools 36.0.0**, for the `aapt2` tool that builds Android's system resources. The build looks in `~/Android/Sdk/build-tools/36.0.0/`; set `ANDROID_HOME` (or `AAPT2`) if yours is elsewhere. You can get it with Android Studio or the command-line `sdkmanager "build-tools;36.0.0"`.
- **Python 3**, to compile Android's hyphenation patterns at build time (without it, text hyphenates only at soft hyphens).
- The development packages of the libraries Droiduin links: PipeWire, Wayland, xkbcommon, fontconfig, FreeType, EGL, OpenGL and OpenGL ES, and `clang` with libclang (for PipeWire's bindings). [`packaging/deps.sh`](packaging/deps.sh) lists Ubuntu's names.
- The optional libraries of [Install](#install) (FFmpeg, libpulse, libfdk-aac).
- Only to build the experimental ARM translation component: **clang**, LLVM's tools (`llvm-ar`, `llvm-strip`), **make**, **zstd**, **git**, **curl** and **patch** (packages `clang llvm make zstd git curl patch` on Arch, Fedora, Debian and Ubuntu), Python 3 (above), and a network connection: the build downloads its pinned sources (about 50 MB) the first time. The build checks for them first and names what is missing. With a package installed, the Hub's **Build ARM translation** needs the same.

### Build and install

From a clone of this repository:

```sh
./install.sh
```

It builds Droiduin, installs it into `~/.droiduin`, and adds Droiduin Hub to your app menu. `./install.sh --with-arm-translation` then also builds and installs the experimental ARM translation component (the same as the Hub's **Build ARM translation**). Add `~/.droiduin/bin` to your `PATH` to use the `droiduin` command.

The first build downloads Android's API files, resources, fonts and hyphenation patterns from `android.googlesource.com` and caches them, so it needs a network connection.

### Updating

Pull the latest changes and run `./install.sh` again:

```sh
git pull
./install.sh
```

It replaces the old installation in place. Your installed apps and their data stay.

## Using Droiduin

### From the command line

```sh
droiduin install SomeApp.apk     # translate the app and add it to your app menu
droiduin install base.apk split_config.xxhdpi.apk  # an app delivered as split APKs
droiduin install SomeApp.apkm    # a bundle (.apkm, .apks, .xapk) of an app's APKs
droiduin inspect SomeApp.apk     # what installing would do, installing nothing (one `key value` line each)
droiduin run com.example.someapp # or just open it from your app menu
droiduin list                    # installed apps
droiduin stop com.example.someapp   # end a running app, even one that hangs
droiduin uninstall com.example.someapp   # add --keep-data to keep its data
droiduin accounts                # accounts apps added (type and name); `accounts remove <type> <name>`
droiduin microg device-check     # microG's Google device check: prints on or off; `device-check on|off` sets it
droiduin doctor                  # check the installation; `doctor --fix` repairs what it can
```

**Protection libraries.** Some apps and games ship a protection library (anti-tamper, anti-cheat or app shielding). Droiduin recognizes a few by their native library names when it installs or inspects an app (Google PairIP, NetEase Yidun, Supercell's anti-tamper, Tencent Legu, Bangcle and ijiami): `droiduin inspect` prints a `protection` line naming them, and the Hub shows a notice on the install prompt and the app's page. Running such an app in Droiduin may not be allowed by its terms of service; you are responsible for complying with them. Droiduin makes no guarantee that it works or that its use is permitted. Recognizing one changes nothing about how the app installs or runs.

**When part of an app can't be translated.** If the translator can't handle one of an app's methods, the app still installs: that method throws `java.lang.VerifyError` when called, with a message naming it and why (`droiduin: com.example.Foo.bar(I)V: ...`), and the rest of its class works. A class that can't be translated at all throws `VerifyError` when first used, then `NoClassDefFoundError`. Android does the same with code that fails its checks, and apps often never call that code. `droiduin install` prints a warning listing what wasn't translated, and the Hub shows it after the install; code an app loads while running logs the same warning in the app's log. If an app later crashes with one of these errors, please [report it](#reporting-a-problem).

### Droiduin Hub

Open **Droiduin Hub** from your app menu. Double-clicking an `.apk`, `.apkm`, `.apks` or `.xapk` file opens it too. In the Hub you can:

- **install apps:** the Hub first shows what you're installing, its version, whether it updates an installed app, what its native code runs as (built for PCs, ARM translated, a mix of both, or none; for a bundle, the parts picked for your PC), its permissions, a warning for an unsigned or tampered file or one signed by a different developer than the installed app, and a notice naming the protection library (anti-tamper or app shielding, such as Google PairIP) when the app ships one, since its terms of service may not allow running it outside a phone. It installs only once you confirm, and says up front when it can't (an app that needs ARM translation while it is off);
- **launch and force stop apps:** the Hub shows when an app is launching, running or has crashed, with the reason and its log. Sort, filter and view apps as a list or grid; apps that run translated ARM code have an **ARM** badge;
- **manage each app:** see its architecture (x86_64, ARM translated, mixed or none), the same protection library notice, its permissions (allow, allow privately, don't allow), its network access, and under **Advanced**, its memory limit (512 MB by default, as Android gives apps that ask for a large heap), what new permission requests get, and the custom location that apps allowed privately see;
- **control networking** on the **Networking** page: the connection your apps see (online or offline, Wi-Fi or Ethernet) and the VPN app that runs, each app's network access, IP block rules for all apps or one, DNS (Private DNS, custom DNS servers, blocked domains and blocklist subscriptions), proxies (Android's HTTP proxy and a SOCKS5 proxy for every app connection), and the activity log of what apps connect to and look up (off by default);
- **watch resources** on the **Monitor** page: CPU, memory and threads per app and per process with a one-minute graph, and storage with Clear cache, for all apps or only the running ones (measured only while the page is open);
- **change settings:** Android settings such as dark mode and font size, app window sizes, the title bar, the Back shortcuts and text-to-speech voices;
- **download extra components** on the **Components** page: the WebView engine, the Natural voices, Google Play services through microG (which then gets a page of its own for your Google accounts and its Google device check) and the experimental ARM translation component (listed once ARM translation is on in the Developer page; built on your computer, or installed from a file, for now). Downloads, updates and removal all happen there;
- **check the installation** on the **Diagnostics** page: it shows what `droiduin doctor` finds, with a **Fix problems** button for what it can repair and a link to the Components page for a missing component.

The Hub follows your dark mode and accent color, tinting its whole window with the accent unless you turn that off on its **Appearance** page.

### Where Droiduin keeps things

Everything Droiduin stores lives in `~/.droiduin`, apart from the menu entries and icons it adds to `~/.local/share`. A package installs Droiduin itself under `/usr/lib/droiduin` (the tarball: `/usr/local/lib/droiduin`), read-only; your apps, their data, caches, components and logs are in `~/.droiduin` either way, created the first time you use Droiduin.

## Reporting a problem

1. **Run `droiduin doctor`.** It checks your system (Java, Wayland, FFmpeg, PipeWire, libpulse, the sandbox, the keyring), the installation, the Hub's components and your installed apps, and says what to do about each problem. `droiduin doctor --fix` repairs what Droiduin can rebuild by itself, such as outdated menu entries and stale caches. It never deletes app data.
2. **Turn on full logs.** In the Hub, turn on **Full logs** for one app (its page, **Advanced**) or for all apps (Developer page). Or run the app with `droiduin run --log --verbose <package>`. Full logs turn themselves off after a day.
3. **Reproduce the problem**, then attach the app's log, `~/.droiduin/log/<package>.log`, to your report, together with the app's name and version and your Linux distribution and desktop. If the app crashed in native code, also attach `~/.droiduin/log/<package>.crash.txt` (the log names it on its `crash report:` line).

About the logs: the two runs before the latest are in `<package>.log.1` and `.log.2`, and nothing older than a week is kept. Only you can read them. Like Android's logcat, the log keeps little by default: the app's warnings and errors, Droiduin's start and exit lines and, when the app crashes or stops responding, the lines of every level that led up to it. Full logs keep every line the app logs and add Droiduin's own diagnostics (windows, input, frame timings, WebView page loads). `<package>.crash.txt` is the Java VM's report of the app's last native crash (the library and function it crashed in, its threads, registers and memory map); a later crash replaces it, and it is not filtered as the logs are below, so read it before you share it.

Passwords and sign-in tokens (authorization headers and cookies, Google and OAuth tokens, fields named like `password` or `token`) are blanked out before anything is written, and so is the name part of email addresses. Still, read a log before you share it. An app's logs are deleted when you uninstall it or clear its data.

## Contributing

Droiduin is open to contributions, and the easiest place to start is an app you want to run. [CONTRIBUTING.md](CONTRIBUTING.md) covers where to start, the code layout and how to test changes.

## AI disclosure

Droiduin is developed with substantial help from AI, under the maintainer's direction:

- **Implementation:** most of the code, tests and documentation are written by Anthropic's Claude, working in Claude Code.
- **Planning and review:** a coordinating Claude agent splits the work into tasks, reviews each change, and merges it only after the full test suite passes.

The maintainer decides what Droiduin does and how it behaves, makes the design decisions, and decides what goes into each release. Since 2026-11-23, commits written with AI carry a `Co-Authored-By` line that names the model.

## Credits

Created and maintained by [Allen Guarnes](https://github.com/allenguarnes).

Droiduin stands on the work of many people and projects. Their licenses and the notices they require are in [NOTICE](NOTICE), and for everything the release packages contain, in the packages' `THIRD-PARTY-NOTICES` file (written by `packaging/third-party.sh`).

### Built into Droiduin

- **[Android Open Source Project](https://source.android.com):** the Android API that Droiduin implements, the framework classes it ports, its system resources, its fonts (those its `fonts.xml` names: Roboto, Droid Sans Mono, the Noto fonts for serif, other scripts and emoji, and Cutive Mono, Coming Soon, Dancing Script, Carrois Gothic SC and Source Sans Pro), its hyphenation patterns (by the many authors of the TeX hyphenation patterns), and the libraries AOSP carries that Droiduin ports parts of: Apache HttpComponents' legacy HTTP client (The Apache Software Foundation), Bouncy Castle and the XmlPull API.
- **[OpenJDK](https://openjdk.org):** the Java runtime every app runs on; the release packages bundle [Eclipse Temurin](https://adoptium.net)'s build of it, from the Eclipse Adoptium project.
- **[Skia](https://skia.org)**, through [rust-skia](https://github.com/rust-skia/rust-skia): all drawing and text, with the libraries built into it: [HarfBuzz](https://harfbuzz.github.io), [ICU](https://icu.unicode.org), [libpng](http://www.libpng.org), [libjpeg-turbo](https://libjpeg-turbo.org), [libwebp](https://chromium.googlesource.com/webm/libwebp), [zlib](https://zlib.net), [Expat](https://libexpat.github.io), [Wuffs](https://github.com/google/wuffs) and [Vulkan Memory Allocator](https://github.com/GPUOpen-LibrariesAndSDKs/VulkanMemoryAllocator).
- **[Unicode CLDR](https://cldr.unicode.org)** and ICU's data: locale data (list and relative-time patterns, number symbols, index characters) and time zone data.
- **[SQLite](https://sqlite.org)** (public domain), through [libsqlite3-sys](https://github.com/rusqlite/rusqlite): Android's database API.
- **[hayro](https://github.com/LaurenzV/hayro)** (Apache-2.0/MIT): PDF page rendering (Android's PdfRenderer).
- **[GPUI](https://www.gpui.rs)**, [gpui-component](https://github.com/longbridge/gpui-component) and the [Lucide](https://lucide.dev) icons: Droiduin Hub's interface.
- **[Smithay Client Toolkit](https://github.com/Smithay/client-toolkit)** and [wayland-rs](https://github.com/Smithay/wayland-rs): windows and input on Wayland.
- **[xkbcommon-rs](https://github.com/rust-x-bindings/xkbcommon-rs):** keyboard handling, through the system's xkbcommon (below).
- **[Material Color Utilities](https://github.com/material-foundation/material-color-utilities)** (Apache-2.0): the dynamic color palettes, ported.
- **[misaki](https://github.com/hexgrad/misaki)** by hexgrad (Apache-2.0): English phoneme conventions and rules for the natural voices, ported.
- **[Chromium Embedded Framework](https://bitbucket.org/chromiumembedded/cef)**'s C API headers, from which Droiduin's `WebView` bindings are generated.
- **[Outfit](https://github.com/Outfitio/Outfit-Fonts)** by Rodrigo Fuenzalida and the Outfit Project Authors: the typeface of the Droiduin logo.
- The many Rust crates listed in `Cargo.lock`, and every project named in [NOTICE](NOTICE).

### Downloaded on request, not bundled

- **[Chromium Embedded Framework](https://bitbucket.org/chromiumembedded/cef)** and **[Chromium](https://www.chromium.org)**: the engine behind `WebView`. Droiduin Hub downloads the official CEF build and keeps its license and credits beside it.
- **[microG](https://microg.org)** by the microG Project Team (Apache-2.0): Google Play services for apps that need them; its APKs bundle Cronet (BSD-3-Clause), MapLibre Native (BSD-2-Clause), Conscrypt and OpenCV (Apache-2.0).
- **[Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M)** by hexgrad (Apache-2.0, in the [ONNX export](https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX) by onnx-community), run through **[ONNX Runtime](https://onnxruntime.ai)** by Microsoft (MIT) and [ort](https://github.com/pykeio/ort), with pronunciations from **[the CMU Pronouncing Dictionary](https://github.com/cmusphinx/cmudict)** (BSD-2-Clause): the natural text-to-speech voices.
- **[Berberis](https://android.googlesource.com/platform/frameworks/libs/binary_translation/)**, Android's binary translator (Apache-2.0), as maintained by the [Digitalis](https://github.com/DigitalisX64) project, with that project's builds of Android's ARM system libraries, [LLVM](https://llvm.org)'s libc++ and [{fmt}](https://fmt.dev): the experimental ARM translation component, built from source.

### Loaded from your system

- **[FFmpeg](https://ffmpeg.org):** audio and video decoding, encoding and muxing.
- **[Fraunhofer FDK AAC](https://github.com/mstorsjo/fdk-aac)** (Android's own AAC decoder): xHE-AAC audio.
- **[PipeWire](https://pipewire.org):** audio output and input; the PulseAudio client library (libpulse) for sound in apps' web pages.
- **[Wayland](https://wayland.freedesktop.org)**, your graphics drivers ([Mesa](https://mesa3d.org) or your GPU vendor's) through EGL, OpenGL and the [Vulkan loader](https://github.com/KhronosGroup/Vulkan-Loader), **[fontconfig](https://www.freedesktop.org/wiki/Software/fontconfig/)** and **[FreeType](https://freetype.org)**.
- **[xkbcommon](https://xkbcommon.org/)** and [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config)'s layout list: the desktop keyboard's layouts as the input method's languages.
- Your desktop's services: [xdg-desktop-portal](https://flatpak.github.io/xdg-desktop-portal/), [speech-dispatcher](https://freebsoft.org/speechd), [GeoClue](https://gitlab.freedesktop.org/geoclue/geoclue), your Secret Service keyring and [systemd](https://systemd.io)'s user services.

### Building and testing

- **[Rust](https://www.rust-lang.org)** and Cargo; a JDK's `javac`; [Python](https://www.python.org).
- The **[Android SDK](https://developer.android.com/tools)**'s build-tools (`aapt2`, `d8`, `dexdump`), and its emulator with an AOSP system image as the reference for the look-alike tests.
- **[cage](https://github.com/cage-kiosk/cage)** and [wlroots](https://gitlab.freedesktop.org/wlroots/wlroots), [Weston](https://gitlab.freedesktop.org/wayland/weston) and [KWin](https://invent.kde.org/plasma/kwin): headless compositors for end-to-end tests.
- [bindgen](https://github.com/rust-lang/rust-bindgen) and [Clang](https://clang.llvm.org) (the CEF bindings and the ARM translation build), [GoogleTest](https://github.com/google/googletest) and [QEMU](https://www.qemu.org) (its instruction tests), and [cargo-deny](https://github.com/EmbarkStudios/cargo-deny) (license checks).
- **[F-Droid](https://f-droid.org)** and the developers of the open-source apps the compatibility tests run, such as [OpenCalc](https://github.com/Darkempire78/OpenCalc), [LibreSudoku](https://github.com/kaajjo/LibreSudoku) and [Rank My Favs](https://github.com/dessalines/rank-my-favs); the full list is `tests/compat/apps.tsv`.

### Reference and related work

- **[Enjarify](https://github.com/google/enjarify)** (Google): a design reference for the dex translator's type inference. No code is used.
- **[Android Translation Layer](https://gitlab.com/android_translation_layer/android_translation_layer)**, a related project that also runs Android apps on Linux without an Android system. Droiduin uses none of its code.
- **[Waydroid](https://waydro.id)** and **[Anbox](https://anbox.io)**, which run a full Android system in a container, and Android Studio's and [Genymotion](https://www.genymotion.com)'s emulators, compared in [How it compares](#how-it-compares).

## License

Droiduin is licensed under the [Apache License 2.0](LICENSE). It includes code derived from the Android Open Source Project and other permissively licensed projects; see [NOTICE](NOTICE).

The Droiduin logo's mascot is modified from the Android robot. The Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the [Creative Commons 3.0 Attribution License](https://creativecommons.org/licenses/by/3.0/).

Android, Google Play, YouTube and Google Maps are trademarks of Google LLC. Droiduin is not affiliated with or endorsed by Google. Other names of products, apps and companies mentioned here are trademarks of their respective owners; they are named only to describe compatibility, and their owners do not endorse Droiduin.
