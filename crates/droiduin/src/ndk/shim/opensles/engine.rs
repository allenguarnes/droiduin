//! The engine object, shared by OpenSL ES (`slCreateEngine`, `SLEngineItf`) and OpenMAX AL
//! (`xaCreateEngine`, `XAEngineItf`) as in Android's implementation: one engine per process,
//! reference-counted, that later creations return again, exposing both engine interfaces.
//! Also the output mix it creates (`SLOutputMixItf`), the interfaces each object class
//! supports (`Query*SupportedInterfaces`), and the engine's one extension,
//! `ANDROID_SDK_LEVEL_<n>`.
//!
//! OpenMAX AL here is the engine and the output mix: a media player (MPEG-2 TS over an
//! Android buffer queue, URI or fd sources) answers `XA_RESULT_FEATURE_UNSUPPORTED`, as the
//! media recorder, camera and radio do on Android.
//!
//! Spec references: OpenSL ES 1.0.1 and OpenMAX AL 1.0.1 (Khronos); frameworks/wilhelm
//! `src/entry.cpp`, `src/xa_entry.cpp`, `src/itf/IEngine.cpp`, `src/itf/IOutputMix.cpp`,
//! `src/itf/IEngineCapabilities.cpp`, `src/objects/CEngine.cpp` and `src/classes.cpp`
//! @ android-15.0.0_r36.

use std::{
    ffi::{CStr, c_char, c_void},
    sync::{Mutex, atomic::AtomicBool},
};

use super::{
    BUFFER_INSUFFICIENT, FEATURE_UNSUPPORTED, Itf, Kind, PARAMETER_INVALID, Res, SUCCESS, Vtbl,
    check_required,
    iid::{
        self, ANDROIDCONFIGURATION, BUFFERQUEUE, ENGINE, OBJECT, OUTPUTMIX, PLAY, RECORD,
        SIMPLE_BUFFERQUEUE, VOLUME, XA_ENGINE,
    },
    new_object, player, recorder, unsupported,
};

/// The engine's interfaces besides its object interface.
pub(super) struct Engine {
    pub(super) sl: Itf,
    pub(super) xa: Itf,
    pub(super) realized: AtomicBool,
}

/// An output mix.
pub(super) struct Mix {
    pub(super) itf: Itf,
    pub(super) realized: AtomicBool,
}

/// The process's engine (its `Object`'s address, 0 for none) and how many creations hold it.
static THE_ENGINE: Mutex<(usize, u32)> = Mutex::new((0, 0));

/// `SL_ENGINEOPTION_THREADSAFE` / `SL_ENGINEOPTION_LOSSOFCONTROL` (same in OpenMAX AL).
const OPTION_THREADSAFE: u32 = 1;
const OPTION_LOSSOFCONTROL: u32 = 2;

/// `SLEngineOption` / `XAEngineOption`.
#[repr(C)]
pub(super) struct EngineOption {
    feature: u32,
    data: u32,
}

/// `slCreateEngine` and `xaCreateEngine`.
///
/// # Safety
/// `out` is null or writable; options and ids hold their counts of entries (or are null).
pub(super) unsafe extern "C" fn create_engine(
    out: *mut *const Itf,
    n_options: u32,
    options: *const EngineOption,
    n: u32,
    iids: *const *const c_void,
    required: *const u32,
) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { *out = std::ptr::null() };
    if n_options > 0 && options.is_null() {
        return PARAMETER_INVALID;
    }
    for i in 0..n_options as usize {
        // SAFETY: per the contract.
        let feature = unsafe { (*options.add(i)).feature };
        if feature != OPTION_THREADSAFE && feature != OPTION_LOSSOFCONTROL {
            return PARAMETER_INVALID;
        }
    }
    // SAFETY: per the contract.
    if let Err(e) =
        unsafe { check_required(n, iids, required, supported(ENGINE_IDS[0]).unwrap_or(&[])) }
    {
        return e;
    }
    let mut the = THE_ENGINE.lock().unwrap_or_else(|e| e.into_inner());
    if the.0 == 0 {
        let obj = new_object(Kind::Engine(Engine {
            sl: Itf::new(&SL_VTBL),
            xa: Itf::new(&XA_VTBL),
            realized: AtomicBool::new(false),
        }));
        *the = (obj as usize, 0);
    }
    the.1 += 1;
    // SAFETY: per the contract.
    unsafe { *out = the.0 as *const Itf };
    SUCCESS
}

