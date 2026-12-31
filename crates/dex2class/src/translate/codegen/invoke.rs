//! Method calls: `invoke-*` (with interface owners for statics, supers and interface
//! privates, a direct owner for supers to indirect superinterfaces, and the receiver's class
//! for `Object`'s protected methods), `invoke-polymorphic`'s receiver, `invoke-custom` to
//! `invokedynamic`, and dex method handles as JVM `CONSTANT_MethodHandle`s. Some calls go
//! to framework stand-ins instead ([`super::redirect`]).
//!
//! Spec references: JVMS §4.4.8 (method handles), §4.7.23 (bootstrap methods),
//! §4.10.1.8 (protected access), §6.5 `invokedynamic`; dex `call_site_item` and
//! `method_handle_item`. Reflective uses of a member first open it
//! ([`super::redirect::before`]).

use super::bridge::MemberRef;
use super::{Gen, init, redirect};
use crate::class::{BootstrapArg, Constant, HandleKind, JStr, MethodHandle as JHandle};
use crate::desc::internal;
use crate::dex::*;
use crate::translate::types::{REF, RefType, RegType, cat_of_desc};
use crate::translate::{Translator, meta};
use crate::{Error, Result};

impl Gen<'_, '_> {
    pub(super) fn invoke(
        &mut self,
        i: usize,
        pre: &[RegType],
        kind: InvokeKind,
        method: u32,
        args: &[Reg],
    ) -> Result<()> {
        let d = self.dex;
        let m = d.methods[method as usize];
        let p = &d.protos[m.proto as usize];
        let init = kind == InvokeKind::Direct && d.strings[m.name as usize] == b"<init>";
        if init && let Some(class) = self.ancestor_init_class(pre, args[0], m.class) {
            self.load_args(pre, &p.params, &args[1..]);
            let class = internal(&d.type_desc(class)).to_owned();
            let callee = internal(&d.type_desc(m.class)).to_owned();
            let desc = meta::method_descriptor(d, m.proto)?;
            self.ancestor_init(i, pre, args[0], &class, &callee, &desc);
            return Ok(());
        }
        let as_virtual = kind == InvokeKind::Super && self.super_as_virtual(pre, args[0], method);
        let kind = if as_virtual {
            InvokeKind::Virtual
        } else {
            kind
        };
        self.before_invoke(kind, method, args)?;
        if kind != InvokeKind::Static {
            if as_virtual {
                self.load_super_receiver(pre, args[0], m.class);
            } else if init {
                // Uninitialized: never cast.
                self.load(REF, args[0]);
            } else if matches!(kind, InvokeKind::Direct | InvokeKind::Super) {
                self.load_special_receiver(pre, args[0]);
            } else {
                self.load_ref(pre, args[0], m.class);
            }
        }
        let first = (kind != InvokeKind::Static) as usize;
        self.load_args(pre, &p.params, &args[first..]);
        let mut markers = 0;
        let (owner, iface) = match kind {
            _ if init => {
                let owner = self.init_owner(pre, args[0], m.class);
                markers =
                    init::bypass_markers(self.t.app, self.t.dex_index, owner, m.class, m.proto);
                (owner, false)
            }
            InvokeKind::Super if self.t.is_interface(m.class) => {
                self.t.interface_super_owner(self.def, m.class)
            }
            // R8 may name the current class in an `invoke-super`; ART still starts the lookup
            // at the superclass, while `invokespecial` of the current class's own method
            // would run that method (itself, forever, from an override calling `super`).
            InvokeKind::Super if m.class == self.def.ty && self.def.superclass.is_some() => {
                (self.def.superclass.unwrap_or(m.class), false)
            }
            InvokeKind::Static => (m.class, self.t.is_interface(m.class)),
            // Private methods of an interface are its own; `<init>` never is.
            InvokeKind::Direct => (
                m.class,
                m.class == self.def.ty && self.t.is_interface(m.class),
            ),
            _ => (m.class, false),
        };
        let owner = match kind {
            InvokeKind::Virtual => self.protected_object_owner(pre, args[0], method),
            _ => None,
        }
        .unwrap_or(owner);
        let owner = d.type_desc(owner);
        let (mut owner, name) = (internal(&owner), d.str(m.name));
        if init && matches!(Self::ref_type(pre, args[0]), RefType::Uninit(_)) {
            // The class `NewInstance` created instead, if any.
            owner = redirect::new_class(owner).unwrap_or(owner);
        }
        let mut desc = meta::method_descriptor(d, m.proto)?;
        if markers > 0 {
            for _ in 0..markers {
                self.c.aconst_null();
            }
            desc = init::with_markers(&desc, markers);
        }
        let redirect = redirect::call(kind, owner, &name, &desc)
            .or_else(|| {
                redirect::inherited(kind, &name, &desc)
                    .filter(|(base, _)| self.t.is_or_extends(owner, base))
                    .map(|(_, r)| r)
            })
            .or_else(|| {
                redirect::get_class(kind, &name, &desc)
                    .filter(|_| self.may_show_stand_in(i, pre, args[0]))
            });
        if let Some(r) = redirect {
            self.c.invokestatic(r.owner, &name, r.desc);
            // A stand-in's result where the call has none is popped.
            self.result(i, cat_of_desc(r.return_desc()));
            return Ok(());
        }
        let bridge = match (kind, iface) {
            _ if init => None,
            (InvokeKind::Virtual, _) => Some((HandleKind::InvokeVirtual, Some(args[0]))),
            (InvokeKind::Super, false) => Some((HandleKind::InvokeSpecial, None)),
            (InvokeKind::Static, false) => Some((HandleKind::InvokeStatic, None)),
            _ => None,
        };
        if let Some((hk, receiver)) = bridge
            && let Some(decl) = self.bridged(pre, MemberRef::Method(method), receiver)
        {
            let site = match hk {
                HandleKind::InvokeStatic => desc,
                HandleKind::InvokeVirtual => format!("(L{owner};{}", &desc[1..]),
                _ => {
                    let this = self.dex.type_desc(self.def.ty);
                    format!("({this}{}", &desc[1..])
                }
            };
            self.bridge(&name, &site, decl, hk);
            self.result(i, cat_of_desc(&d.type_desc(p.return_type)));
            return Ok(());
        }
        match (kind, iface) {
            (InvokeKind::Virtual, _) => self.c.invokevirtual(owner, &name, &desc),
            (InvokeKind::Interface, _) => self.c.invokeinterface(owner, &name, &desc),
            (InvokeKind::Static, false) => self.c.invokestatic(owner, &name, &desc),
            (InvokeKind::Static, true) => self.c.invokestatic_interface(owner, &name, &desc),
            (_, false) => self.c.invokespecial(owner, &name, &desc),
            (_, true) => self.c.invokespecial_interface(owner, &name, &desc),
        }
        self.result(i, cat_of_desc(&d.type_desc(p.return_type)));
        Ok(())
    }

