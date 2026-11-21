//! Class index and constructor chaining.
//!
//! Every generated constructor must call an accessible superclass
//! constructor. When the superclass has no accessible no-arg constructor we
//! pick one of its listed constructors and pass default arguments. Classes
//! that list no constructor get a hidden synthetic one, protected when a
//! listed subclass lives in another package.

use std::collections::{HashMap, HashSet};
use std::fmt::Write;

use crate::model::{Api, Class, Mods, Type, TypeArg};

/// JDK superclasses without an accessible no-arg constructor, with the
/// arguments we pass them.
const JDK_SUPER_ARGS: [(&str, &str); 4] = [
    ("java.io.FileInputStream", "(java.io.FileDescriptor) null"),
    ("java.io.FileOutputStream", "(java.io.FileDescriptor) null"),
    ("java.io.FilterInputStream", "null"),
    ("java.io.FilterOutputStream", "null"),
];

#[derive(Clone, Copy)]
pub(crate) struct Entry<'m, 'a> {
    pub pkg: &'a str,
    pub class: &'m Class<'a>,
}

pub(crate) struct Hierarchy<'m, 'a> {
    classes: HashMap<String, Entry<'m, 'a>>,
    children: HashMap<String, Vec<&'m Class<'a>>>,
    /// Classes with a listed subclass in another package.
    subclassed_abroad: HashSet<String>,
}

/// How a constructor reaches its superclass.
#[derive(Default)]
pub(crate) struct SuperCall {
    /// Arguments for an explicit `super(...)`; `None` means implicit `super()`.
    pub args: Option<String>,
    /// Checked exceptions the chosen superclass constructor declares.
    pub throws: Vec<String>,
}

impl<'m, 'a> Hierarchy<'m, 'a> {
    /// Indexes all classes. Fails if a nested class has no enclosing class.
    pub fn new(api: &'m Api<'a>) -> Result<Self, String> {
        let mut classes = HashMap::new();
        for pkg in &api.packages {
            for class in &pkg.classes {
                classes.insert(
                    format!("{}.{}", pkg.name, class.name),
                    Entry {
                        pkg: pkg.name,
                        class,
                    },
                );
            }
        }
        let mut children: HashMap<String, Vec<&Class>> = HashMap::new();
        let mut subclassed_abroad = HashSet::new();
        for pkg in &api.packages {
            for class in &pkg.classes {
                if let Some((outer, _)) = class.name.rsplit_once('.') {
                    let outer = format!("{}.{outer}", pkg.name);
                    if !classes.contains_key(&outer) {
                        return Err(format!(
                            "line {}: {}.{} has no enclosing class {outer}",
                            class.line, pkg.name, class.name
                        ));
                    }
                    children.entry(outer).or_default().push(class);
                }
                if let Some(ext) = &class.extends
                    && classes.get(ext.name).is_some_and(|sup| sup.pkg != pkg.name)
                {
                    subclassed_abroad.insert(ext.name.to_string());
                }
            }
        }
        Ok(Hierarchy {
            classes,
            children,
            subclassed_abroad,
        })
    }

    pub fn get(&self, name: &str) -> Option<Entry<'m, 'a>> {
        self.classes.get(name).copied()
    }

    pub fn nested(&self, pkg: &str, class: &Class<'_>) -> &[&'m Class<'a>] {
        self.children
            .get(&format!("{pkg}.{}", class.name))
            .map_or(&[], Vec::as_slice)
    }

    /// Visibility keyword (with trailing space) for a synthetic constructor.
    pub fn synthetic_ctor_visibility(&self, pkg: &str, class: &Class<'_>) -> &'static str {
        if self
            .subclassed_abroad
            .contains(&format!("{pkg}.{}", class.name))
        {
            "protected "
        } else {
            ""
        }
    }

    /// The superclass constructor call for constructors of `class`.
    pub fn super_call(&self, class: &Class<'a>) -> SuperCall {
        let Some(ext) = &class.extends else {
            return SuperCall::default();
        };
        let Some(sup) = self.get(ext.name) else {
            let args = JDK_SUPER_ARGS
                .iter()
                .find(|(n, _)| *n == ext.name)
                .map(|(_, a)| a.to_string());
            return SuperCall {
                args,
                throws: Vec::new(),
            };
        };
        let s = sup.class;
        let accessible = s
            .ctors
            .iter()
            .filter(|m| m.mods.0 & (Mods::PUBLIC | Mods::PROTECTED) != 0);
        let Some(best) = accessible.min_by_key(|m| (!m.throws.is_empty(), m.params.len())) else {
            // Synthetic no-arg constructor: inherits its own super call's throws.
            return SuperCall {
                args: None,
                throws: self.super_call(s).throws,
            };
        };
        let throws = best.throws.iter().map(Type::to_string).collect();
        if best.params.is_empty() {
            return SuperCall { args: None, throws };
        }
        let cast = s
            .ctors
            .iter()
            .filter(|m| m.params.len() == best.params.len())
            .count()
            > 1;
        let mut args = String::new();
        for (i, p) in best.params.iter().enumerate() {
            if i > 0 {
                args.push_str(", ");
            }
            if p.ty.is_primitive() && !p.varargs {
                args.push_str(default_value(p.ty.name));
            } else if cast {
                args.push('(');
                substitute(&p.ty, s, ext, &mut args);
                if p.varargs {
                    args.push_str("[]");
                }
                args.push_str(") null");
            } else {
                args.push_str("null");
            }
        }
        SuperCall {
            args: Some(args),
            throws,
        }
    }
}

/// A default argument for a primitive parameter, typed so overloads resolve.
pub(crate) fn default_value(prim: &str) -> &'static str {
    match prim {
        "boolean" => "false",
        "char" => "'\\0'",
        "byte" => "(byte) 0",
        "short" => "(short) 0",
        "long" => "0L",
        "float" => "0f",
        "double" => "0d",
        _ => "0",
    }
}

/// Writes `t`, a type from `sup`'s scope, with `sup`'s type variables
/// replaced by the arguments in `ext` (the subclass's `extends` clause).
fn substitute(t: &Type<'_>, sup: &Class<'_>, ext: &Type<'_>, out: &mut String) {
    let var = sup.type_params.iter().position(|tp| tp.name == t.name);
    match var {
        Some(i) if t.args.is_empty() => match ext.args.get(i) {
            Some(TypeArg::Exact(a)) => write!(out, "{a}").unwrap(),
            _ => match sup.type_params[i].bounds.first() {
                Some(b) => out.push_str(b.name),
                None => out.push_str("Object"),
            },
        },
        _ => {
            out.push_str(t.name);
            if !t.args.is_empty() {
                out.push('<');
                for (j, a) in t.args.iter().enumerate() {
                    if j > 0 {
                        out.push_str(", ");
                    }
                    match a {
                        TypeArg::Exact(x) => substitute(x, sup, ext, out),
                        TypeArg::Wildcard => out.push('?'),
                        TypeArg::Extends(x) => {
                            out.push_str("? extends ");
                            substitute(x, sup, ext, out);
                        }
                        TypeArg::Super(x) => {
                            out.push_str("? super ");
                            substitute(x, sup, ext, out);
                        }
                    }
                }
                out.push('>');
            }
        }
    }
    for _ in 0..t.dims {
        out.push_str("[]");
    }
}
