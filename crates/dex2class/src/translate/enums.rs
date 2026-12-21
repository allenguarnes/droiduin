//! What HotSpot's reflection needs of an app's enums: the names of their constants and a
//! `values()` method.
//!
//! [`constant_names`]: the `name()` of an enum's constants, by the static field holding each.
//! A JVM annotation names an enum value by the constant's name (`Enum.valueOf`); dex names
//! the static field, and ART reads that field. The two differ once a shrinker has renamed
//! the field (`hie.a` holding the constant named `NONE`): HotSpot then fails to parse the
//! annotation (`AnnotationFormatError`, `EnumConstantNotPresentException`). The name comes
//! from the enum's `<clinit>`, which javac, kotlinc, d8 and R8 all emit as
//! `new E(name, ordinal, ...)` followed by a `sput-object` to the constant's field.
//!
//! [`values_method`]: HotSpot reads an enum's constants (`Class.getEnumConstants`,
//! `Enum.valueOf`, `EnumMap`, annotation elements) by calling its `values()`, which R8 renames
//! or removes unless something keeps it. An annotation does not: ART reads the constant from
//! its field.

use std::collections::HashMap;

use crate::Result;
use crate::class::{ClassFile, JType, Method as JMethod, access};
use crate::dex::{ClassDef, Dex, Insn, InvokeKind, Reg, decode};

/// Field name to constant name, for the constants of enum `def` whose two names differ.
pub(crate) fn constant_names(dex: &Dex, def: &ClassDef) -> HashMap<String, String> {
    let mut names = HashMap::new();
    let clinit = def.direct_methods.iter().find(|m| {
        dex.methods
            .get(m.method as usize)
            .is_some_and(|r| dex.strings[r.name as usize] == b"<clinit>")
    });
    let Some(Ok(insns)) = clinit
        .and_then(|m| m.code.as_ref())
        .map(|c| decode(&c.insns).and_then(|i| dex.check_refs(&i).map(|()| i)))
    else {
        return names;
    };
    // Registers holding a string constant, and ones holding an object constructed with a
    // string constant as its first argument (the string index, both). Straight-line code:
    // other writes to a register are not followed, as none sits between a constant's
    // construction and its store.
    let mut strings: HashMap<Reg, u32> = HashMap::new();
    let mut named: HashMap<Reg, u32> = HashMap::new();
    for (_, insn) in &insns {
        match insn {
            Insn::ConstString { dst, string } => {
                named.remove(dst);
                strings.insert(*dst, *string);
            }
            Insn::NewInstance { dst, .. } => {
                named.remove(dst);
                strings.remove(dst);
            }
            Insn::Move { dst, src, .. } => {
                match strings.get(src).copied() {
                    Some(s) => strings.insert(*dst, s),
                    None => strings.remove(dst),
                };
                match named.get(src).copied() {
                    Some(s) => named.insert(*dst, s),
                    None => named.remove(dst),
                };
            }
            // The constant's own class, or its body's subclass.
            Insn::Invoke {
                kind: InvokeKind::Direct,
                method,
                args,
            } if args.len() >= 2 => {
                let init = dex
                    .methods
                    .get(*method as usize)
                    .is_some_and(|r| dex.strings[r.name as usize] == b"<init>");
                if let (true, Some(&s)) = (init, strings.get(&args[1])) {
                    named.insert(args[0], s);
                }
            }
            Insn::StaticPut { src, field, .. } => {
                let (Some(f), Some(&s)) = (dex.fields.get(*field as usize), named.get(src)) else {
                    continue;
                };
                if f.class == def.ty
                    && f.ty == def.ty
                    && dex.strings[f.name as usize] != dex.strings[s as usize]
                {
                    names.insert(dex.str(f.name).into_owned(), dex.str(s).into_owned());
                }
            }
            _ => {}
        }
    }
    names
}

/// `public static synthetic E[] values()` for enum class `cf`, whose fields and methods are
/// complete; `None` when `cf` is not an enum or declares a method of that name and descriptor.
///
/// It returns a new array of the constants' fields, sorted: dex orders fields by name, while
/// `EnumMap` and `EnumSet` index the array by ordinal, which is how enums compare.
pub(crate) fn values_method(cf: &mut ClassFile) -> Result<Option<JMethod>> {
    // The class of a constant with a body is marked an enum too, but extends its enum.
    if cf.access & access::ENUM == 0 || cf.super_class.as_deref() != Some("java/lang/Enum") {
        return Ok(None);
    }
    let this = cf.this_class.clone();
    let desc = format!("L{this};");
    let values_desc = format!("()[{desc}");
    if cf
        .methods
        .iter()
        .any(|m| m.name == "values" && m.descriptor == values_desc)
    {
        return Ok(None);
    }
    let constant = access::STATIC | access::ENUM;
    let constants: Vec<String> = cf
        .fields
        .iter()
        .filter(|f| f.access & constant == constant && f.descriptor == desc)
        .map(|f| f.name.clone())
        .collect();
    let mut c = cf.code();
    c.iconst(constants.len() as i32);
    c.anewarray(&this);
    for (i, name) in constants.iter().enumerate() {
        c.dup();
        c.iconst(i as i32);
        c.getstatic(&this, name, &desc);
        c.array_store(JType::Ref);
    }
    c.dup();
    c.invokestatic("java/util/Arrays", "sort", "([Ljava/lang/Object;)V");
    c.return_value(JType::Ref);
    let mut m = JMethod::new(
        access::PUBLIC | access::STATIC | access::SYNTHETIC,
        "values",
        &values_desc,
    );
    m.code = Some(c.finish(0)?);
    Ok(Some(m))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::dex::{Code, DexBuilder, Method};

    #[test]
    fn renamed_constant_gets_its_name() {
        let mut b = DexBuilder::default();
        let ty = b.t("LE;");
        let field = b.field("LE;", "LE;", "a");
        let kept = b.field("LE;", "LE;", "KEPT");
        let init = b.method("LE;", "<init>", &["Ljava/lang/String;", "I"], "V");
        let clinit = b.method("LE;", "<clinit>", &[], "V");
        let (none, kept_name) = (b.s("NONE"), b.s("KEPT"));
        let constant = |name: u32, field: u32| {
            [
                0x0022,
                ty as u16, // new-instance v0, E
                0x011a,
                name as u16, // const-string v1, name
                0x0212,      // const/4 v2, 0
                0x3070,
                init as u16,
                0x0210, // invoke-direct {v0, v1, v2}, E.<init>
                0x0069,
                field as u16, // sput-object v0, field
            ]
        };
        let mut insns = constant(none, field).to_vec();
        insns.extend(constant(kept_name, kept));
        insns.push(0x000e); // return-void
        let def = ClassDef {
            ty,
            direct_methods: vec![Method {
                method: clinit,
                code: Some(Code {
                    registers: 3,
                    insns,
                    ..Code::default()
                }),
                ..Method::default()
            }],
            ..ClassDef::default()
        };
        let names = constant_names(&b.0, &def);
        assert_eq!(names.len(), 1);
        assert_eq!(names["a"], "NONE");
    }
}
