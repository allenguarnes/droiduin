//! Pitch for engines that can't shift it themselves (`Capabilities::pitch` false, Kokoro
//! among them): the helper shifts the PCM an engine returns before it reaches the client,
//! keeping its duration, so the engine's `Range` frames stay where they were.
//!
//! A shift by `p` is a time stretch by `p` (WSOLA: overlap-added Hann frames, each taken
//! where it best continues the previous one, within a small tolerance of where the stretch
//! puts it), then a resampling that reads the stretched audio `p` times as fast (a windowed
//! sinc, low-passed below the new Nyquist rate when `p > 1`). Unlike TD-PSOLA it needs no
//! pitch marks, so it treats voiced, unvoiced and non-speech audio alike, and it is cheap.
//!
//! It streams: audio goes in as the engine produces it and comes out once enough follows
//! (about a frame and a half plus the sinc's reach: 45 ms at 24 kHz), with all state carried
//! across chunks, so the output doesn't depend on how the input was cut. [`Shifter::finish`]
//! returns the rest: in all, exactly as many frames as went in. Android's pitch range is
//! 0.5 to 2.0; 1.0 never gets here (no shifter, no cost). Mono only: the helper passes other
//! layouts through unshifted.

use std::f32::consts::PI;

/// Android's pitch range.
const MIN: f32 = 0.5;
const MAX: f32 = 2.0;
/// The sinc's half width in zero crossings, and its table's steps per crossing.
const SINC_ZEROS: usize = 8;
const SINC_STEPS: usize = 64;

pub struct Shifter {
    /// The shift: also the stretch, and the resampler's step.
    factor: f64,
    // The stretch (WSOLA).
    /// Frame length; frames overlap by half (`hop`).
    frame: usize,
    hop: usize,
    /// How far a frame may move from where the stretch puts it.
    tolerance: usize,
    window: Vec<f32>,
    /// Input not yet behind every frame to come; `input[0]` is input sample `input_base`.
    /// Input indexes count `hop` silent samples before the first real one, so the first
    /// real sample gets a full frame overlap.
    input: Vec<f32>,
    input_base: usize,
    /// Real samples received.
    received: usize,
    /// The next frame to make.
    next_frame: usize,
    /// Where the previous frame started in the input.
    previous: usize,
    /// The previous frame's second half, still to be overlapped.
    tail: Vec<f32>,
    // The resampling.
    /// Stretched audio not yet behind every output sample to come; `stretched[0]` is
    /// stretched sample `stretched_base`.
    stretched: Vec<f32>,
    stretched_base: usize,
    /// Output samples made.
    made: usize,
    /// The sinc's low-pass cutoff (1.0: none) and reach in stretched samples.
    cutoff: f32,
    reach: usize,
    sinc: Vec<f32>,
}

impl Shifter {
    /// A shifter for `sample_rate` audio, by Android's `pitch` (clamped to 0.5..2.0).
    pub fn new(sample_rate: u32, pitch: f32) -> Shifter {
        let factor = if pitch.is_finite() {
            pitch.clamp(MIN, MAX)
        } else {
            1.0
        } as f64;
        // 25 ms frames, an even number of samples.
        let frame = ((sample_rate as usize / 40) & !1).max(16);
        let hop = frame / 2;
        let window = (0..frame)
            .map(|i| 0.5 - 0.5 * (2.0 * PI * i as f32 / frame as f32).cos())
            .collect();
        let cutoff = (1.0 / factor).min(1.0) as f32;
        let reach = (SINC_ZEROS as f32 / cutoff).ceil() as usize;
        let sinc = (0..=SINC_ZEROS * SINC_STEPS)
            .map(|i| {
                let u = i as f32 / SINC_STEPS as f32;
                let sinc = if i == 0 {
                    1.0
                } else {
                    (PI * u).sin() / (PI * u)
                };
                // Blackman window over the half width.
                let w = 0.42
                    + 0.5 * (PI * u / SINC_ZEROS as f32).cos()
                    + 0.08 * (2.0 * PI * u / SINC_ZEROS as f32).cos();
                cutoff * sinc * w
            })
            .collect();
        Shifter {
            factor,
            frame,
            hop,
            tolerance: hop / 2,
            window,
            input: vec![0.0; hop],
            input_base: 0,
            received: 0,
            next_frame: 0,
            previous: 0,
            tail: vec![0.0; hop],
            stretched: Vec::new(),
            stretched_base: 0,
            made: 0,
            cutoff,
            reach,
            sinc,
        }
    }

