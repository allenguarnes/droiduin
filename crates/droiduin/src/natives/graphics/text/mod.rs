//! Text natives: typefaces ([`fonts`]), shaped measurement for `android.graphics.Paint`
//! ([`shape`]), and for `android.text` layouts minikin's word breaker ([`word_breaker`]) and
//! hyphenator ([`hyphenator`]) and ICU's bidi levels ([`icu`]).
//!
//! Measurement and replay share one shaping path and its per-thread cache, so `measureText`
//! and `drawText` agree exactly and a string measured during layout draws without reshaping.
//! Text arguments arrive as a `char[]` range plus the paint's text style; the units are copied
//! into a reused per-thread buffer.

mod fallback;
mod families;
pub(crate) mod fonts;
mod hyphenator;
mod icu;
mod shape;
pub(crate) mod system;
mod word_breaker;

use std::cell::RefCell;
use std::ffi::c_void;
use std::sync::OnceLock;

use jni::objects::{
    JByteArray, JCharArray, JClass, JFieldID, JFloatArray, JIntArray, JObject, JString, JValue,
    ReleaseMode,
};
use jni::sys::{jboolean, jbyteArray, jfloat, jint, jlong};
use jni::{JNIEnv, NativeMethod};
use skia_safe::{Data, PathBuilder, Point, Rect};

pub(crate) use fonts::{FontKey, dir as fonts_dir, font, set_dir};
pub(crate) use shape::{BoldBlob, Shaped, Style, shape};

#[cfg(test)]
pub(crate) use fonts::typeface_id;

use super::{IAE, source, throw};

thread_local! {
    static UNITS: RefCell<Vec<u16>> = const { RefCell::new(Vec::new()) };
    static SCRATCH: RefCell<(Vec<i32>, Vec<u8>)> = const { RefCell::new((Vec::new(), Vec::new())) };
    #[allow(clippy::type_complexity)]
    static BREAKS: RefCell<(Vec<word_breaker::Break>, Vec<u32>, Vec<word_breaker::Run>, Vec<i32>)> =
        const { RefCell::new((Vec::new(), Vec::new(), Vec::new(), Vec::new())) };
}

