//! Drift check for handwritten classes: a handwritten file in
//! `framework/src` replaces its whole generated stub, so it must declare
//! the API surface itself. `java/DumpMembers.java` lists the compiled
//! classes' public and protected members (format in its class comment);
//! this module compares that list with the API model.
//!
//! Members are compared by erased descriptor, which is what translated apps
//! link against. Reported:
//! - **missing**: an API type or member the class neither declares nor
//!   inherits from a supertype;
//! - **mismatch**: a different kind, superclass, type, visibility or
//!   staticness, a missing interface, or a `final`/`abstract` the API lacks
//!   (apps could no longer override or instantiate);
//! - **extra**: a public or protected type, member or interface the API
//!   does not list. Overrides of a supertype's API method (including
//!   `Object`'s), enum `values()`/`valueOf(String)` and anything annotated
//!   `@droiduin.Internal` are exempt.

use std::collections::{HashMap, HashSet};
use std::path::Path;

use crate::emit::is_handwritten;
use crate::hierarchy::Hierarchy;
use crate::model::{Api, Class, Kind, Method, Mods, TypeParam};

const PUBLIC: u8 = 1;
const PROTECTED: u8 = 1 << 1;
const STATIC: u8 = 1 << 2;
const FINAL: u8 = 1 << 3;
const ABSTRACT: u8 = 1 << 4;
const INTERNAL: u8 = 1 << 5;

/// `java.lang.Object` methods a class may override without the API listing them.
const OBJECT_METHODS: [&str; 5] = [
    "equals(java.lang.Object)",
    "hashCode()",
    "toString()",
    "clone()",
    "finalize()",
];

#[derive(Debug, Default)]
pub(crate) struct Report {
    /// Types compared (handwritten classes and their nested types).
    pub types: usize,
    pub members: usize,
    /// API members a class inherits instead of declaring.
    pub inherited: usize,
    pub missing: Vec<String>,
    pub mismatches: Vec<String>,
    pub extras: Vec<String>,
}

/// Qualified names of the top-level API classes with a handwritten file.
pub(crate) fn handwritten(api: &Api<'_>, src_dir: &Path) -> Vec<String> {
    let mut names = Vec::new();
    for pkg in &api.packages {
        let rel = pkg.name.replace('.', "/");
        for class in pkg.classes.iter().filter(|c| !c.name.contains('.')) {
            if is_handwritten(src_dir, &rel, class.name) {
                names.push(format!("{}.{}", pkg.name, class.name));
            }
        }
    }
    names
}

/// A class as `DumpMembers` lists it.
struct Dumped<'d> {
    flags: u8,
    kind: Kind,
    superclass: &'d str,
    interfaces: Vec<&'d str>,
    /// Declared members in listing order: (key, flags, type).
    members: Vec<(&'d str, u8, &'d str)>,
    /// Inherited members: key -> (flags, type). The nearest supertype wins.
    inherited: HashMap<&'d str, (u8, &'d str)>,
}

fn parse_flags(s: &str) -> (u8, Kind) {
    let mut flags = 0;
    let mut kind = Kind::Class;
    for c in s.chars() {
        match c {
            'P' => flags |= PUBLIC,
            'R' => flags |= PROTECTED,
            'S' => flags |= STATIC,
            'F' => flags |= FINAL,
            'A' => flags |= ABSTRACT,
            'X' => flags |= INTERNAL,
            'I' => kind = Kind::Interface,
            'E' => kind = Kind::Enum,
            'N' => kind = Kind::Annotation,
            _ => {}
        }
    }
    (flags, kind)
}