    /// The [`redirect::before`] call on the receiver of this invoke, if it has one.
    fn before_invoke(&mut self, kind: InvokeKind, method: u32, args: &[Reg]) -> Result<()> {
        let d = self.dex;
        let m = d.methods[method as usize];
        let owner = d.type_desc(m.class);
        if !owner.starts_with("Ljava/lang/reflect/") {
            return Ok(());
        }
        let name = d.str(m.name);
        let desc = meta::method_descriptor(d, m.proto)?;
        if let Some((class, call)) = redirect::before(kind, internal(&owner), &name, &desc) {
            self.load(REF, args[0]);
            self.c.invokestatic(class, call, redirect::BEFORE_DESC);
        }
        Ok(())
    }

    /// Whether the `getClass()` call at instruction `i` on receiver `r` can give the app the
    /// class of a stand-in (`redirect::new_class`), so that it goes through
    /// `redirect::get_class`. Not when its result is unused (the null check javac and R8 make
    /// of `getClass()`), nor when the receiver is known to be of a class the app defines
    /// (`this.getClass()` in an `equals`): stand-ins extend JDK classes only. An app
    /// interface as the receiver's type says nothing, since ART does not check those.
    fn may_show_stand_in(&self, i: usize, pre: &[RegType], r: Reg) -> bool {
        if !matches!(self.insns.get(i + 1), Some((_, Insn::MoveResult { .. }))) {
            return false;
        }
        match Self::ref_type(pre, r) {
            RefType::Known(ty) if ty.0 < self.dex.types.len() as u32 => {
                self.t.app.class_of(self.t.dex_index, ty.0).is_none() || self.t.is_interface(ty.0)
            }
            _ => true,
        }
    }

