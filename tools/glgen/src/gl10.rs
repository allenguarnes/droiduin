//! Generates `javax.microedition.khronos.egl.GLImpl`, the GL object of EGL10 contexts: one
//! class implementing AOSP's `GL10`, `GL10Ext`, `GL11`, `GL11Ext` and `GL11ExtensionPack`
//! whose methods call the `android.opengl.GLES10/10Ext/11/11Ext` statics directly.
//!
//! Each interface method forwards to the static with the same name and parameter types (and
//! return type) in `GLES11`, `GLES10`, `GLES11Ext` or `GLES10Ext`, else the same name plus
//! `OES` there (`GL11ExtensionPack` names the OES framebuffer functions without the suffix).
//! Methods with no such static throw `droiduin.NotImplemented`; they are listed on stderr.
//!
//! Usage: `glgen gl10 <aosp opengles interface dir> <aosp opengl java dir> <out.java>`.

use std::{fmt::Write as _, fs, path::Path, process::ExitCode};

const INTERFACES: &[&str] = &["GL10", "GL10Ext", "GL11", "GL11Ext", "GL11ExtensionPack"];
/// Where interface methods look for their static, in order.
const STATICS: &[&str] = &["GLES11", "GLES10", "GLES11Ext", "GLES10Ext"];

/// A method declaration: modifiers, return type, name, parameter (type, name) pairs.
struct Decl {
    modifiers: Vec<String>,
    ret: String,
    name: String,
    params: Vec<(String, String)>,
}

impl Decl {
    /// Return and parameter types with `java.nio.` dropped, for matching.
    fn types(&self) -> Vec<&str> {
        std::iter::once(&self.ret)
            .chain(self.params.iter().map(|(t, _)| t))
            .map(|t| t.trim_start_matches("java.nio."))
            .collect()
    }
}

pub fn main(args: &[String]) -> ExitCode {
    let [interfaces, statics, out] = args else {
        eprintln!("usage: glgen gl10 <opengles interface dir> <opengl java dir> <out.java>");
        return ExitCode::FAILURE;
    };
    let read = |dir: &str, class: &str| {
        let path = Path::new(dir).join(format!("{class}.java"));
        fs::read_to_string(&path).map_err(|e| eprintln!("glgen: {}: {e}", path.display()))
    };
    let mut methods = Vec::new();
    for class in INTERFACES {
        let Ok(src) = read(interfaces, class) else {
            return ExitCode::FAILURE;
        };
        methods.extend(decls(&src));
    }
    let mut targets = Vec::new();
    for class in STATICS {
        let Ok(src) = read(statics, class) else {
            return ExitCode::FAILURE;
        };
        let public_static = decls(&src).into_iter().filter(|d| {
            d.modifiers.iter().any(|m| m == "public") && d.modifiers.iter().any(|m| m == "static")
        });
        targets.extend(public_static.map(|d| (*class, d)));
    }
    if let Err(e) = fs::write(out, generate(&methods, &targets)) {
        eprintln!("glgen: {out}: {e}");
        return ExitCode::FAILURE;
    }
    ExitCode::SUCCESS
}

/// `src` without `//` and `/* */` comments.
fn strip_comments(src: &str) -> String {
    let mut out = String::with_capacity(src.len());
    let mut rest = src;
    while let Some(at) = rest.find('/') {
        out.push_str(&rest[..at]);
        rest = &rest[at..];
        if let Some(r) = rest.strip_prefix("//") {
            rest = r.find('\n').map_or("", |n| &r[n..]);
        } else if let Some(r) = rest.strip_prefix("/*") {
            rest = r.find("*/").map_or("", |n| &r[n + 2..]);
        } else {
            out.push('/');
            rest = &rest[1..];
        }
    }
    out.push_str(rest);
    out
}

