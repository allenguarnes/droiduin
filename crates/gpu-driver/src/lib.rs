//! Which host GPU drivers a process loads: only those of the GPUs present.
//!
//! The Vulkan loader loads every installed ICD in `vkCreateInstance`, and glvnd's libEGL every
//! EGL vendor library at its first call, whether or not the machine has their GPU. Each costs
//! memory in every process: Mesa's libEGL pulls in libgallium and libLLVM (~28 MB RSS) on an
//! NVIDIA desktop, and NVIDIA's Vulkan driver ~37 MB RSS (~15 MB PSS) on an AMD machine that
//! only has nvidia-utils installed. [`select`] reads the kernel driver of each DRM render node
//! (`/sys/class/drm/renderD*/device/driver`) and restricts the loaders to the matching drivers
//! through their own environment variables, `VK_LOADER_DRIVERS_SELECT` (Vulkan loader 1.3.234
//! and later; older loaders ignore it) and `__EGL_VENDOR_LIBRARY_FILENAMES` (glvnd).
//!
//! Every GPU present keeps its drivers, not only the one the compositor renders on: on a hybrid
//! laptop the device choice stays what it was (Droiduin's renderer prefers the discrete GPU).
//! Nothing is restricted when the user already steers the loaders (`VK_ICD_FILENAMES`,
//! `VK_LOADER_DRIVERS_*`, `__EGL_VENDOR_LIBRARY_*`, ...) or GPU selection (PRIME offload:
//! `DRI_PRIME`, `__NV_PRIME_RENDER_OFFLOAD`, ...), when a GPU's kernel driver is unknown, or
//! when no installed driver matches (Vulkan and EGL are decided separately). Mesa's EGL is also
//! the software path a compositor without GPU buffers needs (a pixman-rendered headless cage):
//! on an NVIDIA-only machine it is left out only when the compositor takes dmabufs.
//!
//! [`wayland_platform`] also picks NVIDIA's EGL Wayland platform: egl-wayland rather than
//! egl-wayland2, which leaves sRGB window surfaces unencoded.
//!
//! References: Vulkan-Loader `docs/LoaderInterfaceArchitecture.md` (driver discovery, filter
//! environment variables), libglvnd `src/EGL/icd_enumeration.md`.

mod compositor;
pub mod wayland_platform;

use std::{
    env,
    ffi::OsString,
    fs,
    path::{Path, PathBuf},
};

/// What [`select`] set, for a log line.
#[derive(Debug, Default, PartialEq)]
pub struct Selection {
    /// The kernel drivers of the GPUs present.
    pub gpus: Vec<String>,
    /// `VK_LOADER_DRIVERS_SELECT`, if set.
    pub vulkan: Option<String>,
    /// `__EGL_VENDOR_LIBRARY_FILENAMES`, if set.
    pub egl: Option<String>,
}

impl std::fmt::Display for Selection {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        let all = "all installed";
        write!(
            f,
            "{}: Vulkan {}, EGL {}",
            self.gpus.join("+"),
            self.vulkan.as_deref().unwrap_or(all),
            self.egl.as_deref().unwrap_or(all)
        )
    }
}

/// Restricts the Vulkan loader and glvnd's EGL to the drivers of the GPUs present (see the
/// module docs), for this process and the ones it starts. `None`: nothing was changed.
///
/// # Safety
/// Sets environment variables: no other thread may run (and read the environment) meanwhile.
pub unsafe fn select() -> Option<Selection> {
    let host = Host {
        env: &|name| env::var_os(name).is_some_and(|v| !v.is_empty()),
        gpus: render_node_drivers(Path::new("/sys/class/drm")),
        icds: icd_files(),
        egl_vendors: egl_vendor_files(),
        gpu_buffers: &|| compositor::takes_gpu_buffers().unwrap_or(false),
    };
    let selection = plan(&host)?;
    // SAFETY: the caller guarantees no other thread runs.
    unsafe {
        if let Some(v) = &selection.vulkan {
            env::set_var(VULKAN_SELECT, v);
        }
        if let Some(v) = &selection.egl {
            env::set_var(EGL_FILENAMES, v);
        }
    }
    Some(selection)
}

