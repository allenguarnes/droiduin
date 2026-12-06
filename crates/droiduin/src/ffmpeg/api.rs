//! The FFmpeg functions we call, loaded once with `dlopen` from the system's libavutil,
//! libavcodec and libavformat. Only a fixed set of releases is bound ([`RELEASES`]), newest
//! first; their struct offsets are in `layout.rs`. Codec ids, pixel and sample formats are
//! looked up by name at load ([`Ids`]), since enum values move between releases (HEVC is 173
//! in FFmpeg 7 and 8, 172 in 9).

use std::{
    ffi::{CStr, c_char, c_int, c_uint, c_void},
    sync::OnceLock,
};

use libloading::Library;

/// (libavcodec major, libavutil major, libavformat major) per supported release: FFmpeg 9,
/// 8, 7 and 6.1 (Ubuntu 24.04's; 6.0 lacks `av_packet_side_data_new` and the parameters'
/// coded side data, and fails to load).
const RELEASES: [(u32, u32, u32); 4] = [(63, 61, 63), (62, 60, 62), (61, 59, 61), (60, 58, 60)];

pub(crate) type Ptr = *mut c_void;

/// `AVChannelLayout` (public, stable since FFmpeg 5.1).
#[repr(C)]
pub(crate) struct ChannelLayout {
    pub(crate) order: c_int,
    pub(crate) nb_channels: c_int,
    pub(crate) mask: u64,
    pub(crate) opaque: Ptr,
}

impl ChannelLayout {
    pub(crate) fn empty() -> Self {
        Self {
            order: 0,
            nb_channels: 0,
            mask: 0,
            opaque: std::ptr::null_mut(),
        }
    }
}

/// `AVRational`.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Rational {
    pub(crate) num: c_int,
    pub(crate) den: c_int,
}

/// `AVDictionaryEntry`.
#[repr(C)]
pub(crate) struct DictEntry {
    pub(crate) key: *const c_char,
    pub(crate) value: *const c_char,
}

pub(crate) type ReadFn = unsafe extern "C" fn(Ptr, *mut u8, c_int) -> c_int;
pub(crate) type WriteFn = unsafe extern "C" fn(Ptr, *const u8, c_int) -> c_int;
pub(crate) type SeekFn = unsafe extern "C" fn(Ptr, i64, c_int) -> i64;
pub(crate) type SupportedConfigFn =
    unsafe extern "C" fn(Ptr, Ptr, c_int, c_uint, *mut *const c_void, *mut c_int) -> c_int;

macro_rules! functions {
    ($($lib:ident { $($name:ident: fn($($arg:ty),*) $(-> $ret:ty)?;)* })*) => {
        /// Function pointers into the loaded libraries (which live as long as the process).
        pub(crate) struct Api {
            $($(pub(crate) $name: unsafe extern "C" fn($($arg),*) $(-> $ret)?,)*)*
            pub(crate) ids: Ids,
            /// libavcodec's major version.
            pub(crate) major: u32,
            /// `avcodec_get_supported_config` (FFmpeg 7.1 and later).
            pub(crate) supported_config: Option<SupportedConfigFn>,
        }

        impl Api {
            fn load(libs: &Libs) -> Result<Self, String> {
                Ok(Self {
                    $($($name: sym(&libs.$lib, concat!(stringify!($name), "\0"))?,)*)*
                    ids: Ids::default(),
                    major: 0,
                    supported_config: sym(&libs.avcodec, "avcodec_get_supported_config\0").ok(),
                })
            }
        }
    };
}

