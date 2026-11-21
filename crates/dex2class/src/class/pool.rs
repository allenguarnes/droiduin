//! Constant pool builder (JVMS §4.4) plus the bootstrap method table it
//! references (`BootstrapMethods`, §4.7.23). Entries are deduplicated.

use std::collections::HashMap;

use super::mutf8::JStr;
use super::{BootstrapArg, Constant, HandleKind, MethodHandle};
use crate::{Error, Result};

#[derive(Debug, Clone, PartialEq, Eq, Hash)]
enum Entry {
    Utf8(Vec<u8>),
    Integer(i32),
    Float(u32),
    Long(i64),
    Double(u64),
    Class(u16),
    String(u16),
    Fieldref(u16, u16),
    Methodref(u16, u16),
    InterfaceMethodref(u16, u16),
    NameAndType(u16, u16),
    MethodHandle(u8, u16),
    MethodType(u16),
    InvokeDynamic(u16, u16),
}

#[derive(Debug, Clone)]
pub(crate) struct ConstantPool {
    entries: Vec<Entry>,
    index: HashMap<Entry, u16>,
    /// Next free index (index 0 is unused; long/double take two slots).
    next: u32,
    /// First error hit while interning; reported by `check`.
    error: Option<Error>,
    /// `BootstrapMethods` entries: method handle index and static argument indices.
    bootstrap: Vec<(u16, Vec<u16>)>,
    bootstrap_index: HashMap<(u16, Vec<u16>), u16>,
}

impl Default for ConstantPool {
    fn default() -> Self {
        ConstantPool {
            entries: Vec::new(),
            index: HashMap::new(),
            next: 1,
            error: None,
            bootstrap: Vec::new(),
            bootstrap_index: HashMap::new(),
        }
    }
}

impl ConstantPool {
    fn add(&mut self, e: Entry) -> u16 {
        if let Some(&i) = self.index.get(&e) {
            return i;
        }
        let width = if matches!(e, Entry::Long(_) | Entry::Double(_)) {
            2
        } else {
            1
        };
        // constant_pool_count is a u16 and equals the last index + 1.
        if self.next + width > 0xFFFF {
            self.fail("constant pool exceeds 65535 entries".into());
            return 0;
        }
        let i = self.next as u16;
        self.next += width;
        self.entries.push(e.clone());
        self.index.insert(e, i);
        i
    }

    fn fail(&mut self, msg: String) {
        if self.error.is_none() {
            self.error = Some(Error(msg));
        }
    }

    pub(crate) fn check(&self) -> Result<()> {
        match &self.error {
            Some(e) => Err(e.clone()),
            None => Ok(()),
        }
    }

    pub(crate) fn utf8_bytes(&mut self, b: &[u8]) -> u16 {
        if b.len() > 0xFFFF {
            self.fail(format!(
                "string constant of {} bytes exceeds 65535",
                b.len()
            ));
            return 0;
        }
        self.add(Entry::Utf8(b.to_vec()))
    }

    pub(crate) fn utf8(&mut self, s: &str) -> u16 {
        self.utf8_bytes(&super::mutf8::encode(s))
    }

    /// `CONSTANT_Class` from an internal name (`java/lang/Object`) or array descriptor (`[I`).
    pub(crate) fn class(&mut self, name: &str) -> u16 {
        let n = self.utf8(name);
        self.add(Entry::Class(n))
    }

    pub(crate) fn string(&mut self, s: &JStr) -> u16 {
        let n = self.utf8_bytes(s.as_bytes());
        self.add(Entry::String(n))
    }

    pub(crate) fn name_and_type(&mut self, name: &str, desc: &str) -> u16 {
        let n = self.utf8(name);
        let d = self.utf8(desc);
        self.add(Entry::NameAndType(n, d))
    }

    pub(crate) fn field_ref(&mut self, owner: &str, name: &str, desc: &str) -> u16 {
        let c = self.class(owner);
        let nt = self.name_and_type(name, desc);
        self.add(Entry::Fieldref(c, nt))
    }

