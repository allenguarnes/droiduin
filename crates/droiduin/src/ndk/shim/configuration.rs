//! `AConfiguration_*` (libandroid): a configuration value, filled from the process
//! configuration (`Resources.getSystem().getConfiguration()` and the default locale) by
//! `AConfiguration_fromAssetManager`, with every getter and setter, `diff`, `match` and
//! `isBetterThan`.
//!
//! The constants are the Java `Configuration` field values (Android defines them to be
//! the same). `match` and `isBetterThan` follow `ResTable_config::match`/`isBetterThan`
//! for the qualifiers apps compare (locale, orientation, density, sizes, UI mode, layout
//! direction, version), without their per-qualifier scoring details.
//!
//! Spec reference: NDK `android/configuration.h` @ android-15.0.0_r36.

use std::ptr;

use jni::{JNIEnv, objects::JString};

use super::android::{VM, clear};

/// An `AConfiguration*`.
#[derive(Clone, Copy, Default, PartialEq, Eq)]
pub(super) struct Config {
    mcc: i32,
    mnc: i32,
    language: [u8; 2],
    country: [u8; 2],
    orientation: i32,
    touchscreen: i32,
    density: i32,
    keyboard: i32,
    navigation: i32,
    keys_hidden: i32,
    nav_hidden: i32,
    sdk_version: i32,
    screen_size: i32,
    screen_long: i32,
    screen_round: i32,
    ui_mode_type: i32,
    ui_mode_night: i32,
    screen_width_dp: i32,
    screen_height_dp: i32,
    smallest_screen_width_dp: i32,
    layout_direction: i32,
    grammatical_gender: i32,
}

// `ACONFIGURATION_*` change bits for `AConfiguration_diff`.
const MCC: i32 = 0x0001;
const MNC: i32 = 0x0002;
const LOCALE: i32 = 0x0004;
const TOUCHSCREEN: i32 = 0x0008;
const KEYBOARD: i32 = 0x0010;
const KEYBOARD_HIDDEN: i32 = 0x0020;
const NAVIGATION: i32 = 0x0040;
const ORIENTATION: i32 = 0x0080;
const DENSITY: i32 = 0x0100;
const SCREEN_SIZE: i32 = 0x0200;
const VERSION: i32 = 0x0400;
const SCREEN_LAYOUT: i32 = 0x0800;
const UI_MODE: i32 = 0x1000;
const SMALLEST_SCREEN_SIZE: i32 = 0x2000;
const LAYOUTDIR: i32 = 0x4000;
const SCREEN_ROUND: i32 = 0x8000;
const GRAMMATICAL_GENDER: i32 = 0x2_0000;

/// `ACONFIGURATION_DENSITY_ANY`: matches every density.
const DENSITY_ANY: i32 = 0xfffe;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    macro_rules! fields {
        ($($get:literal $set:literal => $f:ident;)*) => {
            match name {
                $(
                    $get => {
                        unsafe extern "C" fn get(c: *const Config) -> i32 {
                            // SAFETY: the API contract: a live configuration.
                            unsafe { &*c }.$f
                        }
                        get as *const () as usize
                    }
                    $set => {
                        unsafe extern "C" fn set(c: *mut Config, v: i32) {
                            // SAFETY: the API contract: a live configuration.
                            unsafe { &mut *c }.$f = v;
                        }
                        set as *const () as usize
                    }
                )*
                _ => return None,
            }
        };
    }
    Some(match name {
        b"AConfiguration_new" => new as *const () as usize,
        b"AConfiguration_delete" => delete as *const () as usize,
        b"AConfiguration_fromAssetManager" => from_assets as *const () as usize,
        b"AConfiguration_copy" => copy as *const () as usize,
        b"AConfiguration_getLanguage" => get_language as *const () as usize,
        b"AConfiguration_setLanguage" => set_language as *const () as usize,
        b"AConfiguration_getCountry" => get_country as *const () as usize,
        b"AConfiguration_setCountry" => set_country as *const () as usize,
        b"AConfiguration_diff" => diff as *const () as usize,
        b"AConfiguration_match" => matches as *const () as usize,
        b"AConfiguration_isBetterThan" => is_better_than as *const () as usize,
        _ => fields! {
            b"AConfiguration_getMcc" b"AConfiguration_setMcc" => mcc;
            b"AConfiguration_getMnc" b"AConfiguration_setMnc" => mnc;
            b"AConfiguration_getOrientation" b"AConfiguration_setOrientation" => orientation;
            b"AConfiguration_getTouchscreen" b"AConfiguration_setTouchscreen" => touchscreen;
            b"AConfiguration_getDensity" b"AConfiguration_setDensity" => density;
            b"AConfiguration_getKeyboard" b"AConfiguration_setKeyboard" => keyboard;
            b"AConfiguration_getNavigation" b"AConfiguration_setNavigation" => navigation;
            b"AConfiguration_getKeysHidden" b"AConfiguration_setKeysHidden" => keys_hidden;
            b"AConfiguration_getNavHidden" b"AConfiguration_setNavHidden" => nav_hidden;
            b"AConfiguration_getSdkVersion" b"AConfiguration_setSdkVersion" => sdk_version;
            b"AConfiguration_getScreenSize" b"AConfiguration_setScreenSize" => screen_size;
            b"AConfiguration_getScreenLong" b"AConfiguration_setScreenLong" => screen_long;
            b"AConfiguration_getScreenRound" b"AConfiguration_setScreenRound" => screen_round;
            b"AConfiguration_getUiModeType" b"AConfiguration_setUiModeType" => ui_mode_type;
            b"AConfiguration_getUiModeNight" b"AConfiguration_setUiModeNight" => ui_mode_night;
            b"AConfiguration_getScreenWidthDp" b"AConfiguration_setScreenWidthDp" => screen_width_dp;
            b"AConfiguration_getScreenHeightDp" b"AConfiguration_setScreenHeightDp" => screen_height_dp;
            b"AConfiguration_getSmallestScreenWidthDp" b"AConfiguration_setSmallestScreenWidthDp" => smallest_screen_width_dp;
            b"AConfiguration_getLayoutDirection" b"AConfiguration_setLayoutDirection" => layout_direction;
            b"AConfiguration_getGrammaticalGender" b"AConfiguration_setGrammaticalGender" => grammatical_gender;
        },
    })
}

