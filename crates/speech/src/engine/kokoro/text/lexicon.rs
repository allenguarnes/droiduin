//! The pronunciation dictionary: CMUdict (ARPAbet, BSD-2-Clause, downloaded with the
//! component) and its conversion to Kokoro's phonemes, misaki's English phone set
//! (`EN_PHONES.md` in hexgrad/misaki): stress marks right before the vowel, diphthongs as one
//! letter (`A I O Q W Y`), `ʤ ʧ`, American flapped `ɾ`, British length `ː` and no `ɹ` before
//! a consonant. The conversion rules were tuned against misaki's own dictionaries (67% of
//! shared American words identical, 73% ignoring stress; British 49%/62%; most differences
//! are `ə` versus `ɪ` in unstressed syllables).

use std::collections::HashMap;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Accent {
    American,
    British,
}

/// Lowercase word to its ARPAbet pronunciation (`HH AH0 L OW1`).
pub(crate) struct Lexicon {
    words: HashMap<Box<str>, Box<str>>,
}

/// Words whose first CMUdict entry is the rarer reading: use entry `(2)` instead.
const SECOND_READING: &[&str] = &[
    "bass", "excuse", "lead", "live", "read", "record", "records", "subject", "tear", "tears",
    "use",
];

impl Lexicon {
    /// Parses `cmudict.dict`: `word PH ON ES`, alternates as `word(2) ...`, `#` comments.
    pub(crate) fn parse(text: &str) -> Lexicon {
        let mut words = HashMap::with_capacity(140_000);
        for line in text.lines() {
            let line = line.split('#').next().unwrap_or_default().trim();
            let Some((word, phones)) = line.split_once(' ') else {
                continue;
            };
            let phones = phones.trim();
            match word.split_once('(') {
                None => {
                    words.entry(word.into()).or_insert_with(|| phones.into());
                }
                Some((base, "2)")) if SECOND_READING.contains(&base) => {
                    words.insert(base.into(), phones.into());
                }
                Some(_) => {}
            }
        }
        Lexicon { words }
    }

    pub(crate) fn get(&self, word: &str) -> Option<&str> {
        self.words.get(word).map(|p| &**p)
    }

    pub(crate) fn contains(&self, word: &str) -> bool {
        self.words.contains_key(word)
    }
}

/// One converted phone: its symbol and, for vowels, the ARPAbet stress (0, 1, 2).
struct Phone {
    sym: &'static str,
    stress: Option<u8>,
}

fn is_vowel(base: &str) -> bool {
    matches!(
        base,
        "AA" | "AE"
            | "AH"
            | "AO"
            | "AW"
            | "AY"
            | "EH"
            | "ER"
            | "EY"
            | "IH"
            | "IY"
            | "OW"
            | "OY"
            | "UH"
            | "UW"
    )
}

fn consonant(base: &str) -> &'static str {
    match base {
        "B" => "b",
        "CH" => "ʧ",
        "D" => "d",
        "DH" => "ð",
        "F" => "f",
        "G" => "ɡ",
        "HH" => "h",
        "JH" => "ʤ",
        "K" => "k",
        "L" => "l",
        "M" => "m",
        "N" => "n",
        "NG" => "ŋ",
        "P" => "p",
        "R" => "ɹ",
        "S" => "s",
        "SH" => "ʃ",
        "T" => "t",
        "TH" => "θ",
        "V" => "v",
        "W" => "w",
        "Y" => "j",
        "Z" => "z",
        "ZH" => "ʒ",
        _ => "",
    }
}

fn split_stress(phone: &str) -> (&str, Option<u8>) {
    match phone.as_bytes().last() {
        Some(d @ b'0'..=b'2') => (&phone[..phone.len() - 1], Some(d - b'0')),
        _ => (phone, None),
    }
}

/// A British "LOT" `AO` (`dog`, `off`) rather than "THOUGHT" (`law`, `talk`), by spelling.
fn british_thought(word: &str, next: Option<&str>) -> bool {
    matches!(next, None | Some("R" | "L"))
        || [
            "aw", "au", "ough", "augh", "alk", "all", "or", "oar", "oor", "our", "wa",
        ]
        .iter()
        .any(|s| word.contains(s))
}

