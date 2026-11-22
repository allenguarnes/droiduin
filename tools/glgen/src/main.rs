//! Generates the Rust JNI side of `android.opengl.GLES10/10Ext/11/11Ext/20/30/31/32/31Ext` from
//! AOSP's own
//! GLES Java classes, whose `native` methods each follow a `// C function <prototype>` comment
//! (AOSP `frameworks/native/opengl/tools/glgen` writes them), plus `checks.spec` for argument
//! size checks. The Java classes ship as AOSP has them; this writes one Rust file with an
//! `extern "system"` stub per Java native overload and a `NativeMethod` table per class.
//!
//! Mapping (as AOSP's generator does it):
//! - scalars convert to the C type (`int` to `GLsizeiptr` sign-extends; an `int offset` where
//!   the C function takes a pointer becomes that pointer, for buffer-object offsets);
//! - a pointer is either `T[] x, int offset` (the array, pinned with
//!   `GetPrimitiveArrayCritical`) or a `java.nio` buffer (direct: its address plus position;
//!   heap: its backing array); `const char *` is a `String`;
//! - `checks.spec` `check` / `check_AIOOBE` rules check the remaining size before the call,
//!   `nullAllowed` lets null through; `glGet*` outputs without a rule go through a scratch
//!   buffer so a driver writing more than the app's array holds can't overrun it.
//!
//! Overloads that return `String` or a `Buffer`, take `String[]`, or don't follow the mapping
//! are left out and listed on stderr: `natives/gl/manual.rs` implements the ones apps use.
//!
//! Usage: `glgen <aosp opengl java dir> <checks.spec> <out.rs>` (see `regen.sh`); `glgen gl10
//! ...` generates the EGL10 GL object instead ([`gl10`]).

mod gl10;

use std::{collections::HashMap, fmt::Write as _, fs, path::Path, process::ExitCode};

const CLASSES: &[&str] = &[
    "GLES10",
    "GLES10Ext",
    "GLES11",
    "GLES11Ext",
    "GLES20",
    "GLES30",
    "GLES31",
    "GLES32",
    "GLES31Ext",
];

/// One parameter of a C prototype.
#[derive(Debug, Clone)]
struct CParam {
    base: String,
    pointer: bool,
    constant: bool,
    name: String,
}

#[derive(Debug, Clone)]
struct CProto {
    ret: String,
    name: String,
    params: Vec<CParam>,
}

#[derive(Debug, Clone)]
struct JParam {
    ty: String,
    name: String,
}

#[derive(Debug)]
struct JNative {
    ret: String,
    name: String,
    params: Vec<JParam>,
    proto: CProto,
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if args.first().is_some_and(|a| a == "gl10") {
        return gl10::main(&args[1..]);
    }
    let [dir, checks, out] = args.as_slice() else {
        eprintln!("usage: glgen <aosp opengl java dir> <checks.spec> <out.rs>");
        return ExitCode::FAILURE;
    };
    let rules = match fs::read_to_string(checks) {
        Ok(s) => parse_checks(&s),
        Err(e) => {
            eprintln!("glgen: {checks}: {e}");
            return ExitCode::FAILURE;
        }
    };
    let mut classes = Vec::new();
    for class in CLASSES {
        let path = Path::new(dir).join(format!("{class}.java"));
        match fs::read_to_string(&path) {
            Ok(src) => classes.push((*class, parse_java(&src))),
            Err(e) => {
                eprintln!("glgen: {}: {e}", path.display());
                return ExitCode::FAILURE;
            }
        }
    }
    let code = generate(&classes, &rules);
    if let Err(e) = fs::write(out, code) {
        eprintln!("glgen: {out}: {e}");
        return ExitCode::FAILURE;
    }
    ExitCode::SUCCESS
}

// ---- parsing ----

fn parse_proto(s: &str) -> Option<CProto> {
    let open = s.find('(')?;
    let close = s.rfind(')')?;
    let head = s[..open].trim();
    let name_at = head.rfind([' ', '*'])? + 1;
    let name = head[name_at..].to_string();
    let ret = head[..name_at].trim().to_string();
    let params = s[open + 1..close]
        .split(',')
        .map(str::trim)
        .filter(|p| !p.is_empty() && *p != "void")
        .map(|p| {
            let constant = p.starts_with("const ");
            let pointer = p.contains('*');
            let p = p.trim_start_matches("const ").replace('*', " * ");
            let words: Vec<&str> = p.split_whitespace().filter(|w| *w != "*").collect();
            CParam {
                base: words[..words.len() - 1].join(" "),
                pointer,
                constant,
                name: words[words.len() - 1].to_string(),
            }
        })
        .collect();
    Some(CProto { ret, name, params })
}

