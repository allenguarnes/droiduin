//! Method calls: `invoke-*` (with interface owners for statics, supers and
//! interface privates), `invoke-polymorphic`'s receiver, `invoke-custom` to
//! `invokedynamic`, and dex method handles as JVM `CONSTANT_MethodHandle`s.
//!
//! Spec references: JVMS §4.4.8 (method handles), §4.7.23 (bootstrap methods),
//! §6.5 `invokedynamic`; dex `call_site_item` and `method_handle_item`.

use super::Gen;
use crate::class::{BootstrapArg, Constant, HandleKind, JStr, MethodHandle as JHandle};
use crate::desc::internal;
use crate::dex::*;
use crate::translate::meta;
use crate::translate::types::{REF, RegType, cat_of_desc};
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
        if kind != InvokeKind::Static {
            if init {
                // Uninitialized: never cast.
                self.load(REF, args[0]);
            } else {
                // invokespecial wants a receiver of the current class.
                let special = matches!(kind, InvokeKind::Direct | InvokeKind::Super);
                let ty = if special { self.def.ty } else { m.class };
                self.load_ref(pre, args[0], ty);
            }
        }
        let first = (kind != InvokeKind::Static) as usize;
        self.load_args(pre, &p.params, &args[first..]);
        let owner = if init {
            d.type_desc(self.init_owner(pre, args[0], m.class))
        } else {
            d.type_desc(m.class)
        };
        let (owner, name) = (internal(&owner), d.str(m.name));
        let desc = meta::method_descriptor(d, m.proto)?;
        // Private methods of an interface are its own; `<init>` never is.
        let iface = match kind {
            InvokeKind::Static | InvokeKind::Super => self.t.is_interface(m.class),
            InvokeKind::Direct => !init && m.class == self.def.ty && self.t.is_interface(m.class),
            _ => false,
        };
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
        let d = self.dex;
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
            && self.t.is_interface(class);
        Ok(JHandle {
            kind,
            owner: internal(&d.type_desc(class)).to_owned(),
            name: d.str(name).into_owned(),
            desc,
            interface,
        })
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
