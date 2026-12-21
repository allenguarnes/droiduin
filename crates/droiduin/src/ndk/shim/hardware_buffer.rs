//! `AHardwareBuffer_*` (libnativewindow, libandroid) and the natives of
//! `android.hardware.HardwareBuffer`: one buffer object both sides share, in a sealed memfd.
//!
//! There is no gralloc: a buffer is zeroed CPU memory with Android's layout (stride = width;
//! `YCBCR_420_888` as I420: Y, then U, then V, chroma rounded up), reference counted, freed at
//! the last `release`. Color formats (`RGBA_8888`, `RGBX_8888`, `RGB_888`, `RGB_565`,
//! `RGBA_FP16`, `RGBA_1010102`, `R_8`), `BLOB` and `YCBCR_420_888` allocate with any usage
//! but protected content; depth and stencil formats, which only a GPU can use, do not.
//! `lock` hands out the memory itself (the whole buffer: the rect only names what the caller
//! touches), and `lockPlanes` the three YUV planes. The Java `HardwareBuffer` holds one
//! reference and reaches the bytes as a direct `ByteBuffer`.
//!
//! GL: `eglCreateImageKHR(EGL_NATIVE_BUFFER_ANDROID)` ([`super::egl`]) gives a buffer a host
//! texture ([`super::buffer_texture`]) on first import, and each image holds a reference to
//! the buffer until `eglDestroyImageKHR`. Once a buffer has its texture, a CPU-read lock of a
//! GPU-writable buffer (and the Java `ByteBuffer`) reads the texture back first, and the
//! `unlock` of a CPU-write lock uploads the memory. An acquire fence is waited for (`poll` on
//! the sync file) and closed; `unlock` returns no fence (-1): the work is done when it returns.
//!
//! Another process gets a buffer over a Unix socket (`sendHandleToUnixSocket`): the memfd and
//! the description, with what the GPU drew read back first. Both map the same memory and see
//! the same id; a buffer that comes (back) to a process that has it is that same object.
//!
//! ponytail: a texture is one process's: what the CPU writes there after a buffer was sent is in
//! the other's texture once that imports or receives it again, what the GPU draws once it is
//! sent again. Upgrade path: share the texture's dmabuf where the driver exports and imports it.
//!
//! ponytail: writes through the Java `ByteBuffer` reach the texture only at the next import or
//! CPU-write unlock; only the first layer is mirrored.
//!
//! Spec reference: NDK `android/hardware_buffer.h`, `android/hardware_buffer_jni.h` @
//! android-15.0.0_r36.

use std::{
    collections::HashMap,
    ffi::{c_int, c_void},
    hash::{BuildHasher as _, RandomState},
    io::{IoSlice, IoSliceMut},
    mem::{MaybeUninit, offset_of},
    os::fd::{AsFd, BorrowedFd, OwnedFd},
    sync::{
        LazyLock, Mutex, MutexGuard, PoisonError,
        atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering},
    },
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject},
    sys::{self, jint, jlong, jobject},
};
use rustix::{
    io::Errno,
    net::{
        RecvAncillaryBuffer, RecvAncillaryMessage, RecvFlags, SendAncillaryBuffer,
        SendAncillaryMessage, SendFlags, recvmsg, sendmsg,
    },
};

use super::{
    android::{clear, env},
    buffer_texture::Mirror,
};
use crate::display::remote::Mapping;

/// Android's `BAD_VALUE`.
const BAD_VALUE: c_int = -::libc::EINVAL;
/// Android's `INVALID_OPERATION`.
const INVALID_OPERATION: c_int = -::libc::ENOSYS;
const OK: c_int = 0;

const CLASS: &str = "android/hardware/HardwareBuffer";

// `AHARDWAREBUFFER_FORMAT_*` with CPU layouts.
pub(super) const RGBA_8888: u32 = 1;
pub(super) const RGBX_8888: u32 = 2;
pub(super) const RGB_888: u32 = 3;
pub(super) const RGB_565: u32 = 4;
pub(super) const RGBA_FP16: u32 = 0x16;
const BLOB: u32 = 0x21;
pub(super) const YCBCR_420_888: u32 = 0x23;
pub(super) const RGBA_1010102: u32 = 0x2b;
pub(super) const R_8: u32 = 0x38;
const USAGE_CPU_READ_MASK: u64 = 0xf;
const USAGE_CPU_WRITE_MASK: u64 = 0xf0;
const USAGE_GPU_COLOR_OUTPUT: u64 = 1 << 9;
const USAGE_PROTECTED_CONTENT: u64 = 1 << 14;

/// `AHardwareBuffer_Desc`.
#[repr(C)]
#[derive(Clone, Copy, Default, Debug, PartialEq)]
struct Desc {
    width: u32,
    height: u32,
    layers: u32,
    format: u32,
    usage: u64,
    stride: u32,
    rfu0: u32,
    rfu1: u64,
}

/// `AHardwareBuffer_Plane`.
#[repr(C)]
struct Plane {
    data: *mut c_void,
    pixel_stride: u32,
    row_stride: u32,
}

/// `AHardwareBuffer_Planes`.
#[repr(C)]
struct Planes {
    count: u32,
    planes: [Plane; 4],
}

/// `android_native_base_t` (`nativebase/nativebase.h`).
#[repr(C)]
struct NativeBase {
    magic: u32,
    version: u32,
    reserved: [usize; 4],
    inc_ref: unsafe extern "C" fn(*mut NativeBase),
    dec_ref: unsafe extern "C" fn(*mut NativeBase),
}

/// `ANativeWindowBuffer` (`nativebase/nativebase.h`), what an `EGLClientBuffer` of a buffer
/// points at.
#[repr(C)]
struct WindowBuffer {
    common: NativeBase,
    width: i32,
    height: i32,
    stride: i32,
    format: i32,
    usage_deprecated: i32,
    layer_count: usize,
    reserved: usize,
    /// The gralloc handle: none here.
    handle: usize,
    usage: u64,
    reserved_proc: [usize; 7],
}

