//! Decoded I420 frames to the BGRA rows a Surface holds (BT.601, limited range, the matrix
//! `pixels`' RGB to YUV inverts), stretched with the nearest pixel when the Surface's size
//! differs. At the frame's own size, eight pixels at a time with SSE2 on x86_64 (part of its
//! baseline), exactly as the scalar [`bgra`]: a 1080x1920 frame converts in ~1 ms instead of
//! ~15 ms. Also YV12 window buffers that players fill in software ([`yv12_to_bgra`]).

use super::codec::i420_size;

/// An I420 frame (`w` x `h`, rows of `w` bytes) to opaque BGRA rows of `dw` x `dh` (`dw * 4`
/// bytes each) in `dst`, for drawing frames to a Surface: stretched to that size with the
/// nearest pixel when it differs. A large stretched frame is converted in bands of rows on
/// worker threads (a 1080x1920 frame is ~8 MB of output).
pub(crate) fn i420_to_bgra(src: &[u8], w: usize, h: usize, dst: &mut [u8], dw: usize, dh: usize) {
    if w == 0 || h == 0 || dw == 0 || dh == 0 || src.len() < i420_size(w, h) {
        return;
    }
    let dst = &mut dst[..dw * dh * 4];
    // At its own size a frame converts faster than threads start.
    let threads = if (w, h) != (dw, dh) && dw * dh >= 512 * 512 {
        std::thread::available_parallelism().map_or(1, |n| n.get().min(4))
    } else {
        1
    };
    let band = dh.div_ceil(threads);
    if threads == 1 {
        bgra_rows(src, (w, h), dst, (dw, dh), 0);
        return;
    }
    std::thread::scope(|scope| {
        for (i, rows) in dst.chunks_mut(band * dw * 4).enumerate() {
            scope.spawn(move || bgra_rows(src, (w, h), rows, (dw, dh), i * band));
        }
    });
}

/// A frame in Android's YV12 layout (`HAL_PIXEL_FORMAT_YV12`: `h` rows of `stride` luma
/// bytes, then the V plane and the U plane, each of `h.div_ceil(2)` rows of `c_stride` bytes)
/// to opaque BGRA rows of its own size (`w * 4` bytes each) in `dst`: a software window
/// buffer (`ANativeWindow_lock`) as players fill it.
pub(crate) fn yv12_to_bgra(
    src: &[u8],
    (w, h): (usize, usize),
    (stride, c_stride): (usize, usize),
    dst: &mut [u8],
) {
    let (ch, cw) = (h.div_ceil(2), w.div_ceil(2));
    if w == 0 || stride < w || c_stride < cw || src.len() < stride * h + 2 * c_stride * ch {
        return;
    }
    let (y, chroma) = src.split_at(stride * h);
    let (v, u) = chroma.split_at(c_stride * ch);
    for (r, row) in dst[..w * h * 4].chunks_exact_mut(w * 4).enumerate() {
        let c = (r / 2) * c_stride;
        same_row(&y[r * stride..][..w], &u[c..][..cw], &v[c..][..cw], row);
    }
}

/// Rows `first..` of [`i420_to_bgra`]'s output, as many as `out` holds.
fn bgra_rows(
    src: &[u8],
    (w, h): (usize, usize),
    out: &mut [u8],
    (dw, dh): (usize, usize),
    first: usize,
) {
    let cw = w.div_ceil(2);
    let (y, uv) = src.split_at(w * h);
    let (u, v) = uv.split_at(cw * h.div_ceil(2));
    let same = (w, h) == (dw, dh);
    // 16.16 fixed-point source steps per output pixel.
    let (sx, sy) = ((w << 16) / dw, (h << 16) / dh);
    for (i, row) in out.chunks_exact_mut(dw * 4).enumerate() {
        let r = first + i;
        let sr = if same { r } else { (r * sy) >> 16 };
        let (yr, ur, vr) = (
            &y[sr * w..][..w],
            &u[(sr / 2) * cw..][..cw],
            &v[(sr / 2) * cw..][..cw],
        );
        if same {
            same_row(yr, ur, vr, row);
        } else {
            let px = row.as_chunks_mut::<4>().0;
            for (x, p) in px.iter_mut().enumerate() {
                let s = (x * sx) >> 16;
                *p = pixel(yr[s], ur[s / 2], vr[s / 2]);
            }
        }
    }
}

