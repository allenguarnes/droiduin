//! Typefaces and fonts: the bundled AOSP fonts, Android family names, and per-thread `Font`s.
//!
//! Family names map as in AOSP `frameworks/base/data/fonts/fonts.xml`: `sans-serif` and its
//! aliases go to the variable Roboto at the exact requested weight and slant (`wdth` 100, or 75
//! for `sans-serif-condensed`), `monospace` to Droid Sans Mono, `serif` and the other named
//! families (`serif-monospace`, `casual`, `cursive`, ... and their aliases) to their bundled
//! `fonts.xml` fonts ([`families`]), and unknown families to the system font manager
//! (fontconfig). The bundled files load from the directory [`set_dir`] names
//! (`target/framework/fonts`, the `droiduin.fonts` property); without them every family comes
//! from fontconfig. Characters the face lacks fall back at shaping time (`fallback`).
//!
//! Font files an app loads (`Typeface.createFromAsset`, `Font.Builder`, ...) become faces of
//! their own ([`typeface_from_data`]), once per file: loading the same bytes again reuses the
//! first load's Skia face; a family of them is named `"\0<id>,<id>,..."`, and a
//! style request picks the closest of those faces as minikin does (weight distance in hundreds,
//! plus 2 for a slant mismatch).
//!
//! A face missing the requested weight or slant is synthesized as minikin does: fake bold when
//! the request is at least 600 and 200 heavier than the face, fake italic as a skew.
//!
//! A typeface at other variation axes (`Typeface.createFromTypefaceWithVariation`, what a paint's
//! font variation settings give) is a derived face ([`variation_id`]): the base face
//! with those axes changed, a table entry of its own.
//!
//! Typefaces live in a process-wide table indexed by the id `android.graphics.Typeface` keeps.
//! Fonts are cached per thread by (typeface, size, scaleX, skewX, font flags), so a measure call
//! or a paint definition neither locks the table nor builds a font when the key repeats.
//!
//! Glyph advances ([`hint_widths`]) are Android's Skia's (`SkFont::getWidths`, what minikin's
//! `MinikinFontSkia::GetHorizontalAdvances` and `Font.getGlyphBounds` read), AOSP
//! external/skia @ android-15.0.0_r36:
//! - FreeType is sized at the text matrix's scale, `size × scaleX` by `size`, in 26.6 truncated
//!   (`SkScalerContextRec::computeMatrices` with `kFull`, `SkScalarToFDot6`;
//!   `src/ports/SkFontHost_FreeType.cpp` 1035-1037). Skew stays in the remaining matrix, whose
//!   x scale is 1: it never changes an advance (1104-1107, 1371-1378).
//! - Advances are hinted, FreeType's grid-fitted 26.6 advance in whole pixels
//!   ([`hinted_advance`]), when the font's hinting is normal (a paint's default; `HINTING_OFF`
//!   is none), the font has no linear metrics (`LINEAR_TEXT_FLAG`) and the text is axis-aligned:
//!   any skew, a paint's or fake italic's, turns hinting off (`onFilterRec`, `isAxisAligned`,
//!   711-715 and 840-844), and no hinting measures linearly (958-964, 1371-1374).
//! - Text 256 px or larger along an axis is measured at 64 px unhinted and scaled
//!   (`SkStrikeSpec::MakeCanonicalized`, `SkFont::setupForAsPaths`).
//! - Subpixel positioning and fake bold (FreeType emboldening the outline,
//!   `SK_USE_FREETYPE_EMBOLDEN`) leave advances alone.

use std::cell::RefCell;
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::{LazyLock, Mutex, OnceLock};

use skia_safe::font::Edging;
use skia_safe::font_arguments::{VariationPosition, variation_position::Coordinate};
use skia_safe::font_style::{Slant, Weight, Width};
use skia_safe::{
    Data, Font, FontArguments, FontHinting, FontMgr, FontStyle, FourByteTag, Typeface,
};

use super::families::{self, FontDef};

// android.graphics.Paint flags that change glyphs or metrics.
pub(super) const ANTI_ALIAS: i32 = 1;
pub(super) const FAKE_BOLD: i32 = 32;
pub(super) const LINEAR_TEXT: i32 = 64;
const SUBPIXEL_TEXT: i32 = 128;
const EMBEDDED_BITMAP_TEXT: i32 = 1024;
/// `Paint.HINTING_OFF`, a bit of its own in the flags droiduin's `Paint` passes (Android keeps
/// hinting in the paint's `SkFont`). Unlike linear text it keeps the layout size truncated.
const HINTING_OFF: i32 = 0x10000;
const FONT_FLAGS: i32 =
    ANTI_ALIAS | FAKE_BOLD | LINEAR_TEXT | SUBPIXEL_TEXT | EMBEDDED_BITMAP_TEXT | HINTING_OFF;

/// Font cache entries per thread; a UI uses a few text styles at a time.
const FONT_CACHE: usize = 8;

/// How much Android's fake bold grows glyph outlines at `size`, in pixels. Android's Skia
/// (`SK_USE_FREETYPE_EMBOLDEN`) emboldens with FreeType's `FT_Outline_Embolden` at strength
/// `FT_MulFix(units_per_EM, y_scale) / SK_OUTLINE_EMBOLDEN_DIVISOR` in 26.6 fixed point, the
/// divisor 34 for the Android framework (the host's Skia strokes instead, by a size-interpolated
/// width). `FT_Outline_EmboldenXY` moves every edge out by half the strength and the outline
/// half the strength right and up: the glyph grows by the strength rightwards and upwards, its
/// left and bottom edges in place.
pub(crate) fn embolden_strength(size: f32) -> f32 {
    const SK_OUTLINE_EMBOLDEN_DIVISOR: i64 = 34;
    // Skia's FreeType `setupSize` sets the char height SkScalarToFDot6(size) (truncated) at 72
    // dpi; FreeType's y_scale is FT_DivFix(height, units_per_EM), and FT_MulFix(units_per_EM,
    // y_scale) gives the height back exactly (the rounding error stays under half a unit).
    let height = (size * 64.0) as i64;
    (height / SK_OUTLINE_EMBOLDEN_DIVISOR) as f32 / 64.0
}