extern "C" fn new() -> *mut Config {
    Box::into_raw(Box::default())
}

/// # Safety
/// `c` is null or from [`new`], not used afterwards.
unsafe extern "C" fn delete(c: *mut Config) {
    if !c.is_null() {
        // SAFETY: per the contract.
        drop(unsafe { Box::from_raw(c) });
    }
}

/// # Safety
/// `dst` and `src` are live configurations.
unsafe extern "C" fn copy(dst: *mut Config, src: *const Config) {
    // SAFETY: per the contract.
    unsafe { *dst = *src };
}

/// An int field of `obj`, else 0 (the field is missing or the call failed).
fn int_field(env: &mut JNIEnv, obj: &jni::objects::JObject, name: &str) -> i32 {
    match env.get_field(obj, name, "I").and_then(|v| v.i()) {
        Ok(v) => v,
        Err(_) => {
            clear(env);
            0
        }
    }
}

/// The process configuration.
fn read(env: &mut JNIEnv) -> jni::errors::Result<Config> {
    let res = env
        .call_static_method(
            "android/content/res/Resources",
            "getSystem",
            "()Landroid/content/res/Resources;",
            &[],
        )?
        .l()?;
    let c = env
        .call_method(
            &res,
            "getConfiguration",
            "()Landroid/content/res/Configuration;",
            &[],
        )?
        .l()?;
    let mut int = |name: &str| int_field(env, &c, name);
    let (layout, ui) = (int("screenLayout"), int("uiMode"));
    let mut out = Config {
        mcc: int("mcc"),
        mnc: int("mnc"),
        orientation: int("orientation"),
        touchscreen: int("touchscreen"),
        density: int("densityDpi"),
        keyboard: int("keyboard"),
        navigation: int("navigation"),
        keys_hidden: int("keyboardHidden"),
        nav_hidden: int("navigationHidden"),
        sdk_version: 35,
        screen_size: layout & 0x0f,
        screen_long: (layout >> 4) & 0x03,
        screen_round: (layout >> 8) & 0x03,
        ui_mode_type: ui & 0x0f,
        ui_mode_night: (ui >> 4) & 0x03,
        screen_width_dp: int("screenWidthDp"),
        screen_height_dp: int("screenHeightDp"),
        smallest_screen_width_dp: int("smallestScreenWidthDp"),
        layout_direction: (layout >> 6) & 0x03,
        ..Config::default()
    };
    if out.layout_direction == 0 {
        out.layout_direction =
            1 + (env.call_method(&c, "getLayoutDirection", "()I", &[])?.i()? == 1) as i32;
    }
    let locale = env
        .call_static_method(
            "java/util/Locale",
            "getDefault",
            "()Ljava/util/Locale;",
            &[],
        )?
        .l()?;
    let mut two = |method: &str| -> jni::errors::Result<[u8; 2]> {
        let s = env
            .call_method(&locale, method, "()Ljava/lang/String;", &[])?
            .l()?;
        let s: String = env.get_string(&JString::from(s))?.into();
        Ok(match s.as_bytes() {
            [a, b] => [*a, *b],
            _ => [0; 2],
        })
    };
    out.language = two("getLanguage")?;
    out.country = two("getCountry")?;
    Ok(out)
}

