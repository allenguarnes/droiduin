//! Nine-patch chunks: the `npTc` chunk aapt2 writes into compiled `.9.png` files (AOSP
//! `Res_png_9patch`, `frameworks/base/libs/androidfw/include/androidfw/ResourceTypes.h`).
//!
//! In the file the chunk is in network byte order. [`find`] parses it into a [`Chunk`];
//! [`Chunk::serialize`] writes the in-memory layout `Bitmap.getNinePatchChunk()` returns, in
//! little-endian (device) order: `i8 wasDeserialized, i8 numXDivs, i8 numYDivs, i8 numColors,
//! u32 xDivsOffset, u32 yDivsOffset, i32 paddingLeft, paddingRight, paddingTop, paddingBottom,
//! u32 colorsOffset`, then the x divs, y divs and colors as 32-bit values.

use std::io::{Cursor, Read, Seek, SeekFrom};

const HEADER: usize = 32;
const PNG_SIGNATURE: [u8; 8] = [0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A];

/// A parsed nine-patch chunk. Divs are `[start, end)` pairs of stretchable pixels.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Chunk {
    pub x_divs: Vec<i32>,
    pub y_divs: Vec<i32>,
    /// Left, right, top, bottom, as in the file.
    pub padding: [i32; 4],
    pub colors: Vec<u32>,
}

/// The `npTc` chunk of PNG `data`, or `None` if it is not a PNG or has no valid chunk.
pub(crate) fn find(data: &[u8]) -> Option<Chunk> {
    find_in(&mut Cursor::new(data))
}

/// [`find`] of the PNG `r` reads from its position: the chunk headers up to the pixels
/// (`IDAT`), skipping their data.
pub(crate) fn find_in(r: &mut (impl Read + Seek)) -> Option<Chunk> {
    let mut head = [0u8; 8];
    r.read_exact(&mut head).ok()?;
    if head != PNG_SIGNATURE {
        return None;
    }
    loop {
        r.read_exact(&mut head).ok()?;
        let len = u32::from_be_bytes(head[..4].try_into().ok()?);
        match &head[4..] {
            b"npTc" => {
                let mut body = Vec::new();
                r.take(u64::from(len)).read_to_end(&mut body).ok()?;
                return if body.len() == len as usize {
                    parse(&body)
                } else {
                    None
                };
            }
            b"IDAT" | b"IEND" => return None,
            // Data, then CRC.
            _ => r.seek(SeekFrom::Current(i64::from(len) + 4)).ok()?,
        };
    }
}

fn be(d: &[u8], at: usize) -> Option<u32> {
    Some(u32::from_be_bytes(d.get(at..at + 4)?.try_into().ok()?))
}

fn parse(d: &[u8]) -> Option<Chunk> {
    let (nx, ny, nc) = (
        *d.get(1)? as usize,
        *d.get(2)? as usize,
        *d.get(3)? as usize,
    );
    if nx % 2 != 0 || ny % 2 != 0 || d.len() < HEADER + 4 * (nx + ny + nc) {
        return None;
    }
    let words = |start: usize, n: usize| -> Option<Vec<u32>> {
        (0..n).map(|k| be(d, start + 4 * k)).collect()
    };
    let to_i32 = |v: Vec<u32>| v.into_iter().map(|x| x as i32).collect::<Vec<_>>();
    let x_divs = to_i32(words(HEADER, nx)?);
    let y_divs = to_i32(words(HEADER + 4 * nx, ny)?);
    let colors = words(HEADER + 4 * (nx + ny), nc)?;
    let padding = [
        be(d, 12)? as i32,
        be(d, 16)? as i32,
        be(d, 20)? as i32,
        be(d, 24)? as i32,
    ];
    Some(Chunk {
        x_divs,
        y_divs,
        padding,
        colors,
    })
}

