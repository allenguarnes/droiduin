//! Decoded I420 frames to the BGRA rows a Surface holds, stretched with the nearest pixel when
//! the Surface's size differs, with the stream's YCbCr matrix and range ([`Matrix`]: BT.601,
//! BT.709 or BT.2020, limited or full range, in the 8-bit fixed point of AOSP's
//! `ColorConverter`). Which one applies follows Android: the stream's colour description, else
//! for a Surface [`surface_default`] by frame size, else BT.601 limited range. HDR transfer
//! functions (ST 2084, HLG) are not applied: such frames convert as SDR, without tone mapping.
//!
//! At the frame's own size, eight pixels at a time with SSE2 on x86_64 (part of its baseline),
//! exactly as the scalar [`pixel`]: a 1080x1920 frame converts in ~1 ms instead of ~15 ms. Also
//! YV12 window buffers that players fill in software ([`yv12_to_bgra`]).

use super::codec::i420_size;

/// MediaFormat `COLOR_STANDARD_*`, `COLOR_RANGE_*` and `COLOR_TRANSFER_*` values.
const STANDARD_BT709: i32 = 1;
const STANDARD_BT601_625: i32 = 2;
const STANDARD_BT601_625_UNADJUSTED: i32 = 3;
const STANDARD_BT601_525: i32 = 4;
const STANDARD_BT2020: i32 = 6;
const STANDARD_BT2020_CONSTANT: i32 = 7;
const STANDARD_FILM: i32 = 9;
pub(crate) const RANGE_FULL: i32 = 1;
const RANGE_LIMITED: i32 = 2;
const TRANSFER_SDR_VIDEO: i32 = 3;

/// A YCbCr to RGB conversion: one matrix and range, as 8-bit fixed-point (x256) factors.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Matrix {
    /// Luma gain and black level.
    y: i32,
    black: i32,
    /// Cr to red, Cb and Cr to green (subtracted), Cb to blue.
    rv: i32,
    gu: i32,
    gv: i32,
    bu: i32,
}

impl Matrix {
    pub(crate) const BT601_LIMITED: Self = Self::new(0.299, 0.114, false);
    const BT601_FULL: Self = Self::new(0.299, 0.114, true);
    const BT709_LIMITED: Self = Self::new(0.2126, 0.0722, false);
    const BT709_FULL: Self = Self::new(0.2126, 0.0722, true);
    const BT2020_LIMITED: Self = Self::new(0.2627, 0.0593, false);
    const BT2020_FULL: Self = Self::new(0.2627, 0.0593, true);

    /// From the red and blue luma weights; limited range stretches luma 16..=235 and chroma
    /// 16..=240 to the full 0..=255. These are the factors of AOSP's `ColorConverter` tables.
    const fn new(kr: f64, kb: f64, full: bool) -> Self {
        const fn fixed(x: f64) -> i32 {
            (x * 256.0 + 0.5) as i32
        }
        let kg = 1.0 - kr - kb;
        let (luma, chroma) = if full {
            (1.0, 1.0)
        } else {
            (255.0 / 219.0, 255.0 / 224.0)
        };
        Self {
            y: fixed(luma),
            black: if full { 0 } else { 16 },
            rv: fixed(2.0 * (1.0 - kr) * chroma),
            gu: fixed(2.0 * kb * (1.0 - kb) / kg * chroma),
            gv: fixed(2.0 * kr * (1.0 - kr) / kg * chroma),
            bu: fixed(2.0 * (1.0 - kb) * chroma),
        }
    }

    /// The conversion for MediaFormat `color-standard` and `color-range` (0: unspecified), as
    /// AOSP `ColorConverter::getMatrix` picks it for 8-bit frames: the standard's matrix
    /// (BT.601 for BT.470M, SMPTE 240M and Display P3, BT.2020 for film), BT.601 when
    /// unspecified; full range only when the range says so.
    pub(crate) fn for_color(standard: i32, range: i32) -> Self {
        let full = range == RANGE_FULL;
        match standard {
            STANDARD_BT709 | STANDARD_BT601_625_UNADJUSTED if full => Self::BT709_FULL,
            STANDARD_BT709 | STANDARD_BT601_625_UNADJUSTED => Self::BT709_LIMITED,
            STANDARD_BT2020 | STANDARD_BT2020_CONSTANT | STANDARD_FILM if full => Self::BT2020_FULL,
            STANDARD_BT2020 | STANDARD_BT2020_CONSTANT | STANDARD_FILM => Self::BT2020_LIMITED,
            _ if full => Self::BT601_FULL,
            _ => Self::BT601_LIMITED,
        }
    }
}

