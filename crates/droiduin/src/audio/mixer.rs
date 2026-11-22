//! SoundPool's mixer: decoded samples played as voices, resampled and summed into one stereo
//! `f32` stream at [`MIX_RATE`].
//!
//! Java threads drive [`Voices`] (stream-id allocation and stealing, as in AOSP's
//! `media/jni/soundpool/StreamManager.cpp`: a free slot, else the lowest-priority, oldest voice
//! when the new priority is at least as high) and send [`Command`]s through a [`Queue`]. The
//! audio thread owns the [`Mixer`]: it applies commands, mixes with linear interpolation
//! (pitch = sample rate / mix rate × playback rate), and hands retired samples back through a
//! second queue so their memory is freed on a Java thread, never on the audio thread.

use std::sync::{
    Arc, Mutex, MutexGuard,
    atomic::{AtomicU32, Ordering},
};

use super::ring::Queue;

/// Output rate of the mixer stream.
pub(crate) const MIX_RATE: u32 = 48_000;
const COMMANDS: usize = 256;

/// A decoded sound: interleaved `f32` with one or two channels.
pub(crate) struct Sample {
    pub(crate) data: Box<[f32]>,
    pub(crate) channels: usize,
    pub(crate) rate: u32,
}

impl Sample {
    fn frames(&self) -> usize {
        self.data.len() / self.channels
    }
}

pub(crate) enum Command {
    Play {
        slot: usize,
        id: u32,
        sample: Arc<Sample>,
        left: f32,
        right: f32,
        loops: i32,
        rate: f32,
    },
    Stop(u32),
    Pause(u32),
    Resume(u32),
    Volume(u32, f32, f32),
    Rate(u32, f32),
    Loop(u32, i32),
    AutoPause,
    AutoResume,
}

/// Producer side: which stream id owns each slot. `active[slot]` is shared with the audio
/// thread, which clears it (compare-and-swap on the id) when a voice ends on its own.
struct Voices {
    priority: Vec<i32>,
    started: Vec<u64>,
    next_id: u32,
    seq: u64,
}

/// One SoundPool's shared state: commands in, retired samples out, slot ownership.
pub(crate) struct Pool {
    mixer: std::cell::UnsafeCell<Mixer>,
    /// Producer state; its lock also serializes the producer ends of both queues.
    producer: Mutex<Voices>,
    commands: Queue<Command>,
    garbage: Queue<Arc<Sample>>,
    active: Box<[AtomicU32]>,
}

impl Pool {
    pub(crate) fn new(max_streams: usize) -> Self {
        let max = max_streams.clamp(1, 64);
        Self {
            mixer: std::cell::UnsafeCell::new(Mixer::new(max)),
            producer: Mutex::new(Voices {
                priority: vec![0; max],
                started: vec![0; max],
                next_id: 1,
                seq: 0,
            }),
            commands: Queue::new(COMMANDS),
            garbage: Queue::new(COMMANDS + max),
            active: (0..max).map(|_| AtomicU32::new(0)).collect(),
        }
    }

    /// Producer: starts a voice and returns its stream id, or 0 when every slot holds a
    /// higher-priority voice (or the queue is full).
    pub(crate) fn play(
        &self,
        sample: &Arc<Sample>,
        left: f32,
        right: f32,
        priority: i32,
        loops: i32,
        rate: f32,
    ) -> u32 {
        let mut voices = self.lock();
        Self::drain_garbage(&self.garbage);
        let slot = match self
            .active
            .iter()
            .position(|a| a.load(Ordering::Acquire) == 0)
        {
            Some(slot) => slot,
            None => {
                let victim = (0..self.active.len())
                    .min_by_key(|&i| (voices.priority[i], voices.started[i]))
                    .unwrap_or(0);
                if priority < voices.priority[victim] {
                    return 0;
                }
                victim
            }
        };
        let id = voices.next_id;
        voices.next_id = voices.next_id.wrapping_add(1).max(1);
        voices.seq += 1;
        voices.priority[slot] = priority;
        voices.started[slot] = voices.seq;
        self.active[slot].store(id, Ordering::Release);
        let command = Command::Play {
            slot,
            id,
            sample: sample.clone(),
            left,
            right,
            loops,
            rate: rate.clamp(0.5, 2.0),
        };
        if self.commands.push(command).is_err() {
            let _ = self.active[slot].compare_exchange(id, 0, Ordering::AcqRel, Ordering::Relaxed);
            return 0;
        }
        id
    }

