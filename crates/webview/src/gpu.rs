//! Whether pages get the GPU, and Chromium's switches for it.
//!
//! As in Android's WebView, pages get WebGL 1 and 2, and WebGPU (`WebGPUService`, on by
//! default on Android and off on Linux), on the host's GPU, subject to Chromium's own GPU
//! blocklists. On the headless Ozone platform the GPU process draws through ANGLE on Vulkan
//! (`--use-angle=vulkan`; its GL-on-EGL backend works too but costs ~20 MB more in the GPU
//! process on RADV); WebGPU needs Chromium's `Vulkan` feature for Dawn on Linux. Frames are
//! still composited in software (`--disable-gpu-compositing`): `OnPaint` hands us CPU pixels
//! either way, so the rest of a page draws as without a GPU, and only WebGL and WebGPU
//! canvases render on the GPU (read back once per frame they change).
//!
//! Without a usable GPU there is none of it, as on an Android device without one: no
//! SwiftShader (`--disable-software-rasterizer`), and the GPU process is not used for
//! drawing at all (`--disable-gpu`). A usable GPU is a render node this process can open
//! (`/dev/dri/renderD*`, which also keeps Vulkan's software drivers, such as lavapipe, from
//! standing in for one) unless the app renders without the GPU (`GPU_ENV`, see there).
//! Chromium's checks still apply after ours: a GPU process that fails to start leaves
//! pages without WebGL.

use std::path::Path;

use webview::GPU_ENV;

/// Decides, in the browser process before any thread starts, whether pages get the GPU (see
/// the module docs), and leaves the answer in `GPU_ENV` for [`enabled`] there and in every
/// subprocess (which inherit it: sandboxed ones could not look for a render node).
///
/// # Safety
/// No other thread may run.
pub unsafe fn decide() {
    let usable = std::env::var_os(GPU_ENV).is_none_or(|v| v != "0") && render_node();
    // SAFETY: the caller guarantees no other thread runs.
    unsafe { std::env::set_var(GPU_ENV, if usable { "1" } else { "0" }) };
}

/// Whether pages get the GPU, as [`decide`] found.
pub fn enabled() -> bool {
    std::env::var_os(GPU_ENV).is_some_and(|v| v == "1")
}

/// Whether there is a render node this process can open.
fn render_node() -> bool {
    let Ok(dir) = std::fs::read_dir("/dev/dri") else {
        return false;
    };
    dir.flatten()
        .any(|e| e.file_name().as_encoded_bytes().starts_with(b"renderD") && openable(&e.path()))
}

fn openable(path: &Path) -> bool {
    rustix::fs::access(
        path,
        rustix::fs::Access::READ_OK | rustix::fs::Access::WRITE_OK,
    )
    .is_ok()
}

/// The switches for every process: the GPU for WebGL and WebGPU, or none.
pub fn switches(enabled: bool) -> &'static [(&'static str, &'static str)] {
    if enabled {
        &[
            ("use-angle", "vulkan"),
            ("disable-gpu-compositing", ""),
            ("disable-software-rasterizer", ""),
        ]
    } else {
        &[("disable-gpu", ""), ("disable-gpu-compositing", "")]
    }
}

/// The features the browser process enables for the GPU (added to `--enable-features`).
pub fn features(enabled: bool) -> &'static str {
    if enabled { ",Vulkan,WebGPUService" } else { "" }
}