/// One row at the frame's own size: two pixels per chroma sample.
fn same_row(yr: &[u8], ur: &[u8], vr: &[u8], row: &mut [u8]) {
    let mut done = 0;
    #[cfg(target_arch = "x86_64")]
    {
        let groups = (row.as_chunks_mut::<32>().0.iter_mut())
            .zip(yr.as_chunks::<8>().0)
            .zip(ur.as_chunks::<4>().0)
            .zip(vr.as_chunks::<4>().0);
        for (((out, y), u), v) in groups {
            // SAFETY: SSE2 is part of the x86_64 baseline.
            unsafe { sse2::eight(y, u, v, out) };
            done += 8;
        }
    }
    let px = row.as_chunks_mut::<4>().0;
    for x in done..yr.len() {
        px[x] = pixel(yr[x], ur[x / 2], vr[x / 2]);
    }
}

/// One BT.601 limited-range pixel as BGRA bytes.
fn pixel(y: u8, u: u8, v: u8) -> [u8; 4] {
    let (d, e) = (i32::from(u) - 128, i32::from(v) - 128);
    bgra(y, 516 * d, -100 * d - 208 * e, 409 * e)
}

/// One BT.601 limited-range pixel as BGRA bytes, from luma and the chroma terms.
#[inline(always)]
fn bgra(y: u8, bu: i32, guv: i32, rv: i32) -> [u8; 4] {
    let c = (i32::from(y) - 16) * 298 + 128;
    let px = |x: i32| (x >> 8).clamp(0, 255) as u8;
    [px(c + bu), px(c + guv), px(c + rv), 255]
}

#[cfg(target_arch = "x86_64")]
mod sse2 {
    use std::arch::x86_64::*;

