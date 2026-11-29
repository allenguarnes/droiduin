//! Methods over the JVM's 64 KB code limit (JVMS §4.7.3 `code_length`), which dex does
//! not have: big static initializers that build constant tables or `fill-array-data`.
//!
//! The method is split into parts at instruction boundaries no control flow crosses: no
//! branch, switch or try block reaches across, and the boundary is no branch target or
//! handler ([`cuttable`]). The JVM operand stack is empty between dex instructions, so only
//! locals are live there. The first part stays the method; each part ends by calling the
//! next, a static synthetic method `<name>$d2c<k>`, and returning its result. Every part is
//! emitted with the whole method's slot map. A boundary must not hold an uninitialized
//! object (it cannot be passed) or split an invoke from its `move-result`. A part still too
//! long is split again.
//!
//! The values valid at a boundary reach the next part one of two ways:
//! - **Arguments**, when they fit the 255 parameter slots: every JVM local slot of the
//!   boundary's frame in slot order, so the next part's parameters land in the same slots.
//!   Slots that are `Top` there pass `0`; `null` ones are re-created in the callee, whose
//!   descriptor can only say `Object`.
//! - **A carrier**, an `Object[]` indexed by slot (primitives boxed), for frames with more
//!   (tables built from hundreds of live registers). A part entered through a carrier keeps
//!   it in a slot of its own, loads only the slots its code touches (found by emitting it
//!   once to record them) and declares only those in its frames; before calling on, it
//!   stores back only the slots it wrote. So each part's cost follows its own code, not the
//!   size of the frame.
//!
//! Static final fields stay assignable from the parts: class files below version 53 may
//! `putstatic` them from any method of their class.

use std::ops::Range;

use super::frames::{FrameBuf, Locals};
use super::{Body, Scope, jt};
use crate::Error;
use crate::class::{self, ClassFile, Code, CodeBuilder, JType, Method as JMethod, VType};
use crate::dex::{Addr, Insn, Try, access};
use crate::translate::types::{REF, RefType};

/// What the class writer reports for too long code.
pub(super) const TOO_LONG: &str = "exceeds 65535 bytes";
/// What [`emit_parts`] reports when no boundary can start a part.
pub(super) const UNSPLITTABLE: &str = "cannot be split:";

/// JVM limit on a static method's parameter slots (JVMS §4.3.3).
const MAX_PARAM_SLOTS: usize = 255;

/// Per instruction index `m`: whether a part can start at `m` as far as control flow goes.
/// No branch, switch or try block spans the boundary before `m` (a try also not ending
/// there: its JVM range would end at `m`'s label), and `m` is no branch target or handler,
/// so it is entered only by falling through from `m - 1`.
fn cuttable(insns: &[(Addr, Insn)], tries: &[Try]) -> Vec<bool> {
    let n = insns.len();
    let at = |a: Addr| insns.partition_point(|(x, _)| *x < a);
    // `spans[m]`: edges `(lo, hi)` with `lo < m <= hi`, as a difference array.
    let mut spans = vec![0i32; n + 2];
    let mut ok = vec![true; n];
    let mut edge = |i: usize, j: usize, ok: &mut [bool]| {
        if let Some(t) = ok.get_mut(j) {
            *t = false;
        }
        spans[i.min(j) + 1] += 1;
        spans[i.max(j) + 1] -= 1;
    };
    for (i, (_, insn)) in insns.iter().enumerate() {
        match insn {
            Insn::Goto { target } | Insn::If { target, .. } | Insn::IfZ { target, .. } => {
                edge(i, at(*target), &mut ok)
            }
            Insn::PackedSwitch { targets, .. } => {
                for t in targets {
                    edge(i, at(*t), &mut ok);
                }
            }
            Insn::SparseSwitch { cases, .. } => {
                for (_, t) in cases {
                    edge(i, at(*t), &mut ok);
                }
            }
            _ => {}
        }
    }
    for t in tries {
        let (a, b) = (at(t.start), at(t.end));
        let handlers = t.catches.iter().map(|c| c.1).chain(t.catch_all);
        for h in handlers {
            let h = at(h);
            edge(a, b.max(h), &mut ok);
            edge(a.min(h), h, &mut ok);
        }
    }
    let mut open = 0;
    for (m, o) in ok.iter_mut().enumerate() {
        open += spans[m];
        *o &= open == 0;
    }
    ok
}