/// Skew of a synthesized italic (Skia's and minikin's fake italic).
pub(super) const FAKE_ITALIC_SKEW: f32 = -0.25;

static DIR: OnceLock<PathBuf> = OnceLock::new();

/// Sets the bundled fonts directory; only the first call counts, and only before first use.
/// Starts seeding the table (fontconfig init and the default faces, ~20 ms) on a thread of its
/// own, so that it overlaps the app's startup instead of delaying its first `Typeface`.
pub(crate) fn set_dir(dir: PathBuf) {
    // Absolute: `Font.getFile` reports it, and the app may change directory.
    let dir = std::path::absolute(&dir).unwrap_or(dir);
    if DIR.set(dir).is_ok() {
        std::thread::spawn(|| drop(table()));
    }
}

/// The path of bundled font file `file`, if it is there.
pub(crate) fn bundled_path(file: &str) -> Option<PathBuf> {
    Some(dir()?.join(file)).filter(|p| p.is_file())
}

/// The bundled fonts directory, if [`set_dir`] named one.
pub(crate) fn dir() -> Option<&'static PathBuf> {
    // Tests use the bundled fonts when `framework/fonts/build.sh` has fetched them.
    #[cfg(test)]
    DIR.get_or_init(|| {
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/framework/fonts")
    });
    DIR.get()
}

/// The system font manager (fontconfig), created once: each `FontMgr::new()` reloads the
/// whole fontconfig configuration (~10 ms).
struct SharedMgr(FontMgr);

// SAFETY: `SkFontMgr` is thread-safe: its refcount is atomic (`SkRefCnt`), and the fontconfig
// manager serializes every fontconfig call behind a global mutex (`FCLocker`) and its typeface
// cache behind `fTFCacheMutex` (skia `src/ports/SkFontMgr_fontconfig.cpp`). It is never mutated
// through this handle.
unsafe impl Send for SharedMgr {}
// SAFETY: as for `Send`.
unsafe impl Sync for SharedMgr {}

pub(crate) fn mgr() -> &'static FontMgr {
    static MGR: OnceLock<SharedMgr> = OnceLock::new();
    &MGR.get_or_init(|| SharedMgr(FontMgr::new())).0
}

struct Face {
    weight: i32,
    italic: bool,
    typeface: Typeface,
    fake_bold: bool,
    fake_italic: bool,
    /// The bundled file the face comes from, for `Font.getFile`; other faces ask Skia.
    file: Option<PathBuf>,
}

struct Table {
    faces: Vec<Face>,
    /// Face ids by family name, for [`typeface_id`] and [`variation_id`].
    ids: HashMap<Box<str>, Vec<i32>>,
    /// Unsynthesized face ids by Skia typeface id, for [`face_id`].
    by_uid: HashMap<u32, i32>,
    loaded: bool,
    roboto: Option<Typeface>,
    mono: Option<Typeface>,
    /// Font files apps loaded, one per entry [`typeface_from_data`] made.
    files: Vec<Loaded>,
}

/// A font file an app loaded, the request it came with, and the table entry it made.
struct Loaded {
    /// Shared by every load of the same bytes.
    data: Data,
    ttc_index: u32,
    axes: Box<[(u32, f32)]>,
    /// The weight and italic asked for (`<= 0` and `None`: the font's own).
    request: (i32, Option<bool>),
    id: i32,
}

impl Loaded {
    /// Whether this is face `ttc_index` of `data` at variation `axes`.
    fn is(&self, data: &Data, ttc_index: u32, axes: &[(u32, f32)]) -> bool {
        self.ttc_index == ttc_index
            && self.axes.len() == axes.len()
            && self
                .axes
                .iter()
                .zip(axes)
                .all(|(a, b)| a.0 == b.0 && a.1.to_bits() == b.1.to_bits())
            && self.data.as_bytes() == data.as_bytes()
    }
}

/// What an earlier load of a font file gives a new one ([`Table::earlier`]).
enum Earlier {
    /// The same request: its entry's id, weight and italic.
    Entry(i32, i32, bool),
    /// Another style of the same face: the bytes and Skia face to share.
    Face(Data, Typeface),
    None,
}

