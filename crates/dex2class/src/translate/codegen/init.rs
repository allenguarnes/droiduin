//! Constructor calls R8 rewrote, and the constructors the translator adds for them.
//!
//! R8 deletes trivial constructors and calls an ancestor's constructor directly: on a new
//! instance (`new-instance C`, then `invoke-direct X.<init>`, `X` an ancestor of `C`), or
//! on `this` from a constructor of a subclass of `C`, skipping `C`. ART runs only `X`'s
//! constructor, even when `C` (or a class between `C` and `X`) declares one with the same
//! proto: its body and field initializers never run. The JVM verifier wants a new instance
//! initialized by its own class's constructor and `this` by its own or its direct
//! superclass's (JVMS §4.10.1.9 `invokespecial`). So such call sites name `C`
//! ([`init_owner`]) and call a constructor the translator adds:
//!
//! - **Bypass** (`X` above `C`): `C.<init>(params, k markers)`, which does nothing but pass
//!   its arguments up, through bypass constructors with one marker fewer on each class in
//!   between, to `X.<init>(params)`. `k` is the number of superclass steps from `C` to `X`,
//!   so bypasses to different ancestors never share a descriptor. The marker type is
//!   [`MARKER`], a framework class no app names, so a bypass never collides with an app's
//!   constructor; call sites pass `null` for it, which the verifier accepts without
//!   loading the class.
//! - **Forwarding** (`X == C`, `C` lacks the proto: the call resolves on an ancestor):
//!   `C.<init>(params)`, passed to the direct superclass's constructor with the same proto,
//!   and so on up to the first class declaring it.
//!
//! Every class on the way must be one the app defines: only those get constructors. A
//! framework or JDK class between `C` and `X` is a hard limit, since a constructor can only
//! call its own class's or its direct superclass's: the last app class passes the arguments
//! to its superclass's constructor with the same proto, which then runs.
//!
//! Dex the app loads at runtime is translated after its install-time jar, whose classes
//! can't get constructors any more:
//!
//! - A new instance of such a class is created by an `invokedynamic` instead
//!   ([`Gen::ancestor_init`]): `droiduin.runtime.AncestorInit` runs `X`'s constructor on a
//!   new `C`, as Java serialization does.
//! - A subclass's constructor can only call one its superclass declares. R8 removes the
//!   constructors of classes it never instantiates (abstract bases), so subclasses in
//!   runtime dex call past them; every app class without constructors gets a bypass to
//!   each constructor of its nearest ancestor that declares any, ahead of time
//!   ([`synthetic_inits`]), and runtime call sites and bypasses go through it when the
//!   class has it ([`bypass_markers`]).
//!
//! [`synthetic_inits`] plans every such constructor for the whole app before translation
//! (a call in one dex may need one on a class of another dex), from a linear scan of each
//! method's code units: the receiver of a constructor call may be any `new-instance` into
//! its register in the method, the constructor's `this` register, or a `move-object` copy
//! of one (R8 copies `this` into the range of an `invoke-direct/range`). Candidates whose
//! class is not the called class or below it are skipped.

use super::{Gen, jtype_of_desc};
use crate::class::{self, ClassFile, JType, Method as JMethod};
use crate::desc::internal;
use crate::dex::*;
use crate::translate::app::{App, type_bytes};
use crate::translate::types::{REF, RefType, RegType, new_instance_class};
use crate::translate::{Translator, meta};
use crate::{Error, Result};

/// Type of the trailing marker parameters of bypass constructors.
pub const MARKER: &str = "Ldroiduin/Internal;";

