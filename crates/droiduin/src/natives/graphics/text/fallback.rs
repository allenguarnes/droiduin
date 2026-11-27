//! Font fallback: which font draws each part of a run's text, as minikin's
//! `FontCollection::itemize` decides on Android (AOSP `frameworks/minikin/libs/minikin/
//! FontCollection.cpp`, `data/fonts/fonts.xml`), split into runs SkShaper shapes one by one.
//!
//! The requested font draws every character it has. Emoji (UTS #51) go to the emoji fonts
//! ([`system::emoji_faces`]: NotoColorEmoji, then NotoColorEmojiFlags, as `fonts.xml` lists
//! them), the first that has the character:
//! - emoji presentation: `Emoji_Presentation` characters, any emoji followed by VS16 (U+FE0F),
//!   and emoji sequences (ZWJ, skin-tone modifiers, keycaps, flags, tag sequences) go there
//!   before the requested font, each sequence whole, so the font's ligature draws it as one
//!   glyph. (On Android the requested font wins when it has the character, but Android's own
//!   fonts have no emoji; desktop fonts fontconfig gives for `serif` or unknown families often
//!   have monochrome ones.)
//! - other emoji the requested font lacks (`U+2764` alone) go there too: `fonts.xml` lists
//!   NotoColorEmoji ahead of the symbol fonts that would have them (those are subset to leave
//!   emoji out).
//! - VS15 (U+FE0E) asks for text presentation: the emoji font is skipped.
//!
//! Everything else keeps the current fallback font while it covers the text, else takes the
//! bundled `fonts.xml` fallback chain's font for it ([`families::fallback`]: by the text's
//! locales, so Han follows ja/ko/zh), synthesized to the requested style as minikin's
//! `FontFakery` does, and only when no bundled font has it, fontconfig's. Answers are cached per
//! thread by character, style and locales, so a repeated miss costs no lookup. Characters that
//! need no glyph of their own (joiners, selectors, bidi controls) stay in the run they are in.

use std::cell::RefCell;
use std::collections::HashMap;

use skia_safe::font_style::{Slant, Weight, Width};
use skia_safe::{Font, FontStyle, Typeface};

use super::fonts::{self, FontKey};
use super::{families, icu, system};

/// Fallback answers kept per thread before the cache starts over.
const CACHE_LIMIT: usize = 4096;

/// A fallback query: character, weight, italic, and the locales (by address: they are
/// interned).
type Query = (u32, i32, bool, usize);

/// A fallback face and the synthesis it needs: fake bold, fake italic.
type Fallback = (Typeface, bool, bool);

thread_local! {
    /// The fallback face per query; `None` for no face.
    static FALLBACK: RefCell<HashMap<Query, Option<Fallback>>> = RefCell::new(HashMap::new());
}

const VS15: char = '\u{FE0E}';
const VS16: char = '\u{FE0F}';
const ZWJ: char = '\u{200D}';
const KEYCAP: char = '\u{20E3}';

/// Where a cluster's font comes from.
#[derive(Clone, Copy, PartialEq)]
enum Source {
    Requested,
    /// An emoji font, by index.
    Emoji(usize),
    /// The current fallback font, by face id.
    Fallback(u32),
}

