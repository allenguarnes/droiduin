//! Audio file decoding for SoundPool and MediaPlayer: format sniffing and pure-Rust decoders
//! (WAV via `hound`, Ogg Vorbis via `lewton`, MP3 via `nanomp3`, FLAC via `claxon`).
//!
//! Output is interleaved `f32` with at most two channels (more are folded to stereo). Inputs
//! are any [`Media`]: a file window (paths, fds, asset fds) or a Java `InputStream` (HTTP), the
//! latter not seekable, so it decodes forward only. Other formats (AAC in ADTS or MP4/M4A,
//! Opus, ...) go to the system FFmpeg (`crate::ffmpeg::audio`) when it is installed, and are
//! rejected with [`Error::Unsupported`] when it is not.

use std::{
    fmt,
    fs::File,
    io::{self, BufReader, Read, Seek, SeekFrom},
    os::unix::fs::FileExt,
};

use super::mixer::Sample;
use crate::ffmpeg::{self, audio::AudioFile};

/// A byte source for a decoder.
pub(crate) trait Media: Read + Seek + Send {
    /// Whether `seek` works beyond reporting the current position.
    fn seekable(&self) -> bool;
}

/// A byte range of a file (a whole file, or an asset inside an APK).
pub(crate) struct FileWindow {
    file: File,
    start: u64,
    len: u64,
    pos: u64,
}

impl FileWindow {
    /// `len` of `None` means to the end of the file.
    pub(crate) fn new(file: File, start: u64, len: Option<u64>) -> io::Result<Self> {
        let size = file.metadata()?.len();
        let start = start.min(size);
        let len = len.map_or(size - start, |l| l.min(size - start));
        Ok(Self {
            file,
            start,
            len,
            pos: 0,
        })
    }
}

impl Read for FileWindow {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let left = self.len.saturating_sub(self.pos);
        let n = (buf.len() as u64).min(left) as usize;
        if n == 0 {
            return Ok(0);
        }
        let got = self.file.read_at(&mut buf[..n], self.start + self.pos)?;
        self.pos += got as u64;
        Ok(got)
    }
}

impl Seek for FileWindow {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        let target = match to {
            SeekFrom::Start(p) => p as i128,
            SeekFrom::End(d) => self.len as i128 + d as i128,
            SeekFrom::Current(d) => self.pos as i128 + d as i128,
        };
        if target < 0 {
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                "seek before start",
            ));
        }
        self.pos = target as u64;
        Ok(self.pos)
    }
}

impl Media for FileWindow {
    fn seekable(&self) -> bool {
        true
    }
}

#[derive(Debug)]
pub(crate) enum Error {
    /// A recognized format we don't decode (AAC, Opus, ...).
    Unsupported(&'static str),
    Malformed(String),
    Io(io::Error),
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Error::Unsupported(what) => f.write_str(what),
            Error::Malformed(why) => write!(f, "malformed audio: {why}"),
            Error::Io(e) => write!(f, "{e}"),
        }
    }
}

impl From<io::Error> for Error {
    fn from(e: io::Error) -> Self {
        Error::Io(e)
    }
}

fn malformed(e: impl fmt::Display) -> Error {
    Error::Malformed(e.to_string())
}

/// The media with the bytes read for sniffing replayed first (non-seekable sources can't
/// rewind).
pub(crate) struct Input {
    inner: Box<dyn Media>,
    head: Vec<u8>,
    head_pos: usize,
    /// Logical position (bytes delivered).
    pos: u64,
}

impl Read for Input {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let n = if self.head_pos < self.head.len() {
            let n = buf.len().min(self.head.len() - self.head_pos);
            buf[..n].copy_from_slice(&self.head[self.head_pos..self.head_pos + n]);
            self.head_pos += n;
            n
        } else {
            self.inner.read(buf)?
        };
        self.pos += n as u64;
        Ok(n)
    }
}

impl Media for Input {
    fn seekable(&self) -> bool {
        self.inner.seekable()
    }
}

