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

/// BT.601 limited-range luma of one BGRA pixel at `p`.
///
/// # Safety
/// `p` points at 3 readable bytes.
#[inline(always)]
unsafe fn luma(p: *const u8) -> u8 {
    // SAFETY: per the contract.
    let (b, g, r) = unsafe { (*p as i32, *p.add(1) as i32, *p.add(2) as i32) };
    // ((66r + 129g + 25b + 128) >> 8) + 16, with the + 16 folded in.
    ((66 * r + 129 * g + 25 * b + 4224) >> 8) as u8
}

/// Converts BGRA rows (`src_w` x `src_h`, `src_stride` bytes per row, top first; alpha ignored)
/// into a `w` x `h` YUV picture: the overlapping area is converted, the rest left as it was.
/// Chroma averages each 2x2 block (the last row or column repeats on odd sizes).
///
/// Encoder input Surfaces run this once per frame on the producing thread, so it walks raw
/// pointers: no per-pixel closures or bounds checks, which keeps unoptimized (test) builds at
/// a few ms per 720p frame instead of tens.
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
    if w == 0 || h == 0 || src.len() < src_stride * (h - 1) + w * 4 {
        return;
    }
    let base = src.as_ptr();
    let mut y = 0;
    while y < h {
        let y1 = if y + 1 < h { y + 1 } else { y };
        // SAFETY: rows `y` and `y1` (< h) of `src` (length checked) and of `dst`, and chroma
        // row `y / 2`, are in bounds per the contract; so are columns `x` and `x1` (< w).
        unsafe {
            let s0 = base.add(y * src_stride);
            let s1 = base.add(y1 * src_stride);
            let l0 = dst.y.ptr.add(y * dst.y.stride);
            let l1 = dst.y.ptr.add(y1 * dst.y.stride);
            let u = dst.u.ptr.add(y / 2 * dst.u.stride);
            let v = dst.v.ptr.add(y / 2 * dst.v.stride);
            let mut x = 0;
            while x < w {
                let x1 = if x + 1 < w { x + 1 } else { x };
                let (a, b) = (s0.add(x * 4), s0.add(x1 * 4));
                let (c, d) = (s1.add(x * 4), s1.add(x1 * 4));
                *l1.add(x) = luma(c);
                *l1.add(x1) = luma(d);
                *l0.add(x) = luma(a);
                *l0.add(x1) = luma(b);
                let bs = *a as i32 + *b as i32 + *c as i32 + *d as i32;
                let gs = *a.add(1) as i32 + *b.add(1) as i32 + *c.add(1) as i32 + *d.add(1) as i32;
                let rs = *a.add(2) as i32 + *b.add(2) as i32 + *c.add(2) as i32 + *d.add(2) as i32;
                // Sums of four pixels: the extra >> 2 averages them. The results stay within
                // 16..=240, so no clamping.
                *u.add(x / 2 * dst.u.step) =
                    (((-38 * rs - 74 * gs + 112 * bs + 512) >> 10) + 128) as u8;
                *v.add(x / 2 * dst.v.step) =
                    (((112 * rs - 94 * gs - 18 * bs + 512) >> 10) + 128) as u8;
                x += 2;
            }
        }
        y += 2;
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
    fn bgra_matches_the_bt601_formulas_on_odd_sizes() {
        let (w, h) = (5, 3);
        let src: Vec<u8> = (0..w * h * 4).map(|i| (i * 37 % 251) as u8).collect();
        let mut out = vec![0u8; Layout::I420.size(w, h)];
        unsafe {
            bgra_to_yuv(
                &src,
                w,
                h,
                w * 4,
                Layout::I420.planes(out.as_mut_ptr(), w, h),
                w,
                h,
            )
        };
        let px = |x: usize, y: usize| {
            let p = &src[(y.min(h - 1) * w + x.min(w - 1)) * 4..];
            [p[2], p[1], p[0]].map(f64::from)
        };
        for y in 0..h {
            for x in 0..w {
                let [r, g, b] = px(x, y);
                let want = 16.0 + (65.738 * r + 129.057 * g + 25.064 * b) / 256.0;
                assert!(
                    (f64::from(out[y * w + x]) - want).abs() <= 1.0,
                    "Y at {x},{y}"
                );
            }
        }
        let (cw, ch) = (w.div_ceil(2), h.div_ceil(2));
        for cy in 0..ch {
            for cx in 0..cw {
                let quad =
                    [(0, 0), (1, 0), (0, 1), (1, 1)].map(|(dx, dy)| px(2 * cx + dx, 2 * cy + dy));
                let [r, g, b] = [0, 1, 2].map(|c| quad.iter().map(|p| p[c]).sum::<f64>() / 4.0);
                let u = 128.0 + (-37.945 * r - 74.494 * g + 112.439 * b) / 256.0;
                let v = 128.0 + (112.439 * r - 94.154 * g - 18.285 * b) / 256.0;
                let i = w * h + cy * cw + cx;
                assert!((f64::from(out[i]) - u).abs() <= 1.0, "U at {cx},{cy}");
                assert!(
                    (f64::from(out[i + cw * ch]) - v).abs() <= 1.0,
                    "V at {cx},{cy}"
                );
            }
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
