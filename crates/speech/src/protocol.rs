//! The speech protocol: what a client (an app's `android.speech.tts.TextToSpeech`) and the
//! `droiduin-speech` helper say to each other over a Unix stream socket. It is meant to stay
//! small enough that a separate engine process could later speak it too.
//!
//! Every message is a frame: a little-endian `u32` body length, then the body (at most
//! [`MAX_FRAME`] bytes). A body is a one-byte tag, then the fields in order: integers
//! little-endian, `f32` as IEEE bits, `bool` one byte (0 or 1), strings a `u32` byte length then
//! UTF-8, lists a `u32` count then the items, audio a `u32` sample count then 16-bit signed
//! PCM samples (interleaved when there are several channels).
//!
//! Client to helper ([`Call`]):
//!
//! | tag | call | fields |
//! |---|---|---|
//! | 1 | `ListEngines` | `req` |
//! | 2 | `ListVoices` | `req`, `engine` |
//! | 3 | `Speak` | `id`, `engine`, `flush`, `text`, `voice`, `language`, `rate`, `pitch`, `volume` |
//! | 4 | `Hold` | `id`, `engine`, `flush` |
//! | 5 | `Release` | `id` |
//! | 6 | `Stop` | |
//!
//! Helper to client ([`Event`]):
//!
//! | tag | event | fields |
//! |---|---|---|
//! | 1 | `Engines` | `req`, `default`, engines (`id`, `label`, `audio`, `word_ranges`, `network`, `pitch`) |
//! | 2 | `Voices` | `req`, voices (`name`, `locale`, `quality`, `latency`, `network`, features, `installed`) |
//! | 3 | `Started` | `id` |
//! | 4 | `Format` | `id`, `sample_rate`, `channels` |
//! | 5 | `Audio` | `id`, samples |
//! | 6 | `Range` | `id`, `start`, `end`, `frame` |
//! | 7 | `Done` | `id` |
//! | 8 | `Stopped` | `id`, `started` |
//! | 9 | `Failed` | `id`, `code` |
//!
//! Semantics: `req` pairs a listing with its reply; `id` names an utterance, chosen by the
//! client and unique among its pending ones. Each engine speaks one utterance at a time, in
//! arrival order across all its clients (as an Android engine service does). `flush` (Android's
//! `QUEUE_FLUSH`) first drops the client's pending utterances on that engine and stops its
//! current one; each of those gets `Stopped`, with `started` true for one already begun.
//! `Stop` does the same for all of the client's utterances. An utterance's events are
//! `Started`, then for engines that return audio `Format` and `Audio` (and `Range` at any
//! point), and lastly `Done`, `Stopped` or `Failed` (with an Android `TextToSpeech.ERROR_*`
//! code; `Failed` may also come without `Started`). For an engine that plays itself,
//! `Started` means the sound began and `Done` that it ended; for one that returns audio they
//! mark synthesis, and the client times its callbacks by its own playback.
//!
//! A `Hold` is an utterance the client fills itself (silence, an earcon, a registered sound):
//! when its turn comes it gets `Started`, and the engine waits until the client sends
//! `Release`, which ends it with `Done`.
//!
//! Text ranges (`Range`, `start..end`) count UTF-16 code units of the utterance's text, as
//! Java strings do; `frame` is the audio frame (from the utterance's first) where that range
//! is heard, 0 for an engine that plays itself. `rate` and `pitch` are Android's (1.0 is
//! normal; 0 for the user's default, as an app that never set one gets on Android), `volume`
//! 0.0 to 1.0; an empty `voice` means the user's voice for the engine (when it speaks
//! `language`), else the engine's choice; an empty `language` the engine's choice.
//! Voice `quality` and `latency` are Android's `Voice` constants (100 to 500); `locale` is a
//! BCP-47 tag. Unknown tags end the connection.

use std::io::{self, Read, Write};

/// The largest frame body either side accepts.
pub const MAX_FRAME: usize = 16 << 20;

