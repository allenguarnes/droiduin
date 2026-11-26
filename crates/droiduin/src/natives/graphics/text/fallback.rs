//! Font fallback: which font draws each part of a run's text, as minikin's
//! `FontCollection::itemize` decides on Android (AOSP `frameworks/minikin/libs/minikin/
//! FontCollection.cpp`, `data/fonts/fonts.xml`), split into runs SkShaper shapes one by one.
//!
//! The requested font draws every character it has. Emoji (UTS #51) go to the host's emoji
//! font ([`system::emoji_face`], NotoColorEmoji in `fonts.xml`):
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
//! Everything else falls back per character through fontconfig as Skia's `FontMgrRunIterator`
//! does (keep the current fallback font while it covers the text), with the answers cached per
//! thread by character and style, so a repeated miss costs no query. Characters that need no
//! glyph of their own (joiners, selectors, bidi controls) stay in the run they are in.

use std::cell::RefCell;
use std::collections::HashMap;

use skia_safe::{Font, FontStyle, Typeface};

use super::fonts::{self, FontKey};
use super::icu;
use super::system;

/// Fallback answers kept per thread before the cache starts over.
const CACHE_LIMIT: usize = 4096;

/// A fallback query: character, weight, width, slant.
type Query = (u32, i32, i32, u8);

thread_local! {
    /// fontconfig's fallback face per query; `None` for no face.
    static FALLBACK: RefCell<HashMap<Query, Option<Typeface>>> = RefCell::new(HashMap::new());
}

const VS15: char = '\u{FE0E}';
const VS16: char = '\u{FE0F}';
const ZWJ: char = '\u{200D}';
const KEYCAP: char = '\u{20E3}';

/// Where a cluster's font comes from.
#[derive(Clone, Copy, PartialEq)]
enum Source {
    Requested,
    Emoji,
    /// The current fallback font, by face id.
    Fallback(u32),
}

/// Splits `text` into font runs, appended to `out` as (end byte offset, font), adjacent runs
/// of the same face merged. `font` is `key`'s font, the requested one.
pub(super) fn itemize(text: &str, key: FontKey, font: &Font, out: &mut Vec<(usize, Font)>) {
    // The emoji font at `key`'s size, looked up on the first emoji.
    let mut emoji: Option<Option<Font>> = None;
    // The last fallback font, kept while it covers the text.
    let mut current: Option<(u32, Font)> = None;
    // The run being built: its source and font.
    let mut run: Option<(Source, Font)> = None;

    let mut at = 0;
    while at < text.len() {
        let rest = &text[at..];
        let c = rest.chars().next().unwrap_or_default();
        let (len, seq) = cluster(rest);

        let chosen = if needs_no_glyph(c) {
            None
        } else if !may_be_emoji(c) {
            Some(pick(c, font, &mut current))
        } else {
            let selector = rest[c.len_utf8()..len].chars().next();
            let text_style = selector == Some(VS15);
            let presentation =
                !text_style && (seq || selector == Some(VS16) || icu::is_emoji_presentation(c));
            let has = |f: &Font| f.unichar_to_glyph(c as i32) != 0;
            let to_emoji = (presentation || (!text_style && !has(font)))
                && emoji_font(&mut emoji, key).is_some_and(has);
            Some(if to_emoji {
                Source::Emoji
            } else {
                pick(c, font, &mut current)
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
                Source::Emoji => emoji.clone().flatten().unwrap_or_else(|| font.clone()),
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

/// The emoji font at `key`'s size, from `slot` or looked up into it.
fn emoji_font(slot: &mut Option<Option<Font>>, key: FontKey) -> Option<&Font> {
    slot.get_or_insert_with(|| {
        let id = system::emoji_face()?;
        fonts::font(FontKey {
            typeface: id,
            ..key
        })
    })
    .as_ref()
}

/// The font for non-emoji `c` (or an emoji not sent to the emoji font): the requested font if
/// it has it, else the current fallback font if that has it, else fontconfig's (cached, and
/// made current), else the requested font.
fn pick(c: char, font: &Font, current: &mut Option<(u32, Font)>) -> Source {
    let u = c as i32;
    if font.unichar_to_glyph(u) != 0 {
        return Source::Requested;
    }
    if let Some((id, f)) = current
        && f.unichar_to_glyph(u) != 0
    {
        return Source::Fallback(*id);
    }
    let Some(tf) = fallback_face(c, font.typeface().font_style()) else {
        return Source::Requested;
    };
    let id = tf.unique_id();
    let mut f = font.clone();
    f.set_typeface(tf);
    *current = Some((id, f));
    Source::Fallback(id)
}

/// fontconfig's face for `c` at `style`, cached per thread.
fn fallback_face(c: char, style: FontStyle) -> Option<Typeface> {
    let key = (
        c as u32,
        *style.weight(),
        *style.width(),
        style.slant() as u8,
    );
    FALLBACK.with_borrow_mut(|cache| {
        if let Some(tf) = cache.get(&key) {
            return tf.clone();
        }
        if cache.len() >= CACHE_LIMIT {
            cache.clear();
        }
        let tf = fonts::mgr().match_family_style_character("", style, &[], c as i32);
        cache.insert(key, tf.clone());
        tf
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