/// A constructor added to `class`: `proto` (of dex `dex`, descriptor `desc`) followed by
/// `markers` [`MARKER`] parameters; a bypass when `markers > 0`, else forwarding.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) struct SyntheticInit {
    pub(crate) class: u32,
    pub(crate) markers: u8,
    pub(crate) desc: String,
    pub(crate) dex: u32,
    pub(crate) proto: u32,
}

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

    /// For a constructor call `<init>` declared in `callee` on receiver `recv`: the class of
    /// the new instance, when it lies outside the classes being translated and `callee` is
    /// a proper ancestor of it. Such a call can't name a constructor added to the class
    /// (module docs), so it goes through [`ancestor_init`](Self::ancestor_init).
    pub(super) fn ancestor_init_class(
        &self,
        pre: &[RegType],
        recv: Reg,
        callee: u32,
    ) -> Option<u32> {
        let RefType::Uninit(at) = Self::ref_type(pre, recv) else {
            return None;
        };
        let class = new_instance_class(self.insns, at)?;
        let (app, dex) = (self.t.app, self.t.dex_index);
        if class == callee || app.class_of(dex, class).is_some() {
            return None;
        }
        let d = &app.dexes[dex];
        extends(app, &d.type_desc(class), type_bytes(d, callee)).then_some(class)
    }

    /// Creates the `class` (internal name) a constructor call on new-instance receiver
    /// `recv` initializes with `callee`'s constructor of descriptor `desc` (arguments on
    /// the stack, the receiver not), and stores it in every register holding that
    /// uninitialized instance that is live after instruction `i`.
    pub(super) fn ancestor_init(
        &mut self,
        i: usize,
        pre: &[RegType],
        recv: Reg,
        class: &str,
        callee: &str,
        desc: &str,
    ) {
        let bootstrap = class::MethodHandle {
            kind: class::HandleKind::InvokeStatic,
            owner: "droiduin/runtime/AncestorInit".to_owned(),
            name: "bootstrap".to_owned(),
            desc: "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;\
                   Ljava/lang/invoke/MethodType;Ljava/lang/String;)Ljava/lang/invoke/CallSite;"
                .to_owned(),
            interface: false,
        };
        let params = &desc[..desc.rfind(')').map_or(desc.len(), |p| p + 1)];
        let site = format!("{params}L{class};");
        let args = [class::BootstrapArg::Const(class::Constant::String(
            callee.into(),
        ))];
        self.c.invokedynamic("init", &site, &bootstrap, &args);
        let uninit = pre[recv as usize].ref_type;
        let live: Vec<Reg> = (0..pre.len() as Reg)
            .filter(|&r| pre[r as usize].ref_type == uninit && self.post(i, r) & REF != 0)
            .collect();
        match live.split_last() {
            Some((last, rest)) => {
                for &r in rest {
                    self.c.dup();
                    self.store(REF, r);
                }
                self.store(REF, *last);
            }
            None => self.c.pop(),
        }
    }
}

/// Marker parameters of the bypass a constructor call `callee.<init>` (proto `proto`)
/// naming `owner` (all of dex `dex`) goes through: the superclass steps from `owner` up to
/// `callee`. Classes translated before on the way (dex loaded at runtime) take part
/// when they declare the bypass for the rest of the way ([`loaded_steps`]); else the steps
/// end at the first class the app does not define when `callee` lies beyond it. 0 for a
/// plain call: `owner` is `callee`, or not below it.
pub(crate) fn bypass_markers(app: &App, dex: usize, owner: u32, callee: u32, proto: u32) -> u8 {
    if owner == callee {
        return 0;
    }
    let target = type_bytes(&app.dexes[dex], callee);
    let init = (dex, proto);
    let Some(mut class) = app.class_of(dex, owner) else {
        return loaded_steps(app, &app.dexes[dex].type_desc(owner), target, init).unwrap_or(0);
    };
    for k in 1..=u8::MAX {
        let (d, def) = app.def(class);
        let Some(sup) = def.superclass else { return 0 };
        if type_bytes(&app.dexes[d], sup) == target {
            return k;
        }
        match app.class_of(d, sup) {
            Some(c) => class = c,
            None => {
                let sup = app.dexes[d].type_desc(sup);
                if let Some(rest) = loaded_steps(app, &sup, target, init) {
                    return k.saturating_add(rest);
                }
                let beyond = app.class_of(dex, callee).is_none() && extends(app, &sup, target);
                return if beyond { k } else { 0 };
            }
        }
    }
    0
}

/// The superclass steps from the class with descriptor `desc`, which no dex of the app
/// defines, up to `target`, if that class declares the bypass with as many markers to the
/// constructor of proto `init` (dex, proto)
/// ([`ClassInfo::declares_bypass`](crate::translate::ClassInfo::declares_bypass)): a class
/// of the app's install-time jar, seen from dex loaded at runtime.
fn loaded_steps(app: &App, desc: &str, target: &[u8], init: (usize, u32)) -> Option<u8> {
    let target = internal(std::str::from_utf8(target).unwrap_or_default());
    let from = internal(desc);
    let mut name = from.to_owned();
    for k in 1..=u8::MAX {
        let sup = app.info.supers(&name)?.superclass?;
        if sup == target {
            let desc = meta::method_descriptor(&app.dexes[init.0], init.1).ok()?;
            return app
                .info
                .declares_bypass(from, &with_markers(&desc, k))
                .then_some(k);
        }
        name = sup;
    }
    None
}