/// `ANDROID_NATIVE_BUFFER_MAGIC`.
const BUFFER_MAGIC: u32 = u32::from_be_bytes(*b"_bfr");

/// An `AHardwareBuffer*`, laid out as far in as native code reads Android's: there it is a
/// `GraphicBuffer`, a `RefBase` (two words) and then an `ANativeWindowBuffer`. ANGLE, in
/// every Chromium, makes the client buffer itself by adding those two words and reads the
/// size, format and usage there, without `eglGetNativeClientBufferANDROID`.
#[repr(C)]
struct Buffer {
    ref_base: [usize; 2],
    window: WindowBuffer,
    desc: Desc,
    id: u64,
    refs: AtomicU32,
    /// The pixels (page aligned) and the memfd they are in, for another process.
    data: Mapping,
    fd: OwnedFd,
    /// The host texture, from the first `EGLImage` on.
    gl: Mutex<Option<Mirror>>,
    /// The [`Buffer::writes`] the texture has.
    uploaded: AtomicU64,
    /// A CPU-write lock is held: `unlock` uploads.
    cpu_write: AtomicBool,
}

impl Buffer {
    fn ptr(&self) -> *mut u8 {
        self.data.as_ptr()
    }

    /// The first layer's bytes.
    ///
    /// # Safety
    /// No other Rust reference to the memory is live (C code may hold pointers).
    // The memory is raw and shared with C (like an UnsafeCell); the contract above is the guard.
    #[allow(clippy::mut_from_ref)]
    unsafe fn layer0(&self) -> &mut [u8] {
        let len = layer_bytes(&self.desc).unwrap_or(0);
        // SAFETY: the allocation holds at least one layer; per the contract.
        unsafe { std::slice::from_raw_parts_mut(self.ptr(), len) }
    }

    /// Counts the times the memory was written, by any process that has it (behind the pixels).
    fn writes(&self) -> &AtomicU64 {
        // SAFETY: `TAIL` bytes follow the pixels, aligned (`total_bytes`), and only this
        // counter is there.
        unsafe { &*self.ptr().add(self.data.len() - TAIL).cast::<AtomicU64>() }
    }

    /// The memory was just written: updates the texture, if any.
    fn written(&self, gl: &Option<Mirror>) {
        self.writes().fetch_add(1, Ordering::AcqRel);
        self.refresh(gl);
    }

    /// Uploads the memory if it was written (here or elsewhere) since the last upload.
    fn refresh(&self, gl: &Option<Mirror>) {
        if let Some(m) = gl {
            let writes = self.writes().load(Ordering::Acquire);
            if self.uploaded.swap(writes, Ordering::Relaxed) != writes {
                // SAFETY: the mirror lock serializes our own access.
                m.upload(unsafe { self.layer0() });
            }
        }
    }

    fn mirror(&self) -> MutexGuard<'_, Option<Mirror>> {
        self.gl.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// Readies the memory for CPU access with `usage`: reads back what the GPU may have drawn.
    fn begin_cpu(&self, usage: u64) {
        if usage & USAGE_CPU_WRITE_MASK != 0 {
            self.cpu_write.store(true, Ordering::Relaxed);
        }
        if usage & USAGE_CPU_READ_MASK != 0
            && self.desc.usage & USAGE_GPU_COLOR_OUTPUT != 0
            && let Some(m) = &*self.mirror()
        {
            // SAFETY: the mirror lock serializes our own access.
            m.read_back(unsafe { self.layer0() });
        }
    }
}

impl Drop for Buffer {
    fn drop(&mut self) {
        let mut live = live();
        // Not if the same buffer was received anew after the last reference went.
        if live.get(&self.id) == Some(&(&raw const *self as usize)) {
            live.remove(&self.id);
        }
    }
}

/// Bytes per pixel of a single-plane format, `None` for `YCBCR_420_888` (planar).
fn pixel_bytes(format: u32) -> Option<Option<u32>> {
    Some(match format {
        RGBA_8888 | RGBX_8888 | RGBA_1010102 => Some(4),
        RGB_888 => Some(3),
        RGB_565 => Some(2),
        RGBA_FP16 => Some(8),
        R_8 | BLOB => Some(1),
        YCBCR_420_888 => None,
        _ => return None,
    })
}

/// The bytes one layer of `desc` takes, if it can be allocated here.
fn layer_bytes(desc: &Desc) -> Option<usize> {
    let (w, h) = (desc.width as usize, desc.height as usize);
    if w == 0
        || h == 0
        || desc.layers == 0
        || desc.usage & USAGE_PROTECTED_CONTENT != 0
        || (desc.format == BLOB && h != 1)
    {
        return None;
    }
    match pixel_bytes(desc.format)? {
        Some(bpp) => w.checked_mul(h)?.checked_mul(bpp as usize),
        None => {
            let chroma = w.div_ceil(2).checked_mul(h.div_ceil(2))?;
            w.checked_mul(h)?.checked_add(chroma * 2)
        }
    }
}

/// The memory behind a buffer's pixels ([`Buffer::writes`]).
const TAIL: usize = 16;

/// The memory a buffer of `desc` takes: all layers, then [`TAIL`]; `None` for a description
/// we can't allocate.
fn total_bytes(desc: &Desc) -> Option<usize> {
    // Past 1 GiB something is wrong; Android's allocators fail far earlier.
    layer_bytes(desc)?
        .checked_mul(desc.layers as usize)?
        .checked_next_multiple_of(16)
        .filter(|&n| n <= 1 << 30)
        .map(|n| n + TAIL)
}

