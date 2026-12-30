# Security

What Droiduin isolates, what it doesn't, where it keeps secrets, and how to check a release. For what each setting does, see [Features](features.md#permissions-and-privacy); to report a vulnerability, see [SECURITY.md](../SECURITY.md).

> [!WARNING]
> The app sandbox hasn't had an outside security review. It limits what an app can reach, but don't rely on it to contain apps you don't trust.

## The app sandbox

Every app runs in a sandbox of its own (`crates/droiduin/src/sandbox/`), set up without root. It fails closed: if it can't be set up, the app doesn't start, unless you gave it [Full access](#full-access). It needs Linux 5.12 or newer and unprivileged user namespaces.

- **Namespaces:** each app has its own user, mount, PID, IPC, UTS (host name), network and cgroup namespaces. It sees only its own processes. Its processes drop their capabilities and set `PR_SET_NO_NEW_PRIVS`, so a setuid program gives them nothing.
- **Files:** an app sees its own data (`data/data/<package>` in `~/.droiduin`), its installed code (read-only), the code of other apps it may see, and a read-only view of the system. Your home folder and other apps' private data are hidden. Beyond that it gets only:
  - files and folders you pick in your desktop's file chooser, or open with the app. Only what you picked is shown, never the folder around it. The app can keep a pick for later; its page in the Hub lists those and can remove them;
  - with photos, media and files set to **Allow**, the folders you share (by default Downloads, Documents, Pictures, Music and Videos). See [the limits](#what-is-not-isolated).
- **Machine identity:** the app has its own machine ID and host name, and can't see your user name, other users, installed packages, system logs or hardware serials.
- **System calls:** a seccomp filter (`sandbox/syscalls.rs`) refuses calls such as mounting, kernel keyrings, `bpf`, `perf_event_open`, `userfaultfd` and loading kernel modules. It is a blocklist modeled on Android's, not an allowlist. The network filter also refuses `io_uring`.
- **Resource limits:** on systemd desktops, each app runs in a user scope (`sandbox/limits.rs`) with per-app memory caps (`MemoryHigh` / `MemoryMax`, scaled from host RAM) and a task cap (`TasksMax`, 4096 by default) so a runaway app doesn't freeze your desktop.
- **Desktop services:** D-Bus goes through a filter that allows only the services an app needs. The file chooser, permission dialogs and similar prompts run outside the sandbox, so the app can't answer them for you.
- **Web pages:** `WebView` content runs in Chromium's own sandbox, inside the app's. If Chromium's can't be set up, remote pages don't load.

### Network

An app's network sockets are made by a broker outside its sandbox (`sandbox/net/`, using `seccomp_unotify`), which checks each destination. On kernels whose Landlock can restrict UDP, Landlock backs those checks up.

- An app needs Android's INTERNET permission to reach anything, and you can take its network access away in the Hub.
- With access, it reaches the internet **and your local network**. There is no separate local network switch; to close it off, add a block rule for its address range. Rules cover an address or range, optionally with a protocol and ports, for one app or all.
- It can't reach services on your PC, apart from other Droiduin apps' servers, your DNS server and an HTTP proxy you set.
- Lookups go through Droiduin's DNS resolver, which applies your Private DNS and blocked domains (Linux 5.14 or newer). An app that brings its own DNS, such as DNS over HTTPS, bypasses domain blocking but not block rules.
- An Android VPN app gets its tunnel in a separate network namespace. It carries only the Droiduin apps it covers, never the rest of your PC's traffic.

More in [Networking](features.md#networking).

### Droiduin's own helpers

Some helpers outside the app sandbox read data an app controls. `droiduin confine` (`sandbox/confine.rs`) runs these without network access and with your home folder hidden: translating an APK's DEX code (`dex2class`), drawing an APK's icons, building an app's startup (AOT) cache, and re-encoding images an app hands to the desktop.

Two limits:

- Reading the APK's manifest, verifying its signatures and extracting its files during install still run as an ordinary program with your access.
- Where user namespaces aren't available, these helpers run unconfined, with a warning.

### Full access

**Full access**, on an app's page in the Hub, turns the sandbox off for that app from its next start. The app can then read and change everything you can, including your home folder and other Droiduin apps' data. It also gets:

- your real network, with none of Droiduin's network switches, block rules, DNS settings or VPN apps applying;
- your desktop's own D-Bus, Wayland and PipeWire connections, unfiltered. Its permission settings are then no barrier to native code.

The system call filter and `PR_SET_NO_NEW_PRIVS` stay on, but they don't protect your files.

A yellow **Unsandboxed** badge marks such an app in its title bar, on its Hub page and on the Hub's Monitor page. In a narrow window the title bar shows only the badge's warning sign, and there is no badge there when your desktop draws the title bar instead of Droiduin. Turning Full access off doesn't affect an app that is already running: restart it.

## What is not isolated

Droiduin is not a virtual machine. Apps are Linux processes running as your user, and they share with your desktop:

- **The Linux kernel.** A kernel vulnerability an app can reach could let it out of the sandbox. Keep your system updated.
- **The GPU and its driver.** Apps open `/dev/dri` (and NVIDIA's devices) directly, so driver bugs are within reach.
- **The Wayland compositor.** Where it supports security contexts, it withholds privileged features such as screen capture and typing into other windows. Elsewhere apps get your desktop's ordinary Wayland socket; the Hub's Privacy page warns about this.
- **PipeWire.** Apps talk to your PipeWire daemon over connections limited to playing their own sound, plus recording or the camera only when you allow it. A bug in the daemon is still within reach.

Also keep in mind:

- **Shared folders are writable.** Droiduin's Android framework lets an app change only the files it created there, but that rule runs inside the app's own process. Native code can get around it, so share only folders you would let the app change. **Allow privately** gives the app separate storage instead.
- **Apps can work together.** Apps you allow the same shared folders, calendar or contacts can pass data to each other, and apps can offer services to one another, as on Android.
- **Other programs on your PC** run as the same user and can read `~/.droiduin`. The sandbox protects your PC from apps, not apps from your PC.

**No hardware attestation.** Droiduin has no phone Trusted Execution Environment (TEE), no StrongBox and no Google hardware attestation root. For compatibility with apps that require platform-protected key storage, keys still report `isInsideSecureHardware()` as `true` and their security level as `SECURITY_LEVEL_TRUSTED_ENVIRONMENT`. That is a compatibility answer, not a hardware guarantee: the keys are software keys, protected as described below. Requests for StrongBox keys are refused. Play Integrity isn't expected to pass.

## Secrets and authentication

### App keys (Android Keystore)

An app's keys are in `.droiduin_keystore` in its data folder, encrypted with AES-256-GCM (the `DKS2` format) under a random key of that app's own. That key is kept in one of two places:

| Where | When |
|---|---|
| Your desktop's keyring (Secret Service: GNOME Keyring, KDE Wallet, KeePassXC) | By default |
| Sealed to your TPM 2.0 through `/dev/tpmrm0`, in `~/.droiduin/data/system/keystore-tpm/<package>.tpm` | When there is no Secret Service, or for new keystores with `DROIDUIN_KEYRING=tpm` |

- **When it isn't encrypted:** with neither available, or while the keyring is locked when an app first stores keys, the file is unencrypted, protected only by file permissions and the sandbox. It is encrypted when the app next changes its keys with a key available. TPM access often needs membership of a group such as `tss`.
- **What it protects against:** someone reading a copied file, a backup or the disk. It doesn't protect against the app itself, whose process holds the keys in memory, or against programs running as you with your keyring unlocked. The TPM sealing has no password, so any program that may use this TPM can open it.
- **Moving to another computer:** copying `~/.droiduin` doesn't copy the keyring, and a TPM-sealed key opens only on the TPM that made it. Affected apps can't read their keys until you clear their data. The same happens if you reset the keyring, clear the TPM or, with the keyring, move the folder to a different path. Export or sync what matters from inside the app first.

### Accounts

Passwords and sign-in tokens that apps store with Android's account manager go in your desktop's keyring. Without one, or with `DROIDUIN_KEYRING=file`, they are unencrypted in `~/.droiduin/data/system_ce/0/accounts.secrets`, which only your user can read and no sandboxed app sees. The TPM isn't used for these.

### Confirming it's you

When an app asks for your screen lock or fingerprint (`KeyguardManager`, `BiometricPrompt`), your desktop asks, outside the sandbox, and the app learns only the result:

- **Password:** Polkit's prompt, for the action `com.droiduin.authenticate`. The packages install it as `/usr/share/polkit-1/actions/com.droiduin.policy`. Where Polkit doesn't know that action, as when running from source, Droiduin uses `org.freedesktop.policykit.exec`, which normally asks for an administrator's password. Either way it only proves that someone authenticated; the app gains no privileges.
- **Fingerprint:** `fprintd`, once you have enrolled a finger.

Keystore keys that require user authentication (`setUserAuthenticationRequired(true)`) are supported when Polkit or `fprintd` is available, both for time-bounded validity windows and per-use `BiometricPrompt.CryptoObject` operations. As with other software keys, the check runs inside the app's own `AndroidKeyStore` provider rather than a hardware TEE.

## Privacy records and logs

- **Recent access**, on the Hub's **Privacy** page, shows the last time each app used your real location, camera, microphone, contacts or calendar. It keeps one time per app and kind, not a full history, and leaves out the stand-in data of **Allow privately**. It doesn't cover the clipboard, files or the call log. The app's own process reports these uses, so treat the list as information, not as proof.
- **Network activity** has its own log, off by default ([Networking](features.md#networking)).
- **App logs** in `~/.droiduin/log/` are readable only by you. Before a line is written, `redact.rs` blanks out what it recognizes as passwords, tokens, cookies and authorization headers, and the name part of email addresses. It works by pattern, so an unusual secret can slip through. Native crash reports (`<package>.crash.txt`) and output sent to a terminal aren't redacted. Read a log before you share it.

## Installing APKs

- **Signatures** are checked as Android checks them (v1 to v3.1). An APK whose signature doesn't verify is refused, and so is an update signed by someone other than the installed app's developer, except through a verified key rotation.
- **Unsigned APKs** install, with a warning in the Hub: nothing proves who made them.
- **Downgrades:** an app, such as an app store, can't replace an installed app with an older version. You still can, from the Hub or the command line; the Hub says it is a downgrade.
- **Reserved names:** microG's package names can be installed only through the Hub's Components page, and only if signed with microG's certificate, whose SHA-256 is pinned in Droiduin. Names of Droiduin's own system packages are reserved too.
- **Overrides:** `--as-unsigned` and `--replace-signers` skip a signature refusal for one install. Only you can use them, never an app. `--replace-signers` hands the installed app's data to whoever signed the new one ([Installing apps](features.md#installing-apps)).

A valid signature shows who signed an app, not that the app is safe.

## Verifying a Droiduin release

Download the package and `SHA256SUMS` from the [Releases page](https://github.com/allenguarnes/droiduin/releases) into one folder.

1. **Check that the download is intact:**

   ```sh
   sha256sum --check --ignore-missing SHA256SUMS
   ```

   This catches a damaged file. It can't catch a tampered release, since the checksums come from the same page.

2. **Check where it was built**, with the [GitHub CLI](https://cli.github.com):

   ```sh
   gh attestation verify <file> --repo allenguarnes/droiduin
   ```

   This checks a signed record that GitHub Actions built exactly this file in Droiduin's repository. To also require the release workflow, [`.github/workflows/release.yml`](https://github.com/allenguarnes/droiduin/blob/main/.github/workflows/release.yml), add:

   ```sh
   --signer-workflow allenguarnes/droiduin/.github/workflows/release.yml
   ```

The workflow attests the `.deb`, the Arch package, the release tarball, the ARM translation archive and `SHA256SUMS`. An attestation proves where a file came from, not that the code has no flaws.
