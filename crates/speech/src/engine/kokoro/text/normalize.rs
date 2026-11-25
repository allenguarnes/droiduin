//! Text normalization: turns written text into words to pronounce and the punctuation
//! Kokoro understands, each carrying the byte range of the source text it came from (for
//! range events). Handles numbers (cardinals, decimals, ordinals, years, decades, ranges,
//! times, negative numbers, percentages), currency, dates (ISO and numeric, in the accent's
//! order), common abbreviations and titles, units, symbols, URLs and email addresses.

use std::ops::Range;

use super::lexicon::Accent;
use super::numbers::{
    MONTHS, cardinal_or_digits, date, digits, fraction, integer, money, ordinal, plural, time,
};

#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Kind {
    /// A word as written (case kept), digits already spelled out.
    Word(String),
    /// One of Kokoro's punctuation tokens: `, . ! ? ; : — … ( ) “ ”`.
    Punct(char),
    /// A paragraph break: ends the sentence.
    Break,
}

#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Token {
    pub(crate) kind: Kind,
    /// Byte range in the source text.
    pub(crate) span: Range<usize>,
}

/// `(written lowercase, spoken, may end a sentence)`. Titles never end one.
const ABBREVIATIONS: &[(&str, &str, bool)] = &[
    ("mr.", "mister", false),
    ("mrs.", "missus", false),
    ("ms.", "miz", false),
    ("dr.", "doctor", false),
    ("prof.", "professor", false),
    ("mt.", "mount", false),
    ("jr.", "junior", true),
    ("sr.", "senior", true),
    ("vs.", "versus", false),
    ("vs", "versus", false),
    ("etc.", "et cetera", true),
    ("e.g.", "for example", false),
    ("i.e.", "that is", false),
    ("approx.", "approximately", false),
    ("dept.", "department", true),
    ("inc.", "incorporated", true),
    ("ltd.", "limited", true),
    ("a.m.", "a m", true),
    ("p.m.", "p m", true),
    ("jan.", "January", false),
    ("feb.", "February", false),
    ("mar.", "March", false),
    ("apr.", "April", false),
    ("jun.", "June", false),
    ("jul.", "July", false),
    ("aug.", "August", false),
    ("sep.", "September", false),
    ("sept.", "September", false),
    ("oct.", "October", false),
    ("nov.", "November", false),
    ("dec.", "December", false),
];

/// Units after a number: `(written, singular, plural)`. Case-sensitive (`mb` vs `MB`).
const UNITS: &[(&str, &str, &str)] = &[
    ("km", "kilometer", "kilometers"),
    ("km/h", "kilometer per hour", "kilometers per hour"),
    ("kg", "kilogram", "kilograms"),
    ("g", "gram", "grams"),
    ("cm", "centimeter", "centimeters"),
    ("mm", "millimeter", "millimeters"),
    ("mph", "mile per hour", "miles per hour"),
    ("ms", "millisecond", "milliseconds"),
    ("KB", "kilobyte", "kilobytes"),
    ("MB", "megabyte", "megabytes"),
    ("GB", "gigabyte", "gigabytes"),
    ("TB", "terabyte", "terabytes"),
    ("°C", "degree Celsius", "degrees Celsius"),
    ("°F", "degree Fahrenheit", "degrees Fahrenheit"),
    ("°", "degree", "degrees"),
    ("x", "times", "times"),
];

const SYMBOLS: &[(char, &str)] = &[
    ('&', "and"),
    ('+', "plus"),
    ('@', "at"),
    ('%', "percent"),
    ('=', "equals"),
    ('#', "number"),
    ('°', "degrees"),
    ('×', "times"),
];

fn month(name: &str) -> bool {
    let name = name.trim_end_matches('.');
    MONTHS.iter().any(|m| {
        m.eq_ignore_ascii_case(name) || name.len() == 3 && m[..3].eq_ignore_ascii_case(name)
    })
}

