//! Constructors R8 inlined away.
//!
//! R8 deletes a trivial constructor (one that only calls its superclass constructor) and
//! calls the superclass constructor directly: on a new instance (`new-instance C`, then
//! `invoke-direct Object.<init>`), or on `this` from a subclass constructor, skipping a
//! level. ART accepts both. The JVM verifier wants a new instance initialized by its own
//! class's constructor and `this` by its own or its direct superclass's (JVMS §4.10.1.9
//! `invokespecial`). So such call sites name the instantiated class (or the direct
//! superclass) instead ([`init_owner`]), and a class without any constructor gets one
//! forwarding constructor per constructor the dex calls on its superclass chain
//! ([`Translator::forwarding_inits`]).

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
        let declares = def
            .direct_methods
            .iter()
            .any(|m| dex.strings[dex.methods[m.method as usize].name as usize] == b"<init>");
        if declares || def.access & access::INTERFACE != 0 {
            return Vec::new();
        }
        let mut protos = Vec::new();
        let mut ty = def.superclass;
        while let Some(t) = ty {
            let start = self.inits.partition_point(|&(c, _)| c < t);
            protos.extend(
                self.inits[start..]
                    .iter()
                    .take_while(|&&(c, _)| c == t)
                    .map(|&(_, p)| p),
            );
            ty = self.def_of(t).and_then(|d| d.superclass);
        }
        protos.sort_unstable();
        protos.dedup();
        protos
    }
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
