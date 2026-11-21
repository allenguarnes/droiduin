//! Dex file model: the string, type, proto, field, method, and class tables,
//! plus encoded values and annotations. Parsing lives in `parse`, instruction
//! decoding in `decode`.
//!
//! Format reference: AOSP `art/libdexfile/dex/dex_file.h` and
//! <https://source.android.com/docs/core/runtime/dex-format>.
//!
//! All indices (`u32`) refer to the tables of [`Dex`]: string, type, proto,
//! field, method. Access flags are raw dex values (they match JVM flags for
//! the shared bits; dex adds `ACC_CONSTRUCTOR` 0x10000 and
//! `ACC_DECLARED_SYNCHRONIZED` 0x20000).

mod decode;
mod insn;
mod parse;

pub use decode::decode;
pub use insn::*;

use std::borrow::Cow;

use crate::Result;

/// A parsed dex file. Owned and fully decoded, for random access by the translator.
#[derive(Debug, Clone, Default)]
pub struct Dex {
    /// Dex format version from the header magic, e.g. 35, 37, 38, 39, 40, 41.
    pub version: u32,
    /// String table as raw MUTF-8 bytes (the same encoding JVM class files use,
    /// so string constants round-trip losslessly, including lone surrogates).
    pub strings: Vec<Vec<u8>>,
    /// Type table: string index of each type's descriptor (`I`, `Ljava/lang/Object;`, `[I`).
    pub types: Vec<u32>,
    pub protos: Vec<Proto>,
    pub fields: Vec<FieldRef>,
    pub methods: Vec<MethodRef>,
    pub classes: Vec<ClassDef>,
    /// Call sites (for `invoke-custom`): each is the decoded `encoded_array`.
    pub call_sites: Vec<Vec<EncodedValue>>,
    pub method_handles: Vec<MethodHandle>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Proto {
    /// String index of the shorty descriptor.
    pub shorty: u32,
    /// Type index of the return type.
    pub return_type: u32,
    /// Type indices of the parameters.
    pub params: Vec<u32>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FieldRef {
    /// Type index of the declaring class.
    pub class: u32,
    /// Type index of the field's type.
    pub ty: u32,
    /// String index of the name.
    pub name: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MethodRef {
    /// Type index of the declaring class.
    pub class: u32,
    pub proto: u32,
    /// String index of the name.
    pub name: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MethodHandle {
    /// Raw `method_handle_type` (0..=8).
    pub kind: u16,
    /// Field index for kinds 0..=3, method index otherwise.
    pub target: u32,
}

#[derive(Debug, Clone, Default)]
pub struct ClassDef {
    /// Type index of this class.
    pub ty: u32,
    pub access: u32,
    /// Type index of the superclass; `None` only for `java.lang.Object`.
    pub superclass: Option<u32>,
    pub interfaces: Vec<u32>,
    /// String index of the source file name.
    pub source_file: Option<u32>,
    pub annotations: Vec<Annotation>,
    pub static_fields: Vec<Field>,
    pub instance_fields: Vec<Field>,
    /// Static, private, and constructor methods.
    pub direct_methods: Vec<Method>,
    pub virtual_methods: Vec<Method>,
    /// Initial values for the leading `static_fields`, in order. May be shorter than `static_fields`.
    pub static_values: Vec<EncodedValue>,
}

#[derive(Debug, Clone, Default)]
pub struct Field {
    /// Field index.
    pub field: u32,
    pub access: u32,
    pub annotations: Vec<Annotation>,
}

#[derive(Debug, Clone, Default)]
pub struct Method {
    /// Method index.
    pub method: u32,
    pub access: u32,
    /// `None` for abstract and native methods.
    pub code: Option<Code>,
    pub annotations: Vec<Annotation>,
    /// One list per parameter. Empty when the method has no parameter annotations.
    pub param_annotations: Vec<Vec<Annotation>>,
}

#[derive(Debug, Clone, Default)]
pub struct Code {
    pub registers: u16,
    /// Number of words of incoming arguments; they occupy the last `ins` registers.
    pub ins: u16,
    pub outs: u16,
    /// Raw code units. Decode with [`decode`].
    pub insns: Vec<u16>,
    pub tries: Vec<Try>,
}

/// A try range with its handlers. Addresses are absolute code-unit offsets into `insns`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Try {
    pub start: Addr,
    /// Exclusive.
    pub end: Addr,
    /// (type index of the caught exception, handler address), in match order.
    pub catches: Vec<(u32, Addr)>,
    pub catch_all: Option<Addr>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Annotation {
    /// 0 = build, 1 = runtime, 2 = system (dalvik.annotation.*).
    pub visibility: u8,
    pub annotation: EncodedAnnotation,
}

#[derive(Debug, Clone, PartialEq)]
pub struct EncodedAnnotation {
    /// Type index of the annotation type.
    pub ty: u32,
    /// (string index of the element name, value).
    pub elements: Vec<(u32, EncodedValue)>,
}

#[derive(Debug, Clone, PartialEq)]
pub enum EncodedValue {
    Byte(i8),
    Short(i16),
    Char(u16),
    Int(i32),
    Long(i64),
    Float(f32),
    Double(f64),
    /// Proto index.
    MethodType(u32),
    /// Method handle index.
    MethodHandle(u32),
    /// String index.
    String(u32),
    /// Type index.
    Type(u32),
    /// Field index.
    Field(u32),
    /// Method index.
    Method(u32),
    /// Field index of the enum constant.
    Enum(u32),
    Array(Vec<EncodedValue>),
    Annotation(EncodedAnnotation),
    Null,
    Boolean(bool),
}

impl Dex {
    /// Parses a complete dex file (`classes.dex` contents). Verifies the magic,
    /// bounds-checks every offset, and decodes all tables and class data.
    /// Does not verify the checksum or signature. Version 041 is accepted only as a
    /// container holding a single dex.
    pub fn parse(data: &[u8]) -> Result<Dex> {
        parse::parse(data)
    }

    /// String `idx`, decoded from MUTF-8. Lone surrogates become U+FFFD.
    pub fn str(&self, idx: u32) -> Cow<'_, str> {
        let b = &self.strings[idx as usize];
        // MUTF-8 differs from UTF-8 only in `C0 80` and surrogates, both of which
        // std rejects; anything std accepts reads the same either way.
        if let Ok(s) = std::str::from_utf8(b) {
            return Cow::Borrowed(s);
        }
        let mut units = Vec::with_capacity(b.len());
        let mut i = 0;
        while i < b.len() {
            let c = b[i] as u16;
            let cont = |k: usize| {
                b.get(i + k)
                    .filter(|&&x| x & 0xc0 == 0x80)
                    .map(|&x| (x & 0x3f) as u16)
            };
            let (u, n) = match c {
                0x00..=0x7f => (c, 1),
                0xc0..=0xdf => match cont(1) {
                    Some(x) => ((c & 0x1f) << 6 | x, 2),
                    None => (0xfffd, 1),
                },
                0xe0..=0xef => match (cont(1), cont(2)) {
                    (Some(x), Some(y)) => ((c & 0x0f) << 12 | x << 6 | y, 3),
                    _ => (0xfffd, 1),
                },
                _ => (0xfffd, 1),
            };
            units.push(u);
            i += n;
        }
        Cow::Owned(String::from_utf16_lossy(&units))
    }

    /// Descriptor of type `idx`, e.g. `Ljava/lang/String;`.
    pub fn type_desc(&self, idx: u32) -> Cow<'_, str> {
        self.str(self.types[idx as usize])
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mutf8() {
        let dex = Dex {
            strings: vec![
                b"plain".to_vec(),
                vec![b'a', 0xc0, 0x80, b'b'],             // embedded NUL
                vec![0xed, 0xa0, 0xbd, 0xed, 0xb8, 0x80], // U+1F600 as surrogate pair
                vec![0xed, 0xa0, 0x80, b'x'],             // lone high surrogate
                "é".as_bytes().to_vec(),
            ],
            ..Dex::default()
        };
        assert!(matches!(dex.str(0), Cow::Borrowed("plain")));
        assert_eq!(dex.str(1), "a\0b");
        assert_eq!(dex.str(2), "\u{1F600}");
        assert_eq!(dex.str(3), "\u{FFFD}x");
        assert_eq!(dex.str(4), "é");
    }
}
