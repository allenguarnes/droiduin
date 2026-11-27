//! Second-order IIR sections for the effects: coefficient design after Robert
//! Bristow-Johnson's "Audio EQ Cookbook" (peaking, shelving and pass filters), computed in
//! `f64` when a parameter changes, and a transposed direct form II runner in `f32` per channel.

use std::f64::consts::PI;

/// Normalized coefficients (`a0` = 1). The default passes the input through.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Coeffs {
    b0: f32,
    b1: f32,
    b2: f32,
    a1: f32,
    a2: f32,
}

impl Default for Coeffs {
    fn default() -> Self {
        Self::IDENTITY
    }
}

impl Coeffs {
    pub(super) const IDENTITY: Self = Self {
        b0: 1.0,
        b1: 0.0,
        b2: 0.0,
        a1: 0.0,
        a2: 0.0,
    };

    fn normalize(b: [f64; 3], a: [f64; 3]) -> Self {
        Self {
            b0: (b[0] / a[0]) as f32,
            b1: (b[1] / a[0]) as f32,
            b2: (b[2] / a[0]) as f32,
            a1: (a[1] / a[0]) as f32,
            a2: (a[2] / a[0]) as f32,
        }
    }

    /// `(cos w0, sin w0)` for `freq` at `rate`, or None when the frequency is not below
    /// Nyquist (the section then stays a pass-through).
    fn omega(rate: f64, freq: f64) -> Option<(f64, f64)> {
        let w0 = 2.0 * PI * freq / rate;
        (freq > 0.0 && w0 < PI * 0.98).then(|| (w0.cos(), w0.sin()))
    }

    /// A peaking (bell) filter: `gain_db` at `freq`, width `q`.
    pub(super) fn peaking(rate: f64, freq: f64, q: f64, gain_db: f64) -> Self {
        let Some((cos, sin)) = Self::omega(rate, freq) else {
            return Self::IDENTITY;
        };
        if gain_db == 0.0 {
            return Self::IDENTITY;
        }
        let a = 10f64.powf(gain_db / 40.0);
        let alpha = sin / (2.0 * q);
        Self::normalize(
            [1.0 + alpha * a, -2.0 * cos, 1.0 - alpha * a],
            [1.0 + alpha / a, -2.0 * cos, 1.0 - alpha / a],
        )
    }

    /// A low shelf with slope 1: `gain_db` below `freq`, unity above.
    pub(super) fn low_shelf(rate: f64, freq: f64, gain_db: f64) -> Self {
        let Some((cos, sin)) = Self::omega(rate, freq) else {
            return Self::IDENTITY;
        };
        if gain_db == 0.0 {
            return Self::IDENTITY;
        }
        let a = 10f64.powf(gain_db / 40.0);
        // Shelf slope S = 1: alpha = sin/2 * sqrt(2).
        let alpha = sin / 2.0 * std::f64::consts::SQRT_2;
        let k = 2.0 * a.sqrt() * alpha;
        Self::normalize(
            [
                a * ((a + 1.0) - (a - 1.0) * cos + k),
                2.0 * a * ((a - 1.0) - (a + 1.0) * cos),
                a * ((a + 1.0) - (a - 1.0) * cos - k),
            ],
            [
                (a + 1.0) + (a - 1.0) * cos + k,
                -2.0 * ((a - 1.0) + (a + 1.0) * cos),
                (a + 1.0) + (a - 1.0) * cos - k,
            ],
        )
    }

    /// A Butterworth (`q` = 1/sqrt 2) low-pass.
    pub(super) fn low_pass(rate: f64, freq: f64) -> Self {
        let Some((cos, sin)) = Self::omega(rate, freq) else {
            return Self::IDENTITY;
        };
        let alpha = sin / std::f64::consts::SQRT_2;
        let b = (1.0 - cos) / 2.0;
        Self::normalize([b, 1.0 - cos, b], [1.0 + alpha, -2.0 * cos, 1.0 - alpha])
    }

    /// A Butterworth high-pass.
    pub(super) fn high_pass(rate: f64, freq: f64) -> Self {
        let Some((cos, sin)) = Self::omega(rate, freq) else {
            return Self::IDENTITY;
        };
        let alpha = sin / std::f64::consts::SQRT_2;
        let b = (1.0 + cos) / 2.0;
        Self::normalize([b, -(1.0 + cos), b], [1.0 + alpha, -2.0 * cos, 1.0 - alpha])
    }