/// Whether the class with descriptor `desc`, which no dex of the app defines, is `target`
/// or below it, per [`ClassInfo::supers`](crate::translate::ClassInfo::supers).
fn extends(app: &App, desc: &str, target: &[u8]) -> bool {
    let target = internal(std::str::from_utf8(target).unwrap_or_default());
    let mut name = internal(desc).to_owned();
    for _ in 0..64 {
        if name == target {
            return true;
        }
        match app.info.supers(&name).and_then(|s| s.superclass) {
            Some(s) => name = s,
            None => return false,
        }
    }
    false
}

/// Whether `class` declares a constructor with proto `proto` of `dex`.
fn declares(app: &App, class: u32, dex: usize, proto: u32) -> bool {
    let (d, def) = app.def(class);
    let (a, b) = (&app.dexes[d], &app.dexes[dex]);
    def.direct_methods.iter().any(|m| {
        let m = a.methods[m.method as usize];
        a.strings[m.name as usize] == b"<init>"
            && if d == dex {
                m.proto == proto
            } else {
                let (p, q) = (&a.protos[m.proto as usize], &b.protos[proto as usize]);
                p.params.len() == q.params.len()
                    && p.params
                        .iter()
                        .zip(&q.params)
                        .all(|(&x, &y)| type_bytes(a, x) == type_bytes(b, y))
            }
    })
}

/// The constructors to add to the classes of `app`, sorted and deduplicated, per the
/// module docs. Classes are scanned in parallel.
pub(crate) fn synthetic_inits(app: &App) -> Vec<SyntheticInit> {
    let classes: Vec<(usize, &ClassDef)> = (app.dexes.iter().enumerate())
        .flat_map(|(d, dex)| dex.classes.iter().map(move |def| (d, def)))
        .collect();
    let workers = std::thread::available_parallelism()
        .map_or(1, |p| p.get())
        .min(classes.len().max(1));
    let (classes, voids) = (
        &classes,
        &app.dexes.iter().map(void_proto).collect::<Vec<_>>(),
    );
    let mut out: Vec<SyntheticInit> = std::thread::scope(|s| {
        let handles: Vec<_> = (0..workers)
            .map(|w| {
                s.spawn(move || {
                    let mut out = Vec::new();
                    for &(d, def) in classes.iter().skip(w).step_by(workers) {
                        class_inits(app, d, def, voids, &mut out);
                    }
                    out
                })
            })
            .collect();
        (handles.into_iter())
            .flat_map(|h| h.join().expect("synthetic_inits worker panicked"))
            .collect()
    });
    out.sort_unstable();
    out.dedup_by(|a, b| (a.class, a.markers, &a.desc) == (b.class, b.markers, &b.desc));
    out
}

