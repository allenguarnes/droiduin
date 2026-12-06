//! Skia's compiled shaders kept across launches: a `GrContextOptions::PersistentCache` backed by
//! one file per GPU backend, as Android's HWUI keeps its shader cache (AOSP
//! `libs/hwui/pipeline/skia/ShaderCache.cpp`).
//!
//! Without it, every launch compiles each shader program again the first time a frame needs
//! it, inside the frame's flush: SkSL to SPIR-V (Vulkan) or GLSL, then the driver's pipeline or
//! program. Measured on an RTX 5070 Ti (Vulkan, release): about 20 ms per new program, so
//! scrolling's first overscroll, a dialog's first scrim or a ripple misses a frame on every
//! launch, and the first GPU frame takes 70-90 ms. Skia keys programs by their description,
//! so the same file serves every later launch: Vulkan stores SPIR-V and the driver's
//! `VkPipelineCache` data (handed over by `storeVkPipelineCacheData`), GL program binaries.
//!
//! The file lives in `$XDG_CACHE_HOME/droiduin/` (the app's own `host-cache` in the sandbox,
//! so apps never share one), named after the backend. Its header holds an identity of the
//! device, driver and Droiduin build: a file written by another one starts over empty, since
//! GL binaries and pipeline caches are driver-specific and Skia's keys are version-specific.
//! Entries are read once when the backend is made (off the render thread) and the file is
//! written whole, atomically, when rendering goes idle or quits and something new was stored
//! (`ShaderCache::save`), never during a frame.
//!
//! skia-safe does not wrap `PersistentCache` (a C++ class with virtual methods), so this
//! builds its object by hand: a vtable laid out by the Itanium C++ ABI on x86-64. Skia calls
//! `load` as `load(sret, this, key)`: the returned `sk_sp<SkData>` (not trivially copyable) is
//! written through a hidden first pointer, as `GrVkPipelineStateBuilder::finalize` in Skia's
//! binary does. On other architectures the cache is off.

use std::{
    collections::HashMap,
    ffi::c_void,
    fs,
    hash::{Hash, Hasher},
    io::{self, Write as _},
    path::PathBuf,
    sync::Mutex,
};

use skia_bindings as sb;
use skia_safe::gpu::ContextOptions;

/// What the file starts with, before the identity.
const MAGIC: &[u8; 8] = b"DRSKIA1\n";

/// The most entry bytes kept; later programs are compiled every launch, as without a cache.
const MAX_BYTES: usize = 16 << 20;

/// Entries by key, and where they go.
struct Store {
    path: Option<PathBuf>,
    id: u64,
    entries: HashMap<Vec<u8>, Vec<u8>>,
    bytes: usize,
    /// Something was stored since the file was read or written.
    dirty: bool,
}

impl Store {
    fn insert(&mut self, key: &[u8], data: &[u8]) {
        let size = key.len() + data.len();
        if self.entries.get(key).is_some_and(|d| d == data) || self.bytes + size > MAX_BYTES {
            return;
        }
        if let Some(old) = self.entries.insert(key.to_vec(), data.to_vec()) {
            self.bytes -= key.len() + old.len();
        }
        self.bytes += size;
        self.dirty = true;
    }

    /// The file's bytes: magic, identity, then `<key len u32><data len u32><key><data>` per
    /// entry, little-endian.
    fn encode(&self) -> Vec<u8> {
        let mut out = Vec::with_capacity(16 + self.bytes + 8 * self.entries.len());
        out.extend_from_slice(MAGIC);
        out.extend_from_slice(&self.id.to_le_bytes());
        for (key, data) in &self.entries {
            out.extend_from_slice(&(key.len() as u32).to_le_bytes());
            out.extend_from_slice(&(data.len() as u32).to_le_bytes());
            out.extend_from_slice(key);
            out.extend_from_slice(data);
        }
        out
    }

    /// Entries of a file written for identity `id`; nothing for another identity or a
    /// malformed file.
    fn decode(bytes: &[u8], id: u64) -> HashMap<Vec<u8>, Vec<u8>> {
        let mut entries = HashMap::new();
        let Some(rest) = bytes.strip_prefix(MAGIC.as_slice()) else {
            return entries;
        };
        let Some((head, mut rest)) = rest.split_first_chunk::<8>() else {
            return entries;
        };
        if u64::from_le_bytes(*head) != id {
            return entries;
        }
        let u32_at = |b: &[u8]| u32::from_le_bytes(b.try_into().unwrap()) as usize;
        while !rest.is_empty() {
            let Some((lens, tail)) = rest.split_first_chunk::<8>() else {
                return HashMap::new();
            };
            let (k, d) = (u32_at(&lens[..4]), u32_at(&lens[4..]));
            if tail.len() < k.saturating_add(d) {
                return HashMap::new();
            }
            entries.insert(tail[..k].to_vec(), tail[k..k + d].to_vec());
            rest = &tail[k + d..];
        }
        entries
    }
}

