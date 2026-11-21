//! Drops API members that reference types we cannot provide.
//!
//! A type is available when it is declared in the signature file itself, is
//! a simple name (`java.lang` type or type variable), or lives in a package
//! the host JDK supplies. Members (and supertypes) naming anything else,
//! such as `org.xmlpull.v1`, are removed and counted per missing package.

use std::collections::{BTreeMap, BTreeSet, HashSet};

use crate::model::{Api, Method, Type};

/// Packages the host JDK provides outside `java.*`.
const HOST_PREFIXES: [&str; 4] = ["java.", "javax.", "org.w3c.dom.", "org.xml.sax."];

#[derive(Debug, Default)]
pub(crate) struct Dropped {
    /// Missing package -> (dropped members, missing type names).
    pub by_package: BTreeMap<String, (usize, BTreeSet<String>)>,
    pub supertypes: usize,
}

impl Dropped {
    pub fn members(&self) -> usize {
        self.by_package.values().map(|(n, _)| n).sum()
    }
}

pub(crate) fn prune(api: &mut Api<'_>) -> Dropped {
    let known: HashSet<String> = api
        .packages
        .iter()
        .flat_map(|p| {
            p.classes
                .iter()
                .map(move |c| format!("{}.{}", p.name, c.name))
        })
        .collect();
    let mut dropped = Dropped::default();
    let check = |types: &mut dyn Iterator<Item = &Type<'_>>, d: &mut Dropped| -> bool {
        let mut missing: Option<&str> = None;
        for t in types {
            t.for_each_name(&mut |n| {
                if missing.is_none() && !available(n, &known) {
                    missing = Some(n);
                }
            });
        }
        let Some(name) = missing else { return true };
        let entry = d
            .by_package
            .entry(package_of(name).to_string())
            .or_default();
        entry.0 += 1;
        entry.1.insert(name.to_string());
        false
    };
    for pkg in &mut api.packages {
        for class in &mut pkg.classes {
            let before = class.interfaces.len();
            class.interfaces.retain(|t| {
                let mut ok = true;
                t.for_each_name(&mut |n| ok &= available(n, &known));
                ok
            });
            dropped.supertypes += before - class.interfaces.len();
            class
                .ctors
                .retain(|m| check(&mut method_types(m), &mut dropped));
            class
                .methods
                .retain(|m| check(&mut method_types(m), &mut dropped));
            class
                .fields
                .retain(|f| check(&mut std::iter::once(&f.ty), &mut dropped));
        }
    }
    dropped
}

fn method_types<'m, 'a>(m: &'m Method<'a>) -> impl Iterator<Item = &'m Type<'a>> {
    m.ret
        .iter()
        .chain(m.params.iter().map(|p| &p.ty))
        .chain(m.throws.iter())
        .chain(m.type_params.iter().flat_map(|tp| tp.bounds.iter()))
}

fn available(name: &str, known: &HashSet<String>) -> bool {
    !name.contains('.') || known.contains(name) || HOST_PREFIXES.iter().any(|p| name.starts_with(p))
}

/// Package part of a qualified name: segments before the first capitalized one.
fn package_of(name: &str) -> &str {
    let mut end = 0;
    for seg in name.split('.') {
        if seg.starts_with(|c: char| c.is_ascii_uppercase()) {
            break;
        }
        end += seg.len() + 1;
    }
    &name[..end.saturating_sub(1)]
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::parser::parse;

    #[test]
    fn drops_members_with_unavailable_types() {
        let src = "// Signature format: 2.0\npackage a {\n  \
                   public interface P extends org.x.Parser java.lang.AutoCloseable {\n    \
                   method public org.x.Parser get();\n    \
                   method public void ok(a.P, java.util.List<String>, javax.net.SocketFactory);\n    \
                   method public void bad() throws org.x.Oops;\n    \
                   field public static final java.util.List<org.y.Z> F;\n  }\n}\n";
        let mut api = parse(src).unwrap();
        let d = prune(&mut api);
        let c = &api.packages[0].classes[0];
        assert_eq!(c.interfaces.len(), 1);
        assert_eq!(c.methods.len(), 1);
        assert!(c.fields.is_empty());
        assert_eq!(d.supertypes, 1);
        assert_eq!(d.by_package["org.x"].0, 2);
        assert_eq!(d.members(), 3);
    }
}
