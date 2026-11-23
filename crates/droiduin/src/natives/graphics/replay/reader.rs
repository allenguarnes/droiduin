//! The op buffer's record format: little-endian 32-bit words (ints, floats, bools), rects,
//! points, matrices, padded byte runs and path records (`Path.write`). Every read is bounds-
//! and range-checked; a failure is [`Bad`], which the replay turns into `Malformed`.

use skia_safe::{Matrix, Path, PathBuilder, PathFillType, Point, Rect};

/// A decode failure inside the current op; the replay turns it into `Malformed`.
pub(super) struct Bad;

pub(super) type R<T> = Result<T, Bad>;

pub(super) struct Reader<'a> {
    pub(super) buf: &'a [u8],
    pub(super) pos: usize,
}

impl<'a> Reader<'a> {
    fn word(&mut self) -> R<[u8; 4]> {
        let w = self.buf.get(self.pos..self.pos + 4).ok_or(Bad)?;
        self.pos += 4;
        Ok([w[0], w[1], w[2], w[3]])
    }

    pub(super) fn i(&mut self) -> R<i32> {
        self.word().map(i32::from_le_bytes)
    }

    pub(super) fn f(&mut self) -> R<f32> {
        self.word().map(f32::from_le_bytes)
    }

    pub(super) fn bool(&mut self) -> R<bool> {
        match self.i()? {
            0 => Ok(false),
            1 => Ok(true),
            _ => Err(Bad),
        }
    }

    pub(super) fn rect(&mut self) -> R<Rect> {
        Ok(Rect::new(self.f()?, self.f()?, self.f()?, self.f()?))
    }

    pub(super) fn point(&mut self) -> R<Point> {
        Ok(Point::new(self.f()?, self.f()?))
    }

    pub(super) fn matrix(&mut self) -> R<Matrix> {
        let mut v = [0.0; 9];
        for x in &mut v {
            *x = self.f()?;
        }
        Ok(Matrix::new_all(
            v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8],
        ))
    }

    /// A count of `elem`-byte items that must fit in the rest of the buffer.
    pub(super) fn count(&mut self, elem: usize) -> R<usize> {
        let n = usize::try_from(self.i()?).map_err(|_| Bad)?;
        if n.checked_mul(elem).ok_or(Bad)? > self.buf.len() - self.pos {
            return Err(Bad);
        }
        Ok(n)
    }

    /// `n` bytes, then padding to 4.
    pub(super) fn bytes(&mut self, n: usize) -> R<&'a [u8]> {
        let padded = n.checked_add(3).ok_or(Bad)? & !3;
        let end = self.pos.checked_add(padded).ok_or(Bad)?;
        let b = self.buf.get(self.pos..end).ok_or(Bad)?;
        self.pos = end;
        Ok(&b[..n])
    }
}

pub(super) fn pick<T: Copy>(table: &[T], i: i32) -> R<T> {
    usize::try_from(i)
        .ok()
        .and_then(|i| table.get(i))
        .copied()
        .ok_or(Bad)
}

/// Decodes two path records (`Path.write`) written back to back, as `Path.op` sends them.
pub(in super::super) fn read_two_paths(buf: &[u8]) -> Option<(Path, Path)> {
    let mut rd = Reader { buf, pos: 0 };
    let a = read_path(&mut rd).ok()?;
    let b = read_path(&mut rd).ok()?;
    (rd.pos == buf.len()).then_some((a, b))
}

/// Decodes one path record (`Path.write`), as `Path.isConvex` sends it.
pub(in super::super) fn read_one_path(buf: &[u8]) -> Option<Path> {
    let mut rd = Reader { buf, pos: 0 };
    let path = read_path(&mut rd).ok()?;
    (rd.pos == buf.len()).then_some(path)
}

/// Decodes a path record (`Path.write`).
pub(super) fn read_path(rd: &mut Reader) -> R<Path> {
    let fill = pick(
        &[
            PathFillType::Winding,
            PathFillType::EvenOdd,
            PathFillType::InverseWinding,
            PathFillType::InverseEvenOdd,
        ],
        rd.i()?,
    )?;
    let n_verbs = rd.count(1)?;
    let n_coords = rd.i()?;
    let verbs = rd.bytes(n_verbs)?;
    let coords_start = rd.pos;
    let mut b = PathBuilder::new();
    b.set_fill_type(fill);
    for &v in verbs {
        match v {
            0 => {
                b.move_to(rd.point()?);
            }
            1 => {
                b.line_to(rd.point()?);
            }
            2 => {
                let (p1, p2) = (rd.point()?, rd.point()?);
                b.quad_to(p1, p2);
            }
            3 => {
                let (p1, p2, w) = (rd.point()?, rd.point()?, rd.f()?);
                b.conic_to(p1, p2, w);
            }
            4 => {
                let (p1, p2, p3) = (rd.point()?, rd.point()?, rd.point()?);
                b.cubic_to(p1, p2, p3);
            }
            5 => {
                b.close();
            }
            _ => return Err(Bad),
        }
    }
    if i64::from(n_coords) * 4 != (rd.pos - coords_start) as i64 {
        return Err(Bad);
    }
    Ok(b.detach())
}