/// This process's buffers (id -> `Buffer*`), each removed as it is freed.
fn live() -> MutexGuard<'static, HashMap<u64, usize>> {
    static LIVE: LazyLock<Mutex<HashMap<u64, usize>>> = LazyLock::new(Mutex::default);
    LIVE.lock().unwrap_or_else(PoisonError::into_inner)
}

/// A new buffer with one reference, or `None` for a description we can't allocate.
fn new_buffer(desc: &Desc) -> Option<*mut Buffer> {
    let (fd, data) = Mapping::create(c"droiduin-buffer", total_bytes(desc)?)
        .inspect_err(|e| eprintln!("E/droiduin: AHardwareBuffer: {e}"))
        .ok()?;
    // Unique among processes, as Android's (whose upper half is the pid: isolated ones all
    // see themselves as 1 here, so it is random).
    static NEXT_ID: LazyLock<AtomicU64> =
        LazyLock::new(|| AtomicU64::new(RandomState::new().hash_one(0) << 32 | 1));
    let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
    Some(buffer_on(desc, id, fd, data, &mut live()))
}

/// A buffer of `desc` (which [`total_bytes`] accepts) on the memory `data` of `fd`, with one
/// reference, listed in `live`.
fn buffer_on(
    desc: &Desc,
    id: u64,
    fd: OwnedFd,
    data: Mapping,
    live: &mut HashMap<u64, usize>,
) -> *mut Buffer {
    let desc = Desc {
        stride: desc.width,
        rfu0: 0,
        rfu1: 0,
        ..*desc
    };
    let b = Box::into_raw(Box::new(Buffer {
        ref_base: [0; 2],
        window: WindowBuffer {
            common: NativeBase {
                magic: BUFFER_MAGIC,
                version: size_of::<WindowBuffer>() as u32,
                reserved: [0; 4],
                inc_ref: window_inc_ref,
                dec_ref: window_dec_ref,
            },
            width: desc.width as i32,
            height: desc.height as i32,
            stride: desc.stride as i32,
            format: desc.format as i32,
            usage_deprecated: desc.usage as i32,
            layer_count: desc.layers as usize,
            reserved: 0,
            handle: 0,
            usage: desc.usage,
            reserved_proc: [0; 7],
        },
        desc,
        id,
        refs: AtomicU32::new(1),
        data,
        fd,
        gl: Mutex::new(None),
        uploaded: AtomicU64::new(0),
        cpu_write: AtomicBool::new(false),
    }));
    live.insert(id, b as usize);
    b
}

/// # Safety
/// `b` is a live buffer from [`new_buffer`].
unsafe fn acquire_ref(b: *const Buffer) {
    // SAFETY: per the contract.
    unsafe { &*b }.refs.fetch_add(1, Ordering::Relaxed);
}

/// # Safety
/// `b` is a live buffer from [`new_buffer`] whose reference the caller gives up.
unsafe fn release_ref(b: *mut Buffer) {
    // SAFETY: per the contract.
    if unsafe { &*b }.refs.fetch_sub(1, Ordering::AcqRel) == 1 {
        // SAFETY: the last reference: nothing else uses it.
        drop(unsafe { Box::from_raw(b) });
    }
}

/// `common.incRef` of a buffer's [`WindowBuffer`].
///
/// # Safety
/// `base` is a live buffer's.
unsafe extern "C" fn window_inc_ref(base: *mut NativeBase) {
    // SAFETY: per the contract.
    unsafe { acquire_ref(of_window(base.cast())) };
}

/// `common.decRef` of a buffer's [`WindowBuffer`].
///
/// # Safety
/// `base` is a live buffer's, and the caller gives up a reference.
unsafe extern "C" fn window_dec_ref(base: *mut NativeBase) {
    // SAFETY: per the contract.
    unsafe { release_ref(of_window(base.cast())) };
}

/// The buffer whose [`WindowBuffer`] is at `window`.
fn of_window(window: *mut c_void) -> *mut Buffer {
    window.wrapping_byte_sub(offset_of!(Buffer, window)).cast()
}

/// The buffer an `EGLClientBuffer` stands for: the buffer's [`WindowBuffer`] (told by its
/// magic, which no buffer starts with), or the buffer itself, as our own
/// `eglGetNativeClientBufferANDROID` returns it.
///
/// # Safety
/// `client` points at a live buffer or its [`WindowBuffer`].
unsafe fn of_client(client: *mut c_void) -> *mut Buffer {
    // SAFETY: per the contract; both begin with at least a word.
    if unsafe { client.cast::<u32>().read() } == BUFFER_MAGIC {
        of_window(client)
    } else {
        client.cast()
    }
}

/// A reference to a buffer, for the shim's own producers ([`super::media`]'s image reader).
pub(super) struct BufferRef(*mut Buffer);

// SAFETY: buffers are shared between threads as the NDK's are: the count is atomic, the
// texture behind a lock, and who may touch the memory when is up to the holders.
unsafe impl Send for BufferRef {}
// SAFETY: as above.
unsafe impl Sync for BufferRef {}

impl BufferRef {
    /// Whether [`BufferRef::allocate`] makes buffers of `format` with `usage`.
    pub(super) fn supported(format: u32, usage: u64) -> bool {
        layer_bytes(&Self::desc((1, 1), format, usage)).is_some()
    }

    /// A new one-layer buffer, or `None` if it can't be allocated.
    pub(super) fn allocate(size: (u32, u32), format: u32, usage: u64) -> Option<BufferRef> {
        new_buffer(&Self::desc(size, format, usage)).map(BufferRef)
    }

    fn desc((width, height): (u32, u32), format: u32, usage: u64) -> Desc {
        Desc {
            width,
            height,
            layers: 1,
            format,
            usage,
            ..Desc::default()
        }
    }

    fn buffer(&self) -> &Buffer {
        // SAFETY: live while this reference is held.
        unsafe { &*self.0 }
    }

