//! Text offsets and boundaries for the AT-SPI Text interface.
//!
//! AT-SPI offsets count characters (Unicode scalar values); Android counts UTF-16 units, so
//! selections and text events convert. Boundaries split the text into contiguous segments
//! (`AtspiTextBoundaryType`: words, sentences and lines by their starts or ends), and
//! granularities pick the unit itself (`AtspiTextGranularity`). Lines are the text's
//! paragraphs: the layout's soft wraps are not known here.

/// `AtspiTextBoundaryType`.
const BOUNDARY_CHAR: u32 = 0;
const BOUNDARY_WORD_START: u32 = 1;
const BOUNDARY_WORD_END: u32 = 2;
const BOUNDARY_SENTENCE_START: u32 = 3;
const BOUNDARY_SENTENCE_END: u32 = 4;
const BOUNDARY_LINE_START: u32 = 5;
const BOUNDARY_LINE_END: u32 = 6;

/// `AtspiTextGranularity`.
const GRANULARITY_CHAR: u32 = 0;
const GRANULARITY_WORD: u32 = 1;
const GRANULARITY_SENTENCE: u32 = 2;

/// Which segment around an offset (`GetTextBeforeOffset`, `AtOffset`, `AfterOffset`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Side {
    Before,
    At,
    After,
}

pub(crate) fn char_count(s: &str) -> i32 {
    s.chars().count() as i32
}

/// The character offset of UTF-16 offset `units` (clamped to the text).
pub(crate) fn char_offset(s: &str, units: i32) -> i32 {
    let mut seen = 0;
    for (i, c) in s.chars().enumerate() {
        if seen >= units {
            return i as i32;
        }
        seen += c.len_utf16() as i32;
    }
    char_count(s)
}

/// The UTF-16 offset of character offset `chars` (clamped to the text).
pub(crate) fn utf16_offset(s: &str, chars: i32) -> i32 {
    s.chars()
        .take(chars.max(0) as usize)
        .map(|c| c.len_utf16() as i32)
        .sum()
}

/// Characters `start..end` of `s`; a negative `end` means the end of the text.
pub(crate) fn slice(s: &str, start: i32, end: i32) -> &str {
    let count = char_count(s);
    let end = if end < 0 { count } else { end.min(count) };
    let start = start.clamp(0, end);
    let byte = |chars: i32| {
        s.char_indices()
            .nth(chars as usize)
            .map_or(s.len(), |(b, _)| b)
    };
    &s[byte(start)..byte(end)]
}

fn is_word(c: char) -> bool {
    c.is_alphanumeric() || c == '_' || c == '\''
}

fn ends_sentence(c: char) -> bool {
    matches!(c, '.' | '!' | '?' | '…' | '。')
}

/// The boundaries of `kind` in `chars`: sorted positions, including 0 and the length.
fn boundaries(chars: &[char], kind: u32) -> Vec<usize> {
    let len = chars.len();
    let mut out = vec![0];
    for i in 1..len {
        let (prev, c) = (chars[i - 1], chars[i]);
        let at = match kind {
            BOUNDARY_WORD_START => is_word(c) && !is_word(prev),
            BOUNDARY_WORD_END => !is_word(c) && is_word(prev),
            BOUNDARY_SENTENCE_START => {
                !c.is_whitespace()
                    && chars[..i]
                        .iter()
                        .rev()
                        .find(|c| !c.is_whitespace())
                        .is_some_and(|&c| ends_sentence(c))
                    && prev.is_whitespace()
            }
            BOUNDARY_SENTENCE_END => ends_sentence(prev) && !ends_sentence(c),
            BOUNDARY_LINE_START => prev == '\n',
            BOUNDARY_LINE_END => c == '\n',
            _ => true,
        };
        if at {
            out.push(i);
        }
    }
    if len > 0 {
        out.push(len);
    }
    out
}

/// `GetTextBeforeOffset`/`AtOffset`/`AfterOffset`: the segment of boundary type `kind` on
/// `side` of character `offset`, as (text, start, end) in characters.
pub(crate) fn segment(s: &str, offset: i32, kind: u32, side: Side) -> (String, i32, i32) {
    let chars: Vec<char> = s.chars().collect();
    let len = chars.len();
    if len == 0 {
        return (String::new(), 0, 0);
    }
    let kind = if kind > BOUNDARY_LINE_END {
        BOUNDARY_CHAR
    } else {
        kind
    };
    let bounds = boundaries(&chars, kind);
    let offset = (offset.max(0) as usize).min(len - 1);
    // Segment k is bounds[k]..bounds[k + 1].
    let at = bounds.partition_point(|&b| b <= offset) - 1;
    let k = match side {
        Side::Before if at == 0 => return (String::new(), 0, 0),
        Side::Before => at - 1,
        Side::At => at,
        Side::After if at + 2 >= bounds.len() => return (String::new(), len as i32, len as i32),
        Side::After => at + 1,
    };
    let (start, end) = (bounds[k], bounds[k + 1]);
    (chars[start..end].iter().collect(), start as i32, end as i32)
}