static TABLE: LazyLock<Mutex<Table>> = LazyLock::new(|| {
    Mutex::new(Table {
        faces: Vec::new(),
        ids: HashMap::new(),
        by_uid: HashMap::new(),
        loaded: false,
        roboto: None,
        mono: None,
        files: Vec::new(),
    })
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
    /// A bundled `fonts.xml` family.
    Bundled(&'static [FontDef]),
    /// A fontconfig family name.
    System(&'a str),
}

/// `fonts.xml` families of one named font, as fontconfig names them, for when the bundled fonts
/// are missing: that font when the host has it, else the default (Roboto).
pub(super) const NAMED: [(&str, &str); 5] = [
    ("casual", "Coming Soon"),
    ("cursive", "Dancing Script"),
    ("sans-serif-smallcaps", "Carrois Gothic SC"),
    ("serif-monospace", "Cutive Mono"),
    ("source-sans-pro", "Source Sans Pro"),
];

/// Maps a family name per AOSP `fonts.xml` (families and aliases; weight-suffixed aliases such
/// as `sans-serif-medium` are split off by `Typeface` before they get here).
fn family(name: &str) -> Family<'_> {
    const SANS: &[&str] = &["sans-serif", "arial", "helvetica", "tahoma", "verdana"];
    const MONO: &[&str] = &["monospace", "sans-serif-monospace", "monaco"];
    const SERIF_MONO: &[&str] = &["serif-monospace", "courier", "courier new"];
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
    } else {
        let name = if is(SERIF) {
            "serif"
        } else if is(SERIF_MONO) {
            "serif-monospace"
        } else {
            name
        };
        match families::named(name) {
            Some(fonts) if families::bundled() => Family::Bundled(fonts),
            _ if name == "serif" => Family::System("serif"),
            _ => match NAMED.iter().find(|f| f.0.eq_ignore_ascii_case(name)) {
                Some((_, font)) => Family::System(font),
                None => Family::System(name),
            },
        }
    }
}

impl Table {
    /// What earlier loads of face `ttc_index` of `data` at variation `axes` give a load with
    /// `request` (weight, italic).
    fn earlier(
        &self,
        data: &Data,
        ttc_index: u32,
        axes: &[(u32, f32)],
        request: (i32, Option<bool>),
    ) -> Earlier {
        let mut same = self.files.iter().filter(|f| f.is(data, ttc_index, axes));
        let Some(first) = same.next() else {
            return Earlier::None;
        };
        match std::iter::once(first)
            .chain(same)
            .find(|f| f.request == request)
        {
            Some(f) => {
                let e = &self.faces[f.id as usize];
                Earlier::Entry(f.id, e.weight, e.italic)
            }
            None => Earlier::Face(
                first.data.clone(),
                self.faces[first.id as usize].typeface.clone(),
            ),
        }
    }

    /// The id of `family`'s face at `weight`/`italic`, if already in the table.
    fn find(&self, family: &str, weight: i32, italic: bool) -> Option<i32> {
        self.ids.get(family)?.iter().copied().find(|&i| {
            let f = &self.faces[i as usize];
            f.weight == weight && f.italic == italic
        })
    }

    /// Adds `face` as a face of `family`; returns its id.
    fn push(&mut self, family: &str, face: Face) -> i32 {
        let id = self.faces.len() as i32;
        self.faces.push(face);
        match self.ids.get_mut(family) {
            Some(ids) => ids.push(id),
            None => {
                self.ids.insert(family.into(), vec![id]);
            }
        }
        id
    }

    fn load(&mut self) {
        if self.loaded {
            return;
        }
        self.loaded = true;
        let Some(dir) = dir() else { return };
        // Mapped, not read: the pages are the page cache's, shared by every app process, and
        // only the tables shaping touches become resident.
        let read = |name: &str| mgr().new_from_data(Data::from_filename(dir.join(name))?, None);
        self.roboto = read("Roboto-Regular.ttf");
        self.mono = read("DroidSansMono.ttf");
    }

    /// The face for `name` at `weight`/`italic`, or `None` if nothing matches at all.
    fn face(&mut self, name: &str, weight: i32, italic: bool) -> Option<Face> {
        if let Some(ids) = name.strip_prefix('\0') {
            return self.loaded_face(ids, weight, italic);
        }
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
        let bundled = |file: &str| dir().map(|d| d.join(file));
        let (typeface, file) = match family(name) {
            Family::Sans { width } => (roboto(width), bundled("Roboto-Regular.ttf")),
            Family::Mono => (self.mono.clone(), bundled("DroidSansMono.ttf")),
            Family::Bundled(fonts) => {
                // The family's closest font, synthesized as minikin does for the rest.
                let def = families::closest(fonts, weight, italic);
                return Some(Face {
                    weight,
                    italic,
                    typeface: families::open(def)?,
                    fake_bold: weight >= 600 && weight - def.weight >= 200,
                    fake_italic: italic && !def.italic,
                    file: bundled_path(def.file),
                });
            }
            Family::System(query) => {
                let slant = if italic {
                    Slant::Italic
                } else {
                    Slant::Upright
                };
                let style = FontStyle::new(Weight::from(weight), Width::NORMAL, slant);
                let mgr = mgr();
                let system = mgr.match_family_style(query, style);
                let bundled = system.is_none().then(|| bundled("Roboto-Regular.ttf"));
                let typeface = system
                    .or_else(|| roboto(100.0))
                    .or_else(|| mgr.legacy_make_typeface(None, style));
                (typeface, bundled.flatten())
            }
        };
        // `file` names a bundled file only when the face really came from it.
        let file = file.filter(|_| typeface.is_some() && self.roboto.is_some());
        let typeface = typeface.or_else(|| {
            // No bundled fonts: everything comes from fontconfig.
            let style = FontStyle::new(Weight::from(weight), Width::NORMAL, Slant::Upright);
            let mgr = mgr();
            mgr.match_family_style(name, style)
                .or_else(|| mgr.legacy_make_typeface(None, style))
        })?;
        let style = typeface.font_style();
        let have = *style.weight();
        Some(Face {
            weight,
            italic,
            fake_bold: weight >= 600 && weight - have >= 200,
            fake_italic: italic && style.slant() == Slant::Upright,
            typeface,
            file,
        })
    }

    /// The face of loaded-font family `name` (comma-separated face ids `ids`) closest to
    /// `weight`/`italic`, synthesizing what it lacks.
    fn loaded_face(&self, ids: &str, weight: i32, italic: bool) -> Option<Face> {
        let base = ids
            .split(',')
            .filter_map(|id| self.faces.get(id.parse::<usize>().ok()?))
            .min_by_key(|f| (f.weight - weight).abs() + if f.italic != italic { 200 } else { 0 })?;
        Some(Face {
            weight,
            italic,
            fake_bold: weight >= 600 && weight - base.weight >= 200,
            fake_italic: italic && !base.italic,
            typeface: base.typeface.clone(),
            file: base.file.clone(),
        })
    }
}

/// Registers font file `data` (face `ttc_index` of a collection, at variation `axes` as
/// `(tag, value)`) as a face. Its weight and slant come from the font unless `weight` is
/// positive or `italic` given. Returns the face's id, weight and italic; `None` if `data` is
/// not a font.
///
/// A file loaded again (the same bytes, index and axes, as each `Font.Builder.build` or asset
/// read brings) reuses the first load: the same request returns its entry, another style gets
/// an entry over the same Skia face, so the bytes, the FreeType face and Skia's glyph caches
/// exist once.
pub(crate) fn typeface_from_data(
    data: Data,
    ttc_index: u32,
    axes: &[(u32, f32)],
    weight: i32,
    italic: Option<bool>,
) -> Option<(i32, i32, bool)> {
    let request = (weight, italic);
    let (data, typeface) = match table().earlier(&data, ttc_index, axes, request) {
        Earlier::Entry(id, weight, italic) => return Some((id, weight, italic)),
        Earlier::Face(data, typeface) => (data, typeface),
        Earlier::None => {
            let typeface = from_data(data.clone(), ttc_index, axes)?;
            (data, typeface)
        }
    };
    let style = typeface.font_style();
    let face_weight = if weight > 0 { weight } else { *style.weight() };
    let face_italic = italic.unwrap_or(style.slant() != Slant::Upright);
    let mut t = table();
    // Another thread may have loaded the same request meanwhile.
    if let Earlier::Entry(id, weight, italic) = t.earlier(&data, ttc_index, axes, request) {
        return Some((id, weight, italic));
    }
    let family = format!("\0{}", t.faces.len());
    let face = Face {
        weight: face_weight,
        italic: face_italic,
        typeface,
        fake_bold: false,
        fake_italic: false,
        file: None,
    };
    let id = t.push(&family, face);
    t.files.push(Loaded {
        data,
        ttc_index,
        axes: axes.into(),
        request,
        id,
    });
    Some((id, face_weight, face_italic))
}

/// Registers face `ttc_index` of system font file `path` (mapped, not read) as a table entry
/// that knows its file: at the font's own weight and slant, or for a variable font at `style`
/// (weight on its `wght` axis, italic). Returns its id; `None` if the file is not a font.
pub(crate) fn file_face(path: &Path, ttc_index: u32, style: Option<(i32, bool)>) -> Option<i32> {
    let data = Data::from_filename(path)?;
    let mut typeface = from_data(data.clone(), ttc_index, &[])?;
    let own = typeface.font_style();
    let (weight, italic) = style.unwrap_or((*own.weight(), own.slant() != Slant::Upright));
    let wght = u32::from_be_bytes(*b"wght");
    if style.is_some()
        && typeface
            .variation_design_parameters()
            .is_some_and(|axes| axes.iter().any(|a| *a.tag == wght))
    {
        typeface = from_data(data, ttc_index, &[(wght, weight as f32)])?;
    }
    let mut t = table();
    let family = format!("\0{}", t.faces.len());
    let face = Face {
        weight,
        italic,
        typeface,
        fake_bold: false,
        fake_italic: false,
        file: Some(path.to_owned()),
    };
    Some(t.push(&family, face))
}

/// A Skia face of font file `data`: face `ttc_index` of a collection, at variation `axes`.
fn from_data(data: Data, ttc_index: u32, axes: &[(u32, f32)]) -> Option<Typeface> {
    let typeface = mgr().new_from_data(data, ttc_index)?;
    if axes.is_empty() {
        return Some(typeface);
    }
    let coords: Vec<Coordinate> = axes
        .iter()
        .map(|&(tag, value)| Coordinate {
            axis: FourByteTag::new(tag),
            value,
        })
        .collect();
    let args = FontArguments::new().set_variation_design_position(VariationPosition {
        coordinates: &coords,
    });
    typeface.clone_with_arguments(&args)
}

/// The face of table entry `typeface` with variation `axes` (`(tag, value)`, later ones
/// winning) applied over its current axis values, as a table entry of its own, shared by later
/// requests for the same axes. Axes the face lacks are dropped (as AOSP's `Paint`); `None` when
/// none remain or the id is unknown. The derived face keeps the base's weight, slant and
/// synthesis.
pub(crate) fn variation_id(typeface: i32, axes: &[(u32, f32)]) -> Option<i32> {
    let mut t = table();
    let base = t.faces.get(usize::try_from(typeface).ok()?)?;
    let supported = base
        .typeface
        .variation_design_parameters()
        .unwrap_or_default();
    let mut wanted: Vec<(u32, f32)> = Vec::with_capacity(axes.len());
    for &(tag, value) in axes {
        if !supported.iter().any(|a| *a.tag == tag) {
            continue;
        }
        match wanted.iter_mut().find(|w| w.0 == tag) {
            Some(w) => w.1 = value,
            None => wanted.push((tag, value)),
        }
    }
    if wanted.is_empty() {
        return None;
    }
    wanted.sort_by_key(|w| w.0);
    let mut family = format!("\u{1}{typeface}");
    for (tag, value) in &wanted {
        family.push_str(&format!(",{tag:08x}={:08x}", value.to_bits()));
    }
    let base = &t.faces[typeface as usize];
    if let Some(i) = t.find(&family, base.weight, base.italic) {
        return Some(i);
    }
    let mut coords = base
        .typeface
        .variation_design_position()
        .unwrap_or_default();
    for &(tag, value) in &wanted {
        match coords.iter_mut().find(|c| *c.axis == tag) {
            Some(c) => c.value = value,
            None => coords.push(Coordinate {
                axis: FourByteTag::new(tag),
                value,
            }),
        }
    }
    let args = FontArguments::new().set_variation_design_position(VariationPosition {
        coordinates: &coords,
    });
    let face = Face {
        weight: base.weight,
        italic: base.italic,
        typeface: base.typeface.clone_with_arguments(&args)?,
        fake_bold: base.fake_bold,
        fake_italic: base.fake_italic,
        file: base.file.clone(),
    };
    Some(t.push(&family, face))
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
                t.push(family, face);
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
    if let Some(i) = t.find(family, weight, italic) {
        return Some(i);
    }
    let face = t.face(family, weight, italic)?;
    Some(t.push(family, face))
}

/// The table id of `typeface` itself, unsynthesized: a font shaping picked (fallback fonts
/// included), as `PositionedGlyphs.getFont` reports it. An entry already holding that face
/// without synthesis is reused; otherwise one is added (family `"\0<id>"`, like a loaded
/// font), once per Skia face.
pub(crate) fn face_id(typeface: &Typeface) -> i32 {
    let uid = typeface.unique_id();
    let mut t = table();
    if let Some(&id) = t.by_uid.get(&uid) {
        return id;
    }
    let same = |f: &Face| f.typeface.unique_id() == uid;
    let id = match t
        .faces
        .iter()
        .position(|f| same(f) && !f.fake_bold && !f.fake_italic)
    {
        Some(i) => i as i32,
        None => {
            let file = t
                .faces
                .iter()
                .find(|f| same(f))
                .and_then(|f| f.file.clone());
            let style = typeface.font_style();
            let face = Face {
                weight: *style.weight(),
                italic: style.slant() != Slant::Upright,
                typeface: typeface.clone(),
                fake_bold: false,
                fake_italic: false,
                file,
            };
            let family = format!("\0{}", t.faces.len());
            t.push(&family, face)
        }
    };
    t.by_uid.insert(uid, id);
    id
}

/// What `android.graphics.fonts.Font` reports about a table entry.
pub(crate) struct FaceInfo {
    pub weight: i32,
    pub italic: bool,
    pub ttc_index: u32,
    /// The font file when known: bundled ones; `None` for system fonts (Skia's fontconfig
    /// faces don't expose their path) and fonts loaded from memory.
    pub file: Option<PathBuf>,
    /// Variation axis values as `(tag, value)`.
    pub axes: Vec<(u32, f32)>,
}

/// The file, collection index, style and axes of table entry `id`.
pub(crate) fn face_info(id: i32) -> Option<FaceInfo> {
    let (typeface, weight, italic, file) = {
        let t = table();
        let f = t.faces.get(usize::try_from(id).ok()?)?;
        (f.typeface.clone(), f.weight, f.italic, f.file.clone())
    };
    // Skia's fontconfig faces name no resource: their file stays unknown (`getFile` null).
    let file = file.or_else(|| typeface.resource_name().map(PathBuf::from));
    let ttc_index = typeface.to_existing_font_data().map_or(0, |(_, i)| i);
    let axes = typeface
        .variation_design_position()
        .unwrap_or_default()
        .iter()
        .map(|c| (*c.axis, c.value))
        .collect();
    Some(FaceInfo {
        weight,
        italic,
        ttc_index,
        file,
        axes,
    })
}

/// The style table entry `id` stands for (weight, italic), synthesis included.
pub(crate) fn style(id: i32) -> Option<(i32, bool)> {
    let t = table();
    let f = t.faces.get(usize::try_from(id).ok()?)?;
    Some((f.weight, f.italic))
}

/// The Skia face of table entry `id`.
pub(crate) fn typeface(id: i32) -> Option<Typeface> {
    Some(
        table()
            .faces
            .get(usize::try_from(id).ok()?)?
            .typeface
            .clone(),
    )
}

/// The font file bytes of table entry `id`, for a font with no file.
pub(crate) fn face_data(id: i32) -> Option<Vec<u8>> {
    let typeface = table()
        .faces
        .get(usize::try_from(id).ok()?)?
        .typeface
        .clone();
    typeface.to_font_bytes().map(|(bytes, _)| bytes)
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
            // No hinting measures linearly in Skia's FreeType scaler, as linear metrics do.
            .set_linear_metrics(key.flags & (LINEAR_TEXT | HINTING_OFF) != 0)
            .set_subpixel(key.flags & SUBPIXEL_TEXT != 0)
            .set_embedded_bitmaps(key.flags & EMBEDDED_BITMAP_TEXT != 0)
            .set_edging(if key.flags & ANTI_ALIAS != 0 {
                Edging::AntiAlias
            } else {
                Edging::Alias
            });
        if key.flags & HINTING_OFF != 0 {
            f.set_hinting(FontHinting::None);
        } else {
            set_hinting(&mut f);
        }
        if fonts.len() < FONT_CACHE {
            fonts.push((key, f.clone()));
        } else {
            fonts[*next] = (key, f.clone());
            *next = (*next + 1) % FONT_CACHE;
        }
        Some(f)
    })
}

