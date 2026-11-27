//! Members of classes outside the app that ART lets an app class use and the JVM does not.
//!
//! The framework (and the JDK) live in another class loader than the app, so on the JVM an
//! app class is never in the same runtime package as a framework class (JVMS §5.3, §5.4.4),
//! where ART compares package names: apps put classes in framework packages
//! (`android.view.JavaViewSpy`) to reach package-private and protected members. ART also
//! lets a subclass use a protected member on a receiver of any class, where the JVM verifier
//! wants one of the current class (§4.10.1.8), also when both are app classes in different
//! packages (an R8-inlined lambda calling its outer class's inherited protected method).
//! Such an access becomes an `invokedynamic`
//! whose bootstrap, `droiduin.runtime.MemberAccess`, finds the member through a private
//! lookup in its class: virtual dispatch for `invoke-virtual`, none for `invoke-super`.
//!
//! The member an access resolves to (walking the referenced class's superclasses, through
//! [`ClassInfo::member_access`](crate::translate::ClassInfo::member_access)) is bridged when
//! a class `D` outside the app declares it and it is
//! - protected, the accessing class extends `D`, and it is an instance member whose
//!   receiver is not known to be of the accessing class;
//! - protected, the accessing class does not extend `D` and has `D`'s package name;
//! - package-private and the accessing class has `D`'s package name.
//!
//! and when an app class `D` declares it, it is protected, the accessing class extends `D`
//! from another package, and it is an instance member whose receiver is not known to be of
//! the accessing class.
//!
//! Everything else stays as it was: constructors, `Object`'s members (see
//! `invoke::protected_object_owner`), other members declared by app classes, and
//! interface members (public). A public override between the referenced class and `D` is
//! not seen: that access is bridged too, with the same result.

use std::collections::HashMap;
use std::sync::atomic::{AtomicU8, Ordering::Relaxed};
use std::sync::{Mutex, OnceLock};

use super::Gen;
use crate::class::{BootstrapArg, Constant, HandleKind, MethodHandle, access};
use crate::desc::internal;
use crate::dex::{ClassDef, Dex, Reg};
use crate::translate::app::type_bytes;
use crate::translate::types::{RefType, RegType};
use crate::translate::{Translator, meta};

/// A member reference of the dex: method or field id.
#[derive(Clone, Copy)]
pub(super) enum MemberRef {
    Method(u32),
    Field(u32),
}

const UNKNOWN: u8 = 0;
/// Resolved, and not to a member [`Translator::non_public`] returns.
const PLAIN: u8 = 1;
/// Resolved to one, recorded in [`Tables::resolved`].
const NON_PUBLIC: u8 = 2;

/// The member an access resolves to, when [`Translator::non_public`] returns it.
#[derive(Clone)]
struct Resolved {
    /// Internal name of the declaring class.
    decl: String,
    flags: u16,
    /// The declaring class when the app defines it.
    app: Option<u32>,
}

/// Bits of [`Tables::classes`]: what makes a class of the dex a candidate.
const SHARED_PACKAGE: u8 = 1;
const OUTSIDE_SUPER: u8 = 2;
const ASKED: u8 = 4;
/// It extends an app class with another package name.
const APP_SUPER_ELSEWHERE: u8 = 8;

/// Per-dex answers, filled on first use from any translation thread.
pub(crate) struct Tables {
    /// Per method id, then per field id: [`UNKNOWN`], [`PLAIN`] or [`NON_PUBLIC`].
    state: Vec<AtomicU8>,
    /// The [`NON_PUBLIC`] ones, by `state` index.
    resolved: Mutex<HashMap<u32, Resolved>>,
    /// Per class def: [`ASKED`] once known, plus [`SHARED_PACKAGE`], [`OUTSIDE_SUPER`] and
    /// [`APP_SUPER_ELSEWHERE`].
    classes: Vec<AtomicU8>,
    /// One type per package (`android/view`) of the types outside the app this dex names,
    /// sorted by package.
    packages: OnceLock<Vec<u32>>,
}