/// What an engine can do, as clients see it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct Capabilities {
    /// The engine returns PCM audio for the client to play (or write to a file); otherwise it
    /// plays itself and the client can't record it.
    pub returns_audio: bool,
    /// It reports `Range`s for words (or finer).
    pub word_ranges: bool,
    /// Some of its voices need the network.
    pub network: bool,
    /// It changes pitch itself. For one that returns audio and doesn't, the helper shifts the
    /// audio's pitch; one that plays itself without pitch ignores it.
    pub pitch: bool,
}

/// One voice of an engine.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct VoiceInfo {
    /// Unique within its engine.
    pub name: String,
    /// BCP-47 language tag.
    pub locale: String,
    /// Android `Voice.QUALITY_*` (100 very low to 500 very high).
    pub quality: i32,
    /// Android `Voice.LATENCY_*` (100 very low to 500 very high).
    pub latency: i32,
    pub network_required: bool,
    /// Android voice features (`TextToSpeech.Engine.KEY_FEATURE_*`).
    pub features: Vec<String>,
    /// Its data is on this machine (else `KEY_FEATURE_NOT_INSTALLED`).
    pub installed: bool,
}

/// One engine in an [`Event::Engines`] reply.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EngineInfo {
    pub id: String,
    /// Shown to apps as the Android engine's label.
    pub label: String,
    pub capabilities: Capabilities,
}

/// An utterance to speak.
#[derive(Debug, Clone, PartialEq)]
pub struct Speak {
    pub id: u32,
    pub engine: String,
    pub flush: bool,
    pub text: String,
    pub voice: String,
    pub language: String,
    pub rate: f32,
    pub pitch: f32,
    pub volume: f32,
}

/// Client to helper.
#[derive(Debug, Clone, PartialEq)]
pub enum Call {
    ListEngines {
        req: u32,
    },
    ListVoices {
        req: u32,
        engine: String,
    },
    Speak(Speak),
    Hold {
        id: u32,
        engine: String,
        flush: bool,
    },
    Release {
        id: u32,
    },
    Stop,
}

/// Helper to client.
#[derive(Debug, Clone, PartialEq)]
pub enum Event {
    Engines {
        req: u32,
        /// The user's default engine (empty when there is none).
        default: String,
        engines: Vec<EngineInfo>,
    },
    Voices {
        req: u32,
        voices: Vec<VoiceInfo>,
    },
    Started {
        id: u32,
    },
    Format {
        id: u32,
        sample_rate: u32,
        channels: u16,
    },
    Audio {
        id: u32,
        samples: Vec<i16>,
    },
    Range {
        id: u32,
        start: u32,
        end: u32,
        frame: u32,
    },
    Done {
        id: u32,
    },
    Stopped {
        id: u32,
        started: bool,
    },
    Failed {
        id: u32,
        code: i32,
    },
}

/// Writes `body` as one frame.
pub fn write_frame(w: &mut impl Write, body: &[u8]) -> io::Result<()> {
    let len = u32::try_from(body.len())
        .ok()
        .filter(|l| *l as usize <= MAX_FRAME)
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "frame too large"))?;
    let mut frame = Vec::with_capacity(4 + body.len());
    frame.extend_from_slice(&len.to_le_bytes());
    frame.extend_from_slice(body);
    w.write_all(&frame)
}

/// Reads one frame's body into `buf`; false at a clean end of stream.
pub fn read_frame(r: &mut impl Read, buf: &mut Vec<u8>) -> io::Result<bool> {
    let mut len = [0u8; 4];
    let mut got = 0;
    while got < 4 {
        match r.read(&mut len[got..]) {
            Ok(0) if got == 0 => return Ok(false),
            Ok(0) => return Err(io::ErrorKind::UnexpectedEof.into()),
            Ok(n) => got += n,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
            Err(e) => return Err(e),
        }
    }
    let len = u32::from_le_bytes(len) as usize;
    if len > MAX_FRAME {
        return Err(bad("frame too large"));
    }
    buf.clear();
    buf.resize(len, 0);
    r.read_exact(buf)?;
    Ok(true)
}

