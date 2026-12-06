//! The system's FFmpeg (libavcodec, libavformat, libavutil), loaded at runtime with `dlopen`
//! and never bundled or linked at build time. It backs `MediaCodec` decoders and encoders,
//! `MediaExtractor`, `MediaMuxer` and the media formats the pure-Rust decoders in
//! `audio/decode.rs` don't cover. Without a supported FFmpeg, `MediaCodecList` lists none of
//! these codecs, as on a device lacking them.
//!
//! - `api.rs`: the libraries and functions we bind, per supported release.
//! - `layout.rs`: the few struct fields we touch directly.
//! - `codec.rs`: Android MIME types to decoders; frame output as PCM or I420; `threads.rs`:
//!   how many threads a video decoder gets; `to_bgra.rs`: I420 frames to a Surface's BGRA.
//! - `hwdec/`: video decoding on the GPU (Vulkan Video, VA-API, NVDEC) where this machine
//!   proved it, and its frames as dmabufs or downloads.
//! - `csd.rs`: codec-specific data and sample framing, Android's form vs FFmpeg's.
//! - `fdk.rs`: the system's Fraunhofer FDK AAC decoder (also `dlopen`ed), for xHE-AAC, which
//!   FFmpeg's AAC decoder only partly decodes.
//! - `format.rs`: demuxing over our own I/O callbacks; `track_meta.rs`: the profile, level and
//!   color keys of its tracks, as Android reports them.
//! - `audio.rs`: whole audio files to PCM for MediaPlayer.
//! - `encoders.rs`: the encoders per Android type, probed once per machine configuration
//!   (`encoder_cache.rs` keeps the result in the prefix); `encode/`: an encoder fed with raw
//!   frames or PCM; `pixels.rs`: raw pictures into its input frames.
//! - `mux.rs`: MediaMuxer's containers, written to a file descriptor.

pub(crate) mod api;
pub(crate) mod audio;
pub(crate) mod codec;
mod csd;
pub(crate) mod encode;
pub(crate) mod encoder_cache;
pub(crate) mod encoders;
pub(crate) mod fdk;
pub(crate) mod format;
pub(crate) mod hwdec;
mod layout;
pub(crate) mod mux;
mod pixels;
mod threads;
pub(crate) mod to_bgra;
mod track_meta;
