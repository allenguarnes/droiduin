//! The profile, level and color aspects Android's extractors report in a track's MediaFormat
//! (`profile`, `level`, `color-standard`, `color-range`, `color-transfer`), as AOSP
//! `Utils.cpp` `convertMetaDataToMessage` derives them: AVC from its SPS, HEVC from the hvcC,
//! AV1 from the av1C, VP9 and color aspects from what FFmpeg read. Values are
//! `MediaCodecInfo.CodecProfileLevel` and `MediaFormat.COLOR_*` constants; 0 means the key is
//! absent, as when AOSP doesn't recognize a value.
//!
//! Not reported: the HDR profile variants (HEVC Main10 HDR10, VP9 Profile2 HDR, ...), which
//! AOSP picks from HDR static info we don't read; color pairs Android only has vendor values
//! for.

use super::{csd, encode::AVC_LEVELS};

/// `(profile, level)` of a track of FFmpeg codec `codec`, from its `extra` data, its Android
/// `csd` and FFmpeg's `profile`/`level` (`AVCodecParameters`).
pub(crate) fn profile_level(
    codec: &str,
    extra: &[u8],
    csd: &[Vec<u8>],
    ff_profile: i32,
    ff_level: i32,
) -> (i32, i32) {
    match codec {
        "h264" => csd
            .iter()
            .flat_map(|b| csd::annexb_units(b))
            .find(|n| n.first().map(|h| h & 0x1f) == Some(7))
            .and_then(|sps| avc(sps.get(1..4)?.try_into().ok()?))
            .unwrap_or((0, 0)),
        "hevc" if extra.len() >= 13 && extra[0] == 1 => {
            hevc(extra[1] & 0x1f, extra[1] >> 5 & 1, extra[12], extra[2])
        }
        "hevc" => hevc(
            ff_profile.clamp(0, 31) as u8,
            0,
            ff_level.clamp(0, 255) as u8,
            0,
        ),
        "av1" if extra.len() >= 4 && extra[0] == 0x81 => {
            let profile = match (extra[1] >> 5, extra[2] & 0x40 != 0) {
                (0, false) => 0x1,
                (0, true) => 0x2,
                _ => 0,
            };
            // AV1Level2 (seq_level_idx 0) is 0x1, each next level the next bit, to 7.3 (23).
            let idx = extra[1] & 0x1f;
            (profile, if idx <= 23 { 1 << idx } else { 0 })
        }
        "vp9" => {
            let profile = if (0..4).contains(&ff_profile) {
                1 << ff_profile
            } else {
                0
            };
            const LEVELS: [i32; 14] = [10, 11, 20, 21, 30, 31, 40, 41, 50, 51, 52, 60, 61, 62];
            let level = LEVELS
                .iter()
                .position(|&l| l == ff_level)
                .map_or(0, |i| 1 << i);
            (profile, level)
        }
        _ => (0, 0),
    }
}

/// AVC from the SPS's `profile_idc`, constraint flags and `level_idc`.
fn avc([idc, constraints, level]: [u8; 3]) -> Option<(i32, i32)> {
    let profile = match idc {
        66 if constraints & 0x40 != 0 => 0x10000,
        66 => 0x1,
        77 => 0x2,
        88 => 0x4,
        100 if constraints & 0x0c == 0x0c => 0x80000,
        100 => 0x8,
        110 => 0x10,
        122 => 0x20,
        244 => 0x40,
        _ => return None,
    };
    // Level 1b is idc 9, or 11 with constraint_set3 in the Baseline, Main and Extended profiles.
    let level = if level == 11 && matches!(idc, 66 | 77 | 88) && constraints & 0x10 != 0 {
        0x2
    } else {
        AVC_LEVELS
            .iter()
            .position(|l| l.0 == i32::from(level))
            .map_or(0, |i| 1 << i)
    };
    Some((profile, level))
}

