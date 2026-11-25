//! Word to phonemes: function words (reduced, context-dependent `the`/`to`/`a`), dictionary
//! lookup, suffixes on known stems (`-s`, `-ed`, `-ing`, `'s`), compounds of two known
//! words, acronyms spelled out, then letter-to-sound rules. The special cases, suffix rules
//! and stress handling follow misaki's `en.py` (hexgrad/misaki, Apache-2.0).

use std::sync::Arc;

use super::lexicon::{Accent, Lexicon, to_phonemes};
use super::lts;

/// Vowels of the phone set, for "does the next word start with a vowel".
const VOWELS: &str = "AIOQWYaiuæɑɒɔəɛɜɪʊʌᵻ";
const PRIMARY: char = 'ˈ';
const SECONDARY: char = 'ˌ';

/// Function words that are unstressed inside a phrase (misaki's gold dictionary has them
/// so), and ones that keep only a secondary stress.
const UNSTRESSED: &[&str] = &[
    "a", "am", "an", "and", "are", "as", "at", "be", "been", "by", "can", "could", "for", "from",
    "had", "has", "have", "he", "her", "his", "if", "in", "is", "it", "its", "my", "of", "or",
    "she", "than", "that", "the", "their", "there", "these", "they", "this", "those", "to", "was",
    "we", "were", "will", "with", "would", "you", "your",
];
const SECONDARY_ONLY: &[&str] = &[
    "but", "him", "how", "me", "not", "on", "shall", "should", "so", "some", "them", "up", "us",
    "what", "when", "where", "which", "who",
];

/// Letter names, for acronyms and single letters.
fn letter(c: char, accent: Accent) -> Option<&'static str> {
    Some(match c.to_ascii_lowercase() {
        'a' => "EY1",
        'b' => "B IY1",
        'c' => "S IY1",
        'd' => "D IY1",
        'e' => "IY1",
        'f' => "EH1 F",
        'g' => "JH IY1",
        'h' => "EY1 CH",
        'i' => "AY1",
        'j' => "JH EY1",
        'k' => "K EY1",
        'l' => "EH1 L",
        'm' => "EH1 M",
        'n' => "EH1 N",
        'o' => "OW1",
        'p' => "P IY1",
        'q' => "K Y UW1",
        'r' => "AA1 R",
        's' => "EH1 S",
        't' => "T IY1",
        'u' => "Y UW1",
        'v' => "V IY1",
        'w' => "D AH1 B AH0 L Y UW0",
        'x' => "EH1 K S",
        'y' => "W AY1",
        'z' if accent == Accent::British => "Z EH1 D",
        'z' => "Z IY1",
        _ => return None,
    })
}

pub(crate) struct G2p {
    lexicon: Arc<Lexicon>,
    accent: Accent,
}

/// Where a word sits, for the context-dependent function words.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Next {
    /// The next word starts with a vowel sound.
    Vowel,
    Consonant,
    /// Punctuation or the end follows: the word ends a phrase.
    End,
}

impl Next {
    pub(crate) fn of(phonemes: &str) -> Next {
        match phonemes.chars().find(|c| *c != PRIMARY && *c != SECONDARY) {
            Some(c) if VOWELS.contains(c) => Next::Vowel,
            Some(_) => Next::Consonant,
            None => Next::End,
        }
    }
}

impl G2p {
    pub(crate) fn new(lexicon: Arc<Lexicon>, accent: Accent) -> G2p {
        G2p { lexicon, accent }
    }

    pub(crate) fn accent(&self) -> Accent {
        self.accent
    }

    /// The phonemes of `word` (as written; case matters for acronyms and `I`).
    pub(crate) fn word(&self, word: &str, next: Next) -> String {
        let british = self.accent == Accent::British;
        let lower = word.to_lowercase();
        match (word, lower.as_str()) {
            ("I", _) => return "ˌI".into(),
            (_, "a") if word == "a" || next != Next::End => return "ɐ".into(),
            (_, "an") => return "ɐn".into(),
            (_, "the") => {
                return if next == Next::Vowel { "ði" } else { "ðə" }.into();
            }
            (_, "to") => {
                return match (next, british) {
                    (Next::Vowel, _) => "tʊ",
                    (Next::Consonant, _) => "tə",
                    (Next::End, false) => "tˈu",
                    (Next::End, true) => "tˈuː",
                }
                .into();
            }
            _ => {}
        }
        let mut ps = self.lookup(word, &lower);
        if next != Next::End {
            if UNSTRESSED.contains(&lower.as_str()) {
                ps.retain(|c| c != PRIMARY && c != SECONDARY);
            } else if SECONDARY_ONLY.contains(&lower.as_str()) {
                ps = ps.replace(PRIMARY, "ˌ");
            }
        }
        ps
    }