    /// Shifts `samples`, appending to `out` what is ready.
    pub fn process(&mut self, samples: &[i16], out: &mut Vec<i16>) {
        self.input
            .extend(samples.iter().map(|&s| s as f32 / 32768.0));
        self.received += samples.len();
        self.stretch(false);
        self.resample(None, out);
    }

    /// The rest, after the last [`Shifter::process`]: out has received exactly as many
    /// samples as went in.
    pub fn finish(mut self, out: &mut Vec<i16>) {
        // Silence after the end lets the last frames and taps complete.
        let pad = self.frame * 4 + self.tolerance + 2 * self.reach;
        self.input.resize(self.input.len() + pad, 0.0);
        self.stretch(true);
        self.stretched
            .resize(self.stretched.len() + self.reach + 2, 0.0);
        self.resample(Some(self.received), out);
        // Never short, whatever the rounding.
        if self.made < self.received {
            out.resize(out.len() + self.received - self.made, 0);
        }
    }

    /// Input index (counting the leading silence) where frame `k` would start unaligned.
    fn nominal(&self, k: usize) -> usize {
        (k as f64 * self.hop as f64 / self.factor).round() as usize
    }

    /// Makes every frame the buffered input allows: all that cover real input when
    /// `last`.
    fn stretch(&mut self, last: bool) {
        let input_end = self.input_base + self.input.len();
        loop {
            let k = self.next_frame;
            let nominal = self.nominal(k);
            if last && nominal > self.hop + self.received + self.frame {
                break;
            }
            let natural = self.previous + self.hop;
            let reach = (nominal + self.tolerance).max(natural) + self.frame;
            if reach > input_end {
                break;
            }
            let start = if k == 0 {
                0
            } else {
                self.best_start(nominal, natural)
            };
            let at = start - self.input_base;
            let segment = &self.input[at..at + self.frame];
            let (window, hop, tail) = (&self.window, self.hop, &mut self.tail);
            self.stretched
                .extend((0..hop).map(|i| tail[i] + window[i] * segment[i]));
            for i in 0..hop {
                tail[i] = window[hop + i] * segment[hop + i];
            }
            self.previous = start;
            self.next_frame += 1;
            // Keep what later frames may still read: from the next one's earliest start.
            let keep_from =
                (self.nominal(k + 1).saturating_sub(self.tolerance)).min(start + self.hop);
            if keep_from > self.input_base {
                self.input.drain(..keep_from - self.input_base);
                self.input_base = keep_from;
            }
        }
    }

    /// The start within `nominal ± tolerance` whose first half best matches the input that
    /// naturally follows the previous frame (normalized cross-correlation).
    fn best_start(&self, nominal: usize, natural: usize) -> usize {
        let len = self.hop;
        let first = nominal.saturating_sub(self.tolerance).max(self.input_base);
        let last = nominal + self.tolerance;
        let target = &self.input[natural - self.input_base..natural - self.input_base + len];
        let at = |c: usize| &self.input[c - self.input_base..c - self.input_base + len];
        let mut energy: f32 = at(first).iter().map(|x| x * x).sum();
        let (mut best, mut best_score) = (nominal.max(first), f32::MIN);
        for c in first..=last {
            if c > first {
                let out = self.input[c - 1 - self.input_base];
                let into = self.input[c - 1 + len - self.input_base];
                energy = (energy - out * out + into * into).max(0.0);
            }
            let dot: f32 = at(c).iter().zip(target).map(|(a, b)| a * b).sum();
            let score = dot / (energy + 1e-9).sqrt();
            if score > best_score {
                (best, best_score) = (c, score);
            }
        }
        best
    }

    /// Makes the output samples the stretched audio allows (up to `total` when given).
    fn resample(&mut self, total: Option<usize>, out: &mut Vec<i16>) {
        let stretched_end = self.stretched_base + self.stretched.len();
        let reach = self.reach as isize;
        loop {
            if total.is_some_and(|t| self.made >= t) {
                break;
            }
            // Output sample j is input sample j: in the stretch, (j + hop) * factor.
            let t = (self.made + self.hop) as f64 * self.factor;
            let center = t.floor() as isize;
            if center + reach + 1 > stretched_end as isize {
                break;
            }
            let frac = (t - center as f64) as f32;
            let mut acc = 0.0f32;
            for d in -reach + 1..=reach {
                let i = center + d;
                if i < self.stretched_base as isize {
                    continue;
                }
                let x = self.stretched[(i - self.stretched_base as isize) as usize];
                acc += x * self.kernel(d as f32 - frac);
            }
            out.push((acc * 32768.0).round().clamp(-32768.0, 32767.0) as i16);
            self.made += 1;
        }
        // Keep what later output samples may still read.
        let next = ((self.made + self.hop) as f64 * self.factor).floor() as usize;
        let keep_from = next.saturating_sub(self.reach);
        if keep_from > self.stretched_base {
            let n = (keep_from - self.stretched_base).min(self.stretched.len());
            self.stretched.drain(..n);
            self.stretched_base += n;
        }
    }