    /// Loads the receiver of an `invoke-direct` (not `<init>`) or `invoke-super`, cast to the
    /// current class unless its type already is that class. `invokespecial` wants a receiver
    /// of the current class (JVMS §4.10.1.9); ART checks it only against the method's class
    /// and calls the implementation the current class's superclass (or a superinterface)
    /// has, whatever the receiver. R8 and Redex make such calls on a receiver of a supertype
    /// when they move an instance method into a static one of the same class (the former
    /// `this` becomes a parameter of the declaring or a super type, the `invoke-super`
    /// stays); a private method's receiver may also be typed as a supertype after a join.
    /// At run time that receiver is the former `this`, so the cast holds. A receiver of
    /// another class would throw `ClassCastException` here, where ART runs the super
    /// implementation on it: no JVM instruction or method handle makes that call, unless
    /// the method is final ([`Self::super_as_virtual`]).
    fn load_special_receiver(&mut self, pre: &[RegType], r: Reg) {
        let ty = self.def.ty;
        match Self::ref_type(pre, r) {
            RefType::Known(from) if from.0 != ty => {
                self.load(REF, r);
                self.c.checkcast(internal(&self.dex.type_desc(ty)));
            }
            _ => self.load_ref(pre, r, ty),
        }
    }

    /// Whether an `invoke-super` of `method` on receiver `r` becomes an `invokevirtual`: its
    /// receiver is not known to be of the current class, and the app method it resolves to
    /// is final ([`Translator::final_app_method`]), so virtual dispatch runs the same method.
    /// R8 makes such calls on another object of the superclass when it inlines a final
    /// method's call into a subclass (Google Maps' `ajhb.r` runs `invoke-super` of
    /// `ajhc.c` on an argument it checked to be an `ajhc`), where `invokespecial` would need
    /// a cast to the current class that fails.
    fn super_as_virtual(&self, pre: &[RegType], r: Reg, method: u32) -> bool {
        let foreign = match Self::ref_type(pre, r) {
            RefType::Known(ty) => !self.t.app_subclass(ty.0, self.def.ty),
            RefType::Null | RefType::UninitThis => false,
            _ => true,
        };
        foreign && self.t.final_app_method(self.def, method)
    }

    /// Loads the receiver of an `invoke-super` that [`Self::super_as_virtual`] turns into an
    /// `invokevirtual` of class `ty`'s method, cast to `ty` unless its type is `ty` or an app
    /// class extending it: ART's verifier lets `invoke-super` take a receiver of a supertype.
    fn load_super_receiver(&mut self, pre: &[RegType], r: Reg, ty: u32) {
        self.load(REF, r);
        match Self::ref_type(pre, r) {
            RefType::Known(from) if self.t.app_subclass(from.0, ty) => {}
            RefType::Null => {}
            _ => self.c.checkcast(internal(&self.dex.type_desc(ty))),
        }
    }

    /// The owner for an `invoke-virtual` of `Object`'s protected `clone()` or `finalize()`
    /// (R8 rebinds `set.clone()` to `Object.clone`): the receiver's own type, unless it is
    /// the current class, an array or an interface. Through `Object`, the JVM verifier checks
    /// protected access and wants a receiver of the current class (JVMS §4.10.1.8); through
    /// the receiver's class it does not, and resolution finds the same method, usually a
    /// public override. `None` keeps `Object`.
    fn protected_object_owner(&self, pre: &[RegType], receiver: Reg, method: u32) -> Option<u32> {
        let d = self.dex;
        let m = d.methods[method as usize];
        let p = &d.protos[m.proto as usize];
        let name = d.strings[m.name as usize].as_slice();
        if !p.params.is_empty()
            || !matches!(name, b"clone" | b"finalize")
            || d.type_desc(m.class) != "Ljava/lang/Object;"
        {
            return None;
        }
        let RefType::Known(t) = Self::ref_type(pre, receiver) else {
            return None;
        };
        // Derived ids are array element types, never in `dex.types`: skip them too.
        let ty = (t.0 < d.types.len() as u32).then_some(t.0)?;
        let desc = d.type_desc(ty);
        (desc.starts_with('L')
            && desc != "Ljava/lang/Object;"
            && ty != self.def.ty
            && !self.t.is_interface(ty))
        .then_some(ty)
    }