/// Whether more than one creation holds the engine (a redundant `Realize` then succeeds).
pub(super) fn shared() -> bool {
    THE_ENGINE.lock().unwrap_or_else(|e| e.into_inner()).1 > 1
}

/// Drops one creation's hold on the engine: true when it was the last, and the engine is
/// to be destroyed.
pub(super) fn release() -> bool {
    let mut the = THE_ENGINE.lock().unwrap_or_else(|e| e.into_inner());
    the.1 = the.1.saturating_sub(1);
    if the.1 > 0 {
        return false;
    }
    the.0 = 0;
    true
}

// ---- supported interfaces ----

/// `SL_OBJECTID_ENGINE` and `XA_OBJECTID_ENGINE`.
const ENGINE_IDS: [u32; 2] = [0x1001, 1];
/// `SL_OBJECTID_OUTPUTMIX` and `XA_OBJECTID_OUTPUTMIX`.
const OUTPUTMIX_IDS: [u32; 2] = [0x1009, 7];
const SL_OBJECTID_AUDIOPLAYER: u32 = 0x1004;
const SL_OBJECTID_AUDIORECORDER: u32 = 0x1005;

/// The interfaces objects of class `object_id` support, in Android's class order; `None`
/// for classes this implementation cannot create.
fn supported(object_id: u32) -> Option<&'static [usize]> {
    Some(match object_id {
        id if ENGINE_IDS.contains(&id) => &[OBJECT, ENGINE, XA_ENGINE],
        id if OUTPUTMIX_IDS.contains(&id) => &[OBJECT, OUTPUTMIX],
        SL_OBJECTID_AUDIOPLAYER => &[OBJECT, PLAY, BUFFERQUEUE, VOLUME, ANDROIDCONFIGURATION],
        SL_OBJECTID_AUDIORECORDER => &[OBJECT, RECORD, SIMPLE_BUFFERQUEUE, ANDROIDCONFIGURATION],
        _ => return None,
    })
}

fn query_num(object_id: u32, out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    let Some(ids) = supported(object_id) else {
        return FEATURE_UNSUPPORTED;
    };
    // SAFETY: a non-null out-pointer from the caller.
    unsafe { *out = ids.len() as u32 };
    SUCCESS
}

fn query(object_id: u32, index: u32, out: *mut *const c_void) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: a non-null out-pointer from the caller.
    unsafe { *out = std::ptr::null() };
    let Some(ids) = supported(object_id) else {
        return FEATURE_UNSUPPORTED;
    };
    let Some(&i) = ids.get(index as usize) else {
        return PARAMETER_INVALID;
    };
    // SAFETY: a non-null out-pointer from the caller.
    unsafe { *out = iid::id(i) };
    SUCCESS
}

/// `slQueryNumSupportedEngineInterfaces` and `xaQueryNumSupportedEngineInterfaces`.
pub(super) extern "C" fn query_num_engine_itfs(out: *mut u32) -> Res {
    query_num(ENGINE_IDS[0], out)
}

/// `slQuerySupportedEngineInterfaces` and `xaQuerySupportedEngineInterfaces`.
pub(super) extern "C" fn query_engine_itfs(index: u32, out: *mut *const c_void) -> Res {
    query(ENGINE_IDS[0], index, out)
}

extern "C" fn query_num_itfs(_engine: *const Itf, object_id: u32, out: *mut u32) -> Res {
    query_num(object_id, out)
}

extern "C" fn query_itfs(
    _engine: *const Itf,
    object_id: u32,
    index: u32,
    out: *mut *const c_void,
) -> Res {
    query(object_id, index, out)
}

// ---- extensions ----

/// The engine's extensions: Android's names its platform's API level.
const EXTENSIONS: [&CStr; 1] = [c"ANDROID_SDK_LEVEL_35"];

extern "C" fn query_num_extensions(_engine: *const Itf, out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: a non-null out-pointer from the caller.
    unsafe { *out = EXTENSIONS.len() as u32 };
    SUCCESS
}