    /// The `AHardwareBuffer*`, without a reference of its own.
    pub(super) fn as_ptr(&self) -> *mut c_void {
        self.0.cast()
    }

    pub(super) fn size(&self) -> (u32, u32) {
        (self.buffer().desc.width, self.buffer().desc.height)
    }

    /// Whether anyone else (the app, an `EGLImage`) holds a reference.
    pub(super) fn is_shared(&self) -> bool {
        self.buffer().refs.load(Ordering::Acquire) > 1
    }

    /// The memory, ready for the CPU to read.
    pub(super) fn lock_read(&self) -> *mut u8 {
        self.buffer().begin_cpu(USAGE_CPU_READ_MASK);
        self.buffer().ptr()
    }

    /// Has `fill` write the first layer, then updates the buffer's texture if it has one. The
    /// caller makes sure nobody reads the buffer meanwhile.
    pub(super) fn write(&self, fill: impl FnOnce(&mut [u8])) {
        let b = self.buffer();
        let mirror = b.mirror();
        // SAFETY: the mirror lock serializes our own access.
        let data = unsafe { b.layer0() };
        fill(data);
        b.written(&mirror);
    }
}

impl Drop for BufferRef {
    fn drop(&mut self) {
        // SAFETY: this reference, given up once.
        unsafe { release_ref(self.0) };
    }
}

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AHardwareBuffer_allocate" => allocate as *const () as usize,
        b"AHardwareBuffer_isSupported" => is_supported as *const () as usize,
        b"AHardwareBuffer_acquire" => acquire as *const () as usize,
        b"AHardwareBuffer_release" => release as *const () as usize,
        b"AHardwareBuffer_describe" => describe as *const () as usize,
        b"AHardwareBuffer_getId" => get_id as *const () as usize,
        b"AHardwareBuffer_lock" => lock as *const () as usize,
        b"AHardwareBuffer_lockAndGetInfo" => lock_and_get_info as *const () as usize,
        b"AHardwareBuffer_lockPlanes" => lock_planes as *const () as usize,
        b"AHardwareBuffer_unlock" => unlock as *const () as usize,
        b"AHardwareBuffer_fromHardwareBuffer" => from_hardware_buffer as *const () as usize,
        b"AHardwareBuffer_toHardwareBuffer" => to_hardware_buffer as *const () as usize,
        b"AHardwareBuffer_sendHandleToUnixSocket" => send_handle as *const () as usize,
        b"AHardwareBuffer_recvHandleFromUnixSocket" => recv_handle as *const () as usize,
        _ => return None,
    })
}

/// What goes over a socket with a buffer's memfd.
#[repr(C)]
#[derive(Clone, Copy)]
struct Handle {
    magic: u64,
    id: u64,
    desc: Desc,
}

const HANDLE_MAGIC: u64 = u64::from_ne_bytes(*b"droidAHB");
const HANDLE_BYTES: usize = size_of::<Handle>();

/// `AHardwareBuffer_sendHandleToUnixSocket(buffer, socket)`: 0, or a negative error number.
///
/// # Safety
/// `b` is null or a live buffer; `socket` an open descriptor.
unsafe extern "C" fn send_handle(b: *const Buffer, socket: c_int) -> c_int {
    // SAFETY: per the contract.
    let Some(b) = (unsafe { b.as_ref() }) else {
        return BAD_VALUE;
    };
    if socket < 0 {
        return -::libc::EBADF;
    }
    // What the GPU drew here goes with the memory, as a write for whoever gets it.
    if b.desc.usage & USAGE_GPU_COLOR_OUTPUT != 0
        && let Some(m) = &*b.mirror()
    {
        // SAFETY: the mirror lock serializes our own access.
        m.read_back(unsafe { b.layer0() });
        let writes = b.writes().fetch_add(1, Ordering::AcqRel);
        b.uploaded.store(writes + 1, Ordering::Relaxed);
    }
    let handle = Handle {
        magic: HANDLE_MAGIC,
        id: b.id,
        desc: b.desc,
    };
    // SAFETY: `Handle` is integers without padding between them.
    let bytes: [u8; HANDLE_BYTES] = unsafe { std::mem::transmute(handle) };
    let fds = [b.fd.as_fd()];
    let mut space = [MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(1))];
    let mut control = SendAncillaryBuffer::new(&mut space);
    control.push(SendAncillaryMessage::ScmRights(&fds));
    // SAFETY: per the contract, open during the call.
    let socket = unsafe { BorrowedFd::borrow_raw(socket) };
    let sent = rustix::io::retry_on_intr(|| {
        let bytes = [IoSlice::new(&bytes)];
        sendmsg(socket, &bytes, &mut control, SendFlags::NOSIGNAL)
    });
    match sent {
        Ok(HANDLE_BYTES) => OK,
        Ok(_) => INVALID_OPERATION,
        Err(e) => {
            eprintln!("E/droiduin: AHardwareBuffer not sent: {e}");
            -e.raw_os_error()
        }
    }
}

/// `AHardwareBuffer_recvHandleFromUnixSocket(socket, out)`: a reference to the buffer another
/// process sent; 0, or a negative error number and `*out` null.
///
/// # Safety
/// `out` is null or writable; `socket` an open descriptor.
unsafe extern "C" fn recv_handle(socket: c_int, out: *mut *mut Buffer) -> c_int {
    // SAFETY: per the contract.
    let Some(out) = (unsafe { out.as_mut() }) else {
        return BAD_VALUE;
    };
    *out = std::ptr::null_mut();
    if socket < 0 {
        return -::libc::EBADF;
    }
    // SAFETY: per the contract, open during the call.
    match receive(unsafe { BorrowedFd::borrow_raw(socket) }) {
        Ok(Some(b)) => {
            *out = b;
            OK
        }
        Ok(None) => {
            eprintln!("E/droiduin: AHardwareBuffer: what came over the socket is no buffer");
            INVALID_OPERATION
        }
        Err(e) => {
            eprintln!("E/droiduin: AHardwareBuffer not received: {e}");
            -e.raw_os_error()
        }
    }
}

