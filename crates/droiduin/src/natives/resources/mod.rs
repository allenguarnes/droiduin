//! Natives of `android.content.res.AssetManager` (resource table, themes,
//! attribute resolution) and `XmlBlock.Parser` (in [`xml`]).
//!
//! Handles: an AssetManager is an `Arc<Assets>` (`Arc::into_raw`), a theme a
//! `Box<ThemeHandle>` that keeps its AssetManager alive, an XML parser a
//! `Box<XmlState>`. Values cross as int rows in `TypedArray`'s layout,
//! written into caller-owned `int[]`s; strings cross as pool indices that Java
//! decodes once and caches. Cookies on the Java side are APK index + 1, as in
//! AOSP.

mod assets;
mod palette;
mod style;
mod xml;

pub(crate) use palette::install as install_palette;

use std::cell::RefCell;
use std::ffi::c_void;
use std::ptr;
use std::sync::{Arc, Mutex};

use apk::{Config, PoolStr};
use jni::objects::{JClass, JIntArray, JObjectArray, JString};
use jni::sys::{jboolean, jint, jintArray, jlong, jsize, jstring};
use jni::{JNIEnv, NativeMethod};

use super::graphics::bitmap;
use assets::Assets;
use style::{STYLE_NUM_ENTRIES, Scratch, Selected, Theme};
use xml::XmlState;

const ASSET_MANAGER: &str = "android/content/res/AssetManager";

/// A theme and the AssetManager it resolves against.
struct ThemeHandle {
    assets: Arc<Assets>,
    theme: Mutex<Theme>,
}

/// Buffers reused by `nativeApplyStyle` and `nativeRetrieveAttributes`.
#[derive(Default)]
struct JniScratch {
    attrs_in: Vec<jint>,
    attrs: Vec<u32>,
    values: Vec<jint>,
    indices: Vec<jint>,
    style: Scratch,
}

thread_local! {
    static SCRATCH: RefCell<JniScratch> = RefCell::default();
    static UTF16: RefCell<Vec<u16>> = const { RefCell::new(Vec::new()) };
}

/// Binds the resource natives. A classpath without the framework (e.g. the
/// launcher smoke test) has no `AssetManager`; registration is then skipped.
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(ASSET_MANAGER) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    macro_rules! m {
        ($name:literal, $sig:literal, $f:expr) => {
            NativeMethod {
                name: $name.into(),
                sig: $sig.into(),
                fn_ptr: $f as *mut c_void,
            }
        };
    }
    env.register_native_methods(
        ASSET_MANAGER,
        &[
            m!("nativeCreate", "([Ljava/lang/String;)J", create),
            m!("nativeDestroy", "(J)V", destroy),
            m!(
                "nativeSetConfiguration",
                "(JIILjava/lang/String;IIIIIIIIIIIIIIII)V",
                set_configuration
            ),
            m!("nativeGetResourceValue", "(JIZ[I)Z", get_resource_value),
            m!(
                "nativeGetPooledString",
                "(JII)Ljava/lang/String;",
                get_pooled_string
            ),
            m!(
                "nativeGetResourceName",
                "(JII)Ljava/lang/String;",
                get_resource_name
            ),
            m!(
                "nativeGetIdentifier",
                "(JLjava/lang/String;)I",
                get_identifier
            ),
            m!("nativeGetResourceArray", "(JI)[I", get_resource_array),
            m!("nativeOpenXml", "(JILjava/lang/String;I)J", open_xml),
            m!(
                "nativeDecodeImage",
                "(JILjava/lang/String;II[I)J",
                decode_image
            ),
            m!("nativeThemeCreate", "(J)J", theme_create),
            m!("nativeThemeDestroy", "(J)V", theme_destroy),
            m!("nativeThemeApplyStyle", "(JIZ)Z", theme_apply_style),
            m!("nativeThemeCopy", "(JJ)V", theme_copy),
            m!(
                "nativeThemeGetAttributeValue",
                "(JIZ[I)Z",
                theme_get_attribute_value
            ),
            m!(
                "nativeThemeGetChangingConfigurations",
                "(J)I",
                theme_get_changing_configurations
            ),
            m!("nativeApplyStyle", "(JJII[I[I[I)V", apply_style),
            m!(
                "nativeRetrieveAttributes",
                "(JJ[I[I[I)V",
                retrieve_attributes
            ),
        ],
    )?;
    xml::register(env)
}