/// The `[color-standard, color-range, color-transfer]` Android gives a `w` x `h` decoder output
/// on a Surface where neither the stream nor the app's format states them (AOSP `ColorUtils`
/// `setDefaultCodecColorAspectsIfNeeded`, applied by `CCodecConfig` when the codec renders to a
/// Surface): BT.2020 from 4K, BT.601 up to PAL (625 lines) and NTSC (525) sizes, BT.709 in
/// between, either orientation and up to a 2.35:1 aspect; limited range; SDR video transfer.
pub(crate) fn surface_default(w: i32, h: i32) -> [i32; 3] {
    let (w, h) = (i64::from(w), i64::from(h));
    let standard = if w >= 3840 || h >= 3840 || w * h >= 3840 * 1634 {
        STANDARD_BT2020
    } else if (w <= 720 && h > 480 && h <= 576) || (h <= 720 && w > 480 && w <= 576) {
        STANDARD_BT601_625
    } else if (w <= 720 && h <= 480) || (h <= 720 && w <= 480) {
        STANDARD_BT601_525
    } else {
        STANDARD_BT709
    };
    [standard, RANGE_LIMITED, TRANSFER_SDR_VIDEO]
}

/// An I420 frame (`w` x `h`, rows of `w` bytes) to opaque BGRA rows of `dw` x `dh` (`dw * 4`
/// bytes each) in `dst`, for drawing frames to a Surface: stretched to that size with the
/// nearest pixel when it differs. A large stretched frame is converted in bands of rows on
/// worker threads (a 1080x1920 frame is ~8 MB of output).
pub(crate) fn i420_to_bgra(
    m: Matrix,
    src: &[u8],
    (w, h): (usize, usize),
    dst: &mut [u8],
    (dw, dh): (usize, usize),
) {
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
        bgra_rows(m, src, (w, h), dst, (dw, dh), 0);
        return;
    }
    std::thread::scope(|scope| {
        for (i, rows) in dst.chunks_mut(band * dw * 4).enumerate() {
            scope.spawn(move || bgra_rows(m, src, (w, h), rows, (dw, dh), i * band));
        }
    });
}

/// A frame in Android's YV12 layout (`HAL_PIXEL_FORMAT_YV12`: `h` rows of `stride` luma
/// bytes, then the V plane and the U plane, each of `h.div_ceil(2)` rows of `c_stride` bytes)
/// to opaque BGRA rows of its own size (`w * 4` bytes each) in `dst`: a software window
/// buffer (`ANativeWindow_lock`) as players fill it, as BT.601 limited range.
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
        same_row(
            Matrix::BT601_LIMITED,
            &y[r * stride..][..w],
            &u[c..][..cw],
            &v[c..][..cw],
            row,
        );
    }
}

/// Rows `first..` of [`i420_to_bgra`]'s output, as many as `out` holds.
fn bgra_rows(
    m: Matrix,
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
    let t = Tables::new(&m);
    for (i, row) in out.chunks_exact_mut(dw * 4).enumerate() {
        let r = first + i;
        let sr = if same { r } else { (r * sy) >> 16 };
        let (yr, ur, vr) = (
            &y[sr * w..][..w],
            &u[(sr / 2) * cw..][..cw],
            &v[(sr / 2) * cw..][..cw],
        );
        if same {
            same_row(m, yr, ur, vr, row);
        } else {
            let px = row.as_chunks_mut::<4>().0;
            for (x, p) in px.iter_mut().enumerate() {
                let s = (x * sx) >> 16;
                *p = t.pixel(yr[s], ur[s / 2], vr[s / 2]);
            }
        }
    }
}

