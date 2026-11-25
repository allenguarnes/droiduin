//! Audio files through FFmpeg for MediaPlayer, SoundPool and MediaMetadataRetriever: the
//! formats the pure-Rust decoders (`audio/decode.rs`) don't handle, such as AAC (ADTS,
//! MP4/M4A), Opus and anything else libavformat opens. Decodes the first audio stream to
//! interleaved `f32`.

use super::{
    codec::{Decoder, FLAG_EOS, Format, Params, Received},
    format::{Demuxer, Seek},
};
use crate::audio::decode::Media;

pub(crate) struct AudioFile {
    demux: Demuxer,
    decoder: Decoder,
    pub(crate) rate: u32,
    pub(crate) channels: usize,
    /// Total frames, when known.
    pub(crate) duration: Option<u64>,
    pub(crate) title: Option<String>,
    /// The container also has a video stream (MediaPlayer then opens its video track).
    pub(crate) has_video: bool,
    /// Samples of the first frame, decoded while opening.
    first: Vec<f32>,
    /// After a seek: samples before this time (µs) are dropped. The demuxer seeks every
    /// stream to a key frame of its default one, which in a video file can be seconds early.
    skip_to_us: Option<i64>,
}

impl AudioFile {
    pub(crate) fn open(media: Box<dyn Media>) -> Result<Self, String> {
        let mut demux = Demuxer::open(media, false)?;
        let track = demux
            .tracks
            .iter()
            .position(|t| !t.video)
            .ok_or("no audio stream")?;
        demux.select(track, true);
        let api = super::api::api().ok_or("FFmpeg is not available")?;
        let params = Params {
            float: true,
            ..Params::default()
        };
        let decoder = Decoder::for_stream(api, demux.parameters(track), params)?;
        let duration_us = demux.tracks[track].duration_us.or(demux.duration_us());
        let title = demux.metadata(c"title");
        let has_video = demux.tracks.iter().any(|t| t.video);
        let mut file = Self {
            demux,
            decoder,
            rate: 0,
            channels: 0,
            duration: None,
            title,
            has_video,
            first: Vec::new(),
            skip_to_us: None,
        };
        // The real format (HE-AAC doubles the rate the container may state) is the decoder's.
        let mut first = Vec::new();
        match file.step(&mut first)? {
            Step::Format(Format::Audio { rate, channels }) if rate > 0 && channels > 0 => {
                file.rate = rate as u32;
                file.channels = channels as usize;
            }
            _ => return Err("no audio decoded".into()),
        }
        file.next(&mut first)?;
        file.first = first;
        file.duration = duration_us.map(|us| us.max(0) as u64 * u64::from(file.rate) / 1_000_000);
        Ok(file)
    }

    /// Decodes until a frame or format change lands in `out` (cleared).
    fn step(&mut self, out: &mut Vec<f32>) -> Result<Step, String> {
        out.clear();
        loop {
            match self.decoder.receive()? {
                Received::Frame { pts_us, size } => {
                    out.resize(size / 4, 0.0);
                    // SAFETY: a byte view of the f32 buffer; the decoder writes native-endian
                    // (little-endian) floats.
                    let bytes = unsafe {
                        std::slice::from_raw_parts_mut(out.as_mut_ptr().cast::<u8>(), out.len() * 4)
                    };
                    self.decoder.copy(bytes)?;
                    return Ok(Step::Frame(pts_us));
                }
                Received::Format(f) => return Ok(Step::Format(f)),
                Received::End => return Ok(Step::End),
                Received::Again => match self.demux.sample()? {
                    Some(s) => {
                        let time = s.time_us;
                        if self.decoder.queue(self.demux.data(), time, 0)? {
                            self.demux.advance()?;
                        }
                    }
                    None => {
                        self.decoder.queue(&[], 0, FLAG_EOS)?;
                    }
                },
            }
        }
    }

    /// The next frame's interleaved samples into `out` (cleared); false at the end.
    pub(crate) fn next(&mut self, out: &mut Vec<f32>) -> Result<bool, String> {
        if !self.first.is_empty() {
            std::mem::swap(out, &mut self.first);
            self.first.clear();
            return Ok(true);
        }
        loop {
            match self.step(out)? {
                Step::Frame(_) if out.is_empty() => {}
                Step::Frame(pts_us) => {
                    if let Some(to) = self.skip_to_us {
                        let ch = self.channels.max(1);
                        let skip = (to.saturating_sub(pts_us).max(0) as u128
                            * u128::from(self.rate)
                            / 1_000_000) as usize
                            * ch;
                        if skip >= out.len() {
                            continue;
                        }
                        out.drain(..skip);
                        self.skip_to_us = None;
                    }
                    return Ok(true);
                }
                Step::End => return Ok(false),
                Step::Format(Format::Audio { rate, channels })
                    if rate as u32 == self.rate && channels as usize == self.channels => {}
                Step::Format(_) => return Err("audio format changed mid-stream".into()),
            }
        }
    }

    /// Seeks to the packet at or before `frame`.
    pub(crate) fn seek(&mut self, frame: u64) -> Result<(), String> {
        let us = (frame * 1_000_000 / u64::from(self.rate.max(1))) as i64;
        if !self.demux.seek(us, Seek::Previous) {
            return Err("stream is not seekable".into());
        }
        self.decoder.flush();
        self.first.clear();
        self.skip_to_us = Some(us);
        Ok(())
    }
}

enum Step {
    /// A frame and its presentation time (µs).
    Frame(i64),
    Format(Format),
    End,
}
