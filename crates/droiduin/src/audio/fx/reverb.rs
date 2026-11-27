//! Reverb for PresetReverb and EnvironmentalReverb: a Schroeder–Moorer network in the
//! Freeverb layout (Jezar's public-domain design: eight damped feedback combs in parallel, then
//! four series allpasses, per side, the right side's delays spread by 23 samples), behind a
//! pre-delay, mixed onto the dry signal as an insert effect.
//!
//! The environmental (OpenSL ES / I3DL2) parameters map onto it as follows: decay time sets the
//! comb feedback for that RT60, the decay HF ratio sets the comb damping, room level plus
//! reverb level set the wet gain, reverb delay is the pre-delay and diffusion the allpass
//! feedback. Room HF level, reflections and density are kept but not modeled.
//!
//! The delay lines are one allocation sized for the stream's rate, made on the thread that
//! enables the reverb ([`Reverb::new`]), never on the audio thread.

/// Freeverb's tunings at 44.1 kHz.
const COMBS: [usize; 8] = [1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617];
const ALLPASSES: [usize; 4] = [556, 441, 341, 225];
const SPREAD: usize = 23;
const TUNING_RATE: f64 = 44_100.0;
/// Input gain into the network.
const INPUT_GAIN: f32 = 0.015;
/// Longest pre-delay (EnvironmentalReverb's reverb delay range is 0–100 ms).
const MAX_PREDELAY_MS: usize = 100;

/// Parameter order (EnvironmentalReverb's `PARAM_*` numbering).
pub(crate) const ROOM_LEVEL: usize = 0;
pub(crate) const DECAY_TIME: usize = 2;
pub(crate) const DECAY_HF_RATIO: usize = 3;
pub(crate) const REVERB_LEVEL: usize = 6;
pub(crate) const REVERB_DELAY: usize = 7;
pub(crate) const DIFFUSION: usize = 8;

/// A delay line inside the shared buffer.
#[derive(Clone, Copy)]
struct Line {
    start: usize,
    len: usize,
    pos: usize,
}

impl Line {
    #[inline]
    fn advance(&mut self) {
        self.pos += 1;
        if self.pos == self.len {
            self.pos = 0;
        }
    }
}

#[derive(Clone, Copy)]
struct Comb {
    line: Line,
    store: f32,
}

pub(crate) struct Reverb {
    buf: Box<[f32]>,
    combs: [[Comb; 8]; 2],
    allpasses: [[Line; 4]; 2],
    predelay: Line,
    predelay_samples: usize,
    feedback: f32,
    damp: f32,
    allpass_feedback: f32,
    wet: f32,
}

impl Reverb {
    /// Allocates the delay lines for `rate`.
    pub(crate) fn new(rate: u32) -> Self {
        let scale = f64::from(rate) / TUNING_RATE;
        let mut next = 0;
        let mut line = |samples: usize| {
            let len = ((samples as f64 * scale).round() as usize).max(1);
            let l = Line {
                start: next,
                len,
                pos: 0,
            };
            next += len;
            l
        };
        let combs = std::array::from_fn(|side| {
            std::array::from_fn(|i| Comb {
                line: line(COMBS[i] + side * SPREAD),
                store: 0.0,
            })
        });
        let allpasses =
            std::array::from_fn(|side| std::array::from_fn(|i| line(ALLPASSES[i] + side * SPREAD)));
        let predelay = Line {
            start: next,
            len: rate as usize * MAX_PREDELAY_MS / 1000 + 1,
            pos: 0,
        };
        let total = next + predelay.len;
        Self {
            buf: vec![0.0; total].into_boxed_slice(),
            combs,
            allpasses,
            predelay,
            predelay_samples: 0,
            feedback: 0.0,
            damp: 0.0,
            allpass_feedback: 0.5,
            wet: 0.0,
        }
    }

