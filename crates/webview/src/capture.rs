//! The capture devices pages get from `getUserMedia`: never the PC's own.
//!
//! - The camera: Chromium's video capture service (a utility process) runs on its fake-device
//!   factory, reading the app's camera file (`webview::CAMERA_ENV`), a Y4M stream of one frame
//!   that the app's process keeps current from Droiduin's camera (the webcam through the
//!   portal for an app allowed it, else the placeholder picture) while a page captures, and
//!   that is black otherwise (the app's `webview::camera`). Chromium reads the frame again at
//!   the file's rate (`FileVideoCaptureDevice`), so it sees each new one. Without the camera
//!   file the fake factory lists no camera. The switches go to that process only: in the
//!   browser process `--use-fake-device-for-media-stream` would also make the microphone a
//!   fake one.
//! - The microphone, as all audio: the app's audio endpoint, which Chromium reaches through
//!   libpulse (`PULSE_SERVER`, set by the app; see the app's `webview::pulse`). It records
//!   what the app may record, as the app's AudioRecord would.
//!
//! So Chromium never opens `/dev/video*`, a sound card or the camera portal: what a page
//! captures is what the app may capture, and only after the app granted the page (see
//! `browser::permissions`).

use crate::cef::{CefStr, call, cef_command_line_t, userfree};

/// The video capture service's `--utility-sub-type`.
const VIDEO_CAPTURE_SERVICE: &str = "video_capture.mojom.VideoCaptureService";

/// The capture switches of a process of `process_type` with `command_line`.
pub fn switches(
    process_type: &str,
    command_line: *mut cef_command_line_t,
) -> Vec<(&'static str, String)> {
    if process_type != "utility" {
        return Vec::new();
    }
    let sub_type = CefStr::new("utility-sub-type");
    if userfree(call!(command_line, get_switch_value, sub_type.as_ptr())) != VIDEO_CAPTURE_SERVICE {
        return Vec::new();
    }
    match std::env::var(webview::CAMERA_ENV) {
        Ok(camera) if !camera.is_empty() => vec![
            ("use-fake-device-for-media-stream", String::new()),
            ("use-file-for-fake-video-capture", camera),
        ],
        _ => vec![("use-fake-device-for-media-stream", "device-count=0".into())],
    }
}