impl Seek for Input {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        if to == SeekFrom::Current(0) {
            return Ok(self.pos);
        }
        if !self.inner.seekable() {
            return Err(io::Error::new(
                io::ErrorKind::Unsupported,
                "stream is not seekable",
            ));
        }
        self.head_pos = self.head.len();
        self.pos = self.inner.seek(to)?;
        Ok(self.pos)
    }
}

const SNIFF: usize = 4096;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Kind {
    Wav,
    Vorbis,
    Mp3,
    Flac,
}

fn id3_len(b: &[u8]) -> Option<u64> {
    if b.len() < 10 || &b[..3] != b"ID3" {
        return None;
    }
    let size = b[6..10]
        .iter()
        .fold(0u64, |acc, &x| (acc << 7) | u64::from(x & 0x7f));
    let footer = if b[5] & 0x10 != 0 { 10 } else { 0 };
    Some(10 + size + footer)
}

fn is_adts(b: &[u8]) -> bool {
    b.len() >= 2 && b[0] == 0xff && b[1] & 0xf6 == 0xf0
}

fn is_mpeg_audio(b: &[u8]) -> bool {
    b.len() >= 2 && b[0] == 0xff && b[1] & 0xe0 == 0xe0 && (b[1] >> 1) & 3 != 0
}

/// Decides the format from the first bytes (`after_id3`: bytes past a leading ID3 tag, when
/// known).
fn sniff(b: &[u8], after_id3: Option<&[u8]>) -> Result<Kind, Error> {
    const AAC: Error = Error::Unsupported("AAC not supported");
    if b.len() >= 12 && &b[..4] == b"RIFF" && &b[8..12] == b"WAVE" {
        return Ok(Kind::Wav);
    }
    if b.starts_with(b"fLaC") {
        return Ok(Kind::Flac);
    }
    if b.starts_with(b"OggS") {
        let body = &b[b.len().min(28)..];
        return if body.starts_with(b"\x01vorbis") {
            Ok(Kind::Vorbis)
        } else if body.starts_with(b"OpusHead") {
            Err(Error::Unsupported("Opus not supported"))
        } else {
            Err(Error::Unsupported("unsupported Ogg codec"))
        };
    }
    if (b.len() >= 8 && &b[4..8] == b"ftyp") || b.starts_with(b"ADIF") {
        return Err(AAC);
    }
    if id3_len(b).is_some() {
        return match after_id3 {
            Some(rest) if is_adts(rest) => Err(AAC),
            _ => Ok(Kind::Mp3),
        };
    }
    if is_adts(b) {
        return Err(AAC);
    }
    if is_mpeg_audio(b) || nanomp3::detect(b) {
        return Ok(Kind::Mp3);
    }
    Err(Error::Unsupported("unrecognized audio format"))
}

type Src = BufReader<Input>;

enum Codec {
    Wav(hound::WavReader<Src>),
    Vorbis(Box<lewton::inside_ogg::OggStreamReader<Src>>),
    Mp3(Box<nanomp3::Reader<Src, f32>>),
    Mp3Stream(Box<Mp3Stream>),
    Flac(Option<claxon::FlacReader<Src>>, Vec<i32>),
    Ffmpeg(Box<AudioFile>),
}

/// MP3 from a non-seekable stream: the frame decoder over a read-ahead buffer.
struct Mp3Stream {
    src: Src,
    dec: nanomp3::Decoder,
    buf: Vec<u8>,
    start: usize,
    end: usize,
    eof: bool,
    pcm: Vec<f32>,
}

impl Mp3Stream {
    /// Decodes the next frame; `None` at the end.
    fn next(&mut self) -> io::Result<Option<(&[f32], nanomp3::FrameInfo)>> {
        loop {
            if !self.eof && self.end - self.start < 16 * 1024 {
                self.buf.copy_within(self.start..self.end, 0);
                self.end -= self.start;
                self.start = 0;
                while self.end < self.buf.len() {
                    let n = self.src.read(&mut self.buf[self.end..])?;
                    if n == 0 {
                        self.eof = true;
                        break;
                    }
                    self.end += n;
                }
            }
            let (used, result) = self
                .dec
                .decode(&self.buf[self.start..self.end], &mut self.pcm);
            self.start += used;
            match result {
                Ok(info) => {
                    let n = info.samples_produced * info.channels.num() as usize;
                    return Ok(Some((&self.pcm[..n], info)));
                }
                Err(nanomp3::DecodeError::NoFrame) if self.eof || used == 0 => {
                    if self.eof {
                        return Ok(None);
                    }
                }
                Err(_) => {}
            }
        }
    }
}

