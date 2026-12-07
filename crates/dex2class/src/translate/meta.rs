//! Class header, fields, method declarations, and metadata: access flags,
//! `ConstantValue` from dex static values, annotations, and dex system
//! annotations (`dalvik/annotation/*`) mapped back to JVM attributes.
//!
//! References: dex format "System annotations"
//! (<https://source.android.com/docs/core/runtime/dex-format#system-annotation>),
//! JVMS §4.7.2 (`ConstantValue`), §4.7.6 (`InnerClasses`), §4.7.7 (`EnclosingMethod`),
//! §4.7.9 (`Signature`), §4.7.16-22 (annotations).

use super::Translator;
use crate::class::{
    Annotation as JAnnotation, ClassFile, Constant, ElementValue,
    EnclosingMethod as JEnclosingMethod, Field as JField, InnerClass, JStr, Method as JMethod,
    access,
};
use crate::dex::{
    Annotation, ClassDef, Dex, EncodedAnnotation, EncodedValue, Field, FieldRef, Method,
};
use crate::{Error, Result};

/// ART's marker of a native method called without `JNIEnv*` and `jclass` (build
/// visibility, but ART reads it at run time), and the run-time visible annotation the
/// translation adds for it, which Droiduin's `RegisterNatives` looks for.
const CRITICAL_NATIVE: &str = "Ldalvik/annotation/optimization/CriticalNative;";
const CRITICAL_NATIVE_MARK: &str = "Ldroiduin/runtime/CriticalNative;";

const RETENTION: &str = "Ljava/lang/annotation/Retention;";

/// Annotation visibilities in dex `annotation_item`.
const VISIBILITY_BUILD: u8 = 0;
const VISIBILITY_RUNTIME: u8 = 1;
const VISIBILITY_SYSTEM: u8 = 2;

/// The class file for `def` with header, interfaces, fields, and class attributes. No methods.
///
/// Every class is public: where paths disagree on a value's type, the translation casts it
/// to the type a use needs (see `codegen`), which the JVM resolves with an access check. R8
/// output passes values of another package's package-private class on (as an argument of
/// its public constructor), which dex does without a cast and ART without a check. A nested
/// class keeps its modifiers for reflection in `InnerClasses`; a top-level one reports
/// `public`.
pub(crate) fn class_file(t: &Translator, def: &ClassDef) -> Result<ClassFile> {
    let dex = t.dex;
    let mut acc = def.access as u16 | access::PUBLIC;
    if acc & access::INTERFACE == 0 {
        acc |= access::SUPER;
    }
    let this = internal_name(dex, def.ty)?;
    let sup = def.superclass.map(|t| internal_name(dex, t)).transpose()?;
    let mut cf = ClassFile::new(acc, &this, sup.as_deref());
    // Java 8: StackMapTable frames, interface statics/privates, invokedynamic.
    cf.version = (52, 0);
    cf.interfaces = def
        .interfaces
        .iter()
        .map(|&t| internal_name(dex, t))
        .collect::<Result<_>>()?;
    cf.source_file = def.source_file.map(|s| dex.str(s).into_owned());

    cf.fields
        .reserve_exact(def.static_fields.len() + def.instance_fields.len());
    for (i, f) in def.static_fields.iter().enumerate() {
        let mut jf = field(t, f)?;
        // Dex applies static values to non-final fields too; so does the JVM (§4.7.2).
        // The rest are assigned at the start of `<clinit>` (see `codegen::statics`).
        if let Some(v) = def.static_values.get(i) {
            let sv = static_value(dex, v, &jf.descriptor)
                .map_err(|e| Error(format!("field {}: {}", jf.name, e.0)))?;
            if let StaticValue::Constant(c) = sv {
                jf.constant_value = Some(c);
            }
        }
        cf.fields.push(jf);
    }
    for f in &def.instance_fields {
        cf.fields.push(field(t, f)?);
    }

    annotations(
        t,
        &def.annotations,
        &mut cf.visible_annotations,
        &mut cf.invisible_annotations,
    )?;
    // ART returns every annotation a use site marks run-time visible, whatever the annotation
    // type's own `@Retention`; HotSpot drops those whose type is not `@Retention(RUNTIME)`.
    // R8 strips `@Retention` from annotation types, which leaves them at the JVM's default
    // (CLASS): give those RUNTIME, so their run-time visible uses stay visible.
    if def.access & crate::dex::access::ANNOTATION != 0
        && !cf
            .visible_annotations
            .iter()
            .any(|a| a.type_desc == RETENTION)
    {
        cf.visible_annotations.push(JAnnotation {
            type_desc: RETENTION.to_owned(),
            elements: vec![(
                "value".to_owned(),
                ElementValue::Enum {
                    type_desc: "Ljava/lang/annotation/RetentionPolicy;".to_owned(),
                    name: "RUNTIME".to_owned(),
                },
            )],
        });
    }
    let mut members: &[EncodedValue] = &[];
    for (kind, a) in system_annotations(dex, &def.annotations) {
        match kind {
            System::Signature => cf.signature = Some(signature(dex, a)?),
            System::MemberClasses => members = array(dex, a)?,
            // InnerClass, EnclosingClass, EnclosingMethod: read through `nesting` below.
            // AnnotationDefault: read per method in `method`.
            // ponytail: SourceDebugExtension, NestHost/NestMembers, Record and
            // PermittedSubclasses are dropped (all but the first need class files past 52).
            _ => {}
        }
    }

    // This class's own entry, then one per class nested in it. HotSpot checks
    // both sides: getDeclaringClass() on a member, local, or anonymous class
    // requires the enclosing class to list it.
    if let Some(n) = nesting(dex, &def.annotations)? {
        cf.enclosing_method = enclosing_method(dex, &n)?;
        cf.inner_classes
            .push(inner_class_entry(dex, this.clone(), &n)?);
    }
    for inner in t.nested_in(def.ty) {
        // `nested_in` only yields classes whose nesting parsed.
        if let Some(n) = nesting(dex, &inner.annotations)? {
            cf.inner_classes
                .push(inner_class_entry(dex, internal_name(dex, inner.ty)?, &n)?);
        }
    }
    // Members defined in another dex: their own flags and name are out of reach here.
    // HotSpot reads a class's flags and simple name only from its own entry.
    for m in members {
        let &EncodedValue::Type(ty) = m else {
            return Err(bad_annotation("MemberClasses"));
        };
        if t.nested_in(def.ty).all(|c| c.ty != ty) {
            let inner = internal_name(dex, ty)?;
            let name = member_simple_name(&this, &inner).to_owned();
            cf.inner_classes.push(InnerClass {
                inner,
                outer: Some(this.clone()),
                name: Some(name),
                access: 0,
            });
        }
    }
    Ok(cf)
}

