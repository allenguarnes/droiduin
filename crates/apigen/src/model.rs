//! In-memory model of an API signature file. Names and literal text borrow
//! from the source buffer.

use std::fmt;

/// Modifier bit set.
#[derive(Clone, Copy, Default, PartialEq, Eq, Debug)]
pub(crate) struct Mods(pub u16);

impl Mods {
    pub const PUBLIC: u16 = 1;
    pub const PROTECTED: u16 = 1 << 1;
    pub const STATIC: u16 = 1 << 2;
    pub const FINAL: u16 = 1 << 3;
    pub const ABSTRACT: u16 = 1 << 4;
    pub const DEFAULT: u16 = 1 << 5;
    pub const SYNCHRONIZED: u16 = 1 << 6;
    pub const NATIVE: u16 = 1 << 7;
    pub const TRANSIENT: u16 = 1 << 8;
    pub const VOLATILE: u16 = 1 << 9;

    /// Keywords in Java's canonical order.
    pub const KEYWORDS: [(&'static str, u16); 10] = [
        ("public", Self::PUBLIC),
        ("protected", Self::PROTECTED),
        ("abstract", Self::ABSTRACT),
        ("static", Self::STATIC),
        ("final", Self::FINAL),
        ("default", Self::DEFAULT),
        ("synchronized", Self::SYNCHRONIZED),
        ("native", Self::NATIVE),
        ("transient", Self::TRANSIENT),
        ("volatile", Self::VOLATILE),
    ];

    pub fn has(self, bit: u16) -> bool {
        self.0 & bit != 0
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Kind {
    Class,
    Interface,
    Enum,
    Annotation,
}

/// A Java annotation kept verbatim, e.g. `@java.lang.annotation.Retention(...)`.
#[derive(Debug, PartialEq)]
pub(crate) struct Annotation<'a> {
    pub name: &'a str,
    /// Full source text including `@` and arguments.
    pub text: &'a str,
}

#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Type<'a> {
    /// Qualified name, simple java.lang name, type variable or primitive.
    pub name: &'a str,
    pub args: Vec<TypeArg<'a>>,
    pub dims: u8,
}

#[derive(Clone, Debug, PartialEq)]
pub(crate) enum TypeArg<'a> {
    Exact(Type<'a>),
    Wildcard,
    Extends(Type<'a>),
    Super(Type<'a>),
}

#[derive(Debug, PartialEq)]
pub(crate) struct TypeParam<'a> {
    pub name: &'a str,
    pub bounds: Vec<Type<'a>>,
}

#[derive(Debug, PartialEq)]
pub(crate) struct Param<'a> {
    pub ty: Type<'a>,
    pub varargs: bool,
}

/// A method or constructor.
#[derive(Debug, PartialEq)]
pub(crate) struct Method<'a> {
    pub annotations: Vec<Annotation<'a>>,
    pub mods: Mods,
    pub type_params: Vec<TypeParam<'a>>,
    /// `None` for constructors.
    pub ret: Option<Type<'a>>,
    pub name: &'a str,
    pub params: Vec<Param<'a>>,
    pub throws: Vec<Type<'a>>,
    /// Annotation member default value, verbatim.
    pub default: Option<&'a str>,
}

#[derive(Debug, PartialEq)]
pub(crate) struct Field<'a> {
    pub annotations: Vec<Annotation<'a>>,
    pub mods: Mods,
    pub ty: Type<'a>,
    pub name: &'a str,
    /// Constant value as a Java expression.
    pub value: Option<&'a str>,
}