    fn convert(&self, arpabet: &str, word: &str) -> String {
        to_phonemes(arpabet, word, self.accent)
    }

    fn known(&self, word: &str) -> Option<String> {
        self.lexicon.get(word).map(|a| self.convert(a, word))
    }

    fn lookup(&self, word: &str, lower: &str) -> String {
        let all_caps =
            word.chars().any(char::is_alphabetic) && !word.chars().any(char::is_lowercase);
        // Short all-caps words the dictionary doesn't know are acronyms: `NASA` is known.
        if all_caps
            && word.chars().count() > 1
            && (!self.lexicon.contains(lower)
                || word.chars().count() <= 3 && !has_vowel_letter(lower))
        {
            return self.spell(lower);
        }
        if word.chars().count() == 1 && word.chars().all(char::is_alphabetic) {
            return self.spell(lower);
        }
        if let Some(ps) = self.known(lower) {
            return ps;
        }
        if let Some(ps) = self.suffixed(lower) {
            return ps;
        }
        // camelCase and PascalCase: `iPhone`, `JavaScript`.
        let parts = case_parts(word);
        if parts.len() > 1 {
            return parts
                .iter()
                .map(|p| self.lookup(p, &p.to_lowercase()))
                .collect::<Vec<_>>()
                .join(" ");
        }
        if let Some(ps) = self.compound(lower) {
            return ps;
        }
        // An unknown word's possessive: `Droiduin's`.
        if let Some(stem) = lower.strip_suffix("'s")
            && !stem.is_empty()
        {
            let ps = self.lookup(&word[..stem.len()], stem);
            return plural_s(&ps, self.accent == Accent::British);
        }
        let letters: String = lower.chars().filter(|c| *c != '\'').collect();
        if let Some(a) = lts::arpabet(&letters) {
            return self.convert(&a, &letters);
        }
        self.spell(&letters)
    }

    /// Letter by letter, the last letter stressed: `FBI` ˌɛfˌbiˈI.
    fn spell(&self, word: &str) -> String {
        let mut ps: String = word
            .chars()
            .filter_map(|c| letter(c, self.accent))
            .map(|a| self.convert(a, "").replace(PRIMARY, "ˌ"))
            .collect();
        if let Some(i) = ps.rfind(SECONDARY) {
            ps.replace_range(i..i + SECONDARY.len_utf8(), "ˈ");
        }
        ps
    }

    /// `-s`, `'s`, `-ed`, `-ing` on a known stem.
    fn suffixed(&self, w: &str) -> Option<String> {
        let british = self.accent == Accent::British;
        let n = w.len();
        if !w.is_ascii() {
            return None;
        }
        if n >= 3 && w.ends_with('s') {
            let stem = if w.ends_with("'s") {
                Some(&w[..n - 2])
            } else if !w.ends_with("ss") && self.lexicon.contains(&w[..n - 1]) {
                Some(&w[..n - 1])
            } else if n > 4
                && w.ends_with("es")
                && !w.ends_with("ies")
                && self.lexicon.contains(&w[..n - 2])
            {
                Some(&w[..n - 2])
            } else {
                None
            };
            if let Some(stem) = stem.and_then(|s| self.known(s)) {
                return Some(plural_s(&stem, british));
            }
            if n > 4 && w.ends_with("ies") {
                let stem = format!("{}y", &w[..n - 3]);
                if let Some(stem) = self.known(&stem) {
                    return Some(plural_s(&stem, british));
                }
            }
        }
        if n >= 4 && w.ends_with('d') {
            let stem = if !w.ends_with("dd") && self.lexicon.contains(&w[..n - 1]) {
                Some(&w[..n - 1])
            } else if n > 4
                && w.ends_with("ed")
                && !w.ends_with("eed")
                && self.lexicon.contains(&w[..n - 2])
            {
                Some(&w[..n - 2])
            } else if n > 5
                && w.ends_with("ed")
                && doubled(&w[..n - 2])
                && self.lexicon.contains(&w[..n - 3])
            {
                Some(&w[..n - 3])
            } else {
                None
            };
            if let Some(stem) = stem.and_then(|s| self.known(s)) {
                return Some(past_ed(&stem, british));
            }
        }
        if n >= 5 && w.ends_with("ing") {
            let base = &w[..n - 3];
            let with_e = format!("{base}e");
            let stem = if n > 5 && self.lexicon.contains(base) {
                self.known(base)
            } else if self.lexicon.contains(&with_e) {
                self.known(&with_e)
            } else if n > 5 && doubled(base) {
                self.known(&base[..base.len() - 1])
            } else {
                None
            };
            if let Some(stem) = stem {
                return Some(present_ing(&stem, british));
            }
        }
        None
    }