/// A method's declaration (access, name, descriptor, attributes) without its code.
pub(crate) fn method(t: &Translator, def: &ClassDef, method: &Method) -> Result<JMethod> {
    let dex = t.dex;
    let mut acc = method.access as u16;
    // Dex code locks with its own monitor instructions; the flag only records the source's
    // `synchronized` (dex format: "no effect on execution"), which reflection reports
    // (libcore `Executable.fixMethodFlags`). The JVM's flag also locks on entry: `this`, which
    // the code locks anyway, or for a static method the class. An instance method an
    // optimizer made static (Redex, in Meta's apps) keeps the flag and locks its first
    // parameter, so the class lock would be one Android never takes, and deadlocks against
    // the object's (Facebook's main thread). Static methods therefore go without it.
    if method.access & crate::dex::access::DECLARED_SYNCHRONIZED != 0
        && method.access & crate::dex::access::STATIC == 0
    {
        acc |= access::SYNCHRONIZED;
    }
    let r = dex
        .methods
        .get(method.method as usize)
        .ok_or_else(|| Error(format!("method index {} out of range", method.method)))?;
    let mut jm = JMethod::new(acc, &dex.str(r.name), &method_descriptor(dex, r.proto)?);
    method_attributes(t, def, method, r.name, &mut jm)
        .map_err(|e| Error(format!("method {}{}: {}", jm.name, jm.descriptor, e.0)))?;
    Ok(jm)
}

/// Signature, Exceptions, annotations, parameter annotations, and AnnotationDefault
/// of `method`, whose name is string `name`.
fn method_attributes(
    t: &Translator,
    def: &ClassDef,
    method: &Method,
    name: u32,
    jm: &mut JMethod,
) -> Result<()> {
    let dex = t.dex;
    annotations(
        t,
        &method.annotations,
        &mut jm.visible_annotations,
        &mut jm.invisible_annotations,
    )?;
    if jm
        .invisible_annotations
        .iter()
        .any(|a| a.type_desc == CRITICAL_NATIVE)
    {
        jm.visible_annotations.push(JAnnotation {
            type_desc: CRITICAL_NATIVE_MARK.into(),
            elements: Vec::new(),
        });
    }
    for (kind, a) in system_annotations(dex, &method.annotations) {
        match kind {
            System::Signature => jm.signature = Some(signature(dex, a)?),
            System::Throws => {
                jm.exceptions = array(dex, a)?
                    .iter()
                    .map(|v| match *v {
                        EncodedValue::Type(ty) => internal_name(dex, ty),
                        _ => Err(bad_annotation("Throws")),
                    })
                    .collect::<Result<_>>()?;
            }
            // ponytail: MethodParameters is dropped; emit it when reflection on parameter names needs it.
            _ => {}
        }
    }

    // Build-time parameter annotations have no attribute in the class writer; drop them.
    let params = &method.param_annotations;
    if params
        .iter()
        .flatten()
        .any(|a| a.visibility == VISIBILITY_RUNTIME)
    {
        jm.visible_parameter_annotations = params
            .iter()
            .map(|set| {
                set.iter()
                    .filter(|a| a.visibility == VISIBILITY_RUNTIME)
                    .map(|a| annotation(t, &a.annotation))
                    .collect()
            })
            .collect::<Result<_>>()?;
    }

    // An annotation interface keeps all its defaults in one class-level
    // AnnotationDefault, an instance of itself with one element per method.
    if def.access & crate::dex::access::ANNOTATION != 0 {
        let defaults = system_annotations(dex, &def.annotations)
            .find(|(k, _)| *k == System::AnnotationDefault);
        if let Some((_, a)) = defaults {
            let Some(EncodedValue::Annotation(values)) = value(dex, a, b"value") else {
                return Err(bad_annotation("AnnotationDefault"));
            };
            if let Some((_, v)) = values.elements.iter().find(|(n, _)| *n == name) {
                jm.annotation_default = Some(element_value(t, v)?);
            }
        }
    }
    Ok(())
}

