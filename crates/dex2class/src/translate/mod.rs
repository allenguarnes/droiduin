//! Dex-to-JVM translation: one dex class in, one JVM class file out.
//!
//! - [`App`]: the dex files of one app, translated together.
//! - [`types`]: per-instruction register categories (which JVM local kinds hold valid values).
//! - `enums`: what reflection needs of enums: constant names, a `values()` method.
//! - `meta`: class header, fields, and metadata attributes (signatures, annotations, inner classes).
//! - `codegen`: method bodies, dex instructions to JVM bytecode.
//! - `fallback`: what replaces a method or class that fails to translate, in lenient
//!   translation ([`Fallback`]).

mod app;
mod codegen;
mod enums;
mod fallback;
mod meta;
pub mod types;

use std::sync::OnceLock;
use std::sync::atomic::{AtomicU8, Ordering::Relaxed};

pub use app::App;
pub use codegen::BYPASS_MARKER;
pub use fallback::Fallback;

use crate::class::ClassFile;
use crate::desc::internal;
use crate::dex::{ClassDef, Dex, access};
use crate::{Error, Result};

/// What the translator needs to know about classes outside the dex being translated
/// (the host JDK, the Droiduin framework, other dex files of the app).
///
/// Dex encodes `invoke-static` and `invoke-super` the same way for class and
/// interface owners; the JVM needs `InterfaceMethodref` for interfaces. HotSpot's
/// verifier loads classes to check assignability; a method whose checks need a class that
/// cannot be loaded throws `NoClassDefFoundError` when called, as on ART (see `codegen`).
/// `invoke-super` routing walks superclasses and superinterfaces.
pub trait ClassInfo: Sync {
    /// What the class with internal name `internal_name` (`java/util/Comparator`) is.
    fn kind(&self, internal_name: &str) -> ClassKind;

    /// Direct superclass and superinterfaces of `internal_name`; `None` when unknown.
    fn supers(&self, _internal_name: &str) -> Option<Supers> {
        None
    }

    /// Access flags of the method or field `name` with descriptor `desc` (`(I)V`, `I`) that
    /// `internal_name` itself declares, if it is neither public nor private: only those
    /// members are accessible differently on ART and the JVM (see `codegen::bridge`). `None`
    /// when it declares no such member, or when unknown.
    fn member_access(&self, _internal_name: &str, _name: &str, _desc: &str) -> Option<u16> {
        None
    }

    /// Whether `internal_name` itself declares constructor `desc`, one the translator added
    /// with marker parameters (`codegen::init`). `false` when it does not, or when unknown.
    fn declares_bypass(&self, _internal_name: &str, _desc: &str) -> bool {
        false
    }
}

/// What a class name stands for at run time.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ClassKind {
    Class,
    Interface,
    /// Cannot be loaded: the class, or one of its superclasses or superinterfaces, does
    /// not exist.
    Missing,
}

/// Direct superclass (none for `java/lang/Object` and interfaces) and superinterfaces of
/// a class, as internal names.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Supers {
    pub superclass: Option<String>,
    pub interfaces: Vec<String>,
}

/// A [`ClassInfo`] that knows no external classes: every one exists and is a class.
pub struct NoClassInfo;

impl ClassInfo for NoClassInfo {
    fn kind(&self, _: &str) -> ClassKind {
        ClassKind::Class
    }
}

/// A class translated by [`Translator::translate_class_lenient`].
#[derive(Debug)]
pub struct Translated {
    /// The internal class name (`com/example/Foo`).
    pub name: String,
    /// The class file.
    pub bytes: Vec<u8>,
    /// What could not be translated and throws `java.lang.VerifyError` instead: methods, or
    /// the whole class (then the only one). Empty when everything translated.
    pub fallbacks: Vec<Fallback>,
}

const UNKNOWN: u8 = 0;
const CLASS: u8 = 1;
const INTERFACE: u8 = 2;
const MISSING: u8 = 3;

/// Translates the classes of one dex of an [`App`]. Build it once per dex and share it
/// across threads: it holds the dex-wide tables that per-class translation needs.
pub struct Translator<'a> {
    app: &'a App<'a>,
    /// Index of `dex` in the app.
    dex_index: usize,
    dex: &'a Dex,
    /// [`ClassKind`] of each type (by type index): [`UNKNOWN`] until first asked, then
    /// [`CLASS`], [`INTERFACE`] or [`MISSING`], so repeated types skip the [`ClassInfo`]
    /// lookup.
    kinds: Vec<AtomicU8>,
    /// `(enclosing type index, class def index)` of every nested class with an
    /// enclosing class or method, sorted. Dex records nesting only on the inner
    /// class; the JVM wants it on both sides.
    nested: Vec<(u32, u32)>,
    /// Class def index of each type (by type index) this dex defines, else `u32::MAX`.
    defs: Vec<u32>,
    /// Class def indices sorted by type descriptor, built on first lookup by name.
    by_name: OnceLock<Vec<u32>>,
    /// What an obfuscated hidden-API bypass library looks like in this dex, if it can have one.
    bypass: Option<codegen::BypassMarks>,
    /// Member accesses the JVM may deny where ART allows them: see `codegen::bridge`.
    access: codegen::AccessTables,
}