    /// `invoke-custom` to `invokedynamic`. A call site is `[bootstrap method handle,
    /// name, method type, extra static arguments...]`.
    pub(super) fn invoke_custom(
        &mut self,
        i: usize,
        pre: &[RegType],
        call_site: u32,
        args: &[Reg],
    ) -> Result<()> {
        let d = self.dex;
        let bad = || Error(format!("malformed call site {call_site}"));
        let site = d.call_sites.get(call_site as usize).ok_or_else(bad)?;
        let [
            EncodedValue::MethodHandle(bsm),
            EncodedValue::String(name),
            EncodedValue::MethodType(proto),
            extra @ ..,
        ] = site.as_slice()
        else {
            return Err(bad());
        };
        let bsm = self.handle(*bsm)?;
        let extra = extra
            .iter()
            .map(|v| self.bootstrap_arg(v))
            .collect::<Result<Vec<_>>>()?;
        let p = &d.protos[*proto as usize];
        self.load_args(pre, &p.params, args);
        let desc = meta::method_descriptor(d, *proto)?;
        self.c.invokedynamic(&d.str(*name), &desc, &bsm, &extra);
        self.result(i, cat_of_desc(&d.type_desc(p.return_type)));
        Ok(())
    }

    /// Dex method handle `h` as a JVM method handle constant.
    pub(super) fn handle(&self, h: u32) -> Result<JHandle> {
        method_handle(self.t, h)
    }

    /// A call site's extra static argument.
    fn bootstrap_arg(&self, v: &EncodedValue) -> Result<BootstrapArg> {
        let d = self.dex;
        let c = |c| Ok(BootstrapArg::Const(c));
        match *v {
            EncodedValue::Byte(x) => c(Constant::Int(x as i32)),
            EncodedValue::Short(x) => c(Constant::Int(x as i32)),
            EncodedValue::Char(x) => c(Constant::Int(x as i32)),
            EncodedValue::Boolean(x) => c(Constant::Int(x as i32)),
            EncodedValue::Int(x) => c(Constant::Int(x)),
            EncodedValue::Long(x) => c(Constant::Long(x)),
            EncodedValue::Float(x) => c(Constant::Float(x)),
            EncodedValue::Double(x) => c(Constant::Double(x)),
            EncodedValue::String(s) => c(Constant::String(JStr::from_mutf8(
                d.strings[s as usize].as_slice(),
            ))),
            EncodedValue::Type(t) => c(Constant::Class(internal(&d.type_desc(t)).to_owned())),
            EncodedValue::MethodType(p) => {
                Ok(BootstrapArg::MethodType(meta::method_descriptor(d, p)?))
            }
            EncodedValue::MethodHandle(h) => Ok(BootstrapArg::MethodHandle(self.handle(h)?)),
            _ => Err(Error(format!("unsupported call site argument {v:?}"))),
        }
    }
}

