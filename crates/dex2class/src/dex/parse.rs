//! Dex file parser: a bounds-checked little-endian reader, the header and index
//! tables, `map_list` sections (call sites, method handles), class data, code
//! items with try/catch tables, annotation directories, and encoded values.
//!
//! Format reference: AOSP `art/libdexfile/dex/dex_file.h` and
//! <https://source.android.com/docs/core/runtime/dex-format>.

use std::collections::HashMap;

use super::{
    Annotation, ClassDef, Code, Dex, EncodedAnnotation, EncodedValue, Field, FieldRef, Method,
    MethodHandle, MethodRef, Proto, Try,
};
use crate::{Error, Result};

/// Parses a complete dex file; see [`Dex::parse`].
pub(super) fn parse(data: &[u8]) -> Result<Dex> {
    let h = Reader { data, pos: 0 };
    let magic = h.at(0)?.bytes(8)?;
    if &magic[..4] != b"dex\n" || magic[7] != 0 || !magic[4..7].iter().all(u8::is_ascii_digit) {
        return Err(err("bad dex magic"));
    }
    let version = magic[4..7]
        .iter()
        .fold(0, |v, d| v * 10 + (d - b'0') as u32);
    if !(35..=41).contains(&version) {
        return Err(err(format!("unsupported dex version {version:03}")));
    }
    let hu = |off: usize| h.at(off)?.u32();
    if hu(40)? != 0x1234_5678 {
        return Err(err(
            "unsupported endian tag (only little-endian dex is supported)",
        ));
    }
    let file_size = hu(32)? as usize;
    if version >= 41 {
        // Container format: several dex files may share one buffer. We take a lone dex only.
        let (container_size, header_offset) = (hu(0x70)? as usize, hu(0x74)?);
        if header_offset != 0 || container_size != file_size {
            return Err(err(
                "dex 041 container with more than one dex is not supported",
            ));
        }
    }
    let data = data
        .get(..file_size)
        .ok_or_else(|| err("file_size exceeds input"))?;
    let r = Reader { data, pos: 0 };
    let mut p = Parser {
        r,
        dex: Dex {
            version,
            ..Dex::default()
        },
    };

    let table = |count_at: usize, item: usize| -> Result<(usize, Reader<'_>)> {
        let count = r.at(count_at)?.u32()? as usize;
        let off = r.at(count_at + 4)?.u32()?;
        let rd = if count == 0 {
            r.at(0)?
        } else {
            r.at(off as usize)?
        };
        count
            .checked_mul(item)
            .and_then(|n| rd.pos.checked_add(n))
            .filter(|&end| end <= data.len())
            .ok_or_else(|| err(format!("table at header {count_at:#x} out of bounds")))?;
        Ok((count, rd))
    };

    let (n, mut t) = table(0x38, 4)?;
    p.dex.strings.reserve_exact(n);
    for _ in 0..n {
        let mut s = r.at(t.u32()? as usize)?;
        s.uleb()?; // utf16_size
        let rest = &data[s.pos..];
        let len = rest
            .iter()
            .position(|&b| b == 0)
            .ok_or_else(|| err("unterminated string"))?;
        p.dex.strings.push(rest[..len].to_vec());
    }
    let (n, mut t) = table(0x40, 4)?;
    p.dex.types.reserve_exact(n);
    for _ in 0..n {
        let s = p.string(t.u32()?)?;
        p.dex.types.push(s);
    }
    let (n, mut t) = table(0x48, 12)?;
    p.dex.protos.reserve_exact(n);
    for _ in 0..n {
        let shorty = p.string(t.u32()?)?;
        let return_type = p.ty(t.u32()?)?;
        let params = p.type_list(t.u32()?)?;
        p.dex.protos.push(Proto {
            shorty,
            return_type,
            params,
        });
    }
    let (n, mut t) = table(0x50, 8)?;
    p.dex.fields.reserve_exact(n);
    for _ in 0..n {
        let class = p.ty(t.u16()? as u32)?;
        let ty = p.ty(t.u16()? as u32)?;
        let name = p.string(t.u32()?)?;
        p.dex.fields.push(FieldRef { class, ty, name });
    }
    let (n, mut t) = table(0x58, 8)?;
    p.dex.methods.reserve_exact(n);
    for _ in 0..n {
        let class = p.ty(t.u16()? as u32)?;
        let proto = check(t.u16()? as u32, p.dex.protos.len(), "proto")?;
        let name = p.string(t.u32()?)?;
        p.dex.methods.push(MethodRef { class, proto, name });
    }

    // call_site and method_handle sections are only reachable through map_list.
    let map_off = hu(0x34)?;
    let (mut handles, mut sites) = (None, None);
    if map_off != 0 {
        let mut m = r.at(map_off as usize)?;
        for _ in 0..m.u32()? {
            let (kind, _, size, off) = (m.u16()?, m.u16()?, m.u32()?, m.u32()?);
            match kind {
                0x0007 => sites = Some((size, off)),
                0x0008 => handles = Some((size, off)),
                _ => {}
            }
        }
    }
    if let Some((size, off)) = handles {
        let mut t = r.at(off as usize)?;
        for _ in 0..size {
            let (kind, _, target, _) = (t.u16()?, t.u16()?, t.u16()? as u32, t.u16()?);
            let target = match kind {
                0..=3 => check(target, p.dex.fields.len(), "field")?,
                4..=8 => check(target, p.dex.methods.len(), "method")?,
                _ => return Err(err(format!("bad method handle type {kind}"))),
            };
            p.dex.method_handles.push(MethodHandle { kind, target });
        }
    }
    if let Some((size, off)) = sites {
        let mut t = r.at(off as usize)?;
        for _ in 0..size {
            let a = p.encoded_array_at(t.u32()?)?;
            p.dex.call_sites.push(a);
        }
    }

    let (n, mut t) = table(0x60, 32)?;
    p.dex.classes.reserve_exact(n);
    for _ in 0..n {
        let c = p.class_def(&mut t)?;
        p.dex.classes.push(c);
    }
    Ok(p.dex)
}