impl Tables {
    pub(crate) fn new(dex: &Dex) -> Self {
        let atomics = |n| (0..n).map(|_| AtomicU8::new(UNKNOWN)).collect();
        Tables {
            state: atomics(dex.methods.len() + dex.fields.len()),
            resolved: Mutex::new(HashMap::new()),
            classes: atomics(dex.classes.len()),
            packages: OnceLock::new(),
        }
    }
}

/// The package of internal name or type descriptor bytes `name` (`""` for none).
fn package(name: &[u8]) -> &[u8] {
    let name = name.strip_prefix(b"L").unwrap_or(name);
    name.iter()
        .rposition(|&b| b == b'/')
        .map_or(&[][..], |i| &name[..i])
}

impl Translator<'_> {
    /// [`SHARED_PACKAGE`] when class `def` has the package name of a class outside the app,
    /// [`OUTSIDE_SUPER`] when it extends one other than `Object`, [`APP_SUPER_ELSEWHERE`]
    /// when it extends an app class of another package.
    fn candidate(&self, def: &ClassDef) -> u8 {
        let Some(cell) = self
            .defs
            .get(def.ty as usize)
            .and_then(|&i| self.access.classes.get(i as usize))
        else {
            return 0;
        };
        let bits = cell.load(Relaxed);
        if bits & ASKED != 0 {
            return bits;
        }
        let dex = self.dex;
        let pkg = |t: &u32| package(type_bytes(dex, *t));
        let packages = self.access.packages.get_or_init(|| {
            let mut v: Vec<u32> = (0..dex.types.len() as u32)
                .filter(|&t| {
                    type_bytes(dex, t).starts_with(b"L")
                        && self.app.class_of(self.dex_index, t).is_none()
                        // Neither the framework nor the JDK has classes without a package.
                        && !pkg(&t).is_empty()
                })
                .collect();
            v.sort_unstable_by(|a, b| pkg(a).cmp(pkg(b)));
            v.dedup_by(|a, b| pkg(a) == pkg(b));
            v
        });
        let mut bits = ASKED;
        let this = package(type_bytes(dex, def.ty));
        if packages.binary_search_by(|t| pkg(t).cmp(this)).is_ok() {
            bits |= SHARED_PACKAGE;
        }
        let (mut dex, mut sup_def) = (self.dex_index, def);
        // Dex forbids cycles; the bound only keeps a malformed one finite.
        for _ in 0..64 {
            let Some(sup) = sup_def.superclass else { break };
            match self.app.class_of(dex, sup) {
                Some(c) => {
                    (dex, sup_def) = self.app.def(c);
                    if package(type_bytes(&self.app.dexes[dex], sup_def.ty)) != this {
                        bits |= APP_SUPER_ELSEWHERE;
                    }
                }
                None => {
                    if type_bytes(&self.app.dexes[dex], sup) != b"Ljava/lang/Object;" {
                        bits |= OUTSIDE_SUPER;
                    }
                    break;
                }
            }
        }
        cell.store(bits, Relaxed);
        bits
    }

    /// The member `r` resolves to when a class outside the app declares it and it is neither
    /// public nor private, or an app class declares it and it is protected. Cached per dex.
    fn non_public(&self, r: MemberRef) -> Option<Resolved> {
        let slot = match r {
            MemberRef::Method(m) => m as usize,
            MemberRef::Field(f) => self.dex.methods.len() + f as usize,
        };
        let cell = self.access.state.get(slot)?;
        match cell.load(Relaxed) {
            PLAIN => return None,
            NON_PUBLIC => {
                return self
                    .access
                    .resolved
                    .lock()
                    .unwrap()
                    .get(&(slot as u32))
                    .cloned();
            }
            _ => {}
        }
        let found = self.resolve_non_public(r);
        if let Some(f) = &found {
            self.access
                .resolved
                .lock()
                .unwrap()
                .insert(slot as u32, f.clone());
        }
        cell.store(if found.is_some() { NON_PUBLIC } else { PLAIN }, Relaxed);
        found
    }

    /// [`Self::non_public`], uncached.
    fn resolve_non_public(&self, r: MemberRef) -> Option<Resolved> {
        let d = self.dex;
        let (class, name, desc) = match r {
            MemberRef::Method(m) => {
                let m = d.methods[m as usize];
                (m.class, m.name, meta::method_descriptor(d, m.proto).ok()?)
            }
            MemberRef::Field(f) => {
                let f = d.fields[f as usize];
                (f.class, f.name, d.type_desc(f.ty).into_owned())
            }
        };
        let owner = d.type_desc(class);
        if !owner.starts_with('L') || d.strings[name as usize].starts_with(b"<") {
            return None;
        }
        let mut c = internal(&owner).to_owned();
        // App classes on the way: the walk ends at one that declares the member.
        if let Some(mut app_class) = self.app.class_of(self.dex_index, class) {
            for _ in 0..64 {
                let (i, def) = self.app.def(app_class);
                let dx = &self.app.dexes[i];
                if let Some(flags) = declares(d, r, dx, def) {
                    let flags = flags as u16;
                    let protected =
                        flags & (access::PROTECTED | access::STATIC) == access::PROTECTED;
                    return protected.then(|| Resolved {
                        decl: internal(&dx.type_desc(def.ty)).to_owned(),
                        flags,
                        app: Some(app_class),
                    });
                }
                let sup = def.superclass?;
                match self.app.class_of(i, sup) {
                    Some(s) => app_class = s,
                    None => {
                        c = internal(&dx.type_desc(sup)).to_owned();
                        break;
                    }
                }
            }
        }
        let name = d.str(name);
        for _ in 0..64 {
            if c == "java/lang/Object" {
                return None;
            }
            if let Some(flags) = self.app.info.member_access(&c, &name, &desc) {
                let open = flags & (access::PUBLIC | access::PRIVATE) == 0;
                return open.then_some(Resolved {
                    decl: c,
                    flags,
                    app: None,
                });
            }
            c = self.app.info.supers(&c)?.superclass?;
        }
        None
    }

    /// Whether class `def` extends the class named `target`.
    fn extends(&self, def: &ClassDef, target: &str) -> bool {
        def.superclass
            .is_some_and(|t| self.is_or_extends(internal(&self.dex.type_desc(t)), target))
    }

    /// Whether class `def` of this dex extends app class `of`.
    fn app_extends(&self, def: &ClassDef, of: u32) -> bool {
        self.app
            .class_of(self.dex_index, def.ty)
            .is_some_and(|c| self.app_chain_reaches(c, of))
    }

    /// Whether dex type `ty` is class `of` or an app class extending it.
    pub(super) fn app_subclass(&self, ty: u32, of: u32) -> bool {
        if ty == of {
            return true;
        }
        match (
            self.app.class_of(self.dex_index, ty),
            self.app.class_of(self.dex_index, of),
        ) {
            (Some(c), Some(of)) => self.app_chain_reaches(c, of),
            _ => false,
        }
    }

    /// Whether instance method `method` resolves, walking app classes up from the class it
    /// names, to one no subclass overrides (final, or of a final class) that class `def` may
    /// call with `invokevirtual` on a receiver of any class: public, or in `def`'s package
    /// (the JVM checks a protected receiver only across packages, JVMS §4.10.1.8). Virtual
    /// dispatch then runs that method whatever the receiver, as `invoke-super` does.
    pub(super) fn final_app_method(&self, def: &ClassDef, method: u32) -> bool {
        let d = self.dex;
        let r = MemberRef::Method(method);
        let Some(mut c) = self
            .app
            .class_of(self.dex_index, d.methods[method as usize].class)
        else {
            return false;
        };
        for _ in 0..64 {
            let (i, decl) = self.app.def(c);
            let dx = &self.app.dexes[i];
            if let Some(flags) = declares(d, r, dx, decl) {
                let (flags, class) = (flags as u16, decl.access as u16);
                let sealed = (flags | class) & access::FINAL != 0;
                let instance = flags & (access::STATIC | access::PRIVATE) == 0;
                let callable = flags & access::PUBLIC != 0
                    || package(type_bytes(dx, decl.ty)) == package(type_bytes(d, def.ty));
                return sealed && instance && callable;
            }
            match self.app.superclass(c) {
                Some(s) => c = s,
                None => return false,
            }
        }
        false
    }

    /// Whether app class `c`'s superclass chain reaches app class `of`.
    fn app_chain_reaches(&self, mut c: u32, of: u32) -> bool {
        for _ in 0..64 {
            match self.app.superclass(c) {
                Some(s) if s == of => return true,
                Some(s) => c = s,
                None => return false,
            }
        }
        false
    }
}

