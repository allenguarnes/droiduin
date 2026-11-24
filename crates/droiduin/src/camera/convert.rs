//! Pixel conversions of camera frames: what a webcam sends (I420, NV12, YUY2, UYVY, RGB, or
//! MJPEG through FFmpeg's decoder) into a [`Frame`]'s I420, and a frame into what an output wants (NV21 for ImageReader and
//! preview callbacks, BGRA for Surfaces and JPEG), center-cropped to the output's aspect and
//! scaled (nearest pixel). One pass per output, no allocation.
//!
//! Colors are BT.601 limited range, as Android cameras produce.

use super::Frame;
use crate::ffmpeg::codec::{Decoder, Format, Received};

/// A pixel layout a camera source delivers.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Layout {
    I420,
    Nv12,
    Yuy2,
    Uyvy,
    /// Packed 24-bit R, G, B.
    Rgb,
    /// Motion JPEG: one JPEG per frame, full range ([`Frame::fill_jpeg`]). Last, so raw
    /// layouts win ties.
    Mjpeg,
}

/// Full-range (JPEG) values squeezed into `16..=16 + range`.
const fn squeeze(range: u32) -> [u8; 256] {
    let mut t = [0; 256];
    let mut i = 0;
    while i < 256 {
        t[i] = (16 + (i as u32 * range + 127) / 255) as u8;
        i += 1;
    }
    t
}
static LUMA: [u8; 256] = squeeze(219);
static CHROMA: [u8; 256] = squeeze(224);

/// Size of an I420 frame.
pub(crate) fn i420_len(w: usize, h: usize) -> usize {
    w * h + 2 * w.div_ceil(2) * h.div_ceil(2)
}

impl Frame {
    /// Sizes the frame (keeping its buffer when it is big enough).
    pub(crate) fn resize(&mut self, width: u32, height: u32) {
        self.width = width;
        self.height = height;
        self.data
            .resize(i420_len(width as usize, height as usize), 0);
    }

    /// The Y, U and V planes, and the chroma width.
    fn planes(&self) -> (&[u8], &[u8], &[u8], usize) {
        let (w, h) = (self.width as usize, self.height as usize);
        let (cw, ch) = (w.div_ceil(2), h.div_ceil(2));
        let (y, rest) = self.data.split_at(w * h);
        let (u, v) = rest.split_at(cw * ch);
        (y, u, v, cw)
    }

    fn planes_mut(&mut self) -> (&mut [u8], &mut [u8], &mut [u8], usize) {
        let (w, h) = (self.width as usize, self.height as usize);
        let (cw, ch) = (w.div_ceil(2), h.div_ceil(2));
        let (y, rest) = self.data.split_at_mut(w * h);
        let (u, v) = rest.split_at_mut(cw * ch);
        (y, u, v, cw)
    }