/// Parses the helper's output into classes in listing order.
fn parse_dump(dump: &str) -> Result<Vec<(&str, Dumped<'_>)>, String> {
    let mut classes: Vec<(&str, Dumped)> = Vec::new();
    for (i, line) in dump.lines().enumerate() {
        let bad = || format!("member dump line {}: {line:?}", i + 1);
        let mut cols = line.split('\t');
        match cols.next() {
            Some("c") => {
                let [Some(name), Some(flags), Some(sup), Some(ifaces), None] = [
                    cols.next(),
                    cols.next(),
                    cols.next(),
                    cols.next(),
                    cols.next(),
                ] else {
                    return Err(bad());
                };
                let (flags, kind) = parse_flags(flags);
                let interfaces = ifaces.split(',').filter(|s| !s.is_empty()).collect();
                classes.push((
                    name,
                    Dumped {
                        flags,
                        kind,
                        superclass: sup,
                        interfaces,
                        members: Vec::new(),
                        inherited: HashMap::new(),
                    },
                ));
            }
            Some(tag @ ("m" | "i")) => {
                let [Some(flags), Some(key), Some(ty), None] =
                    [cols.next(), cols.next(), cols.next(), cols.next()]
                else {
                    return Err(bad());
                };
                let Some((_, class)) = classes.last_mut() else {
                    return Err(bad());
                };
                let flags = parse_flags(flags).0;
                if tag == "m" {
                    class.members.push((key, flags, ty));
                } else {
                    class.inherited.entry(key).or_insert((flags, ty));
                }
            }
            _ => return Err(bad()),
        }
    }
    Ok(classes)
}

/// An API member's expected shape.
struct Expected {
    key: String,
    flags: u8,
    /// Erased return or field type; `-` for constructors.
    ty: String,
}

/// Visibility, `static` and `final` as check flags.
fn mod_flags(mods: Mods) -> u8 {
    let mut f = 0;
    if mods.has(Mods::PUBLIC) {
        f |= PUBLIC;
    }
    if mods.has(Mods::PROTECTED) {
        f |= PROTECTED;
    }
    if mods.has(Mods::STATIC) {
        f |= STATIC;
    }
    if mods.has(Mods::FINAL) {
        f |= FINAL;
    }
    f
}

/// `name(params)` with erased parameter types.
fn method_key(m: &Method<'_>, class_vars: &[&TypeParam<'_>]) -> String {
    let mut vars: Vec<&TypeParam> = m.type_params.iter().collect();
    vars.extend_from_slice(class_vars);
    let mut key = String::from(if m.ret.is_some() { m.name } else { "<init>" });
    key.push('(');
    for (i, p) in m.params.iter().enumerate() {
        if i > 0 {
            key.push(',');
        }
        p.ty.erase(&vars, &mut key);
        if p.varargs {
            key.push_str("[]");
        }
    }
    key.push(')');
    key
}

fn expected(c: &Class<'_>, vars: &[&TypeParam<'_>]) -> Vec<Expected> {
    let mut out = Vec::new();
    let methods = c.ctors.iter().chain(&c.methods);
    for m in methods {
        let mut flags = mod_flags(m.mods);
        let is_abstract = match c.kind {
            Kind::Interface => m.mods.0 & (Mods::DEFAULT | Mods::STATIC) == 0,
            Kind::Annotation => true,
            Kind::Class | Kind::Enum => m.mods.has(Mods::ABSTRACT),
        };
        if is_abstract {
            flags |= ABSTRACT;
        }
        let mut ty = String::new();
        match &m.ret {
            Some(r) => {
                let mut mvars: Vec<&TypeParam> = m.type_params.iter().collect();
                mvars.extend_from_slice(vars);
                r.erase(&mvars, &mut ty);
            }
            None => ty.push('-'),
        }
        out.push(Expected {
            key: method_key(m, vars),
            flags,
            ty,
        });
    }
    for f in c.fields.iter().chain(&c.enum_constants) {
        let mut ty = String::new();
        f.ty.erase(vars, &mut ty);
        out.push(Expected {
            key: f.name.to_string(),
            flags: mod_flags(f.mods),
            ty,
        });
    }
    out
}

/// Differences that break apps compiled against the API, or `None`.
fn member_mismatch(e: &Expected, flags: u8, ty: &str) -> Option<String> {
    let mut issues = Vec::new();
    if ty != e.ty {
        issues.push(format!("type {ty}, API {}", e.ty));
    }
    let vis = |f: u8| match f & (PUBLIC | PROTECTED) {
        PUBLIC => "public",
        PROTECTED => "protected",
        _ => "package-private",
    };
    if (flags ^ e.flags) & (PUBLIC | PROTECTED) != 0 {
        issues.push(format!("{}, API {}", vis(flags), vis(e.flags)));
    }
    if (flags ^ e.flags) & STATIC != 0 {
        issues.push(
            if flags & STATIC != 0 {
                "static, API not"
            } else {
                "not static, API static"
            }
            .into(),
        );
    }
    if flags & !e.flags & FINAL != 0 {
        issues.push("final, API not".into());
    }
    if flags & !e.flags & ABSTRACT != 0 {
        issues.push("abstract, API not".into());
    }
    (!issues.is_empty()).then(|| issues.join("; "))
}

