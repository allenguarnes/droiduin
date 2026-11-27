//! Samples between an AAudio stream's format and its backend's: I16 and FLOAT are the
//! backend's own S16 and F32 (copied as is); I24_PACKED and I32 travel as F32, converted
//! here. Little endian, interleaved; the copy runs on the callback thread, so it never
//! allocates.

use super::{FORMAT_PCM_FLOAT, FORMAT_PCM_I16, FORMAT_PCM_I24_PACKED, FORMAT_PCM_I32};
use crate::audio::stream::Encoding;

/// An app sample format (`AAUDIO_FORMAT_PCM_*`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(super) enum Pcm {
    I16,
    F32,
    I24,
    I32,
}

impl Pcm {
    /// The format for `AAUDIO_FORMAT_*`; unspecified is FLOAT, as AOSP's legacy streams.
    pub(super) fn from_aaudio(format: i32) -> Pcm {
        match format {
            FORMAT_PCM_I16 => Pcm::I16,
            FORMAT_PCM_I24_PACKED => Pcm::I24,
            FORMAT_PCM_I32 => Pcm::I32,
            _ => Pcm::F32,
        }
    }

    pub(super) fn aaudio(self) -> i32 {
        match self {
            Pcm::I16 => FORMAT_PCM_I16,
            Pcm::F32 => FORMAT_PCM_FLOAT,
            Pcm::I24 => FORMAT_PCM_I24_PACKED,
            Pcm::I32 => FORMAT_PCM_I32,
        }
    }

    pub(super) fn sample_bytes(self) -> usize {
        match self {
            Pcm::I16 => 2,
            Pcm::F32 | Pcm::I32 => 4,
            Pcm::I24 => 3,
        }
    }

    /// The backend encoding that carries it.
    pub(super) fn encoding(self) -> Encoding {
        match self {
            Pcm::I16 => Encoding::S16,
            _ => Encoding::F32,
        }
    }

    /// Bytes of app data for `backend_bytes` of backend samples.
    pub(super) fn app_bytes(self, backend_bytes: usize) -> usize {
        match self {
            Pcm::I16 | Pcm::F32 | Pcm::I32 => backend_bytes,
            Pcm::I24 => backend_bytes / 4 * 3,
        }
    }

    /// Writes app samples `src` as backend samples into `dst` (`dst.len() / 4` samples for
    /// F32 carriers).
    pub(super) fn to_backend(self, src: &[u8], dst: &mut [u8]) {
        match self {
            Pcm::I16 | Pcm::F32 => dst.copy_from_slice(&src[..dst.len()]),
            Pcm::I24 => {
                for (s, d) in src
                    .as_chunks::<3>()
                    .0
                    .iter()
                    .zip(dst.as_chunks_mut::<4>().0)
                {
                    let v = i32::from_le_bytes([0, s[0], s[1], s[2]]) >> 8;
                    *d = (v as f32 / 8_388_608.0).to_le_bytes();
                }
            }
            Pcm::I32 => {
                for (s, d) in src
                    .as_chunks::<4>()
                    .0
                    .iter()
                    .zip(dst.as_chunks_mut::<4>().0)
                {
                    *d = (i32::from_le_bytes(*s) as f32 / 2_147_483_648.0).to_le_bytes();
                }
            }
        }
    }

    /// Writes backend samples `src` as app samples into `dst`.
    pub(super) fn to_app(self, src: &[u8], dst: &mut [u8]) {
        match self {
            Pcm::I16 | Pcm::F32 => dst[..src.len()].copy_from_slice(src),
            Pcm::I24 => {
                for (s, d) in src
                    .as_chunks::<4>()
                    .0
                    .iter()
                    .zip(dst.as_chunks_mut::<3>().0)
                {
                    let v = (f32::from_le_bytes(*s) * 8_388_608.0)
                        .round()
                        .clamp(-8_388_608.0, 8_388_607.0) as i32;
                    d.copy_from_slice(&v.to_le_bytes()[..3]);
                }
            }
            Pcm::I32 => {
                for (s, d) in src
                    .as_chunks::<4>()
                    .0
                    .iter()
                    .zip(dst.as_chunks_mut::<4>().0)
                {
                    // `as` saturates at i32::MAX for +1.0.
                    *d = ((f32::from_le_bytes(*s) as f64 * 2_147_483_648.0).round() as i32)
                        .to_le_bytes();
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn floats(b: &[u8]) -> Vec<f32> {
        b.as_chunks::<4>()
            .0
            .iter()
            .map(|c| f32::from_le_bytes(*c))
            .collect()
    }

    #[test]
    fn i24_and_i32_round_trip_through_float() {
        let i24 = [0x00, 0x00, 0x40, 0xff, 0xff, 0xff, 0x00, 0x00, 0x80];
        let mut f = [0u8; 12];
        Pcm::I24.to_backend(&i24, &mut f);
        assert_eq!(floats(&f), [0.5, -1.0 / 8_388_608.0, -1.0]);
        let mut back = [0u8; 9];
        Pcm::I24.to_app(&f, &mut back);
        assert_eq!(back, i24);
        assert_eq!(Pcm::I24.app_bytes(12), 9);

        let i32s: Vec<u8> = [i32::MIN, 1 << 30, 0]
            .iter()
            .flat_map(|v| v.to_le_bytes())
            .collect();
        Pcm::I32.to_backend(&i32s, &mut f);
        assert_eq!(floats(&f), [-1.0, 0.5, 0.0]);
        let mut back = [0u8; 12];
        Pcm::I32.to_app(&f, &mut back);
        assert_eq!(back[..], i32s[..]);
        // Full scale positive saturates.
        Pcm::I32.to_app(&1.0f32.to_le_bytes(), &mut back[..4]);
        assert_eq!(i32::from_le_bytes(back[..4].try_into().unwrap()), i32::MAX);
    }

    #[test]
    fn unspecified_is_float() {
        assert_eq!(Pcm::from_aaudio(0), Pcm::F32);
        assert_eq!(Pcm::from_aaudio(FORMAT_PCM_I16).encoding(), Encoding::S16);
        assert_eq!(Pcm::I24.aaudio(), FORMAT_PCM_I24_PACKED);
    }
}
