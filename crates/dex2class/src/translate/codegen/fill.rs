//! `fill-array-data`: constant primitive tables stored into an array. Small ones become one
//! store per element; big ones are packed into string constants and copied in by bulk
//! operations, so a table costs a few bytes of code whatever its size (it is one dex
//! instruction, so splitting a method cannot shrink it).

use super::{Gen, jtype_of_desc};
use crate::class::{JStr, JType};
use crate::dex::Reg;
use crate::translate::types::{REF, RefType, RegType};
use crate::{Error, Result};

impl Gen<'_, '_> {
    pub(super) fn fill_array_data(
        &mut self,
        pre: &[RegType],
        array: Reg,
        w: u16,
        data: &[u8],
    ) -> Result<()> {
        let t = Self::ref_type(pre, array);
        let desc = match t {
            RefType::Null => {
                self.throw_null();
                return Ok(());
            }
            RefType::Known(id) => self.types.desc(self.dex, id),
            _ => "".into(),
        };
        let Some(elem) = desc.strip_prefix('[').map(jtype_of_desc) else {
            return Err(Error(format!(
                "fill-array-data on v{array} of type {t:?} {desc}"
            )));
        };
        let ok = match elem {
            JType::Boolean | JType::Byte => w == 1,
            JType::Char | JType::Short => w == 2,
            JType::Int | JType::Float => w == 4,
            JType::Long | JType::Double => w == 8,
            JType::Ref => false,
        };
        if !ok {
            return Err(Error(format!(
                "fill-array-data width {w} for {elem:?} elements"
            )));
        }
        let n = data.len() / w as usize;
        if n >= PACKED_FILL && elem != JType::Boolean {
            return self.fill_packed(array, elem, data, n);
        }
        for (k, e) in data.chunks_exact(w as usize).enumerate() {
            let mut b = [0u8; 8];
            b[..e.len()].copy_from_slice(e);
            let v = u64::from_le_bytes(b);
            self.load(REF, array);
            self.c.iconst(k as i32);
            match elem {
                JType::Boolean | JType::Byte => self.c.iconst(v as u8 as i8 as i32),
                JType::Char => self.c.iconst(v as u16 as i32),
                JType::Short => self.c.iconst(v as u16 as i16 as i32),
                JType::Int => self.c.iconst(v as u32 as i32),
                JType::Float => self.c.fconst(f32::from_bits(v as u32)),
                JType::Long => self.c.lconst(v as i64),
                _ => self.c.dconst(f64::from_bits(v)),
            }
            self.c.array_store(elem);
        }
        Ok(())
    }

    /// `fill-array-data` of `n` elements of type `elem` from string constants, one byte per
    /// char (Latin-1), copied in by `System.arraycopy` (bytes) or a little-endian `ByteBuffer`
    /// view's bulk `get`. The last element is read first, so a too short (or null) array
    /// throws before anything is stored, as on ART.
    fn fill_packed(&mut self, array: Reg, elem: JType, data: &[u8], n: usize) -> Result<()> {
        self.load(REF, array);
        self.c.iconst(n as i32 - 1);
        self.c.array_load(elem);
        if matches!(elem, JType::Long | JType::Double) {
            self.c.pop2();
        } else {
            self.c.pop();
        }
        let w = data.len() / n;
        let view = match elem {
            JType::Char => Some(("asCharBuffer", "java/nio/CharBuffer", "[C")),
            JType::Short => Some(("asShortBuffer", "java/nio/ShortBuffer", "[S")),
            JType::Int => Some(("asIntBuffer", "java/nio/IntBuffer", "[I")),
            JType::Float => Some(("asFloatBuffer", "java/nio/FloatBuffer", "[F")),
            JType::Long => Some(("asLongBuffer", "java/nio/LongBuffer", "[J")),
            JType::Double => Some(("asDoubleBuffer", "java/nio/DoubleBuffer", "[D")),
            _ => None,
        };
        let mut text = Vec::with_capacity(PACKED_CHUNK * 2);
        for (k, chunk) in data.chunks(PACKED_CHUNK).enumerate() {
            text.clear();
            for &b in chunk {
                // Modified UTF-8 of char `b`.
                match b {
                    1..=0x7f => text.push(b),
                    _ => text.extend([0xc0 | b >> 6, 0x80 | (b & 0x3f)]),
                }
            }
            self.c.ldc_str(JStr::from_mutf8(text.as_slice()));
            self.c.getstatic(
                "java/nio/charset/StandardCharsets",
                "ISO_8859_1",
                "Ljava/nio/charset/Charset;",
            );
            self.c.invokevirtual(
                "java/lang/String",
                "getBytes",
                "(Ljava/nio/charset/Charset;)[B",
            );
            let (at, len) = ((k * PACKED_CHUNK / w) as i32, (chunk.len() / w) as i32);
            match view {
                None => {
                    self.c.iconst(0);
                    self.load(REF, array);
                    self.c.iconst(at);
                    self.c.iconst(len);
                    self.c.invokestatic(
                        "java/lang/System",
                        "arraycopy",
                        "(Ljava/lang/Object;ILjava/lang/Object;II)V",
                    );
                }
                Some((as_view, buffer, array_desc)) => {
                    let bb = "java/nio/ByteBuffer";
                    self.c.invokestatic(bb, "wrap", "([B)Ljava/nio/ByteBuffer;");
                    let order = "Ljava/nio/ByteOrder;";
                    self.c
                        .getstatic("java/nio/ByteOrder", "LITTLE_ENDIAN", order);
                    self.c
                        .invokevirtual(bb, "order", &format!("({order})L{bb};"));
                    self.c.invokevirtual(bb, as_view, &format!("()L{buffer};"));
                    self.load(REF, array);
                    self.c.iconst(at);
                    self.c.iconst(len);
                    self.c
                        .invokevirtual(buffer, "get", &format!("({array_desc}II)L{buffer};"));
                    self.c.pop();
                }
            }
        }
        Ok(())
    }
}

/// Elements from which `fill-array-data` is packed into string constants
/// ([`Gen::fill_packed`]). Its fixed cost (about 45 bytes of code, three small allocations
/// per run) beats one store per element (4 to 7 bytes) well before this; the margin keeps
/// short arrays built on every call unrolled.
const PACKED_FILL: usize = 32;

/// Data bytes per string constant: a multiple of every element width whose modified UTF-8
/// (up to two bytes per char) fits a constant's 65535 bytes.
const PACKED_CHUNK: usize = 32760;