fn parse_java(src: &str) -> Vec<JNative> {
    let mut out = Vec::new();
    let mut proto = None;
    let mut lines = src.lines();
    while let Some(line) = lines.next() {
        let t = line.trim();
        if let Some(p) = t.strip_prefix("// C function ") {
            proto = parse_proto(p);
            continue;
        }
        if !t.contains("static native") {
            continue;
        }
        let mut decl = t.to_string();
        while !decl.contains(')') {
            match lines.next() {
                Some(l) => decl.push_str(l.trim()),
                None => break,
            }
        }
        let Some(open) = decl.find('(') else { continue };
        let head: Vec<&str> = decl[..open].split_whitespace().collect();
        let (Some(name), Some(ret)) = (head.last(), head.get(head.len().wrapping_sub(2))) else {
            continue;
        };
        if name.starts_with('_') {
            continue;
        }
        let close = decl.rfind(')').unwrap_or(decl.len());
        let params = decl[open + 1..close]
            .split(',')
            .map(str::trim)
            .filter(|p| !p.is_empty())
            .map(|p| {
                let mut w = p.split_whitespace();
                JParam {
                    ty: w.next().unwrap_or_default().to_string(),
                    name: ident(w.next().unwrap_or_default()),
                }
            })
            .collect();
        let Some(proto) = proto.take() else {
            eprintln!("glgen: not generated: {name} (no C prototype comment)");
            continue;
        };
        {
            out.push(JNative {
                ret: ret.to_string(),
                name: name.to_string(),
                params,
                proto,
            });
        }
    }
    out
}

/// `name` as a Rust identifier (Java parameter names such as `type` are Rust keywords, and
/// GLES 1.x `glTexEnv*` names one `env`, which the stubs use for the JNIEnv).
fn ident(name: &str) -> String {
    const KEYWORDS: &[&str] = &[
        "as", "box", "break", "const", "continue", "crate", "dyn", "else", "enum", "extern",
        "false", "fn", "for", "gen", "if", "impl", "in", "let", "loop", "match", "mod", "move",
        "mut", "pub", "ref", "return", "self", "static", "struct", "super", "trait", "true", "try",
        "type", "unsafe", "use", "where", "while", "yield",
    ];
    if KEYWORDS.contains(&name) || matches!(name, "env" | "f" | "r") {
        format!("{name}_")
    } else {
        name.to_string()
    }
}

/// `checks.spec` rules: function (or family prefix) → words.
fn parse_checks(src: &str) -> Vec<(String, Vec<String>)> {
    src.lines()
        .map(str::trim)
        .filter(|l| !l.is_empty() && !l.starts_with('#') && !l.starts_with("//"))
        .map(|l| {
            let mut w = l.split_whitespace().map(str::to_string);
            (w.next().unwrap_or_default(), w.collect())
        })
        .collect()
}

/// The rule words of `name`: an exact entry, or a family entry (`glUniform4` covers
/// `glUniform4fv`) whose suffix is a type/vector one.
fn rules_for<'a>(rules: &'a [(String, Vec<String>)], name: &str) -> &'a [String] {
    let suffix_ok = |s: &str| {
        let s = s.strip_suffix('v').unwrap_or(s);
        matches!(s, "" | "f" | "i" | "x" | "ui" | "i64" | "Iiv" | "Iuiv")
    };
    rules
        .iter()
        .find(|(f, _)| f == name)
        .or_else(|| {
            rules
                .iter()
                .find(|(f, _)| name.strip_prefix(f.as_str()).is_some_and(suffix_ok))
        })
        .map_or(&[], |(_, w)| w.as_slice())
}

/// For one pointer parameter: whether null passes, and the needed element count expression.
#[derive(Default)]
struct Check {
    null_ok: bool,
    needed: Option<String>,
    aioobe: bool,
}

fn check_of(words: &[String], param: &str) -> Check {
    let mut c = Check::default();
    let mut i = 0;
    while i < words.len() {
        match words[i].as_str() {
            "nullAllowed" if words.get(i + 1).is_some_and(|p| p == param) => {
                c.null_ok = true;
                i += 2;
            }
            "nullAllowed" => i += 2,
            w @ ("check" | "check_AIOOBE") => {
                if words.get(i + 1).is_some_and(|p| p == param) {
                    c.needed = words.get(i + 2).cloned();
                    c.aioobe = w == "check_AIOOBE";
                }
                i += 3;
            }
            "ifcheck" => i += 5,
            "return" => i += 2,
            _ => i += 1,
        }
    }
    c
}