    /// Two known words: `doorbellpush` → `doorbell` + `push`, the second stress secondary.
    fn compound(&self, w: &str) -> Option<String> {
        if w.len() < 6 || !w.is_ascii() {
            return None;
        }
        (3..=w.len() - 3).rev().find_map(|cut| {
            let (a, b) = w.split_at(cut);
            let a = self.known(a)?;
            let b = self.known(b).or_else(|| self.suffixed(b))?;
            Some(format!("{a}{}", b.replace(PRIMARY, "ˌ")))
        })
    }
}

fn has_vowel_letter(w: &str) -> bool {
    w.chars().any(|c| "aeiouy".contains(c))
}

fn doubled(stem: &str) -> bool {
    let b = stem.as_bytes();
    b.len() >= 2 && b[b.len() - 1] == b[b.len() - 2] && b"bdgklmnprstvz".contains(&b[b.len() - 1])
}

/// Splits `iPhone` into `i`, `Phone`; `JavaScript` into `Java`, `Script`.
fn case_parts(word: &str) -> Vec<&str> {
    let mut parts = Vec::new();
    let mut start = 0;
    let mut prev_lower = false;
    for (i, c) in word.char_indices() {
        if c.is_uppercase() && prev_lower {
            parts.push(&word[start..i]);
            start = i;
        }
        prev_lower = c.is_lowercase();
    }
    parts.push(&word[start..]);
    parts
}

/// The `-s` ending after `stem` (misaki `_s`).
fn plural_s(stem: &str, british: bool) -> String {
    match stem.chars().last() {
        Some('p' | 't' | 'k' | 'f' | 'θ') => format!("{stem}s"),
        Some('s' | 'z' | 'ʃ' | 'ʒ' | 'ʧ' | 'ʤ') => {
            format!("{stem}{}z", if british { 'ɪ' } else { 'ᵻ' })
        }
        _ => format!("{stem}z"),
    }
}

/// The `-ed` ending (misaki `_ed`), with the American flap: `wanted`, `waited` wˈAɾᵻd.
fn past_ed(stem: &str, british: bool) -> String {
    let mut chars = stem.chars().rev();
    let (last, before) = (chars.next(), chars.next());
    match last {
        Some('p' | 'k' | 'f' | 'θ' | 'ʃ' | 's' | 'ʧ') => format!("{stem}t"),
        Some('d') => format!("{stem}{}d", if british { 'ɪ' } else { 'ᵻ' }),
        Some('t') if british => format!("{stem}ɪd"),
        Some('t') if before.is_some_and(|c| "AIOWYiuæɑəɛɪɹʊʌ".contains(c)) => {
            format!("{}ɾᵻd", &stem[..stem.len() - 1])
        }
        Some('t') => format!("{stem}ᵻd"),
        _ => format!("{stem}d"),
    }
}

