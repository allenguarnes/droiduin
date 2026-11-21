//! Typefaces and fonts: the bundled AOSP fonts, Android family names, and per-thread `Font`s.
//!
//! Family names map as in AOSP `frameworks/base/data/fonts/fonts.xml`: `sans-serif` and its
//! aliases go to the variable Roboto at the exact requested weight and slant (`wdth` 100, or 75
//! for `sans-serif-condensed`), `monospace` to Droid Sans Mono, and `serif` (Noto Serif is OFL,
//! so not bundled) and unknown families to the system font manager (fontconfig). The bundled
//! files load from the directory [`set_dir`] names (`target/framework/fonts`, the
//! `droiduin.fonts` property); without it every family comes from fontconfig. Scripts the face
//! lacks fall back to fontconfig at shaping time ([`fallback`]).
//!
//! A face missing the requested weight or slant is synthesized as minikin does: fake bold when
//! the request is at least 600 and 200 heavier than the face, fake italic as a skew.
//!
//! Typefaces live in a process-wide table indexed by the id `android.graphics.Typeface` keeps.
//! Fonts are cached per thread by (typeface, size, scaleX, skewX, font flags), so a measure call
//! or a paint definition neither locks the table nor builds a font when the key repeats.

use std::cell::RefCell;
use std::path::PathBuf;
use std::sync::{Mutex, OnceLock};

use skia_safe::font::Edging;
use skia_safe::font_arguments::{VariationPosition, variation_position::Coordinate};
use skia_safe::font_style::{Slant, Weight, Width};
use skia_safe::{
    Data, Font, FontArguments, FontHinting, FontMgr, FontStyle, FourByteTag, Typeface,
};

// android.graphics.Paint flags that change glyphs or metrics.
pub(super) const ANTI_ALIAS: i32 = 1;
const FAKE_BOLD: i32 = 32;
const LINEAR_TEXT: i32 = 64;
const FONT_FLAGS: i32 = ANTI_ALIAS | FAKE_BOLD | LINEAR_TEXT;

/// Font cache entries per thread; a UI uses a few text styles at a time.
const FONT_CACHE: usize = 8;

/// Skew of a synthesized italic (Skia's and minikin's fake italic).
const FAKE_ITALIC_SKEW: f32 = -0.25;

static DIR: OnceLock<PathBuf> = OnceLock::new();

/// Sets the bundled fonts directory; only the first call counts, and only before first use.
pub(crate) fn set_dir(dir: PathBuf) {
    let _ = DIR.set(dir);
}

fn dir() -> Option<&'static PathBuf> {
    // Tests use the bundled fonts when `framework/fonts/build.sh` has fetched them.
    #[cfg(test)]
    DIR.get_or_init(|| {
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/framework/fonts")
    });
    DIR.get()
}

struct Face {
    family: Box<str>,
    weight: i32,
    italic: bool,
    typeface: Typeface,
    fake_bold: bool,
    fake_italic: bool,
}

struct Table {
    faces: Vec<Face>,
    loaded: bool,
    roboto: Option<Typeface>,
    mono: Option<Typeface>,
}

static TABLE: Mutex<Table> = Mutex::new(Table {
    faces: Vec::new(),
    loaded: false,
    roboto: None,
    mono: None,
});

/// Table ids 0..4, which `Typeface`'s static initializer assumes without a native call (JNI
/// `FindClass` initializes the class before its natives are registered).
const SEEDED: [(&str, i32); 4] = [
    ("sans-serif", 400),
    ("sans-serif", 700),
    ("serif", 400),
    ("monospace", 400),
];

/// What an Android family name resolves to.
#[derive(Debug, PartialEq)]
enum Family<'a> {
    /// Roboto at `wdth` (100 normal, 75 condensed).
    Sans {
        width: f32,
    },
    Mono,
    /// A fontconfig family name.
    System(&'a str),
}

/// Maps a family name per AOSP `fonts.xml` (families and aliases; weight-suffixed aliases such
/// as `sans-serif-medium` are split off by `Typeface` before they get here).
fn family(name: &str) -> Family<'_> {
    const SANS: &[&str] = &["sans-serif", "arial", "helvetica", "tahoma", "verdana"];
    const MONO: &[&str] = &["monospace", "sans-serif-monospace", "monaco"];
    const SERIF: &[&str] = &[
        "serif",
        "serif-bold",
        "times",
        "times new roman",
        "palatino",
        "georgia",
        "baskerville",
        "goudy",
        "fantasy",
        "itc stone serif",
    ];
    let is = |list: &[&str]| list.iter().any(|f| f.eq_ignore_ascii_case(name));
    if is(SANS) {
        Family::Sans { width: 100.0 }
    } else if name.eq_ignore_ascii_case("sans-serif-condensed") {
        Family::Sans { width: 75.0 }
    } else if is(MONO) {
        Family::Mono
    } else if is(SERIF) {
        Family::System("serif")
    } else {
        Family::System(name)
    }
}