/// A Java string from a pool string, built from UTF-16 so supplementary
/// characters survive (JNI's `NewStringUTF` takes modified UTF-8).
fn new_string(env: &JNIEnv, s: PoolStr<'_>) -> jstring {
    UTF16.with_borrow_mut(|buf| {
        buf.clear();
        buf.extend(s.utf16());
        let raw = env.get_raw();
        // SAFETY: `raw` is the live JNIEnv of this call; `buf` is a valid
        // UTF-16 buffer of the given length for the duration of the call.
        unsafe {
            match (**raw).NewString {
                Some(new) => new(raw, buf.as_ptr(), buf.len() as jsize),
                None => ptr::null_mut(),
            }
        }
    })
}

fn throw(env: &mut JNIEnv, class: &str, msg: &str) {
    // A pending exception (e.g. from a failed string read) takes precedence.
    if !env.exception_check().unwrap_or(true) {
        let _ = env.throw_new(class, msg);
    }
}

/// The AssetManager behind handle `h`.
///
/// # Safety
/// `h` comes from `create` and `destroy` has not run for it. Java guarantees
/// this by zeroing its handle on close and never calling with 0.
unsafe fn assets<'a>(h: jlong) -> &'a Assets {
    // SAFETY: per the function contract.
    unsafe { &*(h as *const Assets) }
}

/// The theme behind handle `h` (see [`assets`] for the contract).
unsafe fn theme<'a>(h: jlong) -> &'a ThemeHandle {
    // SAFETY: `h` comes from `theme_create` and is not yet destroyed.
    unsafe { &*(h as *const ThemeHandle) }
}

fn lock(t: &ThemeHandle) -> std::sync::MutexGuard<'_, Theme> {
    t.theme.lock().unwrap_or_else(|e| e.into_inner())
}

extern "system" fn create(mut env: JNIEnv, _: JClass, paths: JObjectArray) -> jlong {
    let result = (|| -> Result<Assets, String> {
        let n = env.get_array_length(&paths).map_err(|e| e.to_string())?;
        let mut v = Vec::with_capacity(n as usize);
        for i in 0..n {
            let s = env
                .get_object_array_element(&paths, i)
                .map_err(|e| e.to_string())?;
            let s = JString::from(s);
            v.push(String::from(env.get_string(&s).map_err(|e| e.to_string())?));
        }
        Assets::open(&v)
    })();
    match result {
        Ok(a) => Arc::into_raw(Arc::new(a)) as jlong,
        Err(e) => {
            throw(&mut env, "java/io/IOException", &e);
            0
        }
    }
}

extern "system" fn destroy(_: JNIEnv, _: JClass, h: jlong) {
    if h != 0 {
        // SAFETY: Java calls this once per handle from `create`; themes hold
        // their own references.
        drop(unsafe { Arc::from_raw(h as *const Assets) });
    }
}

extern "system" fn set_configuration(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    mcc: jint,
    mnc: jint,
    locale: JString,
    orientation: jint,
    touchscreen: jint,
    density: jint,
    keyboard: jint,
    input_flags: jint,
    navigation: jint,
    screen_width: jint,
    screen_height: jint,
    smallest_screen_width_dp: jint,
    screen_width_dp: jint,
    screen_height_dp: jint,
    screen_layout: jint,
    ui_mode: jint,
    color_mode: jint,
    grammatical_gender: jint,
    major_version: jint,
) {
    let mut c = Config {
        mcc: mcc as u16,
        mnc: mnc as u16,
        orientation: orientation as u8,
        touchscreen: touchscreen as u8,
        density: density as u16,
        keyboard: keyboard as u8,
        input_flags: input_flags as u8,
        navigation: navigation as u8,
        screen_width: screen_width as u16,
        screen_height: screen_height as u16,
        smallest_screen_width_dp: smallest_screen_width_dp as u16,
        screen_width_dp: screen_width_dp as u16,
        screen_height_dp: screen_height_dp as u16,
        screen_layout: screen_layout as u8,
        // Java's SCREENLAYOUT_ROUND_* bits (0x300) are screenLayout2's low bits.
        screen_layout2: ((screen_layout >> 8) & 0x3) as u8,
        ui_mode: ui_mode as u8,
        color_mode: color_mode as u8,
        grammatical_inflection: grammatical_gender as u8,
        sdk_version: major_version as u16,
        ..Config::default()
    };
    if !locale.is_null()
        && let Ok(tag) = env.get_string(&locale)
    {
        c.set_locale(&String::from(tag));
    }
    // SAFETY: Java passes its live AssetManager handle.
    unsafe { assets(h) }.set_config(&c);
}