const VULKAN_SELECT: &str = "VK_LOADER_DRIVERS_SELECT";
const EGL_FILENAMES: &str = "__EGL_VENDOR_LIBRARY_FILENAMES";

/// Set by the user (non-empty): driver selection is theirs, left alone.
const USER_CHOICE: &[&str] = &[
    "VK_ICD_FILENAMES",
    "VK_DRIVER_FILES",
    "VK_ADD_DRIVER_FILES",
    VULKAN_SELECT,
    "VK_LOADER_DRIVERS_DISABLE",
    EGL_FILENAMES,
    "__EGL_VENDOR_LIBRARY_DIRS",
    "DRI_PRIME",
    "__NV_PRIME_RENDER_OFFLOAD",
    "__NV_PRIME_RENDER_OFFLOAD_PROVIDER",
    "__VK_LAYER_NV_optimus",
    "__GLX_VENDOR_LIBRARY_NAME",
    "MESA_VK_DEVICE_SELECT",
    "MESA_LOADER_DRIVER_OVERRIDE",
    "LIBGL_ALWAYS_SOFTWARE",
];

/// What [`plan`] decides from.
struct Host<'a> {
    /// Whether an environment variable is set (non-empty).
    env: &'a dyn Fn(&str) -> bool,
    /// Kernel drivers of the DRM render nodes, without duplicates.
    gpus: Vec<String>,
    /// File names of the installed Vulkan ICD manifests.
    icds: Vec<String>,
    /// glvnd EGL vendor manifests, in glvnd's order, with their `library_path`.
    egl_vendors: Vec<(PathBuf, String)>,
    /// Whether the compositor is known to take GPU buffers (asked lazily).
    gpu_buffers: &'a dyn Fn() -> bool,
}

/// Whose EGL implementation drives a GPU.
#[derive(Debug, Clone, Copy, PartialEq)]
enum EglVendor {
    Nvidia,
    Mesa,
}

/// A GPU kernel driver's Vulkan ICD manifest name prefixes and EGL vendor. `None`: unknown.
fn drivers_of(kernel_driver: &str) -> Option<(&'static [&'static str], EglVendor)> {
    Some(match kernel_driver {
        "nvidia" => (&["nvidia_icd"], EglVendor::Nvidia),
        "nouveau" => (&["nouveau_icd"], EglVendor::Mesa),
        // RADV, AMDVLK, AMD's proprietary driver.
        "amdgpu" => (&["radeon_icd", "amd_icd", "amd_pro_icd"], EglVendor::Mesa),
        "radeon" => (&["radeon_icd"], EglVendor::Mesa),
        "i915" | "xe" => (&["intel_icd", "intel_hasvk_icd"], EglVendor::Mesa),
        "virtio_gpu" => (&["virtio_icd"], EglVendor::Mesa),
        "msm" => (&["freedreno_icd"], EglVendor::Mesa),
        "panfrost" | "panthor" => (&["panfrost_icd"], EglVendor::Mesa),
        "asahi" => (&["asahi_icd"], EglVendor::Mesa),
        "v3d" | "vc4" => (&["broadcom_icd"], EglVendor::Mesa),
        "powervr" => (&["powervr_mesa_icd"], EglVendor::Mesa),
        _ => return None,
    })
}