/// A field's declaration with its annotations and signature; no `ConstantValue`.
fn field(t: &Translator, f: &Field) -> Result<JField> {
    let dex = t.dex;
    let r = field_ref(dex, f.field)?;
    let mut jf = JField::new(f.access as u16, &dex.str(r.name), &dex.type_desc(r.ty));
    let attrs = |jf: &mut JField| -> Result<()> {
        annotations(
            t,
            &f.annotations,
            &mut jf.visible_annotations,
            &mut jf.invisible_annotations,
        )?;
        for (kind, a) in system_annotations(dex, &f.annotations) {
            if kind == System::Signature {
                jf.signature = Some(signature(dex, a)?);
            }
        }
        Ok(())
    };
    attrs(&mut jf).map_err(|e| Error(format!("field {}: {}", jf.name, e.0)))?;
    Ok(jf)
}

/// How a static field's dex static value reaches the field.
#[derive(Debug, PartialEq)]
pub(crate) enum StaticValue {
    /// `null` or zero: the field's default value.
    Default,
    /// A `ConstantValue` attribute.
    Constant(Constant),
    /// Assigned at the start of `<clinit>`, before its code, as ART assigns every static
    /// value before running it: class literals, method types and handles, enum constants,
    /// arrays, strings in non-`String` fields and strings too long for the constant pool.
    Runtime,
}

/// How static field with descriptor `desc` gets dex static value `v`.
pub(crate) fn static_value(dex: &Dex, v: &EncodedValue, desc: &str) -> Result<StaticValue> {
    use EncodedValue as V;
    if is_runtime_static(dex, v, desc) {
        return Ok(StaticValue::Runtime);
    }
    let int_like = matches!(desc, "Z" | "B" | "C" | "S" | "I");
    let (c, fits) = match *v {
        V::Null => return Ok(StaticValue::Default),
        V::Boolean(x) => (Constant::Int(x as i32), int_like),
        V::Byte(x) => (Constant::Int(x as i32), int_like),
        V::Short(x) => (Constant::Int(x as i32), int_like),
        V::Char(x) => (Constant::Int(x as i32), int_like),
        V::Int(x) => (Constant::Int(x), int_like),
        V::Long(x) => (Constant::Long(x), desc == "J"),
        V::Float(x) => (Constant::Float(x), desc == "F"),
        V::Double(x) => (Constant::Double(x), desc == "D"),
        V::String(s) => (Constant::String(jstr(dex, s)), desc == "Ljava/lang/String;"),
        V::Field(_) | V::Method(_) | V::Annotation(_) => {
            return Err(Error(format!(
                "static value of kind {} is not supported",
                kind(v)
            )));
        }
        _ => (Constant::Int(0), false),
    };
    if !fits {
        return Err(Error(format!(
            "static value of kind {} does not fit type {desc}",
            kind(v)
        )));
    }
    Ok(StaticValue::Constant(c))
}

/// Whether static value `v` of a field with descriptor `desc` is [`StaticValue::Runtime`].
pub(crate) fn is_runtime_static(dex: &Dex, v: &EncodedValue, desc: &str) -> bool {
    use EncodedValue as V;
    desc.starts_with(['L', '['])
        && match *v {
            V::String(s) => desc != "Ljava/lang/String;" || dex.strings[s as usize].len() > 0xFFFF,
            V::Type(_) | V::MethodType(_) | V::MethodHandle(_) | V::Enum(_) | V::Array(_) => true,
            _ => false,
        }
}

/// Dex annotation types under `dalvik/annotation/` that we map to attributes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum System {
    AnnotationDefault,
    EnclosingClass,
    EnclosingMethod,
    InnerClass,
    MemberClasses,
    Signature,
    Throws,
    Other,
}

