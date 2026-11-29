//! Constant pool builder (JVMS §4.4) plus the bootstrap method table it
//! references (`BootstrapMethods`, §4.7.23). Entries are deduplicated.

use std::collections::HashMap;

use super::mutf8::JStr;
use super::{BootstrapArg, Constant, HandleKind, MethodHandle};
use crate::{Error, Result};

/// A pool entry. `Utf8` bytes live in [`ConstantPool::utf8_data`] so that
/// entries stay small and lookups can compare borrowed bytes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Entry {
    /// Byte range `start..start + len` of `utf8_data`.
    Utf8 {
        start: u32,
        len: u16,
    },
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
    /// Entries in pool order, each with its pool index.
    entries: Vec<(Entry, u16)>,
    utf8_data: Vec<u8>,
    /// Open-addressed hash index over `entries`: position + 1, 0 when empty.
    /// Its length is a power of two, kept at least twice `entries.len()`.
    slots: Vec<u32>,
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
            utf8_data: Vec::new(),
            slots: vec![0; 64],
            next: 1,
            error: None,
            bootstrap: Vec::new(),
            bootstrap_index: HashMap::new(),
        }
    }
}

/// A point in a pool's history: see [`ConstantPool::mark`].
#[derive(Debug, Clone, Copy)]
pub(crate) struct Mark {
    entries: usize,
    utf8: usize,
    next: u32,
    bootstrap: usize,
    failed: bool,
}

/// What a lookup is for: a `Utf8` entry by its bytes, or any other entry.
#[derive(Clone, Copy)]
enum Key<'a> {
    Utf8(&'a [u8]),
    Other(Entry),
}

const FX: u64 = 0x51_7c_c1_b7_27_22_0a_95;

/// FxHash-style mixing step: fast and good enough for an in-memory index.
fn mix(h: u64, w: u64) -> u64 {
    (h.rotate_left(5) ^ w).wrapping_mul(FX)
}

fn hash_bytes(b: &[u8]) -> u64 {
    let mut h = mix(0, b.len() as u64);
    let (chunks, rest) = b.as_chunks::<8>();
    for c in chunks {
        h = mix(h, u64::from_le_bytes(*c));
    }
    let mut tail = [0u8; 8];
    tail[..rest.len()].copy_from_slice(rest);
    mix(h, u64::from_le_bytes(tail))
}

fn hash_entry(e: Entry) -> u64 {
    let (tag, a, b): (u64, u64, u64) = match e {
        Entry::Utf8 { .. } => unreachable!("Utf8 entries hash by their bytes"),
        Entry::Integer(v) => (3, v as u32 as u64, 0),
        Entry::Float(v) => (4, v as u64, 0),
        Entry::Long(v) => (5, v as u64, 0),
        Entry::Double(v) => (6, v, 0),
        Entry::Class(n) => (7, n as u64, 0),
        Entry::String(n) => (8, n as u64, 0),
        Entry::Fieldref(x, y) => (9, x as u64, y as u64),
        Entry::Methodref(x, y) => (10, x as u64, y as u64),
        Entry::InterfaceMethodref(x, y) => (11, x as u64, y as u64),
        Entry::NameAndType(x, y) => (12, x as u64, y as u64),
        Entry::MethodHandle(x, y) => (15, x as u64, y as u64),
        Entry::MethodType(n) => (16, n as u64, 0),
        Entry::InvokeDynamic(x, y) => (18, x as u64, y as u64),
    };
    mix(mix(mix(tag, a), b), 0)
}

impl Key<'_> {
    fn hash(self) -> u64 {
        match self {
            Key::Utf8(b) => hash_bytes(b),
            Key::Other(e) => hash_entry(e),
        }
    }
}

/// Whether `s` is all ASCII without NUL, so its MUTF-8 bytes are its UTF-8 bytes.
fn is_plain_ascii(s: &str) -> bool {
    s.bytes().all(|b| b.wrapping_sub(1) < 0x7F)
}

impl ConstantPool {
    fn matches(&self, pos: usize, key: Key) -> bool {
        match (self.entries[pos].0, key) {
            (Entry::Utf8 { start, len }, Key::Utf8(b)) => {
                &self.utf8_data[start as usize..start as usize + len as usize] == b
            }
            (e, Key::Other(k)) => e == k,
            _ => false,
        }
    }

    fn add(&mut self, e: Entry) -> u16 {
        self.intern(Key::Other(e))
    }