/// The selection for `host`, `None` when nothing should change.
fn plan(host: &Host) -> Option<Selection> {
    if host.gpus.is_empty() || USER_CHOICE.iter().any(|v| (host.env)(v)) {
        return None;
    }
    let drivers: Vec<_> = host
        .gpus
        .iter()
        .map(|g| drivers_of(g))
        .collect::<Option<_>>()?;
    let icds: Vec<&str> = host
        .icds
        .iter()
        .map(String::as_str)
        .filter(|f| {
            drivers
                .iter()
                .any(|(p, _)| p.iter().any(|p| f.starts_with(p)))
        })
        .collect();
    // Only when it leaves something out; all installed drivers kept is no change.
    let vulkan = (!icds.is_empty() && icds.len() < host.icds.len()).then(|| icds.join(","));
    // Vendors that serve none of the GPUs are left out; unknown ones are kept. Mesa's is also
    // the software fallback (its `wl_shm` path): it stays unless the compositor takes GPU
    // buffers, asked only when that decides it.
    let serves = |v: EglVendor| drivers.iter().any(|d| d.1 == v);
    let keep_mesa = serves(EglVendor::Mesa)
        || (host
            .egl_vendors
            .iter()
            .any(|(_, lib)| egl_vendor_of(lib) == Some(EglVendor::Mesa))
            && !(host.gpu_buffers)());
    let kept: Vec<_> = host
        .egl_vendors
        .iter()
        .filter(|(_, lib)| match egl_vendor_of(lib) {
            Some(EglVendor::Mesa) => keep_mesa,
            Some(v) => serves(v),
            None => true,
        })
        .collect();
    let serves_a_gpu = kept.iter().any(|(_, lib)| egl_vendor_of(lib).is_some());
    let egl = (serves_a_gpu && kept.len() < host.egl_vendors.len())
        .then(|| join_paths(kept.iter().map(|(path, _)| path.as_path())));
    (vulkan.is_some() || egl.is_some()).then(|| Selection {
        gpus: host.gpus.clone(),
        vulkan,
        egl,
    })
}

fn egl_vendor_of(library: &str) -> Option<EglVendor> {
    let name = Path::new(library).file_name()?.to_str()?;
    if name.starts_with("libEGL_nvidia") {
        Some(EglVendor::Nvidia)
    } else if name.starts_with("libEGL_mesa") {
        Some(EglVendor::Mesa)
    } else {
        None
    }
}

/// glvnd's list separator is `:`.
fn join_paths<'a>(paths: impl Iterator<Item = &'a Path>) -> String {
    let mut out = String::new();
    for (i, p) in paths.enumerate() {
        if i > 0 {
            out.push(':');
        }
        out.push_str(&p.to_string_lossy());
    }
    out
}

/// The kernel drivers of `drm`'s render nodes (`renderD*/device/driver` links), deduplicated.
fn render_node_drivers(drm: &Path) -> Vec<String> {
    let mut drivers = Vec::new();
    let Ok(entries) = fs::read_dir(drm) else {
        return drivers;
    };
    for entry in entries.flatten() {
        if !entry.file_name().to_string_lossy().starts_with("renderD") {
            continue;
        }
        let Ok(link) = fs::read_link(entry.path().join("device/driver")) else {
            continue;
        };
        if let Some(name) = link.file_name().and_then(|n| n.to_str())
            && !drivers.iter().any(|d| d == name)
        {
            drivers.push(name.to_owned());
        }
    }
    drivers
}

/// The `.json` file names in `dirs`.
fn json_files(dirs: &[PathBuf]) -> Vec<(PathBuf, String)> {
    let mut out = Vec::new();
    for dir in dirs {
        let Ok(entries) = fs::read_dir(dir) else {
            continue;
        };
        let mut names: Vec<String> = entries
            .flatten()
            .filter_map(|e| e.file_name().into_string().ok())
            .filter(|n| n.ends_with(".json"))
            .collect();
        names.sort();
        out.extend(names.into_iter().map(|n| (dir.join(&n), n)));
    }
    out
}

/// Search path list from `var`, else `default` (XDG base directory style).
fn dirs_from(var: &str, default: &str) -> Vec<PathBuf> {
    let value = env::var_os(var).filter(|v| !v.is_empty());
    let value = value.unwrap_or_else(|| OsString::from(default));
    env::split_paths(&value).collect()
}