    pub(crate) fn method_ref(
        &mut self,
        owner: &str,
        name: &str,
        desc: &str,
        interface: bool,
    ) -> u16 {
        let c = self.class(owner);
        let nt = self.name_and_type(name, desc);
        if interface {
            self.add(Entry::InterfaceMethodref(c, nt))
        } else {
            self.add(Entry::Methodref(c, nt))
        }
    }

    pub(crate) fn integer(&mut self, v: i32) -> u16 {
        self.add(Entry::Integer(v))
    }

    pub(crate) fn float(&mut self, v: f32) -> u16 {
        self.add(Entry::Float(v.to_bits()))
    }

    pub(crate) fn long(&mut self, v: i64) -> u16 {
        self.add(Entry::Long(v))
    }

    pub(crate) fn double(&mut self, v: f64) -> u16 {
        self.add(Entry::Double(v.to_bits()))
    }

    /// `CONSTANT_MethodHandle` (§4.4.8). `interface` selects `InterfaceMethodref`
    /// for the static/special kinds; `InvokeInterface` always uses it.
    pub(crate) fn method_handle(
        &mut self,
        kind: HandleKind,
        owner: &str,
        name: &str,
        desc: &str,
        interface: bool,
    ) -> u16 {
        let r = match kind {
            HandleKind::GetField
            | HandleKind::GetStatic
            | HandleKind::PutField
            | HandleKind::PutStatic => self.field_ref(owner, name, desc),
            HandleKind::InvokeVirtual | HandleKind::NewInvokeSpecial => {
                self.method_ref(owner, name, desc, false)
            }
            HandleKind::InvokeStatic | HandleKind::InvokeSpecial => {
                self.method_ref(owner, name, desc, interface)
            }
            HandleKind::InvokeInterface => self.method_ref(owner, name, desc, true),
        };
        self.add(Entry::MethodHandle(kind as u8, r))
    }

    pub(crate) fn handle(&mut self, h: &MethodHandle) -> u16 {
        self.method_handle(h.kind, &h.owner, &h.name, &h.desc, h.interface)
    }

    /// `CONSTANT_MethodType` (§4.4.9) from a method descriptor.
    pub(crate) fn method_type(&mut self, desc: &str) -> u16 {
        let d = self.utf8(desc);
        self.add(Entry::MethodType(d))
    }

    /// `CONSTANT_InvokeDynamic` (§4.4.10), adding its bootstrap method entry.
    pub(crate) fn invoke_dynamic(
        &mut self,
        name: &str,
        desc: &str,
        bootstrap: &MethodHandle,
        args: &[BootstrapArg],
    ) -> u16 {
        if args.len() > 0xFFFF {
            self.fail("more than 65535 bootstrap arguments".into());
            return 0;
        }
        let bsm = self.handle(bootstrap);
        let args: Vec<u16> = args
            .iter()
            .map(|a| match a {
                BootstrapArg::Const(c) => self.constant(c),
                BootstrapArg::MethodHandle(h) => self.handle(h),
                BootstrapArg::MethodType(d) => self.method_type(d),
            })
            .collect();
        let key = (bsm, args);
        let b = match self.bootstrap_index.get(&key) {
            Some(&b) => b,
            None => {
                let Ok(b) = u16::try_from(self.bootstrap.len()) else {
                    self.fail("more than 65535 bootstrap methods".into());
                    return 0;
                };
                self.bootstrap.push(key.clone());
                self.bootstrap_index.insert(key, b);
                b
            }
        };
        let nt = self.name_and_type(name, desc);
        self.add(Entry::InvokeDynamic(b, nt))
    }

    /// The `BootstrapMethods` table, empty when no `invokedynamic` was emitted.
    pub(crate) fn bootstrap_methods(&self) -> &[(u16, Vec<u16>)] {
        &self.bootstrap
    }