/// Binds `Paint`'s text natives, `Typeface.nCreate`/`nCreateFromData` and the `android.text.Layout` natives.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    macro_rules! m {
        ($name:literal, $sig:literal, $f:expr) => {
            NativeMethod {
                name: $name.into(),
                sig: $sig.into(),
                fn_ptr: $f as *mut c_void,
            }
        };
    }
    // (char[] text, int start, int count, int bidi, <style>) with <style> =
    // int typeface, float size, float scaleX, float skewX, int flags, float spacing, int features.
    env.register_native_methods(
        "android/graphics/Paint",
        &[
            m!("nMeasure", "([CIIIIFFFIFI)F", measure),
            m!("nWidths", "([CIIIIFFFIFI[FI)F", widths),
            m!("nBreak", "([CIIZFIIFFFIFI[F)I", break_text),
            m!("nBounds", "([CIIIIFFFIFI[F)V", bounds),
            m!("nExtent", "([CIIIIFFFIFI[F)Z", extent),
            m!("nTextPath", "([CIIIIFFFIFIFF)[B", text_path),
            m!("nMetrics", "(IFFFI[F)V", metrics),
            m!(
                "nTextStyle",
                "(Ljava/lang/String;Ljava/lang/String;F)I",
                text_style
            ),
            m!("nGlyphs", "([CIIIIFFFIFI)[I", glyphs),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/Typeface",
        &[
            m!("nCreate", "(Ljava/lang/String;IZ)I", typeface_create),
            m!(
                "nCreateFromData",
                "(Ljava/lang/Object;JJI[I[FII[I)I",
                typeface_from_data
            ),
            m!("nVariation", "(I[I[F)I", variation),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/fonts/Font",
        &[
            m!("nInfo", "(I)[I", face_info),
            m!("nFile", "(I)Ljava/lang/String;", face_file),
            m!("nData", "(I)[B", face_data),
            m!(
                "nGlyphBounds",
                "(IIFFFILandroid/graphics/RectF;)F",
                glyph_bounds
            ),
            m!(
                "nMetrics",
                "(IFFFILandroid/graphics/Paint$FontMetrics;)V",
                font_metrics
            ),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/fonts/SystemFonts",
        &[
            m!("nFonts", "()[I", system_fonts),
            m!("nLocales", "()[Ljava/lang/String;", system_locales),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/text/LineBreaker",
        &[
            m!("nWordBreaks", "([CIII[III[I[I)J", word_breaks),
            m!("nHyphenate", "([CIII[B)Z", hyphenate),
        ],
    )?;
    env.register_native_methods("android/text/Layout", &[m!("nBidi", "([CIII[B)I", bidi)])
}

/// Reads the `droiduin.fonts` system property, the bundled fonts directory.
pub(super) fn init_fonts_dir(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let key = env.new_string("droiduin.fonts")?;
    let v = env
        .call_static_method(
            "java/lang/System",
            "getProperty",
            "(Ljava/lang/String;)Ljava/lang/String;",
            &[(&key).into()],
        )?
        .l()?;
    if !v.is_null() {
        let dir: String = env.get_string(&v.into())?.into();
        set_dir(dir.into());
    }
    Ok(())
}

/// Copies `text[start..start + count]` into the per-thread unit buffer and runs `f` on it, or
/// returns `None` with an exception pending.
fn with_units<R>(
    env: &mut JNIEnv,
    text: &JCharArray,
    start: jint,
    count: jint,
    f: impl FnOnce(&mut JNIEnv, &[u16]) -> Option<R>,
) -> Option<R> {
    UNITS.with_borrow_mut(|units| {
        units.resize(usize::try_from(count).ok()?, 0);
        env.get_char_array_region(text, start, units).ok()?;
        f(env, units)
    })
}

/// Shapes `text[start..start + count]`; `None` with an exception pending on failure.
#[allow(clippy::too_many_arguments)]
fn shaped(
    env: &mut JNIEnv,
    text: &JCharArray,
    start: jint,
    count: jint,
    style: Style,
) -> Option<std::rc::Rc<shape::Shaped>> {
    with_units(env, text, start, count, |env, units| {
        let s = shape(units, &style);
        if s.is_none() {
            throw(env, IAE, "unknown typeface");
        }
        s
    })
}

#[allow(clippy::too_many_arguments)]
fn style(
    bidi: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    features: jint,
) -> Style {
    Style {
        font: FontKey {
            typeface,
            size,
            scale_x,
            skew_x,
            flags,
        },
        spacing,
        features,
        bidi,
    }
}

#[allow(clippy::too_many_arguments)]
extern "system" fn measure<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    bidi: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    features: jint,
) -> jfloat {
    let st = style(
        bidi, typeface, size, scale_x, skew_x, flags, spacing, features,
    );
    shaped(&mut env, &text, start, count, st).map_or(0.0, |s| s.advance)
}

#[allow(clippy::too_many_arguments)]
extern "system" fn widths<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    bidi: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    features: jint,
    out: JFloatArray<'l>,
    out_offset: jint,
) -> jfloat {
    let st = style(
        bidi, typeface, size, scale_x, skew_x, flags, spacing, features,
    );
    let Some(s) = shaped(&mut env, &text, start, count, st) else {
        return 0.0;
    };
    let _ = env.set_float_array_region(&out, out_offset, &s.unit_adv);
    s.advance
}

#[allow(clippy::too_many_arguments)]
extern "system" fn break_text<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    forwards: jboolean,
    max_width: jfloat,
    bidi: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    features: jint,
    out: JFloatArray<'l>,
) -> jint {
    let st = style(
        bidi, typeface, size, scale_x, skew_x, flags, spacing, features,
    );
    let Some(s) = shaped(&mut env, &text, start, count, st) else {
        return 0;
    };
    let (n, w) = s.fit(max_width, forwards != 0);
    let _ = env.set_float_array_region(&out, 0, &[w]);
    n as jint
}

/// `out[0..4]`: the ink bounds of the shaped run; `out[4]`: its cluster count.
#[allow(clippy::too_many_arguments)]
extern "system" fn bounds<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    bidi: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    features: jint,
    out: JFloatArray<'l>,
) {
    let st = style(
        bidi, typeface, size, scale_x, skew_x, flags, spacing, features,
    );
    let Some(s) = shaped(&mut env, &text, start, count, st) else {
        return;
    };
    let r = s.ink_bounds();
    let r = if r.is_empty() { Rect::default() } else { r };
    let clusters = s.cluster_start.iter().filter(|&&c| c).count() as f32;
    let _ = env.set_float_array_region(&out, 0, &[r.left, r.top, r.right, r.bottom, clusters]);
}