/// The system annotations in `list`, classified by type.
fn system_annotations<'d>(
    dex: &'d Dex,
    list: &'d [Annotation],
) -> impl Iterator<Item = (System, &'d EncodedAnnotation)> + 'd {
    list.iter()
        .filter(|a| a.visibility == VISIBILITY_SYSTEM)
        .map(move |a| {
            let desc = &dex.strings[dex.types[a.annotation.ty as usize] as usize];
            let kind = match desc
                .strip_prefix(b"Ldalvik/annotation/")
                .and_then(|n| n.strip_suffix(b";"))
            {
                Some(b"AnnotationDefault") => System::AnnotationDefault,
                Some(b"EnclosingClass") => System::EnclosingClass,
                Some(b"EnclosingMethod") => System::EnclosingMethod,
                Some(b"InnerClass") => System::InnerClass,
                Some(b"MemberClasses") => System::MemberClasses,
                Some(b"Signature") => System::Signature,
                Some(b"Throws") => System::Throws,
                _ => System::Other,
            };
            (kind, &a.annotation)
        })
}

/// Appends the runtime (visible) and build (invisible) annotations of `list`. System ones are skipped.
fn annotations(
    t: &Translator,
    list: &[Annotation],
    visible: &mut Vec<JAnnotation>,
    invisible: &mut Vec<JAnnotation>,
) -> Result<()> {
    for a in list {
        match a.visibility {
            VISIBILITY_RUNTIME => visible.push(annotation(t, &a.annotation)?),
            VISIBILITY_BUILD => invisible.push(annotation(t, &a.annotation)?),
            _ => {}
        }
    }
    Ok(())
}

fn annotation(t: &Translator, a: &EncodedAnnotation) -> Result<JAnnotation> {
    let dex = t.dex;
    Ok(JAnnotation {
        type_desc: dex.type_desc(a.ty).into_owned(),
        elements: a
            .elements
            .iter()
            .map(|(name, v)| Ok((dex.str(*name).into_owned(), element_value(t, v)?)))
            .collect::<Result<_>>()?,
    })
}

/// Annotation element value. Dex-only kinds (null, method, field, method type and
/// handle) cannot appear in a JVM annotation. An enum value is the constant's `name()`,
/// which an app's own enum may hold in a field of another name (see `enums`).
fn element_value(t: &Translator, v: &EncodedValue) -> Result<ElementValue> {
    let dex = t.dex;
    use ElementValue as E;
    use EncodedValue as V;
    Ok(match *v {
        V::Byte(x) => E::Byte(x),
        V::Short(x) => E::Short(x),
        V::Char(x) => E::Char(x),
        V::Int(x) => E::Int(x),
        V::Long(x) => E::Long(x),
        V::Float(x) => E::Float(x),
        V::Double(x) => E::Double(x),
        V::Boolean(x) => E::Boolean(x),
        V::String(s) => E::String(jstr(dex, s)),
        V::Type(ty) => E::Class(dex.type_desc(ty).into_owned()),
        V::Enum(f) => {
            let r = field_ref(dex, f)?;
            let field = dex.str(r.name);
            let name = t
                .app
                .class_of(t.dex_index, r.class)
                .and_then(|c| t.app.enum_constant_name(c, &field));
            E::Enum {
                type_desc: dex.type_desc(r.class).into_owned(),
                name: name.unwrap_or_else(|| field.into_owned()),
            }
        }
        V::Annotation(ref a) => E::Annotation(annotation(t, a)?),
        V::Array(ref vs) => E::Array(
            vs.iter()
                .map(|v| element_value(t, v))
                .collect::<Result<_>>()?,
        ),
        V::Null | V::MethodType(_) | V::MethodHandle(_) | V::Field(_) | V::Method(_) => {
            return Err(Error(format!(
                "annotation element of kind {} has no JVM form",
                kind(v)
            )));
        }
    })
}

/// `dalvik/annotation/Signature`: the signature split into a string array; concatenated.
fn signature(dex: &Dex, a: &EncodedAnnotation) -> Result<String> {
    let parts = array(dex, a)?;
    let mut s = String::new();
    for p in parts {
        let &EncodedValue::String(i) = p else {
            return Err(bad_annotation("Signature"));
        };
        s.push_str(&dex.str(i));
    }
    Ok(s)
}

/// Where a nested class is declared, from its `InnerClass` and `EnclosingClass` /
/// `EnclosingMethod` system annotations.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct Nesting {
    /// String index of the simple name; `None` for anonymous classes.
    name: Option<u32>,
    access: u16,
    enclosing: Enclosing,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Enclosing {
    None,
    /// Type index: a member class, or an anonymous class outside any method.
    Class(u32),
    /// Method index: a local or anonymous class inside this method or constructor.
    Method(u32),
}

/// The nesting of a class with annotations `list`; `None` unless it has `InnerClass`.
fn nesting(dex: &Dex, list: &[Annotation]) -> Result<Option<Nesting>> {
    let (mut inner, mut enclosing) = (None, Enclosing::None);
    for (kind, a) in system_annotations(dex, list) {
        match kind {
            System::InnerClass => {
                let Some(&EncodedValue::Int(access)) = value(dex, a, b"accessFlags") else {
                    return Err(bad_annotation("InnerClass"));
                };
                let name = match value(dex, a, b"name") {
                    Some(&EncodedValue::String(s)) => Some(s),
                    Some(EncodedValue::Null) => None,
                    _ => return Err(bad_annotation("InnerClass")),
                };
                inner = Some((name, access as u16));
            }
            System::EnclosingClass => match value(dex, a, b"value") {
                Some(&EncodedValue::Type(ty)) => enclosing = Enclosing::Class(ty),
                _ => return Err(bad_annotation("EnclosingClass")),
            },
            System::EnclosingMethod => match value(dex, a, b"value") {
                Some(&EncodedValue::Method(m)) => enclosing = Enclosing::Method(m),
                _ => return Err(bad_annotation("EnclosingMethod")),
            },
            _ => {}
        }
    }
    Ok(inner.map(|(name, access)| Nesting {
        name,
        access,
        enclosing,
    }))
}

/// Type index of the class that encloses `def` (directly, or through its enclosing
/// method), for [`Translator`]'s nesting index. `None` for top-level classes and
/// malformed annotations, which `class_file` reports for `def` itself.
pub(super) fn enclosing_type(dex: &Dex, def: &ClassDef) -> Option<u32> {
    match nesting(dex, &def.annotations).ok()??.enclosing {
        Enclosing::None => None,
        Enclosing::Class(ty) => Some(ty),
        Enclosing::Method(m) => dex.methods.get(m as usize).map(|r| r.class),
    }
}

/// The `InnerClasses` entry for nested class `inner`. Like ART, a named class with
/// an enclosing class but no enclosing method is a member; the enclosing class
/// emits the same entry, so both sides agree.
fn inner_class_entry(dex: &Dex, inner: String, n: &Nesting) -> Result<InnerClass> {
    let outer = match (n.enclosing, n.name) {
        (Enclosing::Class(ty), Some(_)) => Some(internal_name(dex, ty)?),
        _ => None,
    };
    Ok(InnerClass {
        inner,
        outer,
        name: n.name.map(|s| dex.str(s).into_owned()),
        access: n.access,
    })
}

/// `EnclosingMethod` for local and anonymous classes; `None` for member classes.
fn enclosing_method(dex: &Dex, n: &Nesting) -> Result<Option<JEnclosingMethod>> {
    Ok(match (n.enclosing, n.name) {
        (Enclosing::Method(m), _) => {
            let r = dex
                .methods
                .get(m as usize)
                .ok_or_else(|| Error(format!("method index {m} out of range")))?;
            Some(JEnclosingMethod {
                class: internal_name(dex, r.class)?,
                method: Some((
                    dex.str(r.name).into_owned(),
                    method_descriptor(dex, r.proto)?,
                )),
            })
        }
        (Enclosing::Class(ty), None) => Some(JEnclosingMethod {
            class: internal_name(dex, ty)?,
            method: None,
        }),
        (Enclosing::Class(_), Some(_)) | (Enclosing::None, _) => None,
    })
}

/// Simple name of member class `inner` of `outer`, from binary names alone
/// (`a/B$C` in `a/B` is `C`). For members whose own class is not in this dex.
fn member_simple_name<'s>(outer: &str, inner: &'s str) -> &'s str {
    inner
        .strip_prefix(outer)
        .and_then(|r| r.strip_prefix('$'))
        .unwrap_or_else(|| inner.rsplit(['$', '/']).next().unwrap_or(inner))
}