/// The vowel's symbol.
fn vowel(
    base: &str,
    stress: u8,
    at: usize,
    phones: &[&str],
    word: &str,
    accent: Accent,
) -> &'static str {
    let british = accent == Accent::British;
    let base_at = |i: usize| phones.get(i).map(|p| split_stress(p).0);
    let next = base_at(at + 1);
    let last = at + 1 == phones.len();
    match base {
        "AH" if stress == 0 => "ə",
        "AH" => "ʌ",
        "ER" if british => match (stress > 0, next.is_some_and(is_vowel)) {
            (true, true) => "ɜːɹ",
            (true, false) => "ɜː",
            (false, true) => "əɹ",
            (false, false) => "ə",
        },
        "ER" if stress > 0 => "ɜɹ",
        "ER" => "əɹ",
        "IH" if british => "ɪ",
        "IY" if british && stress == 0 && last => "i",
        "IY" if british && stress == 0 => "ɪ",
        "IY" if british => "iː",
        "AO" if british && british_thought(word, next) => "ɔː",
        "AO" if british => "ɒ",
        "AA" if british && next == Some("R") => "ɑː",
        "AA" if british => "ɒ",
        "AE" if british
            && stress > 0
            && word.contains('a')
            && !word.contains("au")
            && (matches!(next, Some("F" | "TH" | "S"))
                && !base_at(at + 2).is_some_and(is_vowel)
                || next == Some("N") && matches!(base_at(at + 2), Some("T" | "S" | "CH"))) =>
        {
            "ɑː"
        }
        "IH" if stress == 0 && next == Some("D") && at + 2 == phones.len() => "ᵻ",
        "IH" if stress == 0
            && matches!(
                next,
                Some("T" | "D" | "L" | "M" | "F" | "P" | "B" | "R" | "N" | "Z" | "S")
            ) =>
        {
            "ə"
        }
        "AE" | "EH" if stress == 0 && at == 0 => "ə",
        "AA" => "ɑ",
        "AE" if british => "a",
        "AE" => "æ",
        "AO" => "ɔ",
        "AW" => "W",
        "AY" => "I",
        "EH" => "ɛ",
        "EY" => "A",
        "IH" => "ɪ",
        "IY" => "i",
        "OW" if british => "Q",
        "OW" => "O",
        "OY" => "Y",
        "UH" => "ʊ",
        "UW" if british => "uː",
        "UW" => "u",
        _ => "",
    }
}

/// Converts an ARPAbet pronunciation of `word` (lowercase spelling, used for a few British
/// vowels and the yod) to Kokoro phonemes.
pub(crate) fn to_phonemes(arpabet: &str, word: &str, accent: Accent) -> String {
    let british = accent == Accent::British;
    let phones: Vec<&str> = arpabet.split_ascii_whitespace().collect();
    let mut out: Vec<Phone> = Vec::with_capacity(phones.len() + 2);
    for (at, phone) in phones.iter().enumerate() {
        let (base, stress) = split_stress(phone);
        if is_vowel(base) {
            let stress = stress.unwrap_or(0);
            let sym = vowel(base, stress, at, &phones, word, accent);
            // British yod: `tune` tjuːn, `new` njuː.
            if british
                && base == "UW"
                && out.last().is_some_and(|p| {
                    p.stress.is_none() && matches!(p.sym, "t" | "d" | "n" | "θ" | "s" | "z" | "l")
                })
                && (word.contains("ew")
                    || word.contains("eu")
                    || word.contains('u') && !word.contains("oo") && !word.contains("ou"))
            {
                out.push(Phone {
                    sym: "j",
                    stress: None,
                });
            }
            out.push(Phone {
                sym,
                stress: Some(stress),
            });
        } else {
            out.push(Phone {
                sym: consonant(base),
                stress: None,
            });
        }
    }
    let is_v = |p: &Phone| p.stress.is_some();
    let n = out.len();
    // American flap: `butter` bˈʌɾəɹ.
    if !british {
        for i in 1..n.saturating_sub(1) {
            if out[i].sym == "t"
                && (is_v(&out[i - 1]) || out[i - 1].sym == "ɹ" && i >= 2)
                && out[i + 1].stress == Some(0)
            {
                out[i].sym = "ɾ";
            }
        }
    }
    // Small schwa in final `-əl`, `-ən`: `pixel` pˈɪksᵊl, `listen` lˈɪsᵊn.
    if n >= 3 && out[n - 2].sym == "ə" && out[n - 2].stress == Some(0) {
        let prev = &out[n - 3];
        let syllabic = match out[n - 1].sym {
            "l" => !is_v(prev) && !matches!(prev.sym, "ɹ" | "j" | "w" | "l"),
            "n" if british => !is_v(prev) && !matches!(prev.sym, "ɹ" | "j" | "w" | "l" | "m" | "n"),
            "n" => matches!(prev.sym, "t" | "d" | "s" | "z" | "f" | "v" | "ɾ"),
            _ => false,
        };
        if syllabic {
            out[n - 2].sym = "ᵊ";
        }
    }
    // British: no `ɹ` unless a vowel follows (`car` kɑː, `near` nɪə, `hair` hɛː).
    if british {
        for i in 1..n {
            if out[i].sym == "ɹ" && is_v(&out[i - 1]) && !out.get(i + 1).is_some_and(is_v) {
                out[i].sym = match out[i - 1].sym {
                    "ɪ" | "ʊ" | "I" | "W" => "ə",
                    "ɛ" => "ː",
                    _ => "",
                };
            }
        }
    }
    // American `-es`/`-ed` after a sibilant or `t`/`d`: `boxes` bˈɑksᵻz.
    if !british && n >= 3 && matches!(out[n - 2].sym, "ɪ" | "ə") && out[n - 2].stress == Some(0) {
        let before = out[n - 3].sym;
        let reduced = match out[n - 1].sym {
            "z" => matches!(before, "s" | "z" | "ʃ" | "ʒ" | "ʧ" | "ʤ"),
            "d" => matches!(before, "t" | "d" | "ɾ"),
            _ => false,
        };
        if reduced {
            out[n - 2].sym = "ᵻ";
        }
    }
    let mut s = String::with_capacity(n * 3);
    for p in &out {
        match p.stress {
            Some(1) => s.push('ˈ'),
            Some(2) => s.push('ˌ'),
            _ => {}
        }
        s.push_str(p.sym);
    }
    s
}