/// Splits `text` into tokens.
pub(crate) fn normalize(text: &str, accent: Accent) -> Vec<Token> {
    let chunks = chunks(text);
    let mut n = Normalizer {
        text,
        accent,
        out: Vec::with_capacity(chunks.len() * 2),
        pending_unit: None,
    };
    let mut i = 0;
    while i < chunks.len() {
        let c = &chunks[i];
        if c.paragraph_before && !n.out.is_empty() {
            n.out.push(Token {
                kind: Kind::Break,
                span: c.span.start..c.span.start,
            });
        }
        let prev = i.checked_sub(1).map(|j| chunks[j].core(text));
        let next = chunks.get(i + 1).map(|c| c.core(text));
        let consumed = n.chunk(c, prev, next);
        // A chunk read as part of this one (`pm.` after `3:30`) keeps its punctuation.
        for j in i + 1..=i + consumed {
            let after = chunks.get(j + 1).map(|c| c.core(text));
            n.tail(&chunks[j], after);
        }
        i += 1 + consumed;
    }
    n.out
}

/// A whitespace-separated piece of the text.
struct Chunk {
    span: Range<usize>,
    paragraph_before: bool,
}

impl Chunk {
    /// The chunk without surrounding punctuation, for context checks.
    fn core<'t>(&self, text: &'t str) -> &'t str {
        let s = &text[self.span.clone()];
        s.trim_matches(|c: char| !c.is_alphanumeric() && c != '$' && c != '£' && c != '€')
    }
}

fn chunks(text: &str) -> Vec<Chunk> {
    let mut out = Vec::new();
    let mut start = None;
    let mut newlines = 0;
    for (i, c) in text.char_indices() {
        if c.is_whitespace() {
            if let Some(s) = start.take() {
                out.push(Chunk {
                    span: s..i,
                    paragraph_before: newlines >= 2,
                });
                newlines = 0;
            }
            if c == '\n' {
                newlines += 1;
            }
        } else if start.is_none() {
            start = Some(i);
        }
    }
    if let Some(s) = start {
        out.push(Chunk {
            span: s..text.len(),
            paragraph_before: newlines >= 2,
        });
    }
    out
}

fn leading_punct(c: char) -> Option<char> {
    match c {
        '"' | '“' | '«' => Some('“'),
        '(' | '[' | '{' => Some('('),
        '—' | '–' | '-' => Some('—'),
        '\'' | '‘' | '’' | '¿' | '¡' | '*' | '_' | '>' | '<' => Some('\0'),
        _ => None,
    }
}

fn trailing_punct(c: char) -> Option<char> {
    match c {
        '.' | ',' | '!' | '?' | ';' | ':' | '…' => Some(c),
        '"' | '”' | '»' => Some('”'),
        ')' | ']' | '}' => Some(')'),
        '—' | '–' | '-' => Some('—'),
        '\'' | '‘' | '’' | '*' | '_' | '>' | '<' => Some('\0'),
        _ => None,
    }
}

struct Normalizer<'t> {
    text: &'t str,
    accent: Accent,
    out: Vec<Token>,
    /// A currency unit waiting for its scale word: `$5 million` → `five million dollars`.
    pending_unit: Option<(String, Range<usize>)>,
}

