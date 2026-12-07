//! Random access points of the video a decoder hands from one FFmpeg context to another
//! (software to the GPU's once its device is open, or back): the packets a fresh context can
//! start on, and the pictures after one that only the context before can decode.
//!
//! - H.264: an IDR picture (NAL type 5) closes its group. A non-IDR I picture, even with a
//!   recovery point SEI, is not used: the pictures after it in decoding order may come
//!   before it in output order and use the group before, and H.264 marks none of them (only
//!   each slice header's picture order count and reference lists tell), so a context that
//!   starts there would conceal them with whatever it has. x264 closes its groups unless
//!   told not to.
//! - HEVC (ITU-T H.265 7.4.2.2, 8.1): an IDR or BLA picture (types 16 to 20) closes its
//!   group. A CRA picture (21) opens one: its RASL pictures (8, 9), which come right after it
//!   in decoding order and before it in output order, use the group before. A context that
//!   starts at a CRA skips them (NoRaslOutputFlag; FFmpeg's decoder does), so the context
//!   before decodes them ([`skipped_leading`]). Its RADL pictures (6, 7) use only the CRA and
//!   later pictures, and come after every RASL picture in output order (7.4.3.2).
//! - VP9 (VP9 bitstream 6.2, 7.2): a key frame resets every reference. An intra-only frame
//!   does not: later frames may still use older references.
//! - AV1 (AV1 bitstream 5.9.2, 7.5): a key frame that is shown at once resets every
//!   reference. An intra-only frame, and a key frame shown later (`show_existing_frame`,
//!   which needs the hidden frame decoded before), do not start a stream.
//!
//! Android's input is Annex-B for H.264 and HEVC; VP9 and AV1 come as frames (a VP9
//! superframe starts with its first frame) and temporal units of OBUs.

/// What a fresh decoder context gives when it starts at a packet.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Access {
    /// It cannot start here: pictures it gives would use pictures it never had.
    None,
    /// Every picture from here on.
    Closed,
    /// Every picture from here on but the leading ones that use the group before
    /// ([`skipped_leading`]): an HEVC CRA picture.
    Open,
}

/// Where a context of FFmpeg codec `name` can start: at access unit `unit`, or not. Other
/// codecs trust the key frame flag the packet came with: [`Access::Closed`].
pub(crate) fn access(name: &str, unit: &[u8]) -> Access {
    match name {
        "h264" => match first_slice(unit, |b| b & 0x1f, |t| (1..=5).contains(&t)) {
            Some(5) => Access::Closed,
            _ => Access::None,
        },
        "hevc" => match first_slice(unit, hevc_type, |t| t < 32) {
            Some(16..=20) => Access::Closed,
            Some(21) => Access::Open,
            _ => Access::None,
        },
        "vp9" => vp9(unit),
        "av1" => av1(unit),
        _ => Access::Closed,
    }
}

/// Whether access unit `unit` of FFmpeg codec `name` is a picture that a context starting at
/// the [`Access::Open`] point before it skips: an HEVC RASL picture.
pub(crate) fn skipped_leading(name: &str, unit: &[u8]) -> bool {
    name == "hevc" && matches!(first_slice(unit, hevc_type, |t| t < 32), Some(8 | 9))
}

fn hevc_type(b: u8) -> u8 {
    (b >> 1) & 0x3f
}

/// The NAL unit type (by `kind` of its first byte) of the first slice of Annex-B access unit
/// `unit`: the first unit whose type `is_slice` says carries a picture.
fn first_slice(unit: &[u8], kind: fn(u8) -> u8, is_slice: fn(u8) -> bool) -> Option<u8> {
    let mut i = 0;
    while i + 3 < unit.len() {
        if unit[i] == 0 && unit[i + 1] == 0 && unit[i + 2] == 1 {
            let t = kind(unit[i + 3]);
            if is_slice(t) {
                return Some(t);
            }
            i += 3;
        } else {
            i += 1;
        }
    }
    None
}

/// A VP9 frame's uncompressed header (6.2): frame_marker (2 bits, 2), profile (2 bits, and a
/// reserved one in profile 3), show_existing_frame, frame_type (0 for a key frame).
fn vp9(frame: &[u8]) -> Access {
    let Some(&b) = frame.first() else {
        return Access::None;
    };
    let bit = |n: u32| b >> (7 - n) & 1;
    let profile = bit(3) << 1 | bit(2);
    let at = if profile == 3 { 5 } else { 4 };
    if b >> 6 != 2 || bit(at) == 1 || bit(at + 1) == 1 {
        return Access::None;
    }
    Access::Closed
}