impl Translator<'_> {
    /// The JVM owner of an `invoke-super` to a method of interface `iface`, and whether it is
    /// an interface. ART allows any superinterface of the class `def` and runs the default
    /// method `iface` sees; `invokespecial` may name only a direct superinterface (JVMS
    /// §4.9.2), or a superclass, whose resolution reaches superinterface defaults too (§5.4.3.3).
    /// So the call names, in order: `iface` when direct; a direct superinterface that extends
    /// it; the direct superclass when the superclass chain implements `iface` or may (classes
    /// neither this dex nor [`ClassInfo`] knows are opaque); a direct superinterface that is
    /// opaque, which may extend `iface`. The routes agree with ART unless a class or interface
    /// on the way overrides the method, and R8 rebinds a call only to the method its original
    /// owner resolved to. Anything else is not a superinterface: `iface` stays, as ART would
    /// fail too.
    fn interface_super_owner(&self, def: &ClassDef, iface: u32) -> (u32, bool) {
        if def.interfaces.contains(&iface) {
            return (iface, true);
        }
        let name = |t: u32| internal(&self.dex.type_desc(t)).to_owned();
        let target = name(iface);
        let mut opaque = None;
        for &j in &def.interfaces {
            match self.extends_interface(&name(j), &target, 0) {
                Some(true) => return (j, true),
                None => _ = opaque.get_or_insert(j),
                Some(false) => {}
            }
        }
        if let Some(sup) = def.superclass {
            let mut class = Some(name(sup));
            // Dex forbids cycles; the bound only keeps a malformed one finite.
            for _ in 0..64 {
                let Some(c) = class.filter(|c| c != "java/lang/Object") else {
                    break;
                };
                let Some(s) = self.supers(&c) else {
                    return (sup, false);
                };
                if s.interfaces
                    .iter()
                    .any(|j| self.extends_interface(j, &target, 0) != Some(false))
                {
                    return (sup, false);
                }
                class = s.superclass;
            }
        }
        (opaque.unwrap_or(iface), true)
    }

    /// Whether interface `name` is `target` or extends it, as far as this dex and
    /// [`ClassInfo`] tell: `None` when an interface on the way is unknown.
    fn extends_interface(&self, name: &str, target: &str, depth: u32) -> Option<bool> {
        if name == target {
            return Some(true);
        }
        let s = self.supers(name).filter(|_| depth < 64)?;
        let mut answer = Some(false);
        for j in &s.interfaces {
            match self.extends_interface(j, target, depth + 1) {
                Some(true) => return Some(true),
                None => answer = None,
                Some(false) => {}
            }
        }
        answer
    }
}

/// Dex method handle `h` as a JVM method handle constant.
pub(super) fn method_handle(t: &Translator, h: u32) -> Result<JHandle> {
    let d = t.dex;
    let mh = d
        .method_handles
        .get(h as usize)
        .ok_or_else(|| Error(format!("method handle {h} out of range")))?;
    let kind = match mh.kind {
        0 => HandleKind::PutStatic,
        1 => HandleKind::GetStatic,
        2 => HandleKind::PutField,
        3 => HandleKind::GetField,
        4 => HandleKind::InvokeStatic,
        5 => HandleKind::InvokeVirtual,
        6 => HandleKind::NewInvokeSpecial,
        7 => HandleKind::InvokeSpecial,
        8 => HandleKind::InvokeInterface,
        k => return Err(Error(format!("method handle {h}: unknown kind {k}"))),
    };
    let (class, name, desc) = if mh.kind <= 3 {
        let f = d.fields[mh.target as usize];
        (f.class, f.name, d.type_desc(f.ty).into_owned())
    } else {
        let m = d.methods[mh.target as usize];
        (m.class, m.name, meta::method_descriptor(d, m.proto)?)
    };
    let interface = matches!(kind, HandleKind::InvokeStatic | HandleKind::InvokeSpecial)
        && t.is_interface(class);
    let (owner, name) = (d.type_desc(class), d.str(name));
    // `Object::getClass` is the stand-in's handle, which has the same type.
    if kind == HandleKind::InvokeVirtual
        && owner == "Ljava/lang/Object;"
        && let Some(r) = redirect::get_class(InvokeKind::Virtual, &name, &desc)
    {
        return Ok(JHandle {
            kind: HandleKind::InvokeStatic,
            owner: r.owner.to_owned(),
            name: name.into_owned(),
            desc: r.desc.to_owned(),
            interface: false,
        });
    }
    Ok(JHandle {
        kind,
        owner: internal(&owner).to_owned(),
        name: name.into_owned(),
        desc,
        interface,
    })
}

#[cfg(test)]
mod tests {
    use crate::dex::{ClassDef, Code, DexBuilder, Method, access};
    use crate::translate::{
        App, ClassInfo, ClassKind, NoClassInfo, Supers, Translator, run_on_jvm,
    };