/// Writes `v` as `[type, data, cookie, resid, flags, density]` into `out`.
fn write_value(env: &mut JNIEnv, out: &JIntArray, v: &Selected) -> jboolean {
    let row = [
        v.ty as jint,
        v.data as jint,
        v.java_cookie(),
        v.resid as jint,
        v.flags as jint,
        v.density as jint,
    ];
    env.set_int_array_region(out, 0, &row).is_ok() as jboolean
}

extern "system" fn get_resource_value(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    resid: jint,
    resolve: jboolean,
    out: JIntArray,
) -> jboolean {
    // SAFETY: Java passes its live AssetManager handle.
    let tables = unsafe { assets(h) }.tables();
    let Some(mut v) = style::get_resource(&tables, resid as u32, false) else {
        return 0;
    };
    if resolve != 0 {
        style::resolve_reference(&tables, &mut v);
    }
    write_value(&mut env, &out, &v)
}

/// Array resource `resid` as `TypedArray` rows, or null when it is not a bag.
extern "system" fn get_resource_array(env: JNIEnv, _: JClass, h: jlong, resid: jint) -> jintArray {
    // SAFETY: Java passes its live AssetManager handle.
    let tables = unsafe { assets(h) }.tables();
    let mut rows = Vec::new();
    if !style::resource_array(&tables, resid as u32, &mut rows) {
        return ptr::null_mut();
    }
    drop(tables);
    let Ok(arr) = env.new_int_array(rows.len() as jsize) else {
        return ptr::null_mut();
    };
    if env.set_int_array_region(&arr, 0, &rows).is_err() {
        return ptr::null_mut();
    }
    arr.into_raw()
}

extern "system" fn get_pooled_string(
    env: JNIEnv,
    _: JClass,
    h: jlong,
    cookie: jint,
    index: jint,
) -> jstring {
    // SAFETY: Java passes its live AssetManager handle.
    let tables = unsafe { assets(h) }.tables();
    let s = u16::try_from(cookie - 1)
        .ok()
        .and_then(|c| tables.table().string_pool(c))
        .and_then(|p| p.get(index as u32).ok());
    s.map_or(ptr::null_mut(), |s| new_string(&env, s))
}

/// Part of the name of `resid`: 0 `package:type/entry`, 1 package, 2 type, 3 entry.
extern "system" fn get_resource_name(
    env: JNIEnv,
    _: JClass,
    h: jlong,
    resid: jint,
    part: jint,
) -> jstring {
    // SAFETY: Java passes its live AssetManager handle.
    let tables = unsafe { assets(h) }.tables();
    let Ok(Some(n)) = tables.table().resource_name(resid as u32) else {
        return ptr::null_mut();
    };
    let s = match part {
        0 => n.to_string(),
        1 => n.package.to_owned(),
        2 => n.type_name.to_string(),
        _ => n.entry.to_string(),
    };
    env.new_string(s).map_or(ptr::null_mut(), |s| s.into_raw())
}

extern "system" fn get_identifier(mut env: JNIEnv, _: JClass, h: jlong, name: JString) -> jint {
    let Ok(name) = env.get_string(&name).map(String::from) else {
        return 0;
    };
    // SAFETY: Java passes its live AssetManager handle.
    let tables = unsafe { assets(h) }.tables();
    let find = |name: &str| tables.table().find(name).ok().flatten();
    find(&name)
        .or_else(|| find(&private_attr(&name)?))
        .map_or(0, |id| id as jint)
}

/// `package:^attr-private/entry` for `[@]package:attr/entry`: a framework attribute that is
/// not public lives in its own type, which `getIdentifier` also searches for `attr`s (AOSP
/// `AssetManager2::GetResourceId`).
fn private_attr(name: &str) -> Option<String> {
    let (package, rest) = name.strip_prefix('@').unwrap_or(name).split_once(':')?;
    let entry = rest.strip_prefix("attr/")?;
    Some(format!("{package}:^attr-private/{entry}"))
}