/// Element `name` of annotation `a`.
fn value<'a>(dex: &Dex, a: &'a EncodedAnnotation, name: &[u8]) -> Option<&'a EncodedValue> {
    a.elements
        .iter()
        .find(|(n, _)| dex.strings[*n as usize] == name)
        .map(|(_, v)| v)
}

/// The `value` array of a system annotation.
fn array<'a>(dex: &Dex, a: &'a EncodedAnnotation) -> Result<&'a [EncodedValue]> {
    match value(dex, a, b"value") {
        Some(EncodedValue::Array(vs)) => Ok(vs),
        _ => Err(bad_annotation(&dex.type_desc(a.ty))),
    }
}

fn bad_annotation(what: &str) -> Error {
    Error(format!("malformed dalvik annotation {what}"))
}

/// Name of an encoded value's kind, for error messages.
fn kind(v: &EncodedValue) -> &'static str {
    use EncodedValue as V;
    match v {
        V::Byte(_) => "byte",
        V::Short(_) => "short",
        V::Char(_) => "char",
        V::Int(_) => "int",
        V::Long(_) => "long",
        V::Float(_) => "float",
        V::Double(_) => "double",
        V::MethodType(_) => "method type",
        V::MethodHandle(_) => "method handle",
        V::String(_) => "string",
        V::Type(_) => "type",
        V::Field(_) => "field",
        V::Method(_) => "method",
        V::Enum(_) => "enum",
        V::Array(_) => "array",
        V::Annotation(_) => "annotation",
        V::Null => "null",
        V::Boolean(_) => "boolean",
    }
}

/// String `idx` as MUTF-8, kept byte for byte.
fn jstr(dex: &Dex, idx: u32) -> JStr {
    JStr::from_mutf8(dex.strings[idx as usize].as_slice())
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
    dex.proto_desc(proto)
        .ok_or_else(|| Error(format!("proto index {proto} out of range")))
}

