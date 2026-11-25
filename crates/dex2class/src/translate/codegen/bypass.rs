//! Copies of LSPosed's HiddenApiBypass. Its own classes (`org.lsposed.hiddenapibypass.
//! HiddenApiBypass`, `LSPass`) are known by name ([`super::redirect::is_lsposed_class`]);
//! R8 renames them in obfuscated apps and reshapes their methods (dropping the
//! `invoke(VMRuntime.class, ...)` constant class, for one), so neither the name nor the
//! by-name call-site redirects ([`super::redirect`]) catch those. Their code must never run:
//! it writes ART offsets through `sun.misc.Unsafe`, memory corruption on HotSpot.
//!
//! **Fingerprint** of a renamed copy: a static field of type `sun.misc.Unsafe` (declared in
//! the class, or one it reads or writes, so a field R8 moved into a helper class counts) and
//! a method of the class loading the string `"artMethod"` (the library's
//! `Executable.artMethod` field lookup, in `<clinit>` or in a helper such as
//! `readOffsetData`). Ordinary `Unsafe` users (protobuf, Gson, okio, Netty) fetch it through
//! the `theUnsafe` field and never name ART's `artMethod`. The dex-wide part ([`Marks`]) is
//! looked up once per dex; a dex without both names matches nothing. Per class, methods are
//! decoded only when their code units contain the string's index.
//!
//! **Matched class** (by name or fingerprint): `<clinit>` is dropped, constructors stay, and
//! every other method gets a stand-in body: one with the name and parameters of the
//! library's public API forwards to `droiduin.runtime.HiddenApiBypass` as the call-site
//! redirects do; any other (R8-reshaped, or the library's internals) throws
//! `NoSuchMethodException`, which callers of the library already catch as a
//! `ReflectiveOperationException`.

use super::{jtype_of_desc, redirect, throw_code};
use crate::Result;
use crate::class::{ClassFile, Code};
use crate::desc::internal;
use crate::dex::{ClassDef, Dex, Insn, Method, access, decode};
use crate::translate::meta;

/// Dex-wide indices the fingerprint compares against.
#[derive(Debug, Clone, Copy)]
pub(crate) struct Marks {
    /// Type index of `Lsun/misc/Unsafe;`.
    unsafe_ty: u32,
    /// String index of `artMethod`.
    art_method: u32,
}

impl Marks {
    /// The marks of `dex`; `None` when it lacks one of the names, so no class matches.
    pub(crate) fn of(dex: &Dex) -> Option<Marks> {
        let string = |s: &str| {
            dex.strings
                .binary_search_by(|b| b.as_slice().cmp(s.as_bytes()))
                .ok()
                .map(|i| i as u32)
        };
        let unsafe_name = string("Lsun/misc/Unsafe;")?;
        Some(Marks {
            unsafe_ty: dex.types.binary_search(&unsafe_name).ok()? as u32,
            art_method: string("artMethod")?,
        })
    }

    /// Whether `def` is an obfuscated HiddenApiBypass (module docs).
    pub(crate) fn matches(&self, dex: &Dex, def: &ClassDef) -> bool {
        let codes = || {
            def.direct_methods
                .iter()
                .chain(&def.virtual_methods)
                .filter_map(|m| m.code.as_ref())
        };
        // The string index's low code unit is in any `const-string` (or `/jumbo`) of it:
        // a class without it is rejected before decoding anything.
        let low = self.art_method as u16;
        if !codes().any(|c| c.insns.contains(&low)) {
            return false;
        }
        let is_unsafe =
            |field: u32| dex.fields.get(field as usize).map(|r| r.ty) == Some(self.unsafe_ty);
        let mut has_unsafe = def.static_fields.iter().any(|f| is_unsafe(f.field));
        let mut names_art_method = false;
        for code in codes() {
            let Ok(insns) = decode(&code.insns) else {
                continue;
            };
            for (_, insn) in &insns {
                match insn {
                    Insn::ConstString { string, .. } => {
                        names_art_method |= *string == self.art_method
                    }
                    Insn::StaticGet { field, .. } | Insn::StaticPut { field, .. } => {
                        has_unsafe |= is_unsafe(*field)
                    }
                    _ => {}
                }
            }
            if has_unsafe && names_art_method {
                return true;
            }
        }
        false
    }
}

