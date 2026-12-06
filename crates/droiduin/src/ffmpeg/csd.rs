//! Codec-specific data and sample framing between Android's forms and FFmpeg's.
//!
//! Android passes setup data as `csd-N` buffers (MediaFormat / `BUFFER_FLAG_CODEC_CONFIG`) and
//! samples in Annex-B (H.264/HEVC with start codes) or raw (AAC without ADTS); FFmpeg's
//! demuxers give one `extradata` blob in the container's form (avcC, hvcC, Xiph-laced Vorbis
//! headers, FLAC STREAMINFO) and length-prefixed or ADTS-framed packets. Forms per
//! `MediaCodec`'s "CSD buffers" table (developer.android.com/reference/android/media/MediaCodec).

/// FFmpeg `extradata` from Android's csd buffers for FFmpeg codec `codec`.
pub(crate) fn to_extradata(codec: &str, csd: &[&[u8]]) -> Vec<u8> {
    match (codec, csd) {
        // Identification + setup headers -> Xiph lacing of id, (empty) comment, setup.
        ("vorbis", [id, setup, ..]) if id.first() == Some(&1) && setup.first() == Some(&5) => {
            const COMMENT: &[u8] = b"\x03vorbis\0\0\0\0\0\0\0\0\x01";
            let mut out = vec![2];
            for len in [id.len(), COMMENT.len()] {
                out.extend(std::iter::repeat_n(255, len / 255));
                out.push((len % 255) as u8);
            }
            out.extend_from_slice(id);
            out.extend_from_slice(COMMENT);
            out.extend_from_slice(setup);
            out
        }
        // OpusHead only; csd-1/2 (pre-skip, seek pre-roll) are inside it already.
        ("opus", [head, ..]) => head.to_vec(),
        _ => csd.concat(),
    }
}

/// Android's csd buffers from FFmpeg `extradata` of codec `codec`.
pub(crate) fn from_extradata(codec: &str, extra: &[u8]) -> Vec<Vec<u8>> {
    if extra.is_empty() {
        return Vec::new();
    }
    match codec {
        "h264" if extra[0] == 1 => avcc_parameter_sets(extra).unwrap_or_default(),
        "hevc" if extra[0] == 1 => hvcc_parameter_sets(extra).map_or_else(Vec::new, |s| vec![s]),
        "opus" => {
            let pre_skip = extra
                .get(10..12)
                .map_or(0, |b| u16::from_le_bytes([b[0], b[1]]));
            let ns = |samples: u64| (samples * 1_000_000_000 / 48_000).to_le_bytes().to_vec();
            vec![extra.to_vec(), ns(u64::from(pre_skip)), ns(3840)]
        }
        "vorbis" => xiph_split(extra)
            .filter(|h| h.len() == 3)
            .map_or_else(Vec::new, |h| vec![h[0].to_vec(), h[2].to_vec()]),
        "flac" if extra.len() == 34 => {
            let mut csd = b"fLaC\x80\0\0\x22".to_vec();
            csd.extend_from_slice(extra);
            vec![csd]
        }
        _ => vec![extra.to_vec()],
    }
}

/// Android's csd buffers from an encoder's global header `extra` (codec `codec`): H.264 SPS
/// and PPS as csd-0 and csd-1, every HEVC parameter set in csd-0, Annex-B with start codes;
/// Opus as `from_extradata`; anything else (AAC's AudioSpecificConfig, AV1's sequence header)
/// as one buffer.
pub(crate) fn from_encoder(codec: &str, extra: &[u8]) -> Vec<Vec<u8>> {
    if extra.first() == Some(&1) || !matches!(codec, "h264" | "hevc") {
        return from_extradata(codec, extra);
    }
    let mut sets = [Vec::new(), Vec::new()];
    for nal in annexb_units(extra) {
        let Some(&head) = nal.first() else { continue };
        let slot = match codec {
            "h264" => match head & 0x1f {
                7 => 0,
                8 => 1,
                _ => continue,
            },
            _ => match (head >> 1) & 0x3f {
                32..=34 => 0,
                _ => continue,
            },
        };
        sets[slot].extend_from_slice(&[0, 0, 0, 1]);
        sets[slot].extend_from_slice(nal);
    }
    sets.into_iter().filter(|s| !s.is_empty()).collect()
}