    /// Fills the frame (already sized) from `src` in `layout` with `stride` bytes per row
    /// (of the first plane); false when `src` is too short.
    pub(crate) fn fill(&mut self, layout: Layout, src: &[u8], stride: usize) -> bool {
        let (w, h) = (self.width as usize, self.height as usize);
        let (cw, ch) = (w.div_ceil(2), h.div_ceil(2));
        let row_bytes = match layout {
            Layout::I420 | Layout::Nv12 => w,
            Layout::Yuy2 | Layout::Uyvy => w * 2,
            Layout::Rgb => w * 3,
            Layout::Mjpeg => return false,
        };
        let stride = if stride == 0 { row_bytes } else { stride };
        let needed = match layout {
            Layout::I420 => stride * h + 2 * (stride / 2) * ch,
            Layout::Nv12 => stride * h + stride * ch,
            _ => stride * h,
        };
        if stride < row_bytes || src.len() < needed {
            return false;
        }
        let (y, u, v, _) = self.planes_mut();
        match layout {
            Layout::I420 => {
                let cs = stride / 2;
                for r in 0..h {
                    y[r * w..][..w].copy_from_slice(&src[r * stride..][..w]);
                }
                let (us, vs) = (stride * h, stride * h + cs * ch);
                for r in 0..ch {
                    u[r * cw..][..cw].copy_from_slice(&src[us + r * cs..][..cw]);
                    v[r * cw..][..cw].copy_from_slice(&src[vs + r * cs..][..cw]);
                }
            }
            Layout::Nv12 => {
                for r in 0..h {
                    y[r * w..][..w].copy_from_slice(&src[r * stride..][..w]);
                }
                for r in 0..ch {
                    let row = &src[stride * h + r * stride..][..cw * 2];
                    for c in 0..cw {
                        u[r * cw + c] = row[c * 2];
                        v[r * cw + c] = row[c * 2 + 1];
                    }
                }
            }
            Layout::Yuy2 | Layout::Uyvy => {
                // Y0 U Y1 V, or U Y0 V Y1; chroma from the even rows.
                let (yo, uo, vo) = match layout {
                    Layout::Yuy2 => (0, 1, 3),
                    _ => (1, 0, 2),
                };
                for r in 0..h {
                    let row = &src[r * stride..][..w * 2];
                    let yr = &mut y[r * w..][..w];
                    for (x, out) in yr.iter_mut().enumerate() {
                        *out = row[x * 2 + yo];
                    }
                    if r % 2 == 0 {
                        for c in 0..cw.min(w / 2) {
                            u[(r / 2) * cw + c] = row[c * 4 + uo];
                            v[(r / 2) * cw + c] = row[c * 4 + vo];
                        }
                    }
                }
            }
            Layout::Rgb => {
                for r in 0..h {
                    let row = &src[r * stride..][..w * 3];
                    for x in 0..w {
                        let (rr, g, b) = (
                            i32::from(row[x * 3]),
                            i32::from(row[x * 3 + 1]),
                            i32::from(row[x * 3 + 2]),
                        );
                        y[r * w + x] = (((66 * rr + 129 * g + 25 * b + 128) >> 8) + 16) as u8;
                        if r % 2 == 0 && x % 2 == 0 {
                            let i = (r / 2) * cw + x / 2;
                            u[i] = (((-38 * rr - 74 * g + 112 * b + 128) >> 8) + 128) as u8;
                            v[i] = (((112 * rr - 94 * g - 18 * b + 128) >> 8) + 128) as u8;
                        }
                    }
                }
            }
            Layout::Mjpeg => unreachable!(),
        }
        true
    }

    /// Fills the frame from one JPEG `src`, sized as it decodes, with `decoder` (a live
    /// MJPEG one); false when the JPEG is damaged.
    pub(crate) fn fill_jpeg(&mut self, decoder: &mut Decoder, src: &[u8]) -> bool {
        if !matches!(decoder.queue(src, 0, 0), Ok(true)) {
            return false;
        }
        loop {
            match decoder.receive() {
                Ok(Received::Format(_)) => {}
                Ok(Received::Frame { .. }) => break,
                _ => return false,
            }
        }
        let Format::Video { width, height } = decoder.format() else {
            decoder.release();
            return false;
        };
        self.resize(width as u32, height as u32);
        if decoder.copy(&mut self.data).is_err() {
            return false;
        }
        let (y, rest) = self.data.split_at_mut((width * height) as usize);
        for p in y {
            *p = LUMA[usize::from(*p)];
        }
        for p in rest {
            *p = CHROMA[usize::from(*p)];
        }
        true
    }

    /// Writes the frame as NV21 (Y plane, then interleaved V/U) of `dw` x `dh` (even) into
    /// `dst`, which holds at least `dw * dh * 3 / 2` bytes.
    pub(crate) fn to_nv21(&self, dst: &mut [u8], dw: usize, dh: usize) {
        let (y, u, v, cw) = self.planes();
        let map = Map::new(self, dw, dh, false);
        let (dy, dvu) = dst[..dw * dh * 3 / 2].split_at_mut(dw * dh);
        for r in 0..dh {
            let sr = map.row(r) * self.width as usize;
            let out = &mut dy[r * dw..][..dw];
            for (x, o) in out.iter_mut().enumerate() {
                *o = y[sr + map.col(x)];
            }
        }
        for r in 0..dh / 2 {
            let sr = (map.row(r * 2) / 2) * cw;
            let out = &mut dvu[r * dw..][..dw];
            for c in 0..dw / 2 {
                let s = sr + map.col(c * 2) / 2;
                out[c * 2] = v[s];
                out[c * 2 + 1] = u[s];
            }
        }
    }