/// Slots a part's code reads and writes, by slot.
#[derive(Default)]
pub(super) struct Touched {
    read: Vec<bool>,
    written: Vec<bool>,
    /// With `Some`, also each access as `(instruction, slot, write)`, the instruction
    /// being `at` (see [`super::outline`]).
    pub(super) log: Option<Vec<(u32, u16, bool)>>,
    pub(super) at: u32,
}

impl Touched {
    pub(super) fn mark(&mut self, slot: u16, write: bool) {
        if let Some(log) = &mut self.log {
            log.push((self.at, slot, write));
        }
        let v = if write {
            &mut self.written
        } else {
            &mut self.read
        };
        let s = slot as usize;
        if s >= v.len() {
            v.resize(s + 1, false);
        }
        v[s] = true;
    }

    pub(super) fn written(&self, slot: usize) -> bool {
        self.written.get(slot).copied().unwrap_or(false)
    }

    /// Slots read or written.
    pub(super) fn any(&self) -> Vec<bool> {
        let n = self.read.len().max(self.written.len());
        let at = |v: &[bool], k: usize| v.get(k).copied().unwrap_or(false);
        (0..n)
            .map(|k| at(&self.read, k) || at(&self.written, k))
            .collect()
    }
}

/// How a part receives the boundary's values.
enum Entry {
    /// As parameters in their slots; the listed slots hold `null`.
    Args { nulls: Vec<u16> },
    /// Through a carrier.
    Carrier {
        /// Slots to load from the carrier, with their types.
        load: Vec<(u16, VType)>,
        /// Slots the part's frames declare (`None`: all of them, while recording).
        keep: Option<Vec<bool>>,
    },
}

/// One part of a split method.
pub(super) struct Part<'l> {
    pub(super) range: Range<usize>,
    /// The whole method's slot map.
    pub(super) layout: &'l Locals,
    entry: Entry,
    /// The next part, called at the end.
    pub(super) next: Option<Call>,
}

impl Part<'_> {
    /// Entry code: re-creates the `null` slots, or moves the carrier (parameter 0) to a slot
    /// of its own in `locals` and loads the touched slots from it. Returns the slots the
    /// part's frames may declare and the carrier's slot.
    pub(super) fn enter<'p>(
        &'p self,
        c: &mut CodeBuilder,
        locals: &mut Locals,
    ) -> Option<(&'p [bool], u16)> {
        match &self.entry {
            Entry::Args { nulls } => {
                for &s in nulls {
                    c.aconst_null();
                    c.store(JType::Ref, s);
                }
                None
            }
            Entry::Carrier { load, keep } => {
                let slot = locals.extra();
                c.load(JType::Ref, 0);
                c.store(JType::Ref, slot);
                for (s, v) in load {
                    if *v == VType::Null {
                        c.aconst_null();
                    } else {
                        c.load(JType::Ref, slot);
                        c.iconst(*s as i32);
                        c.array_load(JType::Ref);
                        unbox(c, v);
                    }
                    c.store(jtype(v), *s);
                }
                keep.as_deref().map(|k| (k, slot))
            }
        }
    }
}

/// How a part hands the boundary's values to the next.
#[derive(Clone)]
enum Pass {
    /// Every slot of the boundary's frame (wide values once), as arguments.
    Args(Vec<VType>),
    /// In a carrier: a new one of `new` slots, else the part's own (in `slot`), with the
    /// listed slots stored first.
    Carrier {
        new: Option<u16>,
        slot: u16,
        store: Vec<(u16, VType)>,
    },
}

/// A call of the next part, handing it the boundary's values.
#[derive(Clone)]
pub(super) struct Call {
    owner: String,
    name: String,
    desc: String,
    interface: bool,
    pass: Pass,
}