impl Call {
    pub fn encode(&self) -> Vec<u8> {
        let mut w = Writer(Vec::with_capacity(64));
        match self {
            Call::ListEngines { req } => {
                w.u8(1);
                w.u32(*req);
            }
            Call::ListVoices { req, engine } => {
                w.u8(2);
                w.u32(*req);
                w.str(engine);
            }
            Call::Speak(s) => {
                w.u8(3);
                w.u32(s.id);
                w.str(&s.engine);
                w.bool(s.flush);
                w.str(&s.text);
                w.str(&s.voice);
                w.str(&s.language);
                w.f32(s.rate);
                w.f32(s.pitch);
                w.f32(s.volume);
            }
            Call::Hold { id, engine, flush } => {
                w.u8(4);
                w.u32(*id);
                w.str(engine);
                w.bool(*flush);
            }
            Call::Release { id } => {
                w.u8(5);
                w.u32(*id);
            }
            Call::Stop => w.u8(6),
        }
        w.0
    }

    pub fn decode(body: &[u8]) -> io::Result<Call> {
        let mut r = Reader(body);
        let call = match r.u8()? {
            1 => Call::ListEngines { req: r.u32()? },
            2 => Call::ListVoices {
                req: r.u32()?,
                engine: r.str()?,
            },
            3 => Call::Speak(Speak {
                id: r.u32()?,
                engine: r.str()?,
                flush: r.bool()?,
                text: r.str()?,
                voice: r.str()?,
                language: r.str()?,
                rate: r.f32()?,
                pitch: r.f32()?,
                volume: r.f32()?,
            }),
            4 => Call::Hold {
                id: r.u32()?,
                engine: r.str()?,
                flush: r.bool()?,
            },
            5 => Call::Release { id: r.u32()? },
            6 => Call::Stop,
            _ => return Err(bad("unknown call")),
        };
        r.end()?;
        Ok(call)
    }
}

impl Event {
    pub fn encode(&self) -> Vec<u8> {
        let mut w = Writer(Vec::with_capacity(match self {
            Event::Audio { samples, .. } => 9 + 2 * samples.len(),
            _ => 32,
        }));
        match self {
            Event::Engines {
                req,
                default,
                engines,
            } => {
                w.u8(1);
                w.u32(*req);
                w.str(default);
                w.len(engines.len());
                for e in engines {
                    w.str(&e.id);
                    w.str(&e.label);
                    w.bool(e.capabilities.returns_audio);
                    w.bool(e.capabilities.word_ranges);
                    w.bool(e.capabilities.network);
                    w.bool(e.capabilities.pitch);
                }
            }
            Event::Voices { req, voices } => {
                w.u8(2);
                w.u32(*req);
                w.len(voices.len());
                for v in voices {
                    w.str(&v.name);
                    w.str(&v.locale);
                    w.i32(v.quality);
                    w.i32(v.latency);
                    w.bool(v.network_required);
                    w.len(v.features.len());
                    for f in &v.features {
                        w.str(f);
                    }
                    w.bool(v.installed);
                }
            }
            Event::Started { id } => {
                w.u8(3);
                w.u32(*id);
            }
            Event::Format {
                id,
                sample_rate,
                channels,
            } => {
                w.u8(4);
                w.u32(*id);
                w.u32(*sample_rate);
                w.0.extend_from_slice(&channels.to_le_bytes());
            }
            Event::Audio { id, samples } => {
                w.u8(5);
                w.u32(*id);
                w.len(samples.len());
                for s in samples {
                    w.0.extend_from_slice(&s.to_le_bytes());
                }
            }
            Event::Range {
                id,
                start,
                end,
                frame,
            } => {
                w.u8(6);
                w.u32(*id);
                w.u32(*start);
                w.u32(*end);
                w.u32(*frame);
            }
            Event::Done { id } => {
                w.u8(7);
                w.u32(*id);
            }
            Event::Stopped { id, started } => {
                w.u8(8);
                w.u32(*id);
                w.bool(*started);
            }
            Event::Failed { id, code } => {
                w.u8(9);
                w.u32(*id);
                w.i32(*code);
            }
        }
        w.0
    }

