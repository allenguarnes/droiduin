//! Obfuscated copies of LSPosed's HiddenApiBypass. R8 renames the class and reshapes its
//! methods, so the by-name call-site redirects ([`super::redirect`]) miss it, and its
//! `<clinit>` then fails on `sun.misc.Unsafe` (which stays unreachable: the library writes
//! ART offsets through it, memory corruption on HotSpot).
//!
//! **Fingerprint:** a static field of type `sun.misc.Unsafe` and a `<clinit>` loading the
//! strings `"getUnsafe"` and `"artMethod"` (the library's `Unsafe.class.getDeclaredMethod(
//! "getUnsafe")` and `Executable.artMethod` field lookup). Ordinary `Unsafe` users
//! (protobuf, Gson, okio, Netty) fetch it through the `theUnsafe` field and never name ART's
//! `artMethod`. The dex-wide part ([`Marks`]) is looked up once per dex; a dex without all
//! three names matches nothing, and per class the check is a scan of its static field types.
//!
//! **Matched class:** `<clinit>` is dropped, constructors stay, and every other method gets a
//! stand-in body: one with the name and parameters of the library's public API forwards to
//! `droiduin.runtime.HiddenApiBypass` as the call-site redirects do; any other (R8-reshaped)
//! throws `NoSuchMethodException`, which callers of the library already catch as a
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
    /// String indices of `getUnsafe` and `artMethod`.
    get_unsafe: u32,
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
            get_unsafe: string("getUnsafe")?,
            art_method: string("artMethod")?,
        })
    }

    /// Whether `def` is an obfuscated HiddenApiBypass (module docs).
    pub(crate) fn matches(&self, dex: &Dex, def: &ClassDef) -> bool {
        let has_unsafe_field = def
            .static_fields
            .iter()
            .any(|f| dex.fields.get(f.field as usize).map(|r| r.ty) == Some(self.unsafe_ty));
        if !has_unsafe_field {
            return false;
        }
        let Some(code) = def
            .direct_methods
            .iter()
            .find(|m| dex.str(dex.methods[m.method as usize].name) == "<clinit>")
            .and_then(|m| m.code.as_ref())
        else {
            return false;
        };
        let Ok(insns) = decode(&code.insns) else {
            return false;
        };
        let has = |want: u32| {
            insns
                .iter()
                .any(|(_, i)| matches!(i, Insn::ConstString { string, .. } if *string == want))
        };
        has(self.get_unsafe) && has(self.art_method)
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

    /// Class `LX;` with a static field of type `field_ty` and a `<clinit>` loading `strings`.
    fn matches(field_ty: &str, strings: &[&str]) -> bool {
        let mut b = DexBuilder::default();
        // Interned in sorted order, as in a real dex.
        for s in [
            "<clinit>",
            "LX;",
            "Ljava/lang/Object;",
            "Lsun/misc/Unsafe;",
            "V",
            "artMethod",
            "getUnsafe",
            "u",
        ] {
            b.s(s);
        }
        for t in ["LX;", "Ljava/lang/Object;", "Lsun/misc/Unsafe;", "V"] {
            b.t(t);
        }
        let field = b.field("LX;", field_ty, "u");
        let clinit = b.method("LX;", "<clinit>", &[], "V");
        let mut insns: Vec<u16> = strings
            .iter()
            .flat_map(|s| [0x001a, b.s(s) as u16])
            .collect();
        insns.push(0x000e);
        let def = ClassDef {
            ty: b.t("LX;"),
            static_fields: vec![Field {
                field,
                access: access::STATIC,
                ..Field::default()
            }],
            direct_methods: vec![Method {
                method: clinit,
                access: access::STATIC,
                code: Some(Code {
                    registers: 1,
                    insns,
                    ..Code::default()
                }),
                ..Method::default()
            }],
            ..ClassDef::default()
        };
        Marks::of(&b.0).is_some_and(|m| m.matches(&b.0, &def))
    }

    #[test]
    fn fingerprint_needs_an_unsafe_field_and_both_art_names() {
        let both = ["getUnsafe", "artMethod"];
        assert!(matches("Lsun/misc/Unsafe;", &both));
        // An ordinary Unsafe holder (protobuf, Gson, okio) never names ART's fields.
        assert!(!matches("Lsun/misc/Unsafe;", &["getUnsafe"]));
        assert!(!matches("Ljava/lang/Object;", &both));
    }
}