impl Normalizer<'_> {
    fn word(&mut self, words: &str, span: Range<usize>) {
        for w in words.split(' ').filter(|w| !w.is_empty()) {
            self.out.push(Token {
                kind: Kind::Word(w.to_owned()),
                span: span.clone(),
            });
        }
    }

    fn punct(&mut self, c: char, span: Range<usize>) {
        if c == '\0' {
            return;
        }
        // `...` and repeated marks collapse into one token.
        if let Some(Token {
            kind: Kind::Punct(last),
            span: last_span,
        }) = self.out.last_mut()
            && last_span.end == span.start
            && (*last == c || c == '.' && *last == '…')
        {
            if c == '.' {
                *last = '…';
            }
            last_span.end = span.end;
            return;
        }
        self.out.push(Token {
            kind: Kind::Punct(c),
            span,
        });
    }

    /// The trailing punctuation of a chunk whose words were already read. A final period
    /// after initials (`p.m.`) ends the sentence only before a capital or the end.
    fn tail(&mut self, c: &Chunk, next: Option<&str>) {
        let s = &self.text[c.span.clone()];
        let mut start = s.len();
        for (i, ch) in s.char_indices().rev() {
            if trailing_punct(ch).is_none() {
                break;
            }
            start = i;
        }
        let initials = is_dotted_initials(&s[..(start + 1).min(s.len())]);
        for (i, ch) in s[start..].char_indices() {
            let at = c.span.start + start + i;
            if i == 0
                && ch == '.'
                && initials
                && !next.is_none_or(|n| n.starts_with(char::is_uppercase))
            {
                continue;
            }
            self.punct(trailing_punct(ch).unwrap_or('\0'), at..at + ch.len_utf8());
        }
    }

    /// Normalizes one chunk; returns how many following chunks it consumed.
    fn chunk(&mut self, c: &Chunk, prev: Option<&str>, next: Option<&str>) -> usize {
        let s = &self.text[c.span.clone()];
        let base = c.span.start;
        // Leading punctuation.
        let mut start = 0;
        for (i, ch) in s.char_indices() {
            match leading_punct(ch) {
                // A leading minus or `'90s` belongs to the number.
                Some(_)
                    if (ch == '-' || ch == '\'' || ch == '’')
                        && s[i + ch.len_utf8()..].starts_with(|d: char| d.is_ascii_digit()) =>
                {
                    break;
                }
                Some(p) => {
                    self.punct(p, base + i..base + i + ch.len_utf8());
                    start = i + ch.len_utf8();
                }
                None => break,
            }
        }
        // Trailing punctuation, kept aside until the core is done.
        let mut end = s.len();
        let mut trailing = Vec::new();
        for (i, ch) in s[start..].char_indices().rev() {
            let i = start + i;
            match trailing_punct(ch) {
                Some(p) if i >= start => {
                    trailing.push((p, base + i..base + i + ch.len_utf8()));
                    end = i;
                }
                _ => break,
            }
        }
        trailing.reverse();
        let mut core = &s[start..end];
        // An abbreviation keeps its period: `Mr.`, `e.g.`.
        let mut ends_sentence = true;
        if let Some((p, _)) = trailing.first()
            && *p == '.'
        {
            let with_dot = &s[start..end + 1];
            if let Some(&(_, spoken, may_end)) = ABBREVIATIONS
                .iter()
                .find(|(w, ..)| w.eq_ignore_ascii_case(with_dot))
            {
                let next_starts_sentence = next.is_none_or(|n| n.starts_with(char::is_uppercase));
                ends_sentence = may_end && next_starts_sentence && trailing.len() == 1;
                trailing.remove(0);
                end += 1;
                self.word(spoken, base + start..base + end);
                if ends_sentence {
                    self.punct('.', base + end - 1..base + end);
                }
                for (p, span) in trailing {
                    self.punct(p, span);
                }
                return 0;
            }
            // Dotted initials: `U.S.`, `J.R.R.`.
            if is_dotted_initials(with_dot) {
                core = with_dot;
                trailing.remove(0);
                end += 1;
                ends_sentence = next.is_none_or(|n| n.starts_with(char::is_uppercase));
            }
        }
        let span = base + start..base + end;
        let consumed = if core.is_empty() {
            0
        } else {
            self.core(core, span.clone(), prev, next)
        };
        if is_dotted_initials(core) && ends_sentence && trailing.is_empty() {
            self.punct('.', span.end - 1..span.end);
        }
        if consumed == 0 {
            for (p, span) in trailing {
                self.punct(p, span);
            }
        }
        consumed
    }

    /// One word, number, URL or symbol run. Returns how many following chunks it used.
    fn core(
        &mut self,
        core: &str,
        span: Range<usize>,
        prev: Option<&str>,
        next: Option<&str>,
    ) -> usize {
        if let Some((unit, unit_span)) = self.pending_unit.take() {
            if is_scale(core) {
                self.word(&core.to_lowercase(), span.clone());
                self.word(&unit, unit_span);
                return 0;
            }
            self.word(&unit, unit_span);
        }
        let lower = core.to_ascii_lowercase();
        if lower.starts_with("http://")
            || lower.starts_with("https://")
            || lower.starts_with("www.")
        {
            self.url(core, span);
            return 0;
        }
        if let Some((user, host)) = core.split_once('@')
            && !user.is_empty()
            && host.contains('.')
        {
            self.url(user, span.clone());
            self.word("at", span.clone());
            self.url(host, span);
            return 0;
        }
        if core.chars().any(|c| c.is_ascii_digit()) {
            return self.number(core, span, prev, next);
        }
        if is_dotted_initials(core) {
            let letters: String = core
                .chars()
                .filter(|c| c.is_alphabetic())
                .flat_map(|c| [c.to_ascii_uppercase(), ' '])
                .collect();
            self.word(&letters, span);
            return 0;
        }
        if let Some(&(_, spoken)) = SYMBOLS.iter().find(|(c, _)| core.chars().eq([*c])) {
            self.word(spoken, span);
            return 0;
        }
        // Split at hyphens, slashes and symbols; keep letters and apostrophes together.
        let mut part_start = None;
        let base = span.start;
        let mut iter = core.char_indices().peekable();
        while let Some((i, ch)) = iter.next() {
            let in_word = ch.is_alphabetic() || (ch == '\'' || ch == '’') && part_start.is_some();
            if in_word {
                part_start.get_or_insert(i);
                if iter.peek().is_none() {
                    let s = part_start.take().unwrap_or(i);
                    self.word(&core[s..].replace('’', "'"), base + s..base + core.len());
                }
                continue;
            }
            if let Some(s) = part_start.take() {
                self.word(&core[s..i].replace('’', "'"), base + s..base + i);
            }
            let sym_span = base + i..base + i + ch.len_utf8();
            match ch {
                '/' => self.word("slash", sym_span),
                '.' if iter.peek().is_some() => self.word("dot", sym_span),
                '—' | '–' => self.punct('—', sym_span),
                _ => {
                    if let Some(&(_, spoken)) = SYMBOLS.iter().find(|(c, _)| *c == ch) {
                        self.word(spoken, sym_span);
                    }
                }
            }
        }
        0
    }

    fn url(&mut self, url: &str, span: Range<usize>) {
        let lower = url.to_ascii_lowercase();
        let rest = lower
            .strip_prefix("https://")
            .or_else(|| lower.strip_prefix("http://"))
            .unwrap_or(&lower)
            .trim_end_matches('/');
        let mut part = String::new();
        let flush = |n: &mut Self, part: &mut String| {
            if part.is_empty() {
                return;
            }
            if part == "www" {
                n.word("w w w", span.clone());
            } else if part.chars().all(|c| c.is_ascii_digit()) {
                n.word(&cardinal_or_digits(part), span.clone());
            } else {
                n.word(part, span.clone());
            }
            part.clear();
        };
        for ch in rest.chars() {
            if ch.is_alphanumeric() {
                part.push(ch);
                continue;
            }
            flush(self, &mut part);
            match ch {
                '.' => self.word("dot", span.clone()),
                '/' => self.word("slash", span.clone()),
                '@' => self.word("at", span.clone()),
                _ => {}
            }
        }
        flush(self, &mut part);
    }

    /// Anything with digits. Returns how many following chunks it used.
    fn number(
        &mut self,
        core: &str,
        span: Range<usize>,
        prev: Option<&str>,
        next: Option<&str>,
    ) -> usize {
        let mut s = core;
        let mut words = String::new();
        let mut add = |w: &str| {
            if !w.is_empty() {
                if !words.is_empty() {
                    words.push(' ');
                }
                words.push_str(w);
            }
        };
        // Sign and currency.
        if let Some(rest) = s.strip_prefix(['-', '−']) {
            add("minus");
            s = rest;
        } else if let Some(rest) = s.strip_prefix('+') {
            add("plus");
            s = rest;
        }
        let mut currency = None;
        for (sym, unit) in [
            ("$", ("dollar", "cent")),
            ("£", ("pound", "penny")),
            ("€", ("euro", "cent")),
        ] {
            if let Some(rest) = s.strip_prefix(sym) {
                currency = Some(unit);
                s = rest;
            }
        }
        let s = s.trim_start_matches(['\'', '’']);
        let digits_end = s
            .char_indices()
            .find(|&(_, c)| {
                !(c.is_ascii_digit() || c == ',' || c == '.' || c == ':' || c == '/' || c == '-')
            })
            .map_or(s.len(), |(i, _)| i);
        let num = s[..digits_end].trim_end_matches(['.', ',', '-', ':', '/']);
        let suffix = &s[num.len()..];
        let mut consumed = 0;
        let lower_suffix = suffix.to_ascii_lowercase();
        let spoken = if let Some(c) = currency {
            money(num, c, next.is_some_and(is_scale)).map(|(w, unit)| {
                if let Some(unit) = unit {
                    self.pending_unit = Some((unit, span.clone()));
                }
                w
            })
        } else if let Some(t) = time(num) {
            // `3:30 pm`.
            let ampm = next.map(|n| n.replace('.', "").to_ascii_lowercase());
            match ampm.as_deref() {
                Some("am" | "pm") => {
                    consumed = 1;
                    let ampm = ampm.unwrap_or_default();
                    Some(format!(
                        "{} {}",
                        t.trim_end_matches(" o'clock"),
                        ampm.chars()
                            .map(|c| c.to_ascii_uppercase().to_string())
                            .collect::<Vec<_>>()
                            .join(" ")
                    ))
                }
                _ => Some(t),
            }
        } else if let Some(d) = date(num, self.accent) {
            Some(d)
        } else if let Some((a, b)) = num.split_once('-')
            && !b.contains('-')
            && !a.is_empty()
        {
            let (a_len, b_len) = (a.len(), b.len());
            if a_len == 4 && b_len == 4 {
                Some(format!("{} to {}", integer(a, true), integer(b, true)))
            } else if a_len <= 3 && b_len <= 3 {
                Some(format!("{} to {}", integer(a, false), integer(b, false)))
            } else {
                Some(format!("{} {}", digits(a), digits(b)))
            }
        } else if let Some((a, b)) = num.split_once('/')
            && !b.contains('/')
        {
            Some(fraction(a, b))
        } else if matches!(lower_suffix.as_str(), "st" | "nd" | "rd" | "th")
            && !num.contains(['.', ','])
        {
            num.parse().ok().map(ordinal)
        } else if matches!(lower_suffix.as_str(), "s" | "'s" | "’s") && !num.contains('.') {
            Some(plural(&integer(num, true)))
        } else if let Some((int, frac)) = num.split_once('.') {
            Some(format!(
                "{} point {}",
                if int.is_empty() {
                    String::new()
                } else {
                    integer(int, false)
                },
                digits(frac)
            ))
        } else if prev.is_some_and(month)
            && suffix.is_empty()
            && matches!(num.parse::<u64>(), Ok(1..=31))
            || next.is_some_and(month) && matches!(num.parse::<u64>(), Ok(1..=31))
        {
            num.parse().ok().map(ordinal)
        } else {
            let year_like = currency.is_none() && suffix.is_empty() && !num.contains(',');
            Some(integer(num, year_like))
        };
        let Some(spoken) = spoken else {
            self.word(&digits(num), span);
            return consumed;
        };
        add(&spoken);
        let words_done = words;
        self.word(&words_done, span.clone());
        // Units and other letters after the number.
        let used_suffix = matches!(
            lower_suffix.as_str(),
            "st" | "nd" | "rd" | "th" | "s" | "'s" | "’s"
        );
        if !used_suffix && !suffix.is_empty() {
            let one = num == "1";
            if let Some(&(_, singular, plural)) = UNITS.iter().find(|(w, ..)| *w == suffix) {
                self.word(if one { singular } else { plural }, span.clone());
            } else if suffix == "%" {
                self.word("percent", span.clone());
            } else {
                // `5km` that isn't listed, `4G`: the rest as its own word.
                self.core(suffix.trim_start_matches(['%']), span.clone(), None, None);
            }
        }
        consumed
    }
}

