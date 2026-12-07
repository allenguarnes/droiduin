//! Hardware frames for their consumers: downloaded to system memory for whoever reads pixels
//! ([`download`]), or described as the dmabufs a compositor can show without a copy
//! ([`map`], [`Dmabuf`]).
//!
//! FFmpeg maps a hardware frame to a `drm_prime` frame whose `data[0]` is an
//! `AVDRMFrameDescriptor` (libavutil `hwcontext_drm.h`). A driver describes NV12 as one layer
//! of two planes, or as one layer per plane (`R8` then `GR88`; nvidia-vaapi-driver writes
//! the chroma layer as `RG88`), which is the same picture: [`Dmabuf::read`] gives each as one
//! two-plane format. The mapped frame owns the file descriptors and a reference to the
//! hardware frame; the descriptors may be sent on and the mapped frame released, since a
//! dmabuf keeps its memory alive on its own.
//!
//! Not every hardware frame is such a picture: FFmpeg's Vulkan frames are images of the
//! driver's own tiling, exported with no modifier and no plane layout, which nothing can
//! import ([`Dmabuf::read`] gives `None`), and NVDEC's (CUDA) are not exported at all.

use std::{ffi::c_int, os::fd::RawFd};

use super::super::{
    api::{Api, Ptr},
    layout::{self, drm, frame},
    to_bgra::{Matrix, i420_to_bgra},
};

const fn fourcc(code: &[u8; 4]) -> u32 {
    u32::from_le_bytes(*code)
}

/// DRM formats (`drm_fourcc.h`): 4:2:0 with interleaved chroma, 8-bit and 10-bit in 16.
pub(crate) const NV12: u32 = fourcc(b"NV12");
pub(crate) const P010: u32 = fourcc(b"P010");
pub(crate) const R8: u32 = fourcc(b"R8  ");
const GR88: u32 = fourcc(b"GR88");
const RG88: u32 = fourcc(b"RG88");
pub(crate) const R16: u32 = fourcc(b"R16 ");
const GR1616: u32 = fourcc(b"GR32");
const RG1616: u32 = fourcc(b"RG32");
/// `DRM_FORMAT_MOD_INVALID`: the layout is the driver's secret.
const MOD_INVALID: u64 = 0x00ff_ffff_ffff_ffff;

/// `AV_HWFRAME_MAP_READ`.
const MAP_READ: c_int = 1;

/// One plane of a [`Dmabuf`]: where its rows are in which dmabuf.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Plane {
    pub(crate) fd: RawFd,
    pub(crate) offset: u32,
    pub(crate) pitch: u32,
}

/// A picture in dmabufs: a DRM format and modifier, and its planes in order. The file
/// descriptors belong to the mapped frame it was read from.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Dmabuf {
    pub(crate) format: u32,
    pub(crate) modifier: u64,
    /// The DRM format of the chroma plane taken as a picture of its own, as the driver names
    /// it: `GR88` (`GR32` for 16-bit samples), or with a layer per plane what that layer
    /// says, which is `RG88` for the same bytes with nvidia-vaapi-driver. A GPU API that
    /// imports the planes one by one is given this name.
    pub(crate) chroma: u32,
    planes: [Plane; 2],
}

impl Dmabuf {
    pub(crate) fn planes(&self) -> &[Plane] {
        &self.planes
    }