/// The C++ object Skia holds: the vtable pointer first, as `PersistentCache` lays it out.
#[repr(C)]
struct Native {
    vptr: *const c_void,
    store: Mutex<Store>,
}

/// `GrContextOptions::PersistentCache`'s vtable, from its address point down: complete and
/// deleting destructors (Skia never deletes the object; it is ours), `load`, and the two- and
/// three-argument `store`.
#[repr(C)]
struct VTable {
    offset_to_top: isize,
    type_info: *const c_void,
    complete_dtor: unsafe extern "C" fn(*mut Native),
    deleting_dtor: unsafe extern "C" fn(*mut Native),
    load: unsafe extern "C" fn(*mut *mut sb::SkData, *const Native, *const sb::SkData),
    store: unsafe extern "C" fn(*const Native, *const sb::SkData, *const sb::SkData),
    store_described:
        unsafe extern "C" fn(*const Native, *const sb::SkData, *const sb::SkData, *const c_void),
}

struct SyncVTable(VTable);
// SAFETY: immutable function pointers and a null type info pointer.
unsafe impl Sync for SyncVTable {}

static VTABLE: SyncVTable = SyncVTable(VTable {
    offset_to_top: 0,
    type_info: std::ptr::null(),
    complete_dtor: dtor,
    deleting_dtor: dtor,
    load,
    store,
    store_described,
});

unsafe extern "C" fn dtor(_: *mut Native) {}

/// The bytes of `data`.
///
/// # Safety
/// `data` is a live `SkData` that outlives the returned slice.
unsafe fn bytes<'a>(data: *const sb::SkData) -> &'a [u8] {
    // SAFETY: per the contract; an SkData's span is its readable bytes.
    let span = unsafe { &(*data).fSpan };
    if span.fPtr.is_null() || span.fSize == 0 {
        return &[];
    }
    // SAFETY: see above.
    unsafe { std::slice::from_raw_parts(span.fPtr.cast::<u8>(), span.fSize) }
}

/// `sk_sp<SkData> load(const SkData& key)`: a copy of the entry, or null.
unsafe extern "C" fn load(ret: *mut *mut sb::SkData, this: *const Native, key: *const sb::SkData) {
    // SAFETY: Skia passes our object and a live key for the call.
    let (this, key) = unsafe { (&*this, bytes(key)) };
    let store = this.store.lock().unwrap_or_else(|e| e.into_inner());
    let found = match store.entries.get(key) {
        // SAFETY: copies `d` into a new SkData, whose one reference goes to the caller.
        Some(d) => unsafe { sb::C_SkData_MakeWithCopy(d.as_ptr().cast(), d.len()) },
        None => std::ptr::null_mut(),
    };
    // SAFETY: `ret` is the caller's uninitialized return slot.
    unsafe { ret.write(found) };
}

/// `void store(const SkData& key, const SkData& data)`.
unsafe extern "C" fn store(this: *const Native, key: *const sb::SkData, data: *const sb::SkData) {
    // SAFETY: Skia passes our object and live key and data for the call.
    let (this, key, data) = unsafe { (&*this, bytes(key), bytes(data)) };
    this.store
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .insert(key, data);
}

/// `void store(const SkData& key, const SkData& data, const SkString& description)`.
unsafe extern "C" fn store_described(
    this: *const Native,
    key: *const sb::SkData,
    data: *const sb::SkData,
    _: *const c_void,
) {
    // SAFETY: forwarded as received.
    unsafe { store(this, key, data) }
}

/// A backend's shader cache. Outlives the Skia context made with [`ShaderCache::options`].
pub(super) struct ShaderCache {
    native: Box<Native>,
}

impl ShaderCache {
    /// The cache of backend `kind` (a file name) on the device described by `device` (name and
    /// driver version), read from its file.
    pub(super) fn open(kind: &str, device: &str) -> ShaderCache {
        let path = dir().map(|d| d.join(format!("skia-{kind}")));
        let id = identity(device);
        let entries = path
            .as_ref()
            .and_then(|p| fs::read(p).ok())
            .map(|b| Store::decode(&b, id))
            .unwrap_or_default();
        let bytes = entries.iter().map(|(k, d)| k.len() + d.len()).sum();
        ShaderCache {
            native: Box::new(Native {
                vptr: (&raw const VTABLE.0.complete_dtor).cast(),
                store: Mutex::new(Store {
                    path,
                    id,
                    entries,
                    bytes,
                    dirty: false,
                }),
            }),
        }
    }