/// `GetStringAtOffset`: the unit of `granularity` holding character `offset` (words and
/// sentences without the spaces around them, lines and paragraphs without their newline).
pub(crate) fn unit(s: &str, offset: i32, granularity: u32) -> (String, i32, i32) {
    let chars: Vec<char> = s.chars().collect();
    let len = chars.len();
    if len == 0 || offset < 0 || offset as usize > len {
        return (String::new(), 0, 0);
    }
    let o = offset as usize;
    let (start, end) = match granularity {
        GRANULARITY_CHAR => (o.min(len - 1), (o + 1).min(len)),
        GRANULARITY_WORD => {
            if o < len && is_word(chars[o]) || o > 0 && is_word(chars[o - 1]) {
                let mut start = o.min(len - 1);
                if !is_word(chars[start]) {
                    start -= 1;
                }
                let mut end = start;
                while start > 0 && is_word(chars[start - 1]) {
                    start -= 1;
                }
                while end < len && is_word(chars[end]) {
                    end += 1;
                }
                (start, end)
            } else {
                (o, o)
            }
        }
        GRANULARITY_SENTENCE => {
            let (_, start, end) = segment(s, offset, BOUNDARY_SENTENCE_START, Side::At);
            trim(&chars, start as usize, end as usize)
        }
        // Lines and paragraphs.
        _ => {
            let start = chars[..o]
                .iter()
                .rposition(|&c| c == '\n')
                .map_or(0, |i| i + 1);
            let end = chars[o..]
                .iter()
                .position(|&c| c == '\n')
                .map_or(len, |i| o + i);
            (start, end)
        }
    };
    (chars[start..end].iter().collect(), start as i32, end as i32)
}

fn trim(chars: &[char], mut start: usize, mut end: usize) -> (usize, usize) {
    while start < end && chars[start].is_whitespace() {
        start += 1;
    }
    while end > start && chars[end - 1].is_whitespace() {
        end -= 1;
    }
    (start, end)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn converts_utf16_offsets() {
        let s = "a😀b";
        assert_eq!(char_count(s), 3);
        assert_eq!(char_offset(s, 3), 2);
        assert_eq!(char_offset(s, 99), 3);
        assert_eq!(utf16_offset(s, 2), 3);
        assert_eq!(slice(s, 1, -1), "😀b");
        assert_eq!(slice(s, 1, 2), "😀");
        assert_eq!(slice(s, 5, 9), "");
    }

    #[test]
    fn splits_words_lines_and_sentences() {
        let s = "Hello big world";
        let at = |o, kind, side| segment(s, o, kind, side);
        assert_eq!(at(7, BOUNDARY_WORD_START, Side::At), ("big ".into(), 6, 10));
        assert_eq!(
            at(7, BOUNDARY_WORD_START, Side::Before),
            ("Hello ".into(), 0, 6)
        );
        assert_eq!(
            at(7, BOUNDARY_WORD_START, Side::After),
            ("world".into(), 10, 15)
        );
        assert_eq!(at(7, BOUNDARY_WORD_END, Side::At), (" big".into(), 5, 9));
        assert_eq!(at(3, BOUNDARY_CHAR, Side::At), ("l".into(), 3, 4));
        assert_eq!(at(14, BOUNDARY_CHAR, Side::After), ("".into(), 15, 15));

        let lines = "one\ntwo\n";
        assert_eq!(
            segment(lines, 5, BOUNDARY_LINE_START, Side::At),
            ("two\n".into(), 4, 8)
        );
        assert_eq!(
            segment(lines, 1, BOUNDARY_LINE_END, Side::After),
            ("\ntwo".into(), 3, 7)
        );
        assert_eq!(unit(lines, 5, 3), ("two".into(), 4, 7));
        // The caret after the last character is on the last line.
        assert_eq!(unit("ab", 2, 3), ("ab".into(), 0, 2));

        let text = "Hi there. Go now! End";
        assert_eq!(
            segment(text, 11, BOUNDARY_SENTENCE_START, Side::At),
            ("Go now! ".into(), 10, 18)
        );
        assert_eq!(
            unit(text, 11, GRANULARITY_SENTENCE),
            ("Go now!".into(), 10, 17)
        );
        assert_eq!(unit(text, 4, GRANULARITY_WORD), ("there".into(), 3, 8));
        assert_eq!(unit(text, 8, GRANULARITY_WORD), ("there".into(), 3, 8));
        assert_eq!(unit(text, 0, GRANULARITY_CHAR), ("H".into(), 0, 1));
        assert_eq!(
            segment("", 0, BOUNDARY_WORD_START, Side::At),
            ("".into(), 0, 0)
        );
    }
}
