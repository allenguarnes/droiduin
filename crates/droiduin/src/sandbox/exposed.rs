//! What a sandboxed view shows of the host's system directories. `/etc`, `/var`, `/opt` and
//! `/sys` are each an empty tmpfs with only what the app's processes use bound back
//! read-only: [`ETC`] and [`VAR`] (each entry with the reason it is there), the `/opt` dirs
//! the host's graphics drivers and loader name ([`opt`]), and in `/sys` the CPUs, memory
//! settings, the GPUs, motion sensors, batteries and radio switches ([`shown`],
//! [`finish_sys`]). The rest, which no Android app sees and which tells one machine from
//! another (its users, ids, installed packages, services, logs, firmware and hardware
//! serials, disks, monitors), is not there.
//!
//! The covered dirs are among those the view hides, and what they show is bound in the view's
//! one pass by depth (`super::mounts`), so nothing shown covers a hide or the view's own
//! mounts under it, and nothing under another hidden dir is shown. Entries the host lacks are
//! skipped. Links on the way to an entry are copied as links, never followed by a bind, and
//! the way goes on from their target while that lies in the same covered dir, so distro
//! layouts keep resolving (Arch's `/etc/ssl/certs` into `/etc/ca-certificates`, Fedora's
//! into `/etc/pki`, NixOS's `/etc` into `/etc/static`) and a link can't make a bind show
//! what the tables don't name; targets elsewhere resolve in the view (`/usr` is visible, the
//! rest of a covered dir is not). `/usr` stays whole: the libraries, data and programs the VM
//! and natives load, as an app sees `/system`.
//!
//! The view's `/proc`, mounted fresh in the app's PID namespace, keeps what Android shows an
//! app (its own processes, memory, CPUs, its network namespace's `net`), but what names the
//! machine is covered when it is mounted ([`finish_proc`]): its disks, devices, sound cards,
//! the kernel's command line (the root file system's UUID) and modules, the GPUs' UUIDs and
//! the monitors' EDIDs NVIDIA's driver lists ([`PROC`]), the boot id, which an Android app
//! reads, has a stand-in of the run's own, and `version` and [`OSRELEASE`] are the device's
//! (`crate::device`). `cpuinfo` is the host's, as the CPU the app's code runs on is, but for
//! an app whose code all runs through the arm64 bridge, which reads its guest CPU's
//! (`crate::arm64_bridge::cpuinfo`).
//!
//! `/sys/fs/cgroup` is a cgroup2 mount of the app's own cgroup namespace (the caller made
//! one), rooted at the app's cgroup, so the host's units (the user's services and running
//! apps) stay out of sight. (The VM does not size itself by the cgroup's limits: it finds
//! the mount in its mount table, which an app process has left, `super::mounts`; its heap
//! limit is `run`'s `-Xmx`.)
//!
//! Spec: sysfs-rules (Documentation/admin-guide/sysfs-rules.rst), cgroup_namespaces(7),
//! proc(5); AOSP system/sepolicy/private/genfs_contexts and domain.te (the `/proc` files an
//! app may read).

use std::{
    fs, io,
    os::unix::fs::{FileTypeExt as _, MetadataExt as _},
    path::{Component, Path, PathBuf},
};

use super::mounts::{at, bind, bind_ro, mount, mountpoint, read_only_tree, sealed_tmpfs, tmpfs};