/// One row at the frame's own size: two pixels per chroma sample.
fn same_row(m: Matrix, yr: &[u8], ur: &[u8], vr: &[u8], row: &mut [u8]) {
    let mut done = 0;
    #[cfg(target_arch = "x86_64")]
    {
        // SAFETY: SSE2 is part of the x86_64 baseline.
        let k = unsafe { sse2::Kernel::new(&m) };
        let groups = (row.as_chunks_mut::<32>().0.iter_mut())
            .zip(yr.as_chunks::<8>().0)
            .zip(ur.as_chunks::<4>().0)
            .zip(vr.as_chunks::<4>().0);
        for (((out, y), u), v) in groups {
            // SAFETY: SSE2 is part of the x86_64 baseline.
            unsafe { k.eight(y, u, v, out) };
            done += 8;
        }
    }
    let px = row.as_chunks_mut::<4>().0;
    for x in done..yr.len() {
        px[x] = pixel(&m, yr[x], ur[x / 2], vr[x / 2]);
    }
}

/// A [`Matrix`]'s products for every byte value, made once per band of stretched rows: there
/// lookups beat [`pixel`]'s multiplications (a 1080p frame stretched to 1440p converts in ~3.1
/// ms instead of ~4.2), with the same results.
struct Tables {
    /// `(y - black) * y + 128` (the rounding), and each chroma term with its sign.
    y: [i32; 256],
    bu: [i32; 256],
    gu: [i32; 256],
    gv: [i32; 256],
    rv: [i32; 256],
}

impl Tables {
    fn new(m: &Matrix) -> Self {
        let f = |k: i32, zero: i32, add: i32| std::array::from_fn(|i| (i as i32 - zero) * k + add);
        Self {
            y: f(m.y, m.black, 128),
            bu: f(m.bu, 128, 0),
            gu: f(-m.gu, 128, 0),
            gv: f(-m.gv, 128, 0),
            rv: f(m.rv, 128, 0),
        }
    }

    /// [`pixel`] by lookup.
    #[inline(always)]
    fn pixel(&self, y: u8, u: u8, v: u8) -> [u8; 4] {
        let (c, u, v) = (self.y[usize::from(y)], usize::from(u), usize::from(v));
        let px = |x: i32| (x >> 8).clamp(0, 255) as u8;
        [
            px(c + self.bu[u]),
            px(c + self.gu[u] + self.gv[v]),
            px(c + self.rv[v]),
            255,
        ]
    }
}

/// One pixel as BGRA bytes.
#[inline(always)]
fn pixel(m: &Matrix, y: u8, u: u8, v: u8) -> [u8; 4] {
    let (d, e) = (i32::from(u) - 128, i32::from(v) - 128);
    let c = (i32::from(y) - m.black) * m.y + 128;
    let px = |x: i32| (x >> 8).clamp(0, 255) as u8;
    [
        px(c + m.bu * d),
        px(c - m.gu * d - m.gv * e),
        px(c + m.rv * e),
        255,
    ]
}

#[cfg(target_arch = "x86_64")]
mod sse2 {
    use std::arch::x86_64::*;

    /// A [`super::Matrix`] as SSE2 constants, made once per row.
    pub(super) struct Kernel {
        black: __m128i,
        /// `(y, Cb)` factor pairs of blue and green, `(y, Cr)` of red, `(Cr, 0)` of green.
        blue: __m128i,
        green: __m128i,
        red: __m128i,
        green_v: __m128i,
    }

    impl Kernel {
        #[target_feature(enable = "sse2")]
        pub(super) fn new(m: &super::Matrix) -> Self {
            let pair = |a: i32, b: i32| _mm_set1_epi32((b << 16) | (a & 0xffff));
            Self {
                black: _mm_set1_epi16(m.black as i16),
                blue: pair(m.y, m.bu),
                green: pair(m.y, -m.gu),
                red: pair(m.y, m.rv),
                green_v: pair(-m.gv, 0),
            }
        }