functions! {
    avutil {
        avutil_version: fn() -> c_uint;
        av_log_set_level: fn(c_int);
        av_malloc: fn(usize) -> Ptr;
        av_free: fn(Ptr);
        av_frame_alloc: fn() -> Ptr;
        av_frame_free: fn(*mut Ptr);
        av_frame_unref: fn(Ptr);
        av_frame_move_ref: fn(Ptr, Ptr);
        av_frame_get_buffer: fn(Ptr, c_int) -> c_int;
        av_frame_make_writable: fn(Ptr) -> c_int;
        av_opt_set: fn(Ptr, *const c_char, *const c_char, c_int) -> c_int;
        av_opt_set_int: fn(Ptr, *const c_char, i64, c_int) -> c_int;
        av_opt_get_int: fn(Ptr, *const c_char, c_int, *mut i64) -> c_int;
        av_opt_set_chlayout: fn(Ptr, *const c_char, *const ChannelLayout, c_int) -> c_int;
        av_opt_get_chlayout: fn(Ptr, *const c_char, c_int, *mut ChannelLayout) -> c_int;
        av_channel_layout_default: fn(*mut ChannelLayout, c_int);
        av_channel_layout_uninit: fn(*mut ChannelLayout);
        av_get_pix_fmt: fn(*const c_char) -> c_int;
        av_get_sample_fmt: fn(*const c_char) -> c_int;
        av_dict_get: fn(Ptr, *const c_char, *const DictEntry, c_int) -> *const DictEntry;
        av_dict_set: fn(*mut Ptr, *const c_char, *const c_char, c_int) -> c_int;
        av_display_rotation_set: fn(*mut i32, f64);
        av_buffer_ref: fn(Ptr) -> Ptr;
        av_buffer_unref: fn(*mut Ptr);
        av_hwdevice_find_type_by_name: fn(*const c_char) -> c_int;
        av_hwdevice_ctx_create: fn(*mut Ptr, c_int, *const c_char, Ptr, c_int) -> c_int;
        av_hwframe_ctx_alloc: fn(Ptr) -> Ptr;
        av_hwframe_ctx_init: fn(Ptr) -> c_int;
        av_hwframe_get_buffer: fn(Ptr, Ptr, c_int) -> c_int;
        av_hwframe_transfer_data: fn(Ptr, Ptr, c_int) -> c_int;
        av_hwframe_map: fn(Ptr, Ptr, c_int) -> c_int;
        av_strerror: fn(c_int, *mut c_char, usize) -> c_int;
    }
    avcodec {
        avcodec_version: fn() -> c_uint;
        avcodec_descriptor_get: fn(c_int) -> Ptr;
        avcodec_descriptor_get_by_name: fn(*const c_char) -> Ptr;
        avcodec_find_decoder: fn(c_int) -> Ptr;
        avcodec_find_decoder_by_name: fn(*const c_char) -> Ptr;
        avcodec_find_encoder_by_name: fn(*const c_char) -> Ptr;
        avcodec_alloc_context3: fn(Ptr) -> Ptr;
        avcodec_free_context: fn(*mut Ptr);
        avcodec_parameters_alloc: fn() -> Ptr;
        avcodec_parameters_free: fn(*mut Ptr);
        avcodec_parameters_copy: fn(Ptr, Ptr) -> c_int;
        avcodec_parameters_to_context: fn(Ptr, Ptr) -> c_int;
        avcodec_parameters_from_context: fn(Ptr, Ptr) -> c_int;
        avcodec_open2: fn(Ptr, Ptr, *mut Ptr) -> c_int;
        avcodec_send_packet: fn(Ptr, Ptr) -> c_int;
        avcodec_receive_frame: fn(Ptr, Ptr) -> c_int;
        avcodec_send_frame: fn(Ptr, Ptr) -> c_int;
        avcodec_receive_packet: fn(Ptr, Ptr) -> c_int;
        avcodec_flush_buffers: fn(Ptr);
        av_packet_alloc: fn() -> Ptr;
        av_packet_free: fn(*mut Ptr);
        av_packet_unref: fn(Ptr);
        av_new_packet: fn(Ptr, c_int) -> c_int;
        av_packet_side_data_new: fn(*mut Ptr, *mut c_int, c_int, usize, c_int) -> Ptr;
        av_parser_init: fn(c_int) -> Ptr;
        av_parser_parse2: fn(
            Ptr, Ptr, *mut *mut u8, *mut c_int, *const u8, c_int, i64, i64, i64
        ) -> c_int;
        av_parser_close: fn(Ptr);
    }
    avformat {
        avformat_version: fn() -> c_uint;
        avformat_alloc_context: fn() -> Ptr;
        avformat_open_input: fn(*mut Ptr, *const c_char, Ptr, *mut Ptr) -> c_int;
        avformat_find_stream_info: fn(Ptr, *mut Ptr) -> c_int;
        avformat_close_input: fn(*mut Ptr);
        av_read_frame: fn(Ptr, Ptr) -> c_int;
        avformat_seek_file: fn(Ptr, c_int, i64, i64, i64, c_int) -> c_int;
        avio_alloc_context: fn(
            *mut u8, c_int, c_int, Ptr, Option<ReadFn>, Option<WriteFn>, Option<SeekFn>
        ) -> Ptr;
        avio_context_free: fn(*mut Ptr);
        avio_flush: fn(Ptr);
        av_guess_format: fn(*const c_char, *const c_char, *const c_char) -> Ptr;
        avformat_query_codec: fn(Ptr, c_int, c_int) -> c_int;
        avformat_alloc_output_context2: fn(*mut Ptr, Ptr, *const c_char, *const c_char) -> c_int;
        avformat_new_stream: fn(Ptr, Ptr) -> Ptr;
        avformat_write_header: fn(Ptr, *mut Ptr) -> c_int;
        av_interleaved_write_frame: fn(Ptr, Ptr) -> c_int;
        av_write_trailer: fn(Ptr) -> c_int;
        avformat_free_context: fn(Ptr);
    }
}

