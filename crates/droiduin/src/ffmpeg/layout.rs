//! Byte offsets of the FFmpeg struct fields we read or write directly, for the releases in
//! `api.rs` (FFmpeg 6.1, 7, 8 and 9: libavcodec 60, 61, 62 and 63). Everything else goes
//! through functions and AVOptions. Most fields sit at the head of their structs and have not
//! moved across those releases (checked against each release's headers); those that moved are
//! functions of the libavcodec major (`frame::pict_type`, `frame::ch_layout`, and FFmpeg 6.1's
//! with [`by_release`]).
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

    /// `AVChannelLayout ch_layout` (FFmpeg 6.1 still has the deprecated channel fields).
    pub(crate) const fn ch_layout(major: u32) -> usize {
        match major {
            ..=60 => 448,
            61 => 408,
            _ => 384,
        }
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

/// `AVCodecParameters` (libavcodec). FFmpeg 6.1 still has the deprecated `channel_layout` and
/// `channels` fields, so the fields from `format` on sit elsewhere, and its `coded_side_data`
/// (new in 6.1) is appended at the end.
pub(crate) mod par {
    use super::by_release;

    pub(crate) const CODEC_TYPE: usize = 0;
    pub(crate) const CODEC_ID: usize = 4;
    pub(crate) const EXTRADATA: usize = 16;
    pub(crate) const EXTRADATA_SIZE: usize = 24;
    /// `AVPacketSideData *coded_side_data` and its count (an int).
    pub(crate) const fn coded_side_data(major: u32) -> usize {
        by_release(major, 176, 32)
    }
    pub(crate) const fn nb_coded_side_data(major: u32) -> usize {
        by_release(major, 184, 40)
    }
    /// Pixel or sample format.
    pub(crate) const fn format(major: u32) -> usize {
        by_release(major, 28, 44)
    }
    pub(crate) const fn bit_rate(major: u32) -> usize {
        by_release(major, 32, 48)
    }
    pub(crate) const fn profile(major: u32) -> usize {
        by_release(major, 48, 64)
    }
    pub(crate) const fn level(major: u32) -> usize {
        by_release(major, 52, 68)
    }
    pub(crate) const fn width(major: u32) -> usize {
        by_release(major, 56, 72)
    }
    pub(crate) const fn height(major: u32) -> usize {
        by_release(major, 60, 76)
    }
    /// `AVRational framerate`.
    pub(crate) const fn framerate(major: u32) -> usize {
        by_release(major, 168, 88)
    }
    /// `enum AVColorRange`, then `AVColorPrimaries`, `AVColorTransferCharacteristic` and
    /// `AVColorSpace`.
    pub(crate) const fn color_range(major: u32) -> usize {
        by_release(major, 76, 100)
    }
    pub(crate) const fn color_primaries(major: u32) -> usize {
        color_range(major) + 4
    }
    pub(crate) const fn color_trc(major: u32) -> usize {
        color_range(major) + 8
    }
    pub(crate) const fn color_space(major: u32) -> usize {
        color_range(major) + 12
    }
    /// `AVChannelLayout ch_layout`; its `nb_channels` is 4 bytes in.
    pub(crate) const fn ch_layout(major: u32) -> usize {
        by_release(major, 144, 128)
    }
    pub(crate) const fn sample_rate(major: u32) -> usize {
        by_release(major, 116, 152)
    }
    pub(crate) const fn frame_size(major: u32) -> usize {
        by_release(major, 124, 160)
    }
}

/// `AVCodecContext` (libavcodec).
pub(crate) mod ctx {
    /// `AVBufferRef *hw_frames_ctx`.
    pub(crate) const fn hw_frames_ctx(major: u32) -> usize {
        super::by_release(major, 840, 552)
    }
    /// `AVBufferRef *hw_device_ctx`.
    pub(crate) const fn hw_device_ctx(major: u32) -> usize {
        super::by_release(major, 864, 560)
    }
}

/// `AVCodecParserContext` (libavcodec).
pub(crate) mod parser {
    /// `int flags` (`PARSER_FLAG_*`).
    pub(crate) const FLAGS: usize = 184;
}

/// `AVHWFramesContext` (libavutil), the `data` of a frames `AVBufferRef`. FFmpeg 6.1 has an
/// `internal` pointer before these fields.
pub(crate) mod hwframes {
    pub(crate) const fn initial_pool_size(major: u32) -> usize {
        super::by_release(major, 64, 56)
    }
    pub(crate) const fn format(major: u32) -> usize {
        initial_pool_size(major) + 4
    }
    pub(crate) const fn sw_format(major: u32) -> usize {
        initial_pool_size(major) + 8
    }
    pub(crate) const fn width(major: u32) -> usize {
        initial_pool_size(major) + 12
    }
    pub(crate) const fn height(major: u32) -> usize {
        initial_pool_size(major) + 16
    }
}

/// `AVHWDeviceContext` (libavutil), the `data` of a device `AVBufferRef`. FFmpeg 6.1 has an
/// `internal` pointer before these fields.
pub(crate) mod hwdevice {
    /// `void *hwctx`: the API's own device struct (`AVVAAPIDeviceContext`, ...).
    pub(crate) const fn hwctx(major: u32) -> usize {
        super::by_release(major, 24, 16)
    }
}

/// `AVDRMFrameDescriptor` (libavutil `hwcontext_drm.h`), the `data[0]` of a `drm_prime` frame:
/// up to four dmabuf objects, and up to four layers of up to four planes that point into them.
pub(crate) mod drm {
    pub(crate) const NB_OBJECTS: usize = 0;
    /// `AVDRMObjectDescriptor objects[4]`, each [`OBJECT_SIZE`] bytes.
    pub(crate) const OBJECTS: usize = 8;
    pub(crate) const OBJECT_SIZE: usize = 24;
    pub(crate) const OBJECT_FD: usize = 0;
    /// `uint64_t format_modifier`.
    pub(crate) const OBJECT_MODIFIER: usize = 16;
    pub(crate) const NB_LAYERS: usize = 104;
    /// `AVDRMLayerDescriptor layers[4]`, each [`LAYER_SIZE`] bytes.
    pub(crate) const LAYERS: usize = 112;
    pub(crate) const LAYER_SIZE: usize = 104;
    /// `uint32_t format` (a DRM fourcc).
    pub(crate) const LAYER_FORMAT: usize = 0;
    pub(crate) const LAYER_NB_PLANES: usize = 4;
    /// `AVDRMPlaneDescriptor planes[4]`, each [`PLANE_SIZE`] bytes.
    pub(crate) const LAYER_PLANES: usize = 8;
    pub(crate) const PLANE_SIZE: usize = 24;
    pub(crate) const PLANE_OBJECT: usize = 0;
    /// `ptrdiff_t offset` and `pitch`.
    pub(crate) const PLANE_OFFSET: usize = 8;
    pub(crate) const PLANE_PITCH: usize = 16;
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
    pub(crate) const fn duration(major: u32) -> usize {
        super::by_release(major, 72, 104)
    }
    /// `AVDictionary *metadata`.
    pub(crate) const fn metadata(major: u32) -> usize {
        super::by_release(major, 176, 192)
    }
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

/// The offset of a field FFmpeg 6.1 (libavcodec 60) has at `old` and later releases at `new`.
pub(crate) const fn by_release(major: u32, old: usize, new: usize) -> usize {
    if major <= 60 { old } else { new }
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
