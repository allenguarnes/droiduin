//! The system font set `android.graphics.fonts.SystemFonts.getAvailableFonts` lists: the fonts
//! Android's standard families and fallback chain resolve to, as AOSP
//! `frameworks/base/graphics/java/android/graphics/fonts/SystemFonts.java` builds it from
//! `fonts.xml`.
//!
//! On Droiduin those are the bundled fonts: Roboto at every `fonts.xml` weight and slant,
//! normal and condensed, Droid Sans Mono, and the other named families and the whole fallback
//! chain ([`families`]), each fallback tagged with its `fonts.xml` locales. Without the bundled
//! fallback fonts, the host files fontconfig picks stand in for the named families (`serif`, and
//! the named fonts behind `casual`, `cursive`, ... when the host has them), for the scripts
//! `fonts.xml` lists fallbacks for (CJK per locale, Arabic, Hebrew, Indic, ...) and for the
//! color emoji font ([`emoji_faces`]). Never every host font: apps see a standard set, as on a
//! device (the full host list is a fingerprint and can be thousands of files).
//!
//! fontconfig is called directly (`dlopen`, the library Skia already loaded): Skia's
//! fontconfig faces don't expose their file, which `Font.getFile` needs. The set is built once
//! per process, on first use (opening every bundled face, or ~70 fontconfig matches).
//!
//! The NDK's `AFontMatcher_match` picks from the same set ([`match_run`]), as Minikin's
//! itemization picks a font for the first run of a text: the family's font when it covers the
//! first character, else a fallback font that does (one of the text's locales first), and the
//! run goes on while that font stays the right one.

use std::ffi::{CStr, CString, c_char, c_int, c_void};
use std::path::PathBuf;
use std::sync::OnceLock;

use libloading::Library;

use super::{families, fonts};

/// A font of the set: a table face id, the `fonts.xml` family it stands for (none for a
/// fallback font), and the `fonts.xml` locale of its fallback family.
pub(crate) struct SystemFont {
    pub id: i32,
    pub family: Option<&'static str>,
    pub locale: Option<&'static str>,
}

/// The `fonts.xml` fallback families: locale, fontconfig language (empty: none), and a
/// character of the script the font must cover. Emoji (`und-Zsye`) is [`emoji_face`].
const FALLBACKS: [(&str, &str, u32); 25] = [
    ("und-Arab", "ar", 0x0627),
    ("und-Ethi", "am", 0x1200),
    ("und-Hebr", "he", 0x05D0),
    ("und-Thai", "th", 0x0E01),
    ("und-Armn", "hy", 0x0531),
    ("und-Geor", "ka", 0x10D0),
    ("und-Deva", "hi", 0x0915),
    ("und-Gujr", "gu", 0x0A95),
    ("und-Guru", "pa", 0x0A15),
    ("und-Taml", "ta", 0x0B95),
    ("und-Mlym", "ml", 0x0D15),
    ("und-Beng", "bn", 0x0995),
    ("und-Telu", "te", 0x0C15),
    ("und-Knda", "kn", 0x0C95),
    ("und-Orya", "or", 0x0B15),
    ("und-Sinh", "si", 0x0D9A),
    ("und-Khmr", "km", 0x1780),
    ("und-Laoo", "lo", 0x0E81),
    ("und-Mymr", "my", 0x1000),
    ("und-Thaa", "dv", 0x0780),
    ("und-Cher", "chr", 0x13A0),
    ("zh-Hans", "zh-cn", 0x4E00),
    ("zh-Hant", "zh-tw", 0x4E00),
    ("ja", "ja", 0x3042),
    ("ko", "ko", 0xAC00),
];

/// The color emoji fonts as table face ids, in fallback order, found once per process: the
/// bundled NotoColorEmoji and NotoColorEmojiFlags, else fontconfig's color emoji font
/// (`emoji:color=true`), else the best match of the `emoji` generic family covering U+1F600.
pub(crate) fn emoji_faces() -> &'static [i32] {
    static FACES: OnceLock<Vec<i32>> = OnceLock::new();
    FACES.get_or_init(|| {
        let bundled: Vec<i32> = families::emoji()
            .filter_map(|def| fonts::file_face(&fonts::bundled_path(def.file)?, def.index, None))
            .collect();
        if !bundled.is_empty() {
            return bundled;
        }
        (|| {
            let fc = Fc::get()?;
            let m = ["emoji:color=true:charset=1f600", "emoji:charset=1f600"]
                .into_iter()
                .find_map(|q| fc.find(q, Some(0x1F600)))?;
            fonts::file_face(&m.file, m.index, None)
        })()
        .into_iter()
        .collect()
    })
}

/// The system font set, built on first use.
pub(crate) fn fonts() -> &'static [SystemFont] {
    static SET: OnceLock<Vec<SystemFont>> = OnceLock::new();
    SET.get_or_init(build)
}