/// An open audio file.
pub(crate) struct Decoder {
    codec: Codec,
    /// Source channels and output channels (at most 2).
    src_channels: usize,
    pub(crate) channels: usize,
    pub(crate) rate: u32,
    /// Total frames, when known.
    pub(crate) duration: Option<u64>,
    pub(crate) title: Option<String>,
    /// Frames delivered since the start (or the seek target).
    pub(crate) position: u64,
    raw: Vec<f32>,
    pending: Vec<f32>,
    pending_pos: usize,
}

impl Decoder {
    pub(crate) fn open(mut media: Box<dyn Media>) -> Result<Self, Error> {
        let mut head = vec![0; SNIFF];
        let mut filled = 0;
        while filled < head.len() {
            let n = media.read(&mut head[filled..])?;
            if n == 0 {
                break;
            }
            filled += n;
        }
        head.truncate(filled);
        let seekable = media.seekable();
        let id3 = id3_len(&head);
        let mut after = None;
        if let Some(len) = id3 {
            if (len as usize) + 2 <= head.len() {
                after = Some(head[len as usize..].to_vec());
            } else if seekable {
                let mut probe = [0u8; 4];
                media.seek(SeekFrom::Start(len))?;
                let n = media.read(&mut probe)?;
                after = Some(probe[..n].to_vec());
            }
        }
        let kind = match sniff(&head, after.as_deref()) {
            Ok(kind) => Some(kind),
            Err(Error::Unsupported(_)) if ffmpeg::api::api().is_some() => None,
            Err(e) => return Err(e),
        };
        let title = id3.and_then(|_| id3_title(&head));
        let mut input = Input {
            inner: media,
            head,
            head_pos: 0,
            pos: 0,
        };
        if seekable {
            input.head_pos = input.head.len();
            input.inner.seek(SeekFrom::Start(0))?;
        }
        match kind {
            Some(kind) => Self::with_kind(kind, input, title),
            None => {
                let file = AudioFile::open(Box::new(input)).map_err(Error::Malformed)?;
                let (ch, rate, duration) = (file.channels, file.rate, file.duration);
                let title = file.title.clone().or(title);
                Ok(Self::new(
                    Codec::Ffmpeg(Box::new(file)),
                    ch,
                    rate,
                    duration,
                    title,
                ))
            }
        }
    }

