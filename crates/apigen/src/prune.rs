//! Reduces the merged API to what we generate.
//!
//! Packages the host JDK supplies (`java.*` and the `javax.*`/`org.*`
//! packages libcore shares with JDK 21) move to [`Api::host`]: apps use the
//! host's classes. Then members and supertypes naming an unavailable
//! type are removed and counted per missing package. A type is available
//! when the API declares it, is a simple name (`java.lang` type or type
//! variable), or lives in a host package.

use std::collections::{BTreeMap, BTreeSet, HashSet};

use crate::model::{Api, Method, Type};

/// Packages (with their subpackages) the host JDK 21 provides. Other
/// `javax.*` packages, such as `javax.microedition.khronos`, are generated.
const HOST_PACKAGES: [&str; 9] = [
    "java",
    "javax.annotation.processing",
    "javax.crypto",
    "javax.net",
    "javax.security",
    "javax.sql",
    "javax.xml",
    "org.w3c.dom",
    "org.xml.sax",
];

#[derive(Debug, Default)]
pub(crate) struct Dropped {
    /// Missing package -> (dropped members, missing type names).
    pub by_package: BTreeMap<String, (usize, BTreeSet<String>)>,
    pub supertypes: usize,
    /// Classes in host packages, not generated.
    pub host_classes: usize,
}

impl Dropped {
    pub fn members(&self) -> usize {
        self.by_package.values().map(|(n, _)| n).sum()
    }
}

pub(crate) fn prune(api: &mut Api<'_>) -> Dropped {
    let (host, ours): (Vec<_>, Vec<_>) = std::mem::take(&mut api.packages)
        .into_iter()
        .partition(|p| is_host(p.name));
    api.packages = ours;
    api.host = host;
    let mut dropped = Dropped {
        host_classes: api.host.iter().map(|p| p.classes.len()).sum(),
        ..Dropped::default()
    };
    let known: HashSet<String> = api
        .packages
        .iter()
        .flat_map(|p| {
            p.classes
                .iter()
                .map(move |c| format!("{}.{}", p.name, c.name))
        })
        .collect();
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
    !name.contains('.') || known.contains(name) || is_host(name)
}

/// Whether a package or qualified type name belongs to the host JDK.
fn is_host(name: &str) -> bool {
    HOST_PACKAGES.iter().any(|p| {
        name.strip_prefix(p)
            .is_some_and(|rest| rest.is_empty() || rest.starts_with('.'))
    })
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
    fn drops_host_packages_and_members_with_unavailable_types() {
        let src = "// Signature format: 2.0\npackage java.util {\n  public class Host {\n  }\n}\n\
                   package a {\n  \
                   public interface P extends org.x.Parser java.lang.AutoCloseable {\n    \
                   method public org.x.Parser get();\n    \
                   method public void ok(a.P, java.util.List<String>, javax.net.SocketFactory);\n    \
                   method public void gl(javax.microedition.khronos.egl.EGL);\n    \
                   method public void bad() throws org.x.Oops;\n    \
                   field public static final java.util.List<org.y.Z> F;\n  }\n}\n";
        let mut api = parse(src, "t.txt").unwrap();
        let d = prune(&mut api);
        assert_eq!((api.packages.len(), api.host.len()), (1, 1));
        assert_eq!(d.host_classes, 1);
        let c = &api.packages[0].classes[0];
        assert_eq!(c.interfaces.len(), 1);
        assert_eq!(c.methods.len(), 1);
        assert!(c.fields.is_empty());
        assert_eq!(d.supertypes, 1);
        assert_eq!(d.by_package["org.x"].0, 2);
        assert_eq!(d.by_package["javax.microedition.khronos.egl"].0, 1);
        assert_eq!(d.members(), 4);
    }
}
