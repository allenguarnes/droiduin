//! JVM class file writer and bytecode assembler.
//!
//! Format reference: JVM Specification (Java SE 21), chapter 4 "The class File Format",
//! and chapter 6 for instruction encodings.
//!
//! All operands are symbolic: callers pass internal names (`java/lang/Object`),
//! descriptors, and values. The constant pool is private to [`ClassFile`] and
//! deduplicated. Strings are MUTF-8 ([`JStr`]); a `&str` is encoded on the way
//! in, and raw MUTF-8 bytes from dex are kept as given.
//!
//! ```
//! # use dex2class::class::{access, ClassFile, Method};
//! # fn main() -> dex2class::Result<()> {
//! let mut cf = ClassFile::new(access::PUBLIC | access::SUPER, "Main", Some("java/lang/Object"));
//! let mut c = cf.code();
//! c.getstatic("java/lang/System", "out", "Ljava/io/PrintStream;");
//! c.ldc_str("hello");
//! c.invokevirtual("java/io/PrintStream", "println", "(Ljava/lang/String;)V");
//! c.return_void();
//! let code = c.finish(1)?;
//! let mut m = Method::new(access::PUBLIC | access::STATIC, "main", "([Ljava/lang/String;)V");
//! m.code = Some(code);
//! cf.methods.push(m);
//! let bytes = cf.to_bytes()?;
//! # assert_eq!(&bytes[..4], &[0xCA, 0xFE, 0xBA, 0xBE]);
//! # Ok(())
//! # }
//! ```

mod code;
mod mutf8;
mod pool;

pub use code::{ArithOp, Code, CodeBuilder, Cond, JType, Label, VType};
pub use mutf8::{JStr, encode as mutf8_encode};

use crate::{Error, Result};
use pool::ConstantPool;

/// Access flags for classes (§4.1), fields (§4.5), methods (§4.6), and inner classes (§4.7.6).
pub mod access {
    pub const PUBLIC: u16 = 0x0001;
    pub const PRIVATE: u16 = 0x0002;
    pub const PROTECTED: u16 = 0x0004;
    pub const STATIC: u16 = 0x0008;
    pub const FINAL: u16 = 0x0010;
    /// Classes only (shares the bit with `SYNCHRONIZED`).
    pub const SUPER: u16 = 0x0020;
    pub const SYNCHRONIZED: u16 = 0x0020;
    pub const VOLATILE: u16 = 0x0040;
    pub const BRIDGE: u16 = 0x0040;
    pub const TRANSIENT: u16 = 0x0080;
    pub const VARARGS: u16 = 0x0080;
    pub const NATIVE: u16 = 0x0100;
    pub const INTERFACE: u16 = 0x0200;
    pub const ABSTRACT: u16 = 0x0400;
    pub const STRICT: u16 = 0x0800;
    pub const SYNTHETIC: u16 = 0x1000;
    pub const ANNOTATION: u16 = 0x2000;
    pub const ENUM: u16 = 0x4000;
}

/// A loadable constant, for `ldc` and the `ConstantValue` attribute.
#[derive(Debug, Clone, PartialEq)]
pub enum Constant {
    Int(i32),
    Long(i64),
    Float(f32),
    Double(f64),
    String(JStr),
    /// Internal name or array descriptor. Not valid as a `ConstantValue`.
    Class(String),
}

/// `reference_kind` of a method handle constant (JVMS §4.4.8, §5.4.3.5).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum HandleKind {
    GetField = 1,
    GetStatic = 2,
    PutField = 3,
    PutStatic = 4,
    InvokeVirtual = 5,
    InvokeStatic = 6,
    InvokeSpecial = 7,
    NewInvokeSpecial = 8,
    InvokeInterface = 9,
}

/// A method handle constant: kind plus the field or method it refers to.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct MethodHandle {
    pub kind: HandleKind,
    pub owner: String,
    pub name: String,
    /// Field or method descriptor.
    pub desc: String,
    /// The owner is an interface (`InterfaceMethodref` for `InvokeStatic` and
    /// `InvokeSpecial`; implied for `InvokeInterface`, ignored for the rest).
    pub interface: bool,
}