/// Sets `font`'s hinting as Android's Skia hints its face: normal hinting with FreeType's
/// autohinter off (`FT_LOAD_NO_AUTOHINT`), so TrueType fonts without hinting bytecode (Roboto
/// and most of `fonts.xml`) draw unhinted, as `None` draws them here (the host's Skia would
/// autohint them), while bytecode-hinted and CFF fonts hint natively, as `Normal` does. A
/// TrueType font with only a control value program (`prep`, no `fpgm`: Google Sans Flex,
/// Roboto Flex) has no glyph hinting either; hinting it here would change its advances, which
/// Android keeps (measured against the emulator). Hinted advances are rounded after shaping
/// ([`hinted_advance`]).
pub(crate) fn set_hinting(font: &mut Font) {
    let tf = font.typeface();
    let has = |tag: &[u8; 4]| {
        tf.get_table_size(u32::from_be_bytes(*tag))
            .is_some_and(|n| n > 0)
    };
    let native = has(b"fpgm") || has(b"CFF ") || has(b"CFF2");
    font.set_hinting(if native {
        FontHinting::Normal
    } else {
        FontHinting::None
    });
}

/// The size text lays out at (hwui's `MinikinUtils::prepareMinikinPaint`): the paint's size for
/// linear text, else (`HINTING_OFF` too) truncated to whole pixels. Shaping, kerning, letter
/// spacing, glyph bounds and the font extent use it; drawing and font metrics use the paint's
/// own size.
pub(crate) fn layout_size(key: &FontKey) -> f32 {
    if key.flags & LINEAR_TEXT != 0 {
        key.size
    } else {
        key.size.trunc()
    }
}