/// `/etc` entries shown (`*` ends the prefix of one component's name), and why.
const ETC: &[(&str, &str)] = &[
    ("ld.so.cache", "the dynamic loader's library index"),
    (
        "ld.so.preload",
        "libraries the host's loader puts in every process",
    ),
    ("nsswitch.conf", "glibc's name service order"),
    ("host.conf", "glibc's resolver options"),
    ("gai.conf", "getaddrinfo's address order"),
    ("services", "service names (getservbyname)"),
    ("protocols", "protocol names (getprotobyname)"),
    ("passwd", "covered by the app's own (identity)"),
    ("group", "covered by the app's own (identity)"),
    ("hosts", "covered by the app's own (identity)"),
    ("hostname", "covered by the app's own (identity)"),
    ("machine-id", "covered by the app's own (identity)"),
    (
        "resolv.conf",
        "a link to the resolver configuration, the app's own (identity)",
    ),
    (
        "localtime",
        "the time zone, a link into /usr/share/zoneinfo",
    ),
    ("timezone", "the time zone's name (Debian)"),
    (
        "mtab",
        "a link to /proc/self/mounts, which getmntent and libmount read",
    ),
    ("ssl", "the TLS trust store and OpenSSL's configuration"),
    (
        "ca-certificates",
        "the TLS trust store (Arch's /etc/ssl/certs links here)",
    ),
    (
        "pki/tls",
        "the TLS trust store and OpenSSL's configuration (Fedora)",
    ),
    ("pki/ca-trust", "the TLS trust store (Fedora)"),
    ("pki/java", "the JDK's trust store (Fedora)"),
    ("pki/nssdb", "NSS's shared certificate database (Fedora)"),
    (
        "crypto-policies",
        "the crypto policy OpenSSL and GnuTLS read (Fedora)",
    ),
    ("pkcs11", "p11-kit's modules (the trust store's module)"),
    ("gnutls", "GnuTLS's configuration"),
    (
        "java*",
        "a distro JDK's configuration and trust store, which its files link to",
    ),
    (
        "alternatives",
        "Debian's links for programs and libraries in /usr",
    ),
    ("fonts", "fontconfig's configuration (the WebView's fonts)"),
    ("xkb", "keyboard layouts the user added (xkbcommon)"),
    ("vulkan", "Vulkan drivers (ICDs) and layers"),
    ("xdg/vulkan", "Vulkan drivers and layers by XDG_CONFIG_DIRS"),
    ("glvnd", "EGL vendor libraries"),
    ("egl", "EGL external platforms"),
    ("drirc", "Mesa's driver options"),
    ("nvidia", "NVIDIA's driver profiles"),
    (
        "libva.conf",
        "VA-API's driver choice (FFmpeg's hardware video)",
    ),
    ("vdpau_wrapper.cfg", "VDPAU's configuration"),
    ("pipewire", "PipeWire's client configuration"),
    ("pulse", "PulseAudio's client configuration"),
    (
        "alsa",
        "ALSA's configuration (its PipeWire and PulseAudio plugins)",
    ),
    ("asound.conf", "ALSA's configuration"),
    (
        "mime.types",
        "file types by name (the JDK's probeContentType)",
    ),
];

/// `/var` entries shown, and why.
const VAR: &[(&str, &str)] = &[
    (
        "cache/fontconfig",
        "fontconfig's font cache (else rebuilt at every start)",
    ),
    ("lib/dbus/machine-id", "covered by the app's own (identity)"),
    ("run", "a link to /run"),
    ("lock", "a link into /run"),
];

/// `/sys` entries shown whole (`*` as in [`ETC`]), and why.
const SYS: &[(&str, &str)] = &[
    (
        "devices/system/cpu",
        "CPU count, topology and frequencies, as Android shows them",
    ),
    ("devices/system/node", "NUMA nodes (the VM's heap)"),
    ("kernel/mm/transparent_hugepage", "huge pages the VM uses"),
    ("kernel/mm/hugepages", "huge pages the VM uses"),
    (
        "firmware/acpi/platform_profile",
        "the power profile (PowerManager's power save)",
    ),
    (
        "module/nvidia*/initstate",
        "whether NVIDIA's kernel modules are loaded, which its EGL, Vulkan and CUDA libraries \
         check before they open the GPU",
    ),
    (
        "bus/iio/devices/iio:device*",
        "accelerometers and gyroscopes (SensorManager, `crate::sensors`): links to the \
         sensors' own dirs under /sys/devices, shown with them",
    ),
];