    /// The two-plane 4:2:0 picture `desc` (an `AVDRMFrameDescriptor`) describes; `None` for
    /// anything else (other formats, planes with different modifiers or none, no row pitch,
    /// offsets past 4 GiB).
    ///
    /// # Safety
    /// `desc` points to a live descriptor.
    pub(crate) unsafe fn read(desc: Ptr) -> Option<Dmabuf> {
        // SAFETY: per the contract; counts are checked against the arrays' four entries.
        unsafe {
            let objects: c_int = layout::get(desc, drm::NB_OBJECTS);
            let layers: c_int = layout::get(desc, drm::NB_LAYERS);
            if !(1..=4).contains(&objects) || !(1..=4).contains(&layers) {
                return None;
            }
            let layer = |i: usize| desc.byte_add(drm::LAYERS + i * drm::LAYER_SIZE);
            let format = |i| layout::get::<u32>(layer(i), drm::LAYER_FORMAT);
            let count = |i| layout::get::<c_int>(layer(i), drm::LAYER_NB_PLANES);
            // (layer, plane in it) of the luma and the chroma plane.
            let (fourcc, chroma, at) = match (layers, format(0)) {
                (1, NV12) if count(0) == 2 => (NV12, GR88, [(0, 0), (0, 1)]),
                (1, P010) if count(0) == 2 => (P010, GR1616, [(0, 0), (0, 1)]),
                (2, R8) if matches!(format(1), GR88 | RG88) && count(0) == 1 && count(1) == 1 => {
                    (NV12, format(1), [(0, 0), (1, 0)])
                }
                (2, R16)
                    if matches!(format(1), GR1616 | RG1616) && count(0) == 1 && count(1) == 1 =>
                {
                    (P010, format(1), [(0, 0), (1, 0)])
                }
                _ => return None,
            };
            let mut modifier = None;
            let mut planes = [Plane {
                fd: -1,
                offset: 0,
                pitch: 0,
            }; 2];
            for (plane, (l, p)) in planes.iter_mut().zip(at) {
                let d = layer(l).byte_add(drm::LAYER_PLANES + p * drm::PLANE_SIZE);
                let object: c_int = layout::get(d, drm::PLANE_OBJECT);
                if !(0..objects).contains(&object) {
                    return None;
                }
                let o = desc.byte_add(drm::OBJECTS + object as usize * drm::OBJECT_SIZE);
                let m: u64 = layout::get(o, drm::OBJECT_MODIFIER);
                if m == MOD_INVALID || *modifier.get_or_insert(m) != m {
                    return None;
                }
                *plane = Plane {
                    fd: layout::get(o, drm::OBJECT_FD),
                    offset: u32::try_from(layout::get::<isize>(d, drm::PLANE_OFFSET)).ok()?,
                    pitch: u32::try_from(layout::get::<isize>(d, drm::PLANE_PITCH)).ok()?,
                };
                if plane.fd < 0 || plane.pitch == 0 {
                    return None;
                }
            }
            Some(Dmabuf {
                format: fourcc,
                modifier: modifier?,
                chroma,
                planes,
            })
        }
    }
}

/// Maps hardware frame `src` into `mapped` (an empty frame of ours) as dmabufs, waiting for
/// the picture to be decoded; `None` when the driver exports no such frame or in a layout we
/// don't present. `mapped` holds the descriptors until it is unreferenced.
///
/// # Safety
/// `src` is a live hardware frame and `mapped` a frame we own.
pub(crate) unsafe fn map(api: &Api, src: Ptr, mapped: Ptr) -> Option<Dmabuf> {
    // SAFETY: per the contract; a mapped `drm_prime` frame's `data[0]` is its descriptor.
    unsafe {
        (api.av_frame_unref)(mapped);
        layout::set(mapped, frame::FORMAT, api.ids.drm_prime);
        if (api.av_hwframe_map)(mapped, src, MAP_READ) < 0 {
            (api.av_frame_unref)(mapped);
            return None;
        }
        let desc: Ptr = layout::get(mapped, frame::DATA);
        let picture = if desc.is_null() {
            None
        } else {
            Dmabuf::read(desc)
        };
        if picture.is_none() {
            (api.av_frame_unref)(mapped);
        }
        picture
    }
}

/// Copies hardware frame `src` into `sw` (a frame of ours) in system memory, in the pool's own
/// layout (NV12, or P010 for 10-bit); FFmpeg's error on failure. `sw` keeps its buffer between
/// frames of one size, so a stream of them allocates once.
///
/// # Safety
/// `src` is a live hardware frame and `sw` a frame we own, empty or from an earlier call.
pub(crate) unsafe fn download(api: &Api, src: Ptr, sw: Ptr) -> c_int {
    // SAFETY: per the contract; an empty destination gets the pool's first format and a new
    // buffer, a filled one is written in place.
    unsafe {
        let size = |f: Ptr| -> (c_int, c_int) {
            (layout::get(f, frame::WIDTH), layout::get(f, frame::HEIGHT))
        };
        let filled = !layout::get::<*const u8>(sw, frame::DATA).is_null();
        if filled && size(sw) == size(src) && (api.av_hwframe_transfer_data)(sw, src, 0) >= 0 {
            return 0;
        }
        (api.av_frame_unref)(sw);
        (api.av_hwframe_transfer_data)(sw, src, 0)
    }
}