/// Unhinted glyph widths per font state, per thread: a Skia width lookup costs a strike lookup
/// per call, and shaping asks for every run. Entries hold the widths found so far by glyph id
/// (NaN for not yet).
struct Widths {
    /// Typeface id, the bits of size, scale X and skew X, and whether the font measures
    /// linearly (skew and linear metrics change a natively hinted font's widths).
    key: (u32, u32, u32, u32, bool),
    widths: Vec<f32>,
}

/// Fonts whose widths are kept per thread.
const WIDTHS_CACHE: usize = 8;

thread_local! {
    static WIDTHS: RefCell<(Vec<Widths>, usize)> = const { RefCell::new((Vec::new(), 0)) };
}

/// `font`'s widths of `glyphs` into `out`, as `Font::get_widths` gives them, from the
/// per-thread cache where known.
pub(crate) fn widths(font: &Font, glyphs: &[skia_safe::GlyphId], out: &mut [f32]) {
    let key = (
        font.typeface().unique_id(),
        font.size().to_bits(),
        font.scale_x().to_bits(),
        font.skew_x().to_bits(),
        font.is_linear_metrics(),
    );
    WIDTHS.with_borrow_mut(|(cache, next)| {
        let i = match cache.iter().position(|w| w.key == key) {
            Some(i) => i,
            None => {
                let entry = Widths {
                    key,
                    widths: Vec::new(),
                };
                if cache.len() < WIDTHS_CACHE {
                    cache.push(entry);
                    cache.len() - 1
                } else {
                    let i = *next;
                    cache[i] = entry;
                    *next = (i + 1) % WIDTHS_CACHE;
                    i
                }
            }
        };
        let table = &mut cache[i].widths;
        let mut missing = false;
        for (o, &g) in out.iter_mut().zip(glyphs) {
            *o = table.get(g as usize).copied().unwrap_or(f32::NAN);
            missing |= o.is_nan();
        }
        if missing {
            font.get_widths(glyphs, out);
            let max = glyphs.iter().copied().max().unwrap_or(0) as usize;
            if table.len() <= max {
                table.resize(max + 1, f32::NAN);
            }
            for (&g, &w) in glyphs.iter().zip(out.iter()) {
                table[g as usize] = w;
            }
        }
    });
}

