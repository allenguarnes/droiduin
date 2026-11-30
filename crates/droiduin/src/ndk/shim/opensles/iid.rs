//! Interface ids: the `SL_IID_*` symbols of libOpenSLES and the `XA_IID_*` symbols of
//! libOpenMAXAL, data symbols each holding a pointer to a 16-byte id. The ids are our own
//! values, one per name, compared by content. As in Android's implementation, where both
//! libraries share one id table, `XA_IID_NULL` and `XA_IID_ANDROIDBUFFERQUEUESOURCE` are the
//! same ids as their `SL_IID_` namesakes.
//!
//! Spec references: frameworks/wilhelm `src/sl_iid.cpp`, `src/xa_iid.cpp`,
//! `src/libOpenSLES.map.txt` and `src/libOpenMAXAL.map.txt` @ android-15.0.0_r36.

use std::{ffi::c_void, ptr};

/// Every `SL_IID_*` Android's libOpenSLES exports, then every `XA_IID_*` of its
/// libOpenMAXAL that has an id of its own.
const NAMES: [&[u8]; 92] = [
    b"SL_IID_NULL",
    b"SL_IID_OBJECT",
    b"SL_IID_3DCOMMIT",
    b"SL_IID_3DDOPPLER",
    b"SL_IID_3DGROUPING",
    b"SL_IID_3DLOCATION",
    b"SL_IID_3DMACROSCOPIC",
    b"SL_IID_3DSOURCE",
    b"SL_IID_AUDIODECODERCAPABILITIES",
    b"SL_IID_AUDIOENCODER",
    b"SL_IID_AUDIOENCODERCAPABILITIES",
    b"SL_IID_AUDIOIODEVICECAPABILITIES",
    b"SL_IID_BASSBOOST",
    b"SL_IID_BUFFERQUEUE",
    b"SL_IID_DEVICEVOLUME",
    b"SL_IID_DYNAMICINTERFACEMANAGEMENT",
    b"SL_IID_DYNAMICSOURCE",
    b"SL_IID_EFFECTSEND",
    b"SL_IID_ENGINE",
    b"SL_IID_ENGINECAPABILITIES",
    b"SL_IID_ENVIRONMENTALREVERB",
    b"SL_IID_EQUALIZER",
    b"SL_IID_LED",
    b"SL_IID_METADATAEXTRACTION",
    b"SL_IID_METADATATRAVERSAL",
    b"SL_IID_MIDIMESSAGE",
    b"SL_IID_MIDIMUTESOLO",
    b"SL_IID_MIDITEMPO",
    b"SL_IID_MIDITIME",
    b"SL_IID_MUTESOLO",
    b"SL_IID_OUTPUTMIX",
    b"SL_IID_PITCH",
    b"SL_IID_PLAY",
    b"SL_IID_PLAYBACKRATE",
    b"SL_IID_PREFETCHSTATUS",
    b"SL_IID_PRESETREVERB",
    b"SL_IID_RATEPITCH",
    b"SL_IID_RECORD",
    b"SL_IID_SEEK",
    b"SL_IID_THREADSYNC",
    b"SL_IID_VIBRA",
    b"SL_IID_VIRTUALIZER",
    b"SL_IID_VISUALIZATION",
    b"SL_IID_VOLUME",
    b"SL_IID_ANDROIDEFFECT",
    b"SL_IID_ANDROIDEFFECTCAPABILITIES",
    b"SL_IID_ANDROIDEFFECTSEND",
    b"SL_IID_ANDROIDCONFIGURATION",
    b"SL_IID_ANDROIDSIMPLEBUFFERQUEUE",
    b"SL_IID_ANDROIDBUFFERQUEUESOURCE",
    b"SL_IID_ANDROIDACOUSTICECHOCANCELLATION",
    b"SL_IID_ANDROIDAUTOMATICGAINCONTROL",
    b"SL_IID_ANDROIDNOISESUPPRESSION",
    b"XA_IID_AUDIODECODERCAPABILITIES",
    b"XA_IID_AUDIOENCODER",
    b"XA_IID_AUDIOENCODERCAPABILITIES",
    b"XA_IID_AUDIOIODEVICECAPABILITIES",
    b"XA_IID_CAMERA",
    b"XA_IID_CAMERACAPABILITIES",
    b"XA_IID_CONFIGEXTENSION",
    b"XA_IID_DEVICEVOLUME",
    b"XA_IID_DYNAMICINTERFACEMANAGEMENT",
    b"XA_IID_DYNAMICSOURCE",
    b"XA_IID_ENGINE",
    b"XA_IID_EQUALIZER",
    b"XA_IID_IMAGECONTROLS",
    b"XA_IID_IMAGEDECODERCAPABILITIES",
    b"XA_IID_IMAGEEFFECTS",
    b"XA_IID_IMAGEENCODER",
    b"XA_IID_IMAGEENCODERCAPABILITIES",
    b"XA_IID_LED",
    b"XA_IID_METADATAEXTRACTION",
    b"XA_IID_METADATAINSERTION",
    b"XA_IID_METADATATRAVERSAL",
    b"XA_IID_OBJECT",
    b"XA_IID_OUTPUTMIX",
    b"XA_IID_PLAY",
    b"XA_IID_PLAYBACKRATE",
    b"XA_IID_PREFETCHSTATUS",
    b"XA_IID_RADIO",
    b"XA_IID_RDS",
    b"XA_IID_RECORD",
    b"XA_IID_SEEK",
    b"XA_IID_SNAPSHOT",
    b"XA_IID_STREAMINFORMATION",
    b"XA_IID_THREADSYNC",
    b"XA_IID_VIBRA",
    b"XA_IID_VIDEODECODERCAPABILITIES",
    b"XA_IID_VIDEOENCODER",
    b"XA_IID_VIDEOENCODERCAPABILITIES",
    b"XA_IID_VIDEOPOSTPROCESSING",
    b"XA_IID_VOLUME",
];