    /// The magnitude response in dB at `freq` (tests and diagnostics).
    #[cfg(test)]
    pub(super) fn response_db(&self, rate: f64, freq: f64) -> f64 {
        let w = 2.0 * PI * freq / rate;
        let (c1, s1, c2, s2) = (w.cos(), w.sin(), (2.0 * w).cos(), (2.0 * w).sin());
        let (b0, b1, b2) = (f64::from(self.b0), f64::from(self.b1), f64::from(self.b2));
        let (a1, a2) = (f64::from(self.a1), f64::from(self.a2));
        let num = (b0 + b1 * c1 + b2 * c2).hypot(b1 * s1 + b2 * s2);
        let den = (1.0 + a1 * c1 + a2 * c2).hypot(a1 * s1 + a2 * s2);
        20.0 * (num / den).log10()
    }
}

/// One channel's filter memory.
#[derive(Clone, Copy, Default)]
pub(super) struct State {
    z1: f32,
    z2: f32,
}

impl State {
    pub(super) const ZERO: Self = Self { z1: 0.0, z2: 0.0 };

    #[inline]
    pub(super) fn run(&mut self, c: &Coeffs, x: f32) -> f32 {
        let y = c.b0 * x + self.z1;
        self.z1 = c.b1 * x - c.a1 * y + self.z2;
        self.z2 = c.b2 * x - c.a2 * y;
        y
    }

    /// Flushes denormals and NaNs out of the memory (once per block).
    pub(super) fn sanitize(&mut self) {
        for z in [&mut self.z1, &mut self.z2] {
            if !z.is_normal() || z.abs() < 1e-20 {
                *z = 0.0;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: f64 = 48_000.0;

    #[test]
    fn peaking_hits_its_gain_at_the_center_and_unity_far_away() {
        let c = Coeffs::peaking(RATE, 1000.0, 0.96, 12.0);
        assert!((c.response_db(RATE, 1000.0) - 12.0).abs() < 0.01);
        assert!(c.response_db(RATE, 20.0).abs() < 0.1);
        assert!(c.response_db(RATE, 20_000.0).abs() < 0.2);
        let cut = Coeffs::peaking(RATE, 1000.0, 0.96, -15.0);
        assert!((cut.response_db(RATE, 1000.0) + 15.0).abs() < 0.01);
    }

    #[test]
    fn low_shelf_boosts_lows_and_leaves_highs() {
        let c = Coeffs::low_shelf(RATE, 100.0, 10.0);
        assert!((c.response_db(RATE, 10.0) - 10.0).abs() < 0.2);
        assert!((c.response_db(RATE, 100.0) - 5.0).abs() < 0.2);
        assert!(c.response_db(RATE, 5000.0).abs() < 0.1);
    }

    #[test]
    fn pass_filters_are_3db_down_at_the_corner() {
        let lp = Coeffs::low_pass(RATE, 700.0);
        assert!((lp.response_db(RATE, 700.0) + 3.01).abs() < 0.05);
        assert!(lp.response_db(RATE, 50.0).abs() < 0.05);
        assert!(lp.response_db(RATE, 7000.0) < -35.0);
        let hp = Coeffs::high_pass(RATE, 30.0);
        assert!((hp.response_db(RATE, 30.0) + 3.01).abs() < 0.05);
        assert!(hp.response_db(RATE, 1000.0).abs() < 0.05);
    }

    #[test]
    fn frequencies_at_or_above_nyquist_pass_through() {
        assert_eq!(
            Coeffs::peaking(22_050.0, 14_000.0, 0.96, 10.0),
            Coeffs::IDENTITY
        );
    }

    #[test]
    fn the_runner_matches_the_designed_response() {
        // A 1 kHz sine through +12 dB at 1 kHz comes out ~4x louder once settled.
        let c = Coeffs::peaking(RATE, 1000.0, 0.96, 12.0);
        let mut s = State::default();
        let mut peak = 0f32;
        for n in 0..9600 {
            let x = (2.0 * PI * 1000.0 * n as f64 / RATE).sin() as f32 * 0.1;
            let y = s.run(&c, x);
            if n > 4800 {
                peak = peak.max(y.abs());
            }
        }
        assert!((peak - 0.398).abs() < 0.01, "{peak}");
    }
}