/// A static argument of a bootstrap method (§4.7.23).
#[derive(Debug, Clone, PartialEq)]
pub enum BootstrapArg {
    Const(Constant),
    MethodHandle(MethodHandle),
    /// Method descriptor.
    MethodType(String),
}

/// An annotation (§4.7.16): type descriptor (`Lcom/example/Anno;`) and named elements.
#[derive(Debug, Clone, PartialEq)]
pub struct Annotation {
    pub type_desc: String,
    pub elements: Vec<(String, ElementValue)>,
}

/// Annotation element value (§4.7.16.1).
#[derive(Debug, Clone, PartialEq)]
pub enum ElementValue {
    Byte(i8),
    Char(u16),
    Short(i16),
    Int(i32),
    Long(i64),
    Float(f32),
    Double(f64),
    Boolean(bool),
    String(JStr),
    /// Enum constant: type descriptor and constant name.
    Enum {
        type_desc: String,
        name: String,
    },
    /// Class literal as a return descriptor (`Ljava/lang/String;`, `I`, `V`).
    Class(String),
    Annotation(Annotation),
    Array(Vec<ElementValue>),
}

/// One `InnerClasses` entry (§4.7.6). Names are internal names; `name` is the
/// simple name, `None` for anonymous classes.
#[derive(Debug, Clone, PartialEq)]
pub struct InnerClass {
    pub inner: String,
    pub outer: Option<String>,
    pub name: Option<String>,
    pub access: u16,
}

/// `EnclosingMethod` (§4.7.7): enclosing class, plus `(name, descriptor)` when
/// the class is declared inside a method or constructor.
#[derive(Debug, Clone, PartialEq)]
pub struct EnclosingMethod {
    pub class: String,
    pub method: Option<(String, String)>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Field {
    pub access: u16,
    pub name: String,
    pub descriptor: String,
    pub signature: Option<String>,
    pub constant_value: Option<Constant>,
    pub visible_annotations: Vec<Annotation>,
    pub invisible_annotations: Vec<Annotation>,
}

impl Field {
    pub fn new(access: u16, name: &str, descriptor: &str) -> Self {
        Field {
            access,
            name: name.into(),
            descriptor: descriptor.into(),
            signature: None,
            constant_value: None,
            visible_annotations: Vec::new(),
            invisible_annotations: Vec::new(),
        }
    }
}

#[derive(Debug, Clone)]
pub struct Method {
    pub access: u16,
    pub name: String,
    pub descriptor: String,
    pub signature: Option<String>,
    /// `None` for abstract and native methods.
    pub code: Option<Code>,
    /// Internal names of declared thrown exceptions (`Exceptions` attribute).
    pub exceptions: Vec<String>,
    pub visible_annotations: Vec<Annotation>,
    pub invisible_annotations: Vec<Annotation>,
    /// One list per parameter; empty means no attribute.
    pub visible_parameter_annotations: Vec<Vec<Annotation>>,
    pub annotation_default: Option<ElementValue>,
}

impl Method {
    pub fn new(access: u16, name: &str, descriptor: &str) -> Self {
        Method {
            access,
            name: name.into(),
            descriptor: descriptor.into(),
            signature: None,
            code: None,
            exceptions: Vec::new(),
            visible_annotations: Vec::new(),
            invisible_annotations: Vec::new(),
            visible_parameter_annotations: Vec::new(),
            annotation_default: None,
        }
    }
}

#[derive(Debug, Clone)]
pub struct ClassFile {
    /// `(major, minor)`. Default `(49, 0)`: no `StackMapTable` needed. From 50
    /// on, method bodies carry the frames registered with [`CodeBuilder::frame`];
    /// set the version before calling [`code`](Self::code).
    pub version: (u16, u16),
    pub access: u16,
    pub this_class: String,
    /// `None` only for `java/lang/Object`.
    pub super_class: Option<String>,
    pub interfaces: Vec<String>,
    pub fields: Vec<Field>,
    pub methods: Vec<Method>,
    pub source_file: Option<String>,
    pub signature: Option<String>,
    pub inner_classes: Vec<InnerClass>,
    pub enclosing_method: Option<EnclosingMethod>,
    pub visible_annotations: Vec<Annotation>,
    pub invisible_annotations: Vec<Annotation>,
    /// Holds the entries referenced by finished [`Code`] bodies.
    pool: ConstantPool,
}

impl ClassFile {
    pub fn new(access: u16, this_class: &str, super_class: Option<&str>) -> Self {
        ClassFile {
            version: (49, 0),
            access,
            this_class: this_class.into(),
            super_class: super_class.map(Into::into),
            interfaces: Vec::new(),
            fields: Vec::new(),
            methods: Vec::new(),
            source_file: None,
            signature: None,
            inner_classes: Vec::new(),
            enclosing_method: None,
            visible_annotations: Vec::new(),
            invisible_annotations: Vec::new(),
            pool: ConstantPool::default(),
        }
    }

