//! JVM locals and stack map frames: the (register, category) slot map, and frame
//! locals built from inferred register types (JVMS §4.7.4, §4.10.1).
//!
//! Frames are registered after the whole method is emitted, once the slot map is final.
//! A slot whose register is not valid in its category is `Top`; a valid one gets
//! the verification type of its category, or of its reference type for refs.

use std::borrow::Cow;

use super::{Emitted, Gen};
use crate::class::{Label, VType};
use crate::dex::{Addr, Insn};
use crate::translate::types::{DOUBLE, FLOAT, INT, LONG, RefType, RegType, TypeId, WIDE};
use crate::{Error, Result};

/// Register count a value of category `cat` occupies, and JVM slots it takes.
pub(super) fn width(cat: u8) -> u16 {
    if cat & WIDE != 0 { 2 } else { 1 }
}

/// `Lcom/Foo;` to `com/Foo`; array descriptors stay as they are (JVM class refs use them).
pub(super) fn internal(desc: &str) -> &str {
    desc.strip_prefix('L')
        .and_then(|d| d.strip_suffix(';'))
        .unwrap_or(desc)
}

/// JVM local slots: one per (dex register, category), assigned on first use.
pub(super) struct Locals {
    /// `reg * 5 + category bit index`; `u16::MAX` = unassigned.
    slots: Vec<u16>,
    next: u32,
}

impl Locals {
    pub(super) fn new(registers: u16) -> Self {
        Locals {
            slots: vec![u16::MAX; registers as usize * 5],
            next: 0,
        }
    }

    /// The slot of `r` in single category `cat`. Slots past 65535 wrap; [`Self::max`] reports them.
    pub(super) fn slot(&mut self, r: u16, cat: u8) -> u16 {
        let s = &mut self.slots[r as usize * 5 + cat.trailing_zeros() as usize];
        if *s == u16::MAX {
            *s = self.next as u16;
            self.next += width(cat) as u32;
        }
        *s
    }

    pub(super) fn max(&self) -> Result<u16> {
        u16::try_from(self.next)
            .ok()
            .filter(|&n| n < u16::MAX)
            .ok_or_else(|| Error(format!("{} local slots exceed the JVM limit", self.next)))
    }
}

/// Frame locals of one method at a time, reused across frames and methods.
///
/// `Object` names reuse their `String`s: a slot that stays a reference keeps its
/// buffer, and buffers of slots that stop being references go to `spare`. So a
/// frame allocates only when it holds more references than any frame before it.
#[derive(Default)]
pub(crate) struct FrameBuf {
    pub(super) locals: Vec<VType>,
    spare: Vec<String>,
}

impl FrameBuf {
    fn put(&mut self, k: usize, v: VType) {
        if let VType::Object(s) = std::mem::replace(&mut self.locals[k], v) {
            self.spare.push(s);
        }
    }

    fn put_object(&mut self, k: usize, name: &str) {
        if let VType::Object(s) = &mut self.locals[k] {
            s.clear();
            s.push_str(name);
            return;
        }
        let mut s = self.spare.pop().unwrap_or_default();
        s.clear();
        s.push_str(name);
        self.locals[k] = VType::Object(s);
    }

    /// Fills [`Self::locals`] (indexed by JVM slot) from register types `regs`.
    /// `desc` names a reference type; `uninit` is the label at the `new` of a
    /// `new-instance` address.
    pub(super) fn fill<'d>(
        &mut self,
        locals: &Locals,
        regs: &[RegType],
        desc: impl Fn(TypeId) -> Cow<'d, str>,
        uninit: impl Fn(Addr) -> Label,
    ) {
        let n = locals.next as usize;
        if self.locals.len() > n {
            for v in self.locals.drain(n..) {
                if let VType::Object(s) = v {
                    self.spare.push(s);
                }
            }
        }
        self.locals.resize(n, VType::Top);
        for (r, reg) in regs.iter().enumerate() {
            for (k, &s) in locals.slots[r * 5..r * 5 + 5].iter().enumerate() {
                if s == u16::MAX {
                    continue;
                }
                let (cat, s) = (1u8 << k, s as usize);
                if reg.cats & cat == 0 {
                    self.put(s, VType::Top);
                    if cat & WIDE != 0 {
                        self.put(s + 1, VType::Top);
                    }
                    continue;
                }
                let v = match cat {
                    INT => VType::Int,
                    FLOAT => VType::Float,
                    LONG => VType::Long,
                    DOUBLE => VType::Double,
                    _ => match reg.ref_type.unwrap_or(RefType::Unknown) {
                        RefType::Null => VType::Null,
                        RefType::UninitThis => VType::UninitializedThis,
                        RefType::Uninit(a) => VType::Uninitialized(uninit(a)),
                        RefType::Unknown => {
                            self.put_object(s, "java/lang/Object");
                            continue;
                        }
                        RefType::Known(t) => {
                            self.put_object(s, internal(&desc(t)));
                            continue;
                        }
                    },
                };
                self.put(s, v);
                if cat & WIDE != 0 {
                    self.put(s + 1, VType::Top);
                }
            }
        }
    }
}

/// The catch type a handler trampoline sees: the type of every try entry that
/// targets the handler when they agree, else `None` (`java/lang/Throwable`).
/// `entry` is `None` for a catch-all. `prev` is the result so far (`None` for the first entry).
pub(super) fn merge_catch(prev: Option<Option<u32>>, entry: Option<u32>) -> Option<u32> {
    match prev {
        None => entry,
        Some(p) if p == entry => p,
        Some(_) => None,
    }
}

