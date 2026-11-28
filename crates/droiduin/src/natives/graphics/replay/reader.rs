//! The op buffer's record format: little-endian 32-bit words (ints, floats, bools), rects,
//! points, matrices, padded byte runs and path records (`Path.write`). Every read is bounds-
//! and range-checked; a failure is [`Bad`], which the replay turns into `Malformed`.

use skia_safe::{
    Matrix, Path, PathBuilder, PathDirection, PathFillType, Point, RRect, Rect, Vector,
};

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
    // Android's Path.addRoundRect/addOval build an SkPath flagged as a round rect (SkPathRef's
    // fIsRRect/fIsOval), so Skia clips and draws it as one (SkCanvas::clipPath/drawPath →
    // clipRRect/drawRRect: smooth analytic arcs on the GPU). Our Java Path keeps only the
    // verbs: give the same shape that flag back, built as SkPath::addRRect/addOval build it
    // (their default start points, so dashes start where Android's do).
    let shape = rrect_shape(
        verbs,
        &mut Reader {
            buf: rd.buf,
            pos: coords_start,
        },
    );
    Ok(match shape {
        Some((rrect, dir)) => {
            // SkPath::addOval(oval, dir) starts at index 1 (right middle); addRRect of an oval
            // would start at 3.
            let mut path = if rrect.is_oval() {
                Path::oval_with_start_index(rrect.rect(), dir, 1)
            } else {
                Path::rrect(rrect, dir)
            };
            path.set_fill_type(fill);
            path
        }
        None => b.detach(),
    })
}

/// The round rect (or oval) a path record is when its verbs are exactly what `Path.addRoundRect`
/// or `Path.addOval` lower one to, as SkPath::addRRect/addOval do: one contour of four quarter
/// conics (weight √2/2) around the bounds' four corners in turn, joined by lines along the
/// edges; with the direction it goes round.
fn rrect_shape(verbs: &[u8], rd: &mut Reader) -> Option<(RRect, PathDirection)> {
    const MOVE: u8 = 0;
    const LINE: u8 = 1;
    const CONIC: u8 = 3;
    const CLOSE: u8 = 5;
    let (&first, rest) = verbs.split_first()?;
    let (&last, middle) = rest.split_last()?;
    if first != MOVE || last != CLOSE || !(4..=8).contains(&middle.len()) {
        return None;
    }
    let start = rd.point().ok()?;
    let mut cur = start;
    // Each conic's start, control point and end; then each line or the closing edge.
    let mut conics = [[Point::default(); 3]; 4];
    let mut n_conics = 0;
    let mut edges = [[Point::default(); 2]; 5];
    let mut n_edges = 0;
    let mut bounds = Rect::new(start.x, start.y, start.x, start.y);
    for &v in middle {
        match v {
            LINE if n_edges < 4 => {
                let p = rd.point().ok()?;
                edges[n_edges] = [cur, p];
                n_edges += 1;
                cur = p;
            }
            CONIC if n_conics < 4 => {
                let (c, p, w) = (rd.point().ok()?, rd.point().ok()?, rd.f().ok()?);
                if w != std::f32::consts::FRAC_1_SQRT_2 {
                    return None;
                }
                conics[n_conics] = [cur, c, p];
                n_conics += 1;
                // The control points are the corners (Rect::join skips points: empty rects).
                bounds.left = bounds.left.min(c.x);
                bounds.top = bounds.top.min(c.y);
                bounds.right = bounds.right.max(c.x);
                bounds.bottom = bounds.bottom.max(c.y);
                cur = p;
            }
            _ => return None,
        }
    }
    if n_conics != 4 {
        return None;
    }
    edges[n_edges] = [cur, start];
    n_edges += 1;
    if bounds.is_empty() {
        return None;
    }
    let Rect {
        left: l,
        top: t,
        right: r,
        bottom: b,
    } = bounds;
    // Every straight segment runs along an edge of the bounds.
    for [p, q] in &edges[..n_edges] {
        let vertical = p.x == q.x && (p.x == l || p.x == r);
        let horizontal = p.y == q.y && (p.y == t || p.y == b);
        if !vertical && !horizontal {
            return None;
        }
    }
    // SkRRect's radii order: upper left, upper right, lower right, lower left.
    let corners = [(l, t), (r, t), (r, b), (l, b)];
    let mut radii = [Vector::default(); 4];
    let mut order = [0; 4];
    let inside = |p: Point| p.x >= l && p.x <= r && p.y >= t && p.y <= b;
    for (k, [p, c, q]) in conics.into_iter().enumerate() {
        if !inside(p) || !inside(q) {
            return None;
        }
        let i = corners.iter().position(|&(x, y)| c.x == x && c.y == y)?;
        order[k] = i;
        // One end on the corner's horizontal edge (x radius), the other on its vertical one.
        let (on_h, on_v) = if p.y == c.y && q.x == c.x {
            (p, q)
        } else if q.y == c.y && p.x == c.x {
            (q, p)
        } else {
            return None;
        };
        radii[i] = Vector::new((on_h.x - c.x).abs(), (on_v.y - c.y).abs());
    }
    // The corners in turn, clockwise or counterclockwise (each once).
    let step = (order[1] + 4 - order[0]) % 4;
    if (step != 1 && step != 3) || (1..4).any(|k| (order[k] + 4 - order[k - 1]) % 4 != step) {
        return None;
    }
    let dir = if step == 1 {
        PathDirection::CW
    } else {
        PathDirection::CCW
    };
    // Radii that overlap would be scaled down by SkRRect: another shape than the verbs.
    let (w, h) = (r - l, b - t);
    if radii[0].x + radii[1].x > w
        || radii[3].x + radii[2].x > w
        || radii[0].y + radii[3].y > h
        || radii[1].y + radii[2].y > h
    {
        return None;
    }
    Some((RRect::new_rect_radii(bounds, &radii), dir))
}