/// Appends to `out` the constructors class `def` of dex `d` needs added, unsorted. `voids`:
/// each dex's [`void_proto`].
fn class_inits(
    app: &App,
    d: usize,
    def: &ClassDef,
    voids: &[Option<u32>],
    out: &mut Vec<SyntheticInit>,
) {
    let dex = &app.dexes[d];
    let mut add = |class: u32, markers: u8, dex: usize, proto: u32| {
        let desc = meta::method_descriptor(&app.dexes[dex], proto).unwrap_or_default();
        out.push(SyntheticInit {
            class,
            markers,
            desc,
            dex: dex as u32,
            proto,
        });
    };
    // `(register, class, whether it is the constructor's this)`, deduplicated.
    let mut news: Vec<(u16, u32, bool)> = Vec::new();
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
                // move-object, /from16, /16: the copy may be the receiver too.
                0x07..=0x09 => {
                    let (dst, src) = match u[0] & 0xff {
                        0x07 => ((u[0] >> 8) & 0xf, u[0] >> 12),
                        0x08 => (u[0] >> 8, u[1]),
                        _ => (u[1], u[2]),
                    };
                    for i in 0..news.len() {
                        let copy = (dst, news[i].1, news[i].2);
                        if news[i].0 == src && !news.contains(&copy) {
                            news.push(copy);
                        }
                    }
                    continue;
                }
                0x70 if u[0] >> 12 > 0 => (u[1], u[2] & 0xf),
                0x76 if u[0] >> 8 > 0 => (u[1], u[2]),
                _ => continue,
            };
            // An index out of range fails the method's translation later.
            let Some(&callee) = dex.methods.get(op as usize) else {
                continue;
            };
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
                let Some(c) = app.class_of(d, owner) else {
                    continue;
                };
                if owner != callee.class {
                    // Bypasses on `owner` and the app classes above it, one marker
                    // fewer per step.
                    let k = bypass_markers(app, d, owner, callee.class, callee.proto);
                    add_bypasses(app, &mut add, c, k, d, callee.proto);
                    continue;
                }
                // Forwarding constructors up to the first class declaring it.
                let mut c = Some(c);
                for _ in 0..u8::MAX {
                    match c {
                        Some(class) if !declares(app, class, d, callee.proto) => {
                            add(class, 0, d, callee.proto);
                            c = app.superclass(class);
                        }
                        _ => break,
                    }
                }
            }
        }
    }
    // Classes without constructors, for subclasses in dex loaded at runtime (module docs).
    if def.access & access::INTERFACE != 0 || has_init(dex, def) {
        return;
    }
    let Some(class) = app.class_of(d, def.ty) else {
        return;
    };
    // The nearest ancestor declaring a constructor, `k` steps up.
    let mut c = class;
    for k in 1..=u8::MAX {
        let (cd, cdef) = app.def(c);
        let Some(sup) = cdef.superclass else { break };
        match app.class_of(cd, sup) {
            Some(s) if !has_init(&app.dexes[app.def(s).0], app.def(s).1) => c = s,
            Some(s) => {
                let (sd, sdef) = app.def(s);
                let sdex = &app.dexes[sd];
                for m in &sdef.direct_methods {
                    let mi = sdex.methods[m.method as usize];
                    if sdex.strings[mi.name as usize] == b"<init>"
                        && m.access & (access::STATIC | access::PRIVATE) == 0
                    {
                        add_bypasses(app, &mut add, class, k, sd, mi.proto);
                    }
                }
                break;
            }
            // Outside the app: its no-argument constructor, which `Object` has.
            None => {
                if let Some(p) = voids[cd] {
                    add_bypasses(app, &mut add, class, k, cd, p);
                }
                break;
            }
        }
    }
}

/// Adds the bypasses on `class` and the classes above it, `markers` down to 1, to proto
/// `proto` of dex `dex`.
fn add_bypasses(
    app: &App,
    add: &mut impl FnMut(u32, u8, usize, u32),
    class: u32,
    markers: u8,
    dex: usize,
    proto: u32,
) {
    let mut c = Some(class);
    for k in (1..=markers).rev() {
        let Some(class) = c else { break };
        add(class, k, dex, proto);
        c = app.superclass(class);
    }
}

/// Whether `def` declares a constructor.
fn has_init(dex: &Dex, def: &ClassDef) -> bool {
    def.direct_methods.iter().any(|m| {
        m.access & access::STATIC == 0
            && dex.strings[dex.methods[m.method as usize].name as usize] == b"<init>"
    })
}

/// The proto `()V` of `dex`, if it has one.
fn void_proto(dex: &Dex) -> Option<u32> {
    dex.protos
        .iter()
        .position(|p| p.params.is_empty() && dex.type_desc(p.return_type) == "V")
        .map(|p| p as u32)
}

/// `desc` with `markers` [`MARKER`] parameters appended.
pub(crate) fn with_markers(desc: &str, markers: u8) -> String {
    let end = desc.find(')').unwrap_or(desc.len());
    let mut s = String::with_capacity(desc.len() + markers as usize * MARKER.len());
    s.push_str(&desc[..end]);
    for _ in 0..markers {
        s.push_str(MARKER);
    }
    s.push_str(&desc[end..]);
    s
}

