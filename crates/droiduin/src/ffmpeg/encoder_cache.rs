//! The encoder probe's results ([`encoders::probe`]) kept in the prefix
//! (`data/system/media_codecs.toml`), so a machine probes once per configuration instead of
//! once per process: trying every candidate costs from tens of milliseconds to over a second
//! (VA-API device setup alone is ~300 ms where the driver can't encode; NVENC's and Vulkan's
//! first open, ~0.5 s each).
//!
//! The file records a [`Key`] of everything that can change the answer: Droiduin's version and
//! encoder table, each FFmpeg library's version, path and mtime, the VA-API setup (render
//! nodes and their GPUs, `LIBVA_DRIVER_NAME`, `LIBVA_DRIVERS_PATH`, the driver files' mtimes),
//! the NVIDIA driver (its version, `libnvidia-encode` and `CUDA_VISIBLE_DEVICES`, for NVENC)
//! and the Vulkan drivers (the system ICD manifests and their mtimes, `VK_DRIVER_FILES`,
//! `VK_ICD_FILENAMES`). Only system paths count, which the sandbox shows as the host does.
//! A missing, corrupt or stale file means a new probe, which rewrites it (atomically).
//!
//! Inside the sandbox the prefix's `data/system` is read-only: a stale cache there asks the
//! host process, which runs `droiduin media-codecs` outside the sandbox to probe and write it,
//! then reads the result. The host never takes a list from the app, so one app can't change
//! the codecs another one sees. `droiduin setup` writes the cache too.
//!
//! Decoders need no cache: `codec::available` only looks them up, without opening any.

use std::{
    collections::hash_map::DefaultHasher,
    ffi::{CStr, c_void},
    fmt::Write as _,
    fs,
    hash::{Hash, Hasher},
    io,
    path::{Path, PathBuf},
    time::{Instant, UNIX_EPOCH},
};

use prefix::Prefix;

use super::{
    api::{self, Api},
    encoders::{self, BACKENDS, Backend},
};

