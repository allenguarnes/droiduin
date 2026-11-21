//! Combines several parsed signature files into one model.
//!
//! The public SDK is split across files: the non-updatable framework
//! (`frameworks/base/core/api/current.txt`), libcore, ICU and every mainline
//! module ship their own `current.txt`. A package may span files (e.g.
//! `android.net` in core, Connectivity and Tethering). A class declared in
//! two files is an error unless both declarations are identical.

use std::collections::HashMap;

use crate::model::{Api, Package};

pub(crate) fn merge<'a>(apis: Vec<Api<'a>>) -> Result<Api<'a>, String> {
    let mut merged = Api::default();
    let mut pkg_index: HashMap<&'a str, usize> = HashMap::new();
    // (package index, class name) -> class index in that package
    let mut class_index: HashMap<(usize, &'a str), usize> = HashMap::new();
    for api in apis {
        for pkg in api.packages {
            let p = *pkg_index.entry(pkg.name).or_insert_with(|| {
                merged.packages.push(Package {
                    name: pkg.name,
                    classes: Vec::new(),
                });
                merged.packages.len() - 1
            });
            let target = &mut merged.packages[p];
            for class in pkg.classes {
                match class_index.get(&(p, class.name)) {
                    Some(&i) => {
                        let first = &target.classes[i];
                        if !first.same_declaration(&class) {
                            return Err(format!(
                                "{}.{} is declared differently in {} and {}",
                                pkg.name,
                                class.name,
                                first.origin(),
                                class.origin()
                            ));
                        }
                    }
                    None => {
                        class_index.insert((p, class.name), target.classes.len());
                        target.classes.push(class);
                    }
                }
            }
        }
    }
    Ok(merged)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::parser::parse;

    const A: &str = "// Signature format: 2.0\npackage p {\n  public class X {\n    \
                     method public void f();\n  }\n}\npackage q {\n  public class Q {\n  }\n}\n";

    fn merged(b: &str) -> Result<Api<'_>, String> {
        merge(vec![parse(A, "a.txt").unwrap(), parse(b, "b.txt").unwrap()])
    }

    #[test]
    fn split_package_merges() {
        let b = "// Signature format: 2.0\npackage p {\n  public class Y {\n  }\n}\n";
        let api = merged(b).unwrap();
        let names: Vec<_> = api
            .packages
            .iter()
            .flat_map(|p| p.classes.iter().map(move |c| (p.name, c.name, c.file)))
            .collect();
        assert_eq!(
            names,
            [
                ("p", "X", "a.txt"),
                ("p", "Y", "b.txt"),
                ("q", "Q", "a.txt")
            ]
        );
    }

    #[test]
    fn duplicate_class_must_be_identical() {
        let same = "// Signature format: 2.0\npackage p {\n\n  public class X {\n    \
                    method public void f();\n  }\n}\n";
        assert_eq!(merged(same).unwrap().packages[0].classes.len(), 1);

        let other = "// Signature format: 2.0\npackage p {\n  public class X {\n    \
                     method public void g();\n  }\n}\n";
        let e = merged(other).unwrap_err();
        assert_eq!(e, "p.X is declared differently in a.txt:3 and b.txt:3");
    }
}