/// Opens XML file `path` from the APK with Java cookie `cookie`.
extern "system" fn open_xml(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    cookie: jint,
    path: JString,
    source_resid: jint,
) -> jlong {
    let Ok(path) = env.get_string(&path).map(String::from) else {
        return 0;
    };
    // SAFETY: Java passes its live AssetManager handle.
    let assets = unsafe { assets(h) };
    let state = usize::try_from(cookie - 1)
        .map_err(|_| format!("bad asset cookie {cookie}"))
        .and_then(|c| assets.file(c, &path))
        .and_then(|bytes| {
            XmlState::new(bytes, source_resid as u32).map_err(|e| format!("{path}: {e}"))
        });
    match state {
        Ok(s) => Box::into_raw(Box::new(s)) as jlong,
        Err(e) => {
            throw(&mut env, "java/io/FileNotFoundException", &e);
            0
        }
    }
}

/// Decodes image file `path` of the APK with `cookie` through the process-wide
/// image cache (`graphics::bitmap::decode_shared`). Returns a `Bitmap` handle
/// and fills `out` as `BitmapFactory.nDecode`; throws `FileNotFoundException`
/// if the file is missing, returns 0 if it is not a supported image.
#[allow(clippy::too_many_arguments)]
extern "system" fn decode_image(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    cookie: jint,
    path: JString,
    in_density: jint,
    target_density: jint,
    out: JIntArray,
) -> jlong {
    let Ok(path) = env.get_string(&path).map(String::from) else {
        return 0;
    };
    // SAFETY: Java passes its live AssetManager handle.
    let assets = unsafe { assets(h) };
    let Some(cookie) = usize::try_from(cookie - 1).ok() else {
        throw(
            &mut env,
            "java/io/FileNotFoundException",
            "bad asset cookie",
        );
        return 0;
    };
    let apk = match assets.apk_path(cookie) {
        Ok(p) => p.clone(),
        Err(e) => {
            throw(&mut env, "java/io/FileNotFoundException", &e);
            return 0;
        }
    };
    let mut missing = None;
    let decoded = bitmap::decode_shared(&apk, &path, in_density, target_density, || {
        assets
            .read(cookie, &path)
            .map_err(|e| missing = Some(e))
            .ok()
    });
    if let Some(e) = missing {
        throw(&mut env, "java/io/FileNotFoundException", &e);
        return 0;
    }
    bitmap::hand_over(&mut env, decoded, &out)
}

extern "system" fn theme_create(_: JNIEnv, _: JClass, h: jlong) -> jlong {
    // SAFETY: `h` is a live `Arc<Assets>` handle; the theme takes its own
    // reference so it outlives an early AssetManager close.
    let assets = unsafe {
        Arc::increment_strong_count(h as *const Assets);
        Arc::from_raw(h as *const Assets)
    };
    let theme = Theme::new(&assets.tables());
    Box::into_raw(Box::new(ThemeHandle {
        assets,
        theme: Mutex::new(theme),
    })) as jlong
}

extern "system" fn theme_destroy(_: JNIEnv, _: JClass, t: jlong) {
    if t != 0 {
        // SAFETY: Java calls this once per handle from `theme_create`.
        drop(unsafe { Box::from_raw(t as *mut ThemeHandle) });
    }
}

extern "system" fn theme_apply_style(
    _: JNIEnv,
    _: JClass,
    t: jlong,
    resid: jint,
    force: jboolean,
) -> jboolean {
    // SAFETY: Java passes its live theme handle.
    let t = unsafe { theme(t) };
    let tables = t.assets.tables();
    lock(t).apply_style(&tables, resid as u32, force != 0) as jboolean
}

extern "system" fn theme_copy(_: JNIEnv, _: JClass, dst: jlong, src: jlong) {
    if dst == src {
        return;
    }
    // SAFETY: Java passes two live theme handles of the same AssetManager.
    let (dst, src) = unsafe { (theme(dst), theme(src)) };
    let copy = lock(src).clone();
    lock(dst).set_to(&copy);
}

extern "system" fn theme_get_attribute_value(
    mut env: JNIEnv,
    _: JClass,
    t: jlong,
    attr: jint,
    resolve: jboolean,
    out: JIntArray,
) -> jboolean {
    // SAFETY: Java passes its live theme handle.
    let t = unsafe { theme(t) };
    let tables = t.assets.tables();
    let mut theme = lock(t);
    theme.sync(&tables);
    let v = if resolve != 0 {
        theme.resolved_attribute(&tables, attr as u32)
    } else {
        theme.get_attribute(attr as u32)
    };
    drop(theme);
    match v {
        Some(v) => write_value(&mut env, &out, &v),
        None => 0,
    }
}