// ---- types ----

/// Rust FFI type of a scalar C type.
fn c_scalar(base: &str) -> Option<&'static str> {
    Some(match base {
        "GLenum" | "GLbitfield" | "GLuint" => "u32",
        "GLint" | "GLsizei" | "GLfixed" | "GLclampx" => "i32",
        "GLfloat" | "GLclampf" => "f32",
        "GLboolean" | "GLubyte" => "u8",
        "GLbyte" => "i8",
        "GLshort" => "i16",
        "GLushort" => "u16",
        "GLint64" => "i64",
        "GLuint64" => "u64",
        "GLintptr" | "GLsizeiptr" => "isize",
        "GLsync" | "GLeglImageOES" => "*mut c_void",
        _ => return None,
    })
}

/// Size in bytes of what a C pointer points to.
fn c_elem_size(base: &str) -> u32 {
    match base {
        "GLvoid" | "void" | "char" | "GLchar" | "GLboolean" | "GLubyte" | "GLbyte" => 1,
        "GLshort" | "GLushort" => 2,
        "GLint64" | "GLuint64" | "GLintptr" | "GLsizeiptr" => 8,
        _ => 4,
    }
}

/// JNI Rust type and signature letter of a Java type.
fn java_jni(ty: &str) -> Option<(&'static str, String)> {
    Some(match ty {
        "void" => ("()", "V".into()),
        "int" => ("jint", "I".into()),
        "float" => ("jfloat", "F".into()),
        "boolean" => ("jboolean", "Z".into()),
        "long" => ("jlong", "J".into()),
        "byte" => ("jbyte", "B".into()),
        "short" => ("jshort", "S".into()),
        "char" => ("jchar", "C".into()),
        "String" => ("jobject", "Ljava/lang/String;".into()),
        t if t.ends_with("[]") => {
            let (_, e) = java_jni(&t[..t.len() - 2])?;
            ("jobject", format!("[{e}"))
        }
        t if t.starts_with("java.nio.") => ("jobject", format!("L{};", t.replace('.', "/"))),
        _ => return None,
    })
}

fn java_array_elem_size(ty: &str) -> Option<u32> {
    Some(match ty {
        "boolean[]" | "byte[]" => 1,
        "short[]" | "char[]" => 2,
        "int[]" | "float[]" => 4,
        "long[]" | "double[]" => 8,
        _ => return None,
    })
}

// ---- generation ----

enum Arg {
    Scalar {
        name: String,
        ffi: &'static str,
    },
    Array {
        name: String,
        offset: String,
        elem: u32,
        c: CParam,
    },
    Buffer {
        name: String,
        c: CParam,
    },
    Str {
        name: String,
    },
}

/// FFI types of `name`'s parameters, from all of its prototypes: a position that is a pointer
/// in any of them is a pointer (the others are AOSP's `int offset` variants).
fn ffi_types(all: &[&CProto]) -> HashMap<usize, Vec<Option<&'static str>>> {
    let mut by_arity: HashMap<usize, Vec<Option<&'static str>>> = HashMap::new();
    for p in all {
        let types = by_arity
            .entry(p.params.len())
            .or_insert_with(|| vec![None; p.params.len()]);
        for (i, c) in p.params.iter().enumerate() {
            if c.pointer {
                types[i] = Some("*mut c_void");
            } else if types[i].is_none() {
                types[i] = c_scalar(&c.base);
            }
        }
    }
    by_arity
}