/// The stand-in body of `method` of a matched class (module docs); `None` for a method
/// that keeps its own code (constructors, abstract and native methods).
pub(crate) fn stub_code(dex: &Dex, method: &Method, cf: &mut ClassFile) -> Result<Option<Code>> {
    let m = &dex.methods[method.method as usize];
    let name = dex.str(m.name);
    if method.code.is_none() || name == "<init>" {
        return Ok(None);
    }
    let desc = meta::method_descriptor(dex, m.proto)?;
    let Some(r) = redirect::lsposed(&name, &desc).filter(|_| method.access & access::STATIC != 0)
    else {
        let message = format!(
            "hidden-API bypass {}.{name} is not supported on Droiduin",
            internal(&dex.type_desc(m.class)).replace('/', ".")
        );
        let error = "java/lang/NoSuchMethodException";
        return throw_code(dex, method, cf, error, &message).map(Some);
    };
    let mut c = cf.code();
    let mut slot = 0;
    for &t in &dex.protos[m.proto as usize].params {
        let ty = jtype_of_desc(&dex.type_desc(t));
        c.load(ty, slot);
        slot += ty.slots();
    }
    c.invokestatic(r.owner, &name, r.desc);
    match desc.rsplit_once(')').map_or("V", |(_, r)| r) {
        "V" => {
            c.pop();
            c.return_void();
        }
        ret => c.return_value(jtype_of_desc(ret)),
    }
    c.finish(slot).map(Some)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::dex::{Code, DexBuilder, Field};

    /// Where the test class keeps its `sun.misc.Unsafe`.
    #[derive(Clone, Copy)]
    enum Unsafe {
        /// Declares a static field of that type.
        Declared,
        /// Reads one declared by another class (`LH;`).
        Read,
        /// Declares a static `Object` field instead.
        None,
    }

    /// Whether class `LX;` matches the fingerprint: its `<clinit>` loads `clinit_strings`,
    /// another static method `r` loads `other_strings`, and it holds `Unsafe` as `unsafe_`.
    fn matches(unsafe_: Unsafe, clinit_strings: &[&str], other_strings: &[&str]) -> bool {
        let mut b = DexBuilder::default();
        // Interned in sorted order, as in a real dex.
        for s in [
            "<clinit>",
            "LH;",
            "LX;",
            "Ljava/lang/Object;",
            "Lsun/misc/Unsafe;",
            "V",
            "artMethod",
            "getUnsafe",
            "r",
            "theUnsafe",
            "u",
        ] {
            b.s(s);
        }
        for t in ["LH;", "LX;", "Ljava/lang/Object;", "Lsun/misc/Unsafe;", "V"] {
            b.t(t);
        }
        let (owner, ty) = match unsafe_ {
            Unsafe::Declared => ("LX;", "Lsun/misc/Unsafe;"),
            Unsafe::Read => ("LH;", "Lsun/misc/Unsafe;"),
            Unsafe::None => ("LX;", "Ljava/lang/Object;"),
        };
        let field = b.field(owner, ty, "u");
        let mut method = |name: &str, strings: &[&str], read: bool| {
            let id = b.method("LX;", name, &[], "V");
            let mut insns: Vec<u16> = strings
                .iter()
                .flat_map(|s| [0x001a, b.s(s) as u16]) // const-string v0
                .collect();
            if read {
                insns.extend([0x0062, field as u16]); // sget-object v0
            }
            insns.push(0x000e); // return-void
            Method {
                method: id,
                access: access::STATIC,
                code: Some(Code {
                    registers: 1,
                    insns,
                    ..Code::default()
                }),
                ..Method::default()
            }
        };
        let read = matches!(unsafe_, Unsafe::Read);
        let direct_methods = vec![
            method("<clinit>", clinit_strings, false),
            method("r", other_strings, read),
        ];
        let static_fields = match unsafe_ {
            Unsafe::Read => Vec::new(),
            _ => vec![Field {
                field,
                access: access::STATIC,
                ..Field::default()
            }],
        };
        let def = ClassDef {
            ty: b.t("LX;"),
            static_fields,
            direct_methods,
            ..ClassDef::default()
        };
        Marks::of(&b.0).is_some_and(|m| m.matches(&b.0, &def))
    }

    #[test]
    fn fingerprint_needs_unsafe_and_art_method() {
        let both = ["getUnsafe", "artMethod"];
        assert!(matches(Unsafe::Declared, &both, &[]));
        // The ART name in a helper R8 kept out of `<clinit>` (Neo Store's `readOffsetData`).
        assert!(matches(Unsafe::Declared, &["getUnsafe"], &["artMethod"]));
        // The Unsafe field moved into another class and read from there.
        assert!(matches(Unsafe::Read, &[], &["artMethod"]));
        // Ordinary Unsafe holders (protobuf, Gson, okio, Netty) never name ART's fields.
        assert!(!matches(Unsafe::Declared, &["getUnsafe"], &[]));
        assert!(!matches(Unsafe::Declared, &["theUnsafe"], &["getUnsafe"]));
        assert!(!matches(Unsafe::Read, &["theUnsafe"], &[]));
        // The ART name without Unsafe.
        assert!(!matches(Unsafe::None, &both, &["artMethod"]));
    }
}