fn kind_name(k: Kind) -> &'static str {
    match k {
        Kind::Class => "class",
        Kind::Interface => "interface",
        Kind::Enum => "enum",
        Kind::Annotation => "annotation",
    }
}

struct Checker<'h, 'm, 'a, 'd> {
    hier: &'h Hierarchy<'m, 'a>,
    dumped: HashMap<&'d str, &'d Dumped<'d>>,
    report: Report,
}

impl<'a> Checker<'_, '_, 'a, '_> {
    /// Checks `c` and its nested types.
    fn class(&mut self, pkg: &str, c: &Class<'a>, outer_vars: &[&TypeParam<'a>]) {
        self.report.types += 1;
        let qname = format!("{pkg}.{}", c.name);
        let mut vars: Vec<&TypeParam<'a>> = c.type_params.iter().collect();
        if c.kind == Kind::Class && !c.mods.has(Mods::STATIC) {
            vars.extend_from_slice(outer_vars);
        }
        match self.dumped.get(qname.as_str()).copied() {
            None => self.report.missing.push(format!("{qname} (type)")),
            Some(d) => {
                self.header(&qname, c, d);
                self.members(&qname, c, &vars, d);
            }
        }
        for nested in self.hier.nested(pkg, c) {
            self.class(pkg, nested, &vars);
        }
    }

    fn header(&mut self, qname: &str, c: &Class<'_>, d: &Dumped<'_>) {
        let mut issues = Vec::new();
        if d.kind != c.kind {
            issues.push(format!("{}, API {}", kind_name(d.kind), kind_name(c.kind)));
        }
        let mut api_flags = mod_flags(c.mods) & (PUBLIC | PROTECTED);
        if c.kind == Kind::Class {
            api_flags |= mod_flags(c.mods) & (STATIC | FINAL);
            if c.mods.has(Mods::ABSTRACT) {
                api_flags |= ABSTRACT;
            }
            let expected = Expected {
                key: String::new(),
                flags: api_flags,
                ty: String::new(),
            };
            if let Some(m) = member_mismatch(&expected, d.flags & !INTERNAL, "") {
                issues.push(m);
            }
            let mut sup = String::new();
            match &c.extends {
                Some(t) => t.erase(&[], &mut sup),
                None => sup.push_str("java.lang.Object"),
            }
            // Hidden (non-API) superclasses are skipped, as Android does with e.g.
            // SpannableStringInternal: the first API ancestor must match.
            let direct = d.superclass.split(',').next().unwrap_or("");
            let actual = d
                .superclass
                .split(',')
                .find(|s| self.hier.get(s).is_some() || *s == "java.lang.Object")
                .unwrap_or(direct);
            if actual != sup {
                issues.push(format!("extends {direct}, API {sup}"));
            }
        } else if (d.flags ^ api_flags) & (PUBLIC | PROTECTED) != 0 {
            issues.push("visibility differs from API".into());
        }
        let mut api_ifaces = HashSet::new();
        for t in &c.interfaces {
            let mut s = String::new();
            t.erase(&[], &mut s);
            if !d.interfaces.contains(&s.as_str()) {
                issues.push(format!("does not implement {s}"));
            }
            api_ifaces.insert(s);
        }
        for i in &d.interfaces {
            let implicit = c.kind == Kind::Annotation && *i == "java.lang.annotation.Annotation";
            if !implicit && !api_ifaces.contains(*i) && d.flags & INTERNAL == 0 {
                self.report
                    .extras
                    .push(format!("{qname} implements {i}, API does not"));
            }
        }
        if !issues.is_empty() {
            self.report
                .mismatches
                .push(format!("{qname}: {}", issues.join("; ")));
        }
    }

    fn members(&mut self, qname: &str, c: &Class<'_>, vars: &[&TypeParam<'_>], d: &Dumped<'_>) {
        let declared: HashMap<&str, (u8, &str)> =
            d.members.iter().map(|&(k, f, t)| (k, (f, t))).collect();
        let expected = expected(c, vars);
        for e in &expected {
            self.report.members += 1;
            match declared.get(e.key.as_str()) {
                Some(&(flags, ty)) => {
                    if let Some(m) = member_mismatch(e, flags, ty) {
                        self.report
                            .mismatches
                            .push(format!("{qname}#{}: {m}", e.key));
                    }
                }
                // Inherited from a supertype: links the same unless it would
                // leave a concrete API member abstract.
                None => match d.inherited.get(e.key.as_str()) {
                    Some(&(flags, ty)) if ty == e.ty && flags & !e.flags & ABSTRACT == 0 => {
                        self.report.inherited += 1;
                    }
                    _ => self.report.missing.push(format!("{qname}#{}", e.key)),
                },
            }
        }
        if d.flags & INTERNAL != 0 {
            return;
        }
        let listed: HashSet<&str> = expected.iter().map(|e| e.key.as_str()).collect();
        for &(key, flags, _) in &d.members {
            let exempt = flags & INTERNAL != 0
                || listed.contains(key)
                || key.contains('(') && self.overrides(c, key)
                || c.kind == Kind::Enum && matches!(key, "values()" | "valueOf(java.lang.String)");
            if !exempt {
                self.report.extras.push(format!("{qname}#{key}"));
            }
        }
    }

    /// Whether `key` overrides a method of a supertype of `c` in the API
    /// (host JDK classes included) or of `java.lang.Object`.
    fn overrides(&self, c: &Class<'_>, key: &str) -> bool {
        if OBJECT_METHODS.contains(&key) {
            return true;
        }
        let mut seen = HashSet::new();
        let mut stack: Vec<&str> = c
            .extends
            .iter()
            .chain(&c.interfaces)
            .map(|t| t.name)
            .collect();
        while let Some(name) = stack.pop() {
            if !seen.insert(name) {
                continue;
            }
            let Some(entry) = self.hier.get(name) else {
                continue;
            };
            let s = entry.class;
            let vars: Vec<&TypeParam> = s.type_params.iter().collect();
            if s.methods.iter().any(|m| method_key(m, &vars) == key) {
                return true;
            }
            stack.extend(s.extends.iter().chain(&s.interfaces).map(|t| t.name));
        }
        false
    }
}

