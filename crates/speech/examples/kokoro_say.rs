//! Speaks text with Kokoro into a WAV file, installing the component first if needed, and
//! reports timing. Development tool; never plays audio.
//!
//! ```text
//! cargo run --release -p speech --example kokoro_say -- [--prefix DIR] [--voice af_heart]
//!     [--rate 1.0] [--out target/kokoro.wav] [--verify] TEXT...
//! ```
//!
//! `--prefix` defaults to `target/kokoro-prefix` (the component goes under its
//! `components/speech/kokoro/`).

use std::{
    io::Read,
    path::PathBuf,
    time::{Duration, Instant},
};

use speech::engine::{
    Engine, Format, Request, Sink,
    kokoro::{Kokoro, component},
};

struct Wav {
    writer: Option<hound::WavWriter<std::io::BufWriter<std::fs::File>>>,
    path: PathBuf,
    started: Instant,
    first_audio: Option<Duration>,
    frames: u64,
    ranges: Vec<(usize, usize, u64)>,
}

impl Sink for Wav {
    fn begin(&mut self, sample_rate: u32, channels: u16, format: Format) -> bool {
        assert_eq!(format, Format::S16);
        let spec = hound::WavSpec {
            channels,
            sample_rate,
            bits_per_sample: 16,
            sample_format: hound::SampleFormat::Int,
        };
        self.writer = Some(hound::WavWriter::create(&self.path, spec).expect("create the WAV"));
        true
    }

    fn audio(&mut self, samples: &[i16]) -> bool {
        self.first_audio.get_or_insert(self.started.elapsed());
        let w = self.writer.as_mut().expect("begin first");
        for &s in samples {
            w.write_sample(s).expect("write the WAV");
        }
        self.frames += samples.len() as u64;
        true
    }

    fn range(&mut self, start: usize, end: usize, at_frame: u64) -> bool {
        self.ranges.push((start, end, at_frame));
        true
    }

    fn done(&mut self) {
        if let Some(w) = self.writer.take() {
            w.finalize().expect("finish the WAV");
        }
    }
}

fn agent() -> ureq::Agent {
    use ureq::tls::{RootCerts, TlsConfig};
    ureq::Agent::config_builder()
        .tls_config(
            TlsConfig::builder()
                .root_certs(RootCerts::PlatformVerifier)
                .build(),
        )
        .timeout_connect(Some(Duration::from_secs(30)))
        .build()
        .into()
}

fn main() {
    let target = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target");
    let mut prefix = target.join("kokoro-prefix");
    let mut out = target.join("kokoro.wav");
    let (mut voice, mut rate, mut verify) = ("af_heart".to_owned(), 1.0f32, false);
    let mut words = Vec::new();
    let mut args = std::env::args().skip(1);
    while let Some(a) = args.next() {
        match a.as_str() {
            "--prefix" => prefix = args.next().expect("--prefix DIR").into(),
            "--out" => out = args.next().expect("--out FILE").into(),
            "--voice" => voice = args.next().expect("--voice ID"),
            "--rate" => rate = args.next().and_then(|r| r.parse().ok()).expect("--rate N"),
            "--verify" => verify = true,
            _ => words.push(a),
        }
    }
    let text = if words.is_empty() {
        "Hello! This is Droiduin's natural voice. It costs $4.99, and it started on Jan. 5, 2024."
            .to_owned()
    } else {
        words.join(" ")
    };

    let c = component::component(&prefix);
    if c.current().is_none() {
        eprintln!(
            "installing {} ({} MB) into {}",
            component::VERSION,
            component::download_size() >> 20,
            c.dir.display()
        );
        let agent = agent();
        let mut fetch = |url: &str| -> Result<Box<dyn Read>, String> {
            let response = agent.get(url).call().map_err(|e| format!("{url}: {e}"))?;
            Ok(Box::new(
                response
                    .into_body()
                    .into_with_config()
                    .limit(u64::MAX)
                    .reader(),
            ))
        };
        let mut last = 0;
        let started = Instant::now();
        component::install(&c, &mut fetch, &mut |p| {
            if p.done >> 24 != last {
                last = p.done >> 24;
                eprint!("\r{} / {} MB", p.done >> 20, p.total >> 20);
            }
        })
        .unwrap_or_else(|e| panic!("install: {e}"));
        eprintln!("\ninstalled in {:.1} s", started.elapsed().as_secs_f64());
    }
    let dir = c.current_dir().expect("installed");
    if verify {
        let t = Instant::now();
        component::verify(&dir).unwrap_or_else(|e| panic!("verify: {e}"));
        eprintln!("verified in {:.2} s", t.elapsed().as_secs_f64());
    }

    let t = Instant::now();
    let mut engine = Kokoro::open(&dir).unwrap_or_else(|e| panic!("{e}"));
    let load = t.elapsed();
    let mut wav = Wav {
        writer: None,
        path: out.clone(),
        started: Instant::now(),
        first_audio: None,
        frames: 0,
        ranges: Vec::new(),
    };
    let req = Request {
        text: text.clone(),
        voice,
        rate,
        pitch: 1.0,
        id: "kokoro_say".into(),
    };
    engine
        .synthesize(&req, &mut wav)
        .unwrap_or_else(|e| panic!("{e}"));
    let total = wav.started.elapsed();
    let secs = wav.frames as f64 / 24_000.0;
    let utf16: Vec<u16> = text.encode_utf16().collect();
    for (start, end, at) in &wav.ranges {
        let word = String::from_utf16_lossy(&utf16[*start..*end]);
        eprintln!("{:>7.2} s  {word}", *at as f64 / 24_000.0);
    }
    eprintln!(
        "{}: {secs:.2} s of audio; load {:.0} ms, first audio after {:.0} ms, synthesis {:.2} s, RTF {:.3}",
        out.display(),
        load.as_secs_f64() * 1000.0,
        wav.first_audio.unwrap_or_default().as_secs_f64() * 1000.0,
        total.as_secs_f64(),
        total.as_secs_f64() / secs
    );
}