fn build() -> Vec<SystemFont> {
    let mut set = Vec::new();
    // Bundled fonts, as fonts.xml's sans-serif, sans-serif-condensed and monospace.
    let mut bundled = true;
    for family in ["sans-serif", "sans-serif-condensed"] {
        for italic in [false, true] {
            for weight in (100..=900).step_by(100) {
                bundled &= push_bundled(&mut set, family, weight, italic);
            }
        }
    }
    bundled &= push_bundled(&mut set, "monospace", 400, false);
    if bundled && families::bundled() {
        // The rest of fonts.xml, in order; a variable file once per weight it serves.
        let mut seen: Vec<(&str, u32, i32, bool)> = Vec::new();
        for (family, langs, defs) in families::all() {
            for def in defs {
                let key = (def.file, def.index, def.weight, def.italic);
                if seen.contains(&key) {
                    continue;
                }
                seen.push(key);
                let style = Some((def.weight, def.italic));
                let Some(path) = fonts::bundled_path(def.file) else {
                    continue;
                };
                if let Some(id) = fonts::file_face(&path, def.index, style) {
                    let locale = (!langs.is_empty()).then_some(langs);
                    set.push(SystemFont { id, family, locale });
                }
            }
        }
        return set;
    }
    let Some(fc) = Fc::get() else {
        return set;
    };
    // Without bundled fonts those families come from fontconfig too.
    let generics: &[_] = if bundled {
        &[]
    } else {
        &[("sans-serif", true), ("monospace", true)]
    };
    // A static font has its own style, whatever was asked; a variable one takes the style
    // asked for.
    type Key = (PathBuf, u32, Option<(i32, bool)>, Option<&'static str>);
    let mut seen: Vec<Key> = Vec::new();
    let mut add = |set: &mut Vec<SystemFont>, m: Match, style: (i32, bool), family, locale| {
        let key = (m.file, m.index, m.variable.then_some(style), locale);
        if seen.contains(&key) {
            return;
        }
        if let Some(id) = fonts::file_face(&key.0, key.1, key.2) {
            set.push(SystemFont { id, family, locale });
        }
        seen.push(key);
    };
    // The other fonts.xml families: `serif` takes fontconfig's substitute, a named font only
    // a font of that family (Skia's rule; otherwise Droiduin uses Roboto, already listed).
    let named = fonts::NAMED.iter().map(|&(_, font)| (font, false));
    for (family, generic) in generics
        .iter()
        .copied()
        .chain([("serif", true)])
        .chain(named)
    {
        for italic in [false, true] {
            for weight in [400, 700] {
                let slant = if italic { 100 } else { 0 };
                let query = format!("{family}:weight={}:slant={slant}", fc.weight(weight));
                if let Some(m) = fc.find(&query, None)
                    && (generic || m.family_is(family))
                {
                    add(&mut set, m, (weight, italic), Some(family), None);
                }
            }
        }
    }
    for (locale, lang, ch) in FALLBACKS {
        for weight in [400, 700] {
            let mut query = format!(":weight={}:charset={ch:x}", fc.weight(weight));
            if !lang.is_empty() {
                query.push_str(":lang=");
                query.push_str(lang);
            }
            if let Some(m) = fc.find(&query, Some(ch)) {
                add(&mut set, m, (weight, false), None, Some(locale));
            }
        }
    }
    for &id in emoji_faces() {
        set.push(SystemFont {
            id,
            family: None,
            locale: Some("und-Zsye"),
        });
    }
    set
}

/// Adds bundled `family` at `weight`/`italic`; false when it isn't a bundled file.
fn push_bundled(
    set: &mut Vec<SystemFont>,
    family: &'static str,
    weight: i32,
    italic: bool,
) -> bool {
    let Some(id) = fonts::typeface_id(family, weight, italic) else {
        return false;
    };
    if fonts::face_info(id).is_none_or(|i| i.file.is_none()) {
        return false;
    }
    set.push(SystemFont {
        id,
        family: Some(family),
        locale: None,
    });
    true
}

/// The font of the set for the first run of `text` (UTF-16) in `family` at `weight`/`italic`
/// with the comma-separated language tags `locales`, and the run's length in UTF-16 units;
/// `None` for an empty text or an empty set. A family the set lacks is `sans-serif`.
pub(crate) fn match_run(
    family: &str,
    weight: i32,
    italic: bool,
    locales: &str,
    text: &[u16],
) -> Option<(&'static SystemFont, usize)> {
    let set = fonts();
    let first = char::decode_utf16(text.iter().copied())
        .next()?
        .map_or(0xfffd, u32::from);
    let primary = family_font(set, family, weight, italic)?;
    let primary_face = fonts::typeface(primary.id)?;
    let covers = |t: &skia_safe::Typeface, c: u32| t.unichar_to_glyph(c as i32) != 0;
    let (font, face) = if sticks(first) || covers(&primary_face, first) {
        (primary, primary_face.clone())
    } else {
        fallback(set, first, weight, italic, locales)
            .and_then(|f| Some((f, fonts::typeface(f.id)?)))
            .unwrap_or((primary, primary_face.clone()))
    };
    let is_primary = std::ptr::eq(font, primary);
    let mut len = 0;
    for c in char::decode_utf16(text.iter().copied()) {
        let c = c.map_or(0xfffd, u32::from);
        // The family's font takes back what it covers; marks and spaces stay with the run.
        let stays = len == 0
            || sticks(c)
            || if is_primary {
                covers(&face, c)
            } else {
                covers(&face, c) && !covers(&primary_face, c)
            };
        if !stays {
            break;
        }
        len += if c > 0xffff { 2 } else { 1 };
    }
    Some((font, len))
}

/// Whether `c` stays in the run before it (Minikin's sticky characters): spaces, joiners,
/// variation selectors and combining marks.
fn sticks(c: u32) -> bool {
    matches!(c,
        0x20 | 0xa0 | 0x200c | 0x200d | 0xfe00..=0xfe0f | 0xe0100..=0xe01ef
        | 0x0300..=0x036f | 0x1ab0..=0x1aff | 0x1dc0..=0x1dff | 0x20d0..=0x20ff | 0xfe20..=0xfe2f)
}

/// The font of the set standing for `family` (an unknown one: `sans-serif`), closest to the
/// style.
fn family_font(
    set: &'static [SystemFont],
    family: &str,
    weight: i32,
    italic: bool,
) -> Option<&'static SystemFont> {
    // Aliases (`sans-serif-medium`, `arial`, ...) as typefaces resolve them, to a bundled file.
    if let Some(id) = fonts::typeface_id(family, weight, italic)
        && let Some(f) = set.iter().find(|f| f.id == id)
    {
        return Some(f);
    }
    let of = |name: &str| {
        set.iter()
            .filter(|f| f.family.is_some_and(|n| n.eq_ignore_ascii_case(name)))
            .collect::<Vec<_>>()
    };
    let mut named = of(family);
    if named.is_empty() {
        named = of("sans-serif");
    }
    closest(named.into_iter(), weight, italic).or_else(|| set.first())
}