/// Splits `text` into font runs, appended to `out` as (end byte offset, font), adjacent runs
/// of the same face merged. `font` is `key`'s font, the requested one; `locales` the text's.
pub(super) fn itemize(
    text: &str,
    key: FontKey,
    font: &Font,
    locales: &[Box<str>],
    out: &mut Vec<(usize, Font)>,
) {
    // The emoji fonts at `key`'s size, looked up on the first emoji.
    let mut emoji: Option<Vec<Font>> = None;
    // The requested style, looked up on the first character the font lacks.
    let mut style = None;
    // The last fallback font, kept while it covers the text.
    let mut current: Option<(u32, Font)> = None;
    // The run being built: its source and font.
    let mut run: Option<(Source, Font)> = None;

    let mut at = 0;
    while at < text.len() {
        let rest = &text[at..];
        let c = rest.chars().next().unwrap_or_default();
        let (len, seq) = cluster(rest);

        let mut pick = |current: &mut _| {
            let style =
                || *style.get_or_insert_with(|| fonts::style(key.typeface).unwrap_or((400, false)));
            pick(c, font, style, locales, current)
        };
        let chosen = if needs_no_glyph(c) {
            None
        } else if !may_be_emoji(c) {
            Some(pick(&mut current))
        } else {
            let selector = rest[c.len_utf8()..len].chars().next();
            let text_style = selector == Some(VS15);
            let presentation =
                !text_style && (seq || selector == Some(VS16) || icu::is_emoji_presentation(c));
            let has = |f: &Font| f.unichar_to_glyph(c as i32) != 0;
            let to_emoji = (presentation || (!text_style && !has(font)))
                .then(|| emoji_fonts(&mut emoji, key).iter().position(has))
                .flatten();
            Some(match to_emoji {
                Some(i) => Source::Emoji(i),
                None => pick(&mut current),
            })
        };

        // A character with no glyph of its own joins the run it is in (the requested font's at
        // the start).
        let source = chosen
            .or(run.as_ref().map(|r| r.0))
            .unwrap_or(Source::Requested);
        if run.as_ref().is_none_or(|r| r.0 != source) {
            let f = match source {
                Source::Requested => font.clone(),
                Source::Emoji(i) => emoji
                    .as_ref()
                    .and_then(|e| e.get(i).cloned())
                    .unwrap_or_else(|| font.clone()),
                Source::Fallback(_) => current
                    .as_ref()
                    .map_or_else(|| font.clone(), |c| c.1.clone()),
            };
            if let Some((_, f)) = run.replace((source, f)) {
                out.push((at, f));
            }
        }
        at += len;
    }
    if let Some((_, f)) = run {
        out.push((text.len(), f));
    }
}

/// The emoji fonts at `key`'s size, from `slot` or looked up into it.
fn emoji_fonts(slot: &mut Option<Vec<Font>>, key: FontKey) -> &[Font] {
    slot.get_or_insert_with(|| {
        system::emoji_faces()
            .iter()
            .filter_map(|&id| {
                fonts::font(FontKey {
                    typeface: id,
                    ..key
                })
            })
            .collect()
    })
}

/// The font for non-emoji `c` (or an emoji not sent to an emoji font): the requested font if
/// it has it, else the current fallback font if that has it, else the fallback chain's (cached,
/// and made current) synthesized to `style` (weight, italic), else the requested font.
fn pick(
    c: char,
    font: &Font,
    style: impl FnOnce() -> (i32, bool),
    locales: &[Box<str>],
    current: &mut Option<(u32, Font)>,
) -> Source {
    let u = c as i32;
    if font.unichar_to_glyph(u) != 0 {
        return Source::Requested;
    }
    if let Some((id, f)) = current
        && f.unichar_to_glyph(u) != 0
    {
        return Source::Fallback(*id);
    }
    let Some((tf, fake_bold, fake_italic)) = fallback_face(c, style(), locales) else {
        return Source::Requested;
    };
    let id = tf.unique_id();
    let mut f = font.clone();
    f.set_typeface(tf);
    fonts::set_hinting(&mut f);
    if fake_bold {
        f.set_embolden(true);
    }
    if fake_italic {
        f.set_skew_x(f.skew_x() + fonts::FAKE_ITALIC_SKEW);
    }
    *current = Some((id, f));
    Source::Fallback(id)
}

/// The fallback face for `c` in `style` (weight, italic) with `locales`, cached per thread: the
/// bundled chain's, else fontconfig's.
fn fallback_face(c: char, style: (i32, bool), locales: &[Box<str>]) -> Option<Fallback> {
    let key = (c as u32, style.0, style.1, locales.as_ptr() as usize);
    FALLBACK.with_borrow_mut(|cache| {
        if let Some(tf) = cache.get(&key) {
            return tf.clone();
        }
        if cache.len() >= CACHE_LIMIT {
            cache.clear();
        }
        let (weight, italic) = style;
        let found = match families::fallback(c, weight, italic, locales) {
            Some((tf, w, i)) => Some((tf, weight >= 600 && weight - w >= 200, italic && !i)),
            None => {
                let slant = if italic {
                    Slant::Italic
                } else {
                    Slant::Upright
                };
                let style = FontStyle::new(Weight::from(weight), Width::NORMAL, slant);
                fonts::mgr()
                    .match_family_style_character("", style, &[], c as i32)
                    .map(|tf| (tf, false, false))
            }
        };
        cache.insert(key, found.clone());
        found
    })
}

