//! Static values a JVM `ConstantValue` cannot carry (`meta::StaticValue::Runtime`):
//! class literals, method types and handles, enum constants, arrays, strings in fields
//! that are not `String`s, and strings too long for the constant pool. They are assigned
//! at the start of `<clinit>`, in field order and before its code, as ART assigns every
//! dex static value (`static_values_off`, dex format "class_data_item") before running
//! the static initializer. A class with such values and no `<clinit>` gets one.

use super::invoke::method_handle;
use super::jtype_of_desc;
use crate::Result;
use crate::class::{ClassFile, CodeBuilder, JStr, JType, Method as JMethod, access as jaccess};
use crate::desc::internal;
use crate::dex::{ClassDef, Dex, EncodedValue};
use crate::translate::Translator;
use crate::translate::meta;

/// Whether `def` has static values assigned at run time.
pub(crate) fn any(dex: &Dex, def: &ClassDef) -> bool {
    runtime(dex, def).next().is_some()
}

/// The static fields of `def` (field index, value) whose values are assigned at run time.
fn runtime<'d>(dex: &'d Dex, def: &'d ClassDef) -> impl Iterator<Item = (u32, &'d EncodedValue)> {
    def.static_fields
        .iter()
        .zip(&def.static_values)
        .filter(|(f, v)| {
            let desc = dex.type_desc(dex.fields[f.field as usize].ty);
            meta::is_runtime_static(dex, v, &desc)
        })
        .map(|(f, v)| (f.field, v))
}

/// Emits the assignments of `def`'s run-time static values.
pub(super) fn assign(t: &Translator, def: &ClassDef, c: &mut CodeBuilder) -> Result<()> {
    let dex = t.dex;
    for (field, v) in runtime(dex, def) {
        let f = dex.fields[field as usize];
        let desc = dex.type_desc(f.ty);
        push(t, c, v, &desc)?;
        c.putstatic(internal(&dex.type_desc(f.class)), &dex.str(f.name), &desc);
    }
    Ok(())
}

/// A `<clinit>` that only assigns `def`'s run-time static values, for a class that has
/// such values and whose translation has no static initializer.
pub(crate) fn clinit(t: &Translator, def: &ClassDef, cf: &mut ClassFile) -> Result<JMethod> {
    let mut c = cf.code();
    assign(t, def, &mut c)?;
    c.return_void();
    let mut m = JMethod::new(jaccess::STATIC, "<clinit>", "()V");
    m.code = Some(c.finish(0)?);
    Ok(m)
}

/// Pushes static value `v` as a value of a field (or array element) of type `desc`.
fn push(t: &Translator, c: &mut CodeBuilder, v: &EncodedValue, desc: &str) -> Result<()> {
    use EncodedValue as V;
    let dex = t.dex;
    match v {
        V::Null => c.aconst_null(),
        V::Boolean(x) => c.iconst(*x as i32),
        V::Byte(x) => c.iconst(*x as i32),
        V::Short(x) => c.iconst(*x as i32),
        V::Char(x) => c.iconst(*x as i32),
        V::Int(x) => c.iconst(*x),
        V::Long(x) => c.lconst(*x),
        V::Float(x) => c.fconst(*x),
        V::Double(x) => c.dconst(*x),
        V::String(s) => c.ldc_str(JStr::from_mutf8(dex.strings[*s as usize].as_slice())),
        V::Type(ty) => {
            let d = dex.type_desc(*ty);
            match primitive_box(&d) {
                Some(class) => c.getstatic(class, "TYPE", "Ljava/lang/Class;"),
                None => c.ldc_class(internal(&d)),
            }
        }
        V::MethodType(p) => c.ldc_method_type(&meta::method_descriptor(dex, *p)?),
        V::MethodHandle(h) => {
            let h = method_handle(t, *h)?;
            c.ldc_method_handle(h.kind, &h.owner, &h.name, &h.desc, h.interface);
        }
        V::Enum(f) => {
            let f = dex.fields[*f as usize];
            c.getstatic(
                internal(&dex.type_desc(f.class)),
                &dex.str(f.name),
                &dex.type_desc(f.ty),
            );
        }
        V::Array(vs) => {
            // An array in a field that is no array type (`Object`) is an `Object[]`.
            let elem = desc.strip_prefix('[').unwrap_or("Ljava/lang/Object;");
            c.iconst(vs.len() as i32);
            let et = jtype_of_desc(elem);
            match et {
                JType::Ref => c.anewarray(internal(elem)),
                t => c.newarray(t),
            }
            for (k, v) in vs.iter().enumerate() {
                c.dup();
                c.iconst(k as i32);
                push(t, c, v, elem)?;
                c.array_store(et);
            }
        }
        V::Field(_) | V::Method(_) | V::Annotation(_) => {
            // Only inside arrays: `meta::static_value` rejects them as field values.
            return Err(crate::Error(
                "static value array of fields, methods or annotations is not supported".into(),
            ));
        }
    }
    Ok(())
}