impl Call {
    /// Loads the arguments, calls the part and returns its result (category `ret`, 0 for void).
    pub(super) fn call(&self, c: &mut CodeBuilder, ret: u8) {
        match &self.pass {
            Pass::Args(args) => {
                let mut slot = 0u16;
                for v in args {
                    match v {
                        VType::Top => c.iconst(0),
                        VType::Null => c.aconst_null(),
                        _ => c.load(jtype(v), slot),
                    }
                    slot += slots(v);
                }
            }
            Pass::Carrier { new, slot, store } => {
                match new {
                    Some(n) => {
                        c.iconst(*n as i32);
                        c.anewarray("java/lang/Object");
                    }
                    None => c.load(JType::Ref, *slot),
                }
                for (s, v) in store {
                    c.dup();
                    c.iconst(*s as i32);
                    c.load(jtype(v), *s);
                    boxed(c, v);
                    c.array_store(JType::Ref);
                }
            }
        }
        if self.interface {
            c.invokestatic_interface(&self.owner, &self.name, &self.desc);
        } else {
            c.invokestatic(&self.owner, &self.name, &self.desc);
        }
        match ret {
            0 => c.return_void(),
            _ => c.return_value(jt(ret)),
        }
    }
}

fn slots(v: &VType) -> u16 {
    match v {
        VType::Long | VType::Double => 2,
        _ => 1,
    }
}

/// The JVM type of a slot holding `v`.
pub(super) fn jtype(v: &VType) -> JType {
    match v {
        VType::Int => JType::Int,
        VType::Float => JType::Float,
        VType::Long => JType::Long,
        VType::Double => JType::Double,
        _ => JType::Ref,
    }
}

/// The box class of a primitive slot type, with its unboxing method's name and descriptor.
fn box_class(v: &VType) -> Option<(&'static str, &'static str, &'static str)> {
    match v {
        VType::Int => Some(("java/lang/Integer", "intValue", "I")),
        VType::Float => Some(("java/lang/Float", "floatValue", "F")),
        VType::Long => Some(("java/lang/Long", "longValue", "J")),
        VType::Double => Some(("java/lang/Double", "doubleValue", "D")),
        _ => None,
    }
}

/// Boxes a value of slot type `v` on the stack for the carrier.
pub(super) fn boxed(c: &mut CodeBuilder, v: &VType) {
    if let Some((class, _, prim)) = box_class(v) {
        c.invokestatic(class, "valueOf", &format!("({prim})L{class};"));
    }
}

/// Turns a carrier element on the stack back into a value of slot type `v`: unboxes a
/// primitive, casts a reference to `v`'s class. Callers pass `Object` for an interface: the
/// verifier accepts any reference for one, and dex does not guarantee the cast would
/// succeed. A class missing at run time is only ever `null` here, which the cast lets
/// through without loading it.
pub(super) fn unbox(c: &mut CodeBuilder, v: &VType) {
    if let Some((class, method, prim)) = box_class(v) {
        c.checkcast(class);
        c.invokevirtual(class, method, &format!("(){prim}"));
    } else if let VType::Object(name) = v
        && name != "java/lang/Object"
    {
        c.checkcast(name);
    }
}