/// What the probe's answer depends on: `(name, value)` pairs, compared whole.
#[derive(PartialEq, Eq, Debug)]
struct Key(Vec<(&'static str, String)>);

impl Key {
    /// This process's key. Costs a few `stat`s and directory reads, no device access.
    fn of(api: &Api) -> Key {
        let lib = |version: u32, symbol: *const c_void| {
            let path = library_path(symbol).unwrap_or_default();
            let (major, minor, micro) = (version >> 16, (version >> 8) & 0xff, version & 0xff);
            format!(
                "{major}.{minor}.{micro} {} {}",
                path.display(),
                mtime(&path)
            )
        };
        // SAFETY: version getters take no arguments.
        let (codec, util, format) = unsafe {
            (
                (api.avcodec_version)(),
                (api.avutil_version)(),
                (api.avformat_version)(),
            )
        };
        let env = |name| std::env::var(name).unwrap_or_default();
        Key(vec![
            ("droiduin", env!("CARGO_PKG_VERSION").to_owned()),
            ("table", table_hash()),
            ("avcodec", lib(codec, api.avcodec_version as *const c_void)),
            ("avutil", lib(util, api.avutil_version as *const c_void)),
            (
                "avformat",
                lib(format, api.avformat_version as *const c_void),
            ),
            ("render_nodes", render_nodes()),
            ("libva_driver_name", env("LIBVA_DRIVER_NAME")),
            ("libva_drivers_path", env("LIBVA_DRIVERS_PATH")),
            ("vaapi_drivers", vaapi_drivers()),
            (
                "nvidia",
                nvidia(Path::new("/proc/driver/nvidia/version"), &lib_dirs()),
            ),
            ("cuda_visible_devices", env("CUDA_VISIBLE_DEVICES")),
            ("vk_driver_files", env("VK_DRIVER_FILES")),
            ("vk_icd_filenames", env("VK_ICD_FILENAMES")),
            ("vulkan_icds", stamped(vulkan_icd_dirs(), ".json")),
        ])
    }
}

/// The encoders that open here: from the cache when it is current, else probed (and the
/// cache rewritten). Logs which, with the time it took.
pub(super) fn encoders(api: &'static Api) -> Vec<&'static Backend> {
    let t0 = Instant::now();
    let key = Key::of(api);
    let path = Prefix::from_env().ok().map(|p| p.media_codecs());
    let cached = || path.as_deref().and_then(|p| read(p, &key));
    let log = |how: &str| {
        let ms = t0.elapsed().as_secs_f64() * 1000.0;
        eprintln!("I/droiduin: media codecs: encoders {how} ({ms:.1} ms)");
    };
    if let Some(list) = cached() {
        log("from cache");
        return list;
    }
    let sandboxed = crate::sandbox::host_socket().is_some();
    if sandboxed {
        match crate::sandbox::request(&["media-codecs"]) {
            Ok(()) => match cached() {
                Some(list) => {
                    log("probed by the host process");
                    return list;
                }
                None => eprintln!("W/droiduin: media codecs: the host's probe has another key"),
            },
            Err(e) => eprintln!("W/droiduin: media codecs: the host didn't probe: {e}"),
        }
    }
    let list = encoders::probe(api);
    if !sandboxed
        && let Some(p) = &path
        && let Err(e) = write(p, &key, &list)
    {
        eprintln!("W/droiduin: media codecs: {}: {e}", p.display());
    }
    log("probed");
    list
}

/// `droiduin media-codecs` (internal; the sandbox host and `setup` run it): probes and writes
/// the prefix's cache unless it is current.
pub(crate) fn run(args: &[String]) -> crate::Result<()> {
    if !args.is_empty() {
        return Err(crate::USAGE.into());
    }
    // Backstop: under load a probe thread has spun in a driver while this process hung
    // somewhere the probe's own time limit doesn't cover, and the host waited on it for good.
    // Whatever the state, leave after the limit plus room to write the cache.
    std::thread::spawn(|| {
        std::thread::sleep(encoders::PROBE_LIMIT + std::time::Duration::from_secs(20));
        eprintln!("W/droiduin: media codecs: the probe did not finish; giving up");
        // SAFETY: ends the process; nothing after this needs cleanup.
        unsafe { ::libc::_exit(3) }
    });
    refresh(&Prefix::from_env()?)?;
    // A probe thread stuck in a driver (see `encoders::probe`) can hold a lock the driver's
    // exit handlers wait for, so a normal exit would hang the host waiting for this process.
    // The cache is written: leave without running them.
    // SAFETY: ends the process; nothing after this needs cleanup.
    unsafe { ::libc::_exit(0) }
}

/// Probes and writes `prefix`'s cache unless it is current; nothing without FFmpeg. Silences
/// FFmpeg's log for the rest of the process.
pub(crate) fn refresh(prefix: &Prefix) -> io::Result<()> {
    let Some(api) = api::api() else {
        return Ok(());
    };
    let key = Key::of(api);
    let path = prefix.media_codecs();
    if read(&path, &key).is_none() {
        // This process only probes: the failures FFmpeg reports are the expected answers.
        // SAFETY: sets a global level; AV_LOG_QUIET.
        unsafe { (api.av_log_set_level)(-8) };
        write(&path, &key, &encoders::probe(api))?;
    }
    Ok(())
}

const HEADER: &str = "# The media encoders that open on this machine, as Droiduin probed them.\n\
                      # Probed again when a [key] value changes.\n";

fn text(key: &Key, list: &[&Backend]) -> String {
    let mut s = String::from(HEADER);
    s.push_str("\n[key]\n");
    for (name, value) in &key.0 {
        let _ = writeln!(s, "{name} = {}", quote(value));
    }
    s.push_str("\n[probe]\nencoders = [");
    for (i, b) in list.iter().enumerate() {
        if i > 0 {
            s.push_str(", ");
        }
        s.push_str(&quote(&b.ffmpeg.to_string_lossy()));
    }
    s.push_str("]\n");
    s
}

/// The cached list at `path` when its key is `key`; `None` when missing, stale or corrupt.
fn read(path: &Path, key: &Key) -> Option<Vec<&'static Backend>> {
    let text = fs::read_to_string(path).ok()?;
    let probe = text.strip_prefix(self::text(key, &[]).strip_suffix("encoders = []\n")?)?;
    let names = probe.strip_prefix("encoders = [")?.strip_suffix("]\n")?;
    let names: Vec<&CStr> = match names {
        "" => Vec::new(),
        names => names
            .split(", ")
            .map(|n| {
                let name = n.strip_prefix('"')?.strip_suffix('"')?;
                BACKENDS
                    .iter()
                    .map(|b| b.ffmpeg)
                    .find(|f| f.to_bytes() == name.as_bytes())
            })
            .collect::<Option<_>>()?,
    };
    // In table order, as the probe returns them.
    Some(
        BACKENDS
            .iter()
            .filter(|b| names.contains(&b.ffmpeg))
            .collect(),
    )
}

/// Writes the cache under a temporary name and renames it, so readers never see half a file.
fn write(path: &Path, key: &Key, list: &[&Backend]) -> io::Result<()> {
    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir)?;
    }
    let tmp = path.with_extension(format!("toml.{}.tmp", std::process::id()));
    fs::write(&tmp, text(key, list))
        .and_then(|()| fs::rename(&tmp, path))
        .inspect_err(|_| {
            let _ = fs::remove_file(&tmp);
        })
}