const NO_INDEX: u32 = 0xffff_ffff;

pub(super) fn err(msg: impl Into<String>) -> Error {
    Error(format!("dex: {}", msg.into()))
}

fn check(idx: u32, len: usize, what: &str) -> Result<u32> {
    if (idx as usize) < len {
        Ok(idx)
    } else {
        Err(err(format!(
            "{what} index {idx} out of range (count {len})"
        )))
    }
}

/// Bounds-checked little-endian cursor.
#[derive(Clone, Copy)]
pub(super) struct Reader<'a> {
    pub(super) data: &'a [u8],
    pub(super) pos: usize,
}

impl<'a> Reader<'a> {
    pub(super) fn at(self, off: usize) -> Result<Reader<'a>> {
        if off > self.data.len() {
            return Err(err(format!("offset {off:#x} out of bounds")));
        }
        Ok(Reader {
            data: self.data,
            pos: off,
        })
    }

    pub(super) fn bytes(&mut self, n: usize) -> Result<&'a [u8]> {
        let b = self
            .pos
            .checked_add(n)
            .and_then(|end| self.data.get(self.pos..end))
            .ok_or_else(|| {
                err(format!(
                    "read of {n} bytes at {:#x} out of bounds",
                    self.pos
                ))
            })?;
        self.pos += n;
        Ok(b)
    }

    /// Capacity hint for `n` items read from here: `n`, capped by the bytes left
    /// (every item takes at least one), so a corrupt count stays bounded by the input.
    fn cap(&self, n: u32) -> usize {
        (n as usize).min(self.data.len() - self.pos)
    }

    fn u8(&mut self) -> Result<u8> {
        Ok(self.bytes(1)?[0])
    }

    pub(super) fn u16(&mut self) -> Result<u16> {
        Ok(u16::from_le_bytes(self.bytes(2)?.try_into().unwrap()))
    }

    pub(super) fn u32(&mut self) -> Result<u32> {
        Ok(u32::from_le_bytes(self.bytes(4)?.try_into().unwrap()))
    }

    pub(super) fn uleb(&mut self) -> Result<u32> {
        let mut v = 0u32;
        for i in 0..5 {
            let b = self.u8()?;
            v |= ((b & 0x7f) as u32) << (7 * i);
            if b & 0x80 == 0 {
                return Ok(v);
            }
        }
        Err(err("uleb128 longer than 5 bytes"))
    }

    fn sleb(&mut self) -> Result<i32> {
        let mut v = 0u32;
        for i in 0..5 {
            let b = self.u8()?;
            v |= ((b & 0x7f) as u32) << (7 * i);
            if b & 0x80 == 0 {
                let shift = 32u32.saturating_sub(7 * (i + 1));
                return Ok(((v << shift) as i32) >> shift);
            }
        }
        Err(err("sleb128 longer than 5 bytes"))
    }
}

