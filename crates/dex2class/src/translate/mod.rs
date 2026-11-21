//! Dex-to-JVM translation: one dex class in, one JVM class file out.
//!
//! - [`types`]: per-instruction register categories (which JVM local kinds hold valid values).
//! - `meta`: class header, fields, and metadata attributes (signatures, annotations, inner classes).
//! - `codegen`: method bodies, dex instructions to JVM bytecode.

mod codegen;
mod meta;
pub mod types;

use crate::dex::Dex;
use crate::{Error, Result};

/// Translates class `class_idx` of `dex` (index into `dex.classes`) to a JVM class file.
/// Returns the internal class name (`com/example/Foo`) and the class file bytes.
/// Errors name the class and, where relevant, the method and address.
pub fn translate_class(dex: &Dex, class_idx: usize) -> Result<(String, Vec<u8>)> {
    let def = dex
        .classes
        .get(class_idx)
        .ok_or_else(|| Error(format!("class index {class_idx} out of range")))?;
    let in_class = |e: Error| Error(format!("{}: {}", dex.type_desc(def.ty), e.0));

    let mut cf = meta::class_file(dex, def).map_err(in_class)?;
    for m in def.direct_methods.iter().chain(&def.virtual_methods) {
        let mut method = meta::method(dex, def, m).map_err(in_class)?;
        method.code = codegen::method_code(dex, def, m, &mut cf).map_err(in_class)?;
        cf.methods.push(method);
    }
    let bytes = cf.to_bytes().map_err(in_class)?;
    Ok((std::mem::take(&mut cf.this_class), bytes))
}
