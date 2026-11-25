//! The speech-dispatcher engine, "System voices": the desktop's own speech service, spoken to
//! over its SSIP socket ([`ssip`]). It plays itself (no audio comes back, so no
//! `synthesizeToFile`), and reports words through SSML index marks.
//!
//! The socket: `DROIDUIN_SPEECHD_SOCKET` when set (tests point it at a fake server), else none
//! while `DROIDUIN_AUDIO=null` (a muted run must not speak on the desktop), else
//! `SPEECHD_ADDRESS` when it names a `unix_socket:<path>`, else
//! `$XDG_RUNTIME_DIR/speech-dispatcher/speechd.sock` (speech-dispatcher's default, which
//! systemd socket activation serves). speech-dispatcher is never started from here: without
//! its socket the engine is absent.
//!
//! Voices are the current output module's (`LIST SYNTHESIS_VOICES`). Android's rate and pitch
//! (1.0 normal) map to SSIP's -100..100 on a log scale (x2 is +50), volume 0..1 to -100..100.

mod ssip;

use std::{
    env, io,
    path::{Path, PathBuf},
    time::{Duration, Instant},
};

use ssip::{Connection, Notification};

use super::{Capabilities, Engine, EngineError, Request, Sink, VoiceInfo};

/// How long a cancelled message may take to report its end.
const CANCEL_WAIT: Duration = Duration::from_secs(2);

pub const ID: &str = "speechd";

pub struct Speechd {
    path: PathBuf,
    /// `None` after the connection failed; reopened at the next request.
    connection: Option<Connection>,
    voices: Vec<VoiceInfo>,
}

impl Speechd {
    /// The engine on speech-dispatcher's socket at `path` ([`socket`]).
    pub fn open(path: &Path) -> io::Result<Speechd> {
        let mut connection = connect(path)?;
        let voices = list_voices(&mut connection)?;
        Ok(Speechd {
            path: path.to_owned(),
            connection: Some(connection),
            voices,
        })
    }

    fn speak(&mut self, req: &Request, sink: &mut dyn Sink) -> io::Result<()> {
        if self.connection.is_none() {
            self.connection = Some(connect(&self.path)?);
        }
        let c = self.connection.as_mut().unwrap();
        c.command(&format!("SET SELF RATE {}", log_scale(req.rate)))?;
        c.command(&format!("SET SELF PITCH {}", log_scale(req.pitch)))?;
        c.command(&format!("SET SELF VOLUME {}", volume(req.volume)))?;
        if let Some(voice) = &req.voice {
            c.command(&format!("SET SELF SYNTHESIS_VOICE {voice}"))?;
        } else if let Some(language) = &req.language {
            let language = pick_language(&self.voices, language).unwrap_or(language);
            c.command(&format!("SET SELF LANGUAGE {language}"))?;
        }
        let id = c.speak(&ssml(&req.text))?;
        let mut cancelled_at = None;
        loop {
            if cancelled_at.is_none() && sink.cancelled() {
                c.command("CANCEL SELF")?;
                cancelled_at = Some(Instant::now());
            }
            if cancelled_at.is_some_and(|t| t.elapsed() > CANCEL_WAIT) {
                return Ok(());
            }
            match c.next_event()? {
                Some(Notification::Begin(m)) if m == id => {
                    sink.started();
                }
                Some(Notification::Mark(m, name)) if m == id => {
                    if let Some((start, end)) = parse_mark(&name) {
                        sink.range(start, end, 0);
                    }
                }
                Some(Notification::End(m) | Notification::Cancel(m)) if m == id => return Ok(()),
                _ => {}
            }
        }
    }
}

impl Engine for Speechd {
    fn id(&self) -> &'static str {
        ID
    }

    fn label(&self) -> &str {
        "Droiduin System voices"
    }

    fn voices(&self) -> Vec<VoiceInfo> {
        self.voices.clone()
    }

    fn capabilities(&self) -> Capabilities {
        Capabilities {
            returns_audio: false,
            word_ranges: true,
            network: false,
            pitch: true,
        }
    }

    fn synthesize(&mut self, req: &Request, sink: &mut dyn Sink) -> Result<(), EngineError> {
        if let Some(voice) = &req.voice
            && !self.voices.iter().any(|v| &v.name == voice)
        {
            return Err(EngineError::InvalidRequest(format!("no voice {voice}")));
        }
        self.speak(req, sink).map_err(|e| {
            // Reconnect next time: the service may have restarted.
            self.connection = None;
            EngineError::Service(format!("speech-dispatcher: {e}"))
        })
    }

    fn idle(&mut self) {
        // Reconnected at the next request.
        self.connection = None;
    }
}

/// The SSIP socket to use, if any (see the module docs).
pub fn socket() -> Option<PathBuf> {
    if let Some(path) = env::var_os("DROIDUIN_SPEECHD_SOCKET").filter(|p| !p.is_empty()) {
        return Some(path.into());
    }
    if env::var_os("DROIDUIN_AUDIO").is_some_and(|a| a == "null") {
        return None;
    }
    if let Ok(address) = env::var("SPEECHD_ADDRESS") {
        return address.strip_prefix("unix_socket:").map(PathBuf::from);
    }
    let runtime = env::var_os("XDG_RUNTIME_DIR").filter(|d| !d.is_empty())?;
    Some(Path::new(&runtime).join("speech-dispatcher/speechd.sock"))
}

