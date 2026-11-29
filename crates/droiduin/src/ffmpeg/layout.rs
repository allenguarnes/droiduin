//! Byte offsets of the FFmpeg struct fields we read or write directly, for the releases in
//! `api.rs` (FFmpeg 7, 8 and 9: libavcodec 61, 62 and 63). Everything else goes through
//! functions and AVOptions. Most fields sit at the head of their structs and have not moved
//! across those releases (checked against each release's headers); the few that moved are
//! functions of the libavcodec major (`frame::pict_type`, `frame::ch_layout`).
//! `tests/ffmpeg_layout.rs` compares them with the installed headers' `offsetof`.
//!
//! Standalone (no crate imports) so the T2 test can include it.

/// `AVFrame` (libavutil).
pub(crate) mod frame {
    /// `uint8_t *data[8]`.
    pub(crate) const DATA: usize = 0;
    /// `int linesize[8]`.
    pub(crate) const LINESIZE: usize = 64;
    /// `uint8_t **extended_data` (audio planes beyond eight channels).
    pub(crate) const EXTENDED_DATA: usize = 96;
    pub(crate) const WIDTH: usize = 104;
    pub(crate) const HEIGHT: usize = 108;
    pub(crate) const NB_SAMPLES: usize = 112;
    pub(crate) const FORMAT: usize = 116;
    /// `int64_t pts`.
    pub(crate) const PTS: usize = 136;

    /// `enum AVPictureType pict_type` (FFmpeg 8 dropped a field before it).
    pub(crate) const fn pict_type(major: u32) -> usize {
        if major <= 61 { 124 } else { 120 }
    }

    /// `AVChannelLayout ch_layout`.
    pub(crate) const fn ch_layout(major: u32) -> usize {
        if major <= 61 { 408 } else { 384 }
    }
}

/// `AVPacket` (libavcodec).
pub(crate) mod packet {
    pub(crate) const PTS: usize = 8;
    pub(crate) const DTS: usize = 16;
    pub(crate) const DATA: usize = 24;
    pub(crate) const SIZE: usize = 32;
    pub(crate) const STREAM_INDEX: usize = 36;
    pub(crate) const FLAGS: usize = 40;
    /// `int64_t duration` in the stream's time base.
    pub(crate) const DURATION: usize = 64;
}

/// `AVCodecParameters` (libavcodec).
pub(crate) mod par {
    pub(crate) const CODEC_TYPE: usize = 0;
    pub(crate) const CODEC_ID: usize = 4;
    pub(crate) const EXTRADATA: usize = 16;
    pub(crate) const EXTRADATA_SIZE: usize = 24;
    /// `AVPacketSideData *coded_side_data` and its count (an int).
    pub(crate) const CODED_SIDE_DATA: usize = 32;
    pub(crate) const NB_CODED_SIDE_DATA: usize = 40;
    /// Pixel or sample format.
    pub(crate) const FORMAT: usize = 44;
    pub(crate) const BIT_RATE: usize = 48;
    pub(crate) const PROFILE: usize = 64;
    pub(crate) const LEVEL: usize = 68;
    pub(crate) const WIDTH: usize = 72;
    pub(crate) const HEIGHT: usize = 76;
    /// `AVRational framerate`.
    pub(crate) const FRAMERATE: usize = 88;
    /// `enum AVColorRange`, then `AVColorPrimaries`, `AVColorTransferCharacteristic` and
    /// `AVColorSpace`.
    pub(crate) const COLOR_RANGE: usize = 100;
    pub(crate) const COLOR_PRIMARIES: usize = 104;
    pub(crate) const COLOR_TRC: usize = 108;
    pub(crate) const COLOR_SPACE: usize = 112;
    /// `AVChannelLayout ch_layout`; its `nb_channels` is 4 bytes in.
    pub(crate) const CH_LAYOUT: usize = 128;
    pub(crate) const SAMPLE_RATE: usize = 152;
    pub(crate) const FRAME_SIZE: usize = 160;
}

/// `AVCodecContext` (libavcodec).
pub(crate) mod ctx {
    /// `AVBufferRef *hw_frames_ctx`.
    pub(crate) const HW_FRAMES_CTX: usize = 552;
}

/// `AVCodecParserContext` (libavcodec).
pub(crate) mod parser {
    /// `int flags` (`PARSER_FLAG_*`).
    pub(crate) const FLAGS: usize = 184;
}

/// `AVHWFramesContext` (libavutil), the `data` of a frames `AVBufferRef`.
pub(crate) mod hwframes {
    pub(crate) const INITIAL_POOL_SIZE: usize = 56;
    pub(crate) const FORMAT: usize = 60;
    pub(crate) const SW_FORMAT: usize = 64;
    pub(crate) const WIDTH: usize = 68;
    pub(crate) const HEIGHT: usize = 72;
}

/// `AVBufferRef` (libavutil).
pub(crate) mod buffer {
    pub(crate) const DATA: usize = 8;
}

/// `AVFormatContext` (libavformat).
pub(crate) mod format {
    pub(crate) const PB: usize = 32;
    pub(crate) const NB_STREAMS: usize = 44;
    pub(crate) const STREAMS: usize = 48;
    /// `int64_t duration` in `AV_TIME_BASE` (µs).
    pub(crate) const DURATION: usize = 104;
    /// `AVDictionary *metadata`.
    pub(crate) const METADATA: usize = 192;
}

/// `AVStream` (libavformat).
pub(crate) mod stream {
    pub(crate) const CODECPAR: usize = 16;
    /// `AVRational time_base` (two ints).
    pub(crate) const TIME_BASE: usize = 32;
    pub(crate) const DURATION: usize = 48;
    pub(crate) const METADATA: usize = 80;
    /// `AVRational avg_frame_rate`.
    pub(crate) const AVG_FRAME_RATE: usize = 88;
}

/// `AVIOContext` (libavformat).
pub(crate) mod avio {
    /// `unsigned char *buffer` (reallocated by FFmpeg; freed by us after close).
    pub(crate) const BUFFER: usize = 8;
}

/// Reads field `T` at `offset` of struct `base`.
///
/// # Safety
/// `base` points to a live struct of a supported release with a `T` at `offset`.
pub(crate) unsafe fn get<T: Copy>(base: *const std::ffi::c_void, offset: usize) -> T {
    // SAFETY: per the contract.
    unsafe { base.byte_add(offset).cast::<T>().read() }
}

/// Writes field `T` at `offset` of struct `base`.
///
/// # Safety
/// As for [`get`], and the struct is writable.
pub(crate) unsafe fn set<T>(base: *mut std::ffi::c_void, offset: usize, value: T) {
    // SAFETY: per the contract.
    unsafe { base.byte_add(offset).cast::<T>().write(value) }
}
