//! Method bodies: dex instructions to JVM bytecode, guided by [`super::types::infer`].

use crate::class::{ClassFile, Code};
use crate::dex::{ClassDef, Dex, Method};
use crate::{Error, Result};

/// The JVM `Code` for `method`, built with `cf.code()`. `None` for abstract and native methods.
pub(crate) fn method_code(
    dex: &Dex,
    def: &ClassDef,
    method: &Method,
    cf: &mut ClassFile,
) -> Result<Option<Code>> {
    let _ = (dex, def, method, cf);
    Err(Error("codegen::method_code not implemented".into()))
}