/// The `gl*` method declarations of a Java source: a head of modifiers, a type and a name
/// before `(`, the parameters, then `;` or a body. Calls inside bodies have no type before
/// them, or a keyword (`return`), and are skipped.
fn decls(src: &str) -> Vec<Decl> {
    let src = strip_comments(src);
    let mut out = Vec::new();
    let mut from = 0;
    while let Some(open) = src[from..].find('(').map(|i| from + i) {
        from = open + 1;
        let start = src[..open].rfind([';', '{', '}', '(']).map_or(0, |i| i + 1);
        let head: Vec<&str> = src[start..open].split_whitespace().collect();
        let Some(close) = src[open..].find(')').map(|i| open + i) else {
            break;
        };
        let after = src[close + 1..].trim_start();
        let (Some(&name), true) = (head.last(), head.len() >= 2) else {
            continue;
        };
        let modifiers = &head[..head.len() - 2];
        let allowed = ["public", "static", "native", "private", "final", "abstract"];
        let ret = head[head.len() - 2];
        if !name.starts_with("gl")
            || matches!(ret, "return" | "new" | "throw")
            || !(after.starts_with(';') || after.starts_with('{'))
            || modifiers.iter().any(|m| !allowed.contains(m))
        {
            continue;
        }
        let params = src[open + 1..close]
            .split(',')
            .map(str::trim)
            .filter(|p| !p.is_empty())
            .filter_map(|p| {
                let (ty, name) = p.rsplit_once(char::is_whitespace)?;
                Some((ty.trim().to_string(), name.to_string()))
            })
            .collect();
        out.push(Decl {
            modifiers: modifiers.iter().map(|m| m.to_string()).collect(),
            ret: ret.to_string(),
            name: name.to_string(),
            params,
        });
    }
    out
}

fn generate(methods: &[Decl], targets: &[(&str, Decl)]) -> String {
    let mut s = String::new();
    s.push_str(
        "// Generated by tools/glgen (regen.sh) from AOSP's javax.microedition.khronos.opengles\n\
         // interfaces @ android-15.0.0_r36. Do not edit.\n\
         package javax.microedition.khronos.egl;\n\n\
         import javax.microedition.khronos.opengles.GL10;\n\
         import javax.microedition.khronos.opengles.GL10Ext;\n\
         import javax.microedition.khronos.opengles.GL11;\n\
         import javax.microedition.khronos.opengles.GL11Ext;\n\
         import javax.microedition.khronos.opengles.GL11ExtensionPack;\n\n\
         /**\n \
         * The GL object of EGL10 contexts ({@link EGLContext#getGL}): each GLES 1.x interface\n \
         * method calls the matching {@code android.opengl.GLES10/10Ext/11/11Ext} static, which\n \
         * runs on the calling thread's current context. Methods with no static binding throw\n \
         * {@code droiduin.NotImplemented}.\n \
         */\n\
         final class GLImpl implements GL10, GL10Ext, GL11, GL11Ext, GL11ExtensionPack {\n",
    );
    let mut seen: Vec<(&str, Vec<&str>)> = Vec::new();
    for m in methods {
        let types = m.types();
        if seen.iter().any(|(n, t)| *n == m.name && *t == types) {
            continue;
        }
        seen.push((&m.name, types.clone()));
        let params: Vec<String> = m.params.iter().map(|(t, n)| format!("{t} {n}")).collect();
        let args: Vec<&str> = m.params.iter().map(|(_, n)| n.as_str()).collect();
        let _ = writeln!(
            s,
            "\n    @Override\n    public {} {}({}) {{",
            m.ret,
            m.name,
            params.join(", ")
        );
        let oes = format!("{}OES", m.name);
        let target = [m.name.as_str(), oes.as_str()]
            .into_iter()
            .find_map(|name| {
                targets
                    .iter()
                    .find(|(_, d)| d.name == name && d.types() == types)
                    .map(|(class, d)| (*class, &d.name))
            });
        let body = match target {
            Some((class, name)) => {
                let ret = if m.ret == "void" { "" } else { "return " };
                format!("{ret}android.opengl.{class}.{name}({});", args.join(", "))
            }
            None => {
                eprintln!(
                    "glgen: GLImpl: no static for {}({})",
                    m.name,
                    params.join(", ")
                );
                format!(
                    "throw new droiduin.NotImplemented(\"GLES 1.x: {}\");",
                    m.name
                )
            }
        };
        let _ = writeln!(s, "        {body}\n    }}");
    }
    s.push_str("}\n");
    s
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn decls_skip_calls_and_comments() {
        let src = "/** glNo(int x); */ public static void glA(int a, java.nio.Buffer b) {\n\
                   glABounds(a, b, 1); return glX(a);\n}\n\
                   private static native void glABounds(int a, java.nio.Buffer b, int n);\n\
                   int glQuery(int[] m, int o);";
        let d = decls(src);
        let names: Vec<&str> = d.iter().map(|d| d.name.as_str()).collect();
        assert_eq!(names, ["glA", "glABounds", "glQuery"]);
        assert_eq!(d[0].types(), ["void", "int", "Buffer"]);
        assert_eq!(d[2].modifiers, Vec::<String>::new());
    }
}