impl<'a> Translator<'a> {
    /// The translator of dex `dex_index` of `app`.
    pub fn new(app: &'a App<'a>, dex_index: usize) -> Self {
        let dex = &app.dexes[dex_index];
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
        }
        Translator {
            app,
            dex_index,
            dex,
            nested,
            kinds,
            defs,
            by_name: OnceLock::new(),
            bypass: codegen::BypassMarks::of(dex),
            access: codegen::AccessTables::new(dex),
        }
    }

    /// Translates class `class_idx` (index into `dex.classes`) to a JVM class file.
    /// Returns the internal class name (`com/example/Foo`) and the class file bytes.
    /// Errors name the class and, where relevant, the method and address.
    pub fn translate_class(&self, class_idx: usize) -> Result<(String, Vec<u8>)> {
        let t = self.translate(class_idx, false)?;
        Ok((t.name, t.bytes))
    }

    /// [`Self::translate_class`], but a method or class that fails is replaced by code that
    /// throws `java.lang.VerifyError` ([`Fallback`]) instead of failing the class. Fails only
    /// when not even that can be written (a class def that names no class).
    pub fn translate_class_lenient(&self, class_idx: usize) -> Result<Translated> {
        self.translate(class_idx, true)
    }

    fn translate(&self, class_idx: usize, lenient: bool) -> Result<Translated> {
        let dex = self.dex;
        let def = dex
            .classes
            .get(class_idx)
            .ok_or_else(|| Error(format!("class index {class_idx} out of range")))?;
        let in_class = |e: Error| Error(format!("{}: {}", dex.type_desc(def.ty), e.0));
        let mut fallbacks = Vec::new();
        let built = self
            .class_file(class_idx, def, lenient.then_some(&mut fallbacks))
            .and_then(|mut cf| {
                let bytes = cf.to_bytes()?;
                Ok((std::mem::take(&mut cf.this_class), bytes))
            });
        match built {
            Ok((name, bytes)) => Ok(Translated {
                name,
                bytes,
                fallbacks,
            }),
            Err(e) if lenient => {
                let (name, bytes, fallback) =
                    fallback::class(dex, def, e.clone()).map_err(|_| in_class(e))?;
                Ok(Translated {
                    name,
                    bytes,
                    fallbacks: vec![fallback],
                })
            }
            Err(e) => Err(in_class(e)),
        }
    }

    /// The class file of `def`, class `class_idx`. With `fallbacks`, a method whose code
    /// fails gets a fallback body, recorded there.
    fn class_file(
        &self,
        class_idx: usize,
        def: &ClassDef,
        mut fallbacks: Option<&mut Vec<Fallback>>,
    ) -> Result<ClassFile> {
        let dex = self.dex;
        let mut cf = meta::class_file(self, def)?;
        let mut frames = codegen::FrameBuf::default();
        // A hidden-API bypass library's static initializer looks up `sun.misc.Unsafe`; the
        // calls into a known one are redirected, and LSPosed's (by name, or an obfuscated
        // copy by shape) gets stand-in bodies.
        let stubbed = codegen::is_lsposed_class(&cf.this_class)
            || self.bypass.is_some_and(|b| b.matches(dex, def));
        let bypass = stubbed || codegen::is_bypass_class(&cf.this_class);
        for m in def.direct_methods.iter().chain(&def.virtual_methods) {
            if bypass && dex.str(dex.methods[m.method as usize].name) == "<clinit>" {
                continue;
            }
            let mut method = meta::method(self, def, m)?;
            // Code generation may add helper methods and constants before it fails.
            let (methods, mark) = (cf.methods.len(), cf.mark());
            let code = match stubbed {
                true => codegen::bypass_stub_code(dex, m, &mut cf),
                false => Ok(None),
            }
            .and_then(|stub| match stub {
                Some(code) => Ok(Some(code)),
                None => codegen::method_code(self, def, m, &mut cf, &mut frames),
            });
            method.code = match (code, fallbacks.as_deref_mut()) {
                (Ok(code), _) => code,
                (Err(e), Some(fallbacks)) => {
                    cf.methods.truncate(methods);
                    cf.rollback(mark);
                    let name = types::method_name(dex, m.method);
                    let (code, fallback) = fallback::method(&mut cf, &method, &name, e)?;
                    fallbacks.push(fallback);
                    Some(code)
                }
                (Err(e), None) => return Err(e),
            };
            cf.methods.push(method);
        }
        // Static values assigned at run time need a static initializer to run in.
        if !cf.methods.iter().any(|m| m.name == "<clinit>")
            && codegen::has_runtime_statics(dex, def)
        {
            let clinit = codegen::statics_clinit(self, def, &mut cf)?;
            cf.methods.push(clinit);
        }
        for init in self
            .app
            .inits_of(self.app.class_at(self.dex_index, class_idx))
        {
            let init = codegen::synthetic_init(self, def, init, &mut cf)?;
            cf.methods.push(init);
        }
        if let Some(values) = enums::values_method(&mut cf)? {
            cf.methods.push(values);
        }
        Ok(cf)
    }

    /// Whether dex type `ty` is an interface: from its class def when this dex
    /// defines it, else from [`ClassInfo`]. Arrays and primitives are not.
    fn is_interface(&self, ty: u32) -> bool {
        match self.def_of(ty) {
            Some(def) => def.access & access::INTERFACE != 0,
            None => self.kind(ty) == ClassKind::Interface,
        }
    }

    /// Whether the class named `internal_name` is an interface, as [`Self::is_interface`].
    fn is_interface_named(&self, internal_name: &str) -> bool {
        match self.def_named(internal_name) {
            Some(def) => def.access & access::INTERFACE != 0,
            None => self.app.info.kind(internal_name) == ClassKind::Interface,
        }
    }

    /// What dex type `ty` is at run time ([`ClassKind::Class`] for arrays and primitives):
    /// [`ClassInfo`] tells whether it can be loaded, its class def (if this dex defines it)
    /// whether it is an interface.
    fn kind(&self, ty: u32) -> ClassKind {
        let Some(cell) = self.kinds.get(ty as usize) else {
            return ClassKind::Class;
        };
        match cell.load(Relaxed) {
            CLASS => return ClassKind::Class,
            INTERFACE => return ClassKind::Interface,
            MISSING => return ClassKind::Missing,
            _ => {}
        }
        let desc = self.dex.type_desc(ty);
        let kind = match (self.kind_of_desc(&desc), self.def_of(ty)) {
            (ClassKind::Missing, _) => ClassKind::Missing,
            (_, Some(def)) if def.access & access::INTERFACE != 0 => ClassKind::Interface,
            (_, Some(_)) => ClassKind::Class,
            (k, None) => k,
        };
        let code = match kind {
            ClassKind::Class => CLASS,
            ClassKind::Interface => INTERFACE,
            ClassKind::Missing => MISSING,
        };
        cell.store(code, Relaxed);
        kind
    }

    /// [`ClassInfo::kind`] of type descriptor `desc`, uncached; arrays and primitives are
    /// classes.
    fn kind_of_desc(&self, desc: &str) -> ClassKind {
        match desc.strip_prefix('L').and_then(|d| d.strip_suffix(';')) {
            Some(name) => self.app.info.kind(name),
            None => ClassKind::Class,
        }
    }

    /// Whether the JVM verifier fails to load a class when it checks that a value of type
    /// `from` is assignable to type `to` (descriptors, with their type indices when they
    /// have one; JVMS §4.10.1.2 `isJavaAssignable`). HotSpot loads `to` unless it is
    /// `Object` or the same type, then `from` unless `to` is an interface; array types
    /// compare their element types.
    fn assign_loads_missing(
        &self,
        from: &str,
        from_ty: Option<u32>,
        to: &str,
        to_ty: Option<u32>,
    ) -> bool {
        let dims = from
            .bytes()
            .zip(to.bytes())
            .take_while(|&(a, b)| a == b'[' && b == b'[')
            .count();
        let (from, to) = (&from[dims..], &to[dims..]);
        if from == to || to == "Ljava/lang/Object;" || !to.starts_with('L') {
            return false;
        }
        // Element types of arrays have no type index at hand.
        let kind = |desc: &str, ty: Option<u32>| match ty.filter(|_| dims == 0) {
            Some(t) => self.kind(t),
            None => self.kind_of_desc(desc),
        };
        match kind(to, to_ty) {
            ClassKind::Missing => true,
            ClassKind::Class => from.starts_with('L') && kind(from, from_ty) == ClassKind::Missing,
            _ => false,
        }
    }

    /// The class def of type `ty`, if this dex defines it.
    fn def_of(&self, ty: u32) -> Option<&'a ClassDef> {
        let i = *self.defs.get(ty as usize)?;
        self.dex.classes.get(i as usize)
    }

    /// The class def named `internal_name`, if this dex defines it.
    fn def_named(&self, internal_name: &str) -> Option<&'a ClassDef> {
        let dex = self.dex;
        let key = |i: &u32| {
            let s = dex.types[dex.classes[*i as usize].ty as usize];
            let d = dex.strings[s as usize].as_slice();
            d.get(1..d.len().saturating_sub(1)).unwrap_or_default()
        };
        let by_name = self.by_name.get_or_init(|| {
            let mut v: Vec<u32> = (0..dex.classes.len() as u32).collect();
            v.sort_unstable_by(|a, b| key(a).cmp(key(b)));
            v
        });
        let i = by_name
            .binary_search_by(|i| key(i).cmp(internal_name.as_bytes()))
            .ok()?;
        dex.classes.get(by_name[i] as usize)
    }

    /// Direct superclass and superinterfaces of `internal_name`: from its class def when
    /// this dex defines it, else from [`ClassInfo`]. `None` when unknown.
    fn supers(&self, internal_name: &str) -> Option<Supers> {
        let Some(def) = self.def_named(internal_name) else {
            return self.app.info.supers(internal_name);
        };
        let name = |t: u32| internal(&self.dex.type_desc(t)).to_owned();
        Some(Supers {
            superclass: def.superclass.map(name),
            interfaces: def.interfaces.iter().map(|&t| name(t)).collect(),
        })
    }

    /// Whether the class named `internal_name` is the class named `target` or extends it,
    /// per [`Self::supers`]; false when its chain is unknown.
    fn is_or_extends(&self, internal_name: &str, target: &str) -> bool {
        let mut c = Some(internal_name.to_owned());
        for _ in 0..64 {
            let Some(n) = c else { return false };
            if n == target {
                return true;
            }
            c = self.supers(&n).and_then(|s| s.superclass);
        }
        false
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

/// Test-only: translates every class of `dexes` (one app) into
/// `target/dex2class-tests/<name>/`, runs class `main` there with every class verified, and
/// returns its stdout.
#[cfg(test)]
pub(crate) fn run_on_jvm(dexes: &[Dex], info: &dyn ClassInfo, name: &str, main: &str) -> String {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../target/dex2class-tests")
        .join(name);
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    let app = App::new(dexes, info);
    for (d, dex) in dexes.iter().enumerate() {
        let t = Translator::new(&app, d);
        for i in 0..dex.classes.len() {
            let (class, bytes) = t.translate_class(i).unwrap();
            std::fs::write(dir.join(format!("{class}.class")), bytes).unwrap();
        }
    }
    run_java(&dir, main)
}

/// Test-only: runs `main` (a class, or a Java source file the launcher compiles) with the
/// classes in `dir`, every class verified, and returns its stdout.
#[cfg(test)]
pub(crate) fn run_java(dir: &std::path::Path, main: &str) -> String {
    let out = std::process::Command::new("java")
        // No perf data file (a concurrent JVM's lock warning lands on stdout) and JVM log
        // lines on stderr, so stdout is the program's own output.
        .args([
            "-Xverify:all",
            "-XX:-UsePerfData",
            "-Xlog:all=warning:stderr",
            "-cp",
        ])
        .arg(dir)
        .arg(main)
        .current_dir(dir)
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::dex::{Code, DexBuilder, Method};

    #[test]
    fn lsposed_bypass_classes_lose_their_static_initializer_and_bodies() {
        let bypass = "Lorg/lsposed/hiddenapibypass/HiddenApiBypass;";
        for (name, kept) in [(bypass, false), ("LOther;", true)] {
            let mut b = DexBuilder::default();
            let return_void = |ins| {
                Some(Code {
                    registers: ins,
                    ins,
                    outs: 0,
                    insns: vec![0x000e], // return-void
                    tries: Vec::new(),
                })
            };
            // `invoke` as R8 reshapes it: a parameter list the call-site redirects miss.
            let clinit = b.method(name, "<clinit>", &[], "V");
            let invoke = b.method(name, "invoke", &["Ljava/lang/String;"], "V");
            let (ty, obj) = (b.t(name), b.t("Ljava/lang/Object;"));
            b.0.classes = vec![ClassDef {
                ty,
                access: access::PUBLIC,
                superclass: Some(obj),
                direct_methods: [(clinit, 0), (invoke, 1)]
                    .map(|(method, ins)| Method {
                        method,
                        access: access::STATIC,
                        code: return_void(ins),
                        ..Method::default()
                    })
                    .into(),
                ..ClassDef::default()
            }];
            let app = App::new(std::slice::from_ref(&b.0), &NoClassInfo);
            let (_, bytes) = Translator::new(&app, 0).translate_class(0).unwrap();
            let has = |s: &[u8]| bytes.windows(s.len()).any(|w| w == s);
            assert_eq!(has(b"<clinit>"), kept, "{name}");
            assert_eq!(has(b"java/lang/NoSuchMethodException"), !kept, "{name}");
        }
    }
}