/// `out[0..2]`: the lowest ascent and the highest descent over every font the shaped run
/// uses at the layout size, fallback fonts included (minikin's font extent). False when the run
/// has no glyphs.
extern "system" fn extent<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    bidi: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    features: jint,
    out: JFloatArray<'l>,
) -> jboolean {
    let st = style(
        bidi, typeface, size, scale_x, skew_x, flags, spacing, features,
    );
    let Some(s) = shaped(&mut env, &text, start, count, st) else {
        return 0;
    };
    let Some((ascent, descent)) = s.extent() else {
        return 0;
    };
    let _ = env.set_float_array_region(&out, 0, &[ascent, descent]);
    1
}

/// `Paint.nGlyphs` (for `TextRunShaper`): the shaped run's glyphs, packed into one `int[]` (floats as their
/// bits): `[n, advance, ascent, descent, nFonts, nFonts x (face id, flags: 1 fake bold,
/// 2 fake italic), n x (glyph id, font index, x, y)]`. Ascent and descent are the font extent
/// over every font used, as minikin's; fonts are table ids from [`fonts::face_id`].
#[allow(clippy::too_many_arguments)]
extern "system" fn glyphs<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    bidi: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    features: jint,
) -> jni::sys::jintArray {
    let st = style(
        bidi, typeface, size, scale_x, skew_x, flags, spacing, features,
    );
    let Some(s) = shaped(&mut env, &text, start, count, st) else {
        return std::ptr::null_mut();
    };
    let n = s.glyphs.len();
    let mut out: Vec<jint> = Vec::with_capacity(5 + 2 * s.runs.len() + 4 * n);
    let (ascent, descent) = s.extent().unwrap_or_default();
    let (ascent, descent) = (ascent.min(0.0), descent.max(0.0));
    let bits = |f: f32| f.to_bits() as jint;
    out.extend([
        n as jint,
        bits(s.advance),
        bits(ascent),
        bits(descent),
        s.runs.len() as jint,
    ]);
    for r in &s.runs {
        // Synthesis the face needed, not the paint's own fake bold or skew.
        let fake_bold = r.font.is_embolden() && flags & fonts::FAKE_BOLD == 0;
        let fake_italic = r.font.skew_x() != skew_x;
        out.push(fonts::face_id(&r.font.typeface()));
        out.push(jint::from(fake_bold) | jint::from(fake_italic) << 1);
    }
    for (k, r) in s.runs.iter().enumerate() {
        for g in r.start..r.end {
            let p = s.pos[g];
            out.extend([jint::from(s.glyphs[g]), k as jint, bits(p.x), bits(p.y)]);
        }
    }
    let Ok(array) = env.new_int_array(out.len() as jint) else {
        return std::ptr::null_mut();
    };
    if env.set_int_array_region(&array, 0, &out).is_err() {
        return std::ptr::null_mut();
    }
    array.into_raw()
}

/// `Font.nInfo(id)`: `[weight, italic, ttc index, n, n x (axis tag, value bits)]`, or null for
/// an unknown id.
extern "system" fn face_info<'l>(env: JNIEnv<'l>, _: JClass<'l>, id: jint) -> jni::sys::jintArray {
    let Some(info) = fonts::face_info(id) else {
        return std::ptr::null_mut();
    };
    let mut out = vec![
        info.weight,
        jint::from(info.italic),
        info.ttc_index as jint,
        info.axes.len() as jint,
    ];
    for (tag, value) in info.axes {
        out.extend([tag as jint, value.to_bits() as jint]);
    }
    let Ok(array) = env.new_int_array(out.len() as jint) else {
        return std::ptr::null_mut();
    };
    if env.set_int_array_region(&array, 0, &out).is_err() {
        return std::ptr::null_mut();
    }
    array.into_raw()
}