    fn with_kind(kind: Kind, mut input: Input, title: Option<String>) -> Result<Self, Error> {
        let seekable = input.inner.seekable();
        let (codec, src_channels, rate, duration, title) = match kind {
            Kind::Wav => {
                let reader = hound::WavReader::new(BufReader::new(input)).map_err(malformed)?;
                let spec = reader.spec();
                let duration = u64::from(reader.duration());
                (
                    Codec::Wav(reader),
                    spec.channels as usize,
                    spec.sample_rate,
                    Some(duration),
                    title,
                )
            }
            Kind::Vorbis => {
                let duration = if seekable {
                    let d = ogg_last_granule(&mut input)?;
                    input.seek(SeekFrom::Start(0))?;
                    d
                } else {
                    None
                };
                let reader = lewton::inside_ogg::OggStreamReader::new(BufReader::new(input))
                    .map_err(malformed)?;
                let title = reader
                    .comment_hdr
                    .comment_list
                    .iter()
                    .find(|(k, _)| k.eq_ignore_ascii_case("TITLE"))
                    .map(|(_, v)| v.clone());
                let (ch, rate) = (
                    reader.ident_hdr.audio_channels as usize,
                    reader.ident_hdr.audio_sample_rate,
                );
                (Codec::Vorbis(Box::new(reader)), ch, rate, duration, title)
            }
            Kind::Mp3 if seekable => {
                let reader =
                    nanomp3::Reader::<_, f32>::new(BufReader::new(input)).map_err(malformed)?;
                let ch = reader.channels().map_or(2, |c| c.num() as usize);
                let (rate, duration) = (reader.sample_rate(), reader.total_samples());
                if rate == 0 {
                    return Err(Error::Malformed("no MP3 frames".into()));
                }
                (Codec::Mp3(Box::new(reader)), ch, rate, duration, title)
            }
            Kind::Mp3 => {
                let mut stream = Mp3Stream {
                    src: BufReader::new(input),
                    dec: nanomp3::Decoder::new(),
                    buf: vec![0; 64 * 1024],
                    start: 0,
                    end: 0,
                    eof: false,
                    pcm: vec![0.0; nanomp3::MAX_SAMPLES_PER_FRAME],
                };
                let Some((pcm, info)) = stream.next()? else {
                    return Err(Error::Malformed("no MP3 frames".into()));
                };
                let first = pcm.to_vec();
                let ch = info.channels.num() as usize;
                let mut decoder = Self::new(
                    Codec::Mp3Stream(Box::new(stream)),
                    ch,
                    info.sample_rate,
                    None,
                    title,
                );
                decoder.raw = first;
                decoder.fold_raw();
                return Ok(decoder);
            }
            Kind::Flac => {
                let reader = claxon::FlacReader::new(BufReader::new(input)).map_err(malformed)?;
                let info = reader.streaminfo();
                let title = reader.get_tag("TITLE").next().map(str::to_owned).or(title);
                (
                    Codec::Flac(Some(reader), Vec::new()),
                    info.channels as usize,
                    info.sample_rate,
                    info.samples,
                    title,
                )
            }
        };
        if src_channels == 0 || rate == 0 {
            return Err(Error::Malformed("no channels or sample rate".into()));
        }
        Ok(Self::new(codec, src_channels, rate, duration, title))
    }

    fn new(
        codec: Codec,
        src_channels: usize,
        rate: u32,
        duration: Option<u64>,
        title: Option<String>,
    ) -> Self {
        Self {
            codec,
            src_channels,
            channels: src_channels.min(2),
            rate,
            duration,
            title,
            position: 0,
            raw: Vec::new(),
            pending: Vec::new(),
            pending_pos: 0,
        }
    }

    /// Whether the source also has a video stream (only FFmpeg containers can).
    pub(crate) fn has_video(&self) -> bool {
        matches!(&self.codec, Codec::Ffmpeg(f) if f.has_video)
    }

    pub(crate) fn duration_ms(&self) -> Option<u64> {
        self.duration
            .map(|frames| frames * 1000 / u64::from(self.rate))
    }

    /// Reads up to `out.len() / channels` frames; 0 at the end.
    pub(crate) fn read(&mut self, out: &mut [f32]) -> Result<usize, Error> {
        let want = out.len() / self.channels * self.channels;
        let mut n = 0;
        while n < want {
            if self.pending_pos == self.pending.len() {
                self.pending.clear();
                self.pending_pos = 0;
                if !self.decode_more()? {
                    break;
                }
                continue;
            }
            let k = (want - n).min(self.pending.len() - self.pending_pos);
            out[n..n + k].copy_from_slice(&self.pending[self.pending_pos..self.pending_pos + k]);
            self.pending_pos += k;
            n += k;
        }
        let frames = n / self.channels;
        self.position += frames as u64;
        Ok(frames)
    }