impl Table {
    fn load(&mut self) {
        if self.loaded {
            return;
        }
        self.loaded = true;
        let Some(dir) = dir() else { return };
        let mgr = FontMgr::new();
        let read = |name: &str| {
            let bytes = std::fs::read(dir.join(name)).ok()?;
            mgr.new_from_data(Data::new_copy(&bytes), None)
        };
        self.roboto = read("Roboto-Regular.ttf");
        self.mono = read("DroidSansMono.ttf");
    }

    /// The face for `name` at `weight`/`italic`, or `None` if nothing matches at all.
    fn face(&mut self, name: &str, weight: i32, italic: bool) -> Option<Face> {
        self.load();
        let roboto = |width: f32| {
            let coords = [
                coord(b"wght", weight.clamp(100, 900) as f32),
                coord(b"wdth", width),
                coord(b"ital", if italic { 1.0 } else { 0.0 }),
            ];
            let args = FontArguments::new().set_variation_design_position(VariationPosition {
                coordinates: &coords,
            });
            self.roboto.as_ref()?.clone_with_arguments(&args)
        };
        let typeface = match family(name) {
            Family::Sans { width } => roboto(width),
            Family::Mono => self.mono.clone(),
            Family::System(query) => {
                let slant = if italic {
                    Slant::Italic
                } else {
                    Slant::Upright
                };
                let style = FontStyle::new(Weight::from(weight), Width::NORMAL, slant);
                let mgr = FontMgr::new();
                mgr.match_family_style(query, style)
                    .or_else(|| roboto(100.0))
                    .or_else(|| mgr.legacy_make_typeface(None, style))
            }
        }
        .or_else(|| {
            // No bundled fonts: everything comes from fontconfig.
            let style = FontStyle::new(Weight::from(weight), Width::NORMAL, Slant::Upright);
            let mgr = FontMgr::new();
            mgr.match_family_style(name, style)
                .or_else(|| mgr.legacy_make_typeface(None, style))
        })?;
        let style = typeface.font_style();
        let have = *style.weight();
        Some(Face {
            family: name.into(),
            weight,
            italic,
            fake_bold: weight >= 600 && weight - have >= 200,
            fake_italic: italic && style.slant() == Slant::Upright,
            typeface,
        })
    }
}

fn coord(tag: &[u8; 4], value: f32) -> Coordinate {
    Coordinate {
        axis: FourByteTag::from_chars(
            tag[0] as char,
            tag[1] as char,
            tag[2] as char,
            tag[3] as char,
        ),
        value,
    }
}

fn table() -> std::sync::MutexGuard<'static, Table> {
    let mut t = TABLE.lock().unwrap_or_else(|e| e.into_inner());
    if t.faces.is_empty() {
        for (family, weight) in SEEDED {
            if let Some(face) = t.face(family, weight, false) {
                t.faces.push(face);
            }
        }
    }
    t
}

/// The table index of `family` at `weight`/`italic`, matching it on first use. A family the
/// system does not know falls back to the default typeface.
pub(crate) fn typeface_id(family: &str, weight: i32, italic: bool) -> Option<i32> {
    let mut t = table();
    if t.faces.len() < SEEDED.len() {
        return None;
    }
    if let Some(i) = t
        .faces
        .iter()
        .position(|f| &*f.family == family && f.weight == weight && f.italic == italic)
    {
        return Some(i as i32);
    }
    let face = t.face(family, weight, italic)?;
    t.faces.push(face);
    Some(t.faces.len() as i32 - 1)
}

/// Font parameters as `Paint` passes them.
#[derive(Clone, Copy, Debug)]
pub(crate) struct FontKey {
    pub typeface: i32,
    pub size: f32,
    pub scale_x: f32,
    pub skew_x: f32,
    pub flags: i32,
}