fn connect(path: &Path) -> io::Result<Connection> {
    let mut c = Connection::open(path)?;
    c.command("SET SELF CLIENT_NAME droiduin:droiduin-speech:tts")?;
    c.command("SET SELF NOTIFICATION ALL on")?;
    c.command("SET SELF SSML_MODE on")?;
    Ok(c)
}

/// `LIST SYNTHESIS_VOICES`: lines of `name<TAB>language<TAB>variant`.
fn list_voices(c: &mut Connection) -> io::Result<Vec<VoiceInfo>> {
    let reply = c.command("LIST SYNTHESIS_VOICES")?;
    Ok(reply
        .data
        .iter()
        .filter_map(|line| {
            let mut fields = line.split('\t');
            let name = fields.next()?.trim();
            let language = fields.next().map(str::trim).unwrap_or("");
            (!name.is_empty()).then(|| VoiceInfo {
                name: name.to_owned(),
                locale: language.to_owned(),
                quality: 300,
                latency: 200,
                network_required: false,
                features: Vec::new(),
                installed: true,
            })
        })
        .collect())
}

/// The voices' language tag for `tag`: the same tag, else one of the same language.
fn pick_language<'a>(voices: &'a [VoiceInfo], tag: &str) -> Option<&'a str> {
    let primary = |t: &str| {
        t.split(['-', '_'])
            .next()
            .unwrap_or("")
            .to_ascii_lowercase()
    };
    voices
        .iter()
        .find(|v| v.locale.eq_ignore_ascii_case(tag))
        .or_else(|| voices.iter().find(|v| primary(&v.locale) == primary(tag)))
        .map(|v| v.locale.as_str())
}

/// Android's 1.0-is-normal factor as SSIP's -100..100: +50 per doubling.
fn log_scale(factor: f32) -> i32 {
    if factor.is_nan() || factor <= 0.0 {
        return 0;
    }
    ((factor.log2() * 50.0).round() as i32).clamp(-100, 100)
}

fn volume(v: f32) -> i32 {
    ((v.clamp(0.0, 1.0) * 200.0 - 100.0).round()) as i32
}

/// `text` as SSML with a `<mark name="w<start>_<end>"/>` before each word, offsets in UTF-16
/// code units.
fn ssml(text: &str) -> String {
    let mut out = String::with_capacity(text.len() * 2 + 16);
    out.push_str("<speak>");
    let mut offset = 0u32;
    let mut word_start = None;
    let mut word = String::new();
    let flush = |out: &mut String, word: &mut String, start: u32, end: u32| {
        out.push_str(&format!("<mark name=\"w{start}_{end}\"/>"));
        escape_into(out, word);
        word.clear();
    };
    for ch in text.chars() {
        if ch.is_whitespace() {
            if let Some(start) = word_start.take() {
                flush(&mut out, &mut word, start, offset);
            }
            escape_into(&mut out, ch.encode_utf8(&mut [0; 4]));
        } else {
            word_start.get_or_insert(offset);
            word.push(ch);
        }
        offset += ch.len_utf16() as u32;
    }
    if let Some(start) = word_start {
        flush(&mut out, &mut word, start, offset);
    }
    out.push_str("</speak>");
    out
}

fn escape_into(out: &mut String, s: &str) {
    for ch in s.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            _ => out.push(ch),
        }
    }
}

fn parse_mark(name: &str) -> Option<(u32, u32)> {
    let (start, end) = name.strip_prefix('w')?.split_once('_')?;
    Some((start.parse().ok()?, end.parse().ok()?))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rate_pitch_and_volume_map_to_ssip() {
        assert_eq!(log_scale(1.0), 0);
        assert_eq!(log_scale(2.0), 50);
        assert_eq!(log_scale(0.5), -50);
        assert_eq!(log_scale(100.0), 100);
        assert_eq!(log_scale(0.0), 0);
        assert_eq!(volume(1.0), 100);
        assert_eq!(volume(0.5), 0);
        assert_eq!(volume(0.0), -100);
    }

    #[test]
    fn ssml_marks_words_in_utf16_units() {
        assert_eq!(
            ssml("Hi <there> 😀x"),
            "<speak><mark name=\"w0_2\"/>Hi <mark name=\"w3_10\"/>&lt;there&gt; \
             <mark name=\"w11_14\"/>😀x</speak>"
        );
        assert_eq!(parse_mark("w11_14"), Some((11, 14)));
        assert_eq!(parse_mark("other"), None);
    }

    #[test]
    fn languages_match_tag_then_language() {
        let voice = |locale: &str| VoiceInfo {
            name: locale.into(),
            locale: locale.into(),
            ..Default::default()
        };
        let voices = [voice("en"), voice("en-GB"), voice("de")];
        assert_eq!(pick_language(&voices, "en-gb"), Some("en-GB"));
        assert_eq!(pick_language(&voices, "en-US"), Some("en"));
        assert_eq!(pick_language(&voices, "de_AT"), Some("de"));
        assert_eq!(pick_language(&voices, "fr"), None);
    }
}