/// The `XA_IID_*` symbols whose ids are their `SL_IID_` namesakes'.
const SHARED: [(&[u8], &[u8]); 2] = [
    (b"XA_IID_NULL", b"SL_IID_NULL"),
    (
        b"XA_IID_ANDROIDBUFFERQUEUESOURCE",
        b"SL_IID_ANDROIDBUFFERQUEUESOURCE",
    ),
];

const fn index(name: &[u8]) -> usize {
    let mut i = 0;
    while i < NAMES.len() {
        let n = NAMES[i];
        if n.len() == name.len() {
            let mut k = 0;
            while k < n.len() && n[k] == name[k] {
                k += 1;
            }
            if k == n.len() {
                return i;
            }
        }
        i += 1;
    }
    panic!("unknown interface id")
}

pub(super) const OBJECT: usize = index(b"SL_IID_OBJECT");
pub(super) const ENGINE: usize = index(b"SL_IID_ENGINE");
pub(super) const OUTPUTMIX: usize = index(b"SL_IID_OUTPUTMIX");
pub(super) const PLAY: usize = index(b"SL_IID_PLAY");
pub(super) const BUFFERQUEUE: usize = index(b"SL_IID_BUFFERQUEUE");
pub(super) const SIMPLE_BUFFERQUEUE: usize = index(b"SL_IID_ANDROIDSIMPLEBUFFERQUEUE");
pub(super) const VOLUME: usize = index(b"SL_IID_VOLUME");
pub(super) const RECORD: usize = index(b"SL_IID_RECORD");
pub(super) const ANDROIDCONFIGURATION: usize = index(b"SL_IID_ANDROIDCONFIGURATION");
pub(super) const XA_ENGINE: usize = index(b"XA_IID_ENGINE");

/// An `SLInterfaceID_` / `XAInterfaceID_`: "DroiduinSLES" and the index.
#[repr(C)]
struct Guid([u8; 16]);

static IIDS: [Guid; NAMES.len()] = {
    let mut a = [const { Guid(*b"DroiduinSLES\0\0\0\0") }; NAMES.len()];
    let mut i = 0;
    while i < a.len() {
        a[i].0[15] = i as u8;
        i += 1;
    }
    a
};

/// A data symbol holding a pointer.
#[repr(transparent)]
struct Ptr(*const c_void);

// SAFETY: immutable pointers to immutable statics.
unsafe impl Sync for Ptr {}

static PTRS: [Ptr; NAMES.len()] = {
    let mut a = [const { Ptr(ptr::null()) }; NAMES.len()];
    let mut i = 0;
    while i < a.len() {
        a[i] = Ptr((&raw const IIDS[i]).cast());
        i += 1;
    }
    a
};

/// The id at `index` (an `SLInterfaceID` / `XAInterfaceID`).
pub(super) fn id(index: usize) -> *const c_void {
    PTRS[index].0
}

/// The index of interface id `iid`, by content.
///
/// # Safety
/// `iid` is null or points to 16 readable bytes.
pub(super) unsafe fn index_of(iid: *const c_void) -> Option<usize> {
    // SAFETY: per the contract.
    let g = unsafe { iid.cast::<Guid>().as_ref() }?;
    IIDS.iter().position(|x| x.0 == g.0)
}

/// The address of the data symbol `name` (an `SL_IID_*` or `XA_IID_*`).
pub(super) fn symbol(name: &[u8]) -> Option<usize> {
    let name = SHARED
        .iter()
        .find(|(xa, _)| *xa == name)
        .map_or(name, |(_, sl)| *sl);
    let i = NAMES.iter().position(|n| *n == name)?;
    Some(ptr::from_ref(&PTRS[i]) as usize)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The value of the data symbol `name`.
    fn read(name: &[u8]) -> *const c_void {
        // SAFETY: the data symbols hold pointers to our ids.
        unsafe { *(symbol(name).unwrap() as *const *const c_void) }
    }

    #[test]
    fn interface_ids_are_distinct_data_symbols() {
        // SAFETY: our ids.
        unsafe {
            assert_eq!(index_of(read(b"SL_IID_ENGINE")), Some(ENGINE));
            assert_eq!(index_of(read(b"SL_IID_PLAY")), Some(PLAY));
            assert_eq!(index_of(read(b"XA_IID_ENGINE")), Some(XA_ENGINE));
        }
        assert_ne!(read(b"XA_IID_OBJECT"), read(b"SL_IID_OBJECT"));
        assert!(symbol(b"SL_IID_NOPE").is_none());
        assert!(symbol(b"XA_IID_NOPE").is_none());
    }

    #[test]
    fn openmax_al_shares_two_ids_with_opensl_es() {
        assert_eq!(read(b"XA_IID_NULL"), read(b"SL_IID_NULL"));
        assert_eq!(
            read(b"XA_IID_ANDROIDBUFFERQUEUESOURCE"),
            read(b"SL_IID_ANDROIDBUFFERQUEUESOURCE")
        );
    }

    #[test]
    fn exports_every_name_of_the_ndk_map() {
        // libOpenSLES.map.txt: 53 SL_IID_ variables (a proxy for ARM code compares ids with
        // each of them).
        assert_eq!(NAMES.iter().filter(|n| n.starts_with(b"SL_")).count(), 53);
        // libOpenMAXAL.map.txt: 41 XA_IID_ variables.
        let xa = NAMES.iter().filter(|n| n.starts_with(b"XA_")).count() + SHARED.len();
        assert_eq!(xa, 41);
    }
}