    /// Context options that use this cache (on x86-64; elsewhere Skia's defaults).
    pub(super) fn options(&self) -> ContextOptions {
        let mut options = ContextOptions::new();
        if cfg!(target_arch = "x86_64") {
            // SAFETY: `ContextOptions` is skia-safe's layout-identical mirror of
            // `GrContextOptions` (its `native_transmutable!`). `native` is a `PersistentCache`
            // object (see the module docs) that outlives the context by the caller's contract.
            unsafe {
                let native = &mut *(&raw mut options).cast::<sb::GrContextOptions>();
                native.fPersistentCache = (&raw const *self.native)
                    .cast_mut()
                    .cast::<sb::GrContextOptions_PersistentCache>();
            }
        }
        options
    }

    /// Writes the file when something was stored since it was read or last written.
    pub(super) fn save(&self) {
        let mut store = self.native.store.lock().unwrap_or_else(|e| e.into_inner());
        let Some(path) = store.path.clone().filter(|_| store.dirty) else {
            return;
        };
        store.dirty = false;
        let bytes = store.encode();
        drop(store);
        if let Err(e) = write_atomic(&path, &bytes) {
            eprintln!("W/droiduin: shader cache {}: {e}", path.display());
        }
    }
}

/// `$XDG_CACHE_HOME/droiduin`, else `~/.cache/droiduin`.
fn dir() -> Option<PathBuf> {
    let base = match std::env::var_os("XDG_CACHE_HOME").filter(|d| !d.is_empty()) {
        Some(d) => PathBuf::from(d),
        None => PathBuf::from(std::env::var_os("HOME")?).join(".cache"),
    };
    Some(base.join("droiduin"))
}

/// What a file must have been written by: `device` and this build of Droiduin (its size and
/// modification time; Skia is linked into it).
fn identity(device: &str) -> u64 {
    let mut h = std::hash::DefaultHasher::new();
    device.hash(&mut h);
    if let Ok(m) = fs::metadata("/proc/self/exe") {
        m.len().hash(&mut h);
        m.modified().ok().hash(&mut h);
    }
    h.finish()
}

fn write_atomic(path: &std::path::Path, bytes: &[u8]) -> io::Result<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = path.with_extension(format!("tmp{}", std::process::id()));
    let mut f = fs::File::create(&tmp)?;
    f.write_all(bytes)?;
    drop(f);
    fs::rename(&tmp, path).inspect_err(|_| {
        let _ = fs::remove_file(&tmp);
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn store(id: u64) -> Store {
        Store {
            path: None,
            id,
            entries: HashMap::new(),
            bytes: 0,
            dirty: false,
        }
    }

    #[test]
    fn entries_round_trip_for_the_same_identity_only() {
        let mut s = store(7);
        s.insert(b"key", b"data");
        s.insert(b"", b"empty key");
        let file = s.encode();
        assert_eq!(Store::decode(&file, 7), s.entries);
        assert!(Store::decode(&file, 8).is_empty());
    }

    #[test]
    fn truncated_or_foreign_files_read_as_empty() {
        let mut s = store(1);
        s.insert(b"key", b"data");
        let file = s.encode();
        assert!(Store::decode(&file[..file.len() - 1], 1).is_empty());
        assert!(Store::decode(b"not a cache file", 1).is_empty());
    }

    #[test]
    fn stores_stop_at_the_size_limit_and_replace_in_place() {
        let mut s = store(1);
        s.insert(b"a", &vec![0; MAX_BYTES - 10]);
        s.insert(b"b", &[0; 20]);
        assert!(!s.entries.contains_key(b"b".as_slice()));
        s.insert(b"a", b"small");
        assert_eq!(s.bytes, 6);
        assert!(s.dirty);
    }

    #[test]
    fn load_and_store_through_the_vtable() {
        let cache = ShaderCache::open("test", "device");
        let native: *const Native = &*cache.native;
        // SAFETY: SkData made and released here; the calls go through the vtable as Skia's do.
        unsafe {
            let key = sb::C_SkData_MakeWithCopy(b"k".as_ptr().cast(), 1);
            let data = sb::C_SkData_MakeWithCopy(b"value".as_ptr().cast(), 5);
            let vt = &*(*native).vptr.cast::<[usize; 4]>();
            let store: unsafe extern "C" fn(*const Native, *const sb::SkData, *const sb::SkData) =
                std::mem::transmute(vt[3]);
            store(native, key, data);
            let load: unsafe extern "C" fn(*mut *mut sb::SkData, *const Native, *const sb::SkData) =
                std::mem::transmute(vt[2]);
            let mut out = std::ptr::null_mut();
            load(&mut out, native, key);
            assert_eq!(bytes(out), b"value");
            for d in [key, data, out] {
                sb::C_SkData_unref(d);
            }
        }
    }
}