    /// EnvironmentalReverb parameters, in its units (mB, ms, permille).
    pub(crate) fn configure(&mut self, p: &[i32], rate: f64) {
        let mean_comb = COMBS.iter().sum::<usize>() as f64 / COMBS.len() as f64 / TUNING_RATE;
        let decay = f64::from(p[DECAY_TIME].max(100)) / 1000.0;
        self.feedback = 10f64.powf(-3.0 * mean_comb / decay).min(0.98) as f32;
        let hf_ratio = p[DECAY_HF_RATIO] as f32 / 1000.0;
        self.damp = ((1.0 - hf_ratio) * 0.8 + 0.2).clamp(0.0, 0.9);
        self.allpass_feedback = (p[DIFFUSION].clamp(0, 1000) as f32 / 1000.0) * 0.5;
        self.wet = 10f32.powf((p[ROOM_LEVEL] + p[REVERB_LEVEL]).min(2000) as f32 / 2000.0);
        let delay =
            (f64::from(p[REVERB_DELAY].clamp(0, MAX_PREDELAY_MS as i32)) * rate / 1000.0) as usize;
        self.predelay_samples = delay.min(self.predelay.len - 1);
    }

    pub(crate) fn reset(&mut self) {
        self.buf.fill(0.0);
        for comb in self.combs.iter_mut().flatten() {
            comb.store = 0.0;
        }
    }

    pub(crate) fn process(&mut self, block: &mut [f32], channels: usize) {
        let (buf, damp) = (&mut self.buf[..], self.damp);
        for frame in block.chunks_exact_mut(channels) {
            let dry = if channels == 1 {
                frame[0] * 2.0
            } else {
                frame[0] + frame[1]
            };
            // Pre-delay: write now, read `predelay_samples` back.
            let p = &mut self.predelay;
            buf[p.start + p.pos] = dry * INPUT_GAIN;
            let back = (p.pos + p.len - self.predelay_samples) % p.len;
            let input = buf[p.start + back];
            p.advance();
            let mut out = [0f32; 2];
            for (side, o) in out.iter_mut().enumerate() {
                let mut acc = 0.0;
                for comb in &mut self.combs[side] {
                    let at = comb.line.start + comb.line.pos;
                    let y = buf[at];
                    comb.store = y * (1.0 - damp) + comb.store * damp;
                    buf[at] = input + comb.store * self.feedback;
                    comb.line.advance();
                    acc += y;
                }
                for ap in &mut self.allpasses[side] {
                    let at = ap.start + ap.pos;
                    let held = buf[at];
                    buf[at] = acc + held * self.allpass_feedback;
                    acc = held - acc;
                    ap.advance();
                }
                *o = acc * self.wet;
            }
            if channels == 1 {
                frame[0] += (out[0] + out[1]) * 0.5;
            } else {
                frame[0] += out[0];
                frame[1] += out[1];
            }
        }
        for comb in self.combs.iter_mut().flatten() {
            if !comb.store.is_normal() {
                comb.store = 0.0;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// AOSP's "large hall" preset (EffectReverb.cpp), in parameter order.
    const LARGE_HALL: [i32; 10] = [-400, -600, 1800, 700, -2000, 30, -1400, 60, 1000, 1000];

    #[test]
    fn an_impulse_leaves_a_tail_after_the_pre_delay() {
        let mut r = Reverb::new(48_000);
        r.configure(&LARGE_HALL, 48_000.0);
        let mut block = vec![0f32; 48_000 * 2];
        block[0] = 1.0;
        r.process(&mut block, 2);
        // The dry impulse stays; nothing else arrives before 60 ms of pre-delay.
        assert_eq!(block[0], 1.0);
        assert!(block[2..2 * 2800].iter().all(|x| *x == 0.0));
        let energy = |s: &[f32]| s.iter().map(|x| x * x).sum::<f32>();
        let early = energy(&block[2 * 4800..2 * 14_400]);
        let late = energy(&block[2 * 38_400..]);
        assert!(early > 1e-6, "{early}");
        assert!(late < early, "{late} vs {early}");
    }

    #[test]
    fn longer_decay_rings_longer() {
        let tail = |decay: i32| {
            let mut p = LARGE_HALL;
            p[DECAY_TIME] = decay;
            let mut r = Reverb::new(48_000);
            r.configure(&p, 48_000.0);
            let mut block = vec![0f32; 48_000];
            block[0] = 1.0;
            r.process(&mut block, 1);
            block[36_000..].iter().map(|x| x * x).sum::<f32>()
        };
        assert!(tail(4000) > tail(500) * 10.0);
    }
}