/// The codec-config output buffer an encoder emits first: the csd as one bitstream (H.264 SPS
/// then PPS; otherwise csd-0, since later Opus csd are not bitstream).
pub(crate) fn config_buffer(codec: &str, csd: &[Vec<u8>]) -> Vec<u8> {
    match (codec, csd) {
        ("h264", _) => csd.concat(),
        (_, [first, ..]) => first.clone(),
        _ => Vec::new(),
    }
}

/// The NAL units of an Annex-B stream, without start codes.
pub(crate) fn annexb_units(b: &[u8]) -> impl Iterator<Item = &[u8]> {
    let mut starts = Vec::new();
    let mut i = 0;
    while i + 3 <= b.len() {
        if b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1 {
            starts.push(i + 3);
            i += 3;
        } else {
            i += 1;
        }
    }
    let ends: Vec<usize> = starts
        .iter()
        .skip(1)
        .map(|&s| {
            // The next unit's start code, and a fourth zero byte before it.
            let mut e = s - 3;
            while e > 0 && b[e - 1] == 0 {
                e -= 1;
            }
            e
        })
        .chain(std::iter::once(b.len()))
        .collect();
    starts
        .into_iter()
        .zip(ends)
        .map(move |(s, e)| &b[s..e.max(s)])
}

/// Whether key frame `unit` (an Annex-B access unit of FFmpeg codec `name`) starts a closed
/// group of pictures: a decoder that starts with it gives every picture that follows. An
/// H.264 IDR picture and an HEVC IDR or BLA picture do; an HEVC CRA picture, or an H.264
/// recovery point, may be followed by pictures that need the group before (a decoder that
/// starts there drops them). VP9 and AV1 key frames always do.
pub(crate) fn closes_group(name: &str, unit: &[u8]) -> bool {
    let mut types = annexb_units(unit).filter_map(|nal| nal.first().copied());
    match name {
        "h264" => types.any(|b| b & 0x1f == 5),
        "hevc" => types.any(|b| (16..=20).contains(&((b >> 1) & 0x3f))),
        _ => true,
    }
}

/// The NAL length size of length-prefixed H.264/HEVC samples, from avcC/hvcC extradata.
pub(crate) fn nal_length_size(codec: &str, extra: &[u8]) -> Option<usize> {
    let at = match codec {
        "h264" => 4,
        "hevc" => 21,
        _ => return None,
    };
    (extra.first() == Some(&1))
        .then(|| extra.get(at).map(|b| usize::from(b & 3) + 1))
        .flatten()
}

/// Rewrites length-prefixed NAL units as Annex-B into `out` (cleared first).
pub(crate) fn to_annexb(sample: &[u8], len_size: usize, out: &mut Vec<u8>) {
    out.clear();
    let mut i = 0;
    while i + len_size <= sample.len() {
        let len = sample[i..i + len_size]
            .iter()
            .fold(0usize, |a, &b| (a << 8) | usize::from(b));
        i += len_size;
        let end = (i + len).min(sample.len());
        out.extend_from_slice(&[0, 0, 0, 1]);
        out.extend_from_slice(&sample[i..end]);
        i = end;
    }
}

/// An ADTS header at the start of `b`: (header length, AudioSpecificConfig).
pub(crate) fn adts(b: &[u8]) -> Option<(usize, [u8; 2])> {
    if b.len() < 7 || b[0] != 0xff || b[1] & 0xf6 != 0xf0 {
        return None;
    }
    let object = (b[2] >> 6) + 1;
    let freq = (b[2] >> 2) & 0xf;
    let channels = ((b[2] & 1) << 2) | (b[3] >> 6);
    let asc = [
        (object << 3) | (freq >> 1),
        ((freq & 1) << 7) | (channels << 3),
    ];
    let len = if b[1] & 1 == 0 { 9 } else { 7 };
    Some((len, asc))
}