/// `Font.nFile(id)`: the path of the face's font file, or null for a font loaded from memory.
extern "system" fn face_file<'l>(env: JNIEnv<'l>, _: JClass<'l>, id: jint) -> jni::sys::jstring {
    fonts::face_info(id)
        .and_then(|i| i.file)
        .and_then(|f| env.new_string(f.to_string_lossy()).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// `Font.nData(id)`: the face's font file bytes, or null.
extern "system" fn face_data<'l>(env: JNIEnv<'l>, _: JClass<'l>, id: jint) -> jbyteArray {
    fonts::face_data(id)
        .and_then(|b| env.byte_array_from_slice(&b).ok())
        .map_or(std::ptr::null_mut(), |a| a.into_raw())
}

/// Sets float fields `names` of `class` on `obj` to `values`, field ids looked up once into
/// `ids`; `obj` null sets nothing.
fn set_floats<const N: usize>(
    env: &mut JNIEnv,
    ids: &OnceLock<[JFieldID; N]>,
    class: &str,
    names: [&str; N],
    obj: &JObject,
    values: [f32; N],
) {
    if obj.is_null() {
        return;
    }
    let ids = match ids.get() {
        Some(ids) => ids,
        None => {
            let Ok(c) = env.find_class(class) else {
                return;
            };
            let mut found = Vec::with_capacity(N);
            for name in names {
                let Ok(id) = env.get_field_id(&c, name, "F") else {
                    return;
                };
                found.push(id);
            }
            let _ = env.delete_local_ref(c);
            let Ok(found) = found.try_into() else {
                return;
            };
            ids.get_or_init(|| found)
        }
    };
    for (&id, v) in ids.iter().zip(values) {
        if env.set_field_unchecked(obj, id, JValue::Float(v)).is_err() {
            return;
        }
    }
}

/// `Font.nGlyphBounds(face, glyph, size, scaleX, skewX, flags, out)`: glyph `glyph` of face
/// `face` at the paint's font settings, as hwui's `Font_getGlyphBounds` measures it: its ink
/// bounds into the `RectF` `out` (when not null) and its advance returned. The glyph id is
/// truncated to 16 bits as there.
#[allow(clippy::too_many_arguments)]
extern "system" fn glyph_bounds<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    face: jint,
    glyph: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    out: JObject<'l>,
) -> jfloat {
    static RECT: OnceLock<[JFieldID; 4]> = OnceLock::new();
    let key = FontKey {
        typeface: face,
        size,
        scale_x,
        skew_x,
        flags,
    };
    let Some(font) = font(key) else {
        throw(&mut env, IAE, "unknown typeface");
        return 0.0;
    };
    let (mut width, mut b) = ([0.0], [Rect::default()]);
    fonts::widths_bounds(&font, &[glyph as u16], Some(&mut width), &mut b);
    let b = b[0];
    set_floats(
        &mut env,
        &RECT,
        "android/graphics/RectF",
        ["left", "top", "right", "bottom"],
        &out,
        [b.left, b.top, b.right, b.bottom],
    );
    width[0]
}

/// `Font.nMetrics(face, size, scaleX, skewX, flags, out)`: the metrics of face `face` at the
/// paint's font settings into the `Paint.FontMetrics` `out` (when not null), as hwui's
/// `Font_getFontMetrics` gives them.
extern "system" fn font_metrics<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    face: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    out: JObject<'l>,
) {
    static METRICS: OnceLock<[JFieldID; 5]> = OnceLock::new();
    let key = FontKey {
        typeface: face,
        size,
        scale_x,
        skew_x,
        flags,
    };
    let Some(font) = font(key) else {
        return throw(&mut env, IAE, "unknown typeface");
    };
    let (_, m) = font.metrics();
    set_floats(
        &mut env,
        &METRICS,
        "android/graphics/Paint$FontMetrics",
        ["top", "ascent", "descent", "bottom", "leading"],
        &out,
        [m.top, m.ascent, m.descent, m.bottom, m.leading],
    );
}

/// `SystemFonts.nFonts()`: the face ids of the system font set.
extern "system" fn system_fonts<'l>(env: JNIEnv<'l>, _: JClass<'l>) -> jni::sys::jintArray {
    let ids: Vec<jint> = system::fonts().iter().map(|f| f.id).collect();
    let Ok(array) = env.new_int_array(ids.len() as jint) else {
        return std::ptr::null_mut();
    };
    if env.set_int_array_region(&array, 0, &ids).is_err() {
        return std::ptr::null_mut();
    }
    array.into_raw()
}