/// Classes shown as a dir per device with only these attributes (no device paths, serials or
/// models), and why.
const ATTRIBUTES: &[(&str, &[&str], &str)] = &[
    (
        "power_supply",
        &[
            "type",
            "scope",
            "online",
            "status",
            "capacity",
            "charge_now",
            "energy_now",
            "health",
            "technology",
            "temp",
            "voltage_now",
        ],
        "the battery and charger (BatteryManager)",
    ),
    (
        "rfkill",
        &["type", "soft", "hard"],
        "whether Wi-Fi is switched off (ConnectivityManager)",
    ),
];

/// `/proc` entries covered (`*` as in [`ETC`]), a file with an empty one and a dir with an
/// empty tmpfs, both read-only, and why. None is an Android app's to read (SELinux), and no
/// library the app loads reads them: NVIDIA's userspace reads only `driver/nvidia/params`.
const PROC: &[(&str, &str)] = &[
    (
        "cmdline",
        "the kernel's command line, which names the root file system by its UUID",
    ),
    ("bootconfig", "boot options, as the command line"),
    (
        "partitions",
        "the disks and their partitions, with their sizes",
    ),
    ("diskstats", "the disks and their partitions"),
    ("swaps", "the swap devices and files, by path"),
    ("scsi", "the disks, by model"),
    ("fs", "the disks, in the file systems' dirs (ext4, ntfs3)"),
    (
        "bus",
        "PCI devices by id, and input devices by name, with their serials",
    ),
    ("asound", "the sound cards, by model"),
    (
        "interrupts",
        "devices by driver and name, the host's network links among them",
    ),
    ("irq", "devices by name, as interrupts"),
    ("ioports", "devices by driver"),
    ("acpi", "devices by bus address (wakeup)"),
    (
        "modules",
        "the kernel's modules: the machine's hardware drivers",
    ),
    ("keys", "the user's kernel keyrings, by description"),
    ("key-users", "the users holding keys, by uid"),
    ("locks", "the host's file locks, by device and inode"),
    (
        "sys/kernel/core_pattern",
        "the host's core dump handler, by path",
    ),
    ("driver/nvidia/gpus/*/information", "a GPU's UUID"),
    ("driver/nvidia-uvm/gpus", "the GPUs, by their UUIDs"),
    (
        "driver/nvidia-modeset/dpys",
        "the monitors, with their EDIDs (which hold their serials)",
    ),
];

/// `/proc`'s boot id, which Android apps read (it changes at every boot): the view's has a
/// stand-in of the run's own ([`boot_id`]), so apps can't tell one machine's boot, or each
/// other, by it.
const BOOT_ID: &str = "sys/kernel/random/boot_id";

/// The kernel's release, `uname -r`'s: the view's is the device's, as `version` is.
const OSRELEASE: &str = "sys/kernel/osrelease";

/// The kernel's version string, `uname -v`'s: the view's is the device's, as `version` is.
const SYS_VERSION: &str = "sys/kernel/version";

/// The kernel's architecture (`/proc/sys/kernel/arch`, Linux 6.1).
const KERNEL_ARCH: &str = "sys/kernel/arch";

/// The CPU's module alias, under the view's root; on x86 it names the vendor and family.
const MODALIAS: &str = "sys/devices/system/cpu/modalias";

/// An arm64 CPU's, with the features of `crate::arm64_bridge::cpuinfo`.
const ARM64_MODALIAS: &str =
    "cpu:type:aarch64:feature:,0000,0001,0003,0004,0005,0006,0007,0008,000B\n";

/// A GPU's attributes covered with an empty file: ids of the card itself.
const GPU_SERIALS: [&str; 2] = ["serial_number", "unique_id"];

/// The host dirs the view covers with an empty tmpfs: they are among the dirs it hides
/// (`View::hide`), and [`shown`] lists what each shows.
pub(super) const COVERED: [&str; 4] = ["/etc", "/var", "/opt", "/sys"];

