//! Constructors R8 inlined away.
//!
//! R8 deletes a trivial constructor (one that only calls its superclass constructor) and
//! calls the superclass constructor directly: on a new instance (`new-instance C`, then
//! `invoke-direct Object.<init>`), or on `this` from a subclass constructor, skipping a
//! level. ART accepts both. The JVM verifier wants a new instance initialized by its own
//! class's constructor and `this` by its own or its direct superclass's (JVMS §4.10.1.9
//! `invokespecial`). So such call sites name the instantiated class (or the direct
//! superclass) instead ([`init_owner`]), and the class gets forwarding constructors
//! ([`Translator::forwarding_inits`]): a class without any constructor one per constructor
//! the dex calls on its superclass chain, and any class one per constructor proto it lacks
//! that a new instance of it is initialized with ([`inlined_inits`]).

use super::{Gen, jtype_of_desc};
use crate::class::{self, ClassFile, JType, Method as JMethod};
use crate::desc::internal;
use crate::dex::*;
use crate::translate::types::{RefType, RegType, new_instance_class};
use crate::translate::{Translator, meta};
use crate::{Error, Result};

impl Gen<'_, '_> {
    /// The class a constructor call `<init>` declared in `class` must name for a receiver
    /// of type `pre[recv]`, per the module docs.
    pub(super) fn init_owner(&self, pre: &[RegType], recv: Reg, class: u32) -> u32 {
        match Self::ref_type(pre, recv) {
            RefType::Uninit(at) => new_instance_class(self.insns, at).unwrap_or(class),
            RefType::UninitThis if class != self.def.ty => self.def.superclass.unwrap_or(class),
            _ => class,
        }
    }
}

impl Translator<'_> {
    /// Protos of the forwarding constructors class `def` needs: none if it declares a
    /// constructor, else every constructor proto the dex references on its superclasses.
    pub(crate) fn forwarding_inits(&self, def: &ClassDef) -> Vec<u32> {
        let dex = self.dex;
        if def.access & access::INTERFACE != 0 {
            return Vec::new();
        }
        let declared: Vec<u32> = def
            .direct_methods
            .iter()
            .map(|m| dex.methods[m.method as usize])
            .filter(|m| dex.strings[m.name as usize] == b"<init>")
            .map(|m| m.proto)
            .collect();
        let mut protos = Vec::new();
        if declared.is_empty() {
            let mut ty = def.superclass;
            while let Some(t) = ty {
                protos.extend(sorted_range(&self.inits, t));
                ty = self.def_of(t).and_then(|d| d.superclass);
            }
        }
        protos.extend(sorted_range(&self.inlined_inits, def.ty));
        protos.retain(|p| !declared.contains(p));
        protos.sort_unstable();
        protos.dedup();
        protos
    }
}

/// The second elements of the pairs in sorted `list` whose first element is `key`.
fn sorted_range(list: &[(u32, u32)], key: u32) -> impl Iterator<Item = u32> + '_ {
    let start = list.partition_point(|&(k, _)| k < key);
    list[start..]
        .iter()
        .take_while(move |&&(k, _)| k == key)
        .map(|&(_, v)| v)
}

/// `(class type, proto)` pairs, sorted and deduplicated, of constructors R8 inlined away:
/// `new-instance C` initialized by `invoke-direct X.<init>` with `X != C`, or `this` in a
/// constructor of `D` initialized by `X.<init>` beyond `D`'s superclass `C`. The JVM call
/// names `C` ([`init_owner`]), so `C` needs a constructor with that proto, and so does each
/// class between `C` and `X` that this dex defines (each forwards to its direct superclass).
/// A linear scan per method: the receiver is the register the last `new-instance` into it
/// wrote, or the constructor's `this` register, which is how d8 and R8 emit them.
pub(crate) fn inlined_inits<'d>(
    dex: &'d Dex,
    def_of: impl Fn(u32) -> Option<&'d ClassDef>,
) -> Vec<(u32, u32)> {
    let mut out = Vec::new();
    let mut news: Vec<(u16, u32)> = Vec::new();
    for def in &dex.classes {
        for m in def.direct_methods.iter().chain(&def.virtual_methods) {
            let Some(code) = &m.code else { continue };
            news.clear();
            let name = dex.methods[m.method as usize].name;
            if m.access & access::STATIC == 0
                && dex.strings[name as usize] == b"<init>"
                && let Some(sup) = def.superclass
            {
                // A `this(...)` call names the class itself: skipped like `C.<init>`.
                news.push((code.registers - code.ins, sup));
            }
            for u in insn_units(&code.insns) {
                let (op, recv) = match u[0] & 0xff {
                    0x22 => {
                        let reg = u[0] >> 8;
                        news.retain(|&(r, _)| r != reg);
                        news.push((reg, u[1] as u32));
                        continue;
                    }
                    0x70 if u[0] >> 12 > 0 => (u[1], u[2] & 0xf),
                    0x76 if u[0] >> 8 > 0 => (u[1], u[2]),
                    _ => continue,
                };
                let Some(i) = news.iter().position(|&(r, _)| r == recv) else {
                    continue;
                };
                let class = news.swap_remove(i).1;
                let callee = dex.methods[op as usize];
                if callee.class == class
                    || callee.class == def.ty
                    || dex.strings[callee.name as usize] != b"<init>"
                {
                    continue;
                }
                out.push((class, callee.proto));
                // Classes in between forward to their direct superclass too.
                let mut ty = def_of(class).and_then(|d| d.superclass);
                for _ in 0..dex.classes.len() {
                    match ty {
                        Some(t) if t != callee.class && def_of(t).is_some() => {
                            out.push((t, callee.proto));
                            ty = def_of(t).and_then(|d| d.superclass);
                        }
                        _ => break,
                    }
                }
            }
        }
    }
    out.sort_unstable();
    out.dedup();
    out
}