/// The access flags of the member `r` of dex `d` names when class `def` of dex `dx` declares
/// it.
fn declares(d: &Dex, r: MemberRef, dx: &Dex, def: &ClassDef) -> Option<u32> {
    let ty = type_bytes;
    match r {
        MemberRef::Method(m) => {
            let m = d.methods[m as usize];
            let p = &d.protos[m.proto as usize];
            def.direct_methods
                .iter()
                .chain(&def.virtual_methods)
                .find(|o| {
                    let o = dx.methods[o.method as usize];
                    let q = &dx.protos[o.proto as usize];
                    dx.strings[o.name as usize] == d.strings[m.name as usize]
                        && ty(dx, q.return_type) == ty(d, p.return_type)
                        && q.params.len() == p.params.len()
                        && q.params
                            .iter()
                            .zip(&p.params)
                            .all(|(&a, &b)| ty(dx, a) == ty(d, b))
                })
                .map(|o| o.access)
        }
        MemberRef::Field(f) => {
            let f = d.fields[f as usize];
            def.static_fields
                .iter()
                .chain(&def.instance_fields)
                .find(|o| {
                    let o = dx.fields[o.field as usize];
                    dx.strings[o.name as usize] == d.strings[f.name as usize]
                        && ty(dx, o.ty) == ty(d, f.ty)
                })
                .map(|o| o.access)
        }
    }
}