/// A host path in a [`COVERED`] dir the view shows, with no link on its way there.
pub(super) enum Shown {
    /// A link, copied as a link.
    Link(PathBuf),
    /// Anything else, bound read-only.
    Bind(PathBuf),
}

impl Shown {
    pub(super) fn path(&self) -> &Path {
        match self {
            Shown::Link(p) | Shown::Bind(p) => p,
        }
    }
}

/// What the view shows of the [`COVERED`] dirs: [`ETC`], [`VAR`], the `/opt` driver dirs
/// ([`opt`]), and of `/sys` [`SYS`] and the GPUs ([`gpus`]); [`finish_sys`] adds the rest.
/// A covered dir that is itself a link shows nothing.
pub(super) fn shown() -> Vec<Shown> {
    let (devices, links) = gpus(Path::new("/sys"));
    let sys = (names(Path::new("/sys"), SYS).into_iter())
        .chain(devices)
        .chain(links)
        .collect();
    let lists = [
        ("/etc", names(Path::new("/etc"), ETC)),
        ("/var", names(Path::new("/var"), VAR)),
        ("/opt", opt()),
        ("/sys", sys),
    ];
    let mut out = Vec::new();
    for (dir, paths) in lists {
        let dir = Path::new(dir);
        if dir.symlink_metadata().is_ok_and(|m| m.is_dir()) {
            for path in paths {
                resolve(dir, &lexical(&path), 0, &mut out);
            }
        }
    }
    out
}

/// The host paths `table`'s entries name in `dir`: each itself, or with a `*` ending one
/// component, the entries of that component's dir its prefix begins (with the rest of the
/// entry after each).
fn names(dir: &Path, table: &[(&str, &str)]) -> Vec<PathBuf> {
    let mut out = Vec::new();
    for (name, _) in table {
        let Some((head, rest)) = name.split_once('*') else {
            out.push(dir.join(name));
            continue;
        };
        let (parent, prefix) = head.rsplit_once('/').unwrap_or(("", head));
        let rest = rest.trim_start_matches('/');
        let entries = fs::read_dir(dir.join(parent))
            .into_iter()
            .flatten()
            .flatten();
        out.extend(
            entries
                .filter(|e| (e.file_name().as_encoded_bytes()).starts_with(prefix.as_bytes()))
                .map(|e| e.path().join(rest)),
        );
    }
    out
}

/// Adds what showing `path` (in covered dir `dir`) takes to `out`: the first link on its way
/// from `dir` as a link, then the rest of the way from where that leads, while that lies in
/// `dir` too (a target elsewhere is shown by the view or not at all); with no link, `path`.
/// So a bind never follows a link, and shows only what the tables name. Missing: nothing.
fn resolve(dir: &Path, path: &Path, depth: u8, out: &mut Vec<Shown>) {
    let Ok(rest) = path.strip_prefix(dir) else {
        return;
    };
    let mut at = dir.to_path_buf();
    let mut parts = rest.components();
    while let Some(part) = parts.next() {
        at.push(part);
        let Ok(meta) = at.symlink_metadata() else {
            return;
        };
        if meta.is_symlink() {
            let Ok(target) = fs::read_link(&at) else {
                return;
            };
            let next = lexical(
                &at.parent()
                    .unwrap_or(dir)
                    .join(target)
                    .join(parts.as_path()),
            );
            out.push(Shown::Link(at));
            // A link chain stays short; a loop ends here.
            if next.starts_with(dir) && depth < 8 {
                resolve(dir, &next, depth + 1, out);
            }
            return;
        }
    }
    if at != dir {
        out.push(Shown::Bind(at));
    }
}