/// A TOML basic string.
fn quote(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 2);
    out.push('"');
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            c if c.is_control() => {
                let _ = write!(out, "\\u{:04X}", c as u32);
            }
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

/// Fingerprint of the encoder table, which changes between builds of one version.
fn table_hash() -> String {
    let mut h = DefaultHasher::new();
    for b in BACKENDS {
        (b.mime, b.ffmpeg, format!("{:?}", b.family), b.modes).hash(&mut h);
    }
    format!("{:016x}", h.finish())
}

/// The file of the loaded library that defines `symbol`.
fn library_path(symbol: *const c_void) -> Option<PathBuf> {
    let mut info: libc::Dl_info = unsafe { std::mem::zeroed() };
    // SAFETY: `symbol` points into a loaded library; `dli_fname` is a NUL-terminated string
    // owned by the loader, valid while the library stays loaded (for the process).
    unsafe {
        if libc::dladdr(symbol, &mut info) == 0 || info.dli_fname.is_null() {
            return None;
        }
        let name = CStr::from_ptr(info.dli_fname).to_str().ok()?;
        Some(PathBuf::from(name))
    }
}

/// `path`'s mtime in nanoseconds, `-` when it can't be read.
fn mtime(path: &Path) -> String {
    fs::metadata(path)
        .and_then(|m| m.modified())
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map_or_else(|| "-".to_owned(), |d| d.as_nanos().to_string())
}

/// `renderD128=0x1002:0x744c ...`: the render nodes and the GPU (PCI ids) behind each.
fn render_nodes() -> String {
    let mut nodes: Vec<String> = fs::read_dir("/dev/dri")
        .into_iter()
        .flatten()
        .flatten()
        .filter_map(|e| e.file_name().into_string().ok())
        .filter(|n| n.starts_with("renderD"))
        .map(|n| {
            let dev = Path::new("/sys/class/drm").join(&n).join("device");
            let id = |f| fs::read_to_string(dev.join(f)).unwrap_or_default();
            format!("{n}={}:{}", id("vendor").trim(), id("device").trim())
        })
        .collect();
    nodes.sort();
    nodes.join(" ")
}

/// The usual system library directories.
fn lib_dirs() -> Vec<PathBuf> {
    [
        "/usr/lib",
        "/usr/lib64",
        "/usr/lib/x86_64-linux-gnu",
        "/usr/lib/aarch64-linux-gnu",
        "/run/opengl-driver/lib",
    ]
    .map(PathBuf::from)
    .into()
}

