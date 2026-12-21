//! An `AHardwareBuffer` as the memory a layer shows ([`layers::Memory`]): the dmabuf behind
//! its texture where the GPU draws into it and the compositor takes it (no copy), else its
//! pixels in a memfd.
//!
//! Spec reference: NDK `android/hardware_buffer.h` @ android-15.0.0_r36,
//! EGL_MESA_image_dma_buf_export.

use std::{
    collections::VecDeque,
    ffi::{c_int, c_void},
    os::fd::{FromRawFd, OwnedFd},
    ptr,
    sync::Once,
};

use skia_safe::{AlphaType, ColorType, ImageInfo, Pixmap};

use super::super::{
    egl,
    hardware_buffer::{
        self, R_8, RGB_565, RGB_888, RGBA_8888, RGBA_1010102, RGBA_FP16, RGBX_8888, YCBCR_420_888,
    },
    platform,
};
use crate::{
    display::{
        dmabuf::{ABGR8888, PLANES},
        layers,
        remote::{MAX_SIDE, Mapping},
    },
    ffmpeg::to_bgra,
};

const USAGE_CPU_READ_OFTEN: u64 = 3;
const USAGE_GPU_COLOR_OUTPUT: u64 = 1 << 9;
/// Exports a control keeps: more buffers than any swapchain has.
const EXPORTS: usize = 8;

/// `AHardwareBuffer_Desc`.
#[repr(C)]
#[derive(Default)]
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
#[derive(Clone, Copy)]
struct Plane {
    data: *const u8,
    pixel_stride: u32,
    row_stride: u32,
}

/// `AHardwareBuffer_Planes`.
#[repr(C)]
struct Planes {
    count: u32,
    planes: [Plane; 4],
}

/// The NDK function `name` of [`hardware_buffer`], as type `F`.
fn ndk<F: Copy>(name: &str) -> F {
    let f = hardware_buffer::lookup(name.as_bytes()).expect("an AHardwareBuffer function");
    // SAFETY: `F` is the C signature of `name` (see the callers).
    unsafe { std::mem::transmute_copy::<usize, F>(&f) }
}

/// A reference to an `AHardwareBuffer`.
pub(super) struct Held(*mut c_void);

// SAFETY: the reference count is atomic and the memory plain; any thread may use a buffer.
unsafe impl Send for Held {}

impl Held {
    /// # Safety
    /// `b` is a live `AHardwareBuffer*`.
    pub(super) unsafe fn new(b: *mut c_void) -> Held {
        // SAFETY: per the contract.
        unsafe { ndk::<unsafe extern "C" fn(*mut c_void)>("AHardwareBuffer_acquire")(b) };
        Held(b)
    }

    pub(super) fn raw(&self) -> *mut c_void {
        self.0
    }

    fn desc(&self) -> Desc {
        let mut d = Desc::default();
        // SAFETY: a live buffer; `Desc` is the struct the function fills.
        unsafe {
            ndk::<unsafe extern "C" fn(*const c_void, *mut Desc)>("AHardwareBuffer_describe")(
                self.0, &mut d,
            )
        };
        d
    }

    fn id(&self) -> u64 {
        let mut id = 0;
        // SAFETY: a live buffer and a writable integer.
        unsafe {
            ndk::<unsafe extern "C" fn(*const c_void, *mut u64) -> c_int>("AHardwareBuffer_getId")(
                self.0, &mut id,
            )
        };
        id
    }

    fn unlock(&self) {
        // SAFETY: a live buffer locked by the caller; no fence is asked for.
        unsafe {
            ndk::<unsafe extern "C" fn(*mut c_void, *mut i32) -> c_int>("AHardwareBuffer_unlock")(
                self.0,
                ptr::null_mut(),
            )
        };
    }
}

impl Drop for Held {
    fn drop(&mut self) {
        // SAFETY: the reference taken in `new`.
        unsafe { ndk::<unsafe extern "C" fn(*mut c_void)>("AHardwareBuffer_release")(self.0) };
    }
}

/// A buffer's dmabuf.
struct Export {
    id: u64,
    size: (i32, i32),
    modifier: u64,
    planes: Vec<(OwnedFd, u32, u32)>,
}

