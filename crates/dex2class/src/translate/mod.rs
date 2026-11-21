//! Dex-to-JVM translation: one dex class in, one JVM class file out.
//!
//! - [`types`]: per-instruction register categories (which JVM local kinds hold valid values).
//! - `meta`: class header, fields, and metadata attributes (signatures, annotations, inner classes).
//! - `codegen`: method bodies, dex instructions to JVM bytecode.

mod codegen;
mod meta;
pub mod types;

use crate::dex::{ClassDef, Dex};
use crate::{Error, Result};

/// What the translator needs to know about classes outside the dex being translated
/// (the host JDK, the Droiduin framework, other dex files of the app).
///
/// Dex encodes `invoke-static` and `invoke-super` the same way for class and
/// interface owners; the JVM needs `InterfaceMethodref` for interfaces.
pub trait ClassInfo: Sync {
    /// Whether the class with internal name `internal_name` (`java/util/Comparator`)
    /// is an interface. Unknown classes answer `false`.
    fn is_interface(&self, internal_name: &str) -> bool;
}

/// A [`ClassInfo`] that knows no external classes: every one is treated as a class.
pub struct NoClassInfo;

impl ClassInfo for NoClassInfo {
    fn is_interface(&self, _: &str) -> bool {
        false
    }
}

/// Translates the classes of one dex. Build it once per dex and share it across
/// threads: it holds the dex-wide tables that per-class translation needs.
pub struct Translator<'a> {
    dex: &'a Dex,
    /// Facts about classes defined outside `dex`.
    info: &'a dyn ClassInfo,
    /// Class def index of each type defined in `dex`, by type index; `u32::MAX` if none.
    class_defs: Vec<u32>,
    /// `(enclosing type index, class def index)` of every nested class with an
    /// enclosing class or method, sorted. Dex records nesting only on the inner
    /// class; the JVM wants it on both sides.
    nested: Vec<(u32, u32)>,
}

impl<'a> Translator<'a> {
    pub fn new(dex: &'a Dex, info: &'a dyn ClassInfo) -> Self {
        let mut nested: Vec<(u32, u32)> = dex
            .classes
            .iter()
            .enumerate()
            .filter_map(|(i, def)| Some((meta::enclosing_type(dex, def)?, i as u32)))
            .collect();
        nested.sort_unstable();
        let mut class_defs = vec![u32::MAX; dex.types.len()];
        for (i, def) in dex.classes.iter().enumerate() {
            if let Some(slot) = class_defs.get_mut(def.ty as usize) {
                *slot = i as u32;
            }
        }
        Translator {
            dex,
            info,
            nested,
            class_defs,
        }
    }

    /// Translates class `class_idx` (index into `dex.classes`) to a JVM class file.
    /// Returns the internal class name (`com/example/Foo`) and the class file bytes.
    /// Errors name the class and, where relevant, the method and address.
    pub fn translate_class(&self, class_idx: usize) -> Result<(String, Vec<u8>)> {
        let dex = self.dex;
        let def = dex
            .classes
            .get(class_idx)
            .ok_or_else(|| Error(format!("class index {class_idx} out of range")))?;
        let in_class = |e: Error| Error(format!("{}: {}", dex.type_desc(def.ty), e.0));

        let mut cf = meta::class_file(self, def).map_err(in_class)?;
        let mut frames = codegen::FrameBuf::default();
        for m in def.direct_methods.iter().chain(&def.virtual_methods) {
            let mut method = meta::method(self, def, m).map_err(in_class)?;
            method.code =
                codegen::method_code(self, def, m, &mut cf, &mut frames).map_err(in_class)?;
            cf.methods.push(method);
        }
        let bytes = cf.to_bytes().map_err(in_class)?;
        Ok((std::mem::take(&mut cf.this_class), bytes))
    }

    /// Whether dex type `ty` is an interface: from its class def when this dex
    /// defines it, else from [`ClassInfo`]. Arrays and primitives are not.
    fn is_interface(&self, ty: u32) -> bool {
        match self.class_defs.get(ty as usize) {
            Some(&i) if i != u32::MAX => {
                self.dex.classes[i as usize].access as u16 & crate::class::access::INTERFACE != 0
            }
            _ => {
                let desc = self.dex.type_desc(ty);
                desc.starts_with('L')
                    && self.info.is_interface(
                        desc.strip_prefix('L')
                            .and_then(|d| d.strip_suffix(';'))
                            .unwrap_or(&desc),
                    )
            }
        }
    }

    /// Classes of this dex whose enclosing class, or enclosing method's class, is type `ty`.
    fn nested_in(&self, ty: u32) -> impl Iterator<Item = &'a ClassDef> + '_ {
        let start = self.nested.partition_point(|&(outer, _)| outer < ty);
        self.nested[start..]
            .iter()
            .take_while(move |&&(outer, _)| outer == ty)
            .map(|&(_, i)| &self.dex.classes[i as usize])
    }
}