/// Reads hardware frame `src` into `dst` as BGRA rows of its size, converted with MediaFormat
/// `standard` and `range`: for a consumer that reads the pixels of a picture that otherwise
/// stays on the GPU. Allocates its copies; false if the frame could not be read.
///
/// # Safety
/// `src` is a live hardware frame (NV12 or P010 in system memory once downloaded).
pub(crate) unsafe fn read_bgra(src: Ptr, standard: i32, range: i32, dst: &mut [u8]) -> bool {
    let Some(api) = super::super::api::api() else {
        return false;
    };
    // SAFETY: per the contract; `sw` is ours and freed below, and its planes are read within
    // their rows (`linesize`) and the frame's size.
    unsafe {
        let mut sw = (api.av_frame_alloc)();
        if sw.is_null() {
            return false;
        }
        let read = download(api, src, sw) >= 0 && {
            let (w, h): (c_int, c_int) = (
                layout::get(sw, frame::WIDTH),
                layout::get(sw, frame::HEIGHT),
            );
            let (w, h) = (w.max(0) as usize, h.max(0) as usize);
            let fmt: c_int = layout::get(sw, frame::FORMAT);
            let data: [*const u8; 2] = layout::get(sw, frame::DATA);
            let line: [c_int; 2] = layout::get(sw, frame::LINESIZE);
            // Bytes per sample, and which of them is the 8 bits kept.
            let wide = fmt == api.ids.p010le;
            let (step, at) = if wide { (2, 1) } else { (1, 0) };
            let (cw, ch) = (w.div_ceil(2), h.div_ceil(2));
            let known = wide || fmt == api.ids.nv12;
            known && w > 0 && h > 0 && dst.len() >= w * h * 4 && {
                let mut i420 = vec![0u8; w * h + 2 * cw * ch];
                let (y, uv) = i420.split_at_mut(w * h);
                let (u, v) = uv.split_at_mut(cw * ch);
                let row = |p: usize, r: usize, len: usize| {
                    std::slice::from_raw_parts(data[p].offset(r as isize * line[p] as isize), len)
                };
                for r in 0..h {
                    let src = row(0, r, w * step);
                    for (d, s) in y[r * w..][..w].iter_mut().zip(src.chunks_exact(step)) {
                        *d = s[at];
                    }
                }
                for r in 0..ch {
                    let src = row(1, r, cw * 2 * step);
                    for (i, s) in src.chunks_exact(2 * step).enumerate() {
                        u[r * cw + i] = s[at];
                        v[r * cw + i] = s[step + at];
                    }
                }
                let m = Matrix::for_color(standard, range);
                i420_to_bgra(m, &i420, (w, h), &mut dst[..w * h * 4], (w, h));
                true
            }
        };
        (api.av_frame_free)(&mut sw);
        read
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A zeroed descriptor to fill in.
    fn descriptor() -> Vec<u64> {
        vec![0u64; (drm::LAYERS + 4 * drm::LAYER_SIZE).div_ceil(8)]
    }

    fn put<T>(d: &mut [u64], at: usize, v: T) {
        // SAFETY: `at` is inside the buffer in every call below.
        unsafe { layout::set(d.as_mut_ptr().cast(), at, v) };
    }

    fn object(d: &mut [u64], i: usize, fd: c_int, modifier: u64) {
        let at = drm::OBJECTS + i * drm::OBJECT_SIZE;
        put(d, at + drm::OBJECT_FD, fd);
        put(d, at + drm::OBJECT_MODIFIER, modifier);
    }

    fn layer(d: &mut [u64], i: usize, format: u32, planes: &[(c_int, isize, isize)]) {
        let at = drm::LAYERS + i * drm::LAYER_SIZE;
        put(d, at + drm::LAYER_FORMAT, format);
        put(d, at + drm::LAYER_NB_PLANES, planes.len() as c_int);
        for (p, (object, offset, pitch)) in planes.iter().enumerate() {
            let at = at + drm::LAYER_PLANES + p * drm::PLANE_SIZE;
            put(d, at + drm::PLANE_OBJECT, *object);
            put(d, at + drm::PLANE_OFFSET, *offset);
            put(d, at + drm::PLANE_PITCH, *pitch);
        }
    }

    fn read(d: &mut [u64]) -> Option<Dmabuf> {
        // SAFETY: a whole descriptor.
        unsafe { Dmabuf::read(d.as_mut_ptr().cast()) }
    }

    #[test]
    fn one_layer_of_two_planes_is_read_as_it_is() {
        // VA-API: NV12 in one dmabuf.
        let mut d = descriptor();
        put(&mut d, drm::NB_OBJECTS, 1 as c_int);
        put(&mut d, drm::NB_LAYERS, 1 as c_int);
        object(&mut d, 0, 7, 0x0100_0000_0000_0002);
        layer(&mut d, 0, NV12, &[(0, 0, 1920), (0, 1920 * 1088, 1920)]);
        let p = read(&mut d).unwrap();
        assert_eq!((p.format, p.modifier), (NV12, 0x0100_0000_0000_0002));
        assert_eq!(p.chroma, GR88);
        assert_eq!(
            p.planes(),
            [
                Plane {
                    fd: 7,
                    offset: 0,
                    pitch: 1920
                },
                Plane {
                    fd: 7,
                    offset: 1920 * 1088,
                    pitch: 1920
                }
            ]
        );
    }

    #[test]
    fn a_layer_per_plane_is_the_same_picture() {
        // R8 and GR88 (or RG88) layers, a dmabuf each; 16-bit ones are P010.
        for (luma, chroma, want) in [
            (R8, GR88, NV12),
            (R8, RG88, NV12),
            (R16, GR1616, P010),
            (R16, RG1616, P010),
        ] {
            let mut d = descriptor();
            put(&mut d, drm::NB_OBJECTS, 2 as c_int);
            put(&mut d, drm::NB_LAYERS, 2 as c_int);
            object(&mut d, 0, 5, 9);
            object(&mut d, 1, 6, 9);
            layer(&mut d, 0, luma, &[(0, 0, 2048)]);
            layer(&mut d, 1, chroma, &[(1, 64, 2048)]);
            let p = read(&mut d).unwrap();
            assert_eq!((p.format, p.chroma), (want, chroma));
            assert_eq!(
                (p.planes()[0].fd, p.planes()[1].fd, p.planes()[1].offset),
                (5, 6, 64)
            );
        }
    }

    #[test]
    fn layouts_we_do_not_present_are_refused() {
        let mut d = descriptor();
        assert_eq!(read(&mut d), None, "empty");
        put(&mut d, drm::NB_OBJECTS, 2 as c_int);
        put(&mut d, drm::NB_LAYERS, 2 as c_int);
        object(&mut d, 0, 5, 1);
        object(&mut d, 1, 6, 2);
        layer(&mut d, 0, R8, &[(0, 0, 64)]);
        layer(&mut d, 1, GR88, &[(1, 0, 64)]);
        assert_eq!(read(&mut d), None, "planes with different modifiers");
        object(&mut d, 1, 6, 1);
        assert!(read(&mut d).is_some());
        layer(&mut d, 1, GR88, &[(3, 0, 64)]);
        assert_eq!(read(&mut d), None, "a plane in no object");
        layer(&mut d, 1, fourcc(b"AR24"), &[(1, 0, 64)]);
        assert_eq!(read(&mut d), None, "another format");
        layer(&mut d, 1, GR88, &[(1, 0, 0)]);
        assert_eq!(read(&mut d), None, "no pitch");
    }

    #[test]
    fn a_picture_with_no_modifier_or_pitch_is_not_one() {
        // FFmpeg's Vulkan frames on this kind of driver: the image's memory, no layout.
        let mut d = descriptor();
        put(&mut d, drm::NB_OBJECTS, 1 as c_int);
        put(&mut d, drm::NB_LAYERS, 2 as c_int);
        object(&mut d, 0, 5, MOD_INVALID);
        layer(&mut d, 0, R8, &[(0, 0, 0)]);
        layer(&mut d, 1, GR88, &[(0, 0, 0)]);
        assert_eq!(read(&mut d), None);
        object(&mut d, 0, 5, 9);
        assert_eq!(read(&mut d), None);
        layer(&mut d, 0, R8, &[(0, 0, 2048)]);
        layer(&mut d, 1, GR88, &[(0, 2048 * 1088, 2048)]);
        assert!(read(&mut d).is_some());
        object(&mut d, 0, 5, MOD_INVALID);
        assert_eq!(read(&mut d), None);
    }
}
