//! Class header, fields, and metadata: access flags, `ConstantValue` from dex
//! static values, and dex system annotations mapped to JVM attributes.

use crate::class::{ClassFile, Method as JMethod};
use crate::dex::{ClassDef, Dex, Method};
use crate::{Error, Result};

/// The class file for `def` with header, interfaces, fields, and class attributes. No methods.
pub(crate) fn class_file(dex: &Dex, def: &ClassDef) -> Result<ClassFile> {
    let _ = (dex, def);
    Err(Error("meta::class_file not implemented".into()))
}

/// A method's declaration (access, name, descriptor, attributes) without its code.
pub(crate) fn method(dex: &Dex, def: &ClassDef, method: &Method) -> Result<JMethod> {
    let _ = (dex, def, method);
    Err(Error("meta::method not implemented".into()))
}