/// Whether `font`'s advances are hinted on Android (module docs): whole pixels,
/// [`hinted_advance`] of the unhinted ones. Not for linear text or `HINTING_OFF`, skewed text
/// (fake italic included) or text measured as paths. Color bitmap fonts (emoji) keep their
/// own advances.
fn hints(font: &Font) -> bool {
    !font.is_linear_metrics()
        && font.skew_x() == 0.0
        && !as_path(font)
        && !traits(&font.typeface()).color_bitmap
}

/// Turns `font`'s [`widths`] into its advances as Android's Skia gives them (module docs). The
/// one place advances are hinted: shaping and per-glyph measurement both go through it. (The
/// host's Skia already measures text past the glyph cache as paths.)
pub(crate) fn hint_widths(font: &Font, widths: &mut [f32]) {
    if !hints(font) {
        return;
    }
    // FreeType's size request, `size × scaleX` in 26.6 truncated (`SkScalarToFDot6`). Where
    // [`set_hinting`] left hinting to us and the face asks for integer ppems, the hinted advance
    // scales by the rounded ppem: whole sizes (all layout at scale X 1) are unchanged.
    let p64 = (font.size() * font.scale_x() * 64.0) as i32;
    let ppem = if p64 % 64 != 0
        && font.hinting() == FontHinting::None
        && traits(&font.typeface()).integer_ppem
    {
        ((p64 + 32) & !63) as f32 / p64 as f32
    } else {
        1.0
    };
    for w in widths.iter_mut() {
        *w = hinted_advance(*w * ppem);
    }
}

/// FreeType's hinted advance from an unhinted `width` at a whole-pixel size: the 26.6 value
/// rounded to whole pixels (`FT_PIX_ROUND`), so 18.5 px becomes 19. Android's fonts carry no
/// hinting bytecode, so this is all hinting changes.
pub(crate) fn hinted_advance(width: f32) -> f32 {
    ((width * 64.0).round() + 32.0).div_euclid(64.0).max(0.0)
}

/// Text this many pixels or larger along a text-matrix axis Skia measures as paths
/// (`SkStrikeSpec::ShouldDrawAsPath`, its memory limit).
const PATH_LIMIT: f32 = 256.0;
/// The size Skia measures text it handles as paths at (`kCanonicalTextSizeForPaths`).
const PATH_SIZE: f32 = 64.0;

/// Whether Skia measures `font`'s text as paths (`SkStrikeSpec::ShouldDrawAsPath`): 256 px or
/// more along a text matrix axis.
fn as_path(font: &Font) -> bool {
    let size = font.size();
    let (scale_x, skew_x) = (size * font.scale_x(), size * font.skew_x());
    let limit = PATH_LIMIT * PATH_LIMIT;
    scale_x * scale_x > limit || skew_x * skew_x + size * size > limit
}

/// Advances (into `widths`, when given: [`hint_widths`]) and ink bounds of `glyphs` in `font`, as
/// Android's Skia gives them (`SkFont::getWidthsBounds`, AOSP external/skia @
/// android-15.0.0_r36): bounds are the glyph images' whole-pixel boxes. Text too large for a
/// glyph cache is measured as Skia does it, at 64 px unhinted and scaled. Fake bold grows the
/// outline as Android's FreeType emboldening does ([`embolden_strength`]): rightwards and
/// upwards, the advance unchanged.
pub(crate) fn widths_bounds(
    font: &Font,
    glyphs: &[skia_safe::GlyphId],
    widths: Option<&mut [f32]>,
    bounds: &mut [skia_safe::Rect],
) {
    if let Some(w) = widths {
        self::widths(font, glyphs, w);
        hint_widths(font, w);
    }
    let size = font.size();
    let as_path = as_path(font);
    // A changed copy only when needed: this runs per glyph per frame for some apps.
    let mut changed;
    let f = if as_path || font.is_embolden() {
        changed = font.clone();
        if as_path {
            // `SkFont::setupForAsPaths`.
            changed
                .set_size(PATH_SIZE)
                .set_hinting(FontHinting::None)
                .set_subpixel(true)
                .set_embedded_bitmaps(false);
        }
        // The host's Skia emboldens otherwise (by stroking): measured unemboldened, grown below.
        changed.set_embolden(false);
        &changed
    } else {
        font
    };
    let bold = font.is_embolden().then(|| embolden_strength(f.size()));
    f.get_bounds(glyphs, bounds, None);
    if let Some(s) = bold {
        // Skia's glyph bounds are the emboldened outline's, rounded out.
        for (b, &g) in bounds.iter_mut().zip(glyphs) {
            if let Some(path) = f.get_path(g) {
                let o = path.bounds();
                *b = skia_safe::Rect::new(
                    o.left.floor(),
                    (o.top - s).floor(),
                    (o.right + s).ceil(),
                    o.bottom.ceil(),
                );
            }
        }
    }
    if as_path {
        let scale = size / PATH_SIZE;
        for b in bounds.iter_mut() {
            *b = skia_safe::Rect::new(
                b.left * scale,
                b.top * scale,
                b.right * scale,
                b.bottom * scale,
            );
        }
    }
}