/// The buffers of one control that were exported, and what its compositor takes.
#[derive(Default)]
pub(super) struct Exports {
    kept: VecDeque<Export>,
    /// The compositor's answers, by modifier.
    takes: Vec<(u64, bool)>,
    /// Dmabufs can't be used here.
    off: bool,
}

impl Exports {
    /// `buffer`'s content for a layer; `takes` asks the compositor about a modifier (for
    /// `ABGR8888`). `None` (logged) if it has no picture. Its producer is done with it.
    pub(super) fn content(
        &mut self,
        buffer: &Held,
        takes: impl FnOnce(u64) -> bool,
    ) -> Option<layers::Buffer> {
        let d = buffer.desc();
        if !(1..=MAX_SIDE as u32).contains(&d.width) || !(1..=MAX_SIDE as u32).contains(&d.height) {
            eprintln!(
                "W/droiduin: a {}x{} buffer can't be shown",
                d.width, d.height
            );
            return None;
        }
        let size = (d.width as i32, d.height as i32);
        let shared =
            matches!(d.format, RGBA_8888 | RGBX_8888) && d.usage & USAGE_GPU_COLOR_OUTPUT != 0;
        let dmabuf = if shared && !self.off {
            self.dmabuf(buffer, size, takes)
        } else {
            None
        };
        if shared {
            let how = if dmabuf.is_some() {
                "dmabufs (no copy)"
            } else {
                "pixels (no dmabufs here)"
            };
            static LOGGED: Once = Once::new();
            LOGGED.call_once(|| eprintln!("I/droiduin: layer buffers go as {how}"));
        }
        let memory = match dmabuf {
            Some(memory) => memory,
            None => layers::Memory::Shared(pixels(buffer, &d)?),
        };
        Some(layers::Buffer {
            size,
            opaque: !matches!(d.format, RGBA_8888 | RGBA_FP16 | RGBA_1010102),
            memory,
        })
    }

    fn dmabuf(
        &mut self,
        buffer: &Held,
        size: (i32, i32),
        takes: impl FnOnce(u64) -> bool,
    ) -> Option<layers::Memory> {
        let id = buffer.id();
        if !self.kept.iter().any(|e| e.id == id) {
            // Buffers of another size are a former swapchain's.
            self.kept.retain(|e| e.size == size);
            self.kept.truncate(EXPORTS - 1);
            match export(buffer, id, size) {
                Some(e) => self.kept.push_front(e),
                None => {
                    self.off = true;
                    return None;
                }
            }
        }
        let e = self.kept.iter().find(|e| e.id == id)?;
        let taken = match self.takes.iter().find(|(m, _)| *m == e.modifier) {
            Some(&(_, taken)) => taken,
            None => {
                let taken = takes(e.modifier);
                self.takes.push((e.modifier, taken));
                taken
            }
        };
        if !taken {
            self.kept.clear();
            self.off = true;
            return None;
        }
        let planes = e
            .planes
            .iter()
            .map(|(fd, offset, stride)| Some((fd.try_clone().ok()?, *offset, *stride)))
            .collect::<Option<_>>()?;
        Some(layers::Memory::Dmabuf {
            modifier: e.modifier,
            planes,
        })
    }
}