struct Parser<'a> {
    r: Reader<'a>,
    dex: Dex,
}

/// Annotations of one class, keyed by field or method index.
#[derive(Default)]
struct AnnotationsDir {
    class: Vec<Annotation>,
    fields: HashMap<u32, Vec<Annotation>>,
    methods: HashMap<u32, Vec<Annotation>>,
    params: HashMap<u32, Vec<Vec<Annotation>>>,
}

/// Removes and returns the annotations of `idx`. Skips hashing when the map is
/// empty, the common case for members of a class with few annotations.
fn take<T: Default>(map: &mut HashMap<u32, T>, idx: u32) -> T {
    if map.is_empty() {
        return T::default();
    }
    map.remove(&idx).unwrap_or_default()
}

/// Nesting limit for encoded values, so hostile input cannot overflow the stack.
const MAX_DEPTH: u32 = 64;

impl Parser<'_> {
    fn string(&self, i: u32) -> Result<u32> {
        check(i, self.dex.strings.len(), "string")
    }

    fn ty(&self, i: u32) -> Result<u32> {
        check(i, self.dex.types.len(), "type")
    }

    fn opt(&self, i: u32, f: fn(&Self, u32) -> Result<u32>) -> Result<Option<u32>> {
        if i == NO_INDEX {
            Ok(None)
        } else {
            f(self, i).map(Some)
        }
    }

    fn type_list(&self, off: u32) -> Result<Vec<u32>> {
        if off == 0 {
            return Ok(Vec::new());
        }
        let mut r = self.r.at(off as usize)?;
        let n = r.u32()?;
        let mut out = Vec::with_capacity(r.cap(n));
        for _ in 0..n {
            out.push(self.ty(r.u16()? as u32)?);
        }
        Ok(out)
    }

    fn class_def(&self, t: &mut Reader) -> Result<ClassDef> {
        let ty = self.ty(t.u32()?)?;
        let access = t.u32()?;
        let superclass = self.opt(t.u32()?, Self::ty)?;
        let interfaces = self.type_list(t.u32()?)?;
        let source_file = self.opt(t.u32()?, Self::string)?;
        let mut dir = self.annotations_dir(t.u32()?)?;
        let class_data_off = t.u32()?;
        let static_values = self.encoded_array_at(t.u32()?)?;
        let mut c = ClassDef {
            ty,
            access,
            superclass,
            interfaces,
            source_file,
            annotations: std::mem::take(&mut dir.class),
            static_values,
            ..ClassDef::default()
        };
        if class_data_off != 0 {
            let mut r = self.r.at(class_data_off as usize)?;
            let counts = [r.uleb()?, r.uleb()?, r.uleb()?, r.uleb()?];
            c.static_fields = self.fields(&mut r, counts[0], &mut dir)?;
            c.instance_fields = self.fields(&mut r, counts[1], &mut dir)?;
            c.direct_methods = self.methods(&mut r, counts[2], &mut dir)?;
            c.virtual_methods = self.methods(&mut r, counts[3], &mut dir)?;
        }
        if c.static_values.len() > c.static_fields.len() {
            return Err(err(format!(
                "class {ty}: more static values than static fields"
            )));
        }
        Ok(c)
    }

    fn fields(&self, r: &mut Reader, n: u32, dir: &mut AnnotationsDir) -> Result<Vec<Field>> {
        let mut idx = 0u32;
        let mut out = Vec::with_capacity(r.cap(n));
        for _ in 0..n {
            idx = idx
                .checked_add(r.uleb()?)
                .ok_or_else(|| err("field index overflow"))?;
            let field = check(idx, self.dex.fields.len(), "field")?;
            let access = r.uleb()?;
            let annotations = take(&mut dir.fields, field);
            out.push(Field {
                field,
                access,
                annotations,
            });
        }
        Ok(out)
    }

    fn methods(&self, r: &mut Reader, n: u32, dir: &mut AnnotationsDir) -> Result<Vec<Method>> {
        let mut idx = 0u32;
        let mut out = Vec::with_capacity(r.cap(n));
        for _ in 0..n {
            idx = idx
                .checked_add(r.uleb()?)
                .ok_or_else(|| err("method index overflow"))?;
            let method = check(idx, self.dex.methods.len(), "method")?;
            let access = r.uleb()?;
            let code_off = r.uleb()?;
            let code = if code_off == 0 {
                None
            } else {
                Some(self.code(code_off)?)
            };
            out.push(Method {
                method,
                access,
                code,
                annotations: take(&mut dir.methods, method),
                param_annotations: take(&mut dir.params, method),
            });
        }
        Ok(out)
    }

    fn code(&self, off: u32) -> Result<Code> {
        let mut r = self.r.at(off as usize)?;
        let (registers, ins, outs, tries_size) = (r.u16()?, r.u16()?, r.u16()?, r.u16()?);
        r.u32()?; // debug_info_off
        let n = r.u32()? as usize;
        if ins > registers {
            return Err(err(format!("code at {off:#x}: ins_size > registers_size")));
        }
        let bytes = n.checked_mul(2).ok_or_else(|| err("insns_size overflow"))?;
        let insns: Vec<u16> = r
            .bytes(bytes)?
            .as_chunks::<2>()
            .0
            .iter()
            .map(|c| u16::from_le_bytes([c[0], c[1]]))
            .collect();
        let mut tries = Vec::with_capacity(tries_size as usize);
        if tries_size > 0 {
            if n % 2 == 1 {
                r.u16()?; // padding
            }
            let handlers = r.at(r.pos + tries_size as usize * 8)?;
            let addr = |a: u32| {
                if (a as usize) < n {
                    Ok(a)
                } else {
                    Err(err(format!("code at {off:#x}: address {a} out of range")))
                }
            };
            for _ in 0..tries_size {
                let start = r.u32()?;
                let end = start
                    .checked_add(r.u16()? as u32)
                    .filter(|&e| e as usize <= n && start as usize <= n)
                    .ok_or_else(|| err(format!("code at {off:#x}: try range out of bounds")))?;
                let mut h = handlers.at(handlers.pos + r.u16()? as usize)?;
                let size = h.sleb()?;
                let mut catches = Vec::with_capacity(h.cap(size.unsigned_abs()));
                for _ in 0..size.unsigned_abs() {
                    let ty = self.ty(h.uleb()?)?;
                    catches.push((ty, addr(h.uleb()?)?));
                }
                let catch_all = if size <= 0 {
                    Some(addr(h.uleb()?)?)
                } else {
                    None
                };
                tries.push(Try {
                    start,
                    end,
                    catches,
                    catch_all,
                });
            }
        }
        Ok(Code {
            registers,
            ins,
            outs,
            insns,
            tries,
        })
    }

    fn annotations_dir(&self, off: u32) -> Result<AnnotationsDir> {
        let mut d = AnnotationsDir::default();
        if off == 0 {
            return Ok(d);
        }
        let mut r = self.r.at(off as usize)?;
        d.class = self.annotation_set(r.u32()?)?;
        let (nf, nm, np) = (r.u32()?, r.u32()?, r.u32()?);
        for _ in 0..nf {
            let i = check(r.u32()?, self.dex.fields.len(), "field")?;
            d.fields.insert(i, self.annotation_set(r.u32()?)?);
        }
        for _ in 0..nm {
            let i = check(r.u32()?, self.dex.methods.len(), "method")?;
            d.methods.insert(i, self.annotation_set(r.u32()?)?);
        }
        for _ in 0..np {
            let i = check(r.u32()?, self.dex.methods.len(), "method")?;
            let mut l = self.r.at(r.u32()? as usize)?;
            let sets = (0..l.u32()?)
                .map(|_| self.annotation_set(l.u32()?))
                .collect::<Result<_>>()?;
            d.params.insert(i, sets);
        }
        Ok(d)
    }

    fn annotation_set(&self, off: u32) -> Result<Vec<Annotation>> {
        if off == 0 {
            return Ok(Vec::new());
        }
        let mut r = self.r.at(off as usize)?;
        (0..r.u32()?)
            .map(|_| {
                let mut a = self.r.at(r.u32()? as usize)?;
                let visibility = a.u8()?;
                if visibility > 2 {
                    return Err(err(format!("bad annotation visibility {visibility}")));
                }
                Ok(Annotation {
                    visibility,
                    annotation: self.encoded_annotation(&mut a, 0)?,
                })
            })
            .collect()
    }

    fn encoded_array_at(&self, off: u32) -> Result<Vec<EncodedValue>> {
        if off == 0 {
            return Ok(Vec::new());
        }
        self.encoded_array(&mut self.r.at(off as usize)?, 0)
    }

    fn encoded_array(&self, r: &mut Reader, depth: u32) -> Result<Vec<EncodedValue>> {
        (0..r.uleb()?)
            .map(|_| self.encoded_value(r, depth + 1))
            .collect()
    }

    fn encoded_annotation(&self, r: &mut Reader, depth: u32) -> Result<EncodedAnnotation> {
        let ty = self.ty(r.uleb()?)?;
        let elements = (0..r.uleb()?)
            .map(|_| Ok((self.string(r.uleb()?)?, self.encoded_value(r, depth + 1)?)))
            .collect::<Result<_>>()?;
        Ok(EncodedAnnotation { ty, elements })
    }

    fn encoded_value(&self, r: &mut Reader, depth: u32) -> Result<EncodedValue> {
        if depth > MAX_DEPTH {
            return Err(err("encoded value nested too deeply"));
        }
        let b = r.u8()?;
        let (ty, arg) = (b & 0x1f, (b >> 5) as usize);
        // Reads arg+1 little-endian bytes, at most `max`, zero-extended.
        let mut raw = |max: usize| -> Result<(u64, usize)> {
            let n = arg + 1;
            if n > max {
                return Err(err(format!("encoded value {ty:#x} has size {n} > {max}")));
            }
            let v = r
                .bytes(n)?
                .iter()
                .rev()
                .fold(0u64, |v, &x| v << 8 | x as u64);
            Ok((v, n))
        };
        let sext = |(v, n): (u64, usize)| ((v << (64 - 8 * n)) as i64) >> (64 - 8 * n);
        let mut idx = |max: usize, len: usize, what: &str| check(raw(max)?.0 as u32, len, what);
        let d = &self.dex;
        use EncodedValue as V;
        Ok(match ty {
            0x00 => V::Byte(sext(raw(1)?) as i8),
            0x02 => V::Short(sext(raw(2)?) as i16),
            0x03 => V::Char(raw(2)?.0 as u16),
            0x04 => V::Int(sext(raw(4)?) as i32),
            0x06 => V::Long(sext(raw(8)?)),
            // Floats store the high-order bytes: zero-extend to the right.
            0x10 => {
                let (v, n) = raw(4)?;
                V::Float(f32::from_bits((v << (8 * (4 - n))) as u32))
            }
            0x11 => {
                let (v, n) = raw(8)?;
                V::Double(f64::from_bits(v << (8 * (8 - n))))
            }
            0x15 => V::MethodType(idx(4, d.protos.len(), "proto")?),
            0x16 => V::MethodHandle(idx(4, d.method_handles.len(), "method handle")?),
            0x17 => V::String(idx(4, d.strings.len(), "string")?),
            0x18 => V::Type(idx(4, d.types.len(), "type")?),
            0x19 => V::Field(idx(4, d.fields.len(), "field")?),
            0x1a => V::Method(idx(4, d.methods.len(), "method")?),
            0x1b => V::Enum(idx(4, d.fields.len(), "field")?),
            0x1c if arg == 0 => V::Array(self.encoded_array(r, depth)?),
            0x1d if arg == 0 => V::Annotation(self.encoded_annotation(r, depth)?),
            0x1e if arg == 0 => V::Null,
            0x1f if arg <= 1 => V::Boolean(arg == 1),
            _ => return Err(err(format!("bad encoded value byte {b:#04x}"))),
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn leb128() {
        let mut r = Reader {
            data: &[0x7f, 0x80, 0x7f, 0xff, 0xff, 0xff, 0xff, 0x0f],
            pos: 0,
        };
        assert_eq!(r.sleb().unwrap(), -1);
        assert_eq!(r.sleb().unwrap(), -128);
        assert_eq!(r.uleb().unwrap(), u32::MAX);
        assert!(
            Reader {
                data: &[0x80; 5],
                pos: 0
            }
            .uleb()
            .is_err()
        );
    }

    #[test]
    fn garbage_is_error() {
        assert!(Dex::parse(b"").is_err());
        assert!(Dex::parse(b"dex\n035\0").is_err());
        assert!(Dex::parse(&[0u8; 0x70]).is_err());
    }
}
