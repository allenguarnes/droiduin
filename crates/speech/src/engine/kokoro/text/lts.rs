//! Letter-to-sound rules for words the dictionary doesn't know (mostly names and rare
//! words): context-sensitive spelling rules in the style of the NRL rules (Elovitz et al.,
//! 1976), written for this crate, giving ARPAbet; then a simple stress guess and vowel
//! reduction. A fallback, not a pronouncing dictionary: expect rough results.

/// `left` and `right` are context patterns around `mid`, matched outward from it:
/// a letter matches itself; ` ` a word boundary; `#` one or more vowels; `:` zero or more
/// consonants; `^` one consonant; `+` one of `e i y`; `.` a voiced consonant
/// (`b d g j l m n r v w z`); `%` a suffix (`e es ed er ing ely en`) ending the word.
struct Rule {
    left: &'static str,
    mid: &'static str,
    right: &'static str,
    out: &'static str,
}

const fn r(left: &'static str, mid: &'static str, right: &'static str, out: &'static str) -> Rule {
    Rule {
        left,
        mid,
        right,
        out,
    }
}

/// Tried in order; the first match wins. Longer spellings come before shorter ones.
const RULES: &[Rule] = &[
    // a
    r("", "aught", "", "AO T"),
    r("", "augh", "", "AE F"),
    r("", "air", "", "EH R"),
    r("", "are", " ", "AA R"),
    r("", "ar", "#", "EH R"),
    r("", "ar", "", "AA R"),
    r("", "ai", "", "EY"),
    r("", "ay", "", "EY"),
    r("", "au", "", "AO"),
    r("", "aw", "", "AO"),
    r("", "all", "", "AO L"),
    r("", "alk", "", "AO K"),
    r("", "a", "tion", "EY"),
    r("", "a", "^%", "EY"),
    r("", "a", "^e ", "EY"),
    r(" ", "a", " ", "AH"),
    r("", "a", " ", "AH"),
    r("", "a", "", "AE"),
    // b
    r("m", "b", " ", ""),
    r("", "bb", "", "B"),
    r("", "b", "", "B"),
    // c
    r("", "cious", "", "SH AH S"),
    r("", "cial", "", "SH AH L"),
    r("", "cia", "", "SH AH"),
    r("", "ch", "", "CH"),
    r("", "ck", "", "K"),
    r("", "cc", "+", "K S"),
    r("", "cc", "", "K"),
    r("", "c", "+", "S"),
    r("", "c", "", "K"),
    // d
    r("", "dg", "", "JH"),
    r("", "dd", "", "D"),
    r("", "d", "", "D"),
    // e
    r("#:", "e", " ", ""),
    r("", "e", " ", "IY"),
    r("x", "es", " ", "IH Z"),
    r("s", "es", " ", "IH Z"),
    r("z", "es", " ", "IH Z"),
    r("ch", "es", " ", "IH Z"),
    r("sh", "es", " ", "IH Z"),
    r("c", "es", " ", "IH Z"),
    r("g", "es", " ", "IH Z"),
    r("#:", "es", " ", "Z"),
    r("t", "ed", " ", "IH D"),
    r("d", "ed", " ", "IH D"),
    r("p", "ed", " ", "T"),
    r("k", "ed", " ", "T"),
    r("s", "ed", " ", "T"),
    r("x", "ed", " ", "T"),
    r("ch", "ed", " ", "T"),
    r("sh", "ed", " ", "T"),
    r("#:", "ed", " ", "D"),
    r("", "eau", "", "OW"),
    r("", "ee", "", "IY"),
    r("", "ea", "", "IY"),
    r("", "ei", "", "IY"),
    r("", "ey", " ", "IY"),
    r("", "ey", "", "EY"),
    r("", "ew", "", "UW"),
    r("", "eu", "", "UW"),
    r("", "er", "#", "EH R"),
    r("", "er", "", "ER"),
    r("", "e", "^e ", "IY"),
    r("", "e", "", "EH"),
    // f
    r("", "ff", "", "F"),
    r("", "f", "", "F"),
    // g
    r(" ", "gn", "", "N"),
    r("", "gn", " ", "N"),
    r(" ", "gh", "", "G"),
    r("", "gh", "", ""),
    r("", "gg", "", "G"),
    r("", "g", "+", "JH"),
    r("", "g", "", "G"),
    // h
    r("", "h", "#", "HH"),
    r("", "h", "", ""),
    // i
    r("", "igh", "", "AY"),
    r("", "ild", " ", "AY L D"),
    r("", "ind", " ", "AY N D"),
    r("#:", "ie", " ", "IY"),
    r("", "ie", " ", "AY"),
    r("", "ie", "", "IY"),
    r("", "ir", "", "ER"),
    r("", "i", "^%", "AY"),
    r("", "i", "^e ", "AY"),
    r("", "i", "a", "IY"),
    r("", "i", "o", "IY"),
    r("", "i", "", "IH"),
    // j k l m n
    r("", "j", "", "JH"),
    r(" ", "kn", "", "N"),
    r("", "k", "", "K"),
    r("^", "le", " ", "AH L"),
    r("", "ll", "", "L"),
    r("", "l", "", "L"),
    r("", "mm", "", "M"),
    r("", "m", "", "M"),
    r("", "ng", "", "NG"),
    r("", "nn", "", "N"),
    r("", "n", "k", "NG"),
    r("", "n", "", "N"),
    // o
    r("", "ought", "", "AO T"),
    r("", "ough", "", "OW"),
    r("", "ould", "", "UH D"),
    r("", "ous", " ", "AH S"),
    r("", "oo", "k", "UH"),
    r("", "oo", "", "UW"),
    r("", "ou", "", "AW"),
    r("", "ow", " ", "OW"),
    r("", "ow", "", "AW"),
    r("", "oy", "", "OY"),
    r("", "oi", "", "OY"),
    r("", "oa", "", "OW"),
    r("", "oe", " ", "OW"),
    r("", "or", "", "AO R"),
    r("", "o", "^%", "OW"),
    r("", "o", "^e ", "OW"),
    r("", "o", "ld", "OW"),
    // Open syllables in names and borrowed words: `Kokoro`, `Toyota`.
    r("", "o", "^#", "OW"),
    r("", "o", " ", "OW"),
    r("", "o", "", "AA"),
    // p q r s
    r("", "ph", "", "F"),
    r("", "pp", "", "P"),
    r("", "p", "", "P"),
    r("", "qu", "", "K W"),
    r("", "q", "", "K"),
    r("", "rh", "", "R"),
    r("", "rr", "", "R"),
    r("", "r", "", "R"),
    r("#", "sion", "", "ZH AH N"),
    r("", "sion", "", "SH AH N"),
    r("", "sh", "", "SH"),
    r("", "ss", "", "S"),
    r("#", "s", "#", "Z"),
    r(".", "s", " ", "Z"),
    r("", "s", "", "S"),
    // t
    r("", "tion", "", "SH AH N"),
    r("", "tial", "", "SH AH L"),
    r("", "tious", "", "SH AH S"),
    r("", "tia", "", "SH AH"),
    r("", "ture", "", "CH ER"),
    r("", "tch", "", "CH"),
    r("", "th", "", "TH"),
    r("", "tt", "", "T"),
    r("", "t", "", "T"),
    // u
    r("", "ur", "", "ER"),
    r("", "ue", " ", "UW"),
    r("", "ui", "", "UW"),
    r("", "u", "^%", "UW"),
    r("", "u", "^e ", "UW"),
    r("", "u", "", "AH"),
    // v w x y z
    r("", "v", "", "V"),
    r("", "wh", "", "W"),
    r(" ", "wr", "", "R"),
    r("", "w", "", "W"),
    r(" ", "x", "", "Z"),
    r("", "x", "", "K S"),
    r(" ", "y", "#", "Y"),
    r("#:", "y", " ", "IY"),
    r("", "y", " ", "AY"),
    r("", "y", "#", "Y"),
    r("", "y", "", "IH"),
    r("", "zz", "", "Z"),
    r("", "z", "", "Z"),
];

