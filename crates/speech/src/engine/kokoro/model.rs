//! Kokoro-82M through ONNX Runtime: token ids + a 256-float style vector + speed in,
//! 24 kHz mono float PCM out. The runtime library is loaded at run time from the component.

use std::{path::Path, sync::OnceLock};

use ort::{
    environment::Environment,
    session::{Session, builder::GraphOptimizationLevel},
    value::Tensor,
};

pub(crate) const SAMPLE_RATE: u32 = 24_000;
pub(crate) const STYLE_DIM: usize = 256;

/// Kokoro's token id for a phoneme character (`vocab` in the model's `config.json`).
pub(crate) fn token_id(c: char) -> Option<i64> {
    Some(match c {
        ';' => 1,
        ':' => 2,
        ',' => 3,
        '.' => 4,
        '!' => 5,
        '?' => 6,
        '—' => 9,
        '…' => 10,
        '"' => 11,
        '(' => 12,
        ')' => 13,
        '“' => 14,
        '”' => 15,
        ' ' => 16,
        'A' => 24,
        'I' => 25,
        'O' => 31,
        'Q' => 33,
        'S' => 35,
        'T' => 36,
        'W' => 39,
        'Y' => 41,
        'ᵊ' => 42,
        'a'..='z' if c != 'g' => 43 + (c as i64 - 'a' as i64),
        'ɑ' => 69,
        'ɐ' => 70,
        'ɒ' => 71,
        'æ' => 72,
        'β' => 75,
        'ɔ' => 76,
        'ɕ' => 77,
        'ç' => 78,
        'ɖ' => 80,
        'ð' => 81,
        'ʤ' => 82,
        'ə' => 83,
        'ɚ' => 85,
        'ɛ' => 86,
        'ɜ' => 87,
        'ɟ' => 90,
        'ɡ' => 92,
        'ɥ' => 99,
        'ɨ' => 101,
        'ɪ' => 102,
        'ʝ' => 103,
        'ɯ' => 110,
        'ɰ' => 111,
        'ŋ' => 112,
        'ɳ' => 113,
        'ɲ' => 114,
        'ɴ' => 115,
        'ø' => 116,
        'ɸ' => 118,
        'θ' => 119,
        'œ' => 120,
        'ɹ' => 123,
        'ɾ' => 125,
        'ɻ' => 126,
        'ʁ' => 128,
        'ɽ' => 129,
        'ʂ' => 130,
        'ʃ' => 131,
        'ʈ' => 132,
        'ʧ' => 133,
        'ʊ' => 135,
        'ʋ' => 136,
        'ʌ' => 138,
        'ɣ' => 139,
        'ɤ' => 140,
        'χ' => 142,
        'ʎ' => 143,
        'ʒ' => 147,
        'ʔ' => 148,
        'ˈ' => 156,
        'ˌ' => 157,
        'ː' => 158,
        'ʰ' => 162,
        'ʲ' => 164,
        'ᵻ' => 177,
        _ => return None,
    })
}

/// The loaded network.
pub(crate) struct Model {
    session: Session,
}

/// Loads `libonnxruntime.so` once per process: later calls get the first library's
/// environment, whatever `library` they name.
fn runtime(library: &Path) -> Result<&'static Environment, String> {
    static ENV: OnceLock<Result<Environment, String>> = OnceLock::new();
    ENV.get_or_init(|| {
        ort::init_from(library)
            .map_err(|e| e.to_string())?
            .with_name("droiduin-speech")
            .build()
            .map_err(|e| e.to_string())
    })
    .as_ref()
    .map_err(|e| format!("{}: {e}", library.display()))
}

impl Model {
    pub(crate) fn load(library: &Path, model: &Path, threads: usize) -> Result<Model, String> {
        let env = runtime(library)?;
        let fail = |e: ort::Error| format!("{}: {e}", model.display());
        let session = Session::builder(env)
            .map_err(fail)?
            .with_optimization_level(GraphOptimizationLevel::Level3)
            .map_err(|e| fail(e.into()))?
            .with_intra_threads(threads)
            .map_err(|e| fail(e.into()))?
            .commit_from_file(model)
            .map_err(fail)?;
        Ok(Model { session })
    }

    /// Runs one chunk: `tokens` are phoneme ids without the boundary pads.
    pub(crate) fn infer(
        &mut self,
        tokens: &[i64],
        style: &[f32],
        speed: f32,
    ) -> Result<Vec<f32>, String> {
        let mut ids = Vec::with_capacity(tokens.len() + 2);
        ids.push(0);
        ids.extend_from_slice(tokens);
        ids.push(0);
        let ids = Tensor::from_array(([1, ids.len()], ids)).map_err(|e| e.to_string())?;
        let style =
            Tensor::from_array(([1, STYLE_DIM], style.to_vec())).map_err(|e| e.to_string())?;
        let speed = Tensor::from_array(([1], vec![speed])).map_err(|e| e.to_string())?;
        let outputs = self
            .session
            .run(ort::inputs!["input_ids" => ids, "style" => style, "speed" => speed])
            .map_err(|e| e.to_string())?;
        let (_, audio) = outputs[0]
            .try_extract_tensor::<f32>()
            .map_err(|e| e.to_string())?;
        Ok(audio.to_vec())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn vocabulary() {
        // From the model's tokenizer: `a` 43, `z` 68, no plain `g` (IPA `ɡ` is 92).
        assert_eq!(token_id('a'), Some(43));
        assert_eq!(token_id('h'), Some(50));
        assert_eq!(token_id('z'), Some(68));
        assert_eq!(token_id('g'), None);
        assert_eq!(token_id('ɡ'), Some(92));
        assert_eq!(token_id('ˈ'), Some(156));
        assert_eq!(token_id('Q'), Some(33));
        assert_eq!(token_id('#'), None);
    }
}