/// `SystemFonts.nLocales()`: the language tags of the system font set, as `nFonts` orders it
/// (null for a font of no fallback locale).
extern "system" fn system_locales<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
) -> jni::sys::jobjectArray {
    let fonts = system::fonts();
    let Ok(array) = env.new_object_array(fonts.len() as jint, "java/lang/String", JObject::null())
    else {
        return std::ptr::null_mut();
    };
    for (i, font) in fonts.iter().enumerate() {
        let Some(locale) = font.locale else { continue };
        let Ok(s) = env.new_string(locale) else {
            return std::ptr::null_mut();
        };
        if env.set_object_array_element(&array, i as jint, &s).is_err() {
            return std::ptr::null_mut();
        }
        let _ = env.delete_local_ref(s);
    }
    array.into_raw()
}

/// `Paint.getTextPath`: the outlines of the shaped run's glyphs with its left edge at
/// (`x`, `y`) (Java applies the text alignment), as a path record.
#[allow(clippy::too_many_arguments)]
extern "system" fn text_path<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    bidi: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    features: jint,
    x: jfloat,
    y: jfloat,
) -> jbyteArray {
    let st = style(
        bidi, typeface, size, scale_x, skew_x, flags, spacing, features,
    );
    let Some(s) = shaped(&mut env, &text, start, count, st) else {
        return std::ptr::null_mut();
    };
    let mut b = PathBuilder::new();
    for r in &s.runs {
        for g in r.start..r.end {
            if let Some(p) = r.font.get_path(s.glyphs[g]) {
                b.add_path_with_offset(&p, s.pos[g] + Point::new(x, y), None);
            }
        }
    }
    env.byte_array_from_slice(&super::pathops::encode(&b.detach()))
        .map_or(std::ptr::null_mut(), |a| a.into_raw())
}

/// Underline and strike-through placement for `font` as Android's `Paint` reports it
/// (position below the baseline is positive): the font's values, else Skia's defaults.
pub(crate) fn decorations(font: &skia_safe::Font) -> [f32; 4] {
    let (_, m) = font.metrics();
    let size = font.size();
    // SkTextUtils / hwui defaults.
    let thick = size / 18.0;
    [
        m.underline_position().unwrap_or(size / 9.0),
        m.underline_thickness()
            .filter(|t| *t > 0.0)
            .unwrap_or(thick),
        m.strikeout_position().unwrap_or(-size * 6.0 / 21.0),
        m.strikeout_thickness()
            .filter(|t| *t > 0.0)
            .unwrap_or(thick),
    ]
}

extern "system" fn metrics<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    out: JFloatArray<'l>,
) {
    let key = FontKey {
        typeface,
        size,
        scale_x,
        skew_x,
        flags,
    };
    let Some(font) = font(key) else {
        return throw(&mut env, IAE, "unknown typeface");
    };
    let (_, m) = font.metrics();
    let d = decorations(&font);
    let _ = env.set_float_array_region(
        &out,
        0,
        &[
            m.top, m.ascent, m.descent, m.bottom, m.leading, d[0], d[1], d[2], d[3],
        ],
    );
}

/// `Typeface.nVariation`: the typeface id of `typeface` at the variation axes `tags`/`values`
/// ([`fonts::variation_id`]), or -1 when the face has none of them.
extern "system" fn variation<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    typeface: jint,
    tags: JIntArray<'l>,
    values: JFloatArray<'l>,
) -> jint {
    let read = (|| {
        let n = env.get_array_length(&tags).ok()? as usize;
        let (mut t, mut v) = (vec![0; n], vec![0.0; n]);
        env.get_int_array_region(&tags, 0, &mut t).ok()?;
        env.get_float_array_region(&values, 0, &mut v).ok()?;
        Some(t.iter().map(|&t| t as u32).zip(v).collect::<Vec<_>>())
    })();
    read.and_then(|axes| fonts::variation_id(typeface, &axes))
        .unwrap_or(-1)
}

/// `Paint.nTextStyle`: the id of the text style extras (`font-feature-settings`, comma-separated
/// locale tags, word spacing in px; [`shape::extras_id`]), 0 for none. Null strings are empty.
extern "system" fn text_style<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    features: JString<'l>,
    locales: JString<'l>,
    word_spacing: jfloat,
) -> jint {
    let mut read = |s: &JString| -> String {
        if s.is_null() {
            return String::new();
        }
        env.get_string(s).map(String::from).unwrap_or_default()
    };
    let (features, locales) = (read(&features), read(&locales));
    shape::extras_id(&features, &locales, word_spacing)
}