fn is_scale(word: &str) -> bool {
    matches!(
        word.to_ascii_lowercase().as_str(),
        "thousand" | "million" | "billion" | "trillion"
    )
}

/// Letters separated by periods: `U.S.`, `e.g`, `J.R.R.`.
fn is_dotted_initials(s: &str) -> bool {
    let mut letters = 0;
    let mut expect_letter = true;
    for c in s.chars() {
        if expect_letter && c.is_alphabetic() {
            letters += 1;
            expect_letter = false;
        } else if !expect_letter && c == '.' {
            expect_letter = true;
        } else {
            return false;
        }
    }
    letters >= 2 && s.contains('.')
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Words and punctuation, space-separated.
    fn say(text: &str) -> String {
        say_in(text, Accent::American)
    }

    fn say_in(text: &str, accent: Accent) -> String {
        normalize(text, accent)
            .iter()
            .map(|t| match &t.kind {
                Kind::Word(w) => w.clone(),
                Kind::Punct(c) => c.to_string(),
                Kind::Break => "|".into(),
            })
            .collect::<Vec<_>>()
            .join(" ")
    }

    #[test]
    fn words_and_punctuation() {
        assert_eq!(say("Hello, world!"), "Hello , world !");
        assert_eq!(say("Wait... what?!"), "Wait … what ? !");
        assert_eq!(say("“Quoted” (aside)"), "“ Quoted ” ( aside )");
        assert_eq!(say("state-of-the-art"), "state of the art");
        assert_eq!(say("one — two"), "one — two");
        assert_eq!(say("don’t"), "don't");
        assert_eq!(say("First.\n\nSecond"), "First . | Second");
    }

    #[test]
    fn numbers() {
        assert_eq!(say("42"), "forty two");
        assert_eq!(
            say("1,234,567"),
            "one million two hundred thirty four thousand five hundred sixty seven"
        );
        assert_eq!(say("3.14"), "three point one four");
        assert_eq!(say("-5"), "minus five");
        assert_eq!(say("50%"), "fifty percent");
        assert_eq!(say("1st 22nd 3rd 4th"), "first twenty second third fourth");
        assert_eq!(say("in 1984."), "in nineteen eighty four .");
        assert_eq!(say("the 1990s"), "the nineteen nineties");
        assert_eq!(say("the '80s"), "the eighties");
        assert_eq!(say("pages 10-20"), "pages ten to twenty");
        assert_eq!(say("007"), "zero zero seven");
        assert_eq!(say("5km"), "five kilometers");
        assert_eq!(say("1/2"), "one half");
    }

    #[test]
    fn money_dates_times() {
        assert_eq!(say("$5.99"), "five dollars and ninety nine cents");
        assert_eq!(say("$1"), "one dollar");
        assert_eq!(say("£3.50"), "three pounds and fifty pence");
        assert_eq!(say("$5 million"), "five million dollars");
        assert_eq!(say("€0.50"), "fifty cents");
        assert_eq!(say("3:30 pm"), "three thirty P M");
        assert_eq!(say("at 3:30 pm. Then"), "at three thirty P M . Then");
        assert_eq!(say("at 3:30 p.m. then"), "at three thirty P M then");
        assert_eq!(say("at 3:30 p.m., then"), "at three thirty P M , then");
        assert_eq!(say("at 3:00."), "at three o'clock .");
        assert_eq!(say("2024-01-05"), "January fifth twenty twenty four");
        assert_eq!(say("1/5/2024"), "January fifth twenty twenty four");
        assert_eq!(
            say_in("1/5/2024", Accent::British),
            "the first of May twenty twenty four"
        );
        assert_eq!(say("January 5, 2024"), "January fifth , twenty twenty four");
    }

    #[test]
    fn abbreviations_and_urls() {
        assert_eq!(
            say("Mr. Smith met Dr. Jones."),
            "mister Smith met doctor Jones ."
        );
        assert_eq!(say("fruit, e.g. apples"), "fruit , for example apples");
        assert_eq!(
            say("cats, dogs, etc. Then"),
            "cats , dogs , et cetera . Then"
        );
        assert_eq!(say("the U.S. army"), "the U S army");
        assert_eq!(say("in the U.S. Then"), "in the U S . Then");
        assert_eq!(say("you & me"), "you and me");
        assert_eq!(
            say("https://www.example.com/foo-bar"),
            "w w w dot example dot com slash foo bar"
        );
        assert_eq!(say("mail bob@example.org"), "mail bob at example dot org");
    }

    #[test]
    fn spans_point_into_the_source() {
        let text = "Hi, Mr. Smith!";
        let tokens = normalize(text, Accent::American);
        let spans: Vec<&str> = tokens.iter().map(|t| &text[t.span.clone()]).collect();
        assert_eq!(spans, ["Hi", ",", "Mr.", "Smith", "!"]);
    }
}