    fn lock(&self) -> MutexGuard<'_, Voices> {
        self.producer.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Producer: sends a command about a live voice (ignored when `id` is not playing).
    pub(crate) fn send(&self, command: Command) {
        let _voices = self.lock();
        Self::drain_garbage(&self.garbage);
        let _ = self.commands.push(command);
    }

    /// Producer: stops `id` and frees its slot at once.
    pub(crate) fn stop(&self, id: u32) {
        if id == 0 {
            return;
        }
        for a in &self.active {
            let _ = a.compare_exchange(id, 0, Ordering::AcqRel, Ordering::Relaxed);
        }
        self.send(Command::Stop(id));
    }

    /// Producer: whether `id` still owns a slot.
    pub(crate) fn is_live(&self, id: u32) -> bool {
        id != 0 && self.active.iter().any(|a| a.load(Ordering::Acquire) == id)
    }

    /// Producer: sets a live voice's priority (used for later stealing decisions).
    pub(crate) fn set_priority(&self, id: u32, priority: i32) {
        let mut voices = self.lock();
        if let Some(slot) = self
            .active
            .iter()
            .position(|a| id != 0 && a.load(Ordering::Acquire) == id)
        {
            voices.priority[slot] = priority;
        }
    }

    /// Producer: frees retired samples on this (Java) thread.
    pub(crate) fn collect_garbage(&self) {
        let _voices = self.lock();
        Self::drain_garbage(&self.garbage);
    }

    fn drain_garbage(garbage: &Queue<Arc<Sample>>) {
        while garbage.pop().is_some() {}
    }

    /// Whether commands are waiting for the consumer.
    pub(crate) fn has_commands(&self) -> bool {
        !self.commands.is_empty()
    }

    /// Consumer: applies pending commands, then mixes `out.len() / 2` stereo frames.
    /// Returns whether any voice is still sounding (paused voices don't count).
    ///
    /// # Safety
    /// Only the single consumer may call this.
    pub(crate) unsafe fn render(&self, out: &mut [f32]) -> bool {
        // SAFETY: the consumer exclusively owns the mixer.
        let mixer = unsafe { &mut *self.mixer.get() };
        while let Some(command) = self.commands.pop() {
            mixer.apply(command, &self.garbage);
        }
        mixer.mix(out, &self.active, &self.garbage)
    }
}

struct Voice {
    id: u32,
    sample: Arc<Sample>,
    pos: f64,
    base_step: f64,
    rate: f32,
    left: f32,
    right: f32,
    loops: i32,
    paused: bool,
    auto_paused: bool,
}

/// Consumer side: the live voices, one per slot.
struct Mixer {
    voices: Box<[Option<Voice>]>,
}

impl Mixer {
    fn new(slots: usize) -> Self {
        Self {
            voices: (0..slots).map(|_| None).collect(),
        }
    }

    fn find(&mut self, id: u32) -> Option<&mut Voice> {
        self.voices.iter_mut().flatten().find(|v| v.id == id)
    }

    fn retire(slot: &mut Option<Voice>, garbage: &Queue<Arc<Sample>>) {
        if let Some(voice) = slot.take() {
            // The queue is sized so this never fails; if it did, leaking beats freeing here.
            if let Err(sample) = garbage.push(voice.sample) {
                std::mem::forget(sample);
            }
        }
    }