/// What shaping needs to know of a face's tables, remembered per thread: shaping asks for every
/// run, and a table lookup goes through FreeType.
#[derive(Clone, Copy)]
struct Traits {
    /// Color bitmap glyphs (a `CBDT` table, as minikin checks).
    color_bitmap: bool,
    /// `head` flags bit 3, "force ppem to integer values": FreeType's hinted TrueType loads
    /// scale by the rounded ppem (AOSP external/freetype `src/truetype/ttobjs.c`
    /// `tt_size_reset` 1416-1428, `ttdriver.c` 483-486; the ppem is the 26.6 size rounded,
    /// `src/base/ftobjs.c` `FT_Request_Metrics` 3353-3364).
    integer_ppem: bool,
}

fn traits(typeface: &Typeface) -> Traits {
    thread_local! {
        static SEEN: RefCell<Vec<(u32, Traits)>> = const { RefCell::new(Vec::new()) };
    }
    let id = typeface.unique_id();
    SEEN.with_borrow_mut(|seen| {
        if let Some(&(_, t)) = seen.iter().find(|s| s.0 == id) {
            return t;
        }
        let mut head = [0u8; 18];
        let read = typeface.get_table_data(u32::from_be_bytes(*b"head"), &mut head);
        let t = Traits {
            color_bitmap: typeface
                .get_table_size(u32::from_be_bytes(*b"CBDT"))
                .is_some_and(|n| n > 0),
            integer_ppem: read == head.len() && head[17] & 8 != 0,
        };
        if seen.len() >= 64 {
            seen.clear();
        }
        seen.push((id, t));
        t
    })
}