/// A fallback font covering `c`: of one of `locales` first (in order), else any.
fn fallback(
    set: &'static [SystemFont],
    c: u32,
    weight: i32,
    italic: bool,
    locales: &str,
) -> Option<&'static SystemFont> {
    let covering =
        |f: &&SystemFont| fonts::typeface(f.id).is_some_and(|t| t.unichar_to_glyph(c as i32) != 0);
    let fallbacks = || set.iter().filter(|f| f.family.is_none());
    for tag in locales.split(',').map(str::trim).filter(|t| !t.is_empty()) {
        let found = closest(
            fallbacks()
                .filter(|f| {
                    f.locale
                        .is_some_and(|l| l.split(',').any(|l| families::same_language(l, tag)))
                })
                .filter(covering),
            weight,
            italic,
        );
        if found.is_some() {
            return found;
        }
    }
    closest(fallbacks().filter(covering), weight, italic)
        .or_else(|| closest(set.iter().filter(covering), weight, italic))
}

/// The font of `fonts` closest to `weight`/`italic` (slant first, then weight).
fn closest<'a>(
    fonts: impl Iterator<Item = &'a SystemFont>,
    weight: i32,
    italic: bool,
) -> Option<&'a SystemFont> {
    fonts.min_by_key(|f| {
        let info = fonts::face_info(f.id);
        let (w, i) = info.map_or((400, false), |i| (i.weight, i.italic));
        (i != italic, (w - weight).abs())
    })
}

/// A fontconfig match.
struct Match {
    file: PathBuf,
    /// The face in a collection (fontconfig's index without its named-instance bits).
    index: u32,
    variable: bool,
    families: Vec<String>,
}

impl Match {
    fn family_is(&self, name: &str) -> bool {
        self.families.iter().any(|f| f.eq_ignore_ascii_case(name))
    }
}

type Pattern = c_void;