extern "system" fn theme_get_changing_configurations(_: JNIEnv, _: JClass, t: jlong) -> jint {
    // SAFETY: Java passes its live theme handle.
    lock(unsafe { theme(t) }).type_spec_flags() as jint
}

/// Reads `attrs` into scratch and sizes the output buffers. Throws and
/// returns false when the Java arrays are too short.
fn load_attrs(
    env: &mut JNIEnv,
    s: &mut JniScratch,
    attrs: &JIntArray,
    out_values: &JIntArray,
    out_indices: &JIntArray,
) -> bool {
    let lens = (|| {
        Some((
            env.get_array_length(attrs).ok()? as usize,
            env.get_array_length(out_values).ok()? as usize,
            env.get_array_length(out_indices).ok()? as usize,
        ))
    })();
    let Some((n, n_values, n_indices)) = lens else {
        return false;
    };
    if n_values < n * STYLE_NUM_ENTRIES || n_indices < n + 1 {
        throw(
            env,
            "java/lang/IndexOutOfBoundsException",
            "TypedArray buffers too small",
        );
        return false;
    }
    s.attrs_in.resize(n, 0);
    if env.get_int_array_region(attrs, 0, &mut s.attrs_in).is_err() {
        return false;
    }
    s.attrs.clear();
    s.attrs.extend(s.attrs_in.iter().map(|&a| a as u32));
    s.values.resize(n * STYLE_NUM_ENTRIES, 0);
    s.indices.resize(n + 1, 0);
    true
}

fn store_results(
    env: &mut JNIEnv,
    s: &JniScratch,
    out_values: &JIntArray,
    out_indices: &JIntArray,
) {
    let n = s.indices[0] as usize;
    let _ = env.set_int_array_region(out_values, 0, &s.values);
    let _ = env.set_int_array_region(out_indices, 0, &s.indices[..=n]);
}

extern "system" fn apply_style(
    mut env: JNIEnv,
    _: JClass,
    t: jlong,
    xml: jlong,
    def_style_attr: jint,
    def_style_res: jint,
    attrs: JIntArray,
    out_values: JIntArray,
    out_indices: JIntArray,
) {
    SCRATCH.with_borrow_mut(|s| {
        if !load_attrs(&mut env, s, &attrs, &out_values, &out_indices) {
            return;
        }
        // SAFETY: Java passes its live theme handle and a live (or 0)
        // parser handle that no other thread is using.
        let (t, xml) = unsafe { (theme(t), xml::state(xml)) };
        let tables = t.assets.tables();
        style::apply_style(
            &mut lock(t),
            &tables,
            xml.map(|x| x.attrs()),
            def_style_attr as u32,
            def_style_res as u32,
            &s.attrs,
            &mut s.values,
            &mut s.indices,
            &mut s.style,
        );
        drop(tables);
        store_results(&mut env, s, &out_values, &out_indices);
    });
}

extern "system" fn retrieve_attributes(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    xml: jlong,
    attrs: JIntArray,
    out_values: JIntArray,
    out_indices: JIntArray,
) {
    // SAFETY: Java passes a live parser handle no other thread is using.
    let Some(xml) = (unsafe { xml::state(xml) }) else {
        throw(&mut env, "java/lang/NullPointerException", "no XML parser");
        return;
    };
    SCRATCH.with_borrow_mut(|s| {
        if !load_attrs(&mut env, s, &attrs, &out_values, &out_indices) {
            return;
        }
        // SAFETY: Java passes its live AssetManager handle.
        let tables = unsafe { assets(h) }.tables();
        style::retrieve_attributes(
            &tables,
            xml.attrs(),
            &s.attrs,
            &mut s.values,
            &mut s.indices,
            &mut s.style,
        );
        drop(tables);
        store_results(&mut env, s, &out_values, &out_indices);
    });
}

#[cfg(test)]
mod tests {
    use super::private_attr;

    #[test]
    fn private_attr_fallback_names() {
        assert_eq!(
            private_attr("android:attr/foo").as_deref(),
            Some("android:^attr-private/foo")
        );
        assert_eq!(
            private_attr("@android:attr/foo").as_deref(),
            Some("android:^attr-private/foo")
        );
        assert_eq!(private_attr("android:id/foo"), None);
        assert_eq!(private_attr("attr/foo"), None);
    }
}