    /// Writes the frame as opaque BGRA rows (`dw * 4` bytes each) of `dw` x `dh` into `dst`,
    /// mirrored left to right with `mirror`.
    pub(crate) fn to_bgra(&self, dst: &mut [u8], dw: usize, dh: usize, mirror: bool) {
        let (y, u, v, cw) = self.planes();
        let map = Map::new(self, dw, dh, mirror);
        let w = self.width as usize;
        for r in 0..dh {
            let sr = map.row(r);
            let (yr, cr) = (sr * w, (sr / 2) * cw);
            let out = &mut dst[r * dw * 4..][..dw * 4];
            for (x, px) in out.as_chunks_mut::<4>().0.iter_mut().enumerate() {
                let sx = map.col(x);
                let c = i32::from(y[yr + sx]) - 16;
                let d = i32::from(u[cr + sx / 2]) - 128;
                let e = i32::from(v[cr + sx / 2]) - 128;
                let c = 298 * c + 128;
                px[0] = ((c + 516 * d) >> 8).clamp(0, 255) as u8;
                px[1] = ((c - 100 * d - 208 * e) >> 8).clamp(0, 255) as u8;
                px[2] = ((c + 409 * e) >> 8).clamp(0, 255) as u8;
                px[3] = 255;
            }
        }
    }
}

/// Where each output pixel comes from: a center crop of the frame to the output's aspect,
/// scaled to it (16.16 fixed point steps).
struct Map {
    x0: usize,
    y0: usize,
    step_x: usize,
    step_y: usize,
    /// Last output column, when mirrored.
    mirror: Option<usize>,
}

impl Map {
    fn new(f: &Frame, dw: usize, dh: usize, mirror: bool) -> Map {
        let (sw, sh) = (f.width as usize, f.height as usize);
        let (dw, dh) = (dw.max(1), dh.max(1));
        let (cw, ch) = if sw * dh > sh * dw {
            (sh * dw / dh, sh)
        } else {
            (sw, sw * dh / dw)
        };
        Map {
            x0: (sw - cw) / 2,
            y0: (sh - ch) / 2,
            step_x: (cw << 16) / dw,
            step_y: (ch << 16) / dh,
            mirror: mirror.then_some(dw - 1),
        }
    }

    fn row(&self, r: usize) -> usize {
        self.y0 + ((r * self.step_y) >> 16)
    }

    fn col(&self, x: usize) -> usize {
        let x = self.mirror.map_or(x, |last| last - x);
        self.x0 + ((x * self.step_x) >> 16)
    }
}

