//! Raw pictures into an encoder's input frame: YUV 4:2:0 buffers as apps fill MediaCodec input
//! buffers (I420 or NV12, stride = width), and BGRA rows as input Surfaces hold them (GL swaps,
//! Canvas posts and camera frames, top row first). Destinations are the planes of an `AVFrame`,
//! described by [`Planes`] so one routine serves planar (yuv420p) and semi-planar (nv12)
//! frames.
//!
//! RGB to YUV uses BT.601 limited range, the matrix the decoders' `i420_to_argb` inverts.

/// One plane of a 4:2:0 picture: `step` bytes between samples of a row, `stride` between rows.
#[derive(Clone, Copy)]
pub(crate) struct Plane {
    pub(crate) ptr: *mut u8,
    pub(crate) stride: usize,
    pub(crate) step: usize,
}

/// Y, U and V planes. For NV12, U and V point into the same interleaved plane, one byte apart,
/// each with step 2.
#[derive(Clone, Copy)]
pub(crate) struct Planes {
    pub(crate) y: Plane,
    pub(crate) u: Plane,
    pub(crate) v: Plane,
}

/// The layout of a contiguous 4:2:0 input buffer (Android's planar or semi-planar color formats,
/// stride = width, slice height = height).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Layout {
    I420,
    Nv12,
}

impl Layout {
    /// Bytes of a `w` x `h` picture.
    pub(crate) fn size(self, w: usize, h: usize) -> usize {
        w * h + 2 * (w.div_ceil(2) * h.div_ceil(2))
    }

    /// The planes of a `w` x `h` picture in `buf` (at least [`size`](Self::size) bytes).
    pub(crate) fn planes(self, buf: *mut u8, w: usize, h: usize) -> Planes {
        let cw = w.div_ceil(2);
        let ch = h.div_ceil(2);
        let y = Plane {
            ptr: buf,
            stride: w,
            step: 1,
        };
        // SAFETY (pointer arithmetic only): offsets within a buffer of `size` bytes.
        let chroma = unsafe { buf.add(w * h) };
        match self {
            Layout::I420 => Planes {
                y,
                u: Plane {
                    ptr: chroma,
                    stride: cw,
                    step: 1,
                },
                v: Plane {
                    ptr: unsafe { chroma.add(cw * ch) },
                    stride: cw,
                    step: 1,
                },
            },
            Layout::Nv12 => Planes {
                y,
                u: Plane {
                    ptr: chroma,
                    stride: cw * 2,
                    step: 2,
                },
                v: Plane {
                    ptr: unsafe { chroma.add(1) },
                    stride: cw * 2,
                    step: 2,
                },
            },
        }
    }
}

/// Copies one plane of `w` x `h` samples.
///
/// # Safety
/// Both planes hold `h` rows of `w` samples at their stride and step; they don't overlap.
unsafe fn copy_plane(src: Plane, dst: Plane, w: usize, h: usize) {
    for r in 0..h {
        // SAFETY: per the contract, row `r` of both planes is in bounds.
        unsafe {
            let s = src.ptr.add(r * src.stride);
            let d = dst.ptr.add(r * dst.stride);
            if src.step == 1 && dst.step == 1 {
                std::ptr::copy_nonoverlapping(s, d, w);
            } else {
                for i in 0..w {
                    *d.add(i * dst.step) = *s.add(i * src.step);
                }
            }
        }
    }
}

/// Copies a `w` x `h` 4:2:0 picture between plane sets (I420 to NV12 and back included).
///
/// # Safety
/// Both describe live `w` x `h` pictures that don't overlap.
pub(crate) unsafe fn copy_yuv(src: Planes, dst: Planes, w: usize, h: usize) {
    let (cw, ch) = (w.div_ceil(2), h.div_ceil(2));
    // SAFETY: per the contract.
    unsafe {
        copy_plane(src.y, dst.y, w, h);
        copy_plane(src.u, dst.u, cw, ch);
        copy_plane(src.v, dst.v, cw, ch);
    }
}

/// BT.601 limited-range luma of one pixel.
fn luma(r: i32, g: i32, b: i32) -> u8 {
    (((66 * r + 129 * g + 25 * b + 128) >> 8) + 16) as u8
}

/// BT.601 limited-range chroma of (the sums of) four pixels.
fn chroma(r: i32, g: i32, b: i32) -> (u8, u8) {
    // Sums of four pixels: the extra >> 2 averages them.
    let u = ((-38 * r - 74 * g + 112 * b + 512) >> 10) + 128;
    let v = ((112 * r - 94 * g - 18 * b + 512) >> 10) + 128;
    (u.clamp(0, 255) as u8, v.clamp(0, 255) as u8)
}