/// # Safety
/// `c` is a live configuration; `_mgr` an asset manager (the process has one configuration).
unsafe extern "C" fn from_assets(c: *mut Config, _mgr: *mut std::ffi::c_void) {
    let Some(vm) = VM.get() else { return };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return;
    };
    match read(&mut env) {
        // SAFETY: per the contract.
        Ok(read) => unsafe { *c = read },
        Err(_) => clear(&mut env),
    }
}

/// # Safety
/// `c` is a live configuration; `out` holds 2 bytes.
unsafe extern "C" fn get_language(c: *const Config, out: *mut u8) {
    // SAFETY: per the contract.
    unsafe { ptr::copy_nonoverlapping((*c).language.as_ptr(), out, 2) };
}

/// # Safety
/// `c` is a live configuration; `out` holds 2 bytes.
unsafe extern "C" fn get_country(c: *const Config, out: *mut u8) {
    // SAFETY: per the contract.
    unsafe { ptr::copy_nonoverlapping((*c).country.as_ptr(), out, 2) };
}

/// Two bytes at `v`, or none for null.
///
/// # Safety
/// `v` is null or holds 2 bytes.
unsafe fn two(v: *const u8) -> [u8; 2] {
    if v.is_null() {
        return [0; 2];
    }
    // SAFETY: per the contract.
    unsafe { [*v, *v.add(1)] }
}

/// # Safety
/// `c` is a live configuration; `v` null or 2 bytes.
unsafe extern "C" fn set_language(c: *mut Config, v: *const u8) {
    // SAFETY: per the contract.
    unsafe { (*c).language = two(v) };
}

/// # Safety
/// `c` is a live configuration; `v` null or 2 bytes.
unsafe extern "C" fn set_country(c: *mut Config, v: *const u8) {
    // SAFETY: per the contract.
    unsafe { (*c).country = two(v) };
}

impl Config {
    fn diff(&self, o: &Config) -> i32 {
        let bit = |differs: bool, b: i32| if differs { b } else { 0 };
        bit(self.mcc != o.mcc, MCC)
            | bit(self.mnc != o.mnc, MNC)
            | bit(
                self.language != o.language || self.country != o.country,
                LOCALE,
            )
            | bit(self.touchscreen != o.touchscreen, TOUCHSCREEN)
            | bit(self.keyboard != o.keyboard, KEYBOARD)
            | bit(
                self.keys_hidden != o.keys_hidden || self.nav_hidden != o.nav_hidden,
                KEYBOARD_HIDDEN,
            )
            | bit(self.navigation != o.navigation, NAVIGATION)
            | bit(self.orientation != o.orientation, ORIENTATION)
            | bit(self.density != o.density, DENSITY)
            | bit(
                self.screen_width_dp != o.screen_width_dp
                    || self.screen_height_dp != o.screen_height_dp,
                SCREEN_SIZE,
            )
            | bit(self.sdk_version != o.sdk_version, VERSION)
            | bit(
                self.screen_size != o.screen_size || self.screen_long != o.screen_long,
                SCREEN_LAYOUT,
            )
            | bit(
                self.ui_mode_type != o.ui_mode_type || self.ui_mode_night != o.ui_mode_night,
                UI_MODE,
            )
            | bit(
                self.smallest_screen_width_dp != o.smallest_screen_width_dp,
                SMALLEST_SCREEN_SIZE,
            )
            | bit(self.layout_direction != o.layout_direction, LAYOUTDIR)
            | bit(self.screen_round != o.screen_round, SCREEN_ROUND)
            | bit(
                self.grammatical_gender != o.grammatical_gender,
                GRAMMATICAL_GENDER,
            )
    }