fn is_vowel(c: u8) -> bool {
    matches!(c, b'a' | b'e' | b'i' | b'o' | b'u')
}

fn is_consonant(c: u8) -> bool {
    c.is_ascii_lowercase() && !is_vowel(c)
}

/// Matches `pattern` forward from `at`; returns where it ended.
fn match_right(word: &[u8], pattern: &[u8], mut at: usize) -> Option<usize> {
    let mut p = 0;
    while p < pattern.len() {
        let c = word.get(at).copied();
        match pattern[p] {
            b' ' => {
                if c.is_some() {
                    return None;
                }
            }
            b'#' => {
                if !c.is_some_and(is_vowel) {
                    return None;
                }
                while word.get(at + 1).copied().is_some_and(is_vowel) {
                    at += 1;
                }
                at += 1;
                p += 1;
                continue;
            }
            b':' => {
                while word.get(at).copied().is_some_and(is_consonant) {
                    at += 1;
                }
                p += 1;
                continue;
            }
            b'^' => {
                if !c.is_some_and(is_consonant) {
                    return None;
                }
            }
            b'+' => {
                if !matches!(c, Some(b'e' | b'i' | b'y')) {
                    return None;
                }
            }
            b'.' => {
                if !matches!(
                    c,
                    Some(
                        b'b' | b'd' | b'g' | b'j' | b'l' | b'm' | b'n' | b'r' | b'v' | b'w' | b'z'
                    )
                ) {
                    return None;
                }
            }
            b'%' => {
                let rest = &word[at.min(word.len())..];
                return [&b"e"[..], b"es", b"ed", b"er", b"ing", b"ely", b"en"]
                    .contains(&rest)
                    .then_some(word.len());
            }
            l => {
                if c != Some(l) {
                    return None;
                }
            }
        }
        at += 1;
        p += 1;
    }
    Some(at)
}