/// `<driver version> <libnvidia-encode path>@<mtime>`: the loaded kernel driver's version
/// line (from `version_file`, `/proc/driver/nvidia/version`) and the NVENC library it pairs
/// with, the first `libnvidia-encode.so.1` in `dirs` (its versioned file); empty without
/// either.
fn nvidia(version_file: &Path, dirs: &[PathBuf]) -> String {
    let version = fs::read_to_string(version_file).unwrap_or_default();
    let version = version.lines().next().unwrap_or_default().trim();
    let lib = dirs
        .iter()
        .map(|d| d.join("libnvidia-encode.so.1"))
        .find_map(|p| p.canonicalize().ok())
        .map(|p| format!("{}@{}", p.display(), mtime(&p)))
        .unwrap_or_default();
    if version.is_empty() && lib.is_empty() {
        return String::new();
    }
    format!("{version} {lib}")
}

/// The system directories of Vulkan ICD manifests (the loader's, without the user's own,
/// which the sandbox hides).
fn vulkan_icd_dirs() -> Vec<PathBuf> {
    [
        "/etc/vulkan/icd.d",
        "/usr/share/vulkan/icd.d",
        "/usr/local/share/vulkan/icd.d",
        "/run/opengl-driver/share/vulkan/icd.d",
    ]
    .map(PathBuf::from)
    .into()
}

/// `<dir>/<file>@<mtime> ...` for the files in `dirs` ending in `suffix`, sorted, each
/// directory once (`/usr/lib64` is often a link to `/usr/lib`).
fn stamped(mut dirs: Vec<PathBuf>, suffix: &str) -> String {
    for d in &mut dirs {
        if let Ok(real) = d.canonicalize() {
            *d = real;
        }
    }
    dirs.sort();
    dirs.dedup();
    let mut files: Vec<String> = dirs
        .iter()
        .flat_map(|d| fs::read_dir(d).into_iter().flatten().flatten())
        .filter(|e| e.file_name().to_string_lossy().ends_with(suffix))
        .map(|e| format!("{}@{}", e.path().display(), mtime(&e.path())))
        .collect();
    files.sort();
    files.join(" ")
}