/// Enum values of this release, by name.
#[derive(Default)]
pub(crate) struct Ids {
    pub(crate) yuv420p: c_int,
    pub(crate) yuvj420p: c_int,
    pub(crate) yuv422p: c_int,
    pub(crate) yuvj422p: c_int,
    pub(crate) nv12: c_int,
    pub(crate) nv21: c_int,
    pub(crate) yuv420p10le: c_int,
    pub(crate) p010le: c_int,
    /// Hardware frame formats.
    pub(crate) vaapi: c_int,
    pub(crate) vulkan: c_int,
    pub(crate) qsv: c_int,
    pub(crate) cuda: c_int,
    /// A frame that describes dmabufs (`AVDRMFrameDescriptor`).
    pub(crate) drm_prime: c_int,
    /// Sample formats in `AVSampleFormat` order from `u8` to `s64p` (stable, but looked up
    /// like the rest).
    pub(crate) sample: [c_int; 12],
}

pub(crate) const SAMPLE_NAMES: [&CStr; 12] = [
    c"u8", c"s16", c"s32", c"flt", c"dbl", c"u8p", c"s16p", c"s32p", c"fltp", c"dblp", c"s64",
    c"s64p",
];

struct Libs {
    avutil: Library,
    avcodec: Library,
    avformat: Library,
}

fn sym<T: Copy>(lib: &Library, name: &str) -> Result<T, String> {
    // SAFETY: each field's type is the C prototype of the symbol of the same name.
    unsafe { lib.get::<T>(name.as_bytes()) }
        .map(|s| *s)
        .map_err(|e| format!("{}: {e}", name.trim_end_matches('\0')))
}

fn open(name: &str) -> Result<Library, String> {
    // SAFETY: FFmpeg's libraries have no unsound initializers.
    unsafe { Library::new(name) }.map_err(|e| e.to_string())
}

fn load() -> Result<Api, String> {
    let mut tried = Vec::new();
    for (codec, util, format) in RELEASES {
        let Ok(avcodec) = open(&format!("libavcodec.so.{codec}")) else {
            tried.push(format!("libavcodec.so.{codec}"));
            continue;
        };
        let libs = Libs {
            avutil: open(&format!("libavutil.so.{util}"))?,
            avcodec,
            avformat: open(&format!("libavformat.so.{format}"))?,
        };
        let mut api = Api::load(&libs)?;
        // SAFETY: version getters take no arguments.
        let got = unsafe {
            [
                (api.avcodec_version)() >> 16,
                (api.avutil_version)() >> 16,
                (api.avformat_version)() >> 16,
            ]
        };
        if got != [codec, util, format] {
            return Err(format!("mismatched FFmpeg libraries {got:?}"));
        }
        api.major = codec;
        // SAFETY: plain lookups by NUL-terminated name.
        unsafe {
            (api.av_log_set_level)(16); // AV_LOG_ERROR
            let pix = |n: &CStr| (api.av_get_pix_fmt)(n.as_ptr());
            api.ids = Ids {
                yuv420p: pix(c"yuv420p"),
                yuvj420p: pix(c"yuvj420p"),
                yuv422p: pix(c"yuv422p"),
                yuvj422p: pix(c"yuvj422p"),
                nv12: pix(c"nv12"),
                nv21: pix(c"nv21"),
                yuv420p10le: pix(c"yuv420p10le"),
                p010le: pix(c"p010le"),
                vaapi: pix(c"vaapi"),
                vulkan: pix(c"vulkan"),
                qsv: pix(c"qsv"),
                cuda: pix(c"cuda"),
                drm_prime: pix(c"drm_prime"),
                sample: SAMPLE_NAMES.map(|n| (api.av_get_sample_fmt)(n.as_ptr())),
            };
        }
        // The libraries stay loaded for the life of the process.
        std::mem::forget(libs);
        return Ok(api);
    }
    Err(format!("none of {} found", tried.join(", ")))
}