fn field_ref(dex: &Dex, idx: u32) -> Result<&FieldRef> {
    dex.fields
        .get(idx as usize)
        .ok_or_else(|| Error(format!("field index {idx} out of range")))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::dex::DexBuilder;
    use EncodedValue as V;

    impl DexBuilder {
        fn anno(
            &mut self,
            visibility: u8,
            ty: &str,
            elements: Vec<(&str, EncodedValue)>,
        ) -> Annotation {
            let elements = elements.into_iter().map(|(n, v)| (self.s(n), v)).collect();
            Annotation {
                visibility,
                annotation: EncodedAnnotation {
                    ty: self.t(ty),
                    elements,
                },
            }
        }

        fn inner_class(&mut self, name: Option<&str>, access: u16) -> Annotation {
            let name = name.map_or(V::Null, |n| V::String(self.s(n)));
            let access = V::Int(access as i32);
            self.anno(
                VISIBILITY_SYSTEM,
                "Ldalvik/annotation/InnerClass;",
                vec![("accessFlags", access), ("name", name)],
            )
        }

        fn class(&mut self, desc: &str, access: u32, annotations: Vec<Annotation>) -> ClassDef {
            ClassDef {
                ty: self.t(desc),
                access,
                superclass: Some(self.t("Ljava/lang/Object;")),
                annotations,
                ..ClassDef::default()
            }
        }
    }

    #[test]
    fn element_values_nest() {
        let mut b = DexBuilder::default();
        let level = b.field("LLevel;", "LLevel;", "HIGH");
        let nested = b.anno(
            VISIBILITY_RUNTIME,
            "LNested;",
            vec![("value", V::String(0))],
        );
        let v = V::Array(vec![
            V::Enum(level),
            V::Type(b.t("[Ljava/lang/String;")),
            V::Annotation(nested.annotation),
            V::Array(vec![
                V::Char(b'z' as u16),
                V::Boolean(true),
                V::Float(f32::NAN),
            ]),
        ]);
        let dexes = [b.0];
        let app = crate::translate::App::new(&dexes, &crate::translate::NoClassInfo);
        let t = Translator::new(&app, 0);
        let ElementValue::Array(got) = element_value(&t, &v).unwrap() else {
            panic!()
        };
        assert_eq!(
            got[0],
            ElementValue::Enum {
                type_desc: "LLevel;".into(),
                name: "HIGH".into()
            }
        );
        assert_eq!(got[1], ElementValue::Class("[Ljava/lang/String;".into()));
        let ElementValue::Annotation(a) = &got[2] else {
            panic!()
        };
        assert_eq!(a.type_desc, "LNested;");
        assert_eq!(a.elements[0].0, "value");
        let ElementValue::Array(inner) = &got[3] else {
            panic!()
        };
        assert_eq!(
            inner[..2],
            [ElementValue::Char(b'z' as u16), ElementValue::Boolean(true)]
        );
        assert!(matches!(inner[2], ElementValue::Float(f) if f.is_nan()));
        for bad in [V::Null, V::Method(0)] {
            assert!(element_value(&t, &bad).is_err());
        }
    }

    #[test]
    fn signature_concatenates() {
        let mut b = DexBuilder::default();
        let parts = [
            "<T:",
            "Ljava/lang/Object;",
            ">",
            "Ljava/util/List<",
            "TT;>;",
        ]
        .map(|p| V::String(b.s(p)));
        let a = b.anno(
            VISIBILITY_SYSTEM,
            "Ldalvik/annotation/Signature;",
            vec![("value", V::Array(parts.to_vec()))],
        );
        let dex = b.0;
        assert_eq!(
            signature(&dex, &a.annotation).unwrap(),
            "<T:Ljava/lang/Object;>Ljava/util/List<TT;>;"
        );
        let bad = EncodedAnnotation {
            ty: a.annotation.ty,
            elements: vec![(a.annotation.elements[0].0, V::Int(1))],
        };
        assert!(signature(&dex, &bad).is_err());
    }

    #[test]
    fn static_values() {
        let mut b = DexBuilder::default();
        let s = V::String(b.s("hi"));
        let long = V::String(b.s(&"x".repeat(0x10000)));
        let dex = b.0;
        let cv = |v: &V, d: &str| static_value(&dex, v, d);
        let c = |c| Ok(StaticValue::Constant(c));
        assert_eq!(cv(&V::Boolean(true), "Z"), c(Constant::Int(1)));
        assert_eq!(cv(&V::Char(0xffff), "C"), c(Constant::Int(0xffff)));
        assert_eq!(cv(&V::Byte(-1), "B"), c(Constant::Int(-1)));
        assert_eq!(cv(&V::Long(-5), "J"), c(Constant::Long(-5)));
        assert_eq!(
            cv(&s, "Ljava/lang/String;"),
            c(Constant::String("hi".into()))
        );
        assert_eq!(cv(&V::Null, "Ljava/lang/Object;"), Ok(StaticValue::Default));
        assert!(cv(&V::Int(1), "J").is_err());
        assert!(cv(&V::Type(0), "I").is_err());
        for (v, d) in [
            (&s, "Ljava/lang/Object;"),
            (&long, "Ljava/lang/String;"),
            (&V::Type(0), "Ljava/lang/Class;"),
            (&V::Enum(0), "LE;"),
            (&V::Array(vec![V::Int(1)]), "[I"),
        ] {
            assert_eq!(cv(v, d), Ok(StaticValue::Runtime), "{d}");
        }
    }

    #[test]
    fn inner_class_rules() {
        let mut b = DexBuilder::default();
        let run = b.method("LOuter;", "run", &["I"], "V");
        let outer = b.t("LOuter;");
        let cases = [
            // (InnerClass name, enclosing) -> (InnerClasses outer, EnclosingMethod)
            (Some("Member"), Enclosing::Class(outer), Some("Outer"), None),
            (None, Enclosing::Class(outer), None, Some(("Outer", None))),
            (
                None,
                Enclosing::Method(run),
                None,
                Some(("Outer", Some(("run", "(I)V")))),
            ),
            (
                Some("Local"),
                Enclosing::Method(run),
                None,
                Some(("Outer", Some(("run", "(I)V")))),
            ),
        ];
        for name in ["Member", "Local"] {
            b.s(name);
        }
        let dex = b.0;
        for (name, enclosing, want_outer, want_em) in cases {
            let name_idx =
                name.map(|n| dex.strings.iter().position(|s| s == n.as_bytes()).unwrap());
            let n = Nesting {
                name: name_idx.map(|i| i as u32),
                access: 8,
                enclosing,
            };
            let e = inner_class_entry(&dex, "Outer$X".into(), &n).unwrap();
            assert_eq!(e.outer.as_deref(), want_outer, "{name:?} {enclosing:?}");
            assert_eq!(e.name.as_deref(), name);
            assert_eq!(e.access, 8);
            let em = enclosing_method(&dex, &n).unwrap();
            let em = em.as_ref().map(|em| {
                (
                    em.class.as_str(),
                    em.method.as_ref().map(|(n, d)| (n.as_str(), d.as_str())),
                )
            });
            assert_eq!(em, want_em, "{name:?} {enclosing:?}");
        }
    }

    #[test]
    fn member_names_from_binary_names() {
        assert_eq!(member_simple_name("a/Outer", "a/Outer$In$ner"), "In$ner");
        assert_eq!(member_simple_name("a/Outer", "b/Elsewhere$Name"), "Name");
        assert_eq!(member_simple_name("a/Outer", "b/Plain"), "Plain");
    }

    /// Outer lists its members and anonymous classes; each nested class lists itself.
    #[test]
    fn inner_classes_on_both_sides() {
        let mut b = DexBuilder::default();
        let outer_ty = b.t("La/Outer;");
        let run = b.method("La/Outer;", "run", &[], "V");
        let members = V::Array(vec![
            V::Type(b.t("La/Outer$In;")),
            V::Type(b.t("La/Outer$Far;")),
        ]);
        let outer_annos = vec![b.anno(
            VISIBILITY_SYSTEM,
            "Ldalvik/annotation/MemberClasses;",
            vec![("value", members)],
        )];
        let outer = b.class("La/Outer;", 1, outer_annos);
        let mut in_annos = vec![b.inner_class(Some("In"), access::PRIVATE | access::STATIC)];
        in_annos.push(b.anno(
            VISIBILITY_SYSTEM,
            "Ldalvik/annotation/EnclosingClass;",
            vec![("value", V::Type(outer_ty))],
        ));
        let member = b.class("La/Outer$In;", 0, in_annos);
        let mut anon_annos = vec![b.inner_class(None, 0)];
        anon_annos.push(b.anno(
            VISIBILITY_SYSTEM,
            "Ldalvik/annotation/EnclosingMethod;",
            vec![("value", V::Method(run))],
        ));
        let anon = b.class("La/Outer$1;", 0, anon_annos);
        b.0.classes = vec![anon, outer, member];
        let dex = b.0;
        let app =
            crate::translate::App::new(std::slice::from_ref(&dex), &crate::translate::NoClassInfo);
        let t = Translator::new(&app, 0);

        let cf = class_file(&t, &dex.classes[1]).unwrap();
        let entries: Vec<_> = cf
            .inner_classes
            .iter()
            .map(|e| {
                (
                    e.inner.as_str(),
                    e.outer.as_deref(),
                    e.name.as_deref(),
                    e.access,
                )
            })
            .collect();
        assert_eq!(
            entries,
            [
                ("a/Outer$1", None, None, 0),
                (
                    "a/Outer$In",
                    Some("a/Outer"),
                    Some("In"),
                    access::PRIVATE | access::STATIC
                ),
                // Not defined in this dex: name from the binary name, no flags.
                ("a/Outer$Far", Some("a/Outer"), Some("Far"), 0),
            ]
        );
        assert_eq!(cf.enclosing_method, None);

        let cf = class_file(&t, &dex.classes[2]).unwrap();
        assert_eq!(
            cf.inner_classes,
            [InnerClass {
                inner: "a/Outer$In".into(),
                outer: Some("a/Outer".into()),
                name: Some("In".into()),
                access: access::PRIVATE | access::STATIC,
            }]
        );
        assert_eq!(cf.enclosing_method, None);

        let cf = class_file(&t, &dex.classes[0]).unwrap();
        assert_eq!(cf.inner_classes.len(), 1);
        assert_eq!(cf.inner_classes[0].outer, None);
        assert_eq!(
            cf.enclosing_method,
            Some(JEnclosingMethod {
                class: "a/Outer".into(),
                method: Some(("run".into(), "()V".into()))
            })
        );
    }

    #[test]
    fn method_attributes_from_annotations() {
        let mut b = DexBuilder::default();
        let text = b.method("LInfo;", "text", &[], "Ljava/lang/String;");
        let number = b.method("LInfo;", "number", &[], "I");
        let dflt = V::String(b.s("dflt"));
        let defaults = b
            .anno(VISIBILITY_RUNTIME, "LInfo;", vec![("text", dflt)])
            .annotation;
        let class_annos = vec![b.anno(
            VISIBILITY_SYSTEM,
            "Ldalvik/annotation/AnnotationDefault;",
            vec![("value", V::Annotation(defaults))],
        )];
        let info = b.class(
            "LInfo;",
            (access::PUBLIC | access::INTERFACE | access::ABSTRACT | access::ANNOTATION) as u32,
            class_annos,
        );
        let throws = V::Array(vec![V::Type(b.t("Ljava/io/IOException;"))]);
        let sig = V::Array(vec![V::String(b.s("()TT;"))]);
        let annotations = vec![
            b.anno(
                VISIBILITY_SYSTEM,
                "Ldalvik/annotation/Throws;",
                vec![("value", throws)],
            ),
            b.anno(
                VISIBILITY_SYSTEM,
                "Ldalvik/annotation/Signature;",
                vec![("value", sig)],
            ),
            b.anno(
                VISIBILITY_SYSTEM,
                "Ldalvik/annotation/MethodParameters;",
                vec![],
            ),
            b.anno(VISIBILITY_RUNTIME, "LVisible;", vec![]),
            b.anno(VISIBILITY_BUILD, "LInvisible;", vec![]),
            b.anno(VISIBILITY_BUILD, CRITICAL_NATIVE, vec![]),
        ];
        let params = vec![
            vec![b.anno(VISIBILITY_BUILD, "LInvisible;", vec![])],
            vec![b.anno(VISIBILITY_RUNTIME, "LVisible;", vec![])],
        ];
        let dex = b.0;
        let app =
            crate::translate::App::new(std::slice::from_ref(&dex), &crate::translate::NoClassInfo);
        let t = Translator::new(&app, 0);

        let m = Method {
            method: text,
            access: crate::dex::access::PUBLIC | crate::dex::access::ABSTRACT,
            annotations,
            param_annotations: params,
            ..Method::default()
        };
        let jm = method(&t, &info, &m).unwrap();
        assert_eq!(
            jm.annotation_default,
            Some(ElementValue::String("dflt".into()))
        );
        assert_eq!(jm.exceptions, ["java/io/IOException"]);
        assert_eq!(jm.signature.as_deref(), Some("()TT;"));
        assert_eq!(jm.visible_annotations[0].type_desc, "LVisible;");
        assert_eq!(jm.invisible_annotations[0].type_desc, "LInvisible;");
        // @CriticalNative stays as it was, plus the run-time mark.
        assert_eq!(jm.invisible_annotations[1].type_desc, CRITICAL_NATIVE);
        assert_eq!(jm.visible_annotations[1].type_desc, CRITICAL_NATIVE_MARK);
        assert_eq!(jm.visible_parameter_annotations.len(), 2);
        assert!(jm.visible_parameter_annotations[0].is_empty());
        assert_eq!(
            jm.visible_parameter_annotations[1][0].type_desc,
            "LVisible;"
        );

        let m = Method {
            method: number,
            access: crate::dex::access::PUBLIC | crate::dex::access::ABSTRACT,
            ..Method::default()
        };
        let jm = method(&t, &info, &m).unwrap();
        assert_eq!(jm.annotation_default, None);
        assert!(jm.visible_parameter_annotations.is_empty());
    }

    /// `ACC_DECLARED_SYNCHRONIZED` becomes the JVM's lock-on-entry flag for instance methods
    /// only: a static method's would lock the class, which the dex code may not.
    #[test]
    fn declared_synchronized_locks_on_entry_only_for_instance_methods() {
        use crate::dex::access as dex_access;
        let mut b = DexBuilder::default();
        let run = b.method("LLocks;", "run", &[], "V");
        let class = b.class("LLocks;", dex_access::PUBLIC, vec![]);
        let dex = b.0;
        let app =
            crate::translate::App::new(std::slice::from_ref(&dex), &crate::translate::NoClassInfo);
        let t = Translator::new(&app, 0);
        let flags = |extra: u32| {
            let m = Method {
                method: run,
                access: dex_access::PUBLIC | dex_access::DECLARED_SYNCHRONIZED | extra,
                ..Method::default()
            };
            method(&t, &class, &m).unwrap().access
        };
        assert_eq!(flags(0), access::PUBLIC | access::SYNCHRONIZED);
        assert_eq!(flags(dex_access::STATIC), access::PUBLIC | access::STATIC);
    }
}