/// `<dir>/<name>_drv_video.so@<mtime> ...` for the VA-API drivers libva may load: those in
/// `LIBVA_DRIVERS_PATH`, else in the usual driver directories.
fn vaapi_drivers() -> String {
    let dirs: Vec<PathBuf> = match std::env::var_os("LIBVA_DRIVERS_PATH") {
        Some(p) => std::env::split_paths(&p).collect(),
        None => [
            "/usr/lib/dri",
            "/usr/lib64/dri",
            "/usr/lib/x86_64-linux-gnu/dri",
            "/usr/lib/aarch64-linux-gnu/dri",
            "/run/opengl-driver/lib/dri",
        ]
        .map(PathBuf::from)
        .into(),
    };
    stamped(dirs, "_drv_video.so")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn key(avcodec: &str) -> Key {
        Key(vec![
            ("droiduin", "1.0".to_owned()),
            ("avcodec", avcodec.to_owned()),
            ("vaapi_drivers", "/a \"b\"\\c@1".to_owned()),
        ])
    }

    fn scratch(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("droiduin-codec-cache-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        dir.join(name)
    }

    fn backend(name: &str) -> &'static Backend {
        BACKENDS
            .iter()
            .find(|b| b.ffmpeg.to_bytes() == name.as_bytes())
            .unwrap()
    }

    fn some() -> Vec<&'static Backend> {
        // Not in table order on purpose: `read` returns table order.
        vec![backend("libx265"), backend("libx264")]
    }

    #[test]
    fn reads_back_what_it_wrote() {
        let path = scratch("roundtrip.toml");
        write(&path, &key("62.1.100 /l 5"), &some()).unwrap();
        let got = read(&path, &key("62.1.100 /l 5")).unwrap();
        assert_eq!(
            got.iter().map(|b| b.ffmpeg).collect::<Vec<_>>(),
            [c"libx264", c"libx265"]
        );
        write(&path, &key("x"), &[]).unwrap();
        assert_eq!(read(&path, &key("x")).unwrap().len(), 0);
    }

    #[test]
    fn a_changed_key_is_stale() {
        let path = scratch("stale.toml");
        write(&path, &key("62.1.100 /l 5"), &some()).unwrap();
        assert!(read(&path, &key("62.2.100 /l 5")).is_none(), "version");
        assert!(read(&path, &key("62.1.100 /l 6")).is_none(), "mtime");
        let mut longer = key("62.1.100 /l 5");
        longer.0.push(("render_nodes", String::new()));
        assert!(read(&path, &longer).is_none(), "an added key");
    }

    #[test]
    fn driver_changes_change_the_key() {
        let dir = scratch("drivers");
        let _ = fs::remove_dir_all(&dir);
        let (icd, lib) = (dir.join("icd.d"), dir.join("lib"));
        fs::create_dir_all(&icd).unwrap();
        fs::create_dir_all(&lib).unwrap();
        let set_mtime = |p: &Path, secs: u64| {
            let t = UNIX_EPOCH + std::time::Duration::from_secs(secs);
            fs::File::options()
                .write(true)
                .open(p)
                .unwrap()
                .set_modified(t)
                .unwrap();
        };

        // Vulkan: an ICD manifest added, then updated (new mtime); other files don't count.
        assert_eq!(stamped(vec![icd.clone()], ".json"), "");
        fs::write(icd.join("README"), "").unwrap();
        let json = icd.join("nvidia_icd.json");
        fs::write(&json, "{}").unwrap();
        set_mtime(&json, 1000);
        let one = stamped(vec![icd.clone(), icd.join("..").join("icd.d")], ".json");
        assert_eq!(
            one,
            format!("{}@1000000000000", json.canonicalize().unwrap().display())
        );
        set_mtime(&json, 2000);
        assert_ne!(stamped(vec![icd.clone()], ".json"), one);

        // NVIDIA: the kernel driver's version line and the versioned NVENC library.
        let version = dir.join("version");
        assert_eq!(
            nvidia(&version, std::slice::from_ref(&lib)),
            "",
            "no driver"
        );
        fs::write(
            &version,
            "NVRM version: NVIDIA UNIX Open Kernel Module  615.78.08\nGCC\n",
        )
        .unwrap();
        let so = lib.join("libnvidia-encode.so.615.78.08");
        fs::write(&so, "").unwrap();
        set_mtime(&so, 5);
        std::os::unix::fs::symlink(&so, lib.join("libnvidia-encode.so.1")).unwrap();
        let before = nvidia(&version, &[dir.join("none"), lib.clone()]);
        assert_eq!(
            before,
            format!(
                "NVRM version: NVIDIA UNIX Open Kernel Module  615.78.08 {}@5000000000",
                so.canonicalize().unwrap().display()
            )
        );
        fs::write(
            &version,
            "NVRM version: NVIDIA UNIX Open Kernel Module  620.1\n",
        )
        .unwrap();
        assert_ne!(
            nvidia(&version, std::slice::from_ref(&lib)),
            before,
            "driver update"
        );
    }

    #[test]
    fn the_key_names_the_hardware_encoder_setup() {
        let Some(api) = api::api() else { return };
        let names: Vec<_> = Key::of(api).0.iter().map(|(n, _)| *n).collect();
        for name in ["render_nodes", "vaapi_drivers", "nvidia", "vulkan_icds"] {
            assert!(names.contains(&name), "{name}");
        }
    }

    #[test]
    fn a_missing_or_corrupt_file_is_stale() {
        let k = key("v");
        assert!(read(&scratch("missing.toml"), &k).is_none());
        let path = scratch("corrupt.toml");
        let good = text(&k, &some());
        for bad in [
            String::new(),
            "garbage".to_owned(),
            good[..good.len() - 5].to_owned(),
            good.replace("libx264", "libx999"),
            good.replace("encoders = [", "encoders = ("),
        ] {
            fs::write(&path, &bad).unwrap();
            assert!(read(&path, &k).is_none(), "{bad:?}");
        }
        fs::write(&path, &good).unwrap();
        assert!(read(&path, &k).is_some());
    }
}