/// Constructor `init` of `def` (public, synthetic): passes its arguments to its direct
/// superclass's constructor, a bypass with one marker fewer while one is left beyond the
/// first, else the one with the same proto.
pub(crate) fn synthetic_init(
    t: &Translator,
    def: &ClassDef,
    init: &SyntheticInit,
    cf: &mut ClassFile,
) -> Result<JMethod> {
    let dex = &t.app.dexes[init.dex as usize];
    let sup = def
        .superclass
        .ok_or_else(|| Error("added constructor without a superclass".into()))?;
    let mut c = cf.code();
    c.load(JType::Ref, 0);
    let mut slot = 1;
    for &p in &dex.protos[init.proto as usize].params {
        let ty = jtype_of_desc(&dex.type_desc(p));
        c.load(ty, slot);
        slot += ty.slots();
    }
    let up = init.markers.saturating_sub(1);
    for _ in 0..up {
        c.aconst_null();
    }
    let sup = t.dex.type_desc(sup);
    c.invokespecial(internal(&sup), "<init>", &with_markers(&init.desc, up));
    c.return_void();
    let mut m = JMethod::new(
        class::access::PUBLIC | class::access::SYNTHETIC,
        "<init>",
        &with_markers(&init.desc, init.markers),
    );
    m.code = Some(c.finish(slot + init.markers as u16)?);
    Ok(m)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::translate::NoClassInfo;

    /// `(descriptor, markers)` of the constructors added to class def `def` of dex `dex`.
    fn added(app: &App, dex: usize, def: usize) -> Vec<(String, u8)> {
        let inits = app.inits_of(app.class_at(dex, def));
        inits
            .iter()
            .map(|s| (with_markers(&s.desc, s.markers), s.markers))
            .collect()
    }

    /// Translates every class of `app`.
    fn translate_all(app: &App) {
        for (d, dex) in app.dexes.iter().enumerate() {
            let t = Translator::new(app, d);
            for i in 0..dex.classes.len() {
                t.translate_class(i).unwrap();
            }
        }
    }

    const BYPASS_1: &str = "(Ldroiduin/Internal;)V";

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
    fn skipped_constructors_get_bypasses() {
        let mut b = DexBuilder::default();
        let object_init = b.method("Ljava/lang/Object;", "<init>", &[], "V");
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
        // F extends G; F's constructor initializes a copy of `this` with Object.<init>()V,
        // skipping G.
        let g_init = b.method("LG;", "<init>", &["I"], "V");
        let f_init = b.method("LF;", "<init>", &["I"], "V");
        let mut f_def = class(&mut b, "LF;", "LG;", None);
        f_def.direct_methods.push(Method {
            method: f_init,
            code: Some(Code {
                registers: 3,
                ins: 2,
                outs: 1,
                insns: vec![
                    0x1007, // move-object v0, v1 (this)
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
        let dexes = [b.0];
        let app = App::new(&dexes, &NoClassInfo);
        let bypass_2 = "(Ldroiduin/Internal;Ldroiduin/Internal;)V";
        let one = || vec![(BYPASS_1.to_owned(), 1)];
        // A is initialized by Object.<init>()V; C too, two steps up (through B).
        assert_eq!(added(&app, 0, 1), one(), "A");
        assert_eq!(added(&app, 0, 2), one(), "B");
        assert_eq!(added(&app, 0, 3), [(bypass_2.to_owned(), 2)], "C");
        // F's `this` call skips G: G passes it on; F itself needs none.
        assert_eq!(added(&app, 0, 4), one(), "G");
        assert_eq!(added(&app, 0, 5), [], "F");
        // No constructor: a bypass to Object's, for subclasses in dex loaded later.
        assert_eq!(added(&app, 0, 0), one(), "Main");
        translate_all(&app);
    }

    #[test]
    fn calls_resolving_on_an_ancestor_get_forwarding_ones() {
        let mut b = DexBuilder::default();
        let p_void = b.method("LP;", "<init>", &[], "V");
        let p_int = b.method("LP;", "<init>", &["I"], "V");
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
        let dexes = [b.0];
        let app = App::new(&dexes, &NoClassInfo);
        let forward = ("(I)V".to_owned(), 0);
        assert_eq!(added(&app, 0, 1), [], "P");
        // Q forwards for R, and bypasses itself for `P.<init>(I)` on a new Q.
        let bypass = ("(ILdroiduin/Internal;)V".to_owned(), 1);
        assert_eq!(added(&app, 0, 2), [forward.clone(), bypass], "Q");
        for (i, name) in [(3, "R"), (4, "S")] {
            assert_eq!(added(&app, 0, i), std::slice::from_ref(&forward), "{name}");
        }
        translate_all(&app);
    }

    #[test]
    fn constructors_are_added_across_dex_files() {
        // classes.dex: A, and B extends A, both declaring ()V. classes2.dex: Main, which
        // initializes a new B with A.<init>()V, and a new A with A.<init>(I)V, which A lacks
        // (its superclass Object neither: the call fails, as on ART).
        let mut b = DexBuilder::default();
        let a_init = b.method("LA;", "<init>", &[], "V");
        let b_init = b.method("LB;", "<init>", &[], "V");
        let mut lib = vec![
            class(&mut b, "LA;", "Ljava/lang/Object;", Some(a_init)),
            class(&mut b, "LB;", "LA;", Some(b_init)),
        ];
        lib[1].direct_methods[0].code = None;
        let lib = Dex {
            classes: lib,
            ..b.0
        };
        let mut b = DexBuilder::default();
        let a_init = b.method("LA;", "<init>", &[], "V");
        let a_int = b.method("LA;", "<init>", &["I"], "V");
        let main = b.method("LMain;", "m", &[], "V");
        let (a, bt) = (b.t("LA;"), b.t("LB;"));
        let insns = vec![
            0x0022,
            bt as u16, // new-instance v0, B
            0x1070,
            a_init as u16,
            0x0000, // invoke-direct {v0}, A.<init>()V
            0x0122,
            a as u16, // new-instance v1, A
            0x0212,   // const/4 v2, 0
            0x2070,
            a_int as u16,
            0x0021, // invoke-direct {v1, v2}, A.<init>(I)V
            0x000e, // return-void
        ];
        let mut main_def = class(&mut b, "LMain;", "Ljava/lang/Object;", None);
        main_def.direct_methods.push(Method {
            method: main,
            access: access::STATIC,
            code: Some(Code {
                registers: 3,
                ins: 0,
                outs: 2,
                insns,
                tries: Vec::new(),
            }),
            ..Method::default()
        });
        b.0.classes = vec![main_def];
        let dexes = [lib, b.0];
        let app = App::new(&dexes, &NoClassInfo);
        assert_eq!(added(&app, 0, 0), [("(I)V".to_owned(), 0)], "A");
        assert_eq!(added(&app, 0, 1), [(BYPASS_1.to_owned(), 1)], "B");
        assert_eq!(added(&app, 1, 0), [(BYPASS_1.to_owned(), 1)], "Main");
        translate_all(&app);
    }

    #[test]
    fn classes_without_constructors_get_bypasses_to_the_nearest_ones() {
        let mut b = DexBuilder::default();
        let p_int = b.method("LP;", "<init>", &["I"], "V");
        let p_private = b.method("LP;", "<init>", &["J"], "V");
        let mut p = class(&mut b, "LP;", "Ljava/lang/Object;", Some(p_int));
        p.direct_methods.push(Method {
            method: p_private,
            access: access::PRIVATE,
            ..Method::default()
        });
        // Q and R (below Q) have none: Q's bypass is one step from P's constructor, R's two.
        // S has none either, below Object (its no-argument constructor, `()V` of the dex).
        b.method("LS;", "run", &[], "V");
        b.0.classes = vec![
            p,
            class(&mut b, "LQ;", "LP;", None),
            class(&mut b, "LR;", "LQ;", None),
            class(&mut b, "LS;", "Ljava/lang/Object;", None),
        ];
        let dexes = [b.0];
        let app = App::new(&dexes, &NoClassInfo);
        let int_1 = "(ILdroiduin/Internal;)V".to_owned();
        let int_2 = "(ILdroiduin/Internal;Ldroiduin/Internal;)V".to_owned();
        assert_eq!(added(&app, 0, 0), [], "P");
        assert_eq!(added(&app, 0, 1), [(int_1, 1)], "Q");
        assert_eq!(added(&app, 0, 2), [(int_2, 2)], "R");
        assert_eq!(added(&app, 0, 3), [(BYPASS_1.to_owned(), 1)], "S");
        translate_all(&app);
    }

    #[test]
    fn markers_go_last() {
        assert_eq!(with_markers("(IJ)V", 0), "(IJ)V");
        assert_eq!(
            with_markers("(I)V", 2),
            "(ILdroiduin/Internal;Ldroiduin/Internal;)V"
        );
    }
}