impl Gen<'_, '_> {
    /// The declaring class to bridge an access to member `r` through (see the module doc),
    /// or `None` to emit it as is. `receiver` holds the receiver of an instance access whose
    /// receiver the JVM checks (not `invoke-super`'s, which is cast to the current class).
    pub(super) fn bridged(
        &self,
        pre: &[RegType],
        r: MemberRef,
        receiver: Option<Reg>,
    ) -> Option<String> {
        let t = self.t;
        let bits = t.candidate(self.def);
        let foreign = |r: Reg| match Self::ref_type(pre, r) {
            RefType::Known(ty) => !t.app_subclass(ty.0, self.def.ty),
            RefType::Null | RefType::UninitThis => false,
            _ => true,
        };
        let unproven =
            bits & (OUTSIDE_SUPER | APP_SUPER_ELSEWHERE) != 0 && receiver.is_some_and(foreign);
        if bits & SHARED_PACKAGE == 0 && !unproven {
            return None;
        }
        let Resolved { decl, flags, app } = t.non_public(r)?;
        let this = type_bytes(self.dex, self.def.ty);
        if let Some(decl_class) = app {
            let bridge = unproven
                && package(this) != package(decl.as_bytes())
                && t.app_extends(self.def, decl_class);
            return bridge.then_some(decl);
        }
        let protected = flags & access::PROTECTED != 0;
        let bridge = match protected && t.extends(self.def, &decl) {
            true => unproven,
            false => package(this) == package(decl.as_bytes()),
        };
        bridge.then_some(decl)
    }

    /// Emits the `invokedynamic` for a bridged access to member `name` of class `decl`, of
    /// reference kind `kind`, with call site descriptor `site`.
    pub(super) fn bridge(&mut self, name: &str, site: &str, decl: String, kind: HandleKind) {
        let bootstrap = MethodHandle {
            kind: HandleKind::InvokeStatic,
            owner: "droiduin/runtime/MemberAccess".to_owned(),
            name: "bootstrap".to_owned(),
            desc: "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;\
                   Ljava/lang/invoke/MethodType;Ljava/lang/String;I)Ljava/lang/invoke/CallSite;"
                .to_owned(),
            interface: false,
        };
        let args = [
            BootstrapArg::Const(Constant::String(decl.into())),
            BootstrapArg::Const(Constant::Int(kind as i32)),
        ];
        self.c.invokedynamic(name, site, &bootstrap, &args);
    }
}

#[cfg(test)]
mod tests {
    use super::package;

    #[test]
    fn packages() {
        assert_eq!(package(b"Landroid/view/View;"), b"android/view");
        assert_eq!(package(b"android/view/View"), b"android/view");
        assert_eq!(package(b"LMain;"), b"");
    }
}