/// The audio object type of an AAC AudioSpecificConfig (ISO/IEC 14496-3 1.6.2.1): 2 for
/// AAC-LC, 5 for HE-AAC, 42 for xHE-AAC (USAC), ...
pub(crate) fn aac_object_type(asc: &[u8]) -> Option<u8> {
    let mut bits = Bits::new(asc);
    match bits.take(5)? {
        31 => Some(32 + bits.take(6)? as u8),
        aot => Some(aot as u8),
    }
}

/// Output samples per channel of each frame of a USAC (xHE-AAC) AudioSpecificConfig, from
/// its `coreSbrFrameLengthIndex` (ISO/IEC 23003-3 table 72); `None` for other configs.
pub(crate) fn usac_frame_length(asc: &[u8]) -> Option<usize> {
    let mut bits = Bits::new(asc);
    if bits.take(5)? != 31 || bits.take(6)? != 42 - 32 {
        return None;
    }
    // samplingFrequencyIndex (+ explicit rate), channelConfiguration, then UsacConfig's
    // usacSamplingFrequencyIndex (+ explicit rate).
    if bits.take(4)? == 0xf {
        bits.take(24)?;
    }
    bits.take(4)?;
    if bits.take(5)? == 0x1f {
        bits.take(24)?;
    }
    [768, 1024, 2048, 2048, 4096]
        .get(bits.take(3)? as usize)
        .copied()
}

/// The picture size a VP9 key frame's uncompressed header gives (VP9 bitstream spec 6.2),
/// or `None` for another frame or a damaged header. VP9 has no csd to read it from.
pub(crate) fn vp9_key_frame_size(frame: &[u8]) -> Option<(u32, u32)> {
    let mut bits = Bits::new(frame);
    if bits.take(2)? != 2 {
        return None;
    }
    let profile = bits.take(1)? | bits.take(1)? << 1;
    if profile == 3 {
        bits.take(1)?;
    }
    // show_existing_frame, then frame_type (0: key frame).
    if bits.take(1)? != 0 || bits.take(1)? != 0 {
        return None;
    }
    // show_frame, error_resilient_mode, then the sync code.
    bits.take(2)?;
    if bits.take(24)? != 0x49_83_42 {
        return None;
    }
    if profile >= 2 {
        bits.take(1)?;
    }
    // color_space (7: RGB), color_range and, for profiles 1 and 3, subsampling.
    let rgb = bits.take(3)? == 7;
    let odd = profile & 1 == 1;
    bits.take(match (rgb, odd) {
        (false, true) => 4,
        (false, false) | (true, true) => 1,
        (true, false) => 0,
    })?;
    Some((bits.take(16)? + 1, bits.take(16)? + 1))
}

/// MSB-first bit reader.
struct Bits<'a> {
    b: &'a [u8],
    at: usize,
}

impl<'a> Bits<'a> {
    fn new(b: &'a [u8]) -> Self {
        Self { b, at: 0 }
    }

    fn take(&mut self, n: usize) -> Option<u32> {
        let mut v = 0;
        for _ in 0..n {
            let byte = *self.b.get(self.at / 8)?;
            v = v << 1 | u32::from(byte >> (7 - self.at % 8) & 1);
            self.at += 1;
        }
        Some(v)
    }
}

/// avcC -> [SPS..., PPS...] as separate Annex-B buffers: csd-0 the SPSs, csd-1 the PPSs.
fn avcc_parameter_sets(b: &[u8]) -> Option<Vec<Vec<u8>>> {
    let mut i = 5;
    let mut csd = Vec::new();
    for count_mask in [0x1f, 0xff] {
        let n = usize::from(*b.get(i)? & count_mask);
        i += 1;
        let mut set = Vec::new();
        for _ in 0..n {
            let len = usize::from(u16::from_be_bytes([*b.get(i)?, *b.get(i + 1)?]));
            set.extend_from_slice(&[0, 0, 0, 1]);
            set.extend_from_slice(b.get(i + 2..i + 2 + len)?);
            i += 2 + len;
        }
        csd.push(set);
    }
    Some(csd)
}