/// Shows `shown` in the view at `root`, unless a path shown before (a dir above it, or the
/// same path by another entry) shows it already.
pub(super) fn show(root: &Path, shown: &Shown) -> io::Result<()> {
    let path = shown.path();
    let dst = at(root, path);
    if dst.symlink_metadata().is_ok() {
        return Ok(());
    }
    if let Some(parent) = dst.parent() {
        fs::create_dir_all(parent)?;
    }
    match shown {
        Shown::Link(_) => std::os::unix::fs::symlink(fs::read_link(path)?, &dst),
        Shown::Bind(_) => {
            mountpoint(path, &dst)?;
            bind(path, &dst)?;
            read_only_tree(&dst)
        }
    }
}

/// `path` without `.` and `..` components, by name only (links are not followed).
fn lexical(path: &Path) -> PathBuf {
    let mut out = PathBuf::new();
    for part in path.components() {
        match part {
            Component::ParentDir => {
                out.pop();
            }
            Component::CurDir => {}
            other => out.push(other),
        }
    }
    out
}

/// Manifests of the drivers the graphics loaders load (Vulkan ICDs and layers, EGL vendors
/// and external platforms), whose `library_path` may name a library in `/opt`.
const MANIFEST_DIRS: [&str; 10] = [
    "/etc/vulkan/icd.d",
    "/etc/vulkan/implicit_layer.d",
    "/etc/xdg/vulkan/icd.d",
    "/usr/share/vulkan/icd.d",
    "/usr/share/vulkan/implicit_layer.d",
    "/usr/local/share/vulkan/icd.d",
    "/etc/glvnd/egl_vendor.d",
    "/usr/share/glvnd/egl_vendor.d",
    "/etc/egl/egl_external_platform.d",
    "/usr/share/egl/egl_external_platform.d",
];

/// What `/opt` shows: the dirs of the driver libraries the manifests ([`MANIFEST_DIRS`]) name
/// there, and the library dirs there the dynamic loader searches (`/etc/ld.so.conf.d`), as
/// proprietary drivers (AMDGPU-PRO) install in `/opt`. Not the user's programs.
fn opt() -> Vec<PathBuf> {
    let mut dirs = Vec::new();
    let files = |dir: &str| {
        fs::read_dir(dir)
            .into_iter()
            .flatten()
            .flatten()
            .filter_map(|e| fs::read_to_string(e.path()).ok())
    };
    for text in MANIFEST_DIRS.iter().flat_map(|d| files(d)) {
        // shortcut: a string scan, not a JSON parser; fine for the one quoted path.
        let Some(value) = text.split("\"library_path\"").nth(1) else {
            continue;
        };
        let Some(path) = value.split('"').nth(1) else {
            continue;
        };
        dirs.extend(Path::new(path).parent().map(Path::to_owned));
    }
    let ld = files("/etc/ld.so.conf.d").chain(fs::read_to_string("/etc/ld.so.conf").ok());
    for text in ld {
        dirs.extend(text.lines().map(|l| PathBuf::from(l.trim())));
    }
    // Never `/opt` itself (the user's programs), nor a way out of it.
    dirs.into_iter()
        .map(|d| lexical(&d))
        .filter(|d| d.starts_with("/opt") && d.components().count() > 2)
        .collect()
}

