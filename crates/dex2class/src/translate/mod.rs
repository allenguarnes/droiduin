//! Dex-to-JVM translation: one dex class in, one JVM class file out.
//!
//! - [`types`]: per-instruction register categories (which JVM local kinds hold valid values).
//! - `meta`: class header, fields, and metadata attributes (signatures, annotations, inner classes).
//! - `codegen`: method bodies, dex instructions to JVM bytecode.

mod codegen;
mod meta;
pub mod types;

use std::sync::atomic::{AtomicU8, Ordering::Relaxed};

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

const UNKNOWN: u8 = 0;
const CLASS: u8 = 1;
const INTERFACE: u8 = 2;

/// Translates the classes of one dex. Build it once per dex and share it across
/// threads: it holds the dex-wide tables that per-class translation needs.
pub struct Translator<'a> {
    dex: &'a Dex,
    /// Facts about classes defined outside `dex`.
    info: &'a dyn ClassInfo,
    /// Whether each type (by type index) is an interface: [`UNKNOWN`], [`CLASS`] or
    /// [`INTERFACE`]. Types defined in `dex` are filled in up front; others on first
    /// use, so repeated external owners skip the [`ClassInfo`] lookup.
    kinds: Vec<AtomicU8>,
    /// `(enclosing type index, class def index)` of every nested class with an
    /// enclosing class or method, sorted. Dex records nesting only on the inner
    /// class; the JVM wants it on both sides.
    nested: Vec<(u32, u32)>,
    /// Class def index of each type (by type index) this dex defines, else `u32::MAX`.
    defs: Vec<u32>,
    /// `(class type index, proto index)` of every `<init>` method reference, sorted.
    inits: Vec<(u32, u32)>,
    /// `(class type index, proto index)` of constructors R8 inlined away that constructor
    /// calls still name, sorted: see `codegen::inlined_inits`.
    inlined_inits: Vec<(u32, u32)>,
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
        let kinds: Vec<AtomicU8> = (0..dex.types.len())
            .map(|_| AtomicU8::new(UNKNOWN))
            .collect();
        let mut defs = vec![u32::MAX; dex.types.len()];
        for (i, def) in dex.classes.iter().enumerate() {
            if let Some(d) = defs.get_mut(def.ty as usize) {
                *d = i as u32;
            }
            if let Some(k) = kinds.get(def.ty as usize) {
                let interface = def.access & crate::dex::access::INTERFACE != 0;
                k.store(if interface { INTERFACE } else { CLASS }, Relaxed);
            }
        }
        let mut inits: Vec<(u32, u32)> = dex
            .methods
            .iter()
            .filter(|m| dex.strings[m.name as usize] == b"<init>")
            .map(|m| (m.class, m.proto))
            .collect();
        inits.sort_unstable();
        let inlined_inits = codegen::inlined_inits(dex, |ty| {
            let i = *defs.get(ty as usize)?;
            dex.classes.get(i as usize)
        });
        Translator {
            dex,
            info,
            nested,
            kinds,
            defs,
            inits,
            inlined_inits,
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
        for proto in self.forwarding_inits(def) {
            let init = codegen::forwarding_init(self, def, proto, &mut cf).map_err(in_class)?;
            cf.methods.push(init);
        }
        let bytes = cf.to_bytes().map_err(in_class)?;
        Ok((std::mem::take(&mut cf.this_class), bytes))
    }

    /// Whether dex type `ty` is an interface: from its class def when this dex
    /// defines it, else from [`ClassInfo`]. Arrays and primitives are not.
    fn is_interface(&self, ty: u32) -> bool {
        let Some(kind) = self.kinds.get(ty as usize) else {
            return false;
        };
        match kind.load(Relaxed) {
            INTERFACE => return true,
            CLASS => return false,
            _ => {}
        }
        let desc = self.dex.type_desc(ty);
        let interface = desc
            .strip_prefix('L')
            .and_then(|d| d.strip_suffix(';'))
            .is_some_and(|name| self.info.is_interface(name));
        kind.store(if interface { INTERFACE } else { CLASS }, Relaxed);
        interface
    }

    /// The class def of type `ty`, if this dex defines it.
    fn def_of(&self, ty: u32) -> Option<&'a ClassDef> {
        let i = *self.defs.get(ty as usize)?;
        self.dex.classes.get(i as usize)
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

/// Test-only: translates every class of `dex` into `target/dex2class-tests/<name>/`, runs
/// class `main` there with every class verified, and returns its stdout.
#[cfg(test)]
pub(crate) fn run_on_jvm(dex: &Dex, name: &str, main: &str) -> String {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../target/dex2class-tests")
        .join(name);
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    let t = Translator::new(dex, &NoClassInfo);
    for i in 0..dex.classes.len() {
        let (class, bytes) = t.translate_class(i).unwrap();
        std::fs::write(dir.join(format!("{class}.class")), bytes).unwrap();
    }
    let out = std::process::Command::new("java")
        .args(["-Xverify:all", "-cp"])
        .arg(&dir)
        .arg(main)
        .output()
        .expect("java on PATH");
    let stdout = String::from_utf8_lossy(&out.stdout).into_owned();
    assert!(
        out.status.success(),
        "java {main} failed:\n{}\n{stdout}",
        String::from_utf8_lossy(&out.stderr)
    );
    stdout
}