fn plan(n: &JNative, ffi: &[Option<&'static str>]) -> Result<Vec<Arg>, String> {
    let mut args = Vec::new();
    let mut j = 0;
    for (i, c) in n.proto.params.iter().enumerate() {
        let Some(jp) = n.params.get(j) else {
            return Err("fewer Java parameters".into());
        };
        let ffi_ty = ffi[i].ok_or_else(|| format!("C type {}", c.base))?;
        if !c.pointer {
            java_jni(&jp.ty)
                .filter(|(t, _)| *t != "jobject")
                .ok_or_else(|| format!("Java {} for scalar {}", jp.ty, c.base))?;
            args.push(Arg::Scalar {
                name: jp.name.clone(),
                ffi: ffi_ty,
            });
            j += 1;
        } else if matches!(jp.ty.as_str(), "int" | "long") {
            // A buffer-object offset (or address) where C takes a pointer.
            args.push(Arg::Scalar {
                name: jp.name.clone(),
                ffi: "*mut c_void",
            });
            j += 1;
        } else if let Some(elem) = java_array_elem_size(&jp.ty) {
            let off = n.params.get(j + 1).filter(|p| p.ty == "int");
            let off = off.ok_or("array without offset")?;
            args.push(Arg::Array {
                name: jp.name.clone(),
                offset: off.name.clone(),
                elem,
                c: c.clone(),
            });
            j += 2;
        } else if jp.ty.starts_with("java.nio.") {
            args.push(Arg::Buffer {
                name: jp.name.clone(),
                c: c.clone(),
            });
            j += 1;
        } else if jp.ty == "String" && c.constant && matches!(c.base.as_str(), "char" | "GLchar") {
            args.push(Arg::Str {
                name: jp.name.clone(),
            });
            j += 1;
        } else {
            return Err(format!("Java {} for pointer {}", jp.ty, c.base));
        }
    }
    // `glVertexAttribPointerBounds` and kin pass the buffer's remaining() too; the buffer
    // itself already says it.
    let bounds =
        n.name.ends_with("Bounds") && j + 1 == n.params.len() && n.params[j].name == "remaining";
    if j != n.params.len() && !bounds {
        return Err("more Java parameters".into());
    }
    Ok(args)
}

/// Rust expression for a `checks.spec` count over Java parameter values; `java` maps C
/// parameter names to the Java ones.
fn count_expr(e: &str, java: &HashMap<&str, &str>) -> String {
    let term = |t: &str| {
        if t.chars().all(|c| c.is_ascii_digit()) {
            t.to_string()
        } else {
            format!("({} as i64)", java.get(t).copied().unwrap_or(t))
        }
    };
    if let Some((a, b)) = e.split_once('*') {
        format!("{} * {}", term(a), term(b))
    } else if let Some((a, b)) = e.split_once('-') {
        format!("{} - {}", term(a), term(b))
    } else {
        term(e)
    }
}

fn generate(classes: &[(&str, Vec<JNative>)], rules: &[(String, Vec<String>)]) -> String {
    let mut all: HashMap<&str, Vec<&CProto>> = HashMap::new();
    for (_, natives) in classes {
        for n in natives {
            all.entry(&n.proto.name).or_default().push(&n.proto);
        }
    }
    let mut out = String::new();
    out.push_str(
        "// Generated by tools/glgen from AOSP android-15.0.0_r36 android.opengl GLES classes \
         (Apache-2.0). Do not edit.\n\
         //! GLES JNI stubs, one per Java native overload, generated by `tools/glgen`.\n\n\
         #![allow(\n             non_snake_case,\n             clippy::too_many_arguments,\n             clippy::unnecessary_cast,\n             clippy::identity_op,\n             clippy::double_parens\n         )]\n\n\
         use std::ffi::c_void;\n\n\
         use jni::{NativeMethod, sys::{jboolean, jbyte, jclass, jfloat, jint, jlong, jobject, jshort}};\n\n\
         use super::{Proc, args::{self, Env}};\n\n",
    );
    let mut skipped = Vec::new();
    for (class, natives) in classes {
        let mut table = String::new();
        for (k, n) in natives.iter().enumerate() {
            let types = ffi_types(&all[n.proto.name.as_str()]);
            let ffi = &types[&n.proto.params.len()];
            let ret = match (n.ret.as_str(), n.proto.ret.as_str()) {
                ("void", _) => None,
                (j @ ("int" | "boolean" | "float" | "long"), c) => c_scalar(c).map(|c| (j, c)),
                _ => {
                    skipped.push(format!("{class}.{} (returns {})", n.name, n.ret));
                    continue;
                }
            };
            if n.ret != "void" && ret.is_none() {
                skipped.push(format!("{class}.{} (C return {})", n.name, n.proto.ret));
                continue;
            }
            let args = match plan(n, ffi) {
                Ok(a) => a,
                Err(e) => {
                    skipped.push(format!("{class}.{}: {e}", n.name));
                    continue;
                }
            };
            let fname = format!("{}_{}_{k}", class.to_lowercase(), n.name);
            let sig: String = n
                .params
                .iter()
                .map(|p| java_jni(&p.ty).unwrap().1)
                .collect();
            let jret = java_jni(&n.ret).unwrap();
            let _ = writeln!(
                table,
                "        m(\"{}\", \"({sig}){}\", {fname} as *mut c_void),",
                n.name, jret.1
            );
            emit_fn(&mut out, &fname, n, ffi, &args, ret, rules);
        }
        let _ = write!(
            out,
            "/// `android.opengl.{class}` natives.\n\
             pub(super) fn {}() -> Vec<NativeMethod> {{\n    \
             let m = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {{ name: name.into(), sig: sig.into(), fn_ptr }};\n    \
             vec![\n{table}    ]\n}}\n\n",
            class.to_lowercase()
        );
    }
    for s in &skipped {
        eprintln!("glgen: not generated: {s}");
    }
    out
}

fn emit_fn(
    out: &mut String,
    fname: &str,
    n: &JNative,
    ffi: &[Option<&'static str>],
    args: &[Arg],
    ret: Option<(&str, &'static str)>,
    rules: &[(String, Vec<String>)],
) {
    let words = rules_for(rules, &n.proto.name);
    let params: String = n
        .params
        .iter()
        .map(|p| {
            // The `*Bounds` overloads' remaining() is not needed (see `plan`).
            let unused = n.name.ends_with("Bounds") && p.name == "remaining";
            let name = if unused {
                "_remaining"
            } else {
                p.name.as_str()
            };
            format!(", {name}: {}", java_jni(&p.ty).unwrap().0)
        })
        .collect();
    let rty = ret.map_or(String::new(), |(j, _)| {
        format!(" -> {}", java_jni(j).unwrap().0)
    });
    let fail = if ret.is_some() {
        " Default::default()"
    } else {
        ""
    };
    let ffi_list = ffi
        .iter()
        .map(|t| t.unwrap())
        .collect::<Vec<_>>()
        .join(", ");
    let fret = ret.map_or(String::new(), |(_, c)| format!(" -> {c}"));
    let _ = writeln!(
        out,
        "extern \"system\" fn {fname}(env: Env, _: jclass{params}){rty} {{"
    );
    let _ = writeln!(
        out,
        "    static F: Proc = Proc::new(c\"{}\");",
        n.proto.name
    );
    let _ = writeln!(
        out,
        "    // SAFETY: `env` is the calling thread's JNIEnv; the resolved symbol has this C \
         signature.\n    let Some(f) = (unsafe {{ F.get::<unsafe extern \"C\" fn({ffi_list}){fret}>(env) }}) else {{ return{fail}; }};"
    );
    let is_get = n.proto.name.starts_with("glGet");
    let java: HashMap<&str, &str> = n
        .proto
        .params
        .iter()
        .zip(args)
        .map(|(c, a)| {
            let j = match a {
                Arg::Scalar { name, .. }
                | Arg::Array { name, .. }
                | Arg::Buffer { name, .. }
                | Arg::Str { name } => name.as_str(),
            };
            (c.name.as_str(), j)
        })
        .collect();
    let bufsize = n
        .proto
        .params
        .iter()
        .find(|c| matches!(c.name.as_str(), "bufsize" | "bufSize" | "maxcount"))
        .map(|c| c.name.clone());
    // Phase 1: everything that calls back into JNI (strings, buffer fields).
    let mut pins = Vec::new();
    for a in args {
        match a {
            Arg::Str { name } => {
                let _ = writeln!(
                    out,
                    "    // SAFETY: as above; `{name}` is a local reference of this call.\n    \
                     let Some(mut {name}) = (unsafe {{ args::Utf::new(env, {name}, \"{name}\") }}) else {{ return{fail}; }};"
                );
            }
            Arg::Array { name, c, .. } | Arg::Buffer { name, c } => {
                let chk = check_of(words, &c.name);
                let null_ok = chk.null_ok;
                // Client-side vertex arrays: the driver reads the pointer at draw time. The
                // GLES 1.x `gl*PointerBounds` overloads are the fixed-function ones.
                let retained = (n.proto.name.starts_with("glVertexAttrib")
                    && n.proto.name.ends_with("Pointer"))
                    || n.name.ends_with("PointerBounds")
                    || n.name.ends_with("PointerOESBounds");
                let mem = match a {
                    Arg::Array { offset, elem, .. } => {
                        format!("args::array(env, {name}, {offset}, {elem}, \"{name}\", {null_ok})")
                    }
                    _ => format!("args::buffer(env, {name}, \"{name}\", {null_ok}, {retained})"),
                };
                let _ = writeln!(
                    out,
                    "    // SAFETY: as above; `{name}` is a local reference of this call.\n    \
                     let Some({name}) = (unsafe {{ {mem} }}) else {{ return{fail}; }};"
                );
                let size = c_elem_size(&c.base);
                let needed = chk
                    .needed
                    .as_deref()
                    .map(|e| count_expr(e, &java))
                    .or_else(|| {
                        // Outputs: at least one element, or the declared buffer size.
                        (!c.constant).then(|| match (&bufsize, c.base.as_str()) {
                            (Some(b), "char" | "GLchar" | "GLuint") => count_expr(b, &java),
                            _ => "1".into(),
                        })
                    });
                if let Some(needed) = needed {
                    let ex = if chk.aioobe {
                        "java/lang/ArrayIndexOutOfBoundsException"
                    } else {
                        "java/lang/IllegalArgumentException"
                    };
                    let _ = writeln!(
                        out,
                        "    // SAFETY: as above.\n    \
                         if !unsafe {{ {name}.check(env, ({needed}) * {size}, c\"{ex}\") }} {{ return{fail}; }}"
                    );
                }
                let scratch = is_get && !c.constant && chk.needed.is_none() && bufsize.is_none();
                pins.push((name.clone(), !c.constant, scratch));
            }
            _ => {}
        }
    }
    // Phase 2: pin arrays (no JNI calls from here to the end of the call).
    for (name, write, scratch) in &pins {
        let how = if *scratch {
            "pin_scratch(env)".to_string()
        } else {
            format!("pin(env, {write})")
        };
        let _ = writeln!(
            out,
            "    // SAFETY: as above.\n    let mut {name} = unsafe {{ {name}.{how} }};"
        );
    }
    let call: Vec<String> = args
        .iter()
        .map(|a| match a {
            Arg::Scalar { name, ffi } => {
                if *ffi == "*mut c_void" {
                    format!("{name} as isize as *mut c_void")
                } else {
                    format!("{name} as {ffi}")
                }
            }
            Arg::Array { name, .. } | Arg::Buffer { name, .. } => format!("{name}.ptr()"),
            Arg::Str { name } => format!("{name}.ptr()"),
        })
        .collect();
    let call = format!("f({})", call.join(", "));
    let _ = writeln!(
        out,
        "    // SAFETY: the arguments are converted as the C prototype `{}` takes them, and every \
         pointer is pinned and size-checked above.",
        n.proto.name
    );
    match ret {
        None => {
            let _ = writeln!(out, "    unsafe {{ {call} }};");
        }
        Some((j, c)) => {
            let conv = match (j, c) {
                ("boolean", _) => "(r != 0) as jboolean".to_string(),
                ("long", "*mut c_void") => "r as isize as jlong".to_string(),
                ("long", _) => "r as jlong".to_string(),
                ("float", _) => "r as jfloat".to_string(),
                _ => "r as jint".to_string(),
            };
            let _ = writeln!(out, "    let r = unsafe {{ {call} }};\n    {conv}");
        }
    }
    let _ = writeln!(out, "}}\n");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn prototypes() {
        let p = parse_proto("const GLubyte * glGetString ( GLenum name )").unwrap();
        assert_eq!(
            (p.ret.as_str(), p.name.as_str()),
            ("const GLubyte *", "glGetString")
        );
        let p = parse_proto(
            "void glVertexAttribPointer ( GLuint indx, GLint size, GLenum type, \
             GLboolean normalized, GLsizei stride, const GLvoid *ptr )",
        )
        .unwrap();
        let last = &p.params[5];
        assert!(last.pointer && last.constant);
        assert_eq!((last.base.as_str(), last.name.as_str()), ("GLvoid", "ptr"));
        assert!(
            parse_proto("GLuint glCreateProgram ( void )")
                .unwrap()
                .params
                .is_empty()
        );
    }

    #[test]
    fn check_families() {
        let rules = parse_checks("glUniform4 check v count*4\nglGenBuffers check buffers n\n");
        assert_eq!(rules_for(&rules, "glUniform4fv"), ["check", "v", "count*4"]);
        assert!(rules_for(&rules, "glUniform4f").len() == 3);
        assert!(rules_for(&rules, "glUniformMatrix4fv").is_empty());
        let c = check_of(rules_for(&rules, "glGenBuffers"), "buffers");
        assert_eq!(c.needed.as_deref(), Some("n"));
        let java = HashMap::from([("count", "n")]);
        assert_eq!(count_expr("count*4", &java), "(n as i64) * 4");
    }
}