/// Whether `typeface` has color bitmap glyphs ([`Traits`]).
pub(crate) fn is_color_bitmap(typeface: &Typeface) -> bool {
    traits(typeface).color_bitmap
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
        assert_eq!(family("Cantarell"), Family::System("Cantarell"));
        if families::bundled() {
            let named = |n| Family::Bundled(families::named(n).unwrap());
            assert_eq!(family("georgia"), named("serif"));
            assert_eq!(family("casual"), named("casual"));
            assert_eq!(family("Courier New"), named("serif-monospace"));
        } else {
            assert_eq!(family("georgia"), Family::System("serif"));
            assert_eq!(family("casual"), Family::System("Coming Soon"));
        }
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
        // Repeated requests reuse the entry; the seeded ones are found by name too.
        assert_eq!(
            typeface_id("sans-serif-condensed", 400, false),
            Some(condensed)
        );
        assert_eq!(typeface_id("sans-serif", 700, false), Some(1));
        // Roboto's bold is a variable instance at wght 700: not synthesized on top.
        assert!(!table().faces[1].fake_bold);
        assert_eq!(hinted_advance(18.497), 19.0);
        assert_eq!(hinted_advance(18.49), 18.0);
        // 'n' (1131 units) at 19 px: 671.53 / 64 px rounds up, as on Android.
        let key = FontKey {
            typeface: 0,
            size: 19.2,
            scale_x: 1.0,
            skew_x: 0.0,
            flags: ANTI_ALIAS,
        };
        let f = font(FontKey {
            size: layout_size(&key),
            ..key
        })
        .unwrap();
        assert!(hints(&f));
        let n = f.unichar_to_glyph('n' as i32);
        let mut w = [0.0];
        f.get_widths(&[n], &mut w);
        assert_eq!(hinted_advance(w[0]), 11.0);
        assert_eq!(hinted_advance(0.2), 0.0);
        // Mono has no bold face: synthesized.
        let mono_bold = typeface_id("monospace", 700, false).unwrap();
        assert!(table().faces[mono_bold as usize].fake_bold);
    }

    #[test]
    fn widths_bounds_past_the_glyph_cache() {
        if !bundled() {
            eprintln!("skipped: run framework/fonts/build.sh");
            return;
        }
        let at = |size: f32, flags: i32| {
            let f = font(FontKey {
                typeface: 0,
                size,
                scale_x: 1.0,
                skew_x: 0.0,
                flags,
            })
            .unwrap();
            let g = f.unichar_to_glyph('n' as i32);
            let (mut w, mut b) = ([0.0], [skia_safe::Rect::default()]);
            widths_bounds(&f, &[g], Some(&mut w), &mut b);
            (w[0], b[0])
        };
        // Up to 256 px: hinted advance, whole-pixel bounds.
        let (w, b) = at(256.0, ANTI_ALIAS);
        assert_eq!((w.fract(), b.left.fract(), b.top.fract()), (0.0, 0.0, 0.0));
        // Past it: Skia's 64 px unhinted measurement, scaled (fake bold too).
        for flags in [ANTI_ALIAS, ANTI_ALIAS | FAKE_BOLD] {
            let (w64, b64) = at(64.0, flags | LINEAR_TEXT);
            let (w, b) = at(640.0, flags);
            assert_eq!(w, w64 * 10.0);
            assert_eq!(
                b,
                skia_safe::Rect::new(
                    b64.left * 10.0,
                    b64.top * 10.0,
                    b64.right * 10.0,
                    b64.bottom * 10.0
                )
            );
        }
    }

    #[test]
    fn advances_follow_skias_hinting() {
        if !bundled() {
            eprintln!("skipped: run framework/fonts/build.sh");
            return;
        }
        let at = |size: f32, scale_x: f32, skew_x: f32, flags: i32| {
            let f = font(FontKey {
                typeface: 0,
                size,
                scale_x,
                skew_x,
                flags,
            })
            .unwrap();
            let mut w = [0.0];
            widths(&f, &[f.unichar_to_glyph('n' as i32)], &mut w);
            hint_widths(&f, &mut w);
            w[0]
        };
        // Roboto's 'n' advances 1131 of 2048 units: 11.044921875 px unhinted at 20 px.
        let unhinted = 1131.0 * 20.0 / 2048.0;
        assert_eq!(at(20.0, 1.0, 0.0, ANTI_ALIAS), 11.0);
        // Skew (a paint's or fake italic's) turns Skia's hinting off, as do linear text and
        // HINTING_OFF; subpixel positioning and fake bold change nothing.
        assert_eq!(at(20.0, 1.0, -0.25, ANTI_ALIAS), unhinted);
        assert_eq!(at(20.0, 1.0, 0.5, ANTI_ALIAS | FAKE_BOLD), unhinted);
        assert_eq!(at(20.0, 1.0, 0.0, ANTI_ALIAS | LINEAR_TEXT), unhinted);
        assert_eq!(at(20.0, 1.0, 0.0, ANTI_ALIAS | HINTING_OFF), unhinted);
        assert_eq!(at(20.0, 1.0, 0.0, ANTI_ALIAS | SUBPIXEL_TEXT), 11.0);
        assert_eq!(at(20.0, 1.0, 0.0, ANTI_ALIAS | FAKE_BOLD), 11.0);
        // Scale X sizes FreeType: rounded at 26 px (14.358) and 40 px (22.09), not scaled after.
        assert_eq!(at(20.0, 1.3, 0.0, ANTI_ALIAS), 14.0);
        assert_eq!(at(20.0, 2.0, 0.0, ANTI_ALIAS), 22.0);
        assert_eq!(at(20.0, 2.0, -0.25, ANTI_ALIAS), 2.0 * unhinted);
        // Roboto asks for integer ppems: 10 × 0.97 = 9.6875 px in 26.6 hints at 10 ppem
        // (5.52 rounds to 6), where 9.6875 would give 5.35.
        assert_eq!(at(10.0, 0.97, 0.0, ANTI_ALIAS), 6.0);
        assert_eq!(
            at(10.0, 0.97, 0.0, ANTI_ALIAS | LINEAR_TEXT),
            1131.0 * 620.0 / 64.0 / 2048.0
        );
        // Past 256 px: measured as paths, unhinted (1131 × 300 / 2048).
        assert!((at(300.0, 1.0, 0.0, ANTI_ALIAS) - 165.67383).abs() < 1e-3);
        // HINTING_OFF lays out at the truncated size, linear text at the paint's.
        let key = |flags| FontKey {
            typeface: 0,
            size: 13.5,
            scale_x: 1.0,
            skew_x: 0.0,
            flags,
        };
        assert_eq!(layout_size(&key(HINTING_OFF)), 13.0);
        assert_eq!(layout_size(&key(LINEAR_TEXT)), 13.5);
    }

    #[test]
    fn shaped_faces() {
        if !bundled() {
            eprintln!("skipped: run framework/fonts/build.sh");
            return;
        }
        // The seeded unsynthesized entry is reused; a synthesized one is not.
        let regular = table().faces[0].typeface.clone();
        assert_eq!(face_id(&regular), 0);
        let mono_bold = typeface_id("monospace", 700, false).unwrap();
        let mono = table().faces[mono_bold as usize].typeface.clone();
        assert_eq!(face_id(&mono), 3);
        let info = face_info(0).unwrap();
        assert!(info.file.unwrap().ends_with("Roboto-Regular.ttf"));
        assert_eq!((info.weight, info.italic, info.ttc_index), (400, false, 0));
        let wght = u32::from_be_bytes(*b"wght");
        assert!(info.axes.contains(&(wght, 400.0)));
        assert!(face_data(3).is_some_and(|d| d.len() > 1000));
    }

    #[test]
    fn loaded_fonts() {
        if !bundled() {
            eprintln!("skipped: run framework/fonts/build.sh");
            return;
        }
        let data = Data::from_filename(dir().unwrap().join("DroidSansMono.ttf")).unwrap();
        assert!(typeface_from_data(Data::new_copy(b"not a font"), 0, &[], 0, None).is_none());
        let (id, weight, italic) = typeface_from_data(data.clone(), 0, &[], 0, None).unwrap();
        assert_eq!((weight, italic), (400, false));
        let (bold, ..) = typeface_from_data(data, 0, &[], 700, None).unwrap();
        let family = format!("\0{id},{bold}");
        // The family's own faces resolve to themselves; styles in between pick the closest.
        assert_eq!(typeface_id(&format!("\0{id}"), 400, false), Some(id));
        let semi = typeface_id(&family, 600, false).unwrap() as usize;
        let t = table();
        let semi = &t.faces[semi];
        assert!(
            !semi.fake_bold
                && semi.typeface.unique_id() == t.faces[bold as usize].typeface.unique_id()
        );
        drop(t);
        let italic = typeface_id(&family, 400, true).unwrap() as usize;
        assert!(table().faces[italic].fake_italic);
    }

    #[test]
    fn loaded_once() {
        if !bundled() {
            eprintln!("skipped: run framework/fonts/build.sh");
            return;
        }
        // Copies of one file, as each `Font.Builder.build` reads it again.
        let file = std::fs::read(dir().unwrap().join("DroidSansMono.ttf")).unwrap();
        let load = |weight, axes: &[(u32, f32)]| {
            typeface_from_data(Data::new_copy(&file), 0, axes, weight, None).unwrap()
        };
        let (first, ..) = load(0, &[]);
        assert_eq!(load(0, &[]).0, first);
        // Another style: an entry of its own over the same Skia face and bytes.
        let (bold, weight, _) = load(700, &[]);
        assert_ne!(bold, first);
        assert_eq!(weight, 700);
        let t = table();
        let face = |id: i32| &t.faces[id as usize].typeface;
        assert_eq!(face(first).unique_id(), face(bold).unique_id());
        let bytes = |id| {
            t.files
                .iter()
                .find(|f| f.id == id)
                .unwrap()
                .data
                .as_bytes()
                .as_ptr()
        };
        assert_eq!(bytes(first), bytes(bold));
        drop(t);
        // Another variation is another face.
        let wght = u32::from_be_bytes(*b"wght");
        assert_ne!(load(0, &[(wght, 500.0)]).0, first);
    }
}
