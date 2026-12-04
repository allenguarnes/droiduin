//! Which of NVIDIA's EGL Wayland platforms a process uses: egl-wayland (v1) where
//! egl-wayland2 is installed too.
//!
//! NVIDIA's libEGL loads its window-system platforms as external platform libraries, listed by
//! JSON manifests in `/etc/egl/egl_external_platform.d` then
//! `/usr/share/egl/egl_external_platform.d` (each directory's files in name order), unless
//! `__EGL_EXTERNAL_PLATFORM_CONFIG_FILENAMES` (manifests, `:`-separated) or
//! `__EGL_EXTERNAL_PLATFORM_CONFIG_DIRS` names others. Recent drivers install egl-wayland2
//! (`09_nvidia_wayland2.json`) beside egl-wayland (`10_nvidia_wayland.json`), and the first
//! takes Wayland. egl-wayland2 1.0.2 creates a window surface asked for
//! `EGL_GL_COLORSPACE_SRGB_KHR` and reports it sRGB, but its framebuffer stays linear: what an
//! app renders in linear terms, leaving the encoding to the framebuffer (Unity's linear color
//! space), comes out dark. egl-wayland encodes, as Mesa does.
//!
//! So on a machine with an NVIDIA GPU, where both are installed (egl-wayland's library too) and
//! the user names no manifests, [`select`] lists every manifest but egl-wayland2's, for this
//! process and the ones it starts; with egl-wayland2 alone it changes nothing and says so, for
//! the caller to warn.
//!
//! Reference: the variables and directories NVIDIA's `libEGL_nvidia.so` reads (driver 620),
//! NVIDIA's eglexternalplatform (the manifest format).

use std::{
    env,
    path::{Path, PathBuf},
};

use super::{join_paths, manifests, render_node_drivers};

const FILENAMES: &str = "__EGL_EXTERNAL_PLATFORM_CONFIG_FILENAMES";
const DIRS: &str = "__EGL_EXTERNAL_PLATFORM_CONFIG_DIRS";

/// NVIDIA's libEGL's default manifest directories, in its search order.
const DEFAULT_DIRS: [&str; 2] = [
    "/etc/egl/egl_external_platform.d",
    "/usr/share/egl/egl_external_platform.d",
];

/// Where the dynamic loader finds a library named without a path, on the distributions'
/// layouts.
const LIBRARY_DIRS: [&str; 6] = [
    "/usr/lib64",
    "/usr/lib/x86_64-linux-gnu",
    "/usr/lib",
    "/lib64",
    "/lib/x86_64-linux-gnu",
    "/lib",
];

/// What [`select`] found where it matters (an NVIDIA GPU, egl-wayland2 installed).
#[derive(Debug, PartialEq)]
pub enum WaylandPlatform {
    /// egl-wayland takes Wayland: `__EGL_EXTERNAL_PLATFORM_CONFIG_FILENAMES` is now this.
    EglWayland(String),
    /// Only egl-wayland2 is installed: sRGB window surfaces come out dark.
    Wayland2Only,
}

/// Makes NVIDIA's libEGL use egl-wayland rather than egl-wayland2 (see the module docs), for
/// this process and the ones it starts. `None`: no NVIDIA GPU, no egl-wayland2, or the user
/// names the manifests.
///
/// # Safety
/// Sets an environment variable: no other thread may run (and read the environment)
/// meanwhile.
pub unsafe fn select() -> Option<WaylandPlatform> {
    let set = |name| env::var_os(name).is_some_and(|v| !v.is_empty());
    if set(FILENAMES) || set(DIRS) {
        return None;
    }
    if !render_node_drivers(Path::new("/sys/class/drm"))
        .iter()
        .any(|d| d == "nvidia")
    {
        return None;
    }
    let dirs = DEFAULT_DIRS.map(PathBuf::from);
    // In the loader's order: `json_files` sorts each directory's names.
    let choice = choose(&manifests(&dirs), &installed)?;
    if let WaylandPlatform::EglWayland(list) = &choice {
        // SAFETY: the caller guarantees no other thread runs.
        unsafe { env::set_var(FILENAMES, list) };
    }
    Some(choice)
}

/// The library's file name stem: `libnvidia-egl-wayland2` of `libnvidia-egl-wayland2.so.1`.
fn stem(library: &str) -> &str {
    let name = Path::new(library)
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or(library);
    name.split_once(".so").map_or(name, |(stem, _)| stem)
}