/// Emits `body` split into parts; adds the parts after the first to `cf` and returns the
/// first part's code. `layout` is the slot map of the whole method's (too long) emission.
pub(super) fn emit_parts(
    body: &Body,
    cf: &mut ClassFile,
    buf: &mut FrameBuf,
    layout: &Locals,
) -> std::result::Result<Code, (Option<Addr>, Error)> {
    let n = body.insns.len();
    let dex = body.t.dex;
    let mref = dex.methods[body.method.method as usize];
    let base = dex.str(mref.name).trim_matches(['<', '>']).to_owned();
    let ret = dex.type_desc(dex.protos[mref.proto as usize].return_type);
    let interface = body.def.access & access::INTERFACE != 0;
    let cuttable = cuttable(body.insns, &body.code.tries);
    let mut bounds = vec![0, n];
    // The part to split next: at first the whole method.
    let mut failed = 0;
    loop {
        let (a, b) = (bounds[failed], bounds[failed + 1]);
        let Some(m) = boundary(body, layout, buf, &cuttable, a, b) else {
            let at = body.insns[a].0;
            let why = format!(
                "code {TOO_LONG} and {UNSPLITTABLE} no boundary from {at:#06x} on can start a \
                 part (each is spanned by a branch or try block, or holds an uninitialized \
                 object)"
            );
            return Err((None, Error(why)));
        };
        bounds.insert(failed + 1, m);

        // Entry frames, and whether each part takes a carrier: once one does, every later
        // one does, since a part entered through a carrier holds only the slots it touches.
        let mut frames = vec![None];
        let mut carriers = vec![false];
        for k in 1..bounds.len() - 1 {
            let frame = boundary_frame(body, layout, buf, bounds[k]).expect("boundary was checked");
            carriers.push(carriers[k - 1] || param_slots(&compact(&frame)) > MAX_PARAM_SLOTS);
            frames.push(Some(frame));
        }

        // Parts in reverse, so each knows how its successor takes the boundary's values.
        let mut parts: Vec<(Code, Option<Call>)> = Vec::with_capacity(bounds.len() - 1);
        // The next part's entry frame and whether it takes a carrier, with its call.
        let mut next: Option<(Vec<VType>, bool, Call)> = None;
        let mut retry = None;
        for k in (0..bounds.len() - 1).rev() {
            let range = bounds[k]..bounds[k + 1];
            let frame = frames[k].take();
            let args = frame.as_deref().map(compact);
            let carrier_in = carriers[k];
            // A part entered through a carrier is emitted once to learn the slots it touches.
            let touched = if carrier_in {
                let probe = Part {
                    range: range.clone(),
                    layout,
                    entry: Entry::Carrier {
                        load: Vec::new(),
                        keep: None,
                    },
                    next: None,
                };
                let mut t = Touched::default();
                // Only the record counts: the probe has no call on (its code falls off the
                // end), and real errors come again from the emission below.
                let _ = body.emit(cf, buf, false, Scope::Part(&probe), &mut None, Some(&mut t));
                Some(t)
            } else {
                None
            };
            let entry = match (&touched, &frame) {
                (Some(t), Some(frame)) => {
                    let keep = t.any();
                    let load = frame
                        .iter()
                        .enumerate()
                        .filter(|(s, v)| {
                            keep.get(*s).copied().unwrap_or(false) && **v != VType::Top
                        })
                        .map(|(s, v)| match v {
                            // Loaded uncast: see [`unbox`].
                            VType::Object(name) if body.t.is_interface_named(name) => {
                                (s as u16, VType::Object("java/lang/Object".into()))
                            }
                            _ => (s as u16, v.clone()),
                        })
                        .collect();
                    Entry::Carrier {
                        load,
                        keep: Some(keep),
                    }
                }
                _ => Entry::Args {
                    nulls: null_slots(args.as_deref().unwrap_or_default()),
                },
            };
            // The carrier's slot in this part: the first past the method's own.
            let own = layout.len();
            let call = next.take().map(|(next_frame, next_carrier, mut call)| {
                if next_carrier {
                    // A carrier entering this part goes on with what it wrote; else a new one.
                    let store = next_frame
                        .iter()
                        .enumerate()
                        .filter(|(s, v)| {
                            !matches!(v, VType::Top | VType::Null)
                                && touched.as_ref().is_none_or(|t| t.written(*s))
                        })
                        .map(|(s, v)| (s as u16, v.clone()))
                        .collect();
                    call.pass = Pass::Carrier {
                        new: (!carrier_in).then_some(own),
                        slot: own,
                        store,
                    };
                }
                call
            });
            let part = Part {
                range,
                layout,
                entry,
                next: call,
            };
            let code = match body.emit_framed(cf, buf, Scope::Part(&part), &mut None) {
                Ok(code) => code,
                Err((_, e)) if e.0.contains(TOO_LONG) => {
                    retry = Some(k);
                    break;
                }
                Err(e) => return Err(e),
            };
            let call = match (frame, args) {
                (Some(frame), Some(args)) => {
                    let desc = if carrier_in {
                        format!("([Ljava/lang/Object;){ret}")
                    } else {
                        part_desc(&args, &ret)
                    };
                    let call = Call {
                        owner: cf.this_class.clone(),
                        name: format!("{base}$d2c{k}"),
                        desc,
                        interface,
                        pass: Pass::Args(args),
                    };
                    // This part is what the previous one calls.
                    next = Some((frame, carrier_in, call.clone()));
                    Some(call)
                }
                _ => None,
            };
            parts.push((code, call));
        }
        if let Some(k) = retry {
            failed = k;
            continue;
        }
        let access = if interface {
            class::access::PUBLIC
        } else {
            class::access::PRIVATE
        } | class::access::STATIC
            | class::access::SYNTHETIC;
        // `parts` runs from the last part to the first.
        let (first, _) = parts.pop().expect("at least two parts");
        for (code, call) in parts {
            let call = call.expect("only the first part is not called");
            let mut m = JMethod::new(access, &call.name, &call.desc);
            m.code = Some(code);
            cf.methods.push(m);
        }
        return Ok(first);
    }
}