    /// Whether resources qualified by `self` apply to the device configuration `dev`:
    /// every set qualifier equals the device's, sizes and version up to the device's.
    fn applies_to(&self, dev: &Config) -> bool {
        let eq = |q: i32, d: i32| q == 0 || q == d;
        let le = |q: i32, d: i32| q == 0 || q <= d;
        let eq2 = |q: [u8; 2], d: [u8; 2]| q == [0; 2] || q == d;
        eq(self.mcc, dev.mcc)
            && eq(self.mnc, dev.mnc)
            && eq2(self.language, dev.language)
            && eq2(self.country, dev.country)
            && eq(self.orientation, dev.orientation)
            && eq(self.touchscreen, dev.touchscreen)
            && eq(self.keyboard, dev.keyboard)
            && eq(self.navigation, dev.navigation)
            && eq(self.keys_hidden, dev.keys_hidden)
            && eq(self.nav_hidden, dev.nav_hidden)
            && le(self.sdk_version, dev.sdk_version)
            && le(self.screen_size, dev.screen_size)
            && eq(self.screen_long, dev.screen_long)
            && eq(self.screen_round, dev.screen_round)
            && eq(self.ui_mode_type, dev.ui_mode_type)
            && eq(self.ui_mode_night, dev.ui_mode_night)
            && le(self.screen_width_dp, dev.screen_width_dp)
            && le(self.screen_height_dp, dev.screen_height_dp)
            && le(self.smallest_screen_width_dp, dev.smallest_screen_width_dp)
            && eq(self.layout_direction, dev.layout_direction)
            && eq(self.grammatical_gender, dev.grammatical_gender)
    }

    /// The qualifiers in `ResTable_config::isBetterThan`'s order of precedence, each as a
    /// specificity key (larger is more specific) for the device `dev`.
    fn precedence(&self, dev: &Config) -> [i64; 12] {
        let set = |v: i32| (v != 0) as i64;
        let density = match (self.density, dev.density) {
            (0, _) => 0,
            (DENSITY_ANY, _) => 1,
            // The closer to the device's, the better; above it beats below it.
            (q, d) if q >= d => 1_000_000 - (q - d) as i64,
            (q, d) => 500_000 - (d - q) as i64,
        };
        [
            set(self.mcc) * 2 + set(self.mnc),
            (self.language != [0; 2]) as i64 * 2 + (self.country != [0; 2]) as i64,
            set(self.layout_direction),
            self.smallest_screen_width_dp as i64,
            self.screen_width_dp as i64 + self.screen_height_dp as i64,
            self.screen_size as i64 * 2 + set(self.screen_long),
            set(self.screen_round),
            set(self.orientation),
            set(self.ui_mode_type) * 2 + set(self.ui_mode_night),
            density,
            set(self.touchscreen)
                + set(self.keys_hidden)
                + set(self.keyboard)
                + set(self.nav_hidden)
                + set(self.navigation),
            self.sdk_version as i64,
        ]
    }
}

/// # Safety
/// Both are live configurations.
unsafe extern "C" fn diff(a: *const Config, b: *const Config) -> i32 {
    // SAFETY: per the contract.
    unsafe { (*a).diff(&*b) }
}

/// # Safety
/// Both are live configurations.
unsafe extern "C" fn matches(base: *const Config, requested: *const Config) -> i32 {
    // SAFETY: per the contract.
    unsafe { (*requested).applies_to(&*base) as i32 }
}

/// # Safety
/// All are live configurations.
unsafe extern "C" fn is_better_than(
    base: *const Config,
    test: *const Config,
    requested: *const Config,
) -> i32 {
    // SAFETY: per the contract.
    let (base, test, dev) = unsafe { (&*base, &*test, &*requested) };
    (test.precedence(dev) > base.precedence(dev)) as i32
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn diff_match_and_better() {
        let dev = Config {
            language: *b"en",
            country: *b"US",
            orientation: 1,
            density: 160,
            screen_width_dp: 420,
            screen_height_dp: 900,
            smallest_screen_width_dp: 420,
            sdk_version: 35,
            ..Config::default()
        };
        let land = Config {
            orientation: 2,
            ..dev
        };
        assert_eq!(dev.diff(&land), ORIENTATION);
        let en = Config {
            language: *b"en",
            ..Config::default()
        };
        let fr = Config {
            language: *b"fr",
            ..Config::default()
        };
        let sw600 = Config {
            smallest_screen_width_dp: 600,
            ..Config::default()
        };
        assert!(en.applies_to(&dev) && !fr.applies_to(&dev) && !sw600.applies_to(&dev));
        assert!(Config::default().applies_to(&dev));
        let hdpi = Config {
            density: 240,
            ..Config::default()
        };
        let ldpi = Config {
            density: 120,
            ..Config::default()
        };
        // A locale outranks a density; a density above the device's beats one below.
        assert!(en.precedence(&dev) > hdpi.precedence(&dev));
        assert!(hdpi.precedence(&dev) > ldpi.precedence(&dev));
    }
}