/// Adds to the view at `root`'s `/sys`, after [`shown`]'s, what is not a host path shown
/// whole: [`ATTRIBUTES`], the GPUs' ids covered ([`hide_gpu_ids`]), its own cgroup2 mount,
/// and empty `class/net` and `devices/virtual/net` the network's sysfs is bound on
/// (`super::net`). Returns the tmpfs mounts made, which each app process makes read-only.
/// Nothing where the view has no `/sys` of its own.
pub(super) fn finish_sys(root: &Path) -> io::Result<Vec<PathBuf>> {
    let host = Path::new("/sys");
    let dst = at(root, host);
    if !host.symlink_metadata().is_ok_and(|m| m.is_dir()) || !dst.is_dir() {
        return Ok(Vec::new());
    }
    let mut made = Vec::new();
    // What the GPUs' serials are covered with, removed from here once bound.
    let empty = dst.join(".empty");
    fs::File::create(&empty)?;
    for device in gpus(host).0 {
        made.extend(hide_gpu_ids(&at(root, &device), &empty)?);
    }
    fs::remove_file(&empty)?;
    for (class, attributes, _) in ATTRIBUTES {
        let src = host.join("class").join(class);
        for entry in fs::read_dir(&src).into_iter().flatten().flatten() {
            let to = dst.join("class").join(class).join(entry.file_name());
            fs::create_dir_all(&to)?;
            for name in *attributes {
                let file = entry.path().join(name);
                if file.is_file() {
                    mountpoint(&file, &to.join(name))?;
                    bind_ro(&file, &to.join(name))?;
                }
            }
        }
    }
    for dir in ["class/net", "devices/virtual/net"] {
        fs::create_dir_all(dst.join(dir))?;
    }
    let cgroup = dst.join("fs/cgroup");
    fs::create_dir_all(&cgroup)?;
    let flags = libc::MS_NOSUID | libc::MS_NODEV | libc::MS_NOEXEC | libc::MS_RDONLY;
    if let Err(e) = mount(
        Some(Path::new("cgroup2")),
        &cgroup,
        Some(c"cgroup2"),
        flags,
        None,
    ) {
        eprintln!("W/droiduin: no cgroup in the sandbox (the VM sizes itself by the host): {e}");
    }
    Ok(made)
}

/// The GPUs' sysfs paths under `host` (`/sys`): each device that has a node in `/dev/dri`
/// (its dir), and the node's links in `dev/char`, `class/drm` and `bus/pci/devices`, as
/// libdrm, Mesa and the Vulkan and EGL drivers find it.
fn gpus(host: &Path) -> (Vec<PathBuf>, Vec<PathBuf>) {
    let (mut devices, mut links) = (Vec::new(), Vec::new());
    for entry in fs::read_dir("/dev/dri").into_iter().flatten().flatten() {
        let Ok(meta) = entry.metadata() else { continue };
        if !meta.file_type().is_char_device() {
            continue;
        }
        let (major, minor) = (libc::major(meta.rdev()), libc::minor(meta.rdev()));
        let char_link = host.join(format!("dev/char/{major}:{minor}"));
        let Ok(device) = fs::canonicalize(char_link.join("device")) else {
            continue;
        };
        links.push(char_link);
        links.push(host.join("class/drm").join(entry.file_name()));
        links.extend(
            device
                .file_name()
                .map(|a| host.join("bus/pci/devices").join(a)),
        );
        if !devices.contains(&device) {
            devices.push(device);
        }
    }
    (devices, links)
}

/// Covers a GPU's ids in its dir `dst` (in the view): its serials ([`GPU_SERIALS`]) with the
/// empty file `empty`, read-only (not `/dev/null`, which an app could write), and its
/// connectors (`drm/card<n>/card<n>-*`: a monitor's EDID holds the monitor's serial).
/// Returns the connectors' tmpfs mounts.
fn hide_gpu_ids(dst: &Path, empty: &Path) -> io::Result<Vec<PathBuf>> {
    let mut made = Vec::new();
    for name in GPU_SERIALS {
        if dst.join(name).is_file() {
            bind_ro(empty, &dst.join(name))?;
        }
    }
    for card in fs::read_dir(dst.join("drm"))
        .into_iter()
        .flatten()
        .flatten()
    {
        let prefix = [card.file_name().as_encoded_bytes(), b"-"].concat();
        for connector in fs::read_dir(card.path()).into_iter().flatten().flatten() {
            if connector
                .file_name()
                .as_encoded_bytes()
                .starts_with(&prefix)
            {
                tmpfs(&connector.path(), c"mode=0555")?;
                made.push(connector.path());
            }
        }
    }
    Ok(made)
}

/// A stand-in for the host's boot id ([`BOOT_ID`]): a random UUID (the kernel's `uuid`),
/// read once per run, so the app's processes agree on it.
pub(super) fn boot_id() -> io::Result<String> {
    Ok(fs::read_to_string("/proc/sys/kernel/random/uuid")?
        .trim()
        .to_owned())
}

