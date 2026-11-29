//! JVM locals and stack map frames: the (register, category) slot map, and frame
//! locals built from inferred register types (JVMS §4.7.4, §4.10.1).
//!
//! Frames are registered after the whole method is emitted, once the slot map is final.
//! A slot whose register is not valid in its category is `Top`; a valid one gets
//! the verification type of its category, or of its reference type for refs.

use std::borrow::Cow;

use super::outline::StubFrame;
use super::{Emitted, Gen};
use crate::class::{Label, VType};
use crate::desc::internal;
use crate::dex::{Addr, Insn};
use crate::translate::types::{DOUBLE, FLOAT, INT, LONG, RefType, RegType, TypeId, WIDE};
use crate::{Error, Result};

/// Register count a value of category `cat` occupies, and JVM slots it takes.
pub(super) fn width(cat: u8) -> u16 {
    if cat & WIDE != 0 { 2 } else { 1 }
}

/// JVM local slots: one per (dex register, category), assigned on first use.
#[derive(Clone)]
pub(super) struct Locals {
    /// `reg * 5 + category bit index`; `u16::MAX` = unassigned.
    slots: Vec<u16>,
    next: u32,
}

impl Locals {
    pub(super) fn new(registers: usize) -> Self {
        Locals {
            slots: vec![u16::MAX; registers * 5],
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

    /// Slots assigned so far: the next free one.
    pub(super) fn len(&self) -> u16 {
        self.next as u16
    }

    /// Assigns a slot outside the (register, category) map.
    pub(super) fn extra(&mut self) -> u16 {
        self.next += 1;
        self.next as u16 - 1
    }

    pub(super) fn max(&self) -> Result<u16> {
        u16::try_from(self.next)
            .ok()
            .filter(|&n| n < u16::MAX)
            .ok_or_else(|| Error(format!("{} local slots exceed the JVM limit", self.next)))
    }
}

/// Internal name of a split part's carrier array (see [`super::split`]).
pub(super) const CARRIER: &str = "[Ljava/lang/Object;";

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

    /// Keeps only the slots `keep` marks (the rest become `Top`), and declares `carrier`
    /// an `Object[]`.
    pub(super) fn only(&mut self, keep: &[bool], carrier: u16) {
        self.only_where(|k| keep.get(k).copied().unwrap_or(false), carrier);
    }

    /// [`Self::only`] with the kept slots given by `keep`.
    pub(super) fn only_where(&mut self, keep: impl Fn(usize) -> bool, carrier: u16) {
        for k in 0..self.locals.len() {
            if !keep(k) {
                self.put(k, VType::Top);
            }
        }
        self.put_object(carrier as usize, CARRIER);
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

impl Gen<'_, '_> {
    /// Registers every frame the type checker needs, now that the slot map is final.
    ///
    /// A label of an instruction that emitted nothing is bound at the next one that
    /// did, so a frame needed there is that instruction's (code-free instructions
    /// only drop values or, for `move-exception`, mirror the trampoline's store).
    ///
    /// `also` lists more instructions that need one, and stubs added by
    /// [`super::outline`] get theirs.
    pub(super) fn frames(
        &mut self,
        emitted: &[Emitted],
        cond_frames: bool,
        buf: &mut FrameBuf,
        also: &[usize],
    ) {
        use Insn::*;
        let n = self.insns.len();
        let mut need = vec![false; n];
        for &i in also {
            if let Some(x) = need.get_mut(i) {
                *x = true;
            }
        }
        for i in 0..n {
            if matches!(emitted[i], Emitted::Nothing | Emitted::Outlined) {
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
            if pending && !matches!(emitted[i], Emitted::Nothing | Emitted::Outlined) {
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
        for k in 0..self.stub_frames.len() {
            let (at, kind) = self.stub_frames[k];
            let i = match kind {
                StubFrame::Insn(i) | StubFrame::Bare(i) | StubFrame::Carrier(i) => i,
                StubFrame::Exit(x, ..) => x,
            };
            if !self.fill_frame(buf, at, i) {
                continue;
            }
            match (kind, self.helper, self.carrier, self.outline) {
                (StubFrame::Bare(_), Some(cs), _, _) => buf.only(&[], cs),
                (StubFrame::Carrier(_), _, Some((_, cs)), _) => buf.only(&[], cs),
                (StubFrame::Exit(_, r, k), _, Some((_, cs)), Some(caller)) => {
                    if let Some(sync) = &caller.sync {
                        buf.only_where(|s| sync.landing_local(r, k, s), cs);
                    }
                }
                _ => {}
            }
            self.c.frame(at, &buf.locals, &[]);
        }
    }

    /// Registers at `at` the locals of instruction `i`'s pre-frame, and `stack`.
    fn frame_at(&mut self, buf: &mut FrameBuf, at: Label, i: usize, stack: &[VType]) {
        if self.fill_frame(buf, at, i) {
            self.c.frame(at, &buf.locals, stack);
        }
    }

    /// Fills `buf` with the frame locals of instruction `i` (for a frame at `at`), if it
    /// is reached: only the touched slots and the carrier where code has one.
    fn fill_frame(&mut self, buf: &mut FrameBuf, at: Label, i: usize) -> bool {
        let Some(regs) = self.types.frame(i) else {
            return false; // Not reached, so not emitted: the writer reports the gap.
        };
        let (dex, types, news) = (self.dex, self.types, &self.news);
        let uninit = |a: Addr| match news.binary_search_by_key(&a, |x| x.0) {
            Ok(k) => news[k].1,
            Err(_) => at, // The writer rejects it: not at a `new`.
        };
        buf.fill(&self.locals, regs, |t| types.desc(dex, t), uninit);
        if let Some((keep, carrier)) = self.carrier {
            match self.outline.and_then(|c| c.sync.as_ref()) {
                Some(sync) => buf.only_where(|s| sync.local(i, s), carrier),
                None => buf.only(keep, carrier),
            }
        }
        true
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
    fn constructor_keeps_uninitialized_this_when_the_receiver_register_is_reused() {
        // R8 output: a `synchronized` block inlined before the super call, whose handler
        // reuses the receiver register for the exception. The JVM keeps flagThisUninit on
        // the handler path, so the merged frame needs `this` in some local.
        use crate::dex::{ClassDef, Code, DexBuilder, Field, Method, Try, access};
        let mut b = DexBuilder::default();
        let obj = "Ljava/lang/Object;";
        let lock = b.field("LT;", obj, "lock");
        let count = b.field("LT;", "I", "count");
        let n = b.field("LT;", "I", "n");
        let obj_init = b.method(obj, "<init>", &[], "V");
        let t_init = b.method("LT;", "<init>", &[], "V");
        let println = b.method("Ljava/io/PrintStream;", "println", &["I"], "V");
        let out = b.field("Ljava/lang/System;", "Ljava/io/PrintStream;", "out");
        let main = b.method("LMain;", "main", &["[Ljava/lang/String;"], "V");
        let (obj_ty, t_ty) = (b.t(obj), b.t("LT;"));
        let ctor = vec![
            0x0062,
            lock as u16, // 0000 sget-object v0, T.lock
            0x001d,      // 0002 monitor-enter v0
            0x0160,
            count as u16, // 0003 sget v1, T.count
            0x01d8,
            0x0101, // 0005 add-int/lit8 v1, v1, 1
            0x0167,
            count as u16, // 0007 sput v1, T.count
            0x001e,       // 0009 monitor-exit v0
            0x1070,
            obj_init as u16,
            0x0002, // 000a invoke-direct {v2}, Object.<init>()V
            0x2159,
            n as u16, // 000d iput v1, v2, T.n
            0x000e,   // 000f return-void
            0x020d,   // 0010 move-exception v2
            0x001e,   // 0011 monitor-exit v0
            0x0227,   // 0012 throw v2
        ];
        let main_insns = vec![
            0x0022,
            obj_ty as u16, // new-instance v0, Object
            0x1070,
            obj_init as u16,
            0x0000, // invoke-direct {v0}, Object.<init>()V
            0x0069,
            lock as u16, // sput-object v0, T.lock
            0x0022,
            t_ty as u16, // new-instance v0, T
            0x1070,
            t_init as u16,
            0x0000, // invoke-direct {v0}, T.<init>()V
            0x0022,
            t_ty as u16, // new-instance v0, T
            0x1070,
            t_init as u16,
            0x0000, // invoke-direct {v0}, T.<init>()V
            0x0052,
            n as u16, // iget v0, v0, T.n
            0x0162,
            out as u16, // sget-object v1, System.out
            0x206e,
            println as u16,
            0x0001, // invoke-virtual {v1, v0}, PrintStream.println(I)
            0x000e, // return-void
        ];
        let code = |registers, ins, insns, tries| {
            Some(Code {
                registers,
                ins,
                outs: 2,
                insns,
                tries,
            })
        };
        let field = |field, static_| Field {
            field,
            access: access::PUBLIC | if static_ { access::STATIC } else { 0 },
            ..Field::default()
        };
        let t_def = ClassDef {
            ty: t_ty,
            access: access::PUBLIC,
            superclass: Some(obj_ty),
            static_fields: vec![field(lock, true), field(count, true)],
            instance_fields: vec![field(n, false)],
            direct_methods: vec![Method {
                method: t_init,
                access: access::PUBLIC,
                code: code(
                    3,
                    1,
                    ctor,
                    vec![Try {
                        start: 3,
                        end: 9,
                        catches: Vec::new(),
                        catch_all: Some(0x10),
                    }],
                ),
                ..Method::default()
            }],
            ..ClassDef::default()
        };
        let main_def = ClassDef {
            ty: b.t("LMain;"),
            access: access::PUBLIC,
            superclass: Some(obj_ty),
            direct_methods: vec![Method {
                method: main,
                access: access::PUBLIC | access::STATIC,
                code: code(3, 1, main_insns, Vec::new()),
                ..Method::default()
            }],
            ..ClassDef::default()
        };
        b.0.classes = vec![t_def, main_def];
        let out = crate::translate::run_on_jvm(
            std::slice::from_ref(&b.0),
            &crate::translate::NoClassInfo,
            "uninit_this_reused",
            "Main",
        );
        assert_eq!(out, "2\n");
    }
}