    pub fn decode(body: &[u8]) -> io::Result<Event> {
        let mut r = Reader(body);
        let event = match r.u8()? {
            1 => {
                let req = r.u32()?;
                let default = r.str()?;
                let n = r.count(12)?;
                let mut engines = Vec::with_capacity(n);
                for _ in 0..n {
                    engines.push(EngineInfo {
                        id: r.str()?,
                        label: r.str()?,
                        capabilities: Capabilities {
                            returns_audio: r.bool()?,
                            word_ranges: r.bool()?,
                            network: r.bool()?,
                            pitch: r.bool()?,
                        },
                    });
                }
                Event::Engines {
                    req,
                    default,
                    engines,
                }
            }
            2 => {
                let req = r.u32()?;
                let n = r.count(4)?;
                let mut voices = Vec::with_capacity(n);
                for _ in 0..n {
                    let name = r.str()?;
                    let locale = r.str()?;
                    let quality = r.i32()?;
                    let latency = r.i32()?;
                    let network_required = r.bool()?;
                    let nf = r.count(4)?;
                    let features = (0..nf).map(|_| r.str()).collect::<io::Result<_>>()?;
                    voices.push(VoiceInfo {
                        name,
                        locale,
                        quality,
                        latency,
                        network_required,
                        features,
                        installed: r.bool()?,
                    });
                }
                Event::Voices { req, voices }
            }
            3 => Event::Started { id: r.u32()? },
            4 => Event::Format {
                id: r.u32()?,
                sample_rate: r.u32()?,
                channels: u16::from_le_bytes(r.take(2)?.try_into().unwrap()),
            },
            5 => {
                let id = r.u32()?;
                let n = r.count(2)?;
                let bytes = r.take(2 * n)?;
                let samples = bytes
                    .as_chunks::<2>()
                    .0
                    .iter()
                    .map(|b| i16::from_le_bytes(*b))
                    .collect();
                Event::Audio { id, samples }
            }
            6 => Event::Range {
                id: r.u32()?,
                start: r.u32()?,
                end: r.u32()?,
                frame: r.u32()?,
            },
            7 => Event::Done { id: r.u32()? },
            8 => Event::Stopped {
                id: r.u32()?,
                started: r.bool()?,
            },
            9 => Event::Failed {
                id: r.u32()?,
                code: r.i32()?,
            },
            _ => return Err(bad("unknown event")),
        };
        r.end()?;
        Ok(event)
    }
}

fn bad(what: &str) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, what.to_owned())
}

struct Writer(Vec<u8>);

impl Writer {
    fn u8(&mut self, v: u8) {
        self.0.push(v);
    }
    fn bool(&mut self, v: bool) {
        self.0.push(v as u8);
    }
    fn u32(&mut self, v: u32) {
        self.0.extend_from_slice(&v.to_le_bytes());
    }
    fn i32(&mut self, v: i32) {
        self.0.extend_from_slice(&v.to_le_bytes());
    }
    fn f32(&mut self, v: f32) {
        self.0.extend_from_slice(&v.to_bits().to_le_bytes());
    }
    fn len(&mut self, n: usize) {
        self.u32(n as u32);
    }
    fn str(&mut self, s: &str) {
        self.len(s.len());
        self.0.extend_from_slice(s.as_bytes());
    }
}

struct Reader<'a>(&'a [u8]);