#[derive(Debug)]
pub(crate) struct Class<'a> {
    /// Signature file the class comes from, as given on the command line.
    pub file: &'a str,
    pub line: u32,
    pub annotations: Vec<Annotation<'a>>,
    pub mods: Mods,
    pub kind: Kind,
    /// Dotted name inside the package, e.g. `View.OnClickListener`.
    pub name: &'a str,
    pub type_params: Vec<TypeParam<'a>>,
    pub extends: Option<Type<'a>>,
    /// `implements` for classes and enums, `extends` for interfaces.
    pub interfaces: Vec<Type<'a>>,
    pub ctors: Vec<Method<'a>>,
    pub methods: Vec<Method<'a>>,
    pub fields: Vec<Field<'a>>,
    pub enum_constants: Vec<Field<'a>>,
}

impl Class<'_> {
    /// Simple name (last segment).
    pub fn simple_name(&self) -> &str {
        self.name.rsplit('.').next().unwrap_or(self.name)
    }

    /// Whether `o` declares the same class with the same members; where
    /// each comes from does not matter.
    pub fn same_declaration(&self, o: &Class<'_>) -> bool {
        self.annotations == o.annotations
            && self.mods == o.mods
            && self.kind == o.kind
            && self.name == o.name
            && self.type_params == o.type_params
            && self.extends == o.extends
            && self.interfaces == o.interfaces
            && self.ctors == o.ctors
            && self.methods == o.methods
            && self.fields == o.fields
            && self.enum_constants == o.enum_constants
    }

    /// `file:line` of the declaration, for error messages.
    pub fn origin(&self) -> String {
        format!("{}:{}", self.file, self.line)
    }
}

#[derive(Debug)]
pub(crate) struct Package<'a> {
    pub name: &'a str,
    pub classes: Vec<Class<'a>>,
}

#[derive(Debug, Default)]
pub(crate) struct Api<'a> {
    /// Packages we generate.
    pub packages: Vec<Package<'a>>,
    /// Packages the host JDK supplies: never generated, but their
    /// constructors are known for chaining subclass constructors.
    pub host: Vec<Package<'a>>,
}

pub(crate) const PRIMITIVES: [&str; 9] = [
    "boolean", "byte", "char", "short", "int", "long", "float", "double", "void",
];

impl Type<'_> {
    pub fn is_primitive(&self) -> bool {
        self.dims == 0 && PRIMITIVES.contains(&self.name)
    }

    /// Writes the erased, fully qualified name: type variables in `vars`
    /// become their first bound, simple names become `java.lang` names.
    pub fn erase(&self, vars: &[&TypeParam<'_>], out: &mut String) {
        match vars.iter().find(|tp| tp.name == self.name) {
            Some(tp) => match tp.bounds.first() {
                Some(b) => b.erase(vars, out),
                None => out.push_str("java.lang.Object"),
            },
            None if self.name.contains('.') || PRIMITIVES.contains(&self.name) => {
                out.push_str(self.name)
            }
            None => {
                out.push_str("java.lang.");
                out.push_str(self.name);
            }
        }
        for _ in 0..self.dims {
            out.push_str("[]");
        }
    }

    /// Calls `f` on every type name inside this type, including type arguments.
    pub fn for_each_name<'s>(&'s self, f: &mut impl FnMut(&'s str)) {
        f(self.name);
        for arg in &self.args {
            match arg {
                TypeArg::Exact(t) | TypeArg::Extends(t) | TypeArg::Super(t) => t.for_each_name(f),
                TypeArg::Wildcard => {}
            }
        }
    }
}

/// Java source syntax.
impl fmt::Display for Type<'_> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.name)?;
        if !self.args.is_empty() {
            f.write_str("<")?;
            for (i, arg) in self.args.iter().enumerate() {
                if i > 0 {
                    f.write_str(", ")?;
                }
                match arg {
                    TypeArg::Exact(t) => write!(f, "{t}")?,
                    TypeArg::Wildcard => f.write_str("?")?,
                    TypeArg::Extends(t) => write!(f, "? extends {t}")?,
                    TypeArg::Super(t) => write!(f, "? super {t}")?,
                }
            }
            f.write_str(">")?;
        }
        for _ in 0..self.dims {
            f.write_str("[]")?;
        }
        Ok(())
    }
}