/// Exports the texture of `buffer`; `None` where the driver can't.
fn export(buffer: &Held, id: u64, size: (i32, i32)) -> Option<Export> {
    type Query = unsafe extern "C" fn(usize, usize, *mut i32, *mut i32, *mut u64) -> u32;
    type Fds = unsafe extern "C" fn(usize, usize, *mut i32, *mut i32, *mut i32) -> u32;
    type Destroy = unsafe extern "C" fn(usize, usize) -> u32;
    let query: Query = egl::host(c"eglExportDMABUFImageQueryMESA")?;
    let fds: Fds = egl::host(c"eglExportDMABUFImageMESA")?;
    let destroy: Destroy = egl::host(c"eglDestroyImageKHR")?;
    let dpy = (platform()?.egl_default_display)();
    // SAFETY: a live buffer.
    let image = unsafe { hardware_buffer::create_image(dpy, buffer.raw()) };
    if image == 0 {
        return None;
    }
    let (mut fourcc, mut count, mut modifier) = (0, 0, 0);
    let mut raw = [-1; PLANES];
    let (mut strides, mut offsets) = ([0; PLANES], [0; PLANES]);
    // SAFETY: a live image of `dpy`; every out parameter has room for the planes counted.
    let exported = unsafe {
        let ok = query(dpy, image, &mut fourcc, &mut count, &mut modifier) != 0
            && fourcc as u32 == ABGR8888
            && (1..=PLANES as i32).contains(&count)
            && fds(
                dpy,
                image,
                raw.as_mut_ptr(),
                strides.as_mut_ptr(),
                offsets.as_mut_ptr(),
            ) != 0;
        destroy(dpy, image);
        ok
    };
    hardware_buffer::image_destroyed(image);
    let mut planes: Vec<(OwnedFd, u32, u32)> = Vec::new();
    for i in 0..count.clamp(0, PLANES as i32) as usize {
        let fd = if raw[i] >= 0 {
            // SAFETY: a new descriptor the export gave us.
            unsafe { OwnedFd::from_raw_fd(raw[i]) }
        } else {
            // Planes of one memory may come with one descriptor.
            planes.first()?.0.try_clone().ok()?
        };
        planes.push((fd, offsets[i] as u32, strides[i] as u32));
    }
    exported.then_some(Export {
        id,
        size,
        modifier,
        planes,
    })
}

/// `buffer`'s first layer as BGRA rows in a sealed memfd.
fn pixels(buffer: &Held, d: &Desc) -> Option<OwnedFd> {
    let (w, h) = (d.width as usize, d.height as usize);
    let made = Mapping::create(c"droiduin-layer", w * h * 4);
    let (fd, mut map) = made
        .inspect_err(|e| eprintln!("E/droiduin: layer buffer: {e}"))
        .ok()?;
    let dst = map.bytes_mut();
    if d.format == YCBCR_420_888 {
        return yuv(buffer, (w, h), dst).then_some(fd);
    }
    let bytes = match d.format {
        RGBA_8888 | RGBX_8888 | RGBA_1010102 => 4,
        RGB_888 => 3,
        RGB_565 => 2,
        RGBA_FP16 => 8,
        R_8 => 1,
        f => {
            eprintln!("W/droiduin: a buffer of format {f:#x} can't be shown");
            return None;
        }
    };
    type Lock =
        unsafe extern "C" fn(*mut c_void, u64, i32, *const c_void, *mut *mut c_void) -> c_int;
    let row = d.stride as usize * bytes;
    let mut data = ptr::null_mut();
    // SAFETY: a live buffer; no fence and no rect; the memory holds `h` rows until `unlock`.
    let src = unsafe {
        let lock: Lock = ndk("AHardwareBuffer_lock");
        if lock(buffer.0, USAGE_CPU_READ_OFTEN, -1, ptr::null(), &mut data) != 0 {
            return None;
        }
        std::slice::from_raw_parts_mut(data.cast::<u8>(), row * h)
    };
    let done = if d.format == RGB_888 {
        for (from, to) in src.chunks_exact(row).zip(dst.chunks_exact_mut(w * 4)) {
            for (s, t) in from
                .as_chunks::<3>()
                .0
                .iter()
                .zip(to.as_chunks_mut::<4>().0)
            {
                *t = [s[2], s[1], s[0], 0xff];
            }
        }
        true
    } else {
        let (color, alpha) = match d.format {
            RGBX_8888 => (ColorType::RGB888x, AlphaType::Opaque),
            RGBA_1010102 => (ColorType::RGBA1010102, AlphaType::Premul),
            RGB_565 => (ColorType::RGB565, AlphaType::Opaque),
            RGBA_FP16 => (ColorType::RGBAF16, AlphaType::Premul),
            R_8 => (ColorType::R8UNorm, AlphaType::Opaque),
            _ => (ColorType::RGBA8888, AlphaType::Premul),
        };
        let size = (d.width as i32, d.height as i32);
        let from = ImageInfo::new(size, color, alpha, None);
        let to = ImageInfo::new(size, ColorType::BGRA8888, AlphaType::Premul, None);
        Pixmap::new(&from, src, row).is_some_and(|p| p.read_pixels(&to, dst, w * 4, (0, 0)))
    };
    buffer.unlock();
    done.then_some(fd)
}