extern "system" fn typeface_create<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    family: JString<'l>,
    weight: jint,
    italic: jboolean,
) -> jint {
    let Ok(family) = env.get_string(&family).map(String::from) else {
        return 0;
    };
    match fonts::typeface_id(&family, weight, italic != 0) {
        Some(id) => id,
        None => {
            throw(&mut env, "java/lang/RuntimeException", "no system typeface");
            0
        }
    }
}

/// `Typeface.nCreateFromData`: registers the font file `source` (a `byte[]` or a
/// `FileDescriptor`, its bytes `[offset, offset + length)` or to the end for a negative
/// `length`; or an `InputStream` read to its end) (see [`fonts::typeface_from_data`];
/// `weight` <= 0 and `italic` < 0 take the font's own) and writes `[weight, italic]` to
/// `out_style`. Returns the face id, or -1 if `source` is not a font (with an `IOException`
/// pending if it could not be read).
#[allow(clippy::too_many_arguments)]
extern "system" fn typeface_from_data<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    source: JObject<'l>,
    offset: jlong,
    length: jlong,
    ttc_index: jint,
    axis_tags: JIntArray<'l>,
    axis_values: JFloatArray<'l>,
    weight: jint,
    italic: jint,
    out_style: JIntArray<'l>,
) -> jint {
    let read = (|| {
        let bytes = if env.is_instance_of(&source, "java/io/FileDescriptor").ok()? {
            Data::new_copy(&source::read_range(&mut env, &source, offset, length)?)
        } else if env.is_instance_of(&source, "java/io/InputStream").ok()? {
            let storage = env.new_byte_array(16 * 1024).ok()?;
            Data::new_copy(&source::read_stream(&mut env, &source, &storage)?)
        } else {
            let data = JByteArray::from(source);
            let len = env.get_array_length(&data).ok()? as i64;
            let (Ok(start), Ok(end)) = (
                usize::try_from(offset),
                usize::try_from(if length < 0 { len } else { offset + length }),
            ) else {
                return None;
            };
            // One copy, straight from the Java array into the face's storage.
            // SAFETY: the critical section only copies the elements; no JNI call happens in it.
            let e =
                unsafe { env.get_array_elements_critical(&data, ReleaseMode::NoCopyBack) }.ok()?;
            // SAFETY: `jbyte` is `i8`, of `u8`'s size and alignment.
            let all: &[u8] = unsafe { std::slice::from_raw_parts(e.as_ptr().cast(), e.len()) };
            Data::new_copy(all.get(start..end)?)
        };
        let n = env.get_array_length(&axis_tags).ok()? as usize;
        let (mut tags, mut values) = (vec![0; n], vec![0.0; n]);
        env.get_int_array_region(&axis_tags, 0, &mut tags).ok()?;
        env.get_float_array_region(&axis_values, 0, &mut values)
            .ok()?;
        let axes: Vec<(u32, f32)> = tags.iter().map(|&t| t as u32).zip(values).collect();
        Some((bytes, axes))
    })();
    let Some((bytes, axes)) = read else {
        return -1;
    };
    let italic = (italic >= 0).then_some(italic > 0);
    match fonts::typeface_from_data(bytes, ttc_index.max(0) as u32, &axes, weight, italic) {
        Some((id, weight, italic)) => {
            let _ = env.set_int_array_region(&out_style, 0, &[weight, italic as jint]);
            id
        }
        None => -1,
    }
}