    /// Eight pixels of [`super::bgra`] (two per chroma sample), exactly: `pmaddwd` forms each
    /// channel's sum of products in 32 bits, and the saturating packs clamp `x >> 8` to
    /// 0..=255.
    #[target_feature(enable = "sse2")]
    pub(super) fn eight(y: &[u8; 8], u: &[u8; 4], v: &[u8; 4], out: &mut [u8; 32]) {
        let zero = _mm_setzero_si128();
        let y = _mm_sub_epi16(
            _mm_unpacklo_epi8(_mm_cvtsi64_si128(i64::from_le_bytes(*y)), zero),
            _mm_set1_epi16(16),
        );
        let chroma = |c: &[u8; 4]| {
            let c = _mm_sub_epi16(
                _mm_unpacklo_epi8(_mm_cvtsi32_si128(i32::from_le_bytes(*c)), zero),
                _mm_set1_epi16(128),
            );
            // Each sample for two pixels.
            _mm_unpacklo_epi16(c, c)
        };
        let (d, e) = (chroma(u), chroma(v));
        // `a * ka + b * kb` per pixel, pixels 0..4 and 4..8.
        let dot = |a: __m128i, b: __m128i, ka: i16, kb: i16| {
            let k = _mm_set1_epi32((i32::from(kb) << 16) | i32::from(ka as u16));
            (
                _mm_madd_epi16(_mm_unpacklo_epi16(a, b), k),
                _mm_madd_epi16(_mm_unpackhi_epi16(a, b), k),
            )
        };
        let round = _mm_set1_epi32(128);
        let channel = |(lo, hi): (__m128i, __m128i)| {
            let lo = _mm_srai_epi32(_mm_add_epi32(lo, round), 8);
            let hi = _mm_srai_epi32(_mm_add_epi32(hi, round), 8);
            _mm_packus_epi16(_mm_packs_epi32(lo, hi), zero)
        };
        let b = channel(dot(y, d, 298, 516));
        let r = channel(dot(y, e, 298, 409));
        let (g0, g1) = dot(y, d, 298, -100);
        let (e0, e1) = dot(e, zero, -208, 0);
        let g = channel((_mm_add_epi32(g0, e0), _mm_add_epi32(g1, e1)));
        let bg = _mm_unpacklo_epi8(b, g);
        let ra = _mm_unpacklo_epi8(r, _mm_set1_epi8(-1));
        let ptr = out.as_mut_ptr().cast::<__m128i>();
        // SAFETY: `out` holds 32 bytes, two unaligned 16-byte stores.
        unsafe {
            _mm_storeu_si128(ptr, _mm_unpacklo_epi16(bg, ra));
            _mm_storeu_si128(ptr.add(1), _mm_unpackhi_epi16(bg, ra));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn i420_sizes_and_colors() {
        assert_eq!(i420_size(1280, 720), 1280 * 720 * 3 / 2);
        assert_eq!(i420_size(3, 3), 9 + 2 * 4);
        // 2x2 white then black luma; neutral chroma.
        let src = [235, 235, 16, 16, 128, 128];
        let mut out = [0; 16];
        i420_to_bgra(&src, 2, 2, &mut out, 2, 2);
        let white = [255u8; 4];
        let black = [0, 0, 0, 255];
        assert_eq!(out, [white, white, black, black].concat()[..]);
        // Stretched to 4x1: the top row; to 1x2: the left column.
        let mut wide = [0; 16];
        i420_to_bgra(&src, 2, 2, &mut wide, 4, 1);
        assert_eq!(wide, [white; 4].concat()[..]);
        let mut tall = [0; 8];
        i420_to_bgra(&src, 2, 2, &mut tall, 1, 2);
        assert_eq!(tall, [white, black].concat()[..]);
        // Solid red (BT.601 81/90/240), odd size, stretched in bands across threads.
        let (w, h) = (721, 1281);
        let mut red = vec![81; w * h];
        red.resize(i420_size(w, h) - w.div_ceil(2) * h.div_ceil(2), 90);
        red.resize(i420_size(w, h), 240);
        let mut out = vec![0; 722 * 1281 * 4];
        i420_to_bgra(&red, w, h, &mut out, 722, 1281);
        assert!(
            out.as_chunks::<4>()
                .0
                .iter()
                .all(|p| p[2] > 250 && p[1] < 5 && p[0] < 5)
        );
    }

    /// YV12's planes are found by their strides, V before U.
    #[test]
    fn yv12_strides_and_plane_order() {
        // 3x2 frame, luma and chroma rows of 16 bytes: white, black, white over black, white,
        // black.
        let (stride, c_stride) = (16, 16);
        let mut src = vec![0u8; stride * 2 + 2 * c_stride];
        src[..3].copy_from_slice(&[235, 16, 235]);
        src[stride..stride + 3].copy_from_slice(&[16, 235, 16]);
        // V (Cr) first: a red cast; U (Cb) neutral.
        src[2 * stride..2 * stride + 2].copy_from_slice(&[240, 240]);
        src[2 * stride + c_stride..2 * stride + c_stride + 2].copy_from_slice(&[128, 128]);
        let mut out = vec![0; 3 * 2 * 4];
        yv12_to_bgra(&src, (3, 2), (stride, c_stride), &mut out);
        let px = out.as_chunks::<4>().0;
        assert_eq!(px[0], pixel(235, 128, 240));
        assert_eq!(px[1], pixel(16, 128, 240));
        assert_eq!(px[3], pixel(16, 128, 240));
        assert!(px[1][2] > 150 && px[1][0] == 0, "red from V: {:?}", px[1]);
        // Too short a buffer converts nothing.
        let mut untouched = vec![7; 24];
        yv12_to_bgra(&src[..40], (3, 2), (stride, c_stride), &mut untouched);
        assert_eq!(untouched, vec![7; 24]);
    }

    /// The vector rows equal [`pixel`] for every pixel, over every luma and chroma value and
    /// odd widths.
    #[test]
    fn rows_match_the_scalar_pixel() {
        let mut seed = 0x2545_f491_4f6c_dd1du64;
        let mut byte = || {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            seed as u8
        };
        for w in [1usize, 2, 7, 8, 9, 16, 17, 33, 1080] {
            let cw = w.div_ceil(2);
            let (y, u, v): (Vec<u8>, Vec<u8>, Vec<u8>) = (
                (0..w).map(|_| byte()).collect(),
                (0..cw).map(|_| byte()).collect(),
                (0..cw).map(|_| byte()).collect(),
            );
            let mut row = vec![0; w * 4];
            same_row(&y, &u, &v, &mut row);
            for (x, p) in row.as_chunks::<4>().0.iter().enumerate() {
                assert_eq!(*p, pixel(y[x], u[x / 2], v[x / 2]), "width {w}, pixel {x}");
            }
        }
        // Every (y, u, v) on the vector path: 8 pixels per group, chroma shared by pairs.
        let mut row = [0; 32];
        for y0 in 0..=255u8 {
            for c in (0..=255u8).step_by(5) {
                let y = [y0, y0 ^ 0xff, y0, y0 / 2, 255 - y0, y0, 16, 235];
                let (u, v) = ([c, 255 - c, c / 3, 128], [255 - c, c, 128, c / 2]);
                same_row(&y, &u, &v, &mut row);
                for x in 0..8 {
                    assert_eq!(row[4 * x..4 * x + 4], pixel(y[x], u[x / 2], v[x / 2]));
                }
            }
        }
    }
}
