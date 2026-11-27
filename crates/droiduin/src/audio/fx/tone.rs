//! Tone shaping: the Equalizer (five peaking bands at the centers and Q of AOSP's effect
//! bundle, `frameworks/av/media/libeffects/lvm/wrapper/Bundle/EffectBundle.h`) and BassBoost
//! (a low shelf whose gain follows the strength, as the bundle maps 0–1000 to 0–15 dB, over a
//! high-pass that keeps the boost out of the inaudible sub-bass).
//!
//! Both run every channel through cascaded [`biquad`](super::biquad) sections; bands at 0 dB
//! are skipped.

use super::{
    MAX_CHANNELS,
    biquad::{Coeffs, State},
};

/// Equalizer bands and their center frequencies in Hz.
pub(crate) const BANDS: usize = 5;
pub(crate) const CENTERS: [u32; BANDS] = [60, 230, 910, 3600, 14_000];
/// The bundle's band Q (0.96).
const Q: f64 = 0.96;

/// A cascade of up to `N` sections over every channel.
struct Cascade<const N: usize> {
    coeffs: [Coeffs; N],
    /// How many leading `coeffs` are not pass-throughs.
    active: usize,
    state: [[State; MAX_CHANNELS]; N],
}

impl<const N: usize> Cascade<N> {
    const fn new() -> Self {
        Self {
            coeffs: [Coeffs::IDENTITY; N],
            active: 0,
            state: [[State::ZERO; MAX_CHANNELS]; N],
        }
    }

    /// Keeps the sections that do something, in order, and their channel memory.
    fn set(&mut self, sections: [Coeffs; N]) {
        let mut kept = 0;
        for (i, c) in sections.into_iter().enumerate() {
            if c != Coeffs::IDENTITY {
                if kept != i {
                    self.state[kept] = self.state[i];
                }
                self.coeffs[kept] = c;
                kept += 1;
            }
        }
        self.active = kept;
    }

    fn reset(&mut self) {
        self.state = [[State::default(); MAX_CHANNELS]; N];
    }

    fn process(&mut self, block: &mut [f32], channels: usize) {
        for (c, state) in self.coeffs[..self.active]
            .iter()
            .zip(&mut self.state[..self.active])
        {
            for frame in block.chunks_exact_mut(channels) {
                for (x, s) in frame.iter_mut().zip(state.iter_mut()) {
                    *x = s.run(c, *x);
                }
            }
            state[..channels].iter_mut().for_each(State::sanitize);
        }
    }
}

pub(super) struct Equalizer(Cascade<BANDS>);

impl Equalizer {
    pub(super) const fn new() -> Self {
        Self(Cascade::new())
    }

    /// Band levels in millibels.
    pub(super) fn configure(&mut self, levels_mb: &[i32], rate: f64) {
        self.0.set(std::array::from_fn(|i| {
            Coeffs::peaking(
                rate,
                f64::from(CENTERS[i]),
                Q,
                f64::from(levels_mb[i]) / 100.0,
            )
        }));
    }

    pub(super) fn reset(&mut self) {
        self.0.reset();
    }

    pub(super) fn process(&mut self, block: &mut [f32], channels: usize) {
        self.0.process(block, channels);
    }
}

/// The shelf corner and the high-pass under it, in Hz.
const BASS_SHELF: f64 = 100.0;
const BASS_FLOOR: f64 = 30.0;
/// dB at full strength (1000).
const BASS_MAX_DB: f64 = 15.0;

pub(super) struct BassBoost(Cascade<2>);

impl BassBoost {
    pub(super) const fn new() -> Self {
        Self(Cascade::new())
    }

    /// `strength` 0–1000.
    pub(super) fn configure(&mut self, strength: i32, rate: f64) {
        let gain = f64::from(strength.clamp(0, 1000)) * BASS_MAX_DB / 1000.0;
        self.0.set(if gain > 0.0 {
            [
                Coeffs::high_pass(rate, BASS_FLOOR),
                Coeffs::low_shelf(rate, BASS_SHELF, gain),
            ]
        } else {
            [Coeffs::IDENTITY; 2]
        });
    }

    pub(super) fn reset(&mut self) {
        self.0.reset();
    }

    pub(super) fn process(&mut self, block: &mut [f32], channels: usize) {
        self.0.process(block, channels);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: f64 = 48_000.0;

    /// Peak of the second half of a `freq` sine (amplitude 0.1) run through `run`.
    fn sine_peak(freq: f64, channels: usize, run: &mut dyn FnMut(&mut [f32])) -> f32 {
        let frames = 9600;
        let mut block: Vec<f32> = (0..frames * channels)
            .map(|i| {
                let n = (i / channels) as f64;
                (2.0 * std::f64::consts::PI * freq * n / RATE).sin() as f32 * 0.1
            })
            .collect();
        for chunk in block.chunks_mut(256 * channels) {
            run(chunk);
        }
        block[frames / 2 * channels..]
            .iter()
            .fold(0f32, |m, x| m.max(x.abs()))
    }

    #[test]
    fn a_boosted_band_raises_its_center_only() {
        let mut eq = Equalizer::new();
        eq.configure(&[0, 0, 1200, 0, 0], RATE);
        let mut run = |b: &mut [f32]| eq.process(b, 2);
        assert!((sine_peak(910.0, 2, &mut run) - 0.398).abs() < 0.01);
        eq.reset();
        let mut run = |b: &mut [f32]| eq.process(b, 2);
        assert!((sine_peak(60.0, 2, &mut run) - 0.1).abs() < 0.005);
    }

    #[test]
    fn flat_bands_pass_the_signal_untouched() {
        let mut eq = Equalizer::new();
        eq.configure(&[0; BANDS], RATE);
        let mut block = [0.25f32, -0.5, 0.75];
        eq.process(&mut block, 1);
        assert_eq!(block, [0.25, -0.5, 0.75]);
    }

    #[test]
    fn bass_boost_lifts_lows_by_strength() {
        let mut bass = BassBoost::new();
        bass.configure(1000, RATE);
        let mut run = |b: &mut [f32]| bass.process(b, 1);
        let low = sine_peak(50.0, 1, &mut run);
        bass.reset();
        let mut run = |b: &mut [f32]| bass.process(b, 1);
        let high = sine_peak(4000.0, 1, &mut run);
        assert!(low > 0.25, "{low}");
        assert!((high - 0.1).abs() < 0.005, "{high}");
        bass.configure(0, RATE);
        let mut block = [0.5f32];
        bass.process(&mut block, 1);
        assert_eq!(block, [0.5]);
    }
}