    /// Decodes the next packet into `pending`; false at the end.
    fn decode_more(&mut self) -> Result<bool, Error> {
        self.raw.clear();
        match &mut self.codec {
            Codec::Wav(reader) => {
                let spec = reader.spec();
                let limit = 4096 * spec.channels as usize;
                match spec.sample_format {
                    hound::SampleFormat::Float => {
                        for s in reader.samples::<f32>().take(limit) {
                            self.raw.push(s.map_err(malformed)?);
                        }
                    }
                    hound::SampleFormat::Int => {
                        let scale = 1.0 / (1u64 << (spec.bits_per_sample - 1)) as f32;
                        for s in reader.samples::<i32>().take(limit) {
                            self.raw.push(s.map_err(malformed)? as f32 * scale);
                        }
                    }
                }
            }
            Codec::Vorbis(reader) => {
                if let Some(samples) = vorbis_packet(reader)? {
                    self.raw = samples;
                }
            }
            Codec::Mp3(reader) => {
                if let Some(frame) = reader.read_frame().map_err(malformed)? {
                    self.raw.extend_from_slice(frame);
                }
            }
            Codec::Mp3Stream(stream) => {
                if let Some((pcm, info)) = stream.next()? {
                    if info.channels.num() as usize != self.src_channels {
                        return Err(Error::Malformed("channel count changed".into()));
                    }
                    self.raw.extend_from_slice(pcm);
                }
            }
            Codec::Flac(reader, buffer) => {
                let Some(reader) = reader.as_mut() else {
                    return Ok(false);
                };
                let bits = reader.streaminfo().bits_per_sample;
                let scale = 1.0 / (1u64 << (bits - 1)) as f32;
                let block = reader
                    .blocks()
                    .read_next_or_eof(std::mem::take(buffer))
                    .map_err(malformed)?;
                if let Some(block) = block {
                    for i in 0..block.duration() {
                        for ch in 0..block.channels() {
                            self.raw.push(block.sample(ch, i) as f32 * scale);
                        }
                    }
                    *buffer = block.into_buffer();
                }
            }
            Codec::Ffmpeg(file) => {
                file.next(&mut self.raw).map_err(Error::Malformed)?;
            }
        }
        if self.raw.is_empty() {
            return Ok(false);
        }
        self.fold_raw();
        Ok(true)
    }

    /// Moves `raw` (source channels) into `pending` (output channels).
    fn fold_raw(&mut self) {
        let (src, out) = (self.src_channels, self.channels);
        if src == out {
            std::mem::swap(&mut self.pending, &mut self.raw);
            self.pending_pos = 0;
            return;
        }
        // More than two channels: even channels to the left, odd to the right.
        for frame in self.raw.chunks_exact(src) {
            let (mut l, mut r) = (0.0, 0.0);
            for (c, &s) in frame.iter().enumerate() {
                if c % 2 == 0 { l += s } else { r += s }
            }
            let (nl, nr) = (src.div_ceil(2) as f32, (src / 2) as f32);
            self.pending.push(l / nl);
            self.pending.push(r / nr);
        }
        self.pending_pos = 0;
    }

    /// Seeks to `frame` (Vorbis lands on the page boundary at or before it).
    pub(crate) fn seek(&mut self, frame: u64) -> Result<(), Error> {
        self.pending.clear();
        self.pending_pos = 0;
        match &mut self.codec {
            Codec::Wav(reader) => reader
                .seek(frame.min(u64::from(u32::MAX)) as u32)
                .map_err(Error::Io)?,
            Codec::Vorbis(reader) => {
                // Page-granular seek, then decode to the end of that page, whose granule
                // position dates the samples, and drop those before the target.
                reader.seek_absgp_pg(frame).map_err(malformed)?;
                let mut page = Vec::new();
                while let Some(samples) = vorbis_packet(reader)? {
                    page.extend_from_slice(&samples);
                    if let Some(end) = reader.get_last_absgp() {
                        let start = end.saturating_sub((page.len() / self.src_channels) as u64);
                        let skip = (frame.saturating_sub(start) as usize * self.src_channels)
                            .min(page.len());
                        self.raw = page.split_off(skip);
                        self.fold_raw();
                        break;
                    }
                }
            }
            Codec::Mp3(reader) => reader.seek(frame).map_err(malformed)?,
            Codec::Ffmpeg(file) => file.seek(frame).map_err(Error::Malformed)?,
            Codec::Mp3Stream(_) => {
                return Err(Error::Io(io::Error::new(
                    io::ErrorKind::Unsupported,
                    "stream is not seekable",
                )));
            }
            Codec::Flac(slot, _) => {
                // claxon can't seek: reopen and decode forward.
                let mut src = slot
                    .take()
                    .map(claxon::FlacReader::into_inner)
                    .ok_or_else(|| Error::Malformed("FLAC reader lost".into()))?;
                src.seek(SeekFrom::Start(0))?;
                *slot = Some(claxon::FlacReader::new(src).map_err(malformed)?);
                self.position = 0;
                let mut skip = frame;
                while skip > 0 {
                    if !self.decode_more()? {
                        break;
                    }
                    let frames = (self.pending.len() / self.channels) as u64;
                    if frames > skip {
                        self.pending_pos = skip as usize * self.channels;
                        skip = 0;
                    } else {
                        skip -= frames;
                        self.pending.clear();
                    }
                }
            }
        }
        self.position = frame;
        Ok(())
    }
}