/// hvcC -> every parameter set (VPS, SPS, PPS, SEI) in Annex-B, for csd-0.
fn hvcc_parameter_sets(b: &[u8]) -> Option<Vec<u8>> {
    let arrays = usize::from(*b.get(22)?);
    let mut i = 23;
    let mut out = Vec::new();
    for _ in 0..arrays {
        let n = usize::from(u16::from_be_bytes([*b.get(i + 1)?, *b.get(i + 2)?]));
        i += 3;
        for _ in 0..n {
            let len = usize::from(u16::from_be_bytes([*b.get(i)?, *b.get(i + 1)?]));
            out.extend_from_slice(&[0, 0, 0, 1]);
            out.extend_from_slice(b.get(i + 2..i + 2 + len)?);
            i += 2 + len;
        }
    }
    Some(out)
}

/// Splits Xiph-laced headers (a count byte minus one, laced sizes, then the headers).
fn xiph_split(b: &[u8]) -> Option<Vec<&[u8]>> {
    let count = usize::from(*b.first()?) + 1;
    let mut i = 1;
    let mut sizes = Vec::with_capacity(count);
    for _ in 1..count {
        let mut size = 0;
        loop {
            let v = *b.get(i)?;
            i += 1;
            size += usize::from(v);
            if v != 255 {
                break;
            }
        }
        sizes.push(size);
    }
    let mut out = Vec::with_capacity(count);
    for size in sizes {
        out.push(b.get(i..i + size)?);
        i += size;
    }
    out.push(b.get(i..)?);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_idr_pictures_close_a_group() {
        let unit = |nals: &[&[u8]]| -> Vec<u8> {
            nals.iter()
                .flat_map(|n| [0, 0, 0, 1].into_iter().chain(n.iter().copied()))
                .collect()
        };
        // H.264: SPS (7), PPS (8), then an IDR slice (5) or a non-IDR I slice (1).
        assert!(closes_group(
            "h264",
            &unit(&[&[0x67, 1], &[0x68, 1], &[0x65, 1]])
        ));
        assert!(!closes_group(
            "h264",
            &unit(&[&[0x67, 1], &[0x68, 1], &[0x41, 1]])
        ));
        // HEVC: the type is bits 1-6 of the first byte: IDR_W_RADL (19), CRA (21), BLA (16).
        assert!(closes_group("hevc", &unit(&[&[19 << 1, 1, 0]])));
        assert!(closes_group("hevc", &unit(&[&[16 << 1, 1, 0]])));
        assert!(!closes_group(
            "hevc",
            &unit(&[&[32 << 1, 1], &[21 << 1, 1, 0]])
        ));
        assert!(!closes_group("hevc", &[]));
        assert!(closes_group("vp9", &[0x82, 0x49]));
    }

    #[test]
    fn aac_object_types_and_usac_frame_lengths() {
        // AAC-LC 44.1 kHz stereo; HE-AAC; xHE-AAC 44.1 kHz mono with 2:1 SBR (2048 out).
        assert_eq!(aac_object_type(&[0x12, 0x10]), Some(2));
        assert_eq!(aac_object_type(&[0x2b, 0x92, 0x08]), Some(5));
        let usac = [0xf9, 0x48, 0x24, 0x61, 0x3c];
        assert_eq!(aac_object_type(&usac), Some(42));
        assert_eq!(usac_frame_length(&usac), Some(2048));
        assert_eq!(usac_frame_length(&[0x12, 0x10]), None);
        assert_eq!(aac_object_type(&[]), None);
    }

    #[test]
    fn vorbis_headers_round_trip() {
        let id = [&[1u8][..], b"vorbis", &[7; 23]].concat();
        let setup = [&[5u8][..], b"vorbis", &[9; 300]].concat();
        let extra = to_extradata("vorbis", &[&id, &setup]);
        assert_eq!(from_extradata("vorbis", &extra), vec![id, setup]);
    }

    #[test]
    fn avcc_to_annexb_parameter_sets() {
        let sps = [0x67, 1, 2, 3];
        let pps = [0x68, 4];
        let mut avcc = vec![1, 0x64, 0, 0x1f, 0xff, 0xe1, 0, 4];
        avcc.extend_from_slice(&sps);
        avcc.extend_from_slice(&[1, 0, 2]);
        avcc.extend_from_slice(&pps);
        let csd = from_extradata("h264", &avcc);
        assert_eq!(
            csd,
            vec![vec![0, 0, 0, 1, 0x67, 1, 2, 3], vec![0, 0, 0, 1, 0x68, 4]]
        );
        assert_eq!(nal_length_size("h264", &avcc), Some(4));
        // Annex-B csd goes back as FFmpeg extradata unchanged.
        assert_eq!(to_extradata("h264", &[&csd[0], &csd[1]]), csd.concat());
    }

    #[test]
    fn length_prefixed_samples_become_annexb() {
        let mut out = Vec::new();
        to_annexb(&[0, 0, 0, 2, 0x65, 9, 0, 0, 0, 1, 0x06], 4, &mut out);
        assert_eq!(out, [0, 0, 0, 1, 0x65, 9, 0, 0, 0, 1, 0x06]);
        to_annexb(&[0, 1, 0x41], 2, &mut out);
        assert_eq!(out, [0, 0, 0, 1, 0x41]);
    }

    #[test]
    fn adts_header_gives_the_audio_specific_config() {
        // AAC-LC, 44.1 kHz (index 4), stereo, no CRC.
        let h = [0xff, 0xf1, 0x50, 0x80, 0x2e, 0x7f, 0xfc];
        assert_eq!(adts(&h), Some((7, [0x12, 0x10])));
        assert_eq!(adts(b"OggS\0\0\0"), None);
    }

    #[test]
    fn encoder_annexb_headers_split_into_csd() {
        // x264's global header: SPS, PPS, then an SEI.
        let extra = [
            0, 0, 0, 1, 0x67, 1, 2, 0, 0, 1, 0x68, 3, 0, 0, 0, 1, 0x06, 9,
        ];
        let csd = from_encoder("h264", &extra);
        assert_eq!(
            csd,
            vec![vec![0, 0, 0, 1, 0x67, 1, 2], vec![0, 0, 0, 1, 0x68, 3]]
        );
        assert_eq!(
            config_buffer("h264", &csd),
            [0, 0, 0, 1, 0x67, 1, 2, 0, 0, 0, 1, 0x68, 3]
        );
        // HEVC: VPS, SPS, PPS kept in csd-0; prefix SEI dropped.
        let hevc = [
            0, 0, 1, 0x40, 1, 0, 0, 1, 0x42, 1, 0, 0, 1, 0x44, 1, 0, 0, 1, 0x4e, 1,
        ];
        assert_eq!(
            from_encoder("hevc", &hevc),
            vec![vec![
                0, 0, 0, 1, 0x40, 1, 0, 0, 0, 1, 0x42, 1, 0, 0, 0, 1, 0x44, 1
            ]]
        );
        assert_eq!(from_encoder("aac", &[0x12, 0x10]), vec![vec![0x12, 0x10]]);
        assert!(from_encoder("vp8", &[]).is_empty());
    }

    #[test]
    fn vp9_key_frame_sizes() {
        // libvpx's first frame of a 1080x1920 stream (profile 0); then an inter frame.
        let key = [0x82, 0x49, 0x83, 0x42, 0x00, 0x43, 0x70, 0x77, 0xf6, 0x08];
        assert_eq!(vp9_key_frame_size(&key), Some((1080, 1920)));
        assert_eq!(vp9_key_frame_size(&[0x86, 0x00, 0x40]), None);
        assert_eq!(vp9_key_frame_size(&key[..6]), None);
    }

    #[test]
    fn opus_and_flac_forms() {
        let mut head = b"OpusHead\x01\x02".to_vec();
        head.extend_from_slice(&312u16.to_le_bytes());
        head.extend_from_slice(&[0x80, 0xbb, 0, 0, 0, 0, 0]);
        let csd = from_extradata("opus", &head);
        assert_eq!(csd[0], head);
        assert_eq!(
            u64::from_le_bytes(csd[1][..].try_into().unwrap()),
            6_500_000
        );
        assert_eq!(to_extradata("opus", &[&csd[0], &csd[1], &csd[2]]), head);
        let flac = from_extradata("flac", &[0; 34]);
        assert_eq!(&flac[0][..8], b"fLaC\x80\0\0\x22");
        assert_eq!(flac[0].len(), 42);
    }
}