/// Installed Vulkan ICD manifest file names, from the loader's search path on Linux.
fn icd_files() -> Vec<String> {
    let home = env::var_os("HOME").map(PathBuf::from);
    let mut dirs = Vec::new();
    match env::var_os("XDG_CONFIG_HOME").filter(|v| !v.is_empty()) {
        Some(d) => dirs.push(PathBuf::from(d)),
        None => dirs.extend(home.as_ref().map(|h| h.join(".config"))),
    }
    dirs.extend(dirs_from("XDG_CONFIG_DIRS", "/etc/xdg"));
    dirs.push(PathBuf::from("/etc"));
    match env::var_os("XDG_DATA_HOME").filter(|v| !v.is_empty()) {
        Some(d) => dirs.push(PathBuf::from(d)),
        None => dirs.extend(home.as_ref().map(|h| h.join(".local/share"))),
    }
    dirs.extend(dirs_from("XDG_DATA_DIRS", "/usr/local/share:/usr/share"));
    let dirs: Vec<PathBuf> = dirs.iter().map(|d| d.join("vulkan/icd.d")).collect();
    let mut names: Vec<String> = json_files(&dirs).into_iter().map(|(_, n)| n).collect();
    names.sort();
    names.dedup();
    names
}

/// glvnd's EGL vendor manifests (its default directories) with their `library_path`.
fn egl_vendor_files() -> Vec<(PathBuf, String)> {
    let dirs = [
        PathBuf::from("/etc/glvnd/egl_vendor.d"),
        PathBuf::from("/usr/share/glvnd/egl_vendor.d"),
    ];
    manifests(&dirs)
}

/// The driver manifests in `dirs` (see [`json_files`]) with their `library_path`.
fn manifests(dirs: &[PathBuf]) -> Vec<(PathBuf, String)> {
    json_files(dirs)
        .into_iter()
        .filter_map(|(path, _)| {
            let library = library_path(&fs::read_to_string(&path).ok()?)?;
            Some((path, library))
        })
        .collect()
}

