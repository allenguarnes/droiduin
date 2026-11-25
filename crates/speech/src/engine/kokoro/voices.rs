//! Kokoro's English voices and their style packs. A pack (`voices/<id>.bin`) is 510 style
//! vectors of 256 little-endian floats; synthesis uses the row for the chunk's token count.

use std::{fs, path::Path};

use super::model::STYLE_DIM;
use super::text::Accent;

/// One voice: `af_heart` is American (`a`), female (`f`); `bm_george` British, male.
pub(crate) struct Voice {
    pub(crate) id: &'static str,
    /// Kokoro's own overall grade for the voice (`VOICES.md`), `A` best.
    grade: &'static str,
    pub(crate) sha256: &'static str,
}

const fn v(id: &'static str, grade: &'static str, sha256: &'static str) -> Voice {
    Voice { id, grade, sha256 }
}

pub(crate) const PACK_ROWS: usize = 510;
pub(crate) const PACK_BYTES: u64 = (PACK_ROWS * STYLE_DIM * 4) as u64;

/// Every English voice of Kokoro-82M v1.0, best first within each accent.
pub(crate) const VOICES: &[Voice] = &[
    v(
        "af_heart",
        "A",
        "d583ccff3cdca2f7fae535cb998ac07e9fcb90f09737b9a41fa2734ec44a8f0b",
    ),
    v(
        "af_bella",
        "A-",
        "f69d836209b78eb8c66e75e3cda491e26ea838a3674257e9d4e5703cbaf55c8b",
    ),
    v(
        "af_nicole",
        "B-",
        "cd2191ab31b914ed7b318416b0e4440fdf392ddad9106a060819aa600a64f59a",
    ),
    v(
        "af_aoede",
        "C+",
        "4a004c33430762e2461eedb2013fad808ef4ab3121f5300f554476caf58d8361",
    ),
    v(
        "af_kore",
        "C+",
        "9be5221b6a941c04b561959b8ff0b06e809444dcc4ab7e75a7b23606f691819e",
    ),
    v(
        "af_sarah",
        "C+",
        "4409fbc125afabacc615d94db5398d847006a737b0247d6892b7a9a0007a2f0a",
    ),
    v(
        "af_alloy",
        "C",
        "c4a6b876047fd7fb472edf4ebd63cfac7c3b958a7cae7c106e8f038ca6308c45",
    ),
    v(
        "af_nova",
        "C",
        "18778272caa0d0eebaea251c35fd635f038434f9eee5e691d02a174bd328414f",
    ),
    v(
        "af_sky",
        "C-",
        "4435255c9744f3f31659e0d714ab7689bf65d9e77ec1cce060f083912614f0b9",
    ),
    v(
        "af_jessica",
        "D",
        "a240a5e3c15b43563d6e923bdca8ef5613a23471d9b77653694012435df23bd8",
    ),
    v(
        "af_river",
        "D",
        "00a2bcf82b1d86e8f19902ede58c65ccf6c0e43b44b7d74fad54e5d8933c9c30",
    ),
    v(
        "am_fenrir",
        "C+",
        "c27989f741f7ee34d273a39d8a595cc0837d35f5ced9a29b7cc162614616df43",
    ),
    v(
        "am_michael",
        "C+",
        "1d1f21dd8da39c30705cd4c75d039d265e9bc4a2a93ed09bc9e1b1225eb95ba1",
    ),
    v(
        "am_puck",
        "C+",
        "fcf73c989033e9233e0b98713eca600c8c74dcc1614b37009d5450ff4a2274a0",
    ),
    v(
        "am_echo",
        "D",
        "3968b92c3c4cd1c4416dbded36c13eaa388a90d5788d02a13e4d781f5f8cf3c3",
    ),
    v(
        "am_eric",
        "D",
        "e8b5be17edd1e3636901ce7598baafe2dc8dd8ff707a0c23bf9e461add7e2832",
    ),
    v(
        "am_liam",
        "D",
        "52403be32fd047c6a44517cb0bcd6b134f2a18baa73e70ef41651e0eab921ade",
    ),
    v(
        "am_onyx",
        "D",
        "da5d135b424164916d75a68ffb4c2abce3d7d5ccc82dd1ee6cf447ce286145e6",
    ),
    v(
        "am_santa",
        "D-",
        "61150cf726ab6c5ed7a99f90a304f91f5a72c00c592e89ec94e5df11c319227a",
    ),
    v(
        "am_adam",
        "F+",
        "162b035ed91cfc48b6046982184c645f72edcdd1b82843347f605d7bf7b15716",
    ),
    v(
        "bf_emma",
        "B-",
        "669fe0647f9dd04fcab92f1439a40eeb4c8b4ab1f82e4996fe3d918ce4a63b73",
    ),
    v(
        "bf_isabella",
        "C",
        "3754352c4aaa46d17f27654ab7518d65b62ad6163a0f55a5f4330c2da2c4e94f",
    ),
    v(
        "bf_alice",
        "D",
        "08afa6ba24da61ea5e8efa139e5aadc938d83f0a6da5a900adaf763ac1da5573",
    ),
    v(
        "bf_lily",
        "D",
        "5e0ee32ebe64a467124976b14e69590746f1c4ce41a12b587a50c862edfea335",
    ),
    v(
        "bm_george",
        "C",
        "c4b235a4c1f2cd3b939fed08b899ce9385638b763f7b73a59616c4fc9bd6c9bc",
    ),
    v(
        "bm_fable",
        "C",
        "f889083196807b4adb15e9204252165f503b8d33d3982e681c52443c49d798f1",
    ),
    v(
        "bm_lewis",
        "D+",
        "b8f671cef828c30e66fdf0b0756a76bba58f6bb3398cbbf27058642acbcedb97",
    ),
    v(
        "bm_daniel",
        "D",
        "6b3194bbceffb746733cbc22c8f593dd44e401a71d53895a2dca891bc595a1e8",
    ),
];