/// Draws the stand-in camera's picture into `frame` (already sized): dark gray with a lighter
/// camera shape in the middle, no text.
pub(crate) fn placeholder(frame: &mut Frame) {
    let (w, h) = (frame.width as usize, frame.height as usize);
    let (y, u, v, _) = frame.planes_mut();
    u.fill(128);
    v.fill(128);
    // Luma of RGB 48 (background) and 96 (the shape).
    const BACK: u8 = 57;
    const SHAPE: u8 = 98;
    let s = w.min(h) as i64;
    let (cx, cy) = (w as i64 / 2, h as i64 / 2);
    // Body: a 0.5s x 0.34s box; lens: a ring of radius 0.12s..0.08s; a small top bump.
    let (bw, bh) = (s / 4, s * 17 / 100);
    let (outer, inner) = (s * 12 / 100, s * 8 / 100);
    for r in 0..h {
        let dy = r as i64 - cy;
        let row = &mut y[r * w..][..w];
        for (x, px) in row.iter_mut().enumerate() {
            let dx = x as i64 - cx;
            let d2 = dx * dx + dy * dy;
            let body = dx.abs() <= bw && dy.abs() <= bh && !(d2 < outer * outer);
            let bump = dx.abs() <= s / 12 && dy < -bh && dy >= -bh - s / 20;
            let lens = d2 < inner * inner;
            *px = if body || bump || lens { SHAPE } else { BACK };
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn frame(w: u32, h: u32) -> Frame {
        let mut f = Frame::default();
        f.resize(w, h);
        f
    }

    #[test]
    fn packed_and_planar_sources_agree() {
        // 4x2: a red, a green, a blue and a white column pair... as YUY2 and as RGB.
        let mut rgb = Vec::new();
        for _ in 0..2 {
            for px in [[255u8, 0, 0], [255, 0, 0], [0, 0, 255], [0, 0, 255]] {
                rgb.extend_from_slice(&px);
            }
        }
        let mut a = frame(4, 2);
        assert!(a.fill(Layout::Rgb, &rgb, 0));
        let (y, u, v, _) = a.planes();
        assert_eq!(y, [82, 82, 41, 41, 82, 82, 41, 41]);
        assert_eq!((u, v), (&[90u8, 240][..], &[240u8, 110][..]));
        // The same frame as YUY2 and UYVY.
        let yuy2 = [82, 90, 82, 240, 41, 240, 41, 110];
        let yuy2: Vec<u8> = yuy2.iter().chain(yuy2.iter()).copied().collect();
        let mut b = frame(4, 2);
        assert!(b.fill(Layout::Yuy2, &yuy2, 8));
        assert_eq!(a.data, b.data);
        let uyvy: Vec<u8> = yuy2.chunks(2).flat_map(|p| [p[1], p[0]]).collect();
        let mut c = frame(4, 2);
        assert!(c.fill(Layout::Uyvy, &uyvy, 0));
        assert_eq!(a.data, c.data);
        // NV12 and I420 with padded rows.
        let nv12 = [
            82, 82, 41, 41, 0, 0, 82, 82, 41, 41, 0, 0, 90, 240, 240, 110, 0, 0,
        ];
        let mut d = frame(4, 2);
        assert!(d.fill(Layout::Nv12, &nv12, 6));
        assert_eq!(a.data, d.data);
        let i420 = [
            82, 82, 41, 41, 0, 0, 82, 82, 41, 41, 0, 0, 90, 240, 0, 240, 110, 0,
        ];
        let mut e = frame(4, 2);
        assert!(e.fill(Layout::I420, &i420, 6));
        assert_eq!(a.data, e.data);
        assert!(!e.fill(Layout::I420, &i420[..10], 6));
    }

    #[test]
    fn outputs_crop_scale_and_mirror() {
        let mut f = frame(4, 2);
        let rgb: Vec<u8> = (0..2)
            .flat_map(|_| [[255u8, 0, 0], [255, 0, 0], [0, 0, 255], [0, 0, 255]])
            .flatten()
            .collect();
        f.fill(Layout::Rgb, &rgb, 0);
        let mut bgra = [0u8; 4 * 4 * 2];
        f.to_bgra(&mut bgra, 4, 2, false);
        // Red, then blue (BGRA), within rounding of the round trip.
        assert_eq!(&bgra[..4], &[0, 1, 255, 255]);
        assert!(bgra[8] > 250 && bgra[10] < 5);
        f.to_bgra(&mut bgra, 4, 2, true);
        assert!(bgra[0] > 250 && bgra[2] < 5);
        // A square output keeps the middle columns (red | blue).
        let mut nv21 = [0u8; 2 * 2 * 3 / 2];
        f.to_nv21(&mut nv21, 2, 2);
        assert_eq!(nv21, [82, 41, 82, 41, 240, 90]);
    }

    #[test]
    fn mjpeg_decodes_to_limited_range_i420() {
        if !crate::ffmpeg::codec::decodes(c"mjpeg") {
            eprintln!("skip: no FFmpeg mjpeg decoder");
            return;
        }
        // 32x16, red left half, blue right half, 4:2:2 like a webcam. Regenerate with:
        // ffmpeg -f lavfi -i "color=red:s=16x16[a];color=blue:s=16x16[b];[a][b]hstack"
        //   -frames:v 1 -pix_fmt yuvj422p -q:v 1 red-blue-422.jpg
        let jpeg = include_bytes!("../../tests/fixtures/red-blue-422.jpg");
        let mut decoder = Decoder::live(c"mjpeg").unwrap();
        let mut f = Frame::default();
        for _ in 0..2 {
            assert!(f.fill_jpeg(&mut decoder, jpeg));
            assert_eq!((f.width, f.height), (32, 16));
            let (y, u, v, cw) = f.planes();
            // BT.601 limited range red (82, 90, 240) and blue (41, 240, 110).
            let near = |got: u8, want: u8| got.abs_diff(want) <= 3;
            for r in [0, 15] {
                assert!(near(y[r * 32 + 2], 82) && near(y[r * 32 + 29], 41), "{y:?}");
            }
            for r in [0, 7] {
                let (a, b) = (r * cw + 1, r * cw + 14);
                assert!(near(u[a], 90) && near(v[a], 240), "{u:?} {v:?}");
                assert!(near(u[b], 240) && near(v[b], 110), "{u:?} {v:?}");
            }
        }
        assert!(!f.fill_jpeg(&mut decoder, b"not a jpeg"));
    }

    #[test]
    fn placeholder_has_a_shape() {
        let mut f = frame(64, 48);
        placeholder(&mut f);
        assert_eq!(f.data[0], 57);
        assert_eq!(f.data[24 * 64 + 32], 98);
        assert!(f.data[64 * 48..].iter().all(|&c| c == 128));
    }
}