/// # Safety
/// `len` is null or readable and writable; `name` is null or holds `*len` bytes.
unsafe extern "C" fn query_extension(
    _engine: *const Itf,
    index: u32,
    name: *mut c_char,
    len: *mut i16,
) -> Res {
    if len.is_null() {
        return PARAMETER_INVALID;
    }
    let Some(ext) = EXTENSIONS.get(index as usize) else {
        // SAFETY: per the contract.
        unsafe { *len = 0 };
        return PARAMETER_INVALID;
    };
    let bytes = ext.to_bytes_with_nul();
    // SAFETY: per the contract.
    let available = unsafe { *len };
    let mut result = SUCCESS;
    if !name.is_null() {
        if available <= 0 {
            result = BUFFER_INSUFFICIENT;
        } else {
            // A truncated name keeps its terminating NUL.
            let n = bytes.len().min(available as usize);
            // SAFETY: per the contract, `name` holds `available` >= `n` bytes.
            unsafe {
                std::ptr::copy_nonoverlapping(bytes.as_ptr().cast(), name, n);
                *name.add(n - 1) = 0;
            }
            if n < bytes.len() {
                result = BUFFER_INSUFFICIENT;
            }
        }
    }
    // SAFETY: per the contract.
    unsafe { *len = bytes.len() as i16 };
    result
}

/// # Safety
/// `name` is null or a C string; `out` null or writable.
unsafe extern "C" fn is_extension_supported(
    _engine: *const Itf,
    name: *const c_char,
    out: *mut u32,
) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { *out = 0 };
    if name.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let name = unsafe { CStr::from_ptr(name) };
    // SAFETY: per the contract.
    unsafe { *out = EXTENSIONS.contains(&name) as u32 };
    SUCCESS
}

// ---- OpenSL ES engine ----

static SL_VTBL: Vtbl<15> = Vtbl([
    unsupported as *const (), // CreateLEDDevice
    unsupported as *const (), // CreateVibraDevice
    player::create_audio_player as *const (),
    recorder::create_audio_recorder as *const (),
    unsupported as *const (), // CreateMidiPlayer
    unsupported as *const (), // CreateListener
    unsupported as *const (), // Create3DGroup
    create_output_mix as *const (),
    unsupported as *const (), // CreateMetadataExtractor
    unsupported as *const (), // CreateExtensionObject
    query_num_itfs as *const (),
    query_itfs as *const (),
    query_num_extensions as *const (),
    query_extension as *const (),
    is_extension_supported as *const (),
]);

// ---- OpenMAX AL engine ----

static XA_VTBL: Vtbl<18> = Vtbl([
    unsupported as *const (), // CreateCameraDevice (unsupported on Android too)
    unsupported as *const (), // CreateRadioDevice (unsupported on Android too)
    unsupported as *const (), // CreateLEDDevice
    unsupported as *const (), // CreateVibraDevice
    create_media_player as *const (),
    unsupported as *const (), // CreateMediaRecorder (unsupported on Android too)
    create_output_mix as *const (),
    unsupported as *const (), // CreateMetadataExtractor
    unsupported as *const (), // CreateExtensionObject
    unsupported as *const (), // GetImplementationInfo (unsupported on Android too)
    query_supported_profiles as *const (),
    query_num_itfs as *const (),
    query_itfs as *const (),
    query_num_extensions as *const (),
    query_extension as *const (),
    is_extension_supported as *const (),
    query_no_devices as *const (), // QueryLEDCapabilities
    query_no_devices as *const (), // QueryVibraCapabilities
]);

/// `XAEngineItf::CreateMediaPlayer`: not implemented, so `FEATURE_UNSUPPORTED` with the
/// out-pointer cleared, as for the object classes Android lacks.
///
/// # Safety
/// `out` is null or writable.
unsafe extern "C" fn create_media_player(_engine: *const Itf, out: *mut *const Itf) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { *out = std::ptr::null() };
    eprintln!("W/libOpenMAXAL: CreateMediaPlayer: media players are not supported");
    FEATURE_UNSUPPORTED
}

/// `XAEngineItf::QuerySupportedProfiles`: none, as Android's.
extern "C" fn query_supported_profiles(_engine: *const Itf, out: *mut i16) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: a non-null out-pointer from the caller.
    unsafe { *out = 0 };
    SUCCESS
}

/// `QueryLEDCapabilities` / `QueryVibraCapabilities` with no such devices: the count is 0,
/// any index or device id is invalid.
///
/// # Safety
/// `index` is null or readable and writable.
unsafe extern "C" fn query_no_devices(
    _engine: *const Itf,
    index: *mut u32,
    device: *mut u32,
    descriptor: *mut c_void,
) -> Res {
    if index.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { *index = 0 };
    if device.is_null() && descriptor.is_null() {
        SUCCESS
    } else {
        PARAMETER_INVALID
    }
}