/// The byte length of the emoji sequence or character starting `text`, and whether it is a
/// multi-character emoji sequence (ZWJ, modifier, keycap, flag or tag sequence; a variation
/// selector alone is not one).
fn cluster(text: &str) -> (usize, bool) {
    let mut chars = text.chars();
    let Some(c) = chars.next() else {
        return (0, false);
    };
    let mut len = c.len_utf8();
    if !may_be_emoji(c) || !(icu::is_emoji(c) || icu::is_pictographic(c)) {
        return (len, false);
    }
    let mut seq = false;
    let mut next = text[len..].chars().peekable();
    if is_regional(c) && next.peek().copied().is_some_and(is_regional) {
        len += 4;
        return (len, true);
    }
    while let Some(&n) = next.peek() {
        match n {
            VS15 | VS16 => {}
            '\u{1F3FB}'..='\u{1F3FF}' | KEYCAP | '\u{E0020}'..='\u{E007F}' => seq = true,
            ZWJ => {
                let mut after = next.clone();
                after.next();
                match after.next() {
                    Some(p) if icu::is_pictographic(p) => {
                        len += ZWJ.len_utf8() + p.len_utf8();
                        next = after;
                        seq = true;
                        continue;
                    }
                    _ => break,
                }
            }
            _ => break,
        }
        len += n.len_utf8();
        next.next();
    }
    (len, seq)
}

/// Whether `c` may have an emoji property: skips the ICU lookup for plain ASCII and Latin-1.
fn may_be_emoji(c: char) -> bool {
    matches!(c, '#' | '*' | '0'..='9' | '\u{A9}' | '\u{AE}') || c > '\u{FF}'
}

fn is_regional(c: char) -> bool {
    ('\u{1F1E6}'..='\u{1F1FF}').contains(&c)
}

/// Characters that need no glyph of their own (minikin's `doesNotNeedFontSupport`): soft
/// hyphen, joiners and selectors, bidi controls, invisible operators, tags.
fn needs_no_glyph(c: char) -> bool {
    matches!(c,
        '\u{AD}' | '\u{34F}' | '\u{61C}' | '\u{115F}'..='\u{1160}' | '\u{17B4}'..='\u{17B5}'
        | '\u{180B}'..='\u{180F}' | '\u{200B}'..='\u{200F}' | '\u{202A}'..='\u{202E}'
        | '\u{2060}'..='\u{206F}' | '\u{3164}' | '\u{FE00}'..='\u{FE0F}' | '\u{FFA0}'
        | '\u{FFF0}'..='\u{FFF8}' | '\u{E0000}'..='\u{E0FFF}')
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clusters() {
        let len = |s: &str| cluster(s);
        assert_eq!(len("ab"), (1, false));
        assert_eq!(len("\u{2764}\u{FE0F}x"), (6, false));
        assert_eq!(len("\u{263A}\u{FE0E}"), (6, false));
        // Family: man ZWJ woman ZWJ girl.
        let family = "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}";
        assert_eq!(len(&format!("{family}!")), (family.len(), true));
        assert_eq!(len("\u{1F44D}\u{1F3FD}"), (8, true));
        assert_eq!(len("\u{1F1F5}\u{1F1ED}\u{1F1F5}"), (8, true));
        assert_eq!(len("1\u{FE0F}\u{20E3}"), (7, true));
        assert_eq!(len("1"), (1, false));
        // A ZWJ before a non-pictographic character ends the cluster.
        assert_eq!(len("\u{1F468}\u{200D}a"), (4, false));
    }

    #[test]
    fn ignorables() {
        assert!(needs_no_glyph(ZWJ) && needs_no_glyph(VS16) && !needs_no_glyph(' '));
    }
}