/// An AV1 temporal unit's first frame header (5.9.2): show_existing_frame, frame_type (2
/// bits, 0 for a key frame), show_frame; a sequence header with reduced_still_picture_header
/// set has key frames only, without those bits.
fn av1(mut unit: &[u8]) -> Access {
    let mut reduced = false;
    while let Some((&header, rest)) = unit.split_first() {
        let kind = header >> 3 & 0xf;
        let rest = rest.get(usize::from(header & 4 != 0)..).unwrap_or(&[]);
        let (size, rest) = if header & 2 != 0 {
            match leb128(rest) {
                Some(v) => v,
                None => return Access::None,
            }
        } else {
            (rest.len(), rest)
        };
        // A frame's first byte is all that is read of it: the unit may end before the OBU
        // does (a caller that passes only the start of a packet).
        let payload = rest.get(..size).unwrap_or(rest);
        let next = rest.get(size..).unwrap_or(&[]);
        match (kind, payload.first()) {
            // OBU_SEQUENCE_HEADER: seq_profile (3 bits), still_picture, then the flag.
            (1, Some(&b)) => reduced = b >> 3 & 1 == 1,
            // OBU_FRAME_HEADER or OBU_FRAME.
            (3 | 6, Some(&b)) => {
                let key_shown = b >> 7 == 0 && b >> 5 & 3 == 0 && b >> 4 & 1 == 1;
                return if reduced || key_shown {
                    Access::Closed
                } else {
                    Access::None
                };
            }
            _ => {}
        }
        unit = next;
    }
    Access::None
}