/// A public synthetic constructor of `def` with `proto` that passes its arguments to the
/// superclass constructor of the same proto.
pub(crate) fn forwarding_init(
    t: &Translator,
    def: &ClassDef,
    proto: u32,
    cf: &mut ClassFile,
) -> Result<JMethod> {
    let dex = t.dex;
    let sup = def
        .superclass
        .ok_or_else(|| Error("forwarding constructor without a superclass".into()))?;
    let desc = meta::method_descriptor(dex, proto)?;
    let mut c = cf.code();
    c.load(JType::Ref, 0);
    let mut slot = 1;
    for &p in &dex.protos[proto as usize].params {
        let ty = jtype_of_desc(&dex.type_desc(p));
        c.load(ty, slot);
        slot += ty.slots();
    }
    c.invokespecial(internal(&dex.type_desc(sup)), "<init>", &desc);
    c.return_void();
    let mut m = JMethod::new(
        class::access::PUBLIC | class::access::SYNTHETIC,
        "<init>",
        &desc,
    );
    m.code = Some(c.finish(slot)?);
    Ok(m)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::translate::NoClassInfo;

    fn class(b: &mut DexBuilder, desc: &str, sup: &str, init: Option<u32>) -> ClassDef {
        ClassDef {
            ty: b.t(desc),
            superclass: Some(b.t(sup)),
            direct_methods: init
                .map(|method| Method {
                    method,
                    ..Method::default()
                })
                .into_iter()
                .collect(),
            ..ClassDef::default()
        }
    }

    #[test]
    fn inlined_constructors_get_forwarding_ones() {
        let mut b = DexBuilder::default();
        let object_init = b.method("Ljava/lang/Object;", "<init>", &[], "V");
        let void = b.0.methods[object_init as usize].proto;
        let a_init = b.method("LA;", "<init>", &["I"], "V");
        let b_init = b.method("LB;", "<init>", &["I"], "V");
        let c_init = b.method("LC;", "<init>", &["I"], "V");
        let main = b.method("LMain;", "m", &[], "V");
        let (a, c) = (b.t("LA;"), b.t("LC;"));
        let insns = vec![
            0x0022,
            a as u16, // new-instance v0, A
            0x1070,
            object_init as u16,
            0x0000, // invoke-direct {v0}, Object.<init>()V
            0x0122,
            c as u16, // new-instance v1, C
            0x0176,
            object_init as u16,
            0x0001, // invoke-direct/range {v1}, Object.<init>()V
            0x0222,
            a as u16, // new-instance v2, A
            0x0312,   // const/4 v3, 0
            0x2070,
            a_init as u16,
            0x0032, // invoke-direct {v2, v3}, A.<init>(I)V: its own
            0x000e, // return-void
        ];
        let mut main_def = class(&mut b, "LMain;", "Ljava/lang/Object;", None);
        main_def.direct_methods.push(Method {
            method: main,
            access: access::STATIC,
            code: Some(Code {
                registers: 4,
                ins: 0,
                outs: 2,
                insns,
                tries: Vec::new(),
            }),
            ..Method::default()
        });
        // F extends G; F's constructor initializes `this` with Object.<init>()V, skipping G.
        let g_init = b.method("LG;", "<init>", &["I"], "V");
        let f_init = b.method("LF;", "<init>", &["I"], "V");
        let mut f_def = class(&mut b, "LF;", "LG;", None);
        f_def.direct_methods.push(Method {
            method: f_init,
            code: Some(Code {
                registers: 2,
                ins: 2,
                outs: 1,
                insns: vec![
                    0x1070,
                    object_init as u16,
                    0x0000, // invoke-direct {v0}, Object.<init>()V
                    0x000e, // return-void
                ],
                tries: Vec::new(),
            }),
            ..Method::default()
        });
        let classes = vec![
            main_def,
            class(&mut b, "LA;", "Ljava/lang/Object;", Some(a_init)),
            class(&mut b, "LB;", "Ljava/lang/Object;", Some(b_init)),
            class(&mut b, "LC;", "LB;", Some(c_init)),
            class(&mut b, "LG;", "Ljava/lang/Object;", Some(g_init)),
            f_def,
        ];
        b.0.classes = classes;
        let dex = b.0;
        let t = Translator::new(&dex, &NoClassInfo);
        // A and C are initialized by Object.<init>()V; B lies between C and Object.
        for (i, name) in [(1, "A"), (2, "B"), (3, "C")] {
            assert_eq!(t.forwarding_inits(&dex.classes[i]), [void], "{name}");
        }
        // Main has no constructor: it forwards the one the dex calls on Object.
        assert_eq!(t.forwarding_inits(&dex.classes[0]), [void]);
        // F's `this` call names G, which lacks ()V; F itself needs none.
        assert_eq!(t.forwarding_inits(&dex.classes[4]), [void]);
        assert_eq!(t.forwarding_inits(&dex.classes[5]), []);
        for i in 0..dex.classes.len() {
            t.translate_class(i).unwrap();
        }
    }
}