/// Covers in the `/proc` just mounted at `root`'s `proc` what names the machine ([`PROC`])
/// and binds `boot_id` ([`boot_id`]) on its [`BOOT_ID`], the device's kernel on `version`
/// (`crate::device::proc_version`) and [`OSRELEASE`], and `cpuinfo` on its `cpuinfo` when
/// given (the CPU an app's code runs on is not the host's: `crate::arm64_bridge::cpuinfo`),
/// with the arm64 names of the CPU in [`KERNEL_ARCH`] and [`MODALIAS`] then too,
/// all read-only. The files bound are staged in the view's `/tmp`, writable here, and
/// removed from there once bound.
pub(super) fn finish_proc(root: &Path, boot_id: &str, cpuinfo: Option<&str>) -> io::Result<()> {
    use std::os::unix::fs::PermissionsExt as _;
    let tmp = root.join("tmp");
    let (empty, stand_in) = (tmp.join(".proc-empty"), tmp.join(".proc-boot_id"));
    let cpus = tmp.join(".proc-cpuinfo");
    let version = tmp.join(".proc-version");
    let osrelease = tmp.join(".proc-osrelease");
    let sys_version = tmp.join(".proc-sys-version");
    let (arch, modalias) = (tmp.join(".proc-arch"), tmp.join(".sys-modalias"));
    let files = [
        &empty,
        &stand_in,
        &version,
        &osrelease,
        &sys_version,
        &cpus,
        &arch,
        &modalias,
    ];
    let covered = fs::write(&empty, "")
        .and_then(|()| fs::write(&stand_in, format!("{boot_id}\n")))
        .and_then(|()| fs::write(&version, crate::device::proc_version()))
        .and_then(|()| fs::write(&osrelease, format!("{}\n", crate::device::KERNEL_RELEASE)))
        .and_then(|()| fs::write(&sys_version, format!("{}\n", crate::device::KERNEL_VERSION)))
        .and_then(|()| {
            cpuinfo.map_or(Ok(()), |text| {
                fs::write(&cpus, text)?;
                fs::write(&arch, "aarch64\n")?;
                fs::write(&modalias, ARM64_MODALIAS)
            })
        })
        .and_then(|()| {
            for file in files {
                if file.exists() {
                    fs::set_permissions(file, fs::Permissions::from_mode(0o444))?;
                }
            }
            let proc = root.join("proc");
            cover_proc(&proc, &empty, &stand_in)?;
            bind_ro(&version, &proc.join("version"))?;
            bind_ro(&osrelease, &proc.join(OSRELEASE))?;
            bind_ro(&sys_version, &proc.join(SYS_VERSION))?;
            if cpuinfo.is_none() {
                return Ok(());
            }
            bind_ro(&cpus, &proc.join("cpuinfo"))?;
            // Where the host's kernel has them (an isolated process has no `/sys`).
            for (file, over) in [
                (&arch, proc.join(KERNEL_ARCH)),
                (&modalias, root.join(MODALIAS)),
            ] {
                if over.exists() {
                    bind_ro(file, &over)?;
                }
            }
            Ok(())
        });
    for file in files {
        let _ = fs::remove_file(file);
    }
    covered
}