impl Chunk {
    /// Scales divs and padding for a bitmap decoded at `scale` (AOSP
    /// `BitmapFactory.cpp scaleNinePatchChunk`): rounded, and divs kept strictly increasing.
    pub fn scale(&mut self, scale: f32) {
        for p in &mut self.padding {
            *p = (*p as f32 * scale + 0.5) as i32;
        }
        for divs in [&mut self.x_divs, &mut self.y_divs] {
            for k in 0..divs.len() {
                divs[k] = (divs[k] as f32 * scale + 0.5) as i32;
                if k > 0 && divs[k] <= divs[k - 1] {
                    divs[k] = divs[k - 1] + 1;
                }
            }
        }
    }

    /// The in-memory chunk layout, little-endian (see the module docs).
    pub fn serialize(&self) -> Vec<u8> {
        let (nx, ny) = (self.x_divs.len(), self.y_divs.len());
        let mut out = Vec::with_capacity(HEADER + 4 * (nx + ny + self.colors.len()));
        // Deserialized, as AOSP's decoder leaves it: Chromium takes no chunk that isn't.
        out.extend([1, nx as u8, ny as u8, self.colors.len() as u8]);
        let x_off = HEADER as u32;
        let y_off = x_off + 4 * nx as u32;
        let c_off = y_off + 4 * ny as u32;
        out.extend(x_off.to_le_bytes());
        out.extend(y_off.to_le_bytes());
        for p in self.padding {
            out.extend(p.to_le_bytes());
        }
        out.extend(c_off.to_le_bytes());
        for v in self.x_divs.iter().chain(&self.y_divs) {
            out.extend(v.to_le_bytes());
        }
        for c in &self.colors {
            out.extend(c.to_le_bytes());
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A PNG-shaped byte string with one `npTc` chunk (CRCs are not checked).
    fn png_with_chunk(x: &[i32], y: &[i32], padding: [i32; 4]) -> Vec<u8> {
        let mut body = vec![0, x.len() as u8, y.len() as u8, 1];
        body.extend([0; 8]);
        for p in padding {
            body.extend(p.to_be_bytes());
        }
        body.extend([0; 4]);
        for v in x.iter().chain(y) {
            body.extend(v.to_be_bytes());
        }
        body.extend(1u32.to_be_bytes());
        let mut png = PNG_SIGNATURE.to_vec();
        png.extend(13u32.to_be_bytes());
        png.extend(b"IHDR");
        png.extend([0; 13 + 4]);
        png.extend((body.len() as u32).to_be_bytes());
        png.extend(b"npTc");
        png.extend(&body);
        png.extend([0; 4]);
        png
    }

    #[test]
    fn parse_scale_serialize() {
        let png = png_with_chunk(&[2, 5], &[3, 4], [1, 2, 3, 4]);
        let mut c = find(&png).expect("chunk");
        assert_eq!(c.x_divs, [2, 5]);
        assert_eq!(c.y_divs, [3, 4]);
        assert_eq!(c.padding, [1, 2, 3, 4]);
        assert_eq!(c.colors, [1]);
        c.scale(2.0);
        assert_eq!(
            (c.x_divs.as_slice(), c.padding),
            (&[4, 10][..], [2, 4, 6, 8])
        );
        c.y_divs = vec![1, 1];
        c.scale(1.0);
        assert_eq!(c.y_divs, [1, 2], "divs stay strictly increasing");
        let s = c.serialize();
        assert_eq!(s.len(), 32 + 4 * 5);
        assert_eq!(&s[..4], &[1, 2, 2, 1]);
        assert_eq!(i32::from_le_bytes(s[12..16].try_into().unwrap()), 2);
        assert_eq!(i32::from_le_bytes(s[32..36].try_into().unwrap()), 4);
    }

    #[test]
    fn rejects_non_ninepatch() {
        assert_eq!(find(b"not a png"), None);
        let mut png = png_with_chunk(&[1], &[], [0; 4]);
        assert_eq!(find(&png), None, "odd div count");
        png.truncate(40);
        assert_eq!(find(&png), None);
    }
}