/// The next decodable Vorbis packet's interleaved samples; `None` at the end.
fn vorbis_packet(
    reader: &mut lewton::inside_ogg::OggStreamReader<Src>,
) -> Result<Option<Vec<f32>>, Error> {
    loop {
        match reader.read_dec_packet_generic::<lewton::samples::InterleavedSamples<f32>>() {
            Ok(None) => return Ok(None),
            Ok(Some(p)) if p.samples.is_empty() => {}
            Ok(Some(p)) => return Ok(Some(p.samples)),
            // A packet that can't be decoded (the first one after a seek lacks its
            // predecessor's window, or the stream is damaged): skip it.
            Err(lewton::VorbisError::BadAudio(_)) => {}
            Err(e) => return Err(malformed(e)),
        }
    }
}

/// The granule position (total frames) of the last Ogg page, from the file's tail.
fn ogg_last_granule(input: &mut Input) -> Result<Option<u64>, Error> {
    let size = input.seek(SeekFrom::End(0))?;
    let start = size.saturating_sub(64 * 1024);
    input.seek(SeekFrom::Start(start))?;
    let mut tail = Vec::new();
    input.read_to_end(&mut tail)?;
    let at = tail.windows(4).rposition(|w| w == b"OggS");
    Ok(at
        .and_then(|i| tail.get(i + 6..i + 14))
        .map(|g| u64::from_le_bytes(g.try_into().unwrap_or([0; 8])))
        .filter(|&g| g != u64::MAX))
}

/// The `TIT2` frame of an ID3v2.3/2.4 tag at the start of `b`, if it is there.
fn id3_title(b: &[u8]) -> Option<String> {
    let end = (id3_len(b)? as usize).min(b.len());
    let v4 = b[3] == 4;
    let mut i = 10;
    while i + 10 <= end {
        let id = &b[i..i + 4];
        let raw = &b[i + 4..i + 8];
        let size = if v4 {
            raw.iter()
                .fold(0usize, |a, &x| (a << 7) | usize::from(x & 0x7f))
        } else {
            u32::from_be_bytes(raw.try_into().ok()?) as usize
        };
        if id[0] == 0 || size == 0 {
            return None;
        }
        let body = b.get(i + 10..i + 10 + size)?;
        if id == b"TIT2" {
            let text = &body[1..];
            let s = match body[0] {
                0 => text.iter().map(|&c| char::from(c)).collect(),
                1 | 2 => {
                    let le = body[0] == 1 && text.starts_with(&[0xff, 0xfe]);
                    let skip = if body[0] == 1 { 2 } else { 0 };
                    let units: Vec<u16> = text[skip.min(text.len())..]
                        .as_chunks::<2>()
                        .0
                        .iter()
                        .map(|c| {
                            if le {
                                u16::from_le_bytes([c[0], c[1]])
                            } else {
                                u16::from_be_bytes([c[0], c[1]])
                            }
                        })
                        .collect();
                    String::from_utf16_lossy(&units)
                }
                _ => String::from_utf8_lossy(text).into_owned(),
            };
            let s = s.trim_end_matches('\0').to_owned();
            return (!s.is_empty()).then_some(s);
        }
        i += 10 + size;
    }
    None
}

/// Largest decoded SoundPool sample (64 MiB of `f32`).
const MAX_SAMPLE_VALUES: usize = 16 * 1024 * 1024;