    /// The low-passed sinc at `d` stretched samples, from its table.
    fn kernel(&self, d: f32) -> f32 {
        let u = (d * self.cutoff).abs() * SINC_STEPS as f32;
        let i = u as usize;
        if i >= SINC_ZEROS * SINC_STEPS {
            return 0.0;
        }
        let f = u - i as f32;
        self.sinc[i] * (1.0 - f) + self.sinc[i + 1] * f
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sine(hz: f32, rate: u32, n: usize) -> Vec<i16> {
        (0..n)
            .map(|i| ((2.0 * PI * hz * i as f32 / rate as f32).sin() * 12000.0) as i16)
            .collect()
    }

    fn shift(samples: &[i16], rate: u32, pitch: f32, chunk: usize) -> Vec<i16> {
        let mut s = Shifter::new(rate, pitch);
        let mut out = Vec::new();
        for c in samples.chunks(chunk.max(1)) {
            s.process(c, &mut out);
        }
        s.finish(&mut out);
        out
    }

    /// The fundamental by autocorrelation: the first strong peak's lag.
    fn pitch_of(s: &[i16], rate: u32) -> f32 {
        let x: Vec<f32> = s.iter().map(|&v| v as f32).collect();
        let corr = |lag: usize| -> f32 {
            x[..x.len() - lag]
                .iter()
                .zip(&x[lag..])
                .map(|(a, b)| a * b)
                .sum()
        };
        let zero = corr(0);
        let (min_lag, max_lag) = (rate as usize / 1000, rate as usize / 60);
        let mut lag = min_lag;
        // Past the first dip, then to the top of the first peak above half the energy.
        while lag < max_lag && corr(lag) > 0.0 {
            lag += 1;
        }
        while lag < max_lag && corr(lag) < zero * 0.5 {
            lag += 1;
        }
        while lag < max_lag && corr(lag + 1) > corr(lag) {
            lag += 1;
        }
        // Parabolic refinement.
        let (a, b, c) = (corr(lag - 1), corr(lag), corr(lag + 1));
        let offset = 0.5 * (a - c) / (a - 2.0 * b + c);
        rate as f32 / (lag as f32 + offset)
    }

    #[test]
    fn shifts_a_sine_and_keeps_its_length() {
        let rate = 24_000;
        let input = sine(220.0, rate, rate as usize);
        for (pitch, want) in [(1.5, 330.0), (0.5, 110.0), (2.0, 440.0), (0.8, 176.0)] {
            let out = shift(&input, rate, pitch, 4096);
            assert_eq!(out.len(), input.len(), "pitch {pitch}");
            // Away from the edges.
            let got = pitch_of(&out[4000..20000], rate);
            assert!((got - want).abs() < want * 0.01, "pitch {pitch}: {got} Hz");
        }
        // Out of range clamps.
        let out = shift(&input, rate, 4.0, 4096);
        assert!((pitch_of(&out[4000..20000], rate) - 440.0).abs() < 5.0);
    }

    #[test]
    fn chunking_never_changes_the_output() {
        let rate = 16_000;
        let input = sine(300.0, rate, 9_999);
        let whole = shift(&input, rate, 1.5, input.len());
        for chunk in [1, 7, 160, 1000, 4001] {
            assert_eq!(shift(&input, rate, 1.5, chunk), whole, "chunks of {chunk}");
        }
        // And no clicks: a 300 Hz sine moving to 450 Hz never jumps more than its slope
        // allows (12000 * 2π * 450 / 16000 ≈ 2120 per sample), with some room.
        let max_jump = whole[400..9_500]
            .windows(2)
            .map(|w| (w[1] as i32 - w[0] as i32).abs())
            .max()
            .unwrap();
        assert!(max_jump < 2600, "jump {max_jump}");
    }

    #[test]
    fn short_and_empty_input() {
        assert!(shift(&[], 24_000, 1.5, 10).is_empty());
        assert_eq!(shift(&[1000; 5], 24_000, 0.5, 2).len(), 5);
    }
}