/// The loaded FFmpeg, or why none of the supported releases loads.
fn loaded() -> &'static Result<Api, String> {
    static API: OnceLock<Result<Api, String>> = OnceLock::new();
    API.get_or_init(load)
}

/// The loaded FFmpeg, or `None` (logged once) when no supported release is installed.
pub(crate) fn api() -> Option<&'static Api> {
    static LOGGED: std::sync::Once = std::sync::Once::new();
    match loaded() {
        Ok(api) => Some(api),
        Err(e) => {
            LOGGED.call_once(|| {
                eprintln!("I/droiduin: ffmpeg: not available ({e}); no FFmpeg codecs");
            });
            None
        }
    }
}

/// The libavcodec major version loaded, or why none loads (`droiduin doctor`), without
/// logging.
pub(crate) fn release() -> Result<u32, &'static str> {
    loaded()
        .as_ref()
        .map(|api| api.major)
        .map_err(String::as_str)
}

/// `AVERROR(EAGAIN)`.
pub(crate) const EAGAIN: c_int = -libc::EAGAIN;
/// `AVERROR_EOF`.
pub(crate) const EOF: c_int = -0x2046_4F45;
/// `AVERROR_INVALIDDATA`.
pub(crate) const INVALIDDATA: c_int = -0x4144_4E49;
/// `AVERROR_PATCHWELCOME`: the stream uses a feature this FFmpeg doesn't implement.
pub(crate) const PATCHWELCOME: c_int = -0x4557_4150;
/// `AV_NOPTS_VALUE`.
pub(crate) const NOPTS: i64 = i64::MIN;
/// `AV_INPUT_BUFFER_PADDING_SIZE`.
pub(crate) const PADDING: usize = 64;

impl Api {
    /// FFmpeg's message for `err`.
    pub(crate) fn error(&self, err: c_int) -> String {
        let mut buf = [0 as c_char; 128];
        // SAFETY: `buf` is writable for its length; av_strerror NUL-terminates.
        unsafe {
            (self.av_strerror)(err, buf.as_mut_ptr(), buf.len());
            CStr::from_ptr(buf.as_ptr()).to_string_lossy().into_owned()
        }
    }

    /// The codec id FFmpeg names `name` (`"h264"`, `"aac"`, ...), if this release knows it.
    pub(crate) fn codec_id(&self, name: &CStr) -> Option<c_int> {
        // SAFETY: a NUL-terminated name; the descriptor is static, `id` its first field.
        unsafe {
            let d = (self.avcodec_descriptor_get_by_name)(name.as_ptr());
            (!d.is_null()).then(|| *d.cast::<c_int>())
        }
    }

    /// FFmpeg's name of codec `id`.
    pub(crate) fn codec_name(&self, id: c_int) -> Option<&'static CStr> {
        // SAFETY: descriptors are static; `name` follows `id` and `type` (two ints).
        unsafe {
            let d = (self.avcodec_descriptor_get)(id);
            (!d.is_null()).then(|| CStr::from_ptr(*d.byte_add(8).cast::<*const c_char>()))
        }
    }

    /// The pixel formats encoder `codec` (`AVCodec *`) takes; `None` when this release can't
    /// say (FFmpeg 6.1 and 7.0).
    pub(crate) fn pixel_formats(&self, codec: Ptr) -> Option<&'static [c_int]> {
        /// `AV_CODEC_CONFIG_PIX_FORMAT`.
        const PIX_FORMAT: c_int = 0;
        let f = self.supported_config?;
        let mut list: *const c_void = std::ptr::null();
        let mut n: c_int = 0;
        // SAFETY: a static codec; the list FFmpeg returns is static too (or null: any format).
        unsafe {
            let ret = f(
                std::ptr::null_mut(),
                codec,
                PIX_FORMAT,
                0,
                &mut list,
                &mut n,
            );
            (ret >= 0 && !list.is_null() && n > 0)
                .then(|| std::slice::from_raw_parts(list.cast::<c_int>(), n as usize))
        }
    }

    /// A string value of dictionary `dict` (`AVDictionary *`).
    pub(crate) fn dict_get(&self, dict: Ptr, key: &CStr) -> Option<String> {
        if dict.is_null() {
            return None;
        }
        // SAFETY: a live dictionary; entries are NUL-terminated strings.
        unsafe {
            let e = (self.av_dict_get)(dict, key.as_ptr(), std::ptr::null(), 0);
            (!e.is_null()).then(|| CStr::from_ptr((*e).value).to_string_lossy().into_owned())
        }
    }
}
