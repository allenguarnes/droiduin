//! LoudnessEnhancer: a make-up gain (the target gain in millibels) followed by a peak limiter
//! with instant attack and a 60 ms release, linked across channels, so quiet material gets
//! louder while peaks stay under -0.2 dBFS instead of clipping.

/// Limiter ceiling (linear, about -0.2 dBFS) and release time.
const CEILING: f32 = 0.977;
const RELEASE_SECONDS: f64 = 0.060;

pub(super) struct Loudness {
    gain: f32,
    release: f32,
    envelope: f32,
}

impl Loudness {
    pub(super) const fn new() -> Self {
        Self {
            gain: 1.0,
            release: 0.0,
            envelope: 0.0,
        }
    }

    pub(super) fn configure(&mut self, target_mb: i32, rate: f64) {
        self.gain = 10f32.powf(target_mb as f32 / 2000.0);
        self.release = (-1.0 / (RELEASE_SECONDS * rate)).exp() as f32;
    }

    pub(super) fn reset(&mut self) {
        self.envelope = 0.0;
    }

    pub(super) fn process(&mut self, block: &mut [f32], channels: usize) {
        for frame in block.chunks_exact_mut(channels) {
            let peak = frame.iter().fold(0f32, |m, x| m.max(x.abs())) * self.gain;
            self.envelope = peak.max(self.envelope * self.release);
            let g = if self.envelope > CEILING {
                self.gain * CEILING / self.envelope
            } else {
                self.gain
            };
            frame.iter_mut().for_each(|x| *x *= g);
        }
        if self.envelope < 1e-20 {
            self.envelope = 0.0;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn quiet_sound_gets_the_target_gain() {
        let mut l = Loudness::new();
        l.configure(600, 48_000.0);
        let mut block = [0.1f32, -0.1];
        l.process(&mut block, 2);
        assert!((block[0] - 0.1995).abs() < 1e-3, "{block:?}");
    }

    #[test]
    fn loud_sound_is_limited_under_the_ceiling() {
        let mut l = Loudness::new();
        l.configure(1200, 48_000.0);
        let mut block: Vec<f32> = (0..4800).map(|n| (n as f32 * 0.05).sin() * 0.9).collect();
        l.process(&mut block, 1);
        let peak = block.iter().fold(0f32, |m, x| m.max(x.abs()));
        assert!(peak <= CEILING + 1e-6 && peak > 0.9, "{peak}");
    }
}
