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
//! that a call names it with ([`inlined_inits`]).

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

/// `(class type, proto)` pairs, sorted and deduplicated, of constructors R8 inlined away.
/// A constructor call `X.<init>` names on the JVM ([`init_owner`]) the instantiated class
/// `C` of a `new-instance`, or, on `this` in a constructor of `D`, `D` itself for a
/// `this(...)` call and else `D`'s superclass `C`. When `C` is defined in this dex and lacks
/// the proto (R8 removed it: `X` is an ancestor, or `X == C` and the call resolves only on an
/// ancestor), `C` needs a constructor with it, and so does each class above `C` that this dex
/// defines, up to `X` or the first one declaring it (each forwards to its direct superclass).
/// A linear scan per method, without control flow: the receiver may be any `new-instance`
/// into its register in the method, or the constructor's `this` register, which is how d8
/// and R8 emit them; candidates whose class is not the called class or below it are
/// skipped. Branches may initialize one new instance on several paths, or reuse its
/// register for another one on a path that never reaches the call.
pub(crate) fn inlined_inits<'d>(
    dex: &'d Dex,
    def_of: impl Fn(u32) -> Option<&'d ClassDef>,
) -> Vec<(u32, u32)> {
    let declares = |def: &ClassDef, proto: u32| {
        def.direct_methods.iter().any(|m| {
            let m = dex.methods[m.method as usize];
            m.proto == proto && dex.strings[m.name as usize] == b"<init>"
        })
    };
    // Whether `ty` is `ancestor` or a subclass of it, as far as this dex tells.
    let extends = |mut ty: u32, ancestor: u32| {
        for _ in 0..=dex.classes.len() {
            if ty == ancestor {
                return true;
            }
            match def_of(ty).and_then(|d| d.superclass) {
                Some(t) => ty = t,
                None => return false,
            }
        }
        false
    };
    let mut out = Vec::new();
    // `(register, class, whether it is the constructor's this)`, deduplicated.
    let mut news: Vec<(u16, u32, bool)> = Vec::new();
    for def in &dex.classes {
        for m in def.direct_methods.iter().chain(&def.virtual_methods) {
            let Some(code) = &m.code else { continue };
            news.clear();
            let name = dex.methods[m.method as usize].name;
            if m.access & access::STATIC == 0
                && dex.strings[name as usize] == b"<init>"
                && let Some(sup) = def.superclass
            {
                news.push((code.registers - code.ins, sup, true));
            }
            for u in insn_units(&code.insns) {
                let (op, recv) = match u[0] & 0xff {
                    0x22 => {
                        let new = (u[0] >> 8, u[1] as u32, false);
                        if !news.contains(&new) {
                            news.push(new);
                        }
                        continue;
                    }
                    0x70 if u[0] >> 12 > 0 => (u[1], u[2] & 0xf),
                    0x76 if u[0] >> 8 > 0 => (u[1], u[2]),
                    _ => continue,
                };
                let callee = dex.methods[op as usize];
                if dex.strings[callee.name as usize] != b"<init>" {
                    continue;
                }
                for &(_, class, this) in news.iter().filter(|n| n.0 == recv) {
                    // A `this(...)` call names the class itself.
                    let owner = if this && callee.class == def.ty {
                        def.ty
                    } else {
                        class
                    };
                    let Some(owner_def) = def_of(owner) else {
                        continue;
                    };
                    if !extends(owner, callee.class) || declares(owner_def, callee.proto) {
                        continue;
                    }
                    out.push((owner, callee.proto));
                    // Classes above forward to their direct superclass too.
                    let mut ty = owner_def.superclass;
                    for _ in 0..dex.classes.len() {
                        match ty.filter(|&t| t != callee.class).and_then(&def_of) {
                            Some(d) if !declares(d, callee.proto) => {
                                out.push((d.ty, callee.proto));
                                ty = d.superclass;
                            }
                            _ => break,
                        }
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

    #[test]
    fn calls_resolving_on_an_ancestor_get_forwarding_ones() {
        let mut b = DexBuilder::default();
        let p_void = b.method("LP;", "<init>", &[], "V");
        let p_int = b.method("LP;", "<init>", &["I"], "V");
        let int = b.0.methods[p_int as usize].proto;
        let q_void = b.method("LQ;", "<init>", &[], "V");
        let r_void = b.method("LR;", "<init>", &[], "V");
        let r_int = b.method("LR;", "<init>", &["I"], "V");
        let s_void = b.method("LS;", "<init>", &[], "V");
        let s_int = b.method("LS;", "<init>", &["I"], "V");
        let error_init = b.method("Ljava/lang/Error;", "<init>", &[], "V");
        let main = b.method("LMain;", "m", &[], "V");
        let (q, r, error) = (b.t("LQ;"), b.t("LR;"), b.t("Ljava/lang/Error;"));
        let code = |registers, ins, insns| Code {
            registers,
            ins,
            outs: 2,
            insns,
            tries: Vec::new(),
        };
        let insns = vec![
            0x0022,
            q as u16, // new-instance v0, Q
            0x0112,   // const/4 v1, 0
            0x0138,
            6, // if-eqz v1, +6
            0x1070,
            q_void as u16,
            0x0000, // invoke-direct {v0}, Q.<init>()V: its own
            0x000e, // return-void
            0x0222,
            r as u16, // new-instance v2, R
            0x2070,
            r_int as u16,
            0x0012, // invoke-direct {v2, v1}, R.<init>(I)V: R lacks it
            0x0138,
            8, // if-eqz v1, +8
            0x0022,
            error as u16, // new-instance v0, Error: reuses v0 on a path that throws
            0x1070,
            error_init as u16,
            0x0000, // invoke-direct {v0}, Error.<init>()V
            0x0027, // throw v0
            0x2070,
            p_int as u16,
            0x0010, // invoke-direct {v0, v1}, P.<init>(I)V: on the Q, skipping Q
            0x000e, // return-void
        ];
        let mut main_def = class(&mut b, "LMain;", "Ljava/lang/Object;", None);
        main_def.direct_methods.push(Method {
            method: main,
            access: access::STATIC,
            code: Some(code(3, 0, insns)),
            ..Method::default()
        });
        let mut p_def = class(&mut b, "LP;", "Ljava/lang/Object;", Some(p_void));
        p_def.direct_methods.push(Method {
            method: p_int,
            ..Method::default()
        });
        // S() { this(0); } though S lacks (I).
        let s_insns = vec![0x0012, 0x2070, s_int as u16, 0x0001, 0x000e];
        let mut s_def = class(&mut b, "LS;", "LP;", None);
        s_def.direct_methods.push(Method {
            method: s_void,
            code: Some(code(2, 1, s_insns)),
            ..Method::default()
        });
        b.0.classes = vec![
            main_def,
            p_def,
            class(&mut b, "LQ;", "LP;", Some(q_void)),
            class(&mut b, "LR;", "LQ;", Some(r_void)),
            s_def,
        ];
        let dex = b.0;
        let t = Translator::new(&dex, &NoClassInfo);
        assert_eq!(t.forwarding_inits(&dex.classes[1]), [], "P");
        for (i, name) in [(2, "Q"), (3, "R"), (4, "S")] {
            assert_eq!(t.forwarding_inits(&dex.classes[i]), [int], "{name}");
        }
        for i in 0..dex.classes.len() {
            t.translate_class(i).unwrap();
        }
    }
}