/// Converts BGRA rows (`src_w` x `src_h`, `src_stride` bytes per row, top first; alpha ignored)
/// into a `w` x `h` YUV picture: the overlapping area is converted, the rest left as it was.
///
/// # Safety
/// `dst` describes a live `w` x `h` picture; `src` holds `src_h` rows of `src_stride` bytes.
pub(crate) unsafe fn bgra_to_yuv(
    src: &[u8],
    src_w: usize,
    src_h: usize,
    src_stride: usize,
    dst: Planes,
    w: usize,
    h: usize,
) {
    let (w, h) = (w.min(src_w), h.min(src_h));
    if src.len() < src_stride * h.saturating_sub(1) + w * 4 {
        return;
    }
    let px = |x: usize, y: usize| {
        let p = &src[y * src_stride + x * 4..][..4];
        (i32::from(p[2]), i32::from(p[1]), i32::from(p[0]))
    };
    for y in (0..h).step_by(2) {
        let y1 = (y + 1).min(h - 1);
        // SAFETY: rows `y` and `y1` (< h) and chroma row `y / 2` are in bounds per the contract.
        unsafe {
            let row0 = dst.y.ptr.add(y * dst.y.stride);
            let row1 = dst.y.ptr.add(y1 * dst.y.stride);
            let urow = dst.u.ptr.add(y / 2 * dst.u.stride);
            let vrow = dst.v.ptr.add(y / 2 * dst.v.stride);
            for x in (0..w).step_by(2) {
                let x1 = (x + 1).min(w - 1);
                let quad = [px(x, y), px(x1, y), px(x, y1), px(x1, y1)];
                *row0.add(x) = luma(quad[0].0, quad[0].1, quad[0].2);
                *row0.add(x1) = luma(quad[1].0, quad[1].1, quad[1].2);
                *row1.add(x) = luma(quad[2].0, quad[2].1, quad[2].2);
                *row1.add(x1) = luma(quad[3].0, quad[3].1, quad[3].2);
                let sum = quad
                    .iter()
                    .fold((0, 0, 0), |a, p| (a.0 + p.0, a.1 + p.1, a.2 + p.2));
                let (u, v) = chroma(sum.0, sum.1, sum.2);
                *urow.add(x / 2 * dst.u.step) = u;
                *vrow.add(x / 2 * dst.v.step) = v;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn red_bgra_becomes_bt601_yuv() {
        // 4x2 solid red (BGRA), into I420 and NV12.
        let src: Vec<u8> = [0u8, 0, 255, 255].repeat(8);
        for layout in [Layout::I420, Layout::Nv12] {
            let mut out = vec![0u8; layout.size(4, 2)];
            let planes = layout.planes(out.as_mut_ptr(), 4, 2);
            unsafe { bgra_to_yuv(&src, 4, 2, 16, planes, 4, 2) };
            assert_eq!(&out[..8], &[82; 8], "{layout:?}");
            let (u, v) = match layout {
                Layout::I420 => ((out[8], out[9]), (out[10], out[11])),
                Layout::Nv12 => ((out[8], out[10]), (out[9], out[11])),
            };
            assert_eq!((u, v), ((90, 90), (240, 240)), "{layout:?}");
        }
    }

    #[test]
    fn odd_sizes_and_smaller_sources_stay_in_bounds() {
        let src = [255u8; 3 * 3 * 4];
        let mut out = vec![7u8; Layout::I420.size(5, 5)];
        let planes = Layout::I420.planes(out.as_mut_ptr(), 5, 5);
        unsafe { bgra_to_yuv(&src, 3, 3, 12, planes, 5, 5) };
        assert_eq!(out[0], 235);
        assert_eq!(out[4], 7, "outside the source: untouched");
    }

    #[test]
    fn i420_and_nv12_copy_both_ways() {
        let i420: Vec<u8> = (0..Layout::I420.size(4, 2) as u8).collect();
        let mut src = i420.clone();
        let mut nv12 = vec![0u8; Layout::Nv12.size(4, 2)];
        let mut back = vec![0u8; i420.len()];
        unsafe {
            copy_yuv(
                Layout::I420.planes(src.as_mut_ptr(), 4, 2),
                Layout::Nv12.planes(nv12.as_mut_ptr(), 4, 2),
                4,
                2,
            );
            copy_yuv(
                Layout::Nv12.planes(nv12.as_mut_ptr(), 4, 2),
                Layout::I420.planes(back.as_mut_ptr(), 4, 2),
                4,
                2,
            );
        }
        assert_eq!(&nv12[8..], &[8, 10, 9, 11]);
        assert_eq!(back, i420);
    }
}