    fn def(b: &mut DexBuilder, desc: &str, sup: &str, ifaces: &[&str], flags: u32) -> ClassDef {
        ClassDef {
            ty: b.t(desc),
            access: flags,
            superclass: Some(b.t(sup)),
            interfaces: ifaces.iter().map(|i| b.t(i)).collect(),
            ..ClassDef::default()
        }
    }

    #[test]
    fn interface_super_calls_name_a_direct_superinterface_or_the_superclass() {
        let mut b = DexBuilder::default();
        let iface = access::INTERFACE | access::ABSTRACT;
        let obj = "Ljava/lang/Object;";
        let classes = vec![
            def(&mut b, "LA;", obj, &[], iface),
            def(&mut b, "LB;", obj, &["LA;"], iface),
            def(&mut b, "LU;", obj, &[], iface),
            def(&mut b, "LK;", obj, &["LB;"], iface),
            def(&mut b, "LS;", obj, &["LA;"], 0),
            def(&mut b, "LC1;", obj, &["LB;"], 0),
            def(&mut b, "LC2;", "LS;", &["Ljava/io/Serializable;"], 0),
            def(
                &mut b,
                "LC3;",
                "Ljava/util/AbstractMap;",
                &["Ljava/io/Serializable;"],
                0,
            ),
            def(&mut b, "LC4;", obj, &["LU;", "Ljava/util/SortedMap;"], 0),
            def(&mut b, "LC5;", obj, &["LB;"], 0),
        ];
        b.t("Ljava/util/Map;");
        b.0.classes = classes;
        let dex = b.0;
        let app = App::new(std::slice::from_ref(&dex), &NoClassInfo);
        let t = Translator::new(&app, 0);
        let ty = |d: &str| dex.types.iter().position(|&s| dex.str(s) == d).unwrap() as u32;
        let owner = |class: usize, iface: &str| {
            let (o, i) = t.interface_super_owner(&dex.classes[class], ty(iface));
            (dex.type_desc(o).into_owned(), i)
        };
        let named = |d: &str, i| (d.to_owned(), i);
        // Direct: as named. Indirect through a direct superinterface: that one.
        assert_eq!(owner(5, "LB;"), named("LB;", true));
        assert_eq!(owner(5, "LA;"), named("LB;", true));
        assert_eq!(owner(3, "LA;"), named("LB;", true));
        // Through the superclass, known or not.
        assert_eq!(owner(6, "LA;"), named("LS;", false));
        assert_eq!(
            owner(7, "Ljava/util/Map;"),
            named("Ljava/util/AbstractMap;", false)
        );
        // Superclass chain rules it out: the direct superinterface defined elsewhere.
        assert_eq!(
            owner(8, "Ljava/util/Map;"),
            named("Ljava/util/SortedMap;", true)
        );
        // Not a superinterface at all: unchanged.
        assert_eq!(owner(9, "LU;"), named("LU;", true));
    }

    #[test]
    fn interface_super_calls_use_outside_hierarchy() {
        // Another dex (or the framework) defines x/*: Base implements nothing, Base2
        // implements J, and J extends K.
        struct Outside;
        impl ClassInfo for Outside {
            fn kind(&self, name: &str) -> ClassKind {
                match name {
                    "x/J" | "x/K" => ClassKind::Interface,
                    _ => ClassKind::Class,
                }
            }
            fn supers(&self, name: &str) -> Option<Supers> {
                let s = |sup: Option<&str>, ifaces: &[&str]| Supers {
                    superclass: sup.map(str::to_owned),
                    interfaces: ifaces.iter().map(|&i| i.to_owned()).collect(),
                };
                Some(match name {
                    "x/Base" => s(Some("java/lang/Object"), &[]),
                    "x/Base2" => s(Some("x/Base"), &["x/J"]),
                    "x/J" => s(None, &["x/K"]),
                    "x/K" => s(None, &[]),
                    _ => return None,
                })
            }
        }
        let mut b = DexBuilder::default();
        let classes = vec![
            def(&mut b, "LC6;", "Lx/Base;", &["Lx/J;"], 0),
            def(&mut b, "LC7;", "Lx/Base2;", &[], 0),
        ];
        let k = b.t("Lx/K;");
        b.0.classes = classes;
        let dex = b.0;
        let owner = |info: &dyn ClassInfo, class: usize| {
            let app = App::new(std::slice::from_ref(&dex), info);
            let t = Translator::new(&app, 0);
            let (o, i) = t.interface_super_owner(&dex.classes[class], k);
            (dex.type_desc(o).into_owned(), i)
        };
        // Unknown classes are opaque: the superclass may implement K.
        assert_eq!(owner(&NoClassInfo, 0), ("Lx/Base;".to_owned(), false));
        // Known: Base does not, J extends K.
        assert_eq!(owner(&Outside, 0), ("Lx/J;".to_owned(), true));
        // Known: Base2 implements J.
        assert_eq!(owner(&Outside, 1), ("Lx/Base2;".to_owned(), false));
    }

