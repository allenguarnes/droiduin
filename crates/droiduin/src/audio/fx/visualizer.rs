/*
 * Copyright (C) 2010 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP system/media/audio_utils/fixedfft.cpp and frameworks/base/media/jni/audioeffect/Visualizer.cpp (doFft) @ android-15.0.0_r36

//! Visualizer capture: the mono mix of a session's output after its effects, kept in a
//! lock-free ring the audio thread writes and `Visualizer.getWaveForm`/`getFft` read.
//!
//! Waveforms are unsigned 8-bit (128 = silence) like AOSP's, scaled to full range per capture
//! in `SCALING_MODE_NORMALIZED`. FFTs are AOSP's: its 16-bit fixed-point radix-2 transform of
//! the 8-bit waveform, packed as `Visualizer.getFft` documents, so bar heights match Android.
//!
//! When several streams of one session play at once, one of them feeds the capture (the first
//! to play, until it stops for [`HANDOVER_NANOS`]), so the ring never interleaves two streams.

use std::sync::{
    LazyLock,
    atomic::{AtomicI16, AtomicI64, AtomicU32, Ordering},
};

/// Visualizer.getCaptureSizeRange (AOSP's VISUALIZER_CAPTURE_SIZE_MIN/MAX).
pub(crate) const CAPTURE_MIN: usize = 128;
pub(crate) const CAPTURE_MAX: usize = 1024;
const RING: usize = 4096;
/// After this long without the owner writing, another stream may take the capture; after it
/// without anyone writing, captures read as silence (AOSP zeroes a capture idle for 1 s).
const HANDOVER_NANOS: i64 = 100_000_000;
const STALE_NANOS: i64 = 1_000_000_000;

pub(crate) struct Capture {
    ring: [AtomicI16; RING],
    /// Samples written so far (wrapping); the ring index of the next one.
    written: AtomicU32,
    owner: AtomicU32,
    last: AtomicI64,
    rate: AtomicU32,
}

impl Capture {
    pub(crate) const fn new() -> Self {
        Self {
            ring: [const { AtomicI16::new(0) }; RING],
            written: AtomicU32::new(0),
            owner: AtomicU32::new(0),
            last: AtomicI64::new(i64::MIN / 2),
            rate: AtomicU32::new(0),
        }
    }

    /// The capturing stream's sample rate in Hz, or 0 before any capture.
    pub(crate) fn rate(&self) -> u32 {
        self.rate.load(Ordering::Relaxed)
    }

    /// Appends the mono mix of `block` from stream `id` (audio thread only).
    pub(crate) fn push(&self, block: &[f32], channels: usize, id: u32, rate: u32, now: i64) {
        let owner = self.owner.load(Ordering::Relaxed);
        if owner != id {
            if now - self.last.load(Ordering::Relaxed) < HANDOVER_NANOS {
                return;
            }
            self.owner.store(id, Ordering::Relaxed);
            self.rate.store(rate, Ordering::Relaxed);
        }
        let scale = 32767.0 / channels as f32;
        let mut at = self.written.load(Ordering::Relaxed);
        for frame in block.chunks_exact(channels) {
            let mono = (frame.iter().sum::<f32>() * scale).clamp(-32768.0, 32767.0);
            self.ring[at as usize % RING].store(mono as i16, Ordering::Relaxed);
            at = at.wrapping_add(1);
        }
        self.written.store(at, Ordering::Release);
        self.last.store(now, Ordering::Relaxed);
    }

    /// Copies the latest `out.len()` samples (16-bit), or zeros when nothing played lately;
    /// returns whether they are live.
    fn latest(&self, out: &mut [i16], now: i64) -> bool {
        if now - self.last.load(Ordering::Relaxed) > STALE_NANOS {
            out.fill(0);
            return false;
        }
        let end = self.written.load(Ordering::Acquire);
        let start = end.wrapping_sub(out.len() as u32);
        for (i, o) in out.iter_mut().enumerate() {
            *o = self.ring[start.wrapping_add(i as u32) as usize % RING].load(Ordering::Relaxed);
        }
        true
    }

    /// Fills `out` (128–1024 bytes) with the waveform as unsigned 8-bit samples.
    pub(crate) fn waveform(&self, out: &mut [u8], normalized: bool, now: i64) {
        let mut pcm = [0i16; CAPTURE_MAX];
        let pcm = &mut pcm[..out.len().min(CAPTURE_MAX)];
        self.latest(pcm, now);
        let peak = pcm.iter().map(|s| s.unsigned_abs()).max().unwrap_or(0);
        // As AOSP's normalized mode: scale this capture so its peak reaches 0.99 of full range.
        let scale = if normalized && peak > 0 {
            0.99 * 32768.0 / f32::from(peak)
        } else {
            1.0
        };
        for (o, s) in out.iter_mut().zip(pcm.iter()) {
            let v = (f32::from(*s) * scale / 256.0).round().clamp(-128.0, 127.0) as i8;
            *o = (v as u8) ^ 0x80;
        }
    }

    /// Peak and RMS of the last [`CAPTURE_MAX`] samples in millibels re full scale (−9600 for
    /// silence), as `Visualizer.getMeasurementPeakRms`.
    pub(crate) fn peak_rms(&self, now: i64) -> (i32, i32) {
        let mut pcm = [0i16; CAPTURE_MAX];
        self.latest(&mut pcm, now);
        let (mut peak, mut sum) = (0f32, 0f64);
        for s in pcm {
            let v = f32::from(s) / 32768.0;
            peak = peak.max(v.abs());
            sum += f64::from(v * v);
        }
        let mb = |linear: f64| {
            if linear <= 0.0 {
                -9600
            } else {
                ((2000.0 * linear.log10()).round() as i32).max(-9600)
            }
        };
        (mb(f64::from(peak)), mb((sum / CAPTURE_MAX as f64).sqrt()))
    }
}

/// `Visualizer.getFft` from a waveform of the same size (AOSP's `Visualizer::doFft`).
pub(crate) fn fft(waveform: &[u8], out: &mut [u8]) {
    let n = waveform.len().min(out.len()).min(CAPTURE_MAX) & !1;
    let mut work = [0i32; CAPTURE_MAX / 2];
    let work = &mut work[..n / 2];
    let mut nonzero = 0;
    for (w, pair) in work.iter_mut().zip(waveform.as_chunks::<2>().0) {
        *w = (i32::from(pair[0] ^ 0x80) << 24) | (i32::from(pair[1] ^ 0x80) << 8);
        nonzero |= *w;
    }
    if nonzero != 0 {
        fixed_fft_real(work);
    }
    let fit = |mut v: i16| {
        while !(-128..=127).contains(&v) {
            v >>= 1;
        }
        v as i8 as u8
    };
    for (w, pair) in work.iter().zip(out.as_chunks_mut::<2>().0) {
        pair[0] = fit((*w >> 21) as i16);
        pair[1] = fit((*w as i16) >> 5);
    }
}

const LOG_FFT_SIZE: u32 = 10;
const MAX_FFT_SIZE: usize = 1 << LOG_FFT_SIZE;

/// AOSP's twiddle table: `-sin` and `-cos` of 2πk/1024 in Q15, packed high/low.
static TWIDDLE: LazyLock<[i32; MAX_FFT_SIZE / 4]> = LazyLock::new(|| {
    std::array::from_fn(|k| {
        let a = 2.0 * std::f64::consts::PI * k as f64 / MAX_FFT_SIZE as f64;
        let q15 = |x: f64| (x * 32768.0).round().clamp(-32768.0, 32767.0) as i16 as u16;
        ((u32::from(q15(-a.sin())) << 16) | u32::from(q15(-a.cos()))) as i32
    })
});

/// The product of conj(a) and b on packed 16-bit complex values.
fn mult(a: i32, b: i32) -> i32 {
    let (ar, ai) = (a >> 16, i32::from(a as i16));
    let (br, bi) = (b >> 16, i32::from(b as i16));
    ((ar.wrapping_mul(br).wrapping_add(ai.wrapping_mul(bi))) & !0xFFFF)
        | ((ar.wrapping_mul(bi).wrapping_sub(ai.wrapping_mul(br)) >> 16) & 0xFFFF)
}

fn half(a: i32) -> i32 {
    ((a >> 1) & !0x8000) | (a & 0x8000)
}

fn fixed_fft(v: &mut [i32]) {
    let n = v.len();
    let mut scale = LOG_FFT_SIZE;
    let mut r = 0;
    for i in 1..n {
        let mut p = n;
        loop {
            p >>= 1;
            r ^= p;
            if r & p != 0 {
                break;
            }
        }
        if i < r {
            v.swap(i, r);
        }
    }
    let mut p = 1;
    while p < n {
        scale -= 1;
        for i in (0..n).step_by(p << 1) {
            let x = half(v[i]);
            let y = half(v[i + p]);
            v[i] = x.wrapping_add(y);
            v[i + p] = x.wrapping_sub(y);
        }
        for r in 1..p {
            let mut w = (MAX_FFT_SIZE / 4) as i32 - ((r as i32) << scale);
            let sign = w >> 31;
            w = TWIDDLE[((w ^ sign) - sign) as usize] ^ (sign << 16);
            for i in (r..n).step_by(p << 1) {
                let x = half(v[i]);
                let y = mult(w, v[i + p]);
                v[i] = x.wrapping_sub(y);
                v[i + p] = x.wrapping_add(y);
            }
        }
        p <<= 1;
    }
}

fn fixed_fft_real(v: &mut [i32]) {
    let n = v.len();
    let m = n >> 1;
    fixed_fft(v);
    let mut scale = LOG_FFT_SIZE;
    let mut i = 1;
    while i <= n {
        i <<= 1;
        scale -= 1;
    }
    v[0] = mult(!v[0], 0x8000_8000_u32 as i32);
    v[m] = half(v[m]);
    for i in 1..n >> 1 {
        let x = half(v[i]);
        let z = half(v[n - i]);
        let y = z.wrapping_sub(x ^ 0xFFFF);
        let x = half(x.wrapping_add(z ^ 0xFFFF));
        let y = mult(y, TWIDDLE[i << scale]);
        v[i] = x.wrapping_sub(y);
        v[n - i] = x.wrapping_add(y) ^ 0xFFFF;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sine(freq_bin: usize, n: usize, amp: f32) -> Vec<u8> {
        (0..n)
            .map(|i| {
                let v = (2.0 * std::f32::consts::PI * (freq_bin * i) as f32 / n as f32).sin();
                ((v * amp).round() as i8 as u8) ^ 0x80
            })
            .collect()
    }

    #[test]
    fn the_twiddles_match_aosps_table_corners() {
        // fixedfft.cpp's first, middle and last entries.
        assert_eq!(TWIDDLE[0] as u32, 0x0000_8000);
        assert_eq!(TWIDDLE[1] as u32, 0xff37_8001);
        assert_eq!(TWIDDLE[128] as u32, 0xa57e_a57e);
        assert_eq!(TWIDDLE[255] as u32, 0x8001_ff37);
    }

    #[test]
    fn a_sine_peaks_in_its_bin() {
        let wave = sine(32, 1024, 100.0);
        let mut out = [0u8; 1024];
        fft(&wave, &mut out);
        let mag = |k: usize| {
            let (re, im) = (f32::from(out[2 * k] as i8), f32::from(out[2 * k + 1] as i8));
            re.hypot(im)
        };
        let loudest = (1..512).max_by(|a, b| mag(*a).total_cmp(&mag(*b))).unwrap();
        assert_eq!(loudest, 32);
        assert!(mag(32) > 10.0 * mag(100).max(1.0));
    }

    #[test]
    fn silence_has_an_empty_spectrum() {
        let mut out = [1u8; 256];
        fft(&[0x80; 256], &mut out);
        assert!(out.iter().all(|b| *b == 0));
    }

    #[test]
    fn capture_returns_the_latest_samples_and_goes_silent_when_stale() {
        let c = Capture::new();
        let block: Vec<f32> = (0..2048)
            .map(|i| if i % 2 == 0 { 0.5 } else { -0.5 })
            .collect();
        c.push(&block, 1, 7, 48_000, 1000);
        assert_eq!(c.rate(), 48_000);
        let mut wave = [0u8; 128];
        c.waveform(&mut wave, false, 2000);
        assert_eq!(wave[126], 0x80 ^ 64u8);
        assert_eq!(wave[127], 0x80 ^ (-64i8 as u8));
        c.waveform(&mut wave, true, 2000);
        assert_eq!(wave[126], 0x80 ^ 127u8);
        // Another stream waits its turn while the owner is live.
        c.push(&[0.0; 64], 1, 8, 48_000, 2000);
        c.waveform(&mut wave, false, 3000);
        assert_eq!(wave[127], 0x80 ^ (-64i8 as u8));
        let (peak, rms) = c.peak_rms(3000);
        assert!(
            (peak + 602).abs() < 5 && (rms + 602).abs() < 5,
            "{peak} {rms}"
        );
        c.waveform(&mut wave, false, 3000 + STALE_NANOS + 1);
        assert!(wave.iter().all(|b| *b == 0x80));
    }
}
