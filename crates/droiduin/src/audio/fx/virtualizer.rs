//! Virtualizer: headphone-style spatialization of the front left/right pair. Strength
//! (0–1000) widens the stereo image (side signal up to +60 %) and feeds each ear a low-passed,
//! slightly delayed copy of the other channel (up to 35 %), the way sound from loudspeakers
//! reaches both ears, then trims the level back. Mono streams pass through; streams with more
//! channels have their first two processed.

use super::biquad::{Coeffs, State};

/// Crossfeed delay (interaural time difference) and low-pass corner.
const DELAY_SECONDS: f64 = 0.000_25;
const CROSSFEED_HZ: f64 = 700.0;
/// Delay line length: enough for [`DELAY_SECONDS`] at 192 kHz.
const LINE: usize = 64;

pub(super) struct Virtualizer {
    widen: f32,
    feed: f32,
    trim: f32,
    delay: usize,
    lowpass: Coeffs,
    filters: [State; 2],
    lines: [[f32; LINE]; 2],
    pos: usize,
}

impl Virtualizer {
    pub(super) const fn new() -> Self {
        Self {
            widen: 0.0,
            feed: 0.0,
            trim: 1.0,
            delay: 1,
            lowpass: Coeffs::IDENTITY,
            filters: [State::ZERO; 2],
            lines: [[0.0; LINE]; 2],
            pos: 0,
        }
    }

    /// `strength` 0–1000.
    pub(super) fn configure(&mut self, strength: i32, rate: f64) {
        let s = strength.clamp(0, 1000) as f32 / 1000.0;
        self.widen = 0.6 * s;
        self.feed = 0.35 * s;
        self.trim = 1.0 / (1.0 + 0.5 * self.feed + 0.3 * self.widen);
        self.delay = ((DELAY_SECONDS * rate).round() as usize).clamp(1, LINE - 1);
        self.lowpass = Coeffs::low_pass(rate, CROSSFEED_HZ);
    }

    pub(super) fn reset(&mut self) {
        self.filters = [State::ZERO; 2];
        self.lines = [[0.0; LINE]; 2];
    }

    pub(super) fn process(&mut self, block: &mut [f32], channels: usize) {
        if channels < 2 || self.feed == 0.0 && self.widen == 0.0 {
            return;
        }
        for frame in block.chunks_exact_mut(channels) {
            let (l, r) = (frame[0], frame[1]);
            let mid = (l + r) * 0.5;
            let side = (l - r) * 0.5 * (1.0 + self.widen);
            let (wl, wr) = (mid + side, mid - side);
            let read = (self.pos + LINE - self.delay) % LINE;
            let (dl, dr) = (self.lines[0][read], self.lines[1][read]);
            self.lines[0][self.pos] = wl;
            self.lines[1][self.pos] = wr;
            self.pos = (self.pos + 1) % LINE;
            let to_left = self.filters[0].run(&self.lowpass, dr);
            let to_right = self.filters[1].run(&self.lowpass, dl);
            frame[0] = (wl + self.feed * to_left) * self.trim;
            frame[1] = (wr + self.feed * to_right) * self.trim;
        }
        self.filters.iter_mut().for_each(State::sanitize);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strength_widens_hard_panned_sound_and_feeds_the_other_ear() {
        let mut v = Virtualizer::new();
        v.configure(1000, 48_000.0);
        // A low tone only on the left: the right ear now hears it (crossfeed) out of phase
        // first (widening), then in phase once the delayed crossfeed arrives.
        let mut block: Vec<f32> = (0..4800)
            .flat_map(|n| [(n as f32 * 0.01).sin() * 0.5, 0.0])
            .collect();
        v.process(&mut block, 2);
        let right = block[2000..].iter().skip(1).step_by(2);
        assert!(right.fold(0f32, |m, x| m.max(x.abs())) > 0.05);
    }

    #[test]
    fn zero_strength_and_mono_pass_through() {
        let mut v = Virtualizer::new();
        v.configure(0, 48_000.0);
        let mut block = [0.3f32, -0.2];
        v.process(&mut block, 2);
        assert_eq!(block, [0.3, -0.2]);
        v.configure(1000, 48_000.0);
        let mut mono = [0.3f32, -0.2];
        v.process(&mut mono, 1);
        assert_eq!(mono, [0.3, -0.2]);
    }
}