    #[test]
    fn super_calls_from_static_methods_cast_the_receiver() {
        // R8/Redex move instance methods into statics of the same class: the former `this`
        // is a parameter typed as the superclass or the interface, and `invoke-super` stays.
        let mut b = DexBuilder::default();
        let (list, obj, str_) = (
            "Ljava/util/ArrayList;",
            "Ljava/lang/Object;",
            "Ljava/lang/String;",
        );
        let code = |registers, ins, outs, insns| Code {
            registers,
            ins,
            outs,
            insns,
            tries: Vec::new(),
        };
        let m = |method, access, code| Method {
            method,
            access,
            code: Some(code),
            ..Method::default()
        };
        let (pub_, stat) = (access::PUBLIC, access::PUBLIC | access::STATIC);
        let list_init = b.method(list, "<init>", &[], "V");
        let list_size = b.method(list, "size", &[], "I");
        let add = b.method(list, "add", &[obj], "Z");
        let i_name = b.method("LI;", "name", &[], str_);
        let init = b.method("LMain;", "<init>", &[], "V");
        let size = b.method("LMain;", "size", &[], "I");
        let name = b.method("LMain;", "name", &[], str_);
        let sup = b.method("LMain;", "sup", &[list], "I");
        let isup = b.method("LMain;", "isup", &["LI;"], str_);
        let main = b.method("LMain;", "main", &["[Ljava/lang/String;"], "V");
        let println_i = b.method("Ljava/io/PrintStream;", "println", &["I"], "V");
        let println_s = b.method("Ljava/io/PrintStream;", "println", &[str_], "V");
        let out = b.field("Ljava/lang/System;", "Ljava/io/PrintStream;", "out");
        let (main_ty, x, i_s, main_s) = (b.t("LMain;"), b.s("x"), b.s("I.name"), b.s("Main.name"));
        let mut iface = def(
            &mut b,
            "LI;",
            obj,
            &[],
            access::PUBLIC | access::INTERFACE | access::ABSTRACT,
        );
        // const-string v0; return-object v0
        let ret_str = |s: u32| code(1, 1, 0, vec![0x001a, s as u16, 0x0011]);
        iface.virtual_methods.push(m(i_name, pub_, ret_str(i_s)));
        let mut main_def = def(&mut b, "LMain;", list, &["LI;"], access::PUBLIC);
        main_def.direct_methods = vec![
            // invoke-direct {v0}, ArrayList.<init>; return-void
            m(
                init,
                pub_ | access::CONSTRUCTOR,
                code(1, 1, 1, vec![0x1070, list_init as u16, 0x0000, 0x000e]),
            ),
            // invoke-super {v0}, ArrayList.size; move-result v0; return v0
            m(
                sup,
                stat,
                code(
                    1,
                    1,
                    1,
                    vec![0x106f, list_size as u16, 0x0000, 0x000a, 0x000f],
                ),
            ),
            // invoke-super {v0}, I.name; move-result-object v0; return-object v0
            m(
                isup,
                stat,
                code(1, 1, 1, vec![0x106f, i_name as u16, 0x0000, 0x000c, 0x0011]),
            ),
            m(
                main,
                stat,
                code(
                    4,
                    1,
                    2,
                    vec![
                        0x0022,
                        main_ty as u16, // new-instance v0, Main
                        0x1070,
                        init as u16,
                        0x0000, // invoke-direct {v0}, Main.<init>
                        0x011a,
                        x as u16, // const-string v1, "x"
                        0x206e,
                        add as u16,
                        0x0010, // invoke-virtual {v0, v1}, ArrayList.add
                        0x0262,
                        out as u16, // sget-object v2, System.out
                        0x1071,
                        sup as u16,
                        0x0000, // invoke-static {v0}, Main.sup
                        0x010a, // move-result v1
                        0x206e,
                        println_i as u16,
                        0x0012, // invoke-virtual {v2, v1}, println(I)
                        0x106e,
                        size as u16,
                        0x0000, // invoke-virtual {v0}, Main.size
                        0x010a, // move-result v1
                        0x206e,
                        println_i as u16,
                        0x0012, // invoke-virtual {v2, v1}, println(I)
                        0x1071,
                        isup as u16,
                        0x0000, // invoke-static {v0}, Main.isup
                        0x010c, // move-result-object v1
                        0x206e,
                        println_s as u16,
                        0x0012, // invoke-virtual {v2, v1}, println(String)
                        0x000e, // return-void
                    ],
                ),
            ),
        ];
        main_def.virtual_methods = vec![
            // const/16 v0, 42; return v0
            m(size, pub_, code(1, 1, 0, vec![0x0013, 42, 0x000f])),
            m(name, pub_, ret_str(main_s)),
        ];
        b.0.classes = vec![iface, main_def];
        assert_eq!(
            run_on_jvm(
                std::slice::from_ref(&b.0),
                &NoClassInfo,
                "static_super",
                "Main"
            ),
            "1\n42\nI.name\n"
        );
    }