/// The `-ing` ending (misaki `_ing`), with the American flap: `waiting` wˈAɾɪŋ.
fn present_ing(stem: &str, british: bool) -> String {
    let mut chars = stem.chars().rev();
    let (last, before) = (chars.next(), chars.next());
    if !british && last == Some('t') && before.is_some_and(|c| "AIOWYiuæɑəɛɪɹʊʌ".contains(c))
    {
        return format!("{}ɾɪŋ", &stem[..stem.len() - 1]);
    }
    format!("{stem}ɪŋ")
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// A small dictionary in CMUdict format, enough for the tests here and in `text`.
    pub(crate) const DICT: &str = "\
hello HH AH0 L OW1
world W ER1 L D
the DH AH0
a AH0
an AE1 N
apple AE1 P AH0 L
to T UW1
go G OW1
of AH1 V
and AH0 N D
want W AA1 N T
wait W EY1 T
walk W AO1 K
box B AA1 K S
cat K AE1 T
dog D AO1 G
door D AO1 R
bell B EH1 L
doorbell D AO1 R B EH2 L
push P UH1 SH
run R AH1 N
make M EY1 K
phone F OW1 N
java JH AA1 V AH0
script S K R IH1 P T
nasa N AE1 S AH0
is IH1 Z
it IH1 T
this DH IH1 S
read R EH1 D
read(2) R IY1 D
";

    fn g2p(accent: Accent) -> G2p {
        G2p::new(Arc::new(Lexicon::parse(DICT)), accent)
    }

    #[test]
    fn golden_words() {
        let us = g2p(Accent::American);
        let c = Next::Consonant;
        for (word, want) in [
            ("hello", "həlˈO"),
            ("Hello", "həlˈO"),
            ("world", "wˈɜɹld"),
            ("read", "ɹˈid"),
            // Suffixes on known stems.
            ("cats", "kˈæts"),
            ("dogs", "dˈɔɡz"),
            ("boxes", "bˈɑksᵻz"),
            ("cat's", "kˈæts"),
            ("wanted", "wˈɑntᵻd"),
            ("waited", "wˈAɾᵻd"),
            ("walked", "wˈɔkt"),
            ("waiting", "wˈAɾɪŋ"),
            ("making", "mˈAkɪŋ"),
            ("running", "ɹˈʌnɪŋ"),
            // Compounds, camelCase, acronyms, letters.
            ("doorbellpush", "dˈɔɹbˌɛlpˌʊʃ"),
            ("JavaScript", "ʤˈɑvə skɹˈɪpt"),
            ("NASA", "nˈæsə"),
            ("FBI", "ˌɛfbˌiˈI"),
            ("x", "ˈɛks"),
        ] {
            assert_eq!(us.word(word, c), want, "{word}");
        }
        let gb = g2p(Accent::British);
        assert_eq!(gb.word("hello", c), "həlˈQ");
        assert_eq!(gb.word("ZZ", c), "zˌɛdzˈɛd");
        assert_eq!(gb.word("boxes", c), "bˈɒksɪz");
    }

    #[test]
    fn function_words_follow_their_context() {
        let us = g2p(Accent::American);
        assert_eq!(us.word("the", Next::Consonant), "ðə");
        assert_eq!(us.word("the", Next::Vowel), "ði");
        assert_eq!(us.word("to", Next::Consonant), "tə");
        assert_eq!(us.word("to", Next::Vowel), "tʊ");
        assert_eq!(us.word("to", Next::End), "tˈu");
        assert_eq!(us.word("a", Next::Consonant), "ɐ");
        assert_eq!(us.word("an", Next::Vowel), "ɐn");
        assert_eq!(us.word("I", Next::Consonant), "ˌI");
        // Unstressed inside a phrase, stressed at its end.
        assert_eq!(us.word("is", Next::Consonant), "ɪz");
        assert_eq!(us.word("is", Next::End), "ˈɪz");
        assert_eq!(us.word("of", Next::Consonant), "ʌv");
        assert_eq!(Next::of("ˈæpᵊl"), Next::Vowel);
        assert_eq!(Next::of("ɡˈO"), Next::Consonant);
    }

    #[test]
    fn unknown_words_use_letter_to_sound() {
        let us = g2p(Accent::American);
        assert_eq!(us.word("snake", Next::Consonant), "snˈAk");
        assert_eq!(us.word("blint", Next::Consonant), "blˈɪnt");
        assert_eq!(us.word("Blint's", Next::Consonant), "blˈɪnts");
        assert_eq!(us.word("O'Blint", Next::Consonant), "ˈɑblənt");
    }
}