/// The `"library_path"` string of a driver manifest (no escapes in practice).
fn library_path(json: &str) -> Option<String> {
    let rest = &json[json.find("\"library_path\"")? + "\"library_path\"".len()..];
    let rest = rest.trim_start().strip_prefix(':')?.trim_start();
    let rest = rest.strip_prefix('"')?;
    Some(rest[..rest.find('"')?].to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn host<'a>(
        env: &'a dyn Fn(&str) -> bool,
        gpus: &[&str],
        icds: &[&str],
        egl: &[(&str, &str)],
    ) -> Host<'a> {
        Host {
            env,
            gpu_buffers: &|| true,
            gpus: gpus.iter().map(|s| s.to_string()).collect(),
            icds: icds.iter().map(|s| s.to_string()).collect(),
            egl_vendors: egl
                .iter()
                .map(|(p, l)| (PathBuf::from(p), l.to_string()))
                .collect(),
        }
    }

    const NO_ENV: &dyn Fn(&str) -> bool = &|_| false;
    const EGL: &[(&str, &str)] = &[
        (
            "/usr/share/glvnd/egl_vendor.d/10_nvidia.json",
            "libEGL_nvidia.so.0",
        ),
        (
            "/usr/share/glvnd/egl_vendor.d/50_mesa.json",
            "libEGL_mesa.so.0",
        ),
    ];
    const ICDS: &[&str] = &[
        "lvp_icd.x86_64.json",
        "nvidia_icd.json",
        "radeon_icd.x86_64.json",
    ];

    #[test]
    fn amd_drops_nvidia_and_lavapipe() {
        let s = plan(&host(NO_ENV, &["amdgpu"], ICDS, EGL)).unwrap();
        assert_eq!(s.vulkan.as_deref(), Some("radeon_icd.x86_64.json"));
        assert_eq!(
            s.egl.as_deref(),
            Some("/usr/share/glvnd/egl_vendor.d/50_mesa.json")
        );
    }

    #[test]
    fn nvidia_drops_mesa_egl() {
        let s = plan(&host(NO_ENV, &["nvidia"], &["nvidia_icd.json"], EGL)).unwrap();
        // Its only ICD is installed: no Vulkan change.
        assert_eq!(s.vulkan, None);
        assert_eq!(
            s.egl.as_deref(),
            Some("/usr/share/glvnd/egl_vendor.d/10_nvidia.json")
        );
    }

    #[test]
    fn nvidia_keeps_mesa_egl_without_gpu_buffers() {
        let mut h = host(NO_ENV, &["nvidia"], &["nvidia_icd.json"], EGL);
        h.gpu_buffers = &|| false;
        assert_eq!(plan(&h), None);
    }

    #[test]
    fn amd_never_asks_the_compositor() {
        let mut h = host(NO_ENV, &["amdgpu"], ICDS, EGL);
        h.gpu_buffers = &|| panic!("asked");
        assert!(plan(&h).unwrap().egl.is_some());
    }

    #[test]
    fn hybrid_keeps_both_gpus() {
        let s = plan(&host(NO_ENV, &["i915", "nvidia"], ICDS, EGL)).unwrap();
        assert_eq!(s.vulkan.as_deref(), Some("nvidia_icd.json"));
        // Both EGL vendors are needed: unchanged.
        assert_eq!(s.egl, None);
    }

    #[test]
    fn user_or_prime_env_leaves_everything() {
        for var in [
            "DRI_PRIME",
            "__NV_PRIME_RENDER_OFFLOAD",
            "VK_ICD_FILENAMES",
            EGL_FILENAMES,
        ] {
            let env = |v: &str| v == var;
            assert_eq!(plan(&host(&env, &["amdgpu"], ICDS, EGL)), None, "{var}");
        }
    }

    #[test]
    fn unknown_or_missing_gpu_changes_nothing() {
        assert_eq!(plan(&host(NO_ENV, &["amdgpu", "mystery"], ICDS, EGL)), None);
        assert_eq!(plan(&host(NO_ENV, &[], ICDS, EGL)), None);
    }

    #[test]
    fn no_matching_driver_installed_keeps_that_loader() {
        // An Intel GPU without ANV (lavapipe only) and NVIDIA's EGL installed by mistake.
        let s = plan(&host(NO_ENV, &["i915"], &["lvp_icd.x86_64.json"], EGL)).unwrap();
        assert_eq!(s.vulkan, None);
        assert!(s.egl.is_some());
        // No vendor of a known driver would be left: unchanged.
        let nv_only = &EGL[..1];
        assert_eq!(plan(&host(NO_ENV, &["i915"], &[], nv_only)), None);
    }

    #[test]
    fn unknown_egl_vendors_are_kept() {
        let egl = [
            ("/etc/glvnd/egl_vendor.d/20_other.json", "libEGL_other.so"),
            EGL[0],
            EGL[1],
        ];
        let s = plan(&host(NO_ENV, &["amdgpu"], &[], &egl)).unwrap();
        assert_eq!(
            s.egl.as_deref(),
            Some(
                "/etc/glvnd/egl_vendor.d/20_other.json:/usr/share/glvnd/egl_vendor.d/50_mesa.json"
            )
        );
    }

    #[test]
    fn reads_library_path() {
        let json = r#"{ "file_format_version" : "1.0.0",
            "ICD" : { "library_path" : "libEGL_mesa.so.0" } }"#;
        assert_eq!(library_path(json).as_deref(), Some("libEGL_mesa.so.0"));
        assert_eq!(library_path("{}"), None);
    }

    #[test]
    fn reads_render_node_drivers() {
        let root = std::env::temp_dir().join(format!("gpu-driver-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        for (node, driver) in [
            ("renderD128", "amdgpu"),
            ("renderD129", "amdgpu"),
            ("card0", "x"),
        ] {
            let dev = root.join(node).join("device");
            fs::create_dir_all(&dev).unwrap();
            std::os::unix::fs::symlink(
                format!("../../bus/pci/drivers/{driver}"),
                dev.join("driver"),
            )
            .unwrap();
        }
        assert_eq!(render_node_drivers(&root), ["amdgpu"]);
        fs::remove_dir_all(&root).unwrap();
    }
}