/// The fontconfig functions [`build`] uses.
struct Fc {
    name_parse: unsafe extern "C" fn(*const c_char) -> *mut Pattern,
    config_substitute: unsafe extern "C" fn(*mut c_void, *mut Pattern, c_int) -> c_int,
    default_substitute: unsafe extern "C" fn(*mut Pattern),
    font_match: unsafe extern "C" fn(*mut c_void, *mut Pattern, *mut c_int) -> *mut Pattern,
    destroy: unsafe extern "C" fn(*mut Pattern),
    get_string:
        unsafe extern "C" fn(*mut Pattern, *const c_char, c_int, *mut *const c_char) -> c_int,
    get_integer: unsafe extern "C" fn(*mut Pattern, *const c_char, c_int, *mut c_int) -> c_int,
    get_bool: unsafe extern "C" fn(*mut Pattern, *const c_char, c_int, *mut c_int) -> c_int,
    get_charset:
        unsafe extern "C" fn(*mut Pattern, *const c_char, c_int, *mut *mut c_void) -> c_int,
    has_char: unsafe extern "C" fn(*mut c_void, u32) -> c_int,
    weight_from_ot: unsafe extern "C" fn(c_int) -> c_int,
}

/// `FcResultMatch`.
const MATCHED: c_int = 0;

impl Fc {
    fn get() -> Option<&'static Fc> {
        static FC: OnceLock<Option<Fc>> = OnceLock::new();
        FC.get_or_init(|| {
            // SAFETY: fontconfig's initializers are safe to run (Skia already loaded it);
            // the library is leaked, so the symbols stay valid.
            let lib: &'static Library = Box::leak(Box::new(
                unsafe { Library::new("libfontconfig.so.1") }.ok()?,
            ));
            macro_rules! sym {
                ($name:literal) => {
                    // SAFETY: the declared signature is fontconfig's (fontconfig.h).
                    *unsafe { lib.get(concat!($name, "\0").as_bytes()) }.ok()?
                };
            }
            Some(Fc {
                name_parse: sym!("FcNameParse"),
                config_substitute: sym!("FcConfigSubstitute"),
                default_substitute: sym!("FcDefaultSubstitute"),
                font_match: sym!("FcFontMatch"),
                destroy: sym!("FcPatternDestroy"),
                get_string: sym!("FcPatternGetString"),
                get_integer: sym!("FcPatternGetInteger"),
                get_bool: sym!("FcPatternGetBool"),
                get_charset: sym!("FcPatternGetCharSet"),
                has_char: sym!("FcCharSetHasChar"),
                weight_from_ot: sym!("FcWeightFromOpenType"),
            })
        })
        .as_ref()
    }

    /// fontconfig's weight for OpenType `weight`.
    fn weight(&self, weight: i32) -> i32 {
        // SAFETY: a pure conversion.
        unsafe { (self.weight_from_ot)(weight) }
    }

    /// fontconfig's best match for pattern `query` (as `fc-match` takes it); `None` without
    /// one, or when it lacks character `covers`.
    fn find(&self, query: &str, covers: Option<u32>) -> Option<Match> {
        let query = CString::new(query).ok()?;
        // SAFETY: fontconfig calls on patterns this function owns and destroys; null config is
        // the current one (thread-safe since fontconfig 2.10.91). Strings and the charset
        // point into `found`, read before it is destroyed.
        unsafe {
            let pattern = (self.name_parse)(query.as_ptr());
            if pattern.is_null() {
                return None;
            }
            (self.config_substitute)(std::ptr::null_mut(), pattern, 0);
            (self.default_substitute)(pattern);
            let mut result = 0;
            let found = (self.font_match)(std::ptr::null_mut(), pattern, &mut result);
            (self.destroy)(pattern);
            if found.is_null() {
                return None;
            }
            let m = self.read(found, covers);
            (self.destroy)(found);
            m
        }
    }

    /// The match `found` describes.
    ///
    /// # Safety
    /// `found` is a live pattern.
    unsafe fn read(&self, found: *mut Pattern, covers: Option<u32>) -> Option<Match> {
        let key = |k: &CStr| k.as_ptr();
        // SAFETY: (all calls) `found` is live; out pointers are locals.
        unsafe {
            if let Some(ch) = covers {
                let mut cs = std::ptr::null_mut();
                if (self.get_charset)(found, key(c"charset"), 0, &mut cs) != MATCHED
                    || (self.has_char)(cs, ch) == 0
                {
                    return None;
                }
            }
            let mut s = std::ptr::null();
            if (self.get_string)(found, key(c"file"), 0, &mut s) != MATCHED {
                return None;
            }
            let file = PathBuf::from(CStr::from_ptr(s).to_string_lossy().into_owned());
            let mut index = 0;
            (self.get_integer)(found, key(c"index"), 0, &mut index);
            let mut variable = 0;
            (self.get_bool)(found, key(c"variable"), 0, &mut variable);
            let variable = variable != 0 || index >> 16 != 0;
            let mut families = Vec::new();
            while (self.get_string)(found, key(c"family"), families.len() as c_int, &mut s)
                == MATCHED
            {
                families.push(CStr::from_ptr(s).to_string_lossy().into_owned());
            }
            Some(Match {
                file,
                index: (index & 0xffff) as u32,
                variable,
                families,
            })
        }
    }
}