impl Voice {
    pub(crate) fn find(id: &str) -> Option<&'static Voice> {
        VOICES.iter().find(|v| v.id == id)
    }

    pub(crate) fn accent(&self) -> Accent {
        if self.id.starts_with('b') {
            Accent::British
        } else {
            Accent::American
        }
    }

    pub(crate) fn locale(&self) -> &'static str {
        match self.accent() {
            Accent::American => "en-US",
            Accent::British => "en-GB",
        }
    }

    /// `Voice.QUALITY_*` from the grade: A 500, B 400, C 300, D 200, F 100.
    pub(crate) fn quality(&self) -> u32 {
        match self.grade.as_bytes()[0] {
            b'A' => 500,
            b'B' => 400,
            b'C' => 300,
            b'D' => 200,
            _ => 100,
        }
    }

    /// Where the pack is, relative to the component version directory.
    pub(crate) fn file(&self) -> String {
        format!("voices/{}.bin", self.id)
    }
}

/// Reads a pack: `PACK_ROWS` × `STYLE_DIM` floats.
pub(crate) fn load_pack(path: &Path) -> Result<Vec<f32>, String> {
    let bytes = fs::read(path).map_err(|e| format!("{}: {e}", path.display()))?;
    if bytes.len() as u64 != PACK_BYTES {
        return Err(format!(
            "{}: {} bytes, expected {PACK_BYTES}",
            path.display(),
            bytes.len()
        ));
    }
    Ok(bytes
        .as_chunks::<4>()
        .0
        .iter()
        .map(|b| f32::from_le_bytes(*b))
        .collect())
}

/// The style vector for a chunk of `tokens` phoneme tokens.
pub(crate) fn style(pack: &[f32], tokens: usize) -> &[f32] {
    let row = tokens.min(PACK_ROWS - 1);
    &pack[row * STYLE_DIM..(row + 1) * STYLE_DIM]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn catalog() {
        assert_eq!(VOICES.len(), 28);
        let heart = Voice::find("af_heart").unwrap();
        assert_eq!((heart.locale(), heart.quality()), ("en-US", 500));
        let george = Voice::find("bm_george").unwrap();
        assert_eq!(
            (george.accent(), george.locale()),
            (Accent::British, "en-GB")
        );
        assert_eq!(george.file(), "voices/bm_george.bin");
        assert!(Voice::find("ff_siwis").is_none());
        assert!(
            VOICES
                .iter()
                .all(|v| v.sha256.len() == 64 && v.id.len() > 3)
        );
    }

    #[test]
    fn style_rows_follow_the_token_count() {
        let pack: Vec<f32> = (0..PACK_ROWS * STYLE_DIM)
            .map(|i| (i / STYLE_DIM) as f32)
            .collect();
        assert_eq!(style(&pack, 7)[0], 7.0);
        assert_eq!(style(&pack, 9999)[STYLE_DIM - 1], (PACK_ROWS - 1) as f32);
    }
}