impl Gen<'_, '_> {
    /// Registers every frame the type checker needs, now that the slot map is final.
    ///
    /// A label of an instruction that emitted nothing is bound at the next one that
    /// did, so a frame needed there is that instruction's (code-free instructions
    /// only drop values or, for `move-exception`, mirror the trampoline's store).
    pub(super) fn frames(&mut self, emitted: &[Emitted], cond_frames: bool, buf: &mut FrameBuf) {
        use Insn::*;
        let n = self.insns.len();
        let mut need = vec![false; n];
        for i in 0..n {
            if emitted[i] == Emitted::Nothing {
                continue;
            }
            let next = i + 1 < n;
            if next && emitted[i] == Emitted::Ends {
                need[i + 1] = true;
            }
            match &self.insns[i].1 {
                Goto { target } => need[self.at(*target)] = true,
                If { target, .. } | IfZ { target, .. } => {
                    need[self.at(*target)] = true;
                    if cond_frames && next {
                        need[i + 1] = true;
                    }
                }
                PackedSwitch { targets, .. } => {
                    for t in targets {
                        need[self.at(*t)] = true;
                    }
                }
                SparseSwitch { cases, .. } => {
                    for (_, t) in cases {
                        need[self.at(*t)] = true;
                    }
                }
                _ => {}
            }
        }
        for t in &self.tramps {
            need[t.handler] = true;
        }
        let mut pending = false;
        for i in 0..n {
            pending |= need[i];
            if pending && emitted[i] != Emitted::Nothing {
                pending = false;
                self.frame_at(buf, self.labels[i], i, &[]);
            }
        }
        for k in 0..self.tramps.len() {
            let t = self.tramps[k];
            let catch = match t.catch {
                Some(ty) => internal(&self.dex.type_desc(ty)).to_owned(),
                None => "java/lang/Throwable".to_owned(),
            };
            self.frame_at(buf, t.label, t.handler, &[VType::Object(catch)]);
        }
    }

    /// Registers at `at` the locals of instruction `i`'s pre-frame, and `stack`.
    fn frame_at(&mut self, buf: &mut FrameBuf, at: Label, i: usize, stack: &[VType]) {
        let Some(regs) = self.types.frame(i) else {
            return; // Not reached, so not emitted: the writer reports the gap.
        };
        let (dex, types, news) = (self.dex, self.types, &self.news);
        let uninit = |a: Addr| match news.binary_search_by_key(&a, |x| x.0) {
            Ok(k) => news[k].1,
            Err(_) => at, // The writer rejects it: not at a `new`.
        };
        buf.fill(&self.locals, regs, |t| types.desc(dex, t), uninit);
        self.c.frame(at, &buf.locals, stack);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::class::ClassFile;
    use crate::translate::types::REF;

    #[test]
    fn locals_one_slot_per_register_and_category() {
        // Static (JI)V with 5 registers: v2-v3 = long param, v4 = int param.
        let mut l = Locals::new(5);
        assert_eq!(l.slot(2, LONG), 0);
        assert_eq!(l.slot(4, INT), 2);
        // Other categories of a parameter register and other registers get fresh slots.
        assert_eq!(l.slot(4, FLOAT), 3);
        assert_eq!(l.slot(0, DOUBLE), 4);
        assert_eq!(l.slot(0, REF), 6);
        // Stable on reuse.
        assert_eq!(l.slot(2, LONG), 0);
        assert_eq!(l.slot(0, DOUBLE), 4);
        assert_eq!(l.max().unwrap(), 7);
    }

    #[test]
    fn frame_locals_by_slot() {
        let mut cf = ClassFile::new(0, "T", Some("java/lang/Object"));
        let new_at = cf.code().new_label();
        let mut l = Locals::new(4);
        l.slot(0, LONG); // 0-1
        l.slot(0, REF); // 2
        l.slot(1, INT); // 3
        l.slot(1, REF); // 4
        l.slot(2, REF); // 5
        l.slot(3, REF); // 6
        let reference = |t| RegType::reference(t);
        let regs = [
            RegType::prim(LONG),
            RegType {
                cats: INT | FLOAT | REF,
                ref_type: Some(RefType::Null),
            },
            reference(RefType::Known(TypeId(7))),
            reference(RefType::Uninit(0x10)),
        ];
        let desc = |t: TypeId| Cow::Owned(format!("Ld{};", t.0));
        let mut b = FrameBuf::default();
        b.fill(&l, &regs, desc, |a| {
            assert_eq!(a, 0x10);
            new_at
        });
        use VType::*;
        let o = |s: &str| Object(s.into());
        assert_eq!(
            b.locals,
            [Long, Top, Top, Int, Null, o("d7"), Uninitialized(new_at)]
        );
        // Reuse: a ref slot turning Unknown, another losing its value, the long dying.
        let regs = [
            RegType::default(),
            reference(RefType::Unknown),
            reference(RefType::UninitThis),
            RegType::default(),
        ];
        b.fill(&l, &regs, desc, |_| new_at);
        assert_eq!(
            b.locals,
            [
                Top,
                Top,
                Top,
                Top,
                o("java/lang/Object"),
                UninitializedThis,
                Top
            ]
        );
    }

    #[test]
    fn catch_type_shared_or_throwable() {
        let all = |es: &[Option<u32>]| {
            es.iter()
                .fold(None, |acc, &e| Some(merge_catch(acc, e)))
                .unwrap()
        };
        assert_eq!(all(&[Some(3)]), Some(3));
        assert_eq!(all(&[Some(3), Some(3)]), Some(3));
        assert_eq!(all(&[Some(3), Some(4)]), None);
        assert_eq!(all(&[Some(3), None]), None);
        assert_eq!(all(&[None]), None);
        // Mixed then agreeing again stays mixed.
        assert_eq!(all(&[Some(3), Some(4), Some(3)]), None);
    }
}
