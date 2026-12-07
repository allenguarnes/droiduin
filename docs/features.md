# What works in Droiduin

The full list of what Droiduin supports, by area. The [README](../README.md#what-works) has a summary, and [Limitations](../README.md#limitations) lists what doesn't work yet.

- [Apps and compatibility](#apps-and-compatibility)
- [Windows and title bar](#windows-and-title-bar)
- [Graphics and looks](#graphics-and-looks)
- [Media](#media)
- [Desktop integration](#desktop-integration)
- [Text-to-speech](#text-to-speech)
- [Permissions and privacy](#permissions-and-privacy)
- [Sandbox](#sandbox)
- [Networking](#networking)
- [Installing apps](#installing-apps)
- [Apps working together](#apps-working-together)
- [Background work and alarms](#background-work-and-alarms)
- [Password managers](#password-managers)
- [Google Play services (microG)](#google-play-services-microg)
- [ARM translation (experimental)](#arm-translation-experimental)

## Apps and compatibility

- **Target:** Android 15 (API level 35). Apps built with classic Android views and with Jetpack Compose both run.
- **Compatibility test:** all 49 open-source F-Droid apps in our test start and draw their main screen: calculators, note-taking apps, music players, podcast and radio apps, file managers and more. Some larger apps are checked end to end, such as the e-book reader Moon+ Reader Pro.
- **Native code:** x86_64 libraries run directly, through Droiduin's own loader. ARM-only native code needs [ARM translation](#arm-translation-experimental).

## Windows and title bar

- **Window sizes:** apps open at a default size you choose in the Hub and remember their last size. A size mode (automatic, resizable, a locked size or a locked ratio) applies to all apps, and each app can override it; one button resets every app's own mode and size. The sizes and ratios offered, in the Hub and in the title bar's size menu, are lists you can edit.
- **Resizing:** dragging the window's edge resizes it live. Choosing a size in the title bar's size menu restarts the app at that size and keeps its place, as Android's per-app aspect ratio setting does (an app that ends its own process on restart, as Unity games do, is started again from its launch screen). Screens made for one orientation keep their shape, with bars only when the desktop holds the window at another size (maximized, tiled). Where the desktop holds every window's size (Hyprland), dragging an edge still gives the size you drag to, without bars.
- **Dialog-first apps:** an app whose first screen is a small dialog opens in a window of that size, and in a normal window once it leads to the full app.
- **Large screens:** apps built with Jetpack WindowManager get Android's window extensions library, as on a tablet or foldable. Apps that show two activities side by side (Activity Embedding: a list and its details, for example) do so in one window when it is wide enough, and show one again when it gets narrower. Apps see their correct window size and, normally, no fold.
- **Foldable preview:** the size menu can turn on a Pixel Fold-style inner screen with a hinge down the middle, flat or half-opened, to see how an app looks on a book-style foldable. It is never remembered; turning it off or choosing a size mode returns the window to normal.
- **Floating windows:** apps that draw over other apps (floating video players, chat heads) get windows of their own that stay open after the app's main window closes. "Display over other apps" is always allowed, since any desktop window can sit over others. Wayland gives apps no way to keep a window on top; your desktop's window menu can.
- **Starting window:** apps open at once with their splash screen or theme background, as on Android, until their first frame.
- **Title bar:** Droiduin draws its own title bar, colored to match the app, with a Back button, a size menu (size modes, locked ratios, Foldable preview, Mouse or Touch input, Rotate, App info) and the window buttons. The Hub can switch to your desktop's own title bar, or force Droiduin's on desktops that insist on their own (Hyprland, which draws none).
- **Back:** also Esc, Alt+Left, the mouse's back button and a two-finger swipe to the left on a touchpad, each switchable in the Hub.
- **Touch input:** a per-app switch (Hub, or the title bar's Input menu), off by default, makes the left mouse button a finger on a touchscreen, for touch-only games: clicks are taps and drags are swipes. Other buttons, the wheel and the keyboard are unchanged.
- **Closing:** closing a window quits the app, as removing it from Android's recents does. An app that doesn't close or stops responding gets a Wait / Force quit prompt.

## Graphics and looks

- **Like an Android 15 phone:** an app should look exactly as it does on a phone of the same size and density. Much of what apps show is AOSP's own code: text (TextView, Minikin's line breaking and hyphenation, text selection and its toolbar), toolbars, lists, scroll views, window decorations, dialogs, ripples and Android 12+ toasts. Text is measured with the fonts Android ships. A test harness compares apps with a stock Android emulator, and any difference is treated as a bug.
- **Drawing:** views draw through render nodes, with Android's shadows and drawing order, on your GPU (Vulkan, or OpenGL as a fallback). Animations, vector graphics and custom fonts work.
- **Games:** OpenGL ES and Vulkan games run through Droiduin's native-code loader.

## Media

- Audio playback and recording, through PipeWire.
- Android's audio effects: equalizer and its presets, bass boost, virtualizer, loudness enhancer, reverb, visualizer.
- Video and audio decoding and encoding through your system's FFmpeg, with the encoders its build has. Hardware encoders (NVENC, Vulkan Video, VA-API, Intel QSV) are used first when they actually encode on your GPU.
- Hardware video decoding (H.264, HEVC, VP9, AV1 through VA-API or NVIDIA's NVDEC), only where it was measured to work on your machine and only where it pays. A video shown in a `SurfaceView` is decoded on the GPU and handed to the compositor without a copy, when the compositor takes the GPU's buffers and can be told the video's colours (the `wp_color_representation` protocol; without it only BT.601 video goes this way). A video shown in a `TextureView` is decoded on the GPU and drawn by Droiduin's renderer straight from the decoder's memory, when the window is drawn with Vulkan or GL and your machine was measured to draw such frames with the right colours. A video an app's own OpenGL code samples through a `SurfaceTexture` is decoded on the GPU and sampled straight from the decoder's memory too, when your machine was measured to sample such frames with the video's colours (on NVIDIA that leaves full-range video to software). Where the GPU's decoder takes long to start (about half a second on NVIDIA, against a few hundredths of a second with AMD's and Intel's Mesa drivers), a video on screen whose decoder is not ready starts in software at once and moves to the GPU at its next key frame (with HEVC also one that opens a group of pictures, whose leading pictures software still decodes, so no frame is lost); Droiduin starts the GPU's decoder in the background as soon as an app shows signs of playing video, never at app start. A video an app reads back as buffers moves to the GPU after its first few seconds, when reading frames back was measured faster than software on your machine (short jobs like thumbnails stay in software). Everything else (video in an `ImageReader`, on a compositor that can't take the frames, or sampled by an app's OpenGL that can't take them) is decoded in software, because copying frames back from the GPU costs more than decoding them on the CPU. Apps see a hardware decoder listed first for the types your GPU decodes, with the picture sizes and frame rates measured here, and the software decoder after it. On an NVIDIA GPU the copy-free path needs the VA-API driver for NVIDIA (`libva-nvidia-driver` on Arch Linux, `nvidia-vaapi-driver` on Debian and Ubuntu); without it, video on screen is decoded in software.
- Writing MP4, WebM, 3GP and Ogg (MediaMuxer, MediaRecorder).
- Video playback (MediaPlayer, VideoView).
- xHE-AAC audio through your system's libfdk-aac.
- Media controls on your desktop.

## Desktop integration

- **App menu:** adaptive icons as rounded squares; app shortcuts as menu actions. Shortcuts an app pins ("Add to home screen") become menu entries of their own once you confirm; they update and hide as the app changes them, and the app's page in the Hub lists them with a Remove button.
- **Notifications, clipboard, location** (GeoClue), **dark mode, accent color and font size**.
- **Input methods:** IBus and Fcitx (not yet in in-app web pages).
- **Screen readers** through AT-SPI.
- **File types:** an app is offered for its file types only while no other program on your desktop opens them, or when you turn on **Open supported files** on its page in the Hub. It never becomes your default.
- **Links:** a link opens in the Droiduin app that accepts its address. A web link opens in an app only if its site confirms that app (Android's App Links) or you chose that app for the site under **Open by default** in the Hub; otherwise it opens in your desktop's program. The Hub sets the default for links several apps accept.
- **Files and folders:** opening, saving and picking folders go through your desktop's file chooser (Android's document picker). An app keeps access only to what you picked; the Hub lists it per app with a Remove button.
- **Printing** through your desktop's print dialog (Android's print APIs, WebView pages included).
- **Camera:** your webcam through Android's camera APIs (Camera2, which CameraX uses, and the older Camera), via your desktop's camera portal, with autofocus when the webcam has it. Allowed privately, apps see a placeholder picture; a PC without a webcam still offers that placeholder camera, as every phone has one.
- **Network status:** apps see the PC's real connection (Ethernet, Wi-Fi, a VPN, or offline) and its changes. Wi-Fi shows as on when the PC has a wireless adapter that isn't switched off; only apps allowed your location see the network's name. Connections are always reported as unmetered. Apps' network security settings apply as on Android: apps made for Android 9 or later use unencrypted `http://` only where they say so, and their own trusted certificates and pins are enforced (not yet inside in-app web pages).
- **Per-app languages:** an app can follow the desktop language or use its own, chosen in the app (Android 13+) or on its page in the Hub. The choice is kept and applies right away.
- **Web content:** `WebView` through Chromium, in a sandboxed process of its own, with WebGL and WebGPU on your GPU (none without one, as on Android). The Hub downloads the engine and keeps it up to date.

## Text-to-speech

Two engines, chosen on the Hub's **Speech** page:

- **Droiduin System voices** speak through your desktop's speech service (speech-dispatcher), with its voices. They support queued sentences, stopping, speech rate, pitch, volume, voice choice, and the per-sentence and per-word progress e-book readers use to follow along. speech-dispatcher must be running (most desktops start it on demand); without it apps see no engine. This engine can't save speech to a file.
- **Droiduin Natural voices** (Kokoro-82M: 28 English voices, American and British) run on your CPU inside the app, from a separate download of about 200 MB on the Hub's **Components** page. They can save speech to a file and follow the app's volume; Droiduin adds pitch control, which the model lacks. The Speech page's **Get Natural voices** and apps that ask to install voice data lead to the download.

The Speech page also sets the default voice, rate and pitch for apps that don't set their own, with a button to listen to them. Apps that open Android's text-to-speech settings land there.

## Permissions and privacy

- **Permissions:** Android's runtime permissions, managed per app in the Hub. Taking one back stops the app, as on Android.
- **Allow privately**, the default answer: the app works as if allowed, but gets stand-in data you control instead of yours: a place you pick instead of your location, silence instead of the microphone, a placeholder picture instead of the camera, and storage, a calendar, contacts and a call log of its own that no other app sees. You can instead choose to be asked each time, or to deny new requests. Apps that ask Google Play services (microG) for their location never get more than their own answer gives: with microG at Allow privately they get the stand-in place; with microG allowed your real location, only apps you set to Allow get it, and apps at Allow privately get no location from microG. The Hub warns before you allow microG your real location.
- **Calendar, contacts and call log:** **Allow** shares Droiduin's own calendar, address book or call log with your other allowed apps (never your desktop's calendars or contacts); **Allow privately** gives the app its own. Switching keeps both, and the app's page in the Hub can move its data from one to the other (the shared call log belongs to no app, so all of it moves).
- **Prompts outside the app:** permission requests, the account chooser and other confirmations (an app installing another app, using an account another app added, adding a shortcut to your menu, a password manager becoming your autofill service) open in a Droiduin window outside the app, so the app can't answer them for you.
- **Keys:** Android's app keystore (`AndroidKeyStore`) keeps each app's keys in its own data folder. They aren't backed by secure hardware; the sandbox and file permissions protect them.
- **Accounts:** apps share accounts through Droiduin's account manager, as on Android. Passwords and tokens are kept in your desktop's keyring (GNOME Keyring, KDE Wallet or KeePassXC; a file only you can read when there is none).
- **Device identity:** apps see a Droiduin device by default. For apps that only work on phones they recognize (some app stores), the Hub can present a real phone (Google Pixel 9, Samsung Galaxy S24, OnePlus 13), per app or as the default. This is opt-in, changes only the device name and build details apps read, and doesn't pass Play Integrity or other hardware attestation.

## Sandbox

Each app runs in a sandbox of its own. It needs Linux 5.12 or newer and unprivileged user namespaces; where the system turns them off (for example Ubuntu's AppArmor restriction, which the `.deb` package's AppArmor profile lifts for Droiduin), or the sandbox can't be set up for another reason, an app doesn't start: it never runs unsandboxed without your say. The error, a desktop notification (when you started it from the app menu) and the app's page in the Hub say why; the Hub marks it **Didn't start**, not crashed, and its **Show Full access** button goes to the switch. A per-app **Full access** switch (on the app's page, under Special access) turns the sandbox off; an app with it on starts there too, with your full access.

- **Files:** an app sees only its own files (its installed code read-only, plus the code of add-ons it can see), not your home folder. Apps you allow photos, media and files see the folders you share: by default Downloads, Documents, Pictures, Music and Videos; the Hub lets you pick other folders or none. Their media libraries (Android's media store) list what is in those folders and stay current. Apps allowed privately see only their own storage there, and denied apps see only what they saved themselves. An app can add files to your folders and change or delete what it added, never your other files. A file you open with an app is passed in on its own.
- **What apps see of your PC:** Android's paths (`/storage/emulated/0`, `/data/user/0/<app>`), not where files really are; an Android-style environment and user name; a machine ID of their own. Shared storage starts with Android's standard folders (Download, DCIM, Pictures, Music and the others). The rest of the system is read-only, and its logs and your programs' crash dumps are hidden. The system calls Android blocks for apps (mounting, kernel keyrings, `io_uring` and the like) are blocked. Droiduin's own helpers that read app-written data or APK contents (icons at install, the startup snapshot, album art for media controls) run confined too.
- **Known limits:** an app that reads its own `/proc/self/exe` or raw memory map learns where the `droiduin` program is installed. With a package that is `/usr/lib/droiduin`, which says nothing about you; with `install.sh` or a build from source it is a path in your home folder, which has your user name. On a system without unprivileged user namespaces, Droiduin's own install-time helpers (icons, the startup snapshot) run unconfined, with a warning.
- **Desktop:** an app talks over D-Bus only to the services it uses (notifications, media controls, accessibility, the settings portal; location only when allowed). Where your desktop supports Wayland security contexts (KDE, wlroots compositors, Hyprland, niri), apps get none of its privileged features (screen capture, typing into other windows, reading the clipboard in the background); elsewhere the Hub warns.
- **Audio and camera** go through restricted PipeWire connections: an app plays its own sound, records the microphone and sees the camera only when you allow it, and never reaches other apps' audio, your other devices or their volume.
- **Network:** see [Networking](#networking).

## Networking

All of this is on the Hub's **Networking** page (and each app's page). None of it applies to apps with **Full access**.

- **Network access:** apps reach the internet and your local network only with Android's INTERNET permission, and never your PC's own services (loopback and its addresses); on your PC they reach only their own and other Droiduin apps' servers and an HTTP proxy you set. Raw and other unusual socket types are refused. Apps see only a generic `wlan0` interface (plus `tun0` under a VPN app) and the host name `localhost`, never your real interfaces or hardware addresses.
- **Per-app switch:** take an app's network access away, as GrapheneOS's Network permission does: the app stops if it runs, then can't connect anywhere. Turning it back on applies at once. Apps without the INTERNET permission have no network and no switch.
- **Block rules:** an IPv4 or IPv6 address or range, optionally only TCP or UDP and a port or port range, for all apps or one. Connections to a blocked address fail at once ("no route to host"), UDP sends included, also under a VPN app. Changes reach running apps at once.
- **DNS:** every lookup goes through Droiduin's own resolver (one per running app, inside its sandbox), so these settings hold for all apps (in-app web pages aren't tested with it yet). Changes apply at the next lookup. Apps on Linux older than 5.14 use your PC's DNS directly instead.
  - **Private DNS** as on Android: *Automatic* (default) uses DNS over TLS when your DNS servers offer it; a *provider host name* (such as `dns.google`) sends every lookup encrypted to that provider only, checked against your system's trusted certificates, and fails when it can't be reached; *Off* sends lookups unencrypted.
  - **Custom DNS servers** replace your PC's.
  - **Blocked domains** (a name, or `*.example.com` for it and every name under it) and **blocklist subscriptions** (hosts or plain-domain lists at an `https://` address, downloaded and refreshed daily by the Hub, never by apps) answer `0.0.0.0`, also for names reached through an alias (CNAME), for every app except those you exempt.
  - Apps that query a DNS server directly (port 53, or DNS over HTTPS or TLS, as some browsers do) bypass these settings, though not the block rules.
- **HTTP proxy:** Android's (a Wi-Fi network's *Manual* proxy: host, port, bypassed hosts). Apps that use the system proxy (`HttpURLConnection`, most HTTP libraries) connect through it; apps that ignore it connect directly, as on Android. Running apps see a change at once, in-app web pages (not tested yet) at the app's next start. The proxy may run on your PC itself (such as `127.0.0.1:8080`). Proxy auto-config (PAC) URLs aren't supported.
- **SOCKS5 proxy** (off by default, optional user name and password that apps can't read): carries every TCP connection your apps make, including a VPN app's own connection, but not traffic inside a VPN tunnel or to your PC itself. Apps don't need proxy support. When it can't be reached or refuses, connections fail rather than bypass it. Since SOCKS5 carries only TCP, **Block traffic the proxy can't carry** (on by default) refuses UDP and ping traffic (calls, QUIC, games); apps usually fall back to TCP. DNS lookups still go out directly.
- **Activity log** (off by default, for all apps or one): each app's connections and UDP sends (address, port, protocol, host name, whether allowed, blocked, refused or failed, and whether through a VPN app or the SOCKS proxy) and its DNS lookups, with repeats counted. It stays on your PC in `~/.droiduin/data/system/netlog/`, readable only by your user and never by apps, which can't tell they are logged. Entries are kept 7 days, at most 2000 per app. From the log you can block an address for that app or a domain for all apps, show only blocked entries and clear it; turning the log off deletes what it recorded.
- **VPN apps** (Android's `VpnService`) cover only Droiduin apps, as on a phone they cover only the phone's apps: the apps a VPN app chooses (all but itself by default) use its tunnel and DNS servers, while the rest of your PC's traffic is untouched. No root needed; the tunnel lives in a network space of Droiduin's own. Needs Linux 5.14 or newer. You allow each VPN app once; one runs at a time. Local-VPN ad blockers (DNS filters) work; hosts-file ad blockers need root on Android and don't. A Private DNS provider still applies under a VPN, as on Android, so DNS-filtering VPN apps don't see those lookups; the Hub warns. Always-on VPN and blocking connections without a VPN aren't available yet. Without a Droiduin VPN app, your PC's own VPN covers Droiduin apps as it covers any program. In-app web pages aren't tested through a VPN yet.

## Installing apps

- **Formats:** single APKs, split APKs (a base plus splits, as Google Play delivers them) and bundle files: `.apkm` (APKMirror), `.apks` (SAI, bundletool) and `.xapk` (APKPure, with its OBB expansion files). Droiduin picks the x86_64 native code split and every density and language split. Older, encrypted `.apkm` files aren't supported.
- **Where from:** the command line, the Hub (double-click a file), or an app store running in Droiduin, such as Aurora Store.
- **Signatures:** checked as Android checks them (v1 to v3.1, key rotation included). An APK whose signature doesn't verify doesn't install, and an update signed by anyone other than the installed app's developer is refused. Unsigned APKs, such as your own test builds, still install; the Hub warns that nothing proves who made them.
- **Overriding a refusal**, for one install only:
  - `--as-unsigned`: install a file whose signature doesn't verify (a modded APK) as unsigned, so it claims no developer's identity, updates or permissions;
  - `--replace-signers`: replace an app with an update signed by someone else and keep its data, accounts and permissions, which a look-alike app could steal;
  - `--allow-missing-native` (command line only): install an app whose x86_64 native code is incomplete; it crashes if it loads a missing library.

  In the Hub, each signature override takes a risk notice and a second confirmation. Apps installing other apps never get these overrides, and only the Hub's Components page installs microG's packages.
- **Protection libraries:** Droiduin recognizes a few anti-tamper, anti-cheat and app-shielding libraries by name (Google PairIP, NetEase Yidun, Supercell's anti-tamper, Tencent Legu, Bangcle, ijiami). `droiduin inspect` prints a `protection` line naming them, and the Hub shows a notice. Running such an app outside a phone may break its terms of service, which you are responsible for; Droiduin makes no guarantee that it works or is permitted. Recognizing one changes nothing about how the app installs or runs.
- **Code that can't be translated:** the app still installs. A method the translator can't handle throws `java.lang.VerifyError` naming it and why (`droiduin: com.example.Foo.bar(I)V: ...`) when called, and the rest of its class works; a class that can't be translated throws `VerifyError` on first use, then `NoClassDefFoundError`. Android does the same with code that fails its checks, and apps often never call it. `droiduin install` and the Hub list what wasn't translated, and code loaded at run time logs the same warning. If an app crashes with one of these errors, please [report it](../README.md#reporting-a-problem).

## Apps working together

- **Between apps:** an app can use another installed app's exported services (bind, start, stop), broadcast receivers (ordered broadcasts included), content providers (queries, changes and files, with their permissions and per-item grants) and activities with results, and send its `PendingIntent`s, as Android allows. Content observers see other apps' changes to providers they may read. Apps see other installed apps only as Android 11+ allows.
- **Add-ons:** an app can install packages through Android's PackageInstaller once you turn on its **Install other apps** switch in the Hub (Mihon's source extensions, for example). Droiduin asks you the first time it installs a new package; updates of what it installed don't ask. Add-ons get no menu entry. An app can open another app it sees (an app store's **Open** button) and uninstall the apps it installed after you confirm.
- **Calendar Storage and Contacts Storage** come with Droiduin: one calendar store and one address book (with the call log) shared by the apps you allow calendar, contacts or call log access (not privately; see [Permissions](#permissions-and-privacy)). They have repeating events and reminders, and contacts joined across accounts, searchable, with photos; sync apps such as DAVx5 can fill them. They are installed when first needed, and offered for removal, with their data or not, when you uninstall the last app using them.
- **VPN apps and password managers:** see [Networking](#networking) and [Password managers](#password-managers).

## Background work and alarms

- **Starting in the background:** an app that isn't running starts without a window for what another app asks of it, or when one of its alarms goes off (reminders, timers, scheduled syncs). It ends once it has nothing left to do.
- **Background caching** (Hub → **Developer**, off by default) keeps such apps ready for a while instead, as a phone caches recently used apps, so they start again instantly. It costs the memory of a whole Java runtime per app: by default up to four apps for ten minutes each, none when free memory runs low.
- **Alarms** go off as on Android: inexact ones (most) within their window, batched with others. Apps you haven't used for a while get fewer, as Android's App Standby allows: no limit within 12 hours of last use, then 10 an hour, 2 an hour after a day, 1 an hour after two days, 1 a day after eight. Alarm clocks, allow-while-idle exact alarms of apps with the exact-alarm permission, and Droiduin's own components are exempt.
- **Background activity** (an app's Hub page, on by default; Android's "Allow background usage"): turned off, nothing starts the app by itself (alarms, push messages, broadcasts, other apps' service starts); what it scheduled waits until you open it. Once its last window closes, all its processes end within about ten seconds.
- Force stopping an app, clearing its data or uninstalling it cancels its alarms. Alarms survive a Droiduin update.
- **At login**, apps that ask are told the device started, as on a phone, so they can set their alarms again, one app at a time. An app never opened since install, or force stopped, is left alone until you open it (Android's stopped state).
- **Services** an app started for itself stop a minute after it's no longer in use (as on Android 8+), unless it shows an ongoing notification (a music player, a download).

## Password managers

Android's autofill works between apps, so any password manager with an Android autofill service can fill your other apps' sign-in forms. KeePassDX (from F-Droid) is checked end to end; Bitwarden, Proton Pass and others use the same framework but are untested.

- **Choosing one:** the Hub's **Passwords & passkeys** page lists the installed apps with an autofill service; one serves every app, none by default. A password manager can also ask from its own screens ("Set as autofill service"); Droiduin then asks you in a dialog outside the app.
- **Filling:** entering a sign-in field shows the password manager's logins; picking one fills the username and password, highlighted as on Android. A locked login opens its unlock screen first. When you sign in with new or changed details, it offers to save them.
- **The list window:** on Android the list shows under the field. Here it is a window of the password manager's own, placed by your desktop (Wayland lets no app place another app's window); the save prompt too. The app being filled can't read or click either.
- **What the password manager sees:** only the form you are filling, while you fill it, with the app's real package name. What you typed is left out until you choose to save. Droiduin's own windows and the Hub are never filled.
- **Passwords and passkeys (Credential Manager):** apps that sign in with Android 14's Credential Manager (directly or through androidx.credentials) get passwords and passkeys from the password managers you turn on under **Passwords, passkeys & accounts** on the same page: any number, one primary, none by default. A password manager can ask to be turned on; Droiduin asks you first.
- **Picking a sign-in:** entries from the turned-on password managers (saved sign-ins, an "unlock" for a locked vault) show in a selector of Droiduin's own, outside the app, which can't read or click it. The app gets only the sign-in you pick, handed over by the password manager from its own screen. Creating a passkey or saving a password works the same way. Cancelling gives the app Android's "user cancelled", and having nothing to offer gives "no credentials".
- **Who is asking:** the password manager learns the asking app's real package name and its signing certificate as verified at install, which it checks against a website's Digital Asset Links before handing out a passkey. The cryptography is the password manager's own. Checked end to end with test apps; KeePassDX's passkey provider answers and opens its passkey screen (a full passkey sign-in with a KeePassDX database is untested).
- **Not done yet:** keyboard suggestions (Android's inline suggestions), autofill in in-app web pages (WebView), passkeys for websites in browsers and in-app web pages (that needs a privilege no app has here), Credential Manager entries in the autofill list, credentials from another device, and Credential Manager's registry of credential descriptions (off, as on stock Android).

## Google Play services (microG)

The Hub's **Components** page installs [microG](https://microg.org)'s Services and Companion, free stand-ins for Google Play services and the Play Store, from microG's own releases, checked against pinned checksums and microG's signing certificate. A notice explains first what microG is.

- **Finding microG:** apps that look for Google Play services find it, even without declaring it in their manifest's `<queries>`. Droiduin shows them Google's signature for this microG only (as ROMs with signature spoofing do), never for another package or copy. Only the Hub can install packages under these names.
- **What runs:** microG's settings and Self-Check (signature spoofing and both packages pass). Apps reach microG's services through Google's client protocol, with microG started in the background when needed, and read its Gservices settings. Apps can use Android's `com.android.location.provider` library (microG needs it), but location providers made with it don't feed other apps: apps get their location from your desktop.
- **Google accounts:** while microG is installed, the Hub has a **Google Play services** page with your Google accounts, Remove and Add account (microG's own sign-in screen).
- **Google device check:** a switch on that page, off by default. On, microG runs Google's device-checking code (DroidGuard, SafetyNet) when an app asks, and registers your computer with Google as a device, getting an Android ID. Off turns all of that off. Apps such as YouTube ask for this check to keep playing. `droiduin microg device-check on|off` does the same.
- **Tested only against a local stand-in for Google:** signing in, Play license checks (through microG's Companion) and the device check. Whether Google's servers accept them, and whether YouTube then keeps playing, is not confirmed yet.
- **Location:** apps that ask microG for their location (Google's fused location) get it under the rule in [Permissions and privacy](#permissions-and-privacy): never more than their own answer gives. Tested with a stand-in for your desktop's location service.
- **Not done yet:** Google Sign-In in other apps, push messages. Maps through microG are untested.

## ARM translation (experimental)

Droiduin runs x86_64 native code. Apps with native code for ARM only need ARM translation, which is experimental and off by default. While it is off, such apps are refused with a message saying so, as Android refuses them, from the command line, the Hub or an app store.

- **Turning it on:** the Hub's **Developer** page, **Experimental** section, **ARM translation** switch. It needs the ARM translation component. With Droiduin's release packages, **Download** on the Hub's **Components** page (listed only while the switch is on) fetches it from the same GitHub release as the packages (about 4 MB), checks it against the SHA-256 and size the Hub carries, and installs it. A Hub built from source has no download: build the component on your computer with **Build ARM translation** on the Components page, `droiduin component build arm64-bridge`, or `./install.sh --with-arm-translation`. The build takes a few minutes; [Building](building.md#arm-translation) lists what it needs. An archive built elsewhere installs with **Install from file…** on the Components page.
- **How it runs apps:** Droiduin still presents itself as an x86_64 device first (`x86_64,arm64-v8a`) and uses an app's x86_64 libraries whenever they are complete. Apps with 64-bit ARM (`arm64-v8a`) code only run through the translator. For an app whose x86_64 code is incomplete, the missing ARM libraries are installed beside the x86_64 ones and only those are translated; if the two sets can't be mixed (a library of one needs one the app has only for the other), all of its ARM code is translated, or the install is refused when neither set is complete.
- **What works:** ARM-only games and apps from F-Droid built with Godot, LÖVE, libGDX, SDL, Bevy (Vulkan), Qt and libVLC reach their main screens, games at full frame rate. Translated code is slower, 32-bit ARM code isn't translated, and the ARM versions of the camera, MIDI and some other system libraries are still missing. An app installed this way doesn't start while the switch is off or the component is removed.
- **Incomplete x86_64 code:** some apps' x86_64 libraries are incomplete: the app has libraries for ARM that x86_64 lacks, or an x86_64 split from an app store has none of the libraries the app loads. X is one. Google Play gives a device one set of native libraries (the first of its ABIs the app has anything for), so a store hands Droiduin that x86_64 set only, as it would an Android device with an x86 processor. Droiduin refuses such an app and says so. With ARM translation on, install the app's ARM build instead: an `arm64-v8a` or universal APK or bundle, or from a store app set to present an ARM-only device to Google Play (Aurora Store's device spoofing; not yet tested with Droiduin). `droiduin inspect` shows an app's libraries per ABI, and `droiduin install --allow-missing-native` installs it anyway.