/// The buffer the next message on `socket` carries, with a reference for the caller; `None`
/// if it is none. The sender may be a less trusted process: all of it is checked.
fn receive(socket: BorrowedFd) -> Result<Option<*mut Buffer>, Errno> {
    let mut bytes = [0; HANDLE_BYTES];
    let mut space = [MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(1))];
    let mut control = RecvAncillaryBuffer::new(&mut space);
    let got = rustix::io::retry_on_intr(|| {
        let mut bytes = [IoSliceMut::new(&mut bytes)];
        recvmsg(socket, &mut bytes, &mut control, RecvFlags::CMSG_CLOEXEC)
    })?;
    let fd = control.drain().find_map(|m| match m {
        RecvAncillaryMessage::ScmRights(mut fds) => fds.next(),
        _ => None,
    });
    // SAFETY: `Handle` is integers: any bytes are one.
    let handle: Handle = unsafe { std::mem::transmute(bytes) };
    let (HANDLE_BYTES, HANDLE_MAGIC, Some(fd)) = (got.bytes, handle.magic, fd) else {
        return Ok(None);
    };
    Ok(of_handle(&handle, fd))
}

/// This process's buffer of a received `handle`, else a new one on the memory of `fd`.
fn of_handle(handle: &Handle, fd: OwnedFd) -> Option<*mut Buffer> {
    let desc = &handle.desc;
    let data = Mapping::shared(fd.as_fd(), total_bytes(desc)?).ok()?;
    let mut live = live();
    if let Some(&known) = live.get(&handle.id) {
        let known = known as *mut Buffer;
        // SAFETY: a buffer leaves the list, under the lock, before it is freed.
        let b = unsafe { &*known };
        let inode = |fd: &OwnedFd| rustix::fs::fstat(fd).ok().map(|s| (s.st_dev, s.st_ino));
        // The id is its sender's word: the memory tells. And not a buffer whose last
        // reference just went.
        let again = b.desc == *desc
            && inode(&b.fd) == inode(&fd)
            && b.refs
                .try_update(Ordering::AcqRel, Ordering::Relaxed, |n| {
                    (n > 0).then_some(n + 1)
                })
                .is_ok();
        if again {
            drop(live);
            b.refresh(&b.mirror());
            return Some(known);
        }
    }
    Some(buffer_on(desc, handle.id, fd, data, &mut live))
}

/// # Safety
/// `desc` is null or readable, `out` null or writable.
unsafe extern "C" fn allocate(desc: *const Desc, out: *mut *mut Buffer) -> c_int {
    if desc.is_null() || out.is_null() {
        return BAD_VALUE;
    }
    // SAFETY: per the contract.
    let b = new_buffer(unsafe { &*desc });
    // SAFETY: per the contract.
    unsafe { *out = b.unwrap_or(std::ptr::null_mut()) };
    if b.is_some() { OK } else { BAD_VALUE }
}

/// # Safety
/// `desc` is null or readable.
unsafe extern "C" fn is_supported(desc: *const Desc) -> c_int {
    // SAFETY: per the contract.
    (!desc.is_null() && layer_bytes(unsafe { &*desc }).is_some()) as c_int
}

/// # Safety
/// `b` is null or a live buffer.
unsafe extern "C" fn acquire(b: *mut Buffer) {
    if !b.is_null() {
        // SAFETY: per the contract.
        unsafe { acquire_ref(b) };
    }
}

/// # Safety
/// `b` is null or a live buffer whose reference the caller gives up.
unsafe extern "C" fn release(b: *mut Buffer) {
    if !b.is_null() {
        // SAFETY: per the contract.
        unsafe { release_ref(b) };
    }
}

/// # Safety
/// `b` is null or a live buffer; `out` null or writable.
unsafe extern "C" fn describe(b: *const Buffer, out: *mut Desc) {
    if !b.is_null() && !out.is_null() {
        // SAFETY: per the contract.
        unsafe { *out = (*b).desc };
    }
}

/// # Safety
/// `b` is null or a live buffer; `out` null or writable.
unsafe extern "C" fn get_id(b: *const Buffer, out: *mut u64) -> c_int {
    if b.is_null() || out.is_null() {
        return BAD_VALUE;
    }
    // SAFETY: per the contract.
    unsafe { *out = (*b).id };
    OK
}

/// Waits for an acquire fence (a sync file, readable once signaled) and closes it.
pub(super) fn wait_fence(fence: i32) {
    if fence < 0 {
        return;
    }
    let mut p = libc::pollfd {
        fd: fence,
        events: libc::POLLIN,
        revents: 0,
    };
    // SAFETY: a pollfd on the stack; the caller handed us the descriptor.
    unsafe {
        while libc::poll(&mut p, 1, -1) < 0
            && std::io::Error::last_os_error().kind() == std::io::ErrorKind::Interrupted
        {}
        libc::close(fence);
    }
}

/// Live images of our buffers (`EGLImage` -> `Buffer*`), each holding a reference.
fn images() -> MutexGuard<'static, HashMap<usize, usize>> {
    static IMAGES: LazyLock<Mutex<HashMap<usize, usize>>> = LazyLock::new(Mutex::default);
    IMAGES.lock().unwrap_or_else(PoisonError::into_inner)
}