/// `LineBreaker.nWordBreaks`: the line break opportunities of the paragraph `text[start..end)` from
/// `from` (paragraph-relative) with minikin's word breaker. `runs` holds `run_count` runs of 3
/// ints: end (paragraph-relative), the paint's text style id (its locales) and options
/// (`LineBreakConfig` line break style, word style `<< 4`, `1 << 8` to hyphenate its words).
/// `flags`: 1 resolves auto word styles to phrase, 2 computes hyphenation points, 4 the words'
/// ranges. Writes 3 ints per break into `out` (offset, `| 1 << 31` inside an e-mail address or
/// URL; the word's start and end, or 0) and `offset << 4 | type` per hyphenation point into `hyphens`; their
/// capacities must be `3 * (len + 1)` and `len`. Returns the break count, the hyphenation
/// point count `<< 32` and `1 << 62` if an auto word style asks for a retry with phrases; 0
/// with an exception pending on bad arguments.
#[allow(clippy::too_many_arguments)]
extern "system" fn word_breaks<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    end: jint,
    from: jint,
    runs: JIntArray<'l>,
    run_count: jint,
    flags: jint,
    out: JIntArray<'l>,
    hyphens: JIntArray<'l>,
) -> jlong {
    let Ok(count) = usize::try_from(run_count) else {
        throw(&mut env, IAE, "run count");
        return 0;
    };
    let mut raw = vec![0; count * 3];
    if env.get_int_array_region(&runs, 0, &mut raw).is_err() {
        return 0;
    }
    with_units(&mut env, &text, start, end - start, |env, units| {
        BREAKS.with_borrow_mut(|(breaks, points, run_list, flat)| {
            run_list.clear();
            run_list.extend(raw.as_chunks::<3>().0.iter().map(|r| word_breaker::Run {
                end: r[0].max(0) as usize,
                extras: r[1],
                style: (r[2] & 0xF) as u8,
                word: ((r[2] >> 4) & 0xF) as u8,
                hyphenate: r[2] & (1 << 8) != 0,
            }));
            let want_hyphens = flags & 2 != 0;
            let retry = word_breaker::word_breaks(
                units,
                from.max(0) as usize,
                run_list,
                flags & 1 != 0,
                flags & 4 != 0,
                breaks,
                want_hyphens.then_some(&mut *points),
            );
            flat.clear();
            flat.extend(breaks.iter().flat_map(|b| {
                let bad = if b.bad { i32::MIN } else { 0 };
                [
                    b.offset as i32 | bad,
                    b.word_start as i32,
                    b.word_end as i32,
                ]
            }));
            env.set_int_array_region(&out, 0, flat).ok()?;
            if want_hyphens && !points.is_empty() {
                // SAFETY: u32 and i32 have the same layout.
                let signed = unsafe { &*(points.as_slice() as *const [u32] as *const [i32]) };
                env.set_int_array_region(&hyphens, 0, signed).ok()?;
            }
            let hyphen_count = if want_hyphens { points.len() } else { 0 };
            let n = breaks.len() as jlong | (hyphen_count as jlong) << 32;
            Some(if retry { n | 1 << 62 } else { n })
        })
    })
    .unwrap_or(0)
}

/// `LineBreaker.nHyphenate`: the hyphenation of the word `text[start..end)` with the
/// hyphenator of the paint text style `text_style`'s first locale, one minikin
/// `HyphenationType` per char into `out`; returns whether any is a break.
extern "system" fn hyphenate<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    end: jint,
    text_style: jint,
    out: JByteArray<'l>,
) -> jboolean {
    with_units(&mut env, &text, start, end - start, |env, units| {
        let mut types = Vec::new();
        word_breaker::hyphenate(units, text_style, &mut types);
        let bytes: Vec<i8> = types.iter().map(|&t| t as i8).collect();
        env.set_byte_array_region(&out, 0, &bytes).ok()?;
        Some(bytes.iter().any(|&t| t != 0) as jboolean)
    })
    .unwrap_or(0)
}

/// `Layout.nBidi`: resolves the bidi levels of the paragraph `text[start..end)` into
/// `levels[0..]` with paragraph level `dir` (0, 1, or 0xFE/0xFF for first-strong) and returns
/// the resolved paragraph level, or -1 if ICU failed.
extern "system" fn bidi<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    end: jint,
    dir: jint,
    levels: JByteArray<'l>,
) -> jint {
    with_units(&mut env, &text, start, end - start, |env, units| {
        SCRATCH.with_borrow_mut(|(_, out)| {
            let para = icu::bidi_levels(units, dir as u8, out)?;
            // SAFETY: u8 and i8 have the same layout.
            let signed = unsafe { &*(out.as_slice() as *const [u8] as *const [i8]) };
            env.set_byte_array_region(&levels, 0, signed).ok()?;
            Some(para as jint)
        })
    })
    .unwrap_or(-1)
}