impl<'a> Reader<'a> {
    fn take(&mut self, n: usize) -> io::Result<&'a [u8]> {
        if n > self.0.len() {
            return Err(bad("truncated message"));
        }
        let (head, rest) = self.0.split_at(n);
        self.0 = rest;
        Ok(head)
    }
    fn u8(&mut self) -> io::Result<u8> {
        Ok(self.take(1)?[0])
    }
    fn bool(&mut self) -> io::Result<bool> {
        match self.u8()? {
            0 => Ok(false),
            1 => Ok(true),
            _ => Err(bad("malformed bool")),
        }
    }
    fn u32(&mut self) -> io::Result<u32> {
        Ok(u32::from_le_bytes(self.take(4)?.try_into().unwrap()))
    }
    fn i32(&mut self) -> io::Result<i32> {
        Ok(i32::from_le_bytes(self.take(4)?.try_into().unwrap()))
    }
    fn f32(&mut self) -> io::Result<f32> {
        Ok(f32::from_bits(self.u32()?))
    }
    /// A list count, checked against the bytes left (each item at least `min` bytes).
    fn count(&mut self, min: usize) -> io::Result<usize> {
        let n = self.u32()? as usize;
        if n.saturating_mul(min) > self.0.len() {
            return Err(bad("truncated list"));
        }
        Ok(n)
    }
    fn str(&mut self) -> io::Result<String> {
        let n = self.u32()? as usize;
        String::from_utf8(self.take(n)?.to_vec()).map_err(|_| bad("malformed UTF-8"))
    }
    fn end(&self) -> io::Result<()> {
        if self.0.is_empty() {
            Ok(())
        } else {
            Err(bad("trailing bytes"))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn calls_round_trip() {
        let calls = [
            Call::ListEngines { req: 7 },
            Call::ListVoices {
                req: 8,
                engine: "speechd".into(),
            },
            Call::Speak(Speak {
                id: 3,
                engine: "speechd".into(),
                flush: true,
                text: "Héllo, wörld".into(),
                voice: "en-us".into(),
                language: "en-US".into(),
                rate: 1.5,
                pitch: 0.75,
                volume: 0.5,
            }),
            Call::Hold {
                id: 4,
                engine: "kokoro".into(),
                flush: false,
            },
            Call::Release { id: 4 },
            Call::Stop,
        ];
        for call in calls {
            assert_eq!(Call::decode(&call.encode()).unwrap(), call);
        }
    }

    #[test]
    fn events_round_trip() {
        let events = [
            Event::Engines {
                req: 1,
                default: "speechd".into(),
                engines: vec![EngineInfo {
                    id: "speechd".into(),
                    label: "Droiduin System voices".into(),
                    capabilities: Capabilities {
                        returns_audio: false,
                        word_ranges: true,
                        network: false,
                        pitch: true,
                    },
                }],
            },
            Event::Voices {
                req: 2,
                voices: vec![VoiceInfo {
                    name: "en-us".into(),
                    locale: "en-US".into(),
                    quality: 300,
                    latency: 200,
                    network_required: false,
                    features: vec!["a".into(), "b".into()],
                    installed: true,
                }],
            },
            Event::Started { id: 1 },
            Event::Format {
                id: 1,
                sample_rate: 24000,
                channels: 1,
            },
            Event::Audio {
                id: 1,
                samples: vec![0, -1, i16::MAX, i16::MIN],
            },
            Event::Range {
                id: 1,
                start: 0,
                end: 5,
                frame: 1200,
            },
            Event::Done { id: 1 },
            Event::Stopped {
                id: 2,
                started: true,
            },
            Event::Failed { id: 3, code: -3 },
        ];
        for event in events {
            assert_eq!(Event::decode(&event.encode()).unwrap(), event);
        }
    }

    #[test]
    fn frames_round_trip_and_end_cleanly() {
        let mut wire = Vec::new();
        write_frame(&mut wire, &Call::Stop.encode()).unwrap();
        write_frame(&mut wire, &Call::Release { id: 9 }.encode()).unwrap();
        let mut r = wire.as_slice();
        let mut buf = Vec::new();
        assert!(read_frame(&mut r, &mut buf).unwrap());
        assert_eq!(Call::decode(&buf).unwrap(), Call::Stop);
        assert!(read_frame(&mut r, &mut buf).unwrap());
        assert_eq!(Call::decode(&buf).unwrap(), Call::Release { id: 9 });
        assert!(!read_frame(&mut r, &mut buf).unwrap());
    }

    #[test]
    fn malformed_input_is_refused() {
        // Unknown tag, truncation, trailing bytes, a list longer than its bytes.
        assert!(Call::decode(&[99]).is_err());
        assert!(Call::decode(&Call::Release { id: 1 }.encode()[..3]).is_err());
        let mut long = Call::Stop.encode();
        long.push(0);
        assert!(Call::decode(&long).is_err());
        assert!(Event::decode(&[5, 0, 0, 0, 0, 255, 255, 255, 255]).is_err());
        // A frame claiming more than MAX_FRAME.
        let mut r: &[u8] = &u32::MAX.to_le_bytes();
        assert!(read_frame(&mut r, &mut Vec::new()).is_err());
    }
}