        /// Eight pixels of [`super::pixel`] (two per chroma sample), exactly: `pmaddwd` forms
        /// each channel's sum of products in 32 bits, and the saturating packs clamp `x >> 8`
        /// to 0..=255.
        #[target_feature(enable = "sse2")]
        pub(super) fn eight(&self, y: &[u8; 8], u: &[u8; 4], v: &[u8; 4], out: &mut [u8; 32]) {
            let zero = _mm_setzero_si128();
            let y = _mm_sub_epi16(
                _mm_unpacklo_epi8(_mm_cvtsi64_si128(i64::from_le_bytes(*y)), zero),
                self.black,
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
            let dot = |a: __m128i, b: __m128i, k: __m128i| {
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
            let b = channel(dot(y, d, self.blue));
            let r = channel(dot(y, e, self.red));
            let (g0, g1) = dot(y, d, self.green);
            let (e0, e1) = dot(e, zero, self.green_v);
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
        i420_to_bgra(Matrix::BT601_LIMITED, &src, (2, 2), &mut out, (2, 2));
        let white = [255u8; 4];
        let black = [0, 0, 0, 255];
        assert_eq!(out, [white, white, black, black].concat()[..]);
        // Stretched to 4x1: the top row; to 1x2: the left column.
        let mut wide = [0; 16];
        i420_to_bgra(Matrix::BT601_LIMITED, &src, (2, 2), &mut wide, (4, 1));
        assert_eq!(wide, [white; 4].concat()[..]);
        let mut tall = [0; 8];
        i420_to_bgra(Matrix::BT601_LIMITED, &src, (2, 2), &mut tall, (1, 2));
        assert_eq!(tall, [white, black].concat()[..]);
        // Solid red (BT.601 81/90/240), odd size, stretched in bands across threads.
        let (w, h) = (721, 1281);
        let mut red = vec![81; w * h];
        red.resize(i420_size(w, h) - w.div_ceil(2) * h.div_ceil(2), 90);
        red.resize(i420_size(w, h), 240);
        let mut out = vec![0; 722 * 1281 * 4];
        i420_to_bgra(Matrix::BT601_LIMITED, &red, (w, h), &mut out, (722, 1281));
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
        assert_eq!(px[0], pixel(&Matrix::BT601_LIMITED, 235, 128, 240));
        assert_eq!(px[1], pixel(&Matrix::BT601_LIMITED, 16, 128, 240));
        assert_eq!(px[3], pixel(&Matrix::BT601_LIMITED, 16, 128, 240));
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
        let mut byte = move || {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            seed as u8
        };
        for m in MATRICES {
            rows_match(m, &mut byte);
        }
    }

    /// The stretched rows' lookups equal [`pixel`] for every input.
    #[test]
    fn tables_match_the_scalar_pixel() {
        for m in MATRICES {
            let t = Tables::new(&m);
            for y in 0..=255 {
                for u in 0..=255 {
                    for v in (0..=255).step_by(3) {
                        assert_eq!(t.pixel(y, u, v), pixel(&m, y, u, v), "{m:?} {y} {u} {v}");
                    }
                }
            }
        }
    }

    fn rows_match(m: Matrix, byte: &mut impl FnMut() -> u8) {
        for w in [1usize, 2, 7, 8, 9, 16, 17, 33, 1080] {
            let cw = w.div_ceil(2);
            let (y, u, v): (Vec<u8>, Vec<u8>, Vec<u8>) = (
                (0..w).map(|_| byte()).collect(),
                (0..cw).map(|_| byte()).collect(),
                (0..cw).map(|_| byte()).collect(),
            );
            let mut row = vec![0; w * 4];
            same_row(m, &y, &u, &v, &mut row);
            for (x, p) in row.as_chunks::<4>().0.iter().enumerate() {
                let want = pixel(&m, y[x], u[x / 2], v[x / 2]);
                assert_eq!(*p, want, "{m:?}, width {w}, pixel {x}");
            }
        }
        // Every (y, u, v) on the vector path: 8 pixels per group, chroma shared by pairs.
        let mut row = [0; 32];
        for y0 in 0..=255u8 {
            for c in (0..=255u8).step_by(5) {
                let y = [y0, y0 ^ 0xff, y0, y0 / 2, 255 - y0, y0, 16, 235];
                let (u, v) = ([c, 255 - c, c / 3, 128], [255 - c, c, 128, c / 2]);
                same_row(m, &y, &u, &v, &mut row);
                for x in 0..8 {
                    assert_eq!(row[4 * x..4 * x + 4], pixel(&m, y[x], u[x / 2], v[x / 2]));
                }
            }
        }
    }

    const MATRICES: [Matrix; 6] = [
        Matrix::BT601_LIMITED,
        Matrix::BT601_FULL,
        Matrix::BT709_LIMITED,
        Matrix::BT709_FULL,
        Matrix::BT2020_LIMITED,
        Matrix::BT2020_FULL,
    ];

    /// The ITU formula in floating point: `(r, g, b)` of `(y, cb, cr)` with luma weights
    /// `kr`, `kb`, limited or full range, rounded and clamped.
    fn reference(kr: f64, kb: f64, full: bool, y: u8, u: u8, v: u8) -> [u8; 3] {
        let kg = 1.0 - kr - kb;
        let (y, cb, cr) = if full {
            (
                f64::from(y) / 255.0,
                (f64::from(u) - 128.0) / 255.0,
                (f64::from(v) - 128.0) / 255.0,
            )
        } else {
            (
                (f64::from(y) - 16.0) / 219.0,
                (f64::from(u) - 128.0) / 224.0,
                (f64::from(v) - 128.0) / 224.0,
            )
        };
        let r = y + 2.0 * (1.0 - kr) * cr;
        let b = y + 2.0 * (1.0 - kb) * cb;
        let g = (y - kr * r - kb * b) / kg;
        [r, g, b].map(|c| (c * 255.0).round().clamp(0.0, 255.0) as u8)
    }

    /// Every matrix against the formula, within one code value: primaries, greys, white and
    /// black, then a grid over the whole YCbCr cube.
    #[test]
    fn matrices_match_the_itu_formulas() {
        let cases = [
            (Matrix::BT601_LIMITED, 0.299, 0.114, false),
            (Matrix::BT601_FULL, 0.299, 0.114, true),
            (Matrix::BT709_LIMITED, 0.2126, 0.0722, false),
            (Matrix::BT709_FULL, 0.2126, 0.0722, true),
            (Matrix::BT2020_LIMITED, 0.2627, 0.0593, false),
            (Matrix::BT2020_FULL, 0.2627, 0.0593, true),
        ];
        // AOSP ColorConverter's factors (y, rv, gu, gv, bu), which the formula reproduces.
        let aosp = [
            [298, 409, 100, 208, 516],
            [256, 359, 88, 183, 454],
            [298, 459, 55, 136, 541],
            [256, 403, 48, 120, 475],
            [298, 430, 48, 167, 548],
            [256, 377, 42, 146, 482],
        ];
        for ((m, kr, kb, full), k) in cases.into_iter().zip(aosp) {
            assert_eq!([m.y, m.rv, m.gu, m.gv, m.bu], k, "{m:?}");
            let close = |y: u8, u: u8, v: u8| {
                let [b, g, r, a] = pixel(&m, y, u, v);
                let want = reference(kr, kb, full, y, u, v);
                assert_eq!(a, 255);
                for (got, want) in [r, g, b].into_iter().zip(want) {
                    assert!(
                        got.abs_diff(want) <= 1,
                        "{m:?} ({y}, {u}, {v}): {:?} vs {want:?}",
                        [r, g, b]
                    );
                }
            };
            // Each primary encoded with this matrix's own forward transform.
            let encode = |[r, g, b]: [f64; 3]| {
                let y = kr * r + (1.0 - kr - kb) * g + kb * b;
                let (cb, cr) = ((b - y) / (2.0 * (1.0 - kb)), (r - y) / (2.0 * (1.0 - kr)));
                let q = |x: f64| x.round().clamp(0.0, 255.0) as u8;
                if full {
                    (q(y * 255.0), q(128.0 + cb * 255.0), q(128.0 + cr * 255.0))
                } else {
                    (
                        q(16.0 + y * 219.0),
                        q(128.0 + cb * 224.0),
                        q(128.0 + cr * 224.0),
                    )
                }
            };
            for rgb in [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]] {
                let (y, u, v) = encode(rgb);
                close(y, u, v);
                let [b, g, r, _] = pixel(&m, y, u, v);
                let want = rgb.map(|c| (c * 255.0) as u8);
                for (got, want) in [r, g, b].into_iter().zip(want) {
                    assert!(
                        got.abs_diff(want) <= 2,
                        "{m:?} primary {rgb:?}: {r} {g} {b}"
                    );
                }
            }
            let (black, white) = if full { (0, 255) } else { (16, 235) };
            assert_eq!(pixel(&m, black, 128, 128), [0, 0, 0, 255], "{m:?}");
            assert_eq!(pixel(&m, white, 128, 128), [255; 4], "{m:?}");
            // Mid grey: 128 in full range, 16 + 219 * 128 / 255 = 126 in limited.
            let grey = if full { 128 } else { 126 };
            assert_eq!(pixel(&m, grey, 128, 128)[..3], [128; 3], "{m:?}");
            for y in (0..=255).step_by(3) {
                for u in (0..=255).step_by(5) {
                    for v in (0..=255).step_by(5) {
                        close(y, u, v);
                    }
                }
            }
        }
    }

    /// A stream's standard and range pick the matrix as AOSP's ColorConverter does.
    #[test]
    fn color_description_picks_the_matrix() {
        assert_eq!(Matrix::for_color(0, 0), Matrix::BT601_LIMITED);
        assert_eq!(Matrix::for_color(0, RANGE_FULL), Matrix::BT601_FULL);
        assert_eq!(Matrix::for_color(STANDARD_BT709, 0), Matrix::BT709_LIMITED);
        assert_eq!(
            Matrix::for_color(STANDARD_BT709, RANGE_LIMITED),
            Matrix::BT709_LIMITED
        );
        assert_eq!(
            Matrix::for_color(STANDARD_BT709, RANGE_FULL),
            Matrix::BT709_FULL
        );
        assert_eq!(
            Matrix::for_color(STANDARD_BT601_625_UNADJUSTED, 0),
            Matrix::BT709_LIMITED
        );
        assert_eq!(
            Matrix::for_color(STANDARD_BT601_625, 0),
            Matrix::BT601_LIMITED
        );
        assert_eq!(
            Matrix::for_color(STANDARD_BT601_525, 0),
            Matrix::BT601_LIMITED
        );
        assert_eq!(Matrix::for_color(5, 0), Matrix::BT601_LIMITED);
        assert_eq!(Matrix::for_color(8, 0), Matrix::BT601_LIMITED);
        assert_eq!(
            Matrix::for_color(STANDARD_BT2020, 0),
            Matrix::BT2020_LIMITED
        );
        assert_eq!(
            Matrix::for_color(STANDARD_BT2020_CONSTANT, RANGE_FULL),
            Matrix::BT2020_FULL
        );
        assert_eq!(Matrix::for_color(STANDARD_FILM, 0), Matrix::BT2020_LIMITED);
    }

    /// Without colour info a Surface gets BT.709 for HD, BT.601 for SD and BT.2020 for 4K.
    #[test]
    fn surface_default_by_size() {
        let standard = |w, h| surface_default(w, h)[0];
        for (w, h) in [
            (1920, 1080),
            (1080, 1920),
            (1280, 720),
            (720, 1280),
            (854, 480),
        ] {
            assert_eq!(standard(w, h), STANDARD_BT709, "{w}x{h}");
        }
        for (w, h) in [(720, 576), (576, 720), (544, 576)] {
            assert_eq!(standard(w, h), STANDARD_BT601_625, "{w}x{h}");
        }
        for (w, h) in [(640, 480), (480, 640), (720, 480), (320, 240), (176, 144)] {
            assert_eq!(standard(w, h), STANDARD_BT601_525, "{w}x{h}");
        }
        for (w, h) in [(3840, 2160), (2160, 3840), (3840, 1634), (4096, 1716)] {
            assert_eq!(standard(w, h), STANDARD_BT2020, "{w}x{h}");
        }
        assert_eq!(standard(3840, 1600), STANDARD_BT2020);
        assert_eq!(standard(3780, 1600), STANDARD_BT709);
        assert_eq!(
            surface_default(1920, 1080),
            [STANDARD_BT709, RANGE_LIMITED, TRANSFER_SDR_VIDEO]
        );
    }
}