/// Compares the top-level classes `roots` (and their nested types) as
/// dumped by `DumpMembers` against `api`.
pub(crate) fn compare(api: &Api<'_>, roots: &[String], dump: &str) -> Result<Report, String> {
    let hier = Hierarchy::new(api)?;
    let classes = parse_dump(dump)?;
    let mut checker = Checker {
        hier: &hier,
        dumped: classes.iter().map(|(n, d)| (*n, d)).collect(),
        report: Report::default(),
    };
    for root in roots {
        let entry = hier
            .get(root)
            .ok_or_else(|| format!("{root} is not an API class"))?;
        checker.class(entry.pkg, entry.class, &[]);
        // Nested types the API does not list.
        let prefix = format!("{root}.");
        for (name, d) in &classes {
            if name.starts_with(&prefix) && hier.get(name).is_none() && d.flags & INTERNAL == 0 {
                checker.report.extras.push(format!("{name} (type)"));
            }
        }
    }
    let mut report = checker.report;
    report.extras.sort();
    Ok(report)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::parser::parse;

    const API: &str = "// Signature format: 2.0\npackage p {\n\
        public class Base {\n    method public void base();\n    method public void shared();\n  }\n\
        public abstract class W extends p.Base implements java.lang.Runnable {\n    \
        ctor public W(int);\n    \
        method public void run();\n    \
        method protected int count(String...);\n    \
        method public <T extends java.lang.CharSequence> T pick(java.util.List<T>);\n    \
        method public abstract void todo();\n    \
        method public void shared();\n    \
        field public static final int K = 1;\n  }\n\
        public static interface W.Callback {\n    \
        method public void on();\n    method public default void off();\n  }\n\
        public class W.Inner {\n    ctor public W.Inner();\n  }\n}\n";

    fn check(dump: &str) -> Report {
        let api = parse(API, "t.txt").unwrap();
        compare(&api, &["p.W".to_string()], dump).unwrap()
    }

    /// A dump matching `API` exactly; inner-class constructors already
    /// drop the enclosing instance.
    const CLEAN: &str = "c\tp.W\tPA\tp.Base\tjava.lang.Runnable\n\
        m\tP\t<init>(int)\t-\n\
        m\tP\trun()\tvoid\n\
        m\tR\tcount(java.lang.String[])\tint\n\
        m\tP\tpick(java.util.List)\tjava.lang.CharSequence\n\
        m\tPA\ttodo()\tvoid\n\
        i\tP\tshared()\tvoid\n\
        m\tPSF\tK\tint\n\
        c\tp.W.Callback\tPSAI\t\t\n\
        m\tPA\ton()\tvoid\n\
        m\tP\toff()\tvoid\n\
        c\tp.W.Inner\tP\tjava.lang.Object\t\n\
        m\tP\t<init>()\t-\n";

    #[test]
    fn clean_class_passes_with_inherited_member() {
        let r = check(CLEAN);
        assert!(r.missing.is_empty(), "{:?}", r.missing);
        assert!(r.mismatches.is_empty(), "{:?}", r.mismatches);
        assert!(r.extras.is_empty(), "{:?}", r.extras);
        assert_eq!((r.types, r.members, r.inherited), (3, 10, 1));
    }

    #[test]
    fn reports_missing_members_and_types() {
        let dump = CLEAN
            .replace("m\tP\trun()\tvoid\n", "")
            .replace(
                "c\tp.W.Inner\tP\tjava.lang.Object\t\nm\tP\t<init>()\t-\n",
                "",
            )
            // An abstract inherited method does not satisfy a concrete one.
            .replace("i\tP\tshared()\tvoid\n", "i\tPA\tshared()\tvoid\n");
        let r = check(&dump);
        assert_eq!(r.missing, ["p.W#run()", "p.W#shared()", "p.W.Inner (type)"]);
    }

    #[test]
    fn reports_mismatches() {
        let dump = CLEAN
            .replace("c\tp.W\tPA\tp.Base\t", "c\tp.W\tPAF\tjava.lang.Object\t")
            .replace(
                "m\tR\tcount(java.lang.String[])\tint",
                "m\tP\tcount(java.lang.String[])\tlong",
            )
            .replace("m\tP\trun()\tvoid", "m\tPF\trun()\tvoid")
            .replace("m\tP\toff()\tvoid", "m\tPA\toff()\tvoid")
            .replace("m\tPSF\tK\tint", "m\tPF\tK\tint");
        let r = check(&dump);
        assert_eq!(
            r.mismatches,
            [
                "p.W: final, API not; extends java.lang.Object, API p.Base",
                "p.W#run(): final, API not",
                "p.W#count(java.lang.String[]): type long, API int; public, API protected",
                "p.W#K: not static, API static",
                "p.W.Callback#off(): abstract, API not",
            ]
        );
        assert!(r.missing.is_empty() && r.extras.is_empty());
    }

    #[test]
    fn reports_extras_except_exemptions() {
        let dump = CLEAN.replace(
            "m\tPSF\tK\tint\n",
            "m\tPSF\tK\tint\n\
             m\tP\thelper()\tvoid\n\
             m\tPX\tinternal()\tvoid\n\
             m\tP\ttoString()\tjava.lang.String\n\
             m\tP\tbase()\tvoid\n\
             m\tR\tEXTRA\tint\n\
             c\tp.W.Impl\tPS\tjava.lang.Object\t\n\
             m\tP\tanything()\tvoid\n\
             c\tp.W.Hidden\tPSX\tjava.lang.Object\t\n",
        );
        let r = check(&dump);
        assert_eq!(r.extras, ["p.W#EXTRA", "p.W#helper()", "p.W.Impl (type)"]);
        assert!(r.missing.is_empty() && r.mismatches.is_empty());
    }

    #[test]
    fn rejects_malformed_dump() {
        let api = parse(API, "t.txt").unwrap();
        let e = compare(&api, &["p.W".to_string()], "m\tP\tx()\tvoid\n").unwrap_err();
        assert_eq!(e, "member dump line 1: \"m\\tP\\tx()\\tvoid\"");
    }
}