// ---- output mix ----

/// `CreateOutputMix` of both engine interfaces.
///
/// # Safety
/// `out` is null or writable; ids per [`check_required`].
unsafe extern "C" fn create_output_mix(
    _engine: *const Itf,
    out: *mut *const Itf,
    n: u32,
    iids: *const *const c_void,
    required: *const u32,
) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { *out = std::ptr::null() };
    let have = supported(OUTPUTMIX_IDS[0]).unwrap_or(&[]);
    // SAFETY: per the contract.
    if let Err(e) = unsafe { check_required(n, iids, required, have) } {
        return e;
    }
    let mix = Mix {
        itf: Itf::new(&OUTPUTMIX_VTBL),
        realized: AtomicBool::new(false),
    };
    // SAFETY: per the contract.
    unsafe { *out = new_object(Kind::Mix(mix)) };
    SUCCESS
}

/// `SL_DEFAULTDEVICEID_AUDIOOUTPUT`.
const DEFAULT_OUTPUT: u32 = 0xFFFF_FFFE;
/// Android's wired headset device id (`DEVICE_ID_HEADSET`).
const HEADSET: u32 = 1;

static OUTPUTMIX_VTBL: Vtbl<3> = Vtbl([
    destination_devices as *const (),
    // RegisterDeviceChangeCallback: accepted; Android never calls it either.
    accept as *const (),
    reroute as *const (),
]);

/// # Safety
/// `count` is null or readable and writable; `ids` null or holding `*count` entries.
unsafe extern "C" fn destination_devices(_mix: *const Itf, count: *mut i32, ids: *mut u32) -> Res {
    if count.is_null() {
        return PARAMETER_INVALID;
    }
    let mut result = SUCCESS;
    // SAFETY: per the contract.
    unsafe {
        if !ids.is_null() {
            if *count < 1 {
                result = BUFFER_INSUFFICIENT;
            } else {
                *ids = DEFAULT_OUTPUT;
            }
        }
        *count = 1;
    }
    result
}

extern "C" fn accept() -> Res {
    SUCCESS
}

/// # Safety
/// `ids` is null or holds `n` entries.
unsafe extern "C" fn reroute(_mix: *const Itf, n: i32, ids: *const u32) -> Res {
    if n != 1 || ids.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    match unsafe { *ids } {
        DEFAULT_OUTPUT | HEADSET => SUCCESS,
        _ => PARAMETER_INVALID,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn engine_interfaces_are_listed_for_both_apis() {
        let mut n = 0;
        assert_eq!(query_num_engine_itfs(&mut n), SUCCESS);
        assert_eq!(n, 3);
        let mut id = std::ptr::null();
        assert_eq!(query_engine_itfs(2, &mut id), SUCCESS);
        // SAFETY: our id.
        assert_eq!(unsafe { iid::index_of(id) }, Some(XA_ENGINE));
        assert_eq!(query_engine_itfs(3, &mut id), PARAMETER_INVALID);
        assert!(id.is_null());
        // XA_OBJECTID_MEDIAPLAYER: not creatable here.
        assert_eq!(query_num(4, &mut n), FEATURE_UNSUPPORTED);
    }

    #[test]
    fn extension_names_truncate_with_a_nul() {
        let mut len = 0i16;
        // SAFETY: valid pointers.
        unsafe {
            assert_eq!(
                query_extension(std::ptr::null(), 0, std::ptr::null_mut(), &mut len),
                SUCCESS
            );
            assert_eq!(len, 21);
            let mut buf = [1 as c_char; 8];
            len = 8;
            assert_eq!(
                query_extension(std::ptr::null(), 0, buf.as_mut_ptr(), &mut len),
                BUFFER_INSUFFICIENT
            );
            assert_eq!(CStr::from_ptr(buf.as_ptr()), c"ANDROID");
            let mut ok = 0;
            assert_eq!(
                is_extension_supported(std::ptr::null(), c"ANDROID_SDK_LEVEL_35".as_ptr(), &mut ok),
                SUCCESS
            );
            assert_eq!(ok, 1);
        }
    }
}