/// The choice for `manifests` (in the loader's order), `None` without egl-wayland2.
/// `installed` tells whether a manifest's library is there.
fn choose(
    manifests: &[(PathBuf, String)],
    installed: &dyn Fn(&str) -> bool,
) -> Option<WaylandPlatform> {
    const V2: &str = "libnvidia-egl-wayland2";
    manifests.iter().find(|(_, lib)| stem(lib) == V2)?;
    if !manifests
        .iter()
        .any(|(_, lib)| stem(lib) == "libnvidia-egl-wayland" && installed(lib))
    {
        return Some(WaylandPlatform::Wayland2Only);
    }
    let kept = manifests
        .iter()
        .filter(|(_, lib)| stem(lib) != V2)
        .map(|(path, _)| path.as_path());
    Some(WaylandPlatform::EglWayland(join_paths(kept)))
}

/// Whether `library` (a manifest's `library_path`) is on disk.
fn installed(library: &str) -> bool {
    if library.starts_with('/') {
        return Path::new(library).is_file();
    }
    LIBRARY_DIRS
        .iter()
        .any(|d| Path::new(d).join(library).is_file())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    const V2: &str = r#"{ "file_format_version" : "1.0.0",
        "ICD" : { "library_path" : "libnvidia-egl-wayland2.so.1" } }"#;
    const V1: &str = r#"{ "file_format_version" : "1.0.0",
        "ICD" : { "library_path" : "libnvidia-egl-wayland.so.1" } }"#;
    const GBM: &str = r#"{ "file_format_version" : "1.0.0",
        "ICD" : { "library_path" : "libnvidia-egl-gbm.so.1" } }"#;

    /// A fresh directory under the workspace's `target/`.
    fn temp(name: &str) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/gpu-driver-tests")
            .join(format!("{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn write(dir: &Path, files: &[(&str, &str)]) {
        fs::create_dir_all(dir).unwrap();
        for (name, json) in files {
            fs::write(dir.join(name), json).unwrap();
        }
    }

    const ALL: &dyn Fn(&str) -> bool = &|_| true;

    #[test]
    fn both_installed_lists_all_but_wayland2_in_loader_order() {
        let root = temp("both");
        let (etc, usr) = (root.join("etc"), root.join("usr"));
        write(&etc, &[("30_local.json", GBM)]);
        write(
            &usr,
            &[
                ("15_nvidia_gbm.json", GBM),
                ("09_nvidia_wayland2.json", V2),
                ("10_nvidia_wayland.json", V1),
                ("README", "not a manifest"),
            ],
        );
        let found = manifests(&[etc.clone(), usr.clone(), root.join("missing")]);
        let want = [
            etc.join("30_local.json"),
            usr.join("10_nvidia_wayland.json"),
            usr.join("15_nvidia_gbm.json"),
        ]
        .map(|p| p.display().to_string())
        .join(":");
        assert_eq!(choose(&found, ALL), Some(WaylandPlatform::EglWayland(want)));
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn wayland2_alone_or_without_v1_library_is_reported() {
        let root = temp("alone");
        write(
            &root,
            &[("09_nvidia_wayland2.json", V2), ("15_nvidia_gbm.json", GBM)],
        );
        let found = manifests(std::slice::from_ref(&root));
        assert_eq!(choose(&found, ALL), Some(WaylandPlatform::Wayland2Only));
        write(&root, &[("10_nvidia_wayland.json", V1)]);
        let found = manifests(std::slice::from_ref(&root));
        let no_v1 = |lib: &str| stem(lib) != "libnvidia-egl-wayland";
        assert_eq!(choose(&found, &no_v1), Some(WaylandPlatform::Wayland2Only));
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn without_wayland2_nothing_changes() {
        let root = temp("v1");
        write(
            &root,
            &[("10_nvidia_wayland.json", V1), ("15_nvidia_gbm.json", GBM)],
        );
        assert_eq!(choose(&manifests(std::slice::from_ref(&root)), ALL), None);
        assert_eq!(choose(&[], ALL), None);
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn stems() {
        assert_eq!(
            stem("libnvidia-egl-wayland2.so.1"),
            "libnvidia-egl-wayland2"
        );
        assert_eq!(
            stem("/opt/nv/libnvidia-egl-wayland.so"),
            "libnvidia-egl-wayland"
        );
        assert_eq!(stem("libfoo"), "libfoo");
    }
}