    #[test]
    fn object_clone_names_the_receiver_class() {
        // R8 rebinds `set.clone()` to Object.clone; through Object the verifier would want
        // a receiver of class Main.
        let mut b = DexBuilder::default();
        let set = "Ljava/util/LinkedHashSet;";
        let obj = "Ljava/lang/Object;";
        let set_init = b.method(set, "<init>", &[], "V");
        let add = b.method(set, "add", &[obj], "Z");
        let clone = b.method(obj, "clone", &[], obj);
        let println = b.method("Ljava/io/PrintStream;", "println", &[obj], "V");
        let out = b.field("Ljava/lang/System;", "Ljava/io/PrintStream;", "out");
        let main = b.method("LMain;", "main", &["[Ljava/lang/String;"], "V");
        let (set_ty, a) = (b.t(set), b.s("a"));
        let insns = vec![
            0x0022,
            set_ty as u16, // new-instance v0, LinkedHashSet
            0x1070,
            set_init as u16,
            0x0000, // invoke-direct {v0}, LinkedHashSet.<init>()V
            0x011a,
            a as u16, // const-string v1, "a"
            0x206e,
            add as u16,
            0x0010, // invoke-virtual {v0, v1}, LinkedHashSet.add
            0x106e,
            clone as u16,
            0x0000, // invoke-virtual {v0}, Object.clone()
            0x000c, // move-result-object v0
            0x0162,
            out as u16, // sget-object v1, System.out
            0x206e,
            println as u16,
            0x0001, // invoke-virtual {v1, v0}, PrintStream.println(Object)
            0x000e, // return-void
        ];
        let mut main_def = def(&mut b, "LMain;", obj, &[], access::PUBLIC);
        main_def.direct_methods.push(Method {
            method: main,
            access: access::PUBLIC | access::STATIC,
            code: Some(Code {
                registers: 3,
                ins: 1,
                outs: 2,
                insns,
                tries: Vec::new(),
            }),
            ..Method::default()
        });
        b.0.classes = vec![main_def];
        assert_eq!(
            run_on_jvm(
                std::slice::from_ref(&b.0),
                &NoClassInfo,
                "object_clone",
                "Main"
            ),
            "[a]\n"
        );
    }
}
