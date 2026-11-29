//! What replaces code the translator cannot translate, in lenient translation
//! ([`super::Translator::translate_class_lenient`]): ART rejects only the code that fails
//! verification, and an app often never runs it.
//!
//! - A **method** whose body fails gets one that throws
//!   `java.lang.VerifyError("droiduin: <class>.<method><descriptor>: <reason>")`; the rest of
//!   its class is kept.
//! - A **class** that cannot be written (its header, fields, attributes or class-level limits
//!   such as the constant pool) becomes one with its name, superclass and interfaces (when
//!   those can be named), no members, and a static initializer that throws the `VerifyError`:
//!   later uses get `NoClassDefFoundError`, as on ART for a class that failed verification.
//!
//! The bodies hold no branches, so they need no stack map frames.

use std::fmt;

use super::codegen::throw_new;
use super::meta::internal_name;
use crate::class::{ClassFile, Code, Method as JMethod, access};
use crate::desc::method_slots;
use crate::dex::{ClassDef, Dex};
use crate::{Error, Result};

const VERIFY_ERROR: &str = "java/lang/VerifyError";

/// A message longer than this (in bytes) is cut: it goes into a `String` constant.
const MAX_MESSAGE: usize = 2000;

/// A method, or a whole class, the translator could not translate and made throw
/// `java.lang.VerifyError` instead (see the module doc). Displays as `<what>: <reason>`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Fallback {
    /// The whole class, not one method.
    pub class: bool,
    /// `com.example.Foo.bar(I)V`, or `com.example.Foo` for a class.
    pub what: String,
    pub reason: String,
}

impl fmt::Display for Fallback {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}: {}", self.what, self.reason)
    }
}

impl Fallback {
    /// The thrown error's message.
    fn message(&self) -> String {
        let mut m = format!("droiduin: {self}");
        if m.len() > MAX_MESSAGE {
            let mut end = MAX_MESSAGE;
            while !m.is_char_boundary(end) {
                end -= 1;
            }
            m.truncate(end);
        }
        m
    }
}

/// The fallback body of `method` (of class `class`, an internal name) whose code failed
/// with `error`, built in `cf`.
pub(super) fn method(
    cf: &mut ClassFile,
    method: &JMethod,
    dex_name: &str,
    error: Error,
) -> Result<(Code, Fallback)> {
    let fallback = Fallback {
        class: false,
        what: format!(
            "{}.{}{}",
            java_name(&cf.this_class),
            method.name,
            method.descriptor
        ),
        // Codegen errors name the method again (`codegen: Lcom/Foo;->bar(I)V @0x0004: ...`).
        reason: match error.0.strip_prefix("codegen: ") {
            Some(rest) => match rest.strip_prefix(dex_name) {
                Some(rest) => format!("codegen{rest}"),
                None => error.0,
            },
            None => error.0,
        },
    };
    let (args, _) = method_slots(&method.descriptor)
        .ok_or_else(|| Error(format!("bad descriptor {}", method.descriptor)))?;
    let recv = u16::from(method.access & access::STATIC == 0);
    let mut c = cf.code();
    throw_new(&mut c, VERIFY_ERROR, &fallback.message());
    Ok((c.finish(args + recv)?, fallback))
}

/// The stand-in for class `def` of `dex`, which failed with `error`: its internal name,
/// class file bytes and fallback.
pub(super) fn class(
    dex: &Dex,
    def: &ClassDef,
    error: Error,
) -> Result<(String, Vec<u8>, Fallback)> {
    let name = internal_name(dex, def.ty)?;
    let fallback = Fallback {
        class: true,
        what: java_name(&name),
        reason: error.0,
    };
    let keep = access::PUBLIC
        | access::FINAL
        | access::INTERFACE
        | access::ABSTRACT
        | access::SYNTHETIC
        | access::ANNOTATION
        | access::ENUM;
    let mut acc = def.access as u16 & keep | access::PUBLIC;
    acc |= match acc & access::INTERFACE {
        0 => access::SUPER,
        _ => access::ABSTRACT,
    };
    let supers = || -> Result<_> {
        let sup = def.superclass.map(|t| internal_name(dex, t)).transpose()?;
        let interfaces = (def.interfaces.iter())
            .map(|&t| internal_name(dex, t))
            .collect::<Result<Vec<_>>>()?;
        Ok((sup, interfaces))
    };
    // Without names for them, `Object` and none.
    let (sup, interfaces) =
        supers().unwrap_or_else(|_| (Some("java/lang/Object".to_owned()), Vec::new()));
    let mut cf = ClassFile::new(acc, &name, sup.as_deref());
    cf.version = (52, 0);
    cf.interfaces = interfaces;
    let mut clinit = JMethod::new(access::STATIC, "<clinit>", "()V");
    let mut c = cf.code();
    throw_new(&mut c, VERIFY_ERROR, &fallback.message());
    clinit.code = Some(c.finish(0)?);
    cf.methods.push(clinit);
    Ok((name, cf.to_bytes()?, fallback))
}