    /// The pool index of `key`, adding it if new. Hashes `key` once.
    fn intern(&mut self, key: Key) -> u16 {
        let mask = self.slots.len() - 1;
        let mut s = key.hash() as usize & mask;
        loop {
            match self.slots[s] {
                0 => break,
                p if self.matches(p as usize - 1, key) => return self.entries[p as usize - 1].1,
                _ => s = (s + 1) & mask,
            }
        }
        let width = if matches!(key, Key::Other(Entry::Long(_) | Entry::Double(_))) {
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
        let e = match key {
            Key::Utf8(b) => {
                let start = self.utf8_data.len() as u32;
                self.utf8_data.extend_from_slice(b);
                Entry::Utf8 {
                    start,
                    len: b.len() as u16,
                }
            }
            Key::Other(e) => e,
        };
        self.entries.push((e, i));
        self.slots[s] = self.entries.len() as u32;
        if self.entries.len() * 2 > self.slots.len() {
            self.grow();
        }
        i
    }

    /// Doubles the hash index and reinserts every entry.
    fn grow(&mut self) {
        self.reindex(self.slots.len() * 2);
    }

    /// Rebuilds the hash index with `len` slots (a power of two) over the entries.
    fn reindex(&mut self, len: usize) {
        let mut slots = vec![0u32; len];
        let mask = slots.len() - 1;
        for (p, &(e, _)) in self.entries.iter().enumerate() {
            let h = match e {
                Entry::Utf8 { start, len } => {
                    hash_bytes(&self.utf8_data[start as usize..start as usize + len as usize])
                }
                e => hash_entry(e),
            };
            let mut s = h as usize & mask;
            while slots[s] != 0 {
                s = (s + 1) & mask;
            }
            slots[s] = p as u32 + 1;
        }
        self.slots = slots;
    }

    /// Where the pool is now, for [`Self::rollback`].
    pub(crate) fn mark(&self) -> Mark {
        Mark {
            entries: self.entries.len(),
            utf8: self.utf8_data.len(),
            next: self.next,
            bootstrap: self.bootstrap.len(),
            failed: self.error.is_some(),
        }
    }

    /// Drops what was added since `mark`, and an error hit since: the pool is as it was
    /// then. Code built since then must not be written.
    pub(crate) fn rollback(&mut self, mark: Mark) {
        self.entries.truncate(mark.entries);
        self.utf8_data.truncate(mark.utf8);
        self.next = mark.next;
        self.bootstrap.truncate(mark.bootstrap);
        self.bootstrap_index
            .retain(|_, &mut b| usize::from(b) < mark.bootstrap);
        if !mark.failed {
            self.error = None;
        }
        self.reindex(self.slots.len());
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
        self.intern(Key::Utf8(b))
    }

    pub(crate) fn utf8(&mut self, s: &str) -> u16 {
        if is_plain_ascii(s) {
            self.utf8_bytes(s.as_bytes())
        } else {
            self.utf8_bytes(&super::mutf8::encode(s))
        }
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
        for (e, _) in &self.entries {
            match *e {
                Entry::Utf8 { start, len } => {
                    out.push(1);
                    out.extend_from_slice(&len.to_be_bytes());
                    out.extend_from_slice(
                        &self.utf8_data[start as usize..start as usize + len as usize],
                    );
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
                Entry::Fieldref(a, b) => write2(out, 9, a, b),
                Entry::Methodref(a, b) => write2(out, 10, a, b),
                Entry::InterfaceMethodref(a, b) => write2(out, 11, a, b),
                Entry::NameAndType(a, b) => write2(out, 12, a, b),
                Entry::MethodHandle(k, r) => {
                    out.push(15);
                    out.push(k);
                    out.extend_from_slice(&r.to_be_bytes());
                }
                Entry::MethodType(d) => {
                    out.push(16);
                    out.extend_from_slice(&d.to_be_bytes());
                }
                Entry::InvokeDynamic(b, nt) => write2(out, 18, b, nt),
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
    fn rollback_forgets_entries_and_errors_since_the_mark() {
        let mut p = ConstantPool::default();
        let a = p.utf8("a");
        let mark = p.mark();
        let b = p.utf8("b");
        p.utf8_bytes(&[b'x'; 0x10000]);
        assert!(p.check().is_err());
        p.rollback(mark);
        assert!(p.check().is_ok());
        assert_eq!(p.utf8("a"), a);
        // "b" is new again, at the index it had.
        assert_eq!(p.utf8("c"), b);
        assert_eq!(p.utf8("b"), b + 1);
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
    fn utf8_encodes_only_when_needed() {
        let mut p = ConstantPool::default();
        assert_eq!(p.utf8("é"), p.utf8_bytes("é".as_bytes()));
        let nul = p.utf8("a\0");
        assert_ne!(nul, p.utf8_bytes(b"a\0"));
        assert_eq!(nul, p.utf8_bytes(&[b'a', 0xC0, 0x80]));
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