/// Matches `pattern` backward from just before `at` (the pattern is read right to left).
fn match_left(word: &[u8], pattern: &[u8], at: usize) -> bool {
    let mut pos = at as isize - 1;
    for &pc in pattern.iter().rev() {
        let c = (pos >= 0).then(|| word[pos as usize]);
        match pc {
            b' ' => {
                if c.is_some() {
                    return false;
                }
                continue;
            }
            b'#' => {
                if !c.is_some_and(is_vowel) {
                    return false;
                }
                while pos > 0 && is_vowel(word[pos as usize - 1]) {
                    pos -= 1;
                }
            }
            b':' => {
                while pos >= 0 && is_consonant(word[pos as usize]) {
                    pos -= 1;
                }
                continue;
            }
            b'^' => {
                if !c.is_some_and(is_consonant) {
                    return false;
                }
            }
            b'+' => {
                if !matches!(c, Some(b'e' | b'i' | b'y')) {
                    return false;
                }
            }
            b'.' => {
                if !matches!(
                    c,
                    Some(
                        b'b' | b'd' | b'g' | b'j' | b'l' | b'm' | b'n' | b'r' | b'v' | b'w' | b'z'
                    )
                ) {
                    return false;
                }
            }
            l => {
                if c != Some(l) {
                    return false;
                }
            }
        }
        pos -= 1;
    }
    true
}

const SUFFIX_STRESS: &[&str] = &["tion", "sion", "ic", "ical", "ity", "ian", "ial", "ious"];
const UNSTRESSED_PREFIXES: &[&str] = &["be", "de", "re", "con", "com", "ex"];

/// ARPAbet for a lowercase ASCII word, with stress digits. `None` for other words.
pub(crate) fn arpabet(word: &str) -> Option<String> {
    if word.is_empty() || !word.bytes().all(|c| c.is_ascii_lowercase()) {
        return None;
    }
    let w = word.as_bytes();
    // Each phone with the byte offset of the letters it came from.
    let mut phones: Vec<(&str, usize)> = Vec::with_capacity(w.len());
    let mut at = 0;
    while at < w.len() {
        let rule = RULES.iter().find(|r| {
            let mid = r.mid.as_bytes();
            w[at..].starts_with(mid)
                && match_left(w, r.left.as_bytes(), at)
                && match_right(w, r.right.as_bytes(), at + mid.len()).is_some()
        });
        match rule {
            Some(rule) => {
                phones.extend(
                    rule.out
                        .split(' ')
                        .filter(|p| !p.is_empty())
                        .map(|p| (p, at)),
                );
                at += rule.mid.len();
            }
            None => at += 1,
        }
    }
    let vowels: Vec<usize> = (0..phones.len())
        .filter(|&i| {
            matches!(
                phones[i].0,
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
        })
        .collect();
    if vowels.is_empty() {
        return None;
    }
    // Stress: before a stress-attracting suffix, after an unstressed prefix, else first.
    let suffix_start = SUFFIX_STRESS
        .iter()
        .find(|s| word.ends_with(*s) && word.len() > s.len() + 1)
        .map(|s| word.len() - s.len());
    let stressed = match suffix_start {
        Some(start) => vowels
            .iter()
            .rev()
            .copied()
            .find(|&v| phones[v].1 < start)
            .unwrap_or(vowels[0]),
        None if vowels.len() > 2 && UNSTRESSED_PREFIXES.iter().any(|p| word.starts_with(p)) => {
            vowels[1]
        }
        None => vowels[0],
    };
    let mut out = String::with_capacity(phones.len() * 4);
    for (i, &(p, _)) in phones.iter().enumerate() {
        if !out.is_empty() {
            out.push(' ');
        }
        if vowels.contains(&i) {
            if i == stressed {
                out.push_str(p);
                out.push('1');
            } else {
                // Unstressed vowels reduce, as in English.
                let reduced = match p {
                    "AE" | "AA" | "AO" | "AH" | "EH" | "UH" => "AH",
                    v => v,
                };
                out.push_str(reduced);
                out.push('0');
            }
        } else {
            out.push_str(p);
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn spells_out_plausible_pronunciations() {
        assert_eq!(arpabet("kokoro").as_deref(), Some("K OW1 K AH0 R OW0"));
        assert_eq!(arpabet("blint").as_deref(), Some("B L IH1 N T"));
        assert_eq!(arpabet("snake").as_deref(), Some("S N EY1 K"));
        assert_eq!(arpabet("phish").as_deref(), Some("F IH1 SH"));
        assert_eq!(arpabet("zorbing").as_deref(), Some("Z AO1 R B IH0 NG"));
        assert_eq!(
            arpabet("glorbation").as_deref(),
            Some("G L AH0 R B EY1 SH AH0 N")
        );
        assert_eq!(arpabet("night").as_deref(), Some("N AY1 T"));
        assert_eq!(arpabet("café"), None);
        assert_eq!(arpabet("brr").as_deref(), None);
    }
}