    /// The loadable constant entry for `c` (what `ldc` and `ConstantValue` reference).
    pub(crate) fn constant(&mut self, c: &Constant) -> u16 {
        match c {
            Constant::Int(v) => self.integer(*v),
            Constant::Float(v) => self.float(*v),
            Constant::Long(v) => self.long(*v),
            Constant::Double(v) => self.double(*v),
            Constant::String(s) => self.string(s),
            Constant::Class(n) => self.class(n),
        }
    }

    /// Serialize `constant_pool_count` followed by the entries.
    pub(crate) fn write(&self, out: &mut Vec<u8>) {
        out.extend_from_slice(&(self.next as u16).to_be_bytes());
        for e in &self.entries {
            match e {
                Entry::Utf8(b) => {
                    out.push(1);
                    out.extend_from_slice(&(b.len() as u16).to_be_bytes());
                    out.extend_from_slice(b);
                }
                Entry::Integer(v) => {
                    out.push(3);
                    out.extend_from_slice(&v.to_be_bytes());
                }
                Entry::Float(v) => {
                    out.push(4);
                    out.extend_from_slice(&v.to_be_bytes());
                }
                Entry::Long(v) => {
                    out.push(5);
                    out.extend_from_slice(&v.to_be_bytes());
                }
                Entry::Double(v) => {
                    out.push(6);
                    out.extend_from_slice(&v.to_be_bytes());
                }
                Entry::Class(n) => {
                    out.push(7);
                    out.extend_from_slice(&n.to_be_bytes());
                }
                Entry::String(n) => {
                    out.push(8);
                    out.extend_from_slice(&n.to_be_bytes());
                }
                Entry::Fieldref(a, b) => write2(out, 9, *a, *b),
                Entry::Methodref(a, b) => write2(out, 10, *a, *b),
                Entry::InterfaceMethodref(a, b) => write2(out, 11, *a, *b),
                Entry::NameAndType(a, b) => write2(out, 12, *a, *b),
                Entry::MethodHandle(k, r) => {
                    out.push(15);
                    out.push(*k);
                    out.extend_from_slice(&r.to_be_bytes());
                }
                Entry::MethodType(d) => {
                    out.push(16);
                    out.extend_from_slice(&d.to_be_bytes());
                }
                Entry::InvokeDynamic(b, nt) => write2(out, 18, *b, *nt),
            }
        }
    }
}

fn write2(out: &mut Vec<u8>, tag: u8, a: u16, b: u16) {
    out.push(tag);
    out.extend_from_slice(&a.to_be_bytes());
    out.extend_from_slice(&b.to_be_bytes());
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dedups_and_counts_wide_slots() {
        let mut p = ConstantPool::default();
        let a = p.method_ref("A", "m", "()V", false);
        assert_eq!(p.method_ref("A", "m", "()V", false), a);
        let l = p.long(7);
        let next = p.integer(1);
        assert_eq!(next, l + 2);
        assert_eq!(p.long(7), l);
    }

    #[test]
    fn dedups_bootstrap_methods() {
        let mut p = ConstantPool::default();
        let bsm = MethodHandle {
            kind: HandleKind::InvokeStatic,
            owner: "B".into(),
            name: "bsm".into(),
            desc: "()V".into(),
            interface: false,
        };
        let args = [BootstrapArg::Const(Constant::Int(1))];
        let a = p.invoke_dynamic("run", "()V", &bsm, &args);
        assert_eq!(p.invoke_dynamic("run", "()V", &bsm, &args), a);
        p.invoke_dynamic("other", "()V", &bsm, &args);
        assert_eq!(p.bootstrap_methods().len(), 1);
        p.invoke_dynamic("run", "()V", &bsm, &[]);
        assert_eq!(p.bootstrap_methods().len(), 2);
    }

    #[test]
    fn overflow_is_an_error() {
        let mut p = ConstantPool::default();
        for i in 0..70000 {
            p.integer(i);
        }
        assert!(p.check().is_err());
    }
}