    /// Start a method body for the current [`version`](Self::version). The
    /// resulting [`Code`] must be attached to a method of this class.
    pub fn code(&mut self) -> CodeBuilder<'_> {
        CodeBuilder::new(&mut self.pool, self.version.0)
    }

    /// Where the class's constant pool is now, for [`Self::rollback`].
    pub(crate) fn mark(&self) -> pool::Mark {
        self.pool.mark()
    }

    /// Forgets the constants added since `mark`, as when a method whose code was being built
    /// is dropped.
    pub(crate) fn rollback(&mut self, mark: pool::Mark) {
        self.pool.rollback(mark);
    }

    /// Serialize the class file, building the constant pool.
    pub fn to_bytes(&self) -> Result<Vec<u8>> {
        let mut pool = self.pool.clone();
        let mut w = Writer {
            pool: &mut pool,
            out: Vec::new(),
        };
        w.u16(self.access);
        let this = w.pool.class(&self.this_class);
        w.u16(this);
        let sup = self.super_class.as_deref().map_or(0, |s| w.pool.class(s));
        w.u16(sup);
        w.len16(self.interfaces.len(), "interfaces")?;
        for i in &self.interfaces {
            let c = w.pool.class(i);
            w.u16(c);
        }
        w.len16(self.fields.len(), "fields")?;
        for f in &self.fields {
            w.field(f)?;
        }
        w.len16(self.methods.len(), "methods")?;
        for m in &self.methods {
            w.method(m, self.version.0)?;
        }
        w.class_attributes(self)?;
        let body = w.out;
        pool.check()?;

        let mut out = Vec::with_capacity(body.len() + 1024);
        out.extend_from_slice(&0xCAFEBABEu32.to_be_bytes());
        out.extend_from_slice(&self.version.1.to_be_bytes());
        out.extend_from_slice(&self.version.0.to_be_bytes());
        pool.write(&mut out);
        out.extend_from_slice(&body);
        Ok(out)
    }
}

/// Serializes the parts after the constant pool, interning as it goes.
struct Writer<'a> {
    pool: &'a mut ConstantPool,
    out: Vec<u8>,
}