/// Decodes a whole file for SoundPool.
pub(crate) fn decode_all(media: Box<dyn Media>) -> Result<Sample, Error> {
    let mut decoder = Decoder::open(media)?;
    let ch = decoder.channels;
    let mut data = Vec::with_capacity(
        decoder
            .duration
            .map_or(0, |d| (d as usize).saturating_mul(ch))
            .min(MAX_SAMPLE_VALUES),
    );
    let mut chunk = vec![0.0; 4096 * ch];
    loop {
        let frames = decoder.read(&mut chunk)?;
        if frames == 0 {
            break;
        }
        if data.len() + frames * ch > MAX_SAMPLE_VALUES {
            return Err(Error::Malformed("sample too large".into()));
        }
        data.extend_from_slice(&chunk[..frames * ch]);
    }
    if data.is_empty() {
        return Err(Error::Malformed("no audio".into()));
    }
    Ok(Sample {
        data: data.into(),
        channels: ch,
        rate: decoder.rate,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    /// In-memory media; `seekable: false` behaves like an HTTP stream.
    pub(crate) struct Mem {
        data: Cursor<Vec<u8>>,
        seekable: bool,
    }

    impl Mem {
        pub(crate) fn boxed(data: Vec<u8>, seekable: bool) -> Box<dyn Media> {
            Box::new(Self {
                data: Cursor::new(data),
                seekable,
            })
        }
    }

    impl Read for Mem {
        fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
            // Short reads, like a network stream.
            let n = buf.len().min(1000);
            self.data.read(&mut buf[..n])
        }
    }

    impl Seek for Mem {
        fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
            self.data.seek(to)
        }
    }

    impl Media for Mem {
        fn seekable(&self) -> bool {
            self.seekable
        }
    }

    /// A 16-bit sine WAV, written with hound.
    pub(crate) fn sine_wav(rate: u32, channels: u16, frames: u32) -> Vec<u8> {
        let spec = hound::WavSpec {
            channels,
            sample_rate: rate,
            bits_per_sample: 16,
            sample_format: hound::SampleFormat::Int,
        };
        let mut out = Cursor::new(Vec::new());
        let mut w = hound::WavWriter::new(&mut out, spec).unwrap();
        for i in 0..frames {
            let v =
                ((i as f32 * 440.0 * std::f32::consts::TAU / rate as f32).sin() * 16384.0) as i16;
            for _ in 0..channels {
                w.write_sample(v).unwrap();
            }
        }
        w.finalize().unwrap();
        out.into_inner()
    }

    fn fixture(name: &str) -> Vec<u8> {
        let path = concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../tests/apks/audio/assets/"
        );
        std::fs::read(format!("{path}{name}")).unwrap()
    }

    fn read_all(d: &mut Decoder) -> Vec<f32> {
        let mut all = Vec::new();
        let mut chunk = vec![0.0; 777 * d.channels];
        loop {
            let n = d.read(&mut chunk).unwrap();
            if n == 0 {
                return all;
            }
            all.extend_from_slice(&chunk[..n * d.channels]);
        }
    }

    /// Peak of the decoded signal and its zero crossings per second (≈ 2 × 440 for the sine).
    fn check_sine(samples: &[f32], channels: usize, rate: u32) {
        let left: Vec<f32> = samples.iter().step_by(channels).copied().collect();
        let peak = left.iter().fold(0f32, |m, &s| m.max(s.abs()));
        assert!(peak > 0.3 && peak < 1.01, "peak {peak}");
        // Count crossings with hysteresis so codec noise near zero doesn't add any, and time
        // them from the first to the last so encoder padding doesn't count.
        let (mut crossings, mut positive, mut first, mut last) = (0, left[0] > 0.0, 0, 0);
        for (i, &s) in left.iter().enumerate() {
            if (positive && s < -0.1) || (!positive && s > 0.1) {
                positive = !positive;
                if crossings == 0 {
                    first = i;
                }
                last = i;
                crossings += 1;
            }
        }
        let per_sec = (crossings - 1) as f32 * rate as f32 / (last - first) as f32;
        assert!((per_sec - 880.0).abs() < 20.0, "crossings/s {per_sec}");
    }

    #[test]
    fn wav_decodes_seeks_and_streams() {
        let wav = sine_wav(22_050, 2, 11_025);
        let mut d = Decoder::open(Mem::boxed(wav.clone(), true)).unwrap();
        assert_eq!(
            (d.rate, d.channels, d.duration_ms()),
            (22_050, 2, Some(500))
        );
        let all = read_all(&mut d);
        assert_eq!(all.len(), 22_050);
        check_sine(&all, 2, 22_050);
        d.seek(11_000).unwrap();
        assert_eq!(read_all(&mut d).len(), 25 * 2);
        let mut s = Decoder::open(Mem::boxed(wav, false)).unwrap();
        assert_eq!(read_all(&mut s).len(), 22_050, "non-seekable WAV");
    }

    #[test]
    fn fixtures_decode_to_the_sine() {
        for (name, rate) in [
            ("sine.ogg", 22_050),
            ("sine.mp3", 22_050),
            ("sine.flac", 22_050),
        ] {
            for seekable in [true, false] {
                let mut d = Decoder::open(Mem::boxed(fixture(name), seekable)).unwrap();
                assert_eq!((d.rate, d.channels), (rate, 1), "{name}");
                let all = read_all(&mut d);
                check_sine(&all, 1, rate);
                let ms = all.len() as u64 * 1000 / u64::from(rate);
                assert!((450..=600).contains(&ms), "{name}: {ms} ms");
                if seekable {
                    let dur = d.duration_ms().unwrap();
                    assert!((450..=600).contains(&dur), "{name}: duration {dur}");
                }
            }
        }
    }

    #[test]
    fn seeks_land_near_the_target() {
        for name in ["sine.ogg", "sine.mp3", "sine.flac"] {
            let mut d = Decoder::open(Mem::boxed(fixture(name), true)).unwrap();
            let total = read_all(&mut d).len() as u64;
            d.seek(total / 2).unwrap();
            let rest = read_all(&mut d).len() as u64;
            let expect = total - total / 2;
            assert!(rest.abs_diff(expect) < 2_048, "{name}: {rest} vs {expect}");
        }
    }

    #[test]
    fn aac_decodes_through_ffmpeg() {
        if ffmpeg::api::api().is_none() {
            eprintln!("skipped: no FFmpeg (libavcodec.so.60-63) installed");
            return;
        }
        for seekable in [true, false] {
            let mut d = Decoder::open(Mem::boxed(fixture("sine.aac"), seekable)).unwrap();
            assert_eq!((d.rate, d.channels), (22_050, 1));
            let all = read_all(&mut d);
            check_sine(&all, 1, 22_050);
            let ms = all.len() as u64 * 1000 / 22_050;
            assert!((450..=600).contains(&ms), "{ms} ms");
        }
        let mut m4a = vec![0, 0, 0, 0x20];
        m4a.extend_from_slice(b"ftypM4A \0\0\0\0");
        assert!(Decoder::open(Mem::boxed(m4a, false)).is_err());
        assert!(Decoder::open(Mem::boxed(b"hello world".to_vec(), true)).is_err());
    }

    #[test]
    fn titles_from_tags() {
        let d = Decoder::open(Mem::boxed(fixture("sine.ogg"), true)).unwrap();
        assert_eq!(d.title.as_deref(), Some("Droiduin Sine"));
        let d = Decoder::open(Mem::boxed(fixture("sine.mp3"), true)).unwrap();
        assert_eq!(d.title.as_deref(), Some("Droiduin Sine"));
        let d = Decoder::open(Mem::boxed(fixture("sine.flac"), true)).unwrap();
        assert_eq!(d.title.as_deref(), Some("Droiduin Sine"));
    }

    #[test]
    fn decode_all_folds_surround_to_stereo() {
        let wav = sine_wav(8_000, 4, 800);
        let s = decode_all(Mem::boxed(wav, true)).unwrap();
        assert_eq!((s.channels, s.rate, s.data.len()), (2, 8_000, 1_600));
        check_sine(&s.data, 2, 8_000);
    }
}