/// The box class whose `TYPE` is the class of primitive type descriptor `desc`.
fn primitive_box(desc: &str) -> Option<&'static str> {
    Some(match desc {
        "Z" => "java/lang/Boolean",
        "B" => "java/lang/Byte",
        "C" => "java/lang/Character",
        "S" => "java/lang/Short",
        "I" => "java/lang/Integer",
        "J" => "java/lang/Long",
        "F" => "java/lang/Float",
        "D" => "java/lang/Double",
        "V" => "java/lang/Void",
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use crate::dex::{ClassDef, Code, DexBuilder, EncodedValue as V, Field, Method, access};
    use crate::translate::{NoClassInfo, run_on_jvm};

    fn code(registers: u16, insns: Vec<u16>) -> Code {
        Code {
            registers,
            ins: 0,
            outs: 2,
            insns,
            tries: Vec::new(),
        }
    }

    fn method(method: u32, registers: u16, insns: Vec<u16>) -> Method {
        Method {
            method,
            access: access::PUBLIC | access::STATIC,
            code: Some(code(registers, insns)),
            ..Method::default()
        }
    }

    fn field(field: u32) -> Field {
        Field {
            field,
            access: access::PUBLIC | access::STATIC,
            ..Field::default()
        }
    }

    /// Java's `String.hashCode`.
    fn java_hash(s: &str) -> i32 {
        s.encode_utf16()
            .fold(0i32, |h, u| h.wrapping_mul(31).wrapping_add(u as i32))
    }

    #[test]
    fn static_values_without_a_constant_form_are_assigned_before_clinit() {
        let mut b = DexBuilder::default();
        let (obj, class) = ("Ljava/lang/Object;", "Ljava/lang/Class;");
        let out = b.field("Ljava/lang/System;", "Ljava/io/PrintStream;", "out");
        let println = b.method("Ljava/io/PrintStream;", "println", &[obj], "V");
        let println_i = b.method("Ljava/io/PrintStream;", "println", &["I"], "V");
        let println_z = b.method("Ljava/io/PrintStream;", "println", &["Z"], "V");
        let ints = b.method(
            "Ljava/util/Arrays;",
            "toString",
            &["[I"],
            "Ljava/lang/String;",
        );
        let objs = b.method(
            "Ljava/util/Arrays;",
            "toString",
            &["[Ljava/lang/Object;"],
            "Ljava/lang/String;",
        );
        let length = b.method("Ljava/lang/String;", "length", &[], "I");
        let hash = b.method("Ljava/lang/String;", "hashCode", &[], "I");
        let seconds = b.field(
            "Ljava/util/concurrent/TimeUnit;",
            "Ljava/util/concurrent/TimeUnit;",
            "SECONDS",
        );
        let t = "LT;";
        let c = b.field(t, class, "C");
        let p = b.field(t, class, "P");
        let a = b.field(t, class, "A");
        let e = b.field(t, "Ljava/util/concurrent/TimeUnit;", "E");
        let arr = b.field(t, "[I", "ARR");
        let sarr = b.field(t, "[Ljava/lang/String;", "SARR");
        let o = b.field(t, obj, "O");
        let mt = b.field(t, "Ljava/lang/invoke/MethodType;", "MT");
        let k = b.field(t, "I", "K");
        let h = b.field(t, "Ljava/lang/String;", "H");
        let copy = b.field(t, class, "COPY");
        let l = b.field("LU;", class, "L");
        let clinit = b.method(t, "<clinit>", &[], "V");
        let main = b.method("LMain;", "main", &["[Ljava/lang/String;"], "V");
        let huge_of_v = b.method("LV;", "h", &[], "Ljava/lang/String;");
        // Over 64 KB of MUTF-8, with a 3-byte character across the first chunk's end.
        let text = "a中".repeat(40_000);
        let huge = b.s(&text);
        let (s_a, s_o) = (b.s("a"), b.s("o"));
        let (t_ty, u_ty, int_ty) = (b.t(t), b.t("LU;"), b.t("I"));
        let sarr_ty = b.t("[Ljava/lang/String;");
        let mt_proto = b.0.methods[println_i as usize].proto;
        let values = vec![
            V::Type(t_ty),
            V::Type(int_ty),
            V::Type(sarr_ty),
            V::Enum(seconds),
            V::Array(vec![V::Int(1), V::Int(2), V::Int(3)]),
            V::Array(vec![V::String(s_a), V::Null]),
            V::String(s_o),
            V::MethodType(mt_proto),
            V::Int(7),
            V::String(huge),
        ];
        let fields = [c, p, a, e, arr, sarr, o, mt, k, h, copy];
        let t_def = ClassDef {
            ty: t_ty,
            access: access::PUBLIC,
            superclass: Some(b.t(obj)),
            static_fields: fields.iter().map(|&f| field(f)).collect(),
            static_values: values,
            direct_methods: vec![Method {
                access: access::STATIC | access::CONSTRUCTOR,
                ..method(
                    clinit,
                    1,
                    vec![
                        0x0062,
                        c as u16, // sget-object v0, T.C
                        0x0069,
                        copy as u16, // sput-object v0, T.COPY
                        0x000e,
                    ],
                )
            }],
            ..ClassDef::default()
        };
        // No <clinit>: one is made.
        let u_def = ClassDef {
            ty: u_ty,
            access: access::PUBLIC,
            superclass: Some(b.t(obj)),
            static_fields: vec![field(l)],
            static_values: vec![V::Type(u_ty)],
            ..ClassDef::default()
        };
        let v_def = ClassDef {
            ty: b.t("LV;"),
            access: access::PUBLIC,
            superclass: Some(b.t(obj)),
            direct_methods: vec![method(
                huge_of_v,
                1,
                vec![0x001a, huge as u16, 0x0011], // const-string v0, huge; return-object v0
            )],
            ..ClassDef::default()
        };
        let mut insns = Vec::new();
        let print = |get: &[u16], insns: &mut Vec<u16>, m: u32| {
            insns.extend_from_slice(get);
            insns.extend_from_slice(&[0x0162, out as u16, 0x206e, m as u16, 0x0001]);
        };
        for f in [c, p, a, e, o, mt, copy, l] {
            print(&[0x0062, f as u16], &mut insns, println);
        }
        for (f, m) in [(arr, ints), (sarr, objs)] {
            // sget-object v0; invoke-static {v0}; move-result-object v0
            print(
                &[0x0062, f as u16, 0x1071, m as u16, 0x0000, 0x000c],
                &mut insns,
                println,
            );
        }
        print(&[0x0060, k as u16], &mut insns, println_i);
        for m in [length, hash] {
            // sget-object v0, T.H; invoke-virtual {v0}; move-result v0
            print(
                &[0x0062, h as u16, 0x106e, m as u16, 0x0000, 0x000a],
                &mut insns,
                println_i,
            );
        }
        insns.extend_from_slice(&[
            0x0062,
            h as u16, // sget-object v0, T.H
            0x0071,
            huge_of_v as u16,
            0x0000, // invoke-static {}, V.h()
            0x020c, // move-result-object v2
            0x011a,
            huge as u16, // const-string v1, huge
            0x0312,      // const/4 v3, 0
            0x2033,
            0x0005, // if-ne v0, v2, +5
            0x1233,
            0x0003, // if-ne v2, v1, +3
            0x1312, // const/4 v3, 1
            0x0162,
            out as u16, // sget-object v1, System.out
            0x206e,
            println_z as u16,
            0x0031, // invoke-virtual {v1, v3}
            0x000e,
        ]);
        let main_def = ClassDef {
            ty: b.t("LMain;"),
            access: access::PUBLIC,
            superclass: Some(b.t(obj)),
            direct_methods: vec![Method {
                code: Some(Code {
                    ins: 1,
                    ..code(5, insns)
                }),
                ..method(main, 5, Vec::new())
            }],
            ..ClassDef::default()
        };
        b.0.classes = vec![t_def, u_def, v_def, main_def];
        let out = run_on_jvm(std::slice::from_ref(&b.0), &NoClassInfo, "statics", "Main");
        let expected = format!(
            "class T\nint\nclass [Ljava.lang.String;\nSECONDS\no\n(int)void\nclass T\nclass U\n\
             [1, 2, 3]\n[a, null]\n7\n80000\n{}\ntrue\n",
            java_hash(&text)
        );
        assert_eq!(out, expected);
    }
}