/// `eglCreateImageKHR(dpy, EGL_NATIVE_BUFFER_ANDROID, client)`: a new image of the client
/// buffer ([`of_client`]), 0 if it has no GL form.
///
/// # Safety
/// `client` is null, a live buffer or a live buffer's [`WindowBuffer`].
pub(super) unsafe fn create_image(dpy: usize, client: *mut c_void) -> usize {
    if client.is_null() {
        return 0;
    }
    // SAFETY: per the contract.
    let b = unsafe { of_client(client) };
    // SAFETY: per the contract.
    let buf = unsafe { &*b };
    let mut gl = buf.mirror();
    if gl.is_some() {
        buf.refresh(&gl);
    } else {
        let d = buf.desc;
        let writes = buf.writes().load(Ordering::Acquire);
        buf.uploaded.store(writes, Ordering::Relaxed);
        // SAFETY: the mirror lock serializes our own access.
        *gl = Mirror::new(dpy, (d.width, d.height), d.format, unsafe { buf.layer0() });
    }
    let image = gl.as_ref().map_or(0, |m| m.image(dpy));
    drop(gl);
    if image != 0 {
        // SAFETY: per the contract; the image's reference, dropped in `image_destroyed`.
        unsafe { acquire_ref(b) };
        images().insert(image, b as usize);
    }
    image
}

/// `eglDestroyImageKHR` destroyed `image`: drops its buffer reference if it is one of ours.
pub(super) fn image_destroyed(image: usize) {
    let b = images().remove(&image);
    if let Some(b) = b {
        // SAFETY: the reference `create_image` took.
        unsafe { release_ref(b as *mut Buffer) };
    }
}

/// # Safety
/// `b` is null or a live buffer; `out` null or writable.
unsafe extern "C" fn lock(
    b: *mut Buffer,
    usage: u64,
    fence: i32,
    _rect: *const c_void,
    out: *mut *mut c_void,
) -> c_int {
    wait_fence(fence);
    // SAFETY: per the contract.
    if b.is_null() || out.is_null() || unsafe { (*b).desc.format } == YCBCR_420_888 {
        // Android too refuses `lock` on a multi-plane buffer: that's `lockPlanes`.
        return BAD_VALUE;
    }
    // SAFETY: per the contract.
    let b = unsafe { &*b };
    b.begin_cpu(usage);
    // SAFETY: per the contract.
    unsafe { *out = b.ptr().cast() };
    OK
}

/// # Safety
/// As [`lock`]; `bpp` and `stride` are null or writable.
unsafe extern "C" fn lock_and_get_info(
    b: *mut Buffer,
    usage: u64,
    fence: i32,
    rect: *const c_void,
    out: *mut *mut c_void,
    bpp: *mut i32,
    stride: *mut i32,
) -> c_int {
    // SAFETY: per the contract.
    let r = unsafe { lock(b, usage, fence, rect, out) };
    if r == OK {
        // SAFETY: `lock` succeeded, so `b` is live and single-plane.
        let desc = unsafe { (*b).desc };
        let pb = pixel_bytes(desc.format).flatten().unwrap_or(1);
        if !bpp.is_null() {
            // SAFETY: per the contract.
            unsafe { *bpp = pb as i32 };
        }
        if !stride.is_null() {
            // SAFETY: per the contract.
            unsafe { *stride = (desc.stride * pb) as i32 };
        }
    }
    r
}

/// # Safety
/// `b` is null or a live buffer; `out` null or writable.
unsafe extern "C" fn lock_planes(
    b: *mut Buffer,
    usage: u64,
    fence: i32,
    _rect: *const c_void,
    out: *mut Planes,
) -> c_int {
    wait_fence(fence);
    if b.is_null() || out.is_null() {
        return BAD_VALUE;
    }
    // SAFETY: per the contract.
    let b = unsafe { &*b };
    b.begin_cpu(usage);
    let d = b.desc;
    let plane = |at: usize, pixel_stride: u32, row_stride: u32| Plane {
        // SAFETY: `at` is within the buffer (see `layer_bytes`).
        data: unsafe { b.ptr().add(at) }.cast(),
        pixel_stride,
        row_stride,
    };
    let none = || Plane {
        data: std::ptr::null_mut(),
        pixel_stride: 0,
        row_stride: 0,
    };
    let planes = match pixel_bytes(d.format).flatten() {
        Some(bpp) => Planes {
            count: 1,
            planes: [plane(0, bpp, d.stride * bpp), none(), none(), none()],
        },
        None => {
            let (w, h) = (d.width as usize, d.height as usize);
            let cw = w.div_ceil(2);
            let u = w * h;
            let v = u + cw * h.div_ceil(2);
            Planes {
                count: 3,
                planes: [
                    plane(0, 1, d.stride),
                    plane(u, 1, cw as u32),
                    plane(v, 1, cw as u32),
                    none(),
                ],
            }
        }
    };
    // SAFETY: per the contract.
    unsafe { *out = planes };
    OK
}

/// # Safety
/// `b` is null or a live buffer; `fence` null or writable.
unsafe extern "C" fn unlock(b: *mut Buffer, fence: *mut i32) -> c_int {
    if b.is_null() {
        return BAD_VALUE;
    }
    // SAFETY: per the contract.
    let b = unsafe { &*b };
    if b.cpu_write.swap(false, Ordering::Relaxed) {
        b.written(&b.mirror());
    }
    if !fence.is_null() {
        // SAFETY: per the contract.
        unsafe { *fence = -1 };
    }
    OK
}

/// The `HardwareBuffer`'s buffer, not acquired (as Android's); null for null or a closed one.
///
/// # Safety
/// JNI calling convention.
unsafe extern "C" fn from_hardware_buffer(env: *mut sys::JNIEnv, obj: jobject) -> *mut Buffer {
    // SAFETY: per the contract.
    let Some(mut env) = (unsafe { self::env(env) }) else {
        return std::ptr::null_mut();
    };
    if obj.is_null() {
        return std::ptr::null_mut();
    }
    // SAFETY: a live reference from the caller.
    let obj = unsafe { JObject::from_raw(obj) };
    match env
        .call_method(&obj, "nativeHandle", "()J", &[])
        .and_then(|v| v.j())
    {
        Ok(h) => h as *mut Buffer,
        Err(_) => {
            clear(&mut env);
            std::ptr::null_mut()
        }
    }
}