/// A `YCBCR_420_888` buffer (three planes, chroma one byte apart) as BGRA rows in `dst`.
fn yuv(buffer: &Held, (w, h): (usize, usize), dst: &mut [u8]) -> bool {
    type LockPlanes =
        unsafe extern "C" fn(*mut c_void, u64, i32, *const c_void, *mut Planes) -> c_int;
    let none = Plane {
        data: ptr::null(),
        pixel_stride: 0,
        row_stride: 0,
    };
    let mut p = Planes {
        count: 0,
        planes: [none; 4],
    };
    // SAFETY: a live buffer; `Planes` is the struct the function fills.
    let locked = unsafe {
        let lock: LockPlanes = ndk("AHardwareBuffer_lockPlanes");
        lock(buffer.0, USAGE_CPU_READ_OFTEN, -1, ptr::null(), &mut p)
    };
    if locked != 0 {
        return false;
    }
    let [y, u, v, _] = p.planes;
    let (stride, c_stride) = (y.row_stride as usize, u.row_stride as usize);
    // The converter reads planes in YV12's order.
    let mut yv12 = Vec::with_capacity(stride * h + 2 * c_stride * h.div_ceil(2));
    for (plane, len) in [
        (y, stride * h),
        (v, c_stride * h.div_ceil(2)),
        (u, c_stride * h.div_ceil(2)),
    ] {
        // SAFETY: the locked plane's rows, valid until `unlock`.
        yv12.extend_from_slice(unsafe { std::slice::from_raw_parts(plane.data, len) });
    }
    buffer.unlock();
    to_bgra::yv12_to_bgra(&yv12, (w, h), (stride, c_stride), dst);
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    fn filled(format: u32, usage: u64, pixel: &[u8]) -> Held {
        let d = Desc {
            width: 3,
            height: 2,
            layers: 1,
            format,
            usage: usage | 0x33,
            ..Desc::default()
        };
        let mut b = ptr::null_mut();
        let mut data = ptr::null_mut();
        // SAFETY: a new buffer, written within its rows; `Held` takes a reference of its own.
        unsafe {
            type Allocate = unsafe extern "C" fn(*const Desc, *mut *mut c_void) -> c_int;
            type Lock = unsafe extern "C" fn(
                *mut c_void,
                u64,
                i32,
                *const c_void,
                *mut *mut c_void,
            ) -> c_int;
            assert_eq!(ndk::<Allocate>("AHardwareBuffer_allocate")(&d, &mut b), 0);
            let held = Held::new(b);
            ndk::<unsafe extern "C" fn(*mut c_void)>("AHardwareBuffer_release")(b);
            assert_eq!(
                ndk::<Lock>("AHardwareBuffer_lock")(b, 0x30, -1, ptr::null(), &mut data),
                0
            );
            let row = held.desc().stride as usize * pixel.len();
            for y in 0..2 {
                for x in 0..3 {
                    let at = data.cast::<u8>().add(y * row + x * pixel.len());
                    ptr::copy_nonoverlapping(pixel.as_ptr(), at, pixel.len());
                }
            }
            held.unlock();
            held
        }
    }

    #[test]
    fn formats_become_premultiplied_bgra() {
        for (format, pixel, want, opaque) in [
            (RGBA_8888, &[10, 20, 30, 128][..], [30, 20, 10, 128], false),
            (RGBX_8888, &[10, 20, 30, 0], [30, 20, 10, 255], true),
            (RGB_888, &[10, 20, 30], [30, 20, 10, 255], true),
            (RGB_565, &[0x00, 0xf8], [0, 0, 255, 255], true),
        ] {
            let b = filled(format, 0, pixel);
            let shown = Exports::default()
                .content(&b, |_| panic!("no dmabuf for the CPU's buffers"))
                .unwrap();
            assert_eq!((shown.size, shown.opaque), ((3, 2), opaque), "{format}");
            let layers::Memory::Shared(fd) = shown.memory else {
                panic!("{format}: not shared")
            };
            let map = Mapping::of(std::os::fd::AsFd::as_fd(&fd), 24).unwrap();
            assert_eq!(map.bytes(), want.repeat(6), "{format}");
        }
    }
}
