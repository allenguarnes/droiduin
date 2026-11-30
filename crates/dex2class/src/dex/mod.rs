//! Dex file model: the string, type, proto, field, method, and class tables,
//! plus encoded values and annotations. Parsing lives in `parse`, instruction
//! decoding in `decode`, class renames for the host in `rename`, and a quick scan for the
//! native libraries the code loads in `libraries`.
//!
//! Format reference: AOSP `art/libdexfile/dex/dex_file.h` and
//! <https://source.android.com/docs/core/runtime/dex-format>.
//!
//! All indices (`u32`) refer to the tables of [`Dex`]: string, type, proto,
//! field, method. Access flags are raw dex values; see [`access`].

#[cfg(test)]
mod builder;
mod decode;
mod insn;
mod libraries;
mod parse;
mod rename;

#[cfg(test)]
pub(crate) use builder::DexBuilder;
pub use decode::{decode, insn_units};
pub use insn::*;
pub use libraries::loaded_libraries;

use std::borrow::Cow;
use std::sync::OnceLock;

use crate::{Error, Result};

/// Dex access flags (`access_flags` of classes, fields and methods). They match
/// the JVM flags for the shared bits; the dex-only bits live above 0xFFFF.
pub mod access {
    pub const PUBLIC: u32 = 0x0001;
    pub const PRIVATE: u32 = 0x0002;
    pub const STATIC: u32 = 0x0008;
    pub const INTERFACE: u32 = 0x0200;
    pub const ABSTRACT: u32 = 0x0400;
    pub const ANNOTATION: u32 = 0x2000;
    /// Methods: a constructor or static initializer.
    pub const CONSTRUCTOR: u32 = 0x10000;
    /// Methods: `synchronized` in the source but not marked `ACC_SYNCHRONIZED`
    /// (dex marks only native methods that way).
    pub const DECLARED_SYNCHRONIZED: u32 = 0x20000;
}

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
    /// [`Dex::type_desc`] of every type, decoded on first use: the translator asks for the same
    /// few thousand descriptors over and over, from every thread. A dex is not changed once
    /// its descriptors are asked for.
    pub(crate) type_descs: OnceLock<Box<[Box<str>]>>,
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

    /// Checks that every pool index `insns` (a decoded method) names is in its table, so
    /// translating it never indexes past one: a hostile dex must fail the method, not panic
    /// the translator (which runs on the host at install).
    pub fn check_refs(&self, insns: &[(Addr, Insn)]) -> Result<()> {
        use Insn::*;
        let ok = |idx: u32, len: usize| (idx as usize) < len;
        for (addr, insn) in insns {
            let valid = match insn {
                ConstString { string, .. } => ok(*string, self.strings.len()),
                ConstClass { ty, .. }
                | CheckCast { ty, .. }
                | InstanceOf { ty, .. }
                | NewInstance { ty, .. }
                | NewArray { ty, .. }
                | FilledNewArray { ty, .. } => ok(*ty, self.types.len()),
                ConstMethodHandle { handle, .. } => ok(*handle, self.method_handles.len()),
                ConstMethodType { proto, .. } => ok(*proto, self.protos.len()),
                InstanceGet { field, .. }
                | InstancePut { field, .. }
                | StaticGet { field, .. }
                | StaticPut { field, .. } => ok(*field, self.fields.len()),
                Invoke { method, .. } => ok(*method, self.methods.len()),
                InvokePolymorphic { method, proto, .. } => {
                    ok(*method, self.methods.len()) && ok(*proto, self.protos.len())
                }
                InvokeCustom { call_site, .. } => ok(*call_site, self.call_sites.len()),
                _ => true,
            };
            if !valid {
                return Err(Error(format!("@{addr:#06x}: index out of range")));
            }
        }
        Ok(())
    }

    /// Descriptor of type `idx`, e.g. `Ljava/lang/String;`, as the host links it: classes
    /// the host can't supply under their own name come out renamed ([`rename`]).
    pub fn type_desc(&self, idx: u32) -> Cow<'_, str> {
        let descs = self.type_descs.get_or_init(|| {
            (self.types.iter())
                .map(|&s| {
                    let desc = self.str(s);
                    match rename::rename(&desc) {
                        Some(renamed) => renamed.into(),
                        None => desc.into(),
                    }
                })
                .collect()
        });
        Cow::Borrowed(&descs[idx as usize])
    }

    /// Method descriptor of proto `idx`, e.g. `(ILjava/lang/String;)V`; `None`
    /// if `idx` is out of range.
    pub fn proto_desc(&self, idx: u32) -> Option<String> {
        let p = self.protos.get(idx as usize)?;
        let mut d = String::from("(");
        for &t in &p.params {
            d.push_str(&self.type_desc(t));
        }
        d.push(')');
        d.push_str(&self.type_desc(p.return_type));
        Some(d)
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