/// A new `HardwareBuffer` holding its own reference to `b`.
///
/// # Safety
/// JNI calling convention; `b` is null or a live buffer.
unsafe extern "C" fn to_hardware_buffer(env: *mut sys::JNIEnv, b: *mut Buffer) -> jobject {
    // SAFETY: per the contract.
    let Some(mut env) = (unsafe { self::env(env) }) else {
        return std::ptr::null_mut();
    };
    if b.is_null() {
        return std::ptr::null_mut();
    }
    // SAFETY: per the contract; the Java object owns this reference.
    unsafe { acquire_ref(b) };
    let made = env.call_static_method(
        CLASS,
        "fromNative",
        "(J)Landroid/hardware/HardwareBuffer;",
        &[(b as jlong).into()],
    );
    match made.and_then(|v| v.l()) {
        Ok(o) => o.into_raw(),
        Err(_) => {
            clear(&mut env);
            // SAFETY: the reference taken above.
            unsafe { release_ref(b) };
            std::ptr::null_mut()
        }
    }
}

// ---- android.hardware.HardwareBuffer natives ----

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let n = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        CLASS,
        &[
            n("nAllocate", "(IIIIJ)J", n_allocate as *mut c_void),
            n("nSupported", "(IIIIJ)Z", n_supported as *mut c_void),
            n("nRelease", "(J)V", n_release as *mut c_void),
            n("nDescribe", "(J[J)V", n_describe as *mut c_void),
            n(
                "nBuffer",
                "(J)Ljava/nio/ByteBuffer;",
                n_buffer as *mut c_void,
            ),
        ],
    )
}

fn java_desc(width: jint, height: jint, format: jint, layers: jint, usage: jlong) -> Desc {
    Desc {
        width: width as u32,
        height: height as u32,
        layers: layers as u32,
        format: format as u32,
        usage: usage as u64,
        ..Desc::default()
    }
}

extern "system" fn n_supported(
    _: JNIEnv,
    _: JClass,
    width: jint,
    height: jint,
    format: jint,
    layers: jint,
    usage: jlong,
) -> jni::sys::jboolean {
    layer_bytes(&java_desc(width, height, format, layers, usage)).is_some() as jni::sys::jboolean
}

/// A new buffer (one reference), 0 when the description can't be allocated.
extern "system" fn n_allocate(
    _: JNIEnv,
    _: JClass,
    width: jint,
    height: jint,
    format: jint,
    layers: jint,
    usage: jlong,
) -> jlong {
    new_buffer(&java_desc(width, height, format, layers, usage)).map_or(0, |b| b as jlong)
}

extern "system" fn n_release(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: the Java object's own reference, given up once.
    unsafe { release(handle as *mut Buffer) };
}

/// out = {width, height, format, layers, usage, id}.
extern "system" fn n_describe(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    out: jni::objects::JLongArray,
) {
    // SAFETY: a live buffer the Java object holds a reference to.
    let b = unsafe { &*(handle as *const Buffer) };
    let d = b.desc;
    let v = [
        d.width.into(),
        d.height.into(),
        d.format.into(),
        d.layers.into(),
        d.usage as i64,
        b.id as i64,
    ];
    let _ = env.set_long_array_region(&out, 0, &v);
}