/// HEVC from `general_profile_idc`, `general_tier_flag`, `general_level_idc` and the first
/// byte of the profile compatibility flags.
fn hevc(idc: u8, tier: u8, level: u8, compat: u8) -> (i32, i32) {
    let profile = match idc {
        1 | 3 => 0x1,
        2 => 0x2,
        _ if compat & 0x40 != 0 => 0x1,
        _ if compat & 0x20 != 0 => 0x2,
        _ => return (0, 0),
    };
    // Main tier level 1 is 0x1, high tier 0x2, then two bits per level.
    const LEVELS: [u8; 13] = [30, 60, 63, 90, 93, 120, 123, 150, 153, 156, 180, 183, 186];
    let level = LEVELS
        .iter()
        .position(|&l| l == level)
        .map_or(0, |i| 1 << (2 * i + usize::from(tier)));
    (profile, level)
}

/// `(color-standard, color-range, color-transfer)` from FFmpeg's `AVColorPrimaries`,
/// `AVColorSpace` (matrix), `AVColorRange` and `AVColorTransferCharacteristic`.
pub(crate) fn color(primaries: i32, matrix: i32, range: i32, transfer: i32) -> [i32; 3] {
    let standard = match (primaries, matrix) {
        (1, 1) => 1,         // BT709
        (5, 5 | 6) => 2,     // BT601_PAL
        (5, 1) => 3,         // BT601_625 unadjusted
        (6 | 7, 5 | 6) => 4, // BT601_NTSC
        (6 | 7, 7) => 5,     // BT601_525 unadjusted
        (9, 9) => 6,         // BT2020
        (9, 10) => 7,        // BT2020 constant luminance
        (4, 4) => 8,         // BT470M
        (8, 9) => 9,         // FILM
        _ => 0,
    };
    let range = match range {
        1 => 2, // MPEG: LIMITED
        2 => 1, // JPEG: FULL
        _ => 0,
    };
    let transfer = match transfer {
        1 | 6 | 14 | 15 => 3, // SDR_VIDEO
        8 => 1,               // LINEAR
        16 => 6,              // ST2084
        18 => 7,              // HLG
        _ => 0,
    };
    [standard, range, transfer]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn avc_profiles_and_levels() {
        let csd = |p: u8, c: u8, l: u8| vec![vec![0, 0, 0, 1, 0x67, p, c, l, 0xff]];
        assert_eq!(
            profile_level("h264", &[], &csd(66, 0xc0, 30), 0, 0),
            (0x10000, 0x100)
        );
        assert_eq!(
            profile_level("h264", &[], &csd(100, 0, 31), 0, 0),
            (0x8, 0x200)
        );
        assert_eq!(
            profile_level("h264", &[], &csd(100, 0x0c, 40), 0, 0),
            (0x80000, 0x800)
        );
        assert_eq!(
            profile_level("h264", &[], &csd(77, 0x10, 11), 0, 0),
            (0x2, 0x2)
        );
        assert_eq!(
            profile_level("h264", &[], &csd(77, 0, 11), 0, 0),
            (0x2, 0x4)
        );
        assert_eq!(profile_level("h264", &[], &csd(1, 0, 30), 0, 0), (0, 0));
    }

    #[test]
    fn hevc_av1_vp9() {
        let mut hvcc = [0u8; 23];
        hvcc[0] = 1;
        hvcc[1] = 1; // Main, main tier
        hvcc[12] = 90;
        assert_eq!(profile_level("hevc", &hvcc, &[], 0, 0), (0x1, 0x40));
        hvcc[1] = 0x22; // Main10, high tier
        hvcc[12] = 123;
        assert_eq!(profile_level("hevc", &hvcc, &[], 0, 0), (0x2, 0x2000));
        assert_eq!(profile_level("hevc", &[], &[], 1, 93), (0x1, 0x100));
        assert_eq!(
            profile_level("av1", &[0x81, 0x08, 0x0c, 0], &[], 0, 0),
            (0x1, 0x100)
        );
        assert_eq!(
            profile_level("av1", &[0x81, 0x0d, 0x4c, 0], &[], 0, 0),
            (0x2, 0x2000)
        );
        assert_eq!(profile_level("vp9", &[], &[], 2, 31), (0x4, 0x20));
        assert_eq!(profile_level("vp9", &[], &[], -99, -99), (0, 0));
    }

    #[test]
    fn color_aspects() {
        assert_eq!(color(6, 6, 1, 6), [4, 2, 3]);
        assert_eq!(color(1, 1, 2, 1), [1, 1, 3]);
        assert_eq!(color(9, 9, 1, 16), [6, 2, 6]);
        assert_eq!(color(2, 2, 0, 2), [0, 0, 0]);
    }
}