    fn apply(&mut self, command: Command, garbage: &Queue<Arc<Sample>>) {
        match command {
            Command::Play {
                slot,
                id,
                sample,
                left,
                right,
                loops,
                rate,
            } => {
                Self::retire(&mut self.voices[slot], garbage);
                let base_step = f64::from(sample.rate) / f64::from(MIX_RATE);
                self.voices[slot] = Some(Voice {
                    id,
                    sample,
                    pos: 0.0,
                    base_step,
                    rate,
                    left,
                    right,
                    loops,
                    paused: false,
                    auto_paused: false,
                });
            }
            Command::Stop(id) => {
                if let Some(slot) = self
                    .voices
                    .iter_mut()
                    .find(|v| v.as_ref().is_some_and(|v| v.id == id))
                {
                    Self::retire(slot, garbage);
                }
            }
            Command::Pause(id) => {
                if let Some(v) = self.find(id) {
                    v.paused = true;
                }
            }
            Command::Resume(id) => {
                if let Some(v) = self.find(id) {
                    v.paused = false;
                    v.auto_paused = false;
                }
            }
            Command::Volume(id, l, r) => {
                if let Some(v) = self.find(id) {
                    v.left = l;
                    v.right = r;
                }
            }
            Command::Rate(id, rate) => {
                if let Some(v) = self.find(id) {
                    v.rate = rate.clamp(0.5, 2.0);
                }
            }
            Command::Loop(id, loops) => {
                if let Some(v) = self.find(id) {
                    v.loops = loops;
                }
            }
            Command::AutoPause => {
                for v in self.voices.iter_mut().flatten().filter(|v| !v.paused) {
                    v.paused = true;
                    v.auto_paused = true;
                }
            }
            Command::AutoResume => {
                for v in self.voices.iter_mut().flatten().filter(|v| v.auto_paused) {
                    v.paused = false;
                    v.auto_paused = false;
                }
            }
        }
    }

    fn mix(&mut self, out: &mut [f32], active: &[AtomicU32], garbage: &Queue<Arc<Sample>>) -> bool {
        out.fill(0.0);
        let mut sounding = false;
        for (slot, entry) in self.voices.iter_mut().enumerate() {
            let Some(voice) = entry else { continue };
            if voice.paused {
                continue;
            }
            if voice.mix_into(out) {
                sounding = true;
            } else {
                let _ =
                    active[slot].compare_exchange(voice.id, 0, Ordering::AcqRel, Ordering::Relaxed);
                Self::retire(entry, garbage);
            }
        }
        sounding
    }
}