impl FontKey {
    /// Bitwise equality on the fields that change the font (so NaN keys still hit).
    pub fn same(&self, o: &FontKey) -> bool {
        self.typeface == o.typeface
            && self.size.to_bits() == o.size.to_bits()
            && self.scale_x.to_bits() == o.scale_x.to_bits()
            && self.skew_x.to_bits() == o.skew_x.to_bits()
            && (self.flags ^ o.flags) & FONT_FLAGS == 0
    }

    /// The fields [`same`](Self::same) compares, for hashing.
    pub fn bits(&self) -> [u32; 5] {
        [
            self.typeface as u32,
            self.size.to_bits(),
            self.scale_x.to_bits(),
            self.skew_x.to_bits(),
            (self.flags & FONT_FLAGS) as u32,
        ]
    }
}

thread_local! {
    static FONTS: RefCell<(Vec<(FontKey, Font)>, usize)> =
        RefCell::new((Vec::with_capacity(FONT_CACHE), 0));
    static FALLBACK: FontMgr = FontMgr::new();
}

/// The system font manager, for scripts the requested face lacks.
pub(super) fn fallback() -> FontMgr {
    FALLBACK.with(|m| m.clone())
}

/// The font for `key`, or `None` for an unknown typeface id.
pub(crate) fn font(key: FontKey) -> Option<Font> {
    FONTS.with_borrow_mut(|(fonts, next)| {
        if let Some((_, f)) = fonts.iter().find(|(k, _)| k.same(&key)) {
            return Some(f.clone());
        }
        let (typeface, fake_bold, fake_italic) = {
            let t = table();
            let face = t.faces.get(usize::try_from(key.typeface).ok()?)?;
            (face.typeface.clone(), face.fake_bold, face.fake_italic)
        };
        let mut f = Font::from_typeface(typeface, key.size);
        let skew = key.skew_x + if fake_italic { FAKE_ITALIC_SKEW } else { 0.0 };
        f.set_scale_x(key.scale_x)
            .set_skew_x(skew)
            .set_embolden(key.flags & FAKE_BOLD != 0 || fake_bold)
            .set_linear_metrics(key.flags & LINEAR_TEXT != 0)
            // Fractional advances and positions, as Android measures (SkShaper rounds a
            // non-subpixel font's advances); slight hinting is y-only, so it keeps them.
            .set_subpixel(true)
            .set_hinting(FontHinting::Slight)
            .set_edging(if key.flags & ANTI_ALIAS != 0 {
                Edging::AntiAlias
            } else {
                Edging::Alias
            });
        if fonts.len() < FONT_CACHE {
            fonts.push((key, f.clone()));
        } else {
            fonts[*next] = (key, f.clone());
            *next = (*next + 1) % FONT_CACHE;
        }
        Some(f)
    })
}

#[cfg(test)]
pub(super) mod tests {
    use super::*;

    /// Whether `framework/fonts/build.sh` has fetched the bundled fonts tests use.
    pub fn bundled() -> bool {
        dir().is_some_and(|d| d.join("Roboto-Regular.ttf").is_file())
    }

    #[test]
    fn family_mapping() {
        assert_eq!(family("sans-serif"), Family::Sans { width: 100.0 });
        assert_eq!(family("Arial"), Family::Sans { width: 100.0 });
        assert_eq!(family("sans-serif-condensed"), Family::Sans { width: 75.0 });
        assert_eq!(family("monospace"), Family::Mono);
        assert_eq!(family("georgia"), Family::System("serif"));
        assert_eq!(family("Cantarell"), Family::System("Cantarell"));
    }

    #[test]
    fn bundled_faces() {
        if !bundled() {
            eprintln!("skipped: run framework/fonts/build.sh");
            return;
        }
        let name = |id: i32| {
            let t = table();
            t.faces[id as usize].typeface.family_name()
        };
        assert_eq!(name(0), "Roboto");
        assert_eq!(name(1), "Roboto");
        assert_eq!(name(3), "Droid Sans Mono");
        // Variable instances: bold is wider than regular, condensed narrower.
        let width = |id: i32| {
            let f = font(FontKey {
                typeface: id,
                size: 20.0,
                scale_x: 1.0,
                skew_x: 0.0,
                flags: ANTI_ALIAS,
            })
            .unwrap();
            f.measure_str("Hamburgefonstiv", None).0
        };
        let condensed = typeface_id("sans-serif-condensed", 400, false).unwrap();
        assert!(width(1) > width(0) && width(condensed) < width(0));
        // Mono has no bold face: synthesized.
        let mono_bold = typeface_id("monospace", 700, false).unwrap();
        assert!(table().faces[mono_bold as usize].fake_bold);
    }
}