impl Writer<'_> {
    fn u8(&mut self, v: u8) {
        self.out.push(v);
    }

    fn u16(&mut self, v: u16) {
        self.out.extend_from_slice(&v.to_be_bytes());
    }

    fn u32(&mut self, v: u32) {
        self.out.extend_from_slice(&v.to_be_bytes());
    }

    fn len16(&mut self, n: usize, what: &str) -> Result<()> {
        let n = u16::try_from(n).map_err(|_| Error(format!("{n} {what} exceed 65535")))?;
        self.u16(n);
        Ok(())
    }

    fn utf8(&mut self, s: &str) {
        let i = self.pool.utf8(s);
        self.u16(i);
    }

    /// Write an attribute: name, then a body produced by `body` with its length.
    fn attr(&mut self, name: &str, body: impl FnOnce(&mut Self) -> Result<()>) -> Result<()> {
        self.utf8(name);
        let len_at = self.out.len();
        self.u32(0);
        body(self)?;
        let len = u32::try_from(self.out.len() - len_at - 4)
            .map_err(|_| Error(format!("{name} attribute too long")))?;
        self.out[len_at..len_at + 4].copy_from_slice(&len.to_be_bytes());
        Ok(())
    }

    fn signature(&mut self, sig: &Option<String>) -> Result<()> {
        match sig {
            Some(s) => self.attr("Signature", |w| {
                w.utf8(s);
                Ok(())
            }),
            None => Ok(()),
        }
    }

    fn annotations(&mut self, visible: &[Annotation], invisible: &[Annotation]) -> Result<()> {
        for (name, list) in [
            ("RuntimeVisibleAnnotations", visible),
            ("RuntimeInvisibleAnnotations", invisible),
        ] {
            if !list.is_empty() {
                self.attr(name, |w| w.annotation_list(list))?;
            }
        }
        Ok(())
    }

    fn annotation_list(&mut self, list: &[Annotation]) -> Result<()> {
        self.len16(list.len(), "annotations")?;
        list.iter().try_for_each(|a| self.annotation(a))
    }

    fn annotation(&mut self, a: &Annotation) -> Result<()> {
        self.utf8(&a.type_desc);
        self.len16(a.elements.len(), "annotation elements")?;
        for (name, v) in &a.elements {
            self.utf8(name);
            self.element_value(v)?;
        }
        Ok(())
    }

    fn element_value(&mut self, v: &ElementValue) -> Result<()> {
        let (tag, idx) = match v {
            ElementValue::Byte(x) => (b'B', self.pool.integer(*x as i32)),
            ElementValue::Char(x) => (b'C', self.pool.integer(*x as i32)),
            ElementValue::Short(x) => (b'S', self.pool.integer(*x as i32)),
            ElementValue::Int(x) => (b'I', self.pool.integer(*x)),
            ElementValue::Boolean(x) => (b'Z', self.pool.integer(*x as i32)),
            ElementValue::Long(x) => (b'J', self.pool.long(*x)),
            ElementValue::Float(x) => (b'F', self.pool.float(*x)),
            ElementValue::Double(x) => (b'D', self.pool.double(*x)),
            ElementValue::String(s) => (b's', self.pool.utf8_bytes(s.as_bytes())),
            ElementValue::Class(d) => (b'c', self.pool.utf8(d)),
            ElementValue::Enum { type_desc, name } => {
                self.u8(b'e');
                self.utf8(type_desc);
                self.utf8(name);
                return Ok(());
            }
            ElementValue::Annotation(a) => {
                self.u8(b'@');
                return self.annotation(a);
            }
            ElementValue::Array(vs) => {
                self.u8(b'[');
                self.len16(vs.len(), "array elements")?;
                return vs.iter().try_for_each(|v| self.element_value(v));
            }
        };
        self.u8(tag);
        self.u16(idx);
        Ok(())
    }

    fn attr_count(&mut self, n: usize) -> Result<()> {
        self.len16(n, "attributes")
    }

    fn field(&mut self, f: &Field) -> Result<()> {
        self.u16(f.access);
        self.utf8(&f.name);
        self.utf8(&f.descriptor);
        let n = f.constant_value.is_some() as usize
            + f.signature.is_some() as usize
            + !f.visible_annotations.is_empty() as usize
            + !f.invisible_annotations.is_empty() as usize;
        self.attr_count(n)?;
        if let Some(c) = &f.constant_value {
            if matches!(c, Constant::Class(_)) {
                return Err(Error(format!(
                    "field {}: class constant as ConstantValue",
                    f.name
                )));
            }
            self.attr("ConstantValue", |w| {
                let i = w.pool.constant(c);
                w.u16(i);
                Ok(())
            })?;
        }
        self.signature(&f.signature)?;
        self.annotations(&f.visible_annotations, &f.invisible_annotations)
    }

    fn method(&mut self, m: &Method, major: u16) -> Result<()> {
        if major >= 50 && m.code.as_ref().is_some_and(|c| c.stack_map.is_none()) {
            return Err(Error(format!(
                "method {}: code built without frames for class version {major}",
                m.name
            )));
        }
        self.u16(m.access);
        self.utf8(&m.name);
        self.utf8(&m.descriptor);
        let n = m.code.is_some() as usize
            + !m.exceptions.is_empty() as usize
            + m.signature.is_some() as usize
            + !m.visible_annotations.is_empty() as usize
            + !m.invisible_annotations.is_empty() as usize
            + !m.visible_parameter_annotations.is_empty() as usize
            + m.annotation_default.is_some() as usize;
        self.attr_count(n)?;
        if let Some(code) = &m.code {
            self.attr("Code", |w| {
                w.u16(code.max_stack);
                w.u16(code.max_locals);
                w.u32(code.bytes.len() as u32);
                w.out.extend_from_slice(&code.bytes);
                w.len16(code.exception_table.len(), "exception handlers")?;
                for e in &code.exception_table {
                    e.iter().for_each(|&v| w.u16(v));
                }
                match code.stack_map.as_deref() {
                    Some(table) if !table.is_empty() => {
                        w.attr_count(1)?;
                        w.attr("StackMapTable", |w| {
                            w.out.extend_from_slice(table);
                            Ok(())
                        })
                    }
                    _ => w.attr_count(0),
                }
            })?;
        }
        if !m.exceptions.is_empty() {
            self.attr("Exceptions", |w| {
                w.len16(m.exceptions.len(), "exceptions")?;
                for e in &m.exceptions {
                    let c = w.pool.class(e);
                    w.u16(c);
                }
                Ok(())
            })?;
        }
        self.signature(&m.signature)?;
        self.annotations(&m.visible_annotations, &m.invisible_annotations)?;
        if !m.visible_parameter_annotations.is_empty() {
            let params = &m.visible_parameter_annotations;
            let count = u8::try_from(params.len())
                .map_err(|_| Error(format!("method {}: more than 255 parameters", m.name)))?;
            self.attr("RuntimeVisibleParameterAnnotations", |w| {
                w.u8(count);
                params.iter().try_for_each(|list| w.annotation_list(list))
            })?;
        }
        if let Some(v) = &m.annotation_default {
            self.attr("AnnotationDefault", |w| w.element_value(v))?;
        }
        Ok(())
    }

    fn class_attributes(&mut self, cf: &ClassFile) -> Result<()> {
        let n = cf.source_file.is_some() as usize
            + cf.signature.is_some() as usize
            + !cf.inner_classes.is_empty() as usize
            + cf.enclosing_method.is_some() as usize
            + !cf.visible_annotations.is_empty() as usize
            + !cf.invisible_annotations.is_empty() as usize
            + !self.pool.bootstrap_methods().is_empty() as usize;
        self.attr_count(n)?;
        if !self.pool.bootstrap_methods().is_empty() {
            self.attr("BootstrapMethods", |w| {
                let table = w.pool.bootstrap_methods();
                let out = &mut w.out;
                out.extend_from_slice(&(table.len() as u16).to_be_bytes());
                for (bsm, args) in table {
                    out.extend_from_slice(&bsm.to_be_bytes());
                    out.extend_from_slice(&(args.len() as u16).to_be_bytes());
                    args.iter()
                        .for_each(|a| out.extend_from_slice(&a.to_be_bytes()));
                }
                Ok(())
            })?;
        }
        if let Some(s) = &cf.source_file {
            self.attr("SourceFile", |w| {
                w.utf8(s);
                Ok(())
            })?;
        }
        self.signature(&cf.signature)?;
        if !cf.inner_classes.is_empty() {
            self.attr("InnerClasses", |w| {
                w.len16(cf.inner_classes.len(), "inner classes")?;
                for ic in &cf.inner_classes {
                    let inner = w.pool.class(&ic.inner);
                    let outer = ic.outer.as_deref().map_or(0, |o| w.pool.class(o));
                    let name = ic.name.as_deref().map_or(0, |n| w.pool.utf8(n));
                    w.u16(inner);
                    w.u16(outer);
                    w.u16(name);
                    w.u16(ic.access);
                }
                Ok(())
            })?;
        }
        if let Some(em) = &cf.enclosing_method {
            self.attr("EnclosingMethod", |w| {
                let c = w.pool.class(&em.class);
                let nt = em
                    .method
                    .as_ref()
                    .map_or(0, |(n, d)| w.pool.name_and_type(n, d));
                w.u16(c);
                w.u16(nt);
                Ok(())
            })?;
        }
        self.annotations(&cf.visible_annotations, &cf.invisible_annotations)
    }
}