/// The buffer's bytes (read back from its texture, if any) as a direct `ByteBuffer`, valid
/// while the Java object holds its reference.
extern "system" fn n_buffer(mut env: JNIEnv, _: JClass, handle: jlong) -> jobject {
    // SAFETY: a live buffer the Java object holds a reference to.
    let b = unsafe { &*(handle as *const Buffer) };
    b.begin_cpu(USAGE_CPU_READ_MASK);
    let len = b.data.len() - TAIL;
    // SAFETY: the allocation outlives the ByteBuffer's use (see above).
    match unsafe { env.new_direct_byte_buffer(b.ptr(), len) } {
        Ok(buf) => buf.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[cfg(test)]
mod tests {
    use std::{
        io::Write as _,
        os::{fd::AsRawFd as _, unix::net::UnixStream},
    };

    use super::*;

    fn desc(width: u32, height: u32, format: u32) -> Desc {
        Desc {
            width,
            height,
            layers: 1,
            format,
            usage: 0x300 | 0x33, // GPU sampled + color output, CPU read/write often
            ..Desc::default()
        }
    }

    fn socket_pair() -> (UnixStream, UnixStream) {
        UnixStream::pair().unwrap()
    }

    #[test]
    fn a_sent_buffer_is_the_same_memory() {
        let (tx, rx) = socket_pair();
        let mut b = std::ptr::null_mut();
        // SAFETY: valid pointers and open sockets throughout.
        unsafe {
            assert_eq!(allocate(&desc(3, 2, RGBA_8888), &mut b), OK);
            (*b).ptr().add(5).write(7);
            // In the process that has it, the same object.
            assert_eq!(send_handle(b, tx.as_raw_fd()), OK);
            let mut same = std::ptr::null_mut();
            assert_eq!(recv_handle(rx.as_raw_fd(), &mut same), OK);
            assert_eq!(same, b);
            assert_eq!((*b).refs.load(Ordering::Relaxed), 2);
            release(same);
            // Elsewhere (here: no longer listed), a new one on the same memory.
            assert_eq!(send_handle(b, tx.as_raw_fd()), OK);
            live().remove(&(*b).id);
            let mut other = std::ptr::null_mut();
            assert_eq!(recv_handle(rx.as_raw_fd(), &mut other), OK);
            assert_ne!(other, b);
            assert_eq!(((*other).id, (*other).desc), ((*b).id, (*b).desc));
            let mut px = std::ptr::null_mut();
            assert_eq!(lock(other, 0x30, -1, std::ptr::null(), &mut px), OK);
            px.cast::<u8>().add(6).write(8);
            assert_eq!(unlock(other, std::ptr::null_mut()), OK);
            assert_eq!((*b).writes().load(Ordering::Relaxed), 1, "b hears of it");
            release(b);
            assert_eq!(*(*other).ptr().add(5), 7, "outlives the sender's");
            assert_eq!(*(*other).ptr().add(6), 8);
            let id = (*other).id;
            release(other);
            assert!(!live().contains_key(&id));
        }
    }

    #[test]
    fn only_whole_buffers_are_received() {
        let (tx, rx) = socket_pair();
        let mut got = std::ptr::null_mut();
        // SAFETY: valid pointers and open sockets throughout.
        unsafe {
            assert_eq!(send_handle(std::ptr::null(), tx.as_raw_fd()), BAD_VALUE);
            (&tx).write_all(&[0; HANDLE_BYTES]).unwrap();
            assert_eq!(recv_handle(rx.as_raw_fd(), &mut got), INVALID_OPERATION);
            assert!(got.is_null());
            // A description larger than the memory that comes with it.
            let (fd, _map) = Mapping::create(c"droiduin-test", 16).unwrap();
            let handle = Handle {
                magic: HANDLE_MAGIC,
                id: 1,
                desc: desc(64, 64, RGBA_8888),
            };
            assert!(of_handle(&handle, fd).is_none());
            drop(tx);
            assert_eq!(recv_handle(rx.as_raw_fd(), &mut got), INVALID_OPERATION);
        }
    }

    #[test]
    fn allocates_locks_and_frees() {
        let mut b = std::ptr::null_mut();
        // SAFETY: valid pointers throughout.
        unsafe {
            assert_eq!(allocate(&desc(3, 2, RGBA_8888), &mut b), OK);
            let mut d = Desc::default();
            describe(b, &mut d);
            assert_eq!(
                (d.width, d.height, d.stride, d.format),
                (3, 2, 3, RGBA_8888)
            );
            let (mut px, mut bpp, mut stride) = (std::ptr::null_mut(), 0, 0);
            assert_eq!(
                lock_and_get_info(b, 3, -1, std::ptr::null(), &mut px, &mut bpp, &mut stride),
                OK
            );
            assert_eq!((bpp, stride), (4, 12));
            px.cast::<u8>().add(23).write(7);
            let mut fence = 5;
            assert_eq!(unlock(b, &mut fence), OK);
            assert_eq!(fence, -1);
            acquire(b);
            release(b);
            assert_eq!(
                *(*b).ptr().add(23),
                7,
                "still alive after a balanced acquire"
            );
            release(b);
        }
    }

    /// The client buffer as ANGLE makes and reads it (`src/common/android_util.cpp`).
    #[test]
    fn client_buffer_is_androids_window_buffer() {
        let mut b = std::ptr::null_mut();
        // SAFETY: valid pointers; the reads stay within the `ANativeWindowBuffer`.
        unsafe {
            assert_eq!(allocate(&desc(3, 2, RGBX_8888), &mut b), OK);
            let client = b.cast::<u8>().add(16);
            let int = |at: usize| client.add(at).cast::<u32>().read();
            assert_eq!((int(0), int(4)), (0x5f62_6672, 168), "magic and size");
            assert_eq!([int(56), int(60), int(64), int(68)], [3, 2, 3, RGBX_8888]);
            assert_eq!(client.add(80).cast::<usize>().read(), 1, "layers");
            assert_eq!(client.add(104).cast::<u64>().read(), 0x333, "usage");
            assert_eq!(of_client(client.cast()), b);
            assert_eq!(of_client(b.cast()), b);
            let refs = [40, 48].map(|at| {
                let f = client.add(at);
                f.cast::<unsafe extern "C" fn(*mut c_void)>().read()
            });
            refs[0](client.cast());
            assert_eq!((*b).refs.load(Ordering::Relaxed), 2);
            refs[1](client.cast());
            release(b);
        }
    }

    #[test]
    fn yuv_has_three_planes_and_no_plain_lock() {
        let mut b = std::ptr::null_mut();
        // SAFETY: valid pointers throughout.
        unsafe {
            assert_eq!(allocate(&desc(5, 3, YCBCR_420_888), &mut b), OK);
            let mut px = std::ptr::null_mut();
            assert_eq!(lock(b, 3, -1, std::ptr::null(), &mut px), BAD_VALUE);
            let mut p: Planes = std::mem::zeroed();
            assert_eq!(lock_planes(b, 3, -1, std::ptr::null(), &mut p), OK);
            assert_eq!(p.count, 3);
            let base = (*b).ptr();
            assert_eq!(p.planes[1].data.cast::<u8>().offset_from(base), 15);
            assert_eq!(p.planes[2].data.cast::<u8>().offset_from(base), 15 + 3 * 2);
            assert_eq!(p.planes[1].row_stride, 3);
            release(b);
        }
    }

    #[test]
    fn refuses_what_needs_a_gpu_or_a_bad_shape() {
        let blob = desc(64, 2, BLOB);
        let depth = desc(4, 4, 0x30); // D_16
        let protected = Desc {
            usage: USAGE_PROTECTED_CONTENT,
            ..desc(4, 4, RGBA_8888)
        };
        for d in [blob, depth, protected, desc(0, 4, RGBA_8888)] {
            // SAFETY: a valid description.
            assert_eq!(unsafe { is_supported(&d) }, 0, "{d:?}");
        }
        // SAFETY: as above.
        assert_eq!(unsafe { is_supported(&desc(64, 1, BLOB)) }, 1);
    }
}