impl Voice {
    /// Adds this voice into stereo `out`; returns false when it ended.
    fn mix_into(&mut self, out: &mut [f32]) -> bool {
        let data = &self.sample.data;
        let ch = self.sample.channels;
        let frames = self.sample.frames();
        if frames == 0 {
            return false;
        }
        let step = self.base_step * f64::from(self.rate);
        for frame in out.as_chunks_mut::<2>().0 {
            if self.pos >= frames as f64 {
                if self.loops == 0 {
                    return false;
                }
                if self.loops > 0 {
                    self.loops -= 1;
                }
                self.pos -= frames as f64;
            }
            let i = self.pos as usize;
            let frac = (self.pos - i as f64) as f32;
            let j = if i + 1 < frames {
                i + 1
            } else if self.loops != 0 {
                0
            } else {
                i
            };
            let (l, r) = if ch == 1 {
                let s = data[i] + (data[j] - data[i]) * frac;
                (s, s)
            } else {
                let (a, b) = (i * 2, j * 2);
                (
                    data[a] + (data[b] - data[a]) * frac,
                    data[a + 1] + (data[b + 1] - data[a + 1]) * frac,
                )
            };
            frame[0] += l * self.left;
            frame[1] += r * self.right;
            self.pos += step;
        }
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample(data: Vec<f32>, channels: usize, rate: u32) -> Arc<Sample> {
        Arc::new(Sample {
            data: data.into(),
            channels,
            rate,
        })
    }

    fn render(pool: &Pool, frames: usize) -> (Vec<f32>, bool) {
        let mut out = vec![0.0; frames * 2];
        // SAFETY: the test thread is the only consumer.
        let more = unsafe { pool.render(&mut out) };
        (out, more)
    }

    #[test]
    fn mono_sample_plays_with_per_side_volume_then_frees_slot() {
        let pool = Pool::new(2);
        let s = sample(vec![0.5; 4], 1, MIX_RATE);
        let id = pool.play(&s, 1.0, 0.5, 0, 0, 1.0);
        assert_ne!(id, 0);
        let (out, more) = render(&pool, 6);
        assert_eq!(out[..8], [0.5, 0.25, 0.5, 0.25, 0.5, 0.25, 0.5, 0.25]);
        assert_eq!(out[8..], [0.0; 4]);
        assert!(!more, "voice ended");
        assert!(!pool.is_live(id));
        pool.collect_garbage();
        assert_eq!(
            Arc::strong_count(&s),
            1,
            "retired sample came back to the producer"
        );
    }

    #[test]
    fn resampling_halves_and_doubles_length() {
        // A 24 kHz ramp at 1.0x plays 2 output frames per input frame.
        let pool = Pool::new(1);
        let s = sample(vec![0.0, 1.0, 0.0, -1.0], 1, MIX_RATE / 2);
        pool.play(&s, 1.0, 1.0, 0, 0, 1.0);
        let (out, _) = render(&pool, 8);
        let left: Vec<f32> = out.iter().step_by(2).copied().collect();
        assert_eq!(left, [0.0, 0.5, 1.0, 0.5, 0.0, -0.5, -1.0, -1.0]);
        // Rate 2.0 at the mix rate skips every other frame.
        let s = sample(vec![0.0, 1.0, 2.0, 3.0], 1, MIX_RATE);
        pool.play(&s, 1.0, 1.0, 0, 0, 2.0);
        let (out, more) = render(&pool, 3);
        assert_eq!(out, [0.0, 0.0, 2.0, 2.0, 0.0, 0.0]);
        assert!(!more);
    }

    #[test]
    fn loops_repeat_then_stop() {
        let pool = Pool::new(1);
        let s = sample(vec![1.0, 2.0], 1, MIX_RATE);
        pool.play(&s, 1.0, 1.0, 0, 1, 1.0);
        let (out, _) = render(&pool, 5);
        let left: Vec<f32> = out.iter().step_by(2).copied().collect();
        // Interpolation wraps to the loop start while a loop remains.
        assert_eq!(left, [1.0, 2.0, 1.0, 2.0, 0.0]);
    }

    #[test]
    fn stealing_prefers_lowest_priority_then_oldest() {
        let pool = Pool::new(2);
        let s = sample(vec![0.1; 48_000], 1, MIX_RATE);
        let a = pool.play(&s, 1.0, 1.0, 1, -1, 1.0);
        let b = pool.play(&s, 1.0, 1.0, 0, -1, 1.0);
        assert_eq!(pool.play(&s, 1.0, 1.0, -1, 0, 1.0), 0, "lower than all");
        let c = pool.play(&s, 1.0, 1.0, 0, 0, 1.0);
        assert!(c != 0 && !pool.is_live(b) && pool.is_live(a));
        let d = pool.play(&s, 1.0, 1.0, 0, 0, 1.0);
        assert!(
            pool.is_live(d) && !pool.is_live(c) && pool.is_live(a),
            "oldest of equals"
        );
        let (out, more) = render(&pool, 1);
        assert!((out[0] - 0.2).abs() < 1e-6, "two voices mixed: {}", out[0]);
        assert!(more);
    }

    #[test]
    fn pause_resume_and_auto_pause() {
        let pool = Pool::new(2);
        let s = sample(vec![0.25; 100], 1, MIX_RATE);
        let a = pool.play(&s, 1.0, 1.0, 0, 0, 1.0);
        let b = pool.play(&s, 1.0, 1.0, 0, 0, 1.0);
        pool.send(Command::Pause(a));
        assert!((render(&pool, 1).0[0] - 0.25).abs() < 1e-6);
        pool.send(Command::AutoPause);
        assert_eq!(render(&pool, 1).0[0], 0.0);
        pool.send(Command::AutoResume);
        assert!(
            (render(&pool, 1).0[0] - 0.25).abs() < 1e-6,
            "only b auto-resumes"
        );
        pool.send(Command::Resume(a));
        pool.send(Command::Volume(b, 0.0, 0.0));
        assert!((render(&pool, 1).0[0] - 0.25).abs() < 1e-6);
        pool.send(Command::Stop(a));
        pool.send(Command::Stop(b));
        assert!(!render(&pool, 1).1);
    }
}
