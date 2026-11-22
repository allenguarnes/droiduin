//! Class index and constructor chaining.
//!
//! Every generated constructor must call an accessible superclass
//! constructor. When the superclass has no accessible no-arg constructor we
//! pick one of its listed constructors and pass default arguments; the
//! first argument is a failing call (see [`SuperArgs`]) so the stub throws
//! before a real superclass constructor runs. Classes that list no
//! constructor get a hidden synthetic one, protected when a listed subclass
//! lives in another package.

use std::collections::{HashMap, HashSet};
use std::fmt::Write;

use crate::model::{Api, Class, Mods, Type, TypeArg};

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
    pub args: Option<SuperArgs>,
    /// Checked exceptions the chosen superclass constructor declares.
    pub throws: Vec<String>,
}

/// Default arguments for an explicit `super(...)`. The first argument is
/// `droiduin.NotImplemented.fail(member)`, typed as the first parameter,
/// so the subclass stub throws its own `NotImplemented` before the
/// superclass constructor runs; the rest are typed defaults.
pub(crate) struct SuperArgs {
    first: FirstArg,
    /// Remaining arguments, each preceded by `", "`.
    rest: String,
}

enum FirstArg {
    /// `(int) droiduin.NotImplemented.fail(..)`: a primitive parameter.
    Cast(String),
    /// `droiduin.NotImplemented.<T>fail(..)`: exact type for overload resolution.
    Witness(String),
    /// `droiduin.NotImplemented.fail(..)`: the type names a type variable
    /// of the (generic) superclass constructor itself.
    Inferred,
}

impl SuperArgs {
    /// Writes the argument list (without parentheses); `member` is the
    /// subclass constructor's erased signature.
    pub fn write(&self, member: &str, out: &mut String) {
        match &self.first {
            FirstArg::Cast(p) => write!(out, "({p}) droiduin.NotImplemented.fail(\"{member}\")"),
            FirstArg::Witness(t) => write!(out, "droiduin.NotImplemented.<{t}>fail(\"{member}\")"),
            FirstArg::Inferred => write!(out, "droiduin.NotImplemented.fail(\"{member}\")"),
        }
        .unwrap();
        out.push_str(&self.rest);
    }
}

impl<'m, 'a> Hierarchy<'m, 'a> {
    /// Indexes all classes, host ones included. Fails if a nested class
    /// has no enclosing class.
    pub fn new(api: &'m Api<'a>) -> Result<Self, String> {
        let mut classes = HashMap::new();
        for pkg in api.packages.iter().chain(&api.host) {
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
                            "{}: {}.{} has no enclosing class {outer}",
                            class.origin(),
                            pkg.name,
                            class.name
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

    /// Whether constructor `ctor` of `class` can simply forward to the superclass: `class`
    /// is a `Throwable` and `ctor` takes only messages and causes (`String`, `Throwable`,
    /// `Exception`), which the superclass accepts in the same order. Such exception
    /// constructors are pure data, so stubs forward them instead of throwing.
    pub fn forwards_to_super(&self, class: &Class<'a>, ctor: &crate::model::Method<'a>) -> bool {
        const DATA: [&str; 6] = [
            "String",
            "java.lang.String",
            "Throwable",
            "java.lang.Throwable",
            "Exception",
            "java.lang.Exception",
        ];
        let is_throwable = {
            let mut c = Some(class);
            let mut found = false;
            while let Some(k) = c {
                let Some(ext) = &k.extends else { break };
                if ext.name == "java.lang.Throwable" {
                    found = true;
                    break;
                }
                c = self.get(ext.name).map(|e| e.class);
            }
            found
        };
        let data = ctor.params.iter().all(|p| {
            !p.varargs && p.ty.args.is_empty() && p.ty.dims == 0 && DATA.contains(&p.ty.name)
        });
        if !is_throwable || !data {
            return false;
        }
        let Some(sup) = class.extends.as_ref().and_then(|e| self.get(e.name)) else {
            return false;
        };
        let base = |n: &str| n.rsplit('.').next().unwrap_or(n).to_string();
        sup.class.ctors.iter().any(|m| {
            m.mods.0 & (Mods::PUBLIC | Mods::PROTECTED) != 0
                && m.params.len() == ctor.params.len()
                && m.params.iter().zip(&ctor.params).all(|(s, o)| {
                    let (s, o) = (base(s.ty.name), base(o.ty.name));
                    s == o || s == "Throwable" && o == "Exception"
                })
        })
    }

    /// The superclass constructor call for constructors of `class`.
    pub fn super_call(&self, class: &Class<'a>) -> SuperCall {
        let Some(ext) = &class.extends else {
            return SuperCall::default();
        };
        let Some(sup) = self.get(ext.name) else {
            return SuperCall::default();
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
        let first = &best.params[0];
        let first = if first.ty.is_primitive() && !first.varargs {
            FirstArg::Cast(first.ty.name.to_string())
        } else {
            let mut own_var = false;
            first.ty.for_each_name(&mut |n| {
                own_var |= best.type_params.iter().any(|tp| tp.name == n);
            });
            if own_var {
                FirstArg::Inferred
            } else {
                let mut ty = String::new();
                substitute(&first.ty, s, ext, &mut ty);
                if first.varargs {
                    ty.push_str("[]");
                }
                FirstArg::Witness(ty)
            }
        };
        let mut rest = String::new();
        for p in &best.params[1..] {
            rest.push_str(", ");
            if p.ty.is_primitive() && !p.varargs {
                rest.push_str(default_value(p.ty.name));
            } else if cast {
                rest.push('(');
                substitute(&p.ty, s, ext, &mut rest);
                if p.varargs {
                    rest.push_str("[]");
                }
                rest.push_str(") null");
            } else {
                rest.push_str("null");
            }
        }
        SuperCall {
            args: Some(SuperArgs { first, rest }),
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
