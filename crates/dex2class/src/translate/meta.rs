//! Class header, fields, and metadata: access flags, `ConstantValue` from dex
//! static values, and dex system annotations mapped to JVM attributes.

use crate::class::{ClassFile, Field as JField, Method as JMethod, access};
use crate::dex::{ClassDef, Dex, Method};
use crate::{Error, Result};

/// Dex-only access bits (`ACC_CONSTRUCTOR`, `ACC_DECLARED_SYNCHRONIZED`) live above 0xFFFF.
const ACC_DECLARED_SYNCHRONIZED: u32 = 0x20000;

/// The class file for `def` with header, interfaces, fields, and class attributes. No methods.
pub(crate) fn class_file(dex: &Dex, def: &ClassDef) -> Result<ClassFile> {
    let mut acc = def.access as u16;
    if acc & access::INTERFACE == 0 {
        acc |= access::SUPER;
    }
    let this = internal_name(dex, def.ty)?;
    let sup = def.superclass.map(|t| internal_name(dex, t)).transpose()?;
    let mut cf = ClassFile::new(acc, &this, sup.as_deref());
    cf.interfaces = def.interfaces.iter().map(|&t| internal_name(dex, t)).collect::<Result<_>>()?;
    cf.source_file = def.source_file.map(|s| dex.str(s).into_owned());
    for f in def.static_fields.iter().chain(&def.instance_fields) {
        let r = field_ref(dex, f.field)?;
        cf.fields.push(JField::new(f.access as u16, &dex.str(r.name), &dex.type_desc(r.ty)));
    }
    Ok(cf)
}

/// A method's declaration (access, name, descriptor, attributes) without its code.
pub(crate) fn method(dex: &Dex, _def: &ClassDef, method: &Method) -> Result<JMethod> {
    let mut acc = method.access as u16;
    if method.access & ACC_DECLARED_SYNCHRONIZED != 0 {
        acc |= access::SYNCHRONIZED;
    }
    let r = dex
        .methods
        .get(method.method as usize)
        .ok_or_else(|| Error(format!("method index {} out of range", method.method)))?;
    Ok(JMethod::new(acc, &dex.str(r.name), &method_descriptor(dex, r.proto)?))
}

/// `Lcom/example/Foo;` to `com/example/Foo`. Array descriptors stay as they are.
pub(crate) fn internal_name(dex: &Dex, ty: u32) -> Result<String> {
    let desc = dex.type_desc(ty);
    match desc.strip_prefix('L').and_then(|d| d.strip_suffix(';')) {
        Some(name) => Ok(name.to_owned()),
        None if desc.starts_with('[') => Ok(desc.into_owned()),
        None => Err(Error(format!("type {desc} is not a class or array"))),
    }
}

/// JVM method descriptor of proto `idx`, e.g. `(ILjava/lang/String;)V`.
pub(crate) fn method_descriptor(dex: &Dex, proto: u32) -> Result<String> {
    let p = dex
        .protos
        .get(proto as usize)
        .ok_or_else(|| Error(format!("proto index {proto} out of range")))?;
    let mut d = String::from("(");
    for &t in &p.params {
        d.push_str(&dex.type_desc(t));
    }
    d.push(')');
    d.push_str(&dex.type_desc(p.return_type));
    Ok(d)
}

fn field_ref(dex: &Dex, idx: u32) -> Result<&crate::dex::FieldRef> {
    dex.fields.get(idx as usize).ok_or_else(|| Error(format!("field index {idx} out of range")))
}