/// Descriptor of a part taking slots `args` and returning `ret`.
fn part_desc(args: &[VType], ret: &str) -> String {
    let mut desc = String::from("(");
    for v in args {
        push_desc(v, &mut desc);
    }
    desc.push(')');
    desc.push_str(ret);
    desc
}

/// The instruction in `a + 1..b` nearest the middle by address that can start a part.
/// `cuttable` is [`cuttable`] of the method.
fn boundary(
    body: &Body,
    layout: &Locals,
    buf: &mut FrameBuf,
    cuttable: &[bool],
    a: usize,
    b: usize,
) -> Option<usize> {
    let insns = body.insns;
    let (lo, hi) = (insns[a].0, insns[b - 1].0);
    let mid = lo + (hi - lo) / 2;
    let mut candidates: Vec<usize> = (a + 1..b).filter(|&i| cuttable[i]).collect();
    candidates.sort_by_key(|&i| insns[i].0.abs_diff(mid));
    candidates
        .into_iter()
        .find(|&i| boundary_frame(body, layout, buf, i).is_some())
}

/// The frame locals (by slot) at instruction `i`, if a part can start there.
fn boundary_frame(
    body: &Body,
    layout: &Locals,
    buf: &mut FrameBuf,
    i: usize,
) -> Option<Vec<VType>> {
    if matches!(body.insns[i].1, Insn::MoveResult { .. }) {
        return None;
    }
    frame_locals(body, layout, buf, i)
}

/// The frame locals (by slot) at instruction `i`, if it is reached and holds no
/// uninitialized object.
pub(super) fn frame_locals(
    body: &Body,
    layout: &Locals,
    buf: &mut FrameBuf,
    i: usize,
) -> Option<Vec<VType>> {
    let regs = body.types.frame(i)?;
    let uninit = regs.iter().any(|r| {
        r.cats & REF != 0 && matches!(r.ref_type, Some(RefType::Uninit(_) | RefType::UninitThis))
    });
    if uninit {
        return None;
    }
    let (dex, types) = (body.t.dex, body.types);
    buf.fill(
        layout,
        regs,
        |t| types.desc(dex, t),
        |_| unreachable!("no uninit"),
    );
    Some(buf.locals.clone())
}

/// Frame locals as arguments: a wide value's second slot is part of it, and trailing `Top`
/// slots are dropped.
fn compact(frame: &[VType]) -> Vec<VType> {
    let mut args = Vec::with_capacity(frame.len());
    let mut k = 0;
    while k < frame.len() {
        args.push(frame[k].clone());
        k += slots(&frame[k]) as usize;
    }
    while args.last() == Some(&VType::Top) {
        args.pop();
    }
    args
}

/// Parameter slots `args` take.
fn param_slots(args: &[VType]) -> usize {
    args.iter().map(|v| slots(v) as usize).sum()
}

/// Slots of `args` that hold `null`.
fn null_slots(args: &[VType]) -> Vec<u16> {
    let mut slot = 0;
    let mut out = Vec::new();
    for v in args {
        if *v == VType::Null {
            out.push(slot);
        }
        slot += slots(v);
    }
    out
}

/// Appends the parameter descriptor of a slot of type `v`.
fn push_desc(v: &VType, out: &mut String) {
    match v {
        VType::Top | VType::Int => out.push('I'),
        VType::Float => out.push('F'),
        VType::Long => out.push('J'),
        VType::Double => out.push('D'),
        VType::Object(name) if name.starts_with('[') => out.push_str(name),
        VType::Object(name) => {
            out.push('L');
            out.push_str(name);
            out.push(';');
        }
        _ => out.push_str("Ljava/lang/Object;"),
    }
}