/// An unsigned LEB128 value at the start of `b` (AV1 4.10.5), and what follows it.
fn leb128(b: &[u8]) -> Option<(usize, &[u8])> {
    let mut value = 0usize;
    for (i, &byte) in b.iter().enumerate().take(8) {
        value |= usize::from(byte & 0x7f) << (7 * i);
        if byte & 0x80 == 0 {
            return Some((value, &b[i + 1..]));
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    /// An Annex-B access unit of these NAL units.
    fn unit(nals: &[&[u8]]) -> Vec<u8> {
        nals.iter()
            .flat_map(|n| [0, 0, 0, 1].into_iter().chain(n.iter().copied()))
            .collect()
    }

    // The first bytes of NAL units from x264 and x265 streams (tests/framework/codec.sh's
    // fixtures): SEI, SPS, PPS, IDR and non-IDR slices; HEVC VPS, SPS, PPS, IDR_N_LP, CRA,
    // RASL_N, TRAIL_R and TRAIL_N.
    const AVC_SEI: &[u8] = &[0x06, 0x05, 0xff, 0xff, 0xa8, 0xdc];
    const AVC_SPS: &[u8] = &[0x67, 0x64, 0x00, 0x28, 0xac, 0xd9];
    const AVC_PPS: &[u8] = &[0x68, 0xeb, 0xe3, 0xcb, 0x22, 0xc0];
    const AVC_IDR: &[u8] = &[0x65, 0x88, 0x84, 0x00, 0x2b, 0xff];
    const AVC_P: &[u8] = &[0x41, 0x9a, 0x23, 0x18, 0x8a, 0xff];
    /// A recovery point SEI (payload type 6) before a non-IDR I picture.
    const AVC_RECOVERY: &[u8] = &[0x06, 0x06, 0x01, 0xc4, 0x80];
    const HEVC_VPS: &[u8] = &[0x40, 0x01, 0x0c, 0x01, 0xff, 0xff];
    const HEVC_SPS: &[u8] = &[0x42, 0x01, 0x01, 0x01, 0x60, 0x00];
    const HEVC_PPS: &[u8] = &[0x44, 0x01, 0xc1, 0x72, 0xb4, 0x62];
    const HEVC_IDR: &[u8] = &[0x28, 0x01, 0xac, 0x21, 0x07, 0x82];
    const HEVC_CRA: &[u8] = &[0x2a, 0x01, 0xac, 0x78, 0x5a, 0x22];
    const HEVC_RASL: &[u8] = &[0x10, 0x01, 0xe3, 0xa2, 0x2d, 0x49];
    const HEVC_TRAIL_R: &[u8] = &[0x02, 0x01, 0xd0, 0x21, 0x49, 0x88];
    const HEVC_TRAIL_N: &[u8] = &[0x00, 0x01, 0xe0, 0x24, 0xfd, 0x7a];

    #[test]
    fn only_an_h264_idr_picture_starts_a_context() {
        let idr = unit(&[AVC_SEI, AVC_SPS, AVC_PPS, AVC_IDR]);
        assert_eq!(access("h264", &idr), Access::Closed);
        assert_eq!(access("h264", &unit(&[AVC_IDR])), Access::Closed);
        assert_eq!(access("h264", &unit(&[AVC_P])), Access::None);
        // A recovery point is not trusted: its leading pictures aren't marked.
        let recovery = unit(&[AVC_RECOVERY, AVC_P]);
        assert_eq!(access("h264", &recovery), Access::None);
        // Parameter sets alone, or nothing, carry no picture.
        assert_eq!(access("h264", &unit(&[AVC_SPS, AVC_PPS])), Access::None);
        assert_eq!(access("h264", &[]), Access::None);
        // Three-byte start codes too.
        assert_eq!(access("h264", &[0, 0, 1, 0x65, 0x88]), Access::Closed);
        assert!(!skipped_leading("h264", &idr));
    }

    #[test]
    fn an_hevc_cra_opens_a_group_whose_rasl_pictures_the_old_context_decodes() {
        let idr = unit(&[HEVC_VPS, HEVC_SPS, HEVC_PPS, HEVC_IDR]);
        assert_eq!(access("hevc", &idr), Access::Closed);
        // BLA_W_LP (16) and IDR_W_RADL (19) close too.
        assert_eq!(access("hevc", &unit(&[&[16 << 1, 1, 0]])), Access::Closed);
        assert_eq!(access("hevc", &unit(&[&[19 << 1, 1, 0]])), Access::Closed);
        let cra = unit(&[HEVC_VPS, HEVC_SPS, HEVC_PPS, HEVC_CRA]);
        assert_eq!(access("hevc", &cra), Access::Open);
        for other in [HEVC_RASL, HEVC_TRAIL_R, HEVC_TRAIL_N] {
            assert_eq!(access("hevc", &unit(&[other])), Access::None);
        }
        assert_eq!(access("hevc", &unit(&[HEVC_VPS, HEVC_SPS])), Access::None);
        // RASL_N (8) and RASL_R (9) are skipped; RADL (6, 7) and trailing pictures are not.
        assert!(skipped_leading("hevc", &unit(&[HEVC_RASL])));
        assert!(skipped_leading("hevc", &unit(&[&[9 << 1, 1, 0]])));
        for other in [&[6 << 1, 1, 0][..], &[7 << 1, 1, 0], HEVC_TRAIL_R, HEVC_CRA] {
            assert!(!skipped_leading("hevc", &unit(&[other])), "{other:?}");
        }
        assert!(!skipped_leading("hevc", &[]));
    }

    #[test]
    fn a_vp9_key_frame_starts_a_context_an_intra_only_frame_does_not() {
        // libvpx: a key frame (marker, sync code 0x49 0x83 0x42), then inter frames.
        let key = [0x82, 0x49, 0x83, 0x42, 0x00, 0x2c, 0xf0, 0x4f];
        assert_eq!(access("vp9", &key), Access::Closed);
        assert_eq!(access("vp9", &[0x86, 0x00, 0x40, 0x92]), Access::None);
        // An intra-only frame: not shown, intra_only set, then the sync code.
        assert_eq!(access("vp9", &[0x84, 0x80, 0x49, 0x83, 0x42]), Access::None);
        // show_existing_frame; profile 3's reserved bit before the key frame's bits.
        assert_eq!(access("vp9", &[0x88]), Access::None);
        assert_eq!(access("vp9", &[0xb1, 0x24, 0xc1, 0xa1]), Access::Closed);
        assert_eq!(access("vp9", &[0xb3, 0x24]), Access::None);
        // Not a frame marker.
        assert_eq!(access("vp9", &[0x02, 0x49]), Access::None);
        assert_eq!(access("vp9", &[]), Access::None);
    }

    #[test]
    fn a_shown_av1_key_frame_starts_a_context() {
        // SVT-AV1: a sequence header, then a frame whose header says KEY_FRAME, shown.
        let key = [
            0x0a, 0x0c, 0x02, 0x00, 0x00, 0x2d, 0x26, 0xac, 0xf9, 0xfe, 0x25, 0x7c, 0x80, 0x20,
            0x32, 0xf5, 0xae, 0x02, 0x10, 0x00, 0x84, 0x40,
        ];
        assert_eq!(access("av1", &key), Access::Closed);
        // The same frame after a temporal delimiter, alone (the sequence header in the
        // extradata).
        assert_eq!(access("av1", &[0x12, 0x00]), Access::None);
        let mut td = vec![0x12, 0x00];
        td.extend_from_slice(&key[14..]);
        assert_eq!(access("av1", &td), Access::Closed);
        // A hidden inter frame, and a frame header that shows an existing frame.
        let inter = [0x32, 0xf5, 0x95, 0x02, 0x28, 0x10, 0x00, 0x40];
        assert_eq!(access("av1", &inter), Access::None);
        assert_eq!(access("av1", &[0x1a, 0x01, 0xe8]), Access::None);
        // An intra-only frame (type 2), a key frame not shown yet.
        assert_eq!(access("av1", &[0x32, 0x02, 0x50, 0x00]), Access::None);
        assert_eq!(access("av1", &[0x32, 0x02, 0x00, 0x00]), Access::None);
        // A still picture's reduced header has key frames only.
        let still = [0x0a, 0x02, 0x18, 0x00, 0x32, 0x02, 0x00, 0x00];
        assert_eq!(access("av1", &still), Access::Closed);
        // An empty frame OBU, or a size that never ends.
        assert_eq!(access("av1", &[0x32, 0x00]), Access::None);
        assert_eq!(access("av1", &[0x32, 0xff, 0xff]), Access::None);
    }

    #[test]
    fn other_codecs_trust_the_key_flag() {
        assert_eq!(access("mpeg4", &[0, 0, 1, 0xb6]), Access::Closed);
        assert!(!skipped_leading("vp9", &[0x82]));
    }
}