#[cfg(test)]
mod tests {
    use super::*;

    const DICT: &str = "\
;;; comment-free sample
butter B AH1 T ER0
read R EH1 D
read(2) R IY1 D
tune T UW1 N
abc EY2 B IY2 S IY1 # abbrev
";

    #[test]
    fn parses_cmudict_with_preferred_readings() {
        let lex = Lexicon::parse(DICT);
        assert_eq!(lex.get("butter"), Some("B AH1 T ER0"));
        assert_eq!(lex.get("read"), Some("R IY1 D"));
        assert_eq!(lex.get("abc"), Some("EY2 B IY2 S IY1"));
        assert!(!lex.contains("read(2)"));
    }

    #[test]
    fn converts_to_misaki_phonemes() {
        let us = |a, w| to_phonemes(a, w, Accent::American);
        let gb = |a, w| to_phonemes(a, w, Accent::British);
        // Cases where misaki's gold dictionaries agree.
        assert_eq!(us("HH AH0 L OW1", "hello"), "həlˈO");
        assert_eq!(gb("HH AH0 L OW1", "hello"), "həlˈQ");
        assert_eq!(us("B AH1 T ER0", "butter"), "bˈʌɾəɹ");
        assert_eq!(gb("B AH1 T ER0", "butter"), "bˈʌtə");
        assert_eq!(us("W AO1 T ER0", "water"), "wˈɔɾəɹ");
        assert_eq!(gb("W AO1 T ER0", "water"), "wˈɔːtə");
        assert_eq!(us("P IH1 K S AH0 L", "pixel"), "pˈɪksᵊl");
        assert_eq!(us("L IH1 S AH0 N", "listen"), "lˈɪsᵊn");
        assert_eq!(us("B AA1 K S AH0 Z", "boxes"), "bˈɑksᵻz");
        assert_eq!(us("W AA1 N T IH0 D", "wanted"), "wˈɑntᵻd");
        assert_eq!(gb("K AA1 R", "car"), "kˈɑː");
        assert_eq!(gb("N IH1 R", "near"), "nˈɪə");
        assert_eq!(gb("HH EH1 R", "hair"), "hˈɛː");
        assert_eq!(gb("HH AA1 T", "hot"), "hˈɒt");
        assert_eq!(gb("B AE1 TH", "bath"), "bˈɑːθ");
        assert_eq!(gb("D AE1 N S", "dance"), "dˈɑːns");
        assert_eq!(gb("T UW1 N", "tune"), "tjˈuːn");
        assert_eq!(gb("N UW1", "new"), "njˈuː");
        assert_eq!(us("N UW1", "new"), "nˈu");
        assert_eq!(gb("N ER1 S", "nurse"), "nˈɜːs");
        assert_eq!(us("N ER1 S", "nurse"), "nˈɜɹs");
        assert_eq!(us("CH ER1 CH", "church"), "ʧˈɜɹʧ");
        assert_eq!(us("JH AH1 M P", "jump"), "ʤˈʌmp");
        assert_eq!(us("S IH1 NG IH0 NG", "singing"), "sˈɪŋɪŋ");
        assert_eq!(us("B OY1", "boy"), "bˈY");
        assert_eq!(us("HH AW1", "how"), "hˈW");
    }
}