/// `com/example/Foo` as `com.example.Foo`.
fn java_name(internal: &str) -> String {
    internal.replace('/', ".")
}

#[cfg(test)]
mod tests {
    use crate::dex::{ClassDef, Code, DexBuilder, EncodedValue, Field, Method, access};
    use crate::translate::{App, NoClassInfo, Translator, run_java};

    fn static_method(m: u32, ins: u16, insns: Vec<u16>) -> Method {
        Method {
            method: m,
            access: access::PUBLIC | access::STATIC,
            code: Some(Code {
                registers: 1,
                ins,
                outs: 0,
                insns,
                tries: Vec::new(),
            }),
            ..Method::default()
        }
    }

    #[test]
    fn failed_methods_and_classes_throw_verify_error() {
        let mut b = DexBuilder::default();
        let obj = b.t("Ljava/lang/Object;");
        let good = b.method("LLib;", "good", &[], "I");
        let broken = b.method("LLib;", "broken", &["I"], "V");
        let init = b.method("LLib;", "<init>", &["I"], "V");
        let hi = b.method("LBad;", "hi", &[], "V");
        let x = b.field("LBad;", "I", "X");
        let s = b.s("not an int");
        let lib = ClassDef {
            ty: b.t("LLib;"),
            access: access::PUBLIC,
            superclass: Some(obj),
            direct_methods: vec![
                // const/16 v0, 42; return v0
                static_method(good, 0, vec![0x0013, 42, 0x000f]),
                // An unused opcode.
                static_method(broken, 1, vec![0x003e]),
                // A constructor that never calls its super constructor.
                Method {
                    access: access::PUBLIC | access::CONSTRUCTOR,
                    code: Some(Code {
                        registers: 2,
                        ins: 2,
                        ..static_method(init, 2, vec![0x003e]).code.unwrap()
                    }),
                    ..static_method(init, 2, Vec::new())
                },
            ],
            ..ClassDef::default()
        };
        // An int field with a string value: the class header fails.
        let bad = ClassDef {
            ty: b.t("LBad;"),
            access: access::PUBLIC,
            superclass: Some(obj),
            static_fields: vec![Field {
                field: x,
                access: access::PUBLIC | access::STATIC,
                ..Field::default()
            }],
            static_values: vec![EncodedValue::String(s)],
            direct_methods: vec![static_method(hi, 0, vec![0x000e])],
            ..ClassDef::default()
        };
        b.0.classes = vec![lib, bad];
        let dexes = [b.0];
        let app = App::new(&dexes, &NoClassInfo);
        let t = Translator::new(&app, 0);
        let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/dex2class-tests/fallback");
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let mut fallbacks = Vec::new();
        for i in 0..2 {
            // Strict translation fails both.
            assert!(t.translate_class(i).is_err());
            let c = t.translate_class_lenient(i).unwrap();
            std::fs::write(dir.join(format!("{}.class", c.name)), c.bytes).unwrap();
            fallbacks.extend(c.fallbacks);
        }
        let what: Vec<_> = fallbacks
            .iter()
            .map(|f| (f.class, f.what.as_str()))
            .collect();
        assert_eq!(
            what,
            [
                (false, "Lib.broken(I)V"),
                (false, "Lib.<init>(I)V"),
                (true, "Bad")
            ]
        );

        std::fs::write(
            dir.join("Main.java"),
            r#"public class Main {
                public static void main(String[] args) throws Exception {
                    System.out.println(Lib.good());
                    try { Lib.broken(1); } catch (VerifyError e) { System.out.println(e.getMessage()); }
                    try { new Lib(1); } catch (VerifyError e) { System.out.println("new Lib: VerifyError"); }
                    for (int i = 0; i < 2; i++) {
                        try { Class.forName("Bad"); } catch (Throwable e) { System.out.println(e.getClass().getName()); }
                    }
                }
            }"#,
        )
        .unwrap();
        let out = run_java(&dir, "Main.java");
        let lines: Vec<&str> = out.lines().collect();
        assert_eq!(lines.len(), 5, "{out}");
        assert_eq!(lines[0], "42");
        assert_eq!(lines[1], format!("droiduin: {}", fallbacks[0]));
        assert!(
            lines[1].starts_with("droiduin: Lib.broken(I)V: codegen"),
            "{out}"
        );
        assert_eq!(
            lines[2..],
            [
                "new Lib: VerifyError",
                "java.lang.VerifyError",
                "java.lang.NoClassDefFoundError"
            ]
        );
    }
}