fn cover_proc(proc: &Path, empty: &Path, stand_in: &Path) -> io::Result<()> {
    for path in names(proc, PROC) {
        let Ok(meta) = path.symlink_metadata() else {
            continue;
        };
        if meta.is_dir() {
            sealed_tmpfs(&path, c"mode=0555")?;
        } else if meta.is_file() {
            bind_ro(empty, &path)?;
        }
    }
    let boot = proc.join(BOOT_ID);
    if boot.is_file() {
        bind_ro(stand_in, &boot)?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lexical_resolves_dots() {
        let p = lexical(Path::new("/etc/ssl/certs/../../ca-certificates/./x"));
        assert_eq!(p, Path::new("/etc/ca-certificates/x"));
        assert_eq!(lexical(Path::new("/etc/../run/a")), Path::new("/run/a"));
    }

    /// A `*` ends the prefix of one component's name, at the top or further down.
    #[test]
    fn names_match_a_prefix() {
        let base = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp")
            .join(format!("names-{}", std::process::id()));
        let _ = fs::remove_dir_all(&base);
        for dir in [
            "module/nvidia",
            "module/nvidia_uvm",
            "module/other",
            "java-25",
        ] {
            fs::create_dir_all(base.join(dir)).unwrap();
        }
        let table = [("module/nvidia*/initstate", ""), ("java*", ""), ("x/y", "")];
        let mut got: Vec<_> = names(&base, &table)
            .iter()
            .map(|p| p.strip_prefix(&base).unwrap().to_owned())
            .collect();
        got.sort();
        let want = [
            "java-25",
            "module/nvidia/initstate",
            "module/nvidia_uvm/initstate",
            "x/y",
        ];
        assert_eq!(got, want.map(PathBuf::from));
        fs::remove_dir_all(&base).unwrap();
    }

    /// A link on the way to an entry is copied, never bound through: the way goes on from
    /// its target inside the dir, and ends at a target outside it.
    #[test]
    fn links_on_the_way_are_copied() {
        use std::os::unix::fs::symlink;
        let base = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp")
            .join(format!("exposed-{}", std::process::id()));
        let _ = fs::remove_dir_all(&base);
        fs::create_dir_all(base.join("etc/real/certs")).unwrap();
        let dir = base.join("etc").canonicalize().unwrap();
        symlink("real", dir.join("ssl")).unwrap();
        symlink("/usr", dir.join("out")).unwrap();
        let shown = |path: &str| {
            let mut out = Vec::new();
            resolve(&dir, &dir.join(path), 0, &mut out);
            (out.iter())
                .map(|s| match s {
                    Shown::Link(p) => format!("link {}", p.strip_prefix(&dir).unwrap().display()),
                    Shown::Bind(p) => format!("bind {}", p.strip_prefix(&dir).unwrap().display()),
                })
                .collect::<Vec<_>>()
        };
        assert_eq!(shown("ssl/certs"), ["link ssl", "bind real/certs"]);
        assert_eq!(shown("out/lib"), ["link out"]);
        assert_eq!(shown("real"), ["bind real"]);
        assert!(shown("missing/x").is_empty());
        fs::remove_dir_all(&base).unwrap();
    }

    /// Of IIO, [`SYS`] shows each device's link and its own dir: not the device it is on, nor
    /// other entries of the bus.
    #[test]
    fn iio_devices_are_shown_alone() {
        use std::os::unix::fs::symlink;
        let base = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp")
            .join(format!("iio-{}", std::process::id()));
        let _ = fs::remove_dir_all(&base);
        fs::create_dir_all(base.join("bus/iio/devices")).unwrap();
        let sys = base.canonicalize().unwrap();
        for name in ["iio:device0", "trigger0"] {
            let device = format!("devices/pci0/i2c-1/{name}");
            fs::create_dir_all(sys.join(&device)).unwrap();
            symlink(
                Path::new("../../..").join(&device),
                sys.join("bus/iio/devices").join(name),
            )
            .unwrap();
        }
        let mut shown = Vec::new();
        for path in names(&sys, SYS) {
            resolve(&sys, &path, 0, &mut shown);
        }
        let [Shown::Link(link), Shown::Bind(dir)] = &shown[..] else {
            panic!("not a link and a dir");
        };
        assert_eq!(*link, sys.join("bus/iio/devices/iio:device0"));
        assert_eq!(*dir, sys.join("devices/pci0/i2c-1/iio:device0"));
        fs::remove_dir_all(&base).unwrap();
    }
}
