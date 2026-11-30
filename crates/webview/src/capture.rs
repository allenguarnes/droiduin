//! The capture devices pages get from `getUserMedia`: never the PC's own. Chromium's capture
//! runs on its fake-device factories, which read files:
//!
//! - the camera: the app's camera file (`webview::CAMERA_ENV`), a Y4M stream of one frame
//!   that the app's process keeps current from Droiduin's camera (the webcam through the
//!   portal for an app allowed it, else the placeholder picture) while a page captures, and
//!   that is black otherwise (the app's `webview::camera`). Chromium reads the
//!   frame again at the file's rate (`FileVideoCaptureDevice`), so it sees each new one;
//! - the microphone: silence, as "Allow privately" records (a short silent WAV that Chromium
//!   loops, `--use-file-for-fake-audio-capture`).
//!
//! So Chromium never opens `/dev/video*`, a sound card or the camera portal: what a page
//! captures is what the app may capture, and only after the app granted the page (see
//! `browser::permissions`). Without the camera file the fake factory lists no camera.

use std::{path::Path, sync::OnceLock};

/// The switches, once [`prepare`]d.
static SWITCHES: OnceLock<Vec<(&'static str, String)>> = OnceLock::new();

/// Sample rate and length of the silence.
const RATE: u32 = 48_000;
const SILENCE_MS: u32 = 100;

/// Writes the silence into `data_dir` and sets the switches (before CEF starts).
pub fn prepare(data_dir: &Path) {
    let mut switches = Vec::with_capacity(3);
    match std::env::var(webview::CAMERA_ENV) {
        Ok(camera) if !camera.is_empty() => {
            switches.push(("use-fake-device-for-media-stream", String::new()));
            switches.push(("use-file-for-fake-video-capture", camera));
        }
        _ => switches.push(("use-fake-device-for-media-stream", "device-count=0".into())),
    }
    let silence = data_dir.join("silence.wav");
    match std::fs::write(&silence, wav_silence(RATE, SILENCE_MS)) {
        Ok(()) => switches.push((
            "use-file-for-fake-audio-capture",
            silence.to_string_lossy().into_owned(),
        )),
        Err(e) => eprintln!("webview: {}: {e}", silence.display()),
    }
    _ = SWITCHES.set(switches);
}

/// The browser process's capture switches.
pub fn switches() -> &'static [(&'static str, String)] {
    SWITCHES.get().map_or(&[], Vec::as_slice)
}

/// A mono 16-bit PCM WAV of `ms` milliseconds of silence at `rate` Hz.
fn wav_silence(rate: u32, ms: u32) -> Vec<u8> {
    let data = rate * ms / 1000 * 2;
    let mut out = Vec::with_capacity(44 + data as usize);
    out.extend_from_slice(b"RIFF");
    out.extend_from_slice(&(36 + data).to_le_bytes());
    out.extend_from_slice(b"WAVEfmt ");
    out.extend_from_slice(&16u32.to_le_bytes());
    out.extend_from_slice(&1u16.to_le_bytes()); // PCM
    out.extend_from_slice(&1u16.to_le_bytes()); // mono
    out.extend_from_slice(&rate.to_le_bytes());
    out.extend_from_slice(&(rate * 2).to_le_bytes());
    out.extend_from_slice(&2u16.to_le_bytes());
    out.extend_from_slice(&16u16.to_le_bytes());
    out.extend_from_slice(b"data");
    out.extend_from_slice(&data.to_le_bytes());
    out.resize(44 + data as usize, 0);
    out
}

#[cfg(test)]
mod tests {
    #[test]
    fn silence_is_a_wav_of_that_length() {
        let wav = super::wav_silence(48_000, 100);
        assert_eq!(wav.len(), 44 + 9600);
        assert_eq!(&wav[..4], b"RIFF");
        assert_eq!(
            u32::from_le_bytes(wav[4..8].try_into().unwrap()) as usize,
            wav.len() - 8
        );
        assert_eq!(u32::from_le_bytes(wav[40..44].try_into().unwrap()), 9600);
        assert!(wav[44..].iter().all(|&b| b == 0));
    }
}
