//! Methods over the JVM's 64 KB code limit that [`split`](super::split) cannot cut into
//! a chain: every boundary is spanned by control flow, as in a giant `switch` whose cases
//! fill the method, a loop around one, or a try block covering everything.
//!
//! Contiguous **regions** of the method move into static helpers, `<name>$d2co<k>`
//! (`([Ljava/lang/Object;I)I`), called from where the region was. Region boundaries may be
//! crossed by control flow:
//! - **Entries**, edges from outside into the region. Each gets a stub in the caller that
//!   calls the helper with the entry's number and the carrier (below), and dispatches on
//!   the exit number it returns. A `switch` before the region
//!   whose keys reach several of its instructions enters once: the caller sends all those
//!   keys to one stub, and the helper repeats the switch over them (**replay**). A
//!   `move-exception` handler in the region of a try that also covers code outside it is
//!   entered after that instruction by the outside throwers (as R8 pools catch blocks at
//!   a method's end): their exit, or the caller's trampoline, stores the exception.
//! - **Exits**, edges from the region to outside it, including a handler outside it of a
//!   try covering its code: the helper stores the slots it wrote that are valid at the
//!   target and returns the exit's number (the caught exception is stored in its
//!   `move-exception` register, so the caller goes on after that instruction). In the
//!   caller, each exit has one landing, shared by the entries that reach it. A return
//!   stores its value in the carrier's last element and returns exit 0.
//!
//! Values cross in one **carrier** per call of the method, an `Object[]` indexed by slot
//! (primitives boxed, as in [`split`](super::split)), made at its start. It is the home of
//! every slot the caller's own code does not touch, so stubs move only the few it does, and
//! of those only what is stale ([`sync`]): an entry stores those the helper uses that the
//! caller wrote since, a landing loads those the helper wrote that the caller still needs (a
//! method full of long-lived registers would otherwise copy hundreds per stub). The caller's
//! frames declare only its own slots whose local is current. A helper loads the slots it
//! uses that are valid at its entry and stores the ones it wrote that are valid at its exit.
//!
//! Exceptions the region's tries do not catch propagate out of the helper and the call,
//! which no caller try range covers. A region holds no `monitor-enter`/`monitor-exit`
//! (the JVM requires each frame to release what it locks), no handler other than a
//! `move-exception` of a try covering code outside it, no boundary inside an
//! invoke/`move-result` pair, and no uninitialized object at an entry or exit.
//!
//! Regions are chosen from the end of the method backwards, each the largest valid one
//! under a size bound, so the dispatching code (switches, loop heads) stays in the
//! caller. A helper still over the limit makes the whole plan retry with a smaller bound.

mod plan;
mod sync;

use std::ops::Range;

use super::frames::{FrameBuf, Locals};
use super::split::{TOO_LONG, Touched, boxed, frame_locals, jtype, unbox};
use super::{Body, Gen, Scope, jt};
use crate::Error;
use crate::class::{self, ClassFile, Code, JType, Label, Method as JMethod, VType};
use crate::dex::{Addr, Insn, access};
use crate::translate::types::{DOUBLE, FLOAT, INT, LONG, REF, RegType};

/// Region size bounds tried, in dex code units: a helper still too long retries smaller.
const MAX_UNITS: [u32; 4] = [12_000, 6_000, 3_000, 1_500];

/// Where control enters a region.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Entry {
    /// At this instruction, from a branch, a fall-through or the method start.
    At(usize),
    /// Through the cases of the switch at this instruction (before the region) that lead
    /// into the region.
    Switch(usize),
}

impl Entry {
    /// The instruction whose frame holds at the entry.
    fn frame(self) -> usize {
        match self {
            Entry::At(i) | Entry::Switch(i) => i,
        }
    }
}

/// One outlined region.
pub(super) struct Region {
    pub(super) range: Range<usize>,
    pub(super) entries: Vec<Entry>,
    /// Exit targets (instruction indices), sorted; exit number = index + 1.
    pub(super) exits: Vec<usize>,
    /// Handlers outside the region of tries covering its code, with their exit target.
    handlers: Vec<(usize, usize)>,
    /// Per entry, which exits it reaches (by exit index). The caller's stub for one it
    /// does not reach would hold values that do not fit the target's frame.
    reaches: Vec<Vec<bool>>,
    pub(super) name: String,
    /// Slots the helper reads and writes (after its probe emission).
    pub(super) touched: Touched,
    /// Slots the helper's frames declare: `touched`, read or written.
    pub(super) keep: Vec<bool>,
}

/// The caller's view: the regions, sorted, and the helpers' class.
pub(super) struct Caller<'l> {
    pub(super) layout: &'l Locals,
    pub(super) regions: &'l [Region],
    owner: &'l str,
    interface: bool,
    /// Slots the caller's own code touches (after its probe emission); the carrier holds
    /// the rest.
    pub(super) keep: Vec<bool>,
    /// Emitting to record `keep`: no carrier loads or stores, full frames.
    pub(super) probe: bool,
    /// What the stubs move and the frames declare (after the probe emission).
    pub(super) sync: Option<sync::Sync>,
}

/// One helper's emission.
pub(super) struct Helper<'l> {
    pub(super) layout: &'l Locals,
    pub(super) region: &'l Region,
    /// Emitting to record the touched slots: no carrier loads or stores, full frames.
    pub(super) probe: bool,
}

/// How a stub's frame is built.
#[derive(Debug, Clone, Copy)]
pub(super) enum StubFrame {
    /// The instruction's frame (only the slots the code touches, and the carrier).
    Insn(usize),
    /// In a caller, nothing but the carrier (the instruction is any reached one).
    Carrier(usize),
    /// In a caller, the landing for exit target `.0`, exit `.2` of region `.1`: the
    /// target's frame without the slots the region writes, which the landing loads.
    Exit(usize, usize, usize),
    /// In a helper's entry stubs: nothing but the carrier.
    Bare(usize),
}

/// Emits `body` with regions outlined into helpers, which go into `cf`; returns the
/// caller's code. `layout` is the slot map of the whole method's (too long) emission.
pub(super) fn emit_outlined(
    body: &Body,
    cf: &mut ClassFile,
    buf: &mut FrameBuf,
    layout: &Locals,
) -> std::result::Result<Code, (Option<Addr>, Error)> {
    let dex = body.t.dex;
    let mref = dex.methods[body.method.method as usize];
    let base = dex.str(mref.name).trim_matches(['<', '>']).to_owned();
    let interface = body.def.access & access::INTERFACE != 0;
    let flow = plan::Flow::new(body);
    let too_long = || {
        let why = format!(
            "code {TOO_LONG} and cannot be split or outlined (no regions small enough to move \
             into helpers)"
        );
        Err((None, Error(why)))
    };
    'plans: for max_units in MAX_UNITS {
        let mut regions = plan::plan(body, &flow, max_units);
        if regions.is_empty() {
            continue;
        }
        let first = cf.methods.len();
        let mut helpers = Vec::with_capacity(regions.len());
        for (k, region) in regions.iter_mut().enumerate() {
            region.name = format!("{base}$d2co{}", first + k);
            let mut touched = Touched::default();
            let probe = Helper {
                layout,
                region,
                probe: true,
            };
            let _ = body.emit(
                cf,
                buf,
                false,
                Scope::Helper(&probe),
                &mut None,
                Some(&mut touched),
            );
            region.keep = touched.any();
            region.touched = touched;
            let helper = Helper {
                layout,
                region,
                probe: false,
            };
            match body.emit_framed(cf, buf, Scope::Helper(&helper), &mut None) {
                Ok(code) => helpers.push(code),
                Err((_, e)) if e.0.contains(TOO_LONG) => continue 'plans,
                Err(e) => return Err(e),
            }
        }
        let owner = cf.this_class.clone();
        let mut caller = Caller {
            layout,
            regions: &regions,
            owner: &owner,
            interface,
            keep: Vec::new(),
            probe: true,
            sync: None,
        };
        let mut touched = Touched::default();
        touched.log = Some(Vec::new());
        let _ = body.emit(
            cf,
            buf,
            false,
            Scope::Caller(&caller),
            &mut None,
            Some(&mut touched),
        );
        caller.keep = touched.any();
        caller.probe = false;
        let slots = layout.len() as usize + 1;
        let rs: Vec<sync::RegionSlots> = regions
            .iter()
            .map(|r| sync::RegionSlots {
                range: r.range.clone(),
                entries: &r.entries,
                exits: &r.exits,
                reaches: &r.reaches,
                keep: &r.keep,
                written: (0..slots).map(|s| r.touched.written(s)).collect(),
            })
            .collect();
        let log = touched.log.as_deref().unwrap_or_default();
        caller.sync = Some(sync::Sync::new(body, &flow, &rs, &caller.keep, slots, log));
        let code = match body.emit_framed(cf, buf, Scope::Caller(&caller), &mut None) {
            Ok(code) => code,
            Err((_, e)) if e.0.contains(TOO_LONG) => continue,
            Err(e) => return Err(e),
        };
        let access = if interface {
            class::access::PUBLIC
        } else {
            class::access::PRIVATE
        } | class::access::STATIC
            | class::access::SYNTHETIC;
        for (region, code) in regions.iter().zip(helpers) {
            let mut m = JMethod::new(access, &region.name, HELPER_DESC);
            m.code = Some(code);
            cf.methods.push(m);
        }
        return Ok(code);
    }
    too_long()
}

const HELPER_DESC: &str = "([Ljava/lang/Object;I)I";

/// Slots (with their types) of instruction `i`'s frame that `keep` marks and that hold a value.
fn crossing(
    body: &Body,
    layout: &Locals,
    buf: &mut FrameBuf,
    i: usize,
    keep: impl Fn(usize) -> bool,
) -> Vec<(u16, VType)> {
    let Some(frame) = frame_locals(body, layout, buf, i) else {
        return Vec::new();
    };
    frame
        .into_iter()
        .enumerate()
        .filter(|(s, v)| *v != VType::Top && keep(*s))
        .map(|(s, v)| match v {
            // Loaded uncast: see `split::unbox`.
            VType::Object(name) if body.t.is_interface_named(&name) => {
                (s as u16, VType::Object("java/lang/Object".into()))
            }
            v => (s as u16, v),
        })
        .collect()
}

/// The slot type of the method's return value, for the carrier.
fn ret_vtype(body: &Body, cat: u8) -> VType {
    match cat {
        INT => VType::Int,
        LONG => VType::Long,
        FLOAT => VType::Float,
        DOUBLE => VType::Double,
        _ => {
            let dex = body.t.dex;
            let ty =
                dex.protos[dex.methods[body.method.method as usize].proto as usize].return_type;
            let desc = dex.type_desc(ty);
            let name = crate::desc::internal(&desc);
            if body.t.is_interface(ty) {
                VType::Object("java/lang/Object".into())
            } else {
                VType::Object(name.to_owned())
            }
        }
    }
}

impl Gen<'_, '_> {
    /// Loads each carrier element `s` (the carrier is in slot `cs`) as `v` into slot `s`.
    /// The carrier stays on the stack across a run (a `dup` per slot, where reloading it
    /// from a slot past 255 takes four bytes).
    fn load_carried(&mut self, cs: u16, slots: &[(u16, VType)]) {
        let run = slots.len() > 1;
        if run {
            self.c.load(JType::Ref, cs);
        }
        for (s, v) in slots {
            if *v == VType::Null {
                self.c.aconst_null();
            } else {
                match run {
                    true => self.c.dup(),
                    false => self.c.load(JType::Ref, cs),
                }
                self.c.iconst(*s as i32);
                self.c.array_load(JType::Ref);
                unbox(&mut self.c, v);
            }
            self.c.store(jtype(v), *s);
        }
        if run {
            self.c.pop();
        }
    }

    /// Stores each slot `s` (of type `v`) into carrier element `s`, as [`Self::load_carried`].
    fn store_carried(&mut self, cs: u16, slots: &[(u16, VType)]) {
        let run = slots.len() > 1;
        if run {
            self.c.load(JType::Ref, cs);
        }
        for (s, v) in slots {
            match run {
                true => self.c.dup(),
                false => self.c.load(JType::Ref, cs),
            }
            self.c.iconst(*s as i32);
            if *v == VType::Null {
                self.c.aconst_null();
            } else {
                self.c.load(jtype(v), *s);
                boxed(&mut self.c, v);
            }
            self.c.array_store(JType::Ref);
        }
        if run {
            self.c.pop();
        }
    }

    /// The caller's prologue: makes the carrier, in slot `cs`, and moves into it the
    /// parameters only helpers use.
    pub(super) fn caller_prologue(
        &mut self,
        body: &Body,
        buf: &mut FrameBuf,
        caller: &Caller,
        cs: u16,
    ) {
        self.c.iconst(caller.layout.len() as i32 + 1);
        self.c.anewarray("java/lang/Object");
        self.c.store(JType::Ref, cs);
        if caller.probe {
            return;
        }
        let own = |s: usize| caller.keep.get(s).copied().unwrap_or(false);
        let slots = crossing(body, caller.layout, buf, 0, |s| !own(s));
        self.store_carried(cs, &slots);
    }

    /// The caller's code for region `r`, where its instructions were: per entry, a stub
    /// that calls the helper and dispatches on its exit. The carrier goes in slot `cs`.
    pub(super) fn caller_stubs(
        &mut self,
        body: &Body,
        buf: &mut FrameBuf,
        caller: &Caller,
        r: usize,
        cs: u16,
    ) {
        let region = &caller.regions[r];
        // A range of a try ending before the region ends at its start.
        let start = self.labels[region.range.start];
        if !region.entries.contains(&Entry::At(region.range.start)) {
            self.c.bind(start);
        }
        let ret = self.c.new_label();
        let dead = self.c.new_label();
        let mut any_dead = false;
        let landings: Vec<Label> = region.exits.iter().map(|_| self.c.new_label()).collect();
        for (e, &entry) in region.entries.iter().enumerate() {
            let label = match entry {
                Entry::At(t) => self.labels[t],
                Entry::Switch(s) => self.replay_label(s, r),
            };
            self.c.bind(label);
            self.stub_frames
                .push((label, StubFrame::Insn(entry.frame())));
            let used = |s: usize| caller.sync.as_ref().is_some_and(|y| y.stores(r, e, s));
            let slots = crossing(body, caller.layout, buf, entry.frame(), used);
            self.store_carried(cs, &slots);
            self.c.load(JType::Ref, cs);
            self.c.iconst(e as i32);
            if caller.interface {
                self.c
                    .invokestatic_interface(caller.owner, &region.name, HELPER_DESC);
            } else {
                self.c.invokestatic(caller.owner, &region.name, HELPER_DESC);
            }
            // Exits this entry does not reach go to one stub that never runs.
            let reaches = &region.reaches[e];
            let stubs: Vec<Label> = std::iter::once(ret)
                .chain((0..region.exits.len()).map(|k| match reaches[k] {
                    true => landings[k],
                    false => {
                        any_dead = true;
                        dead
                    }
                }))
                .collect();
            self.c.tableswitch(0, &stubs, ret);
        }
        let first = region.entries[0].frame();
        self.c.bind(ret);
        self.stub_frames.push((ret, StubFrame::Carrier(first)));
        if self.ret == 0 {
            self.c.return_void();
        } else {
            let v = ret_vtype(body, self.ret);
            self.c.load(JType::Ref, cs);
            self.c.iconst(cs as i32);
            self.c.array_load(JType::Ref);
            unbox(&mut self.c, &v);
            self.c.return_value(jt(self.ret));
        }
        if any_dead {
            self.c.bind(dead);
            self.stub_frames.push((dead, StubFrame::Carrier(first)));
            self.c.aconst_null();
            self.c.athrow();
        }
        // One landing per exit, shared by the entries that reach it: it loads what the
        // region wrote, whichever entry it came from.
        for (k, &x) in region.exits.iter().enumerate() {
            if !region.reaches.iter().any(|r| r[k]) {
                continue;
            }
            self.c.bind(landings[k]);
            self.stub_frames
                .push((landings[k], StubFrame::Exit(x, r, k)));
            let loads = |s: usize| caller.sync.as_ref().is_some_and(|y| y.loads(r, k, s));
            let slots = crossing(body, caller.layout, buf, x, loads);
            self.load_carried(cs, &slots);
            self.c.goto(self.labels[x]);
        }
    }

    /// The label the caller's switch `s` sends its keys for region `r` to.
    fn replay_label(&self, s: usize, r: usize) -> Label {
        self.replays
            .iter()
            .find(|x| x.0 == s && x.1 == r)
            .map(|x| x.2)
            .expect("replay labels are made for every switch entry")
    }

    /// The label switch `i` jumps to for target instruction `t`: a replay stub in a caller.
    pub(super) fn switch_label(&self, i: usize, t: usize) -> Label {
        if let Some(caller) = self.outline {
            for &(s, r, l) in &self.replays {
                if s == i && caller.regions[r].range.contains(&t) {
                    return l;
                }
            }
        }
        self.labels[t]
    }

    /// A helper's prologue: moves the carrier to slot `cs` and jumps to the entry stub its
    /// second argument names, each loading the slots the region uses. Adds the
    /// instructions jumped to, which need frames, to `need`.
    pub(super) fn helper_entries(
        &mut self,
        body: &Body,
        buf: &mut FrameBuf,
        h: &Helper,
        cs: u16,
        need: &mut Vec<usize>,
    ) {
        let region = h.region;
        self.c.load(JType::Ref, 0);
        self.c.store(JType::Ref, cs);
        self.c.load(JType::Int, 1);
        let stubs: Vec<Label> = region.entries.iter().map(|_| self.c.new_label()).collect();
        self.c.tableswitch(0, &stubs, stubs[0]);
        for (&entry, &l) in region.entries.iter().zip(&stubs) {
            self.c.bind(l);
            self.stub_frames.push((l, StubFrame::Bare(entry.frame())));
            if !h.probe {
                let keep = |s: usize| region.keep.get(s).copied().unwrap_or(false);
                let slots = crossing(body, h.layout, buf, entry.frame(), keep);
                self.load_carried(cs, &slots);
            }
            match entry {
                Entry::At(t) => {
                    need.push(t);
                    self.c.goto(self.labels[t]);
                }
                Entry::Switch(s) => self.replay(s, &region.range, need),
            }
        }
        need.push(region.range.start);
    }

    /// Switch `s` again, over only its targets in `range`.
    fn replay(&mut self, s: usize, range: &Range<usize>, need: &mut Vec<usize>) {
        let inside = |g: &Self, a: Addr| range.contains(&g.at(a)).then(|| g.at(a));
        match &self.insns[s].1 {
            Insn::PackedSwitch {
                reg,
                first_key,
                targets,
            } => {
                let hits: Vec<(usize, usize)> = targets
                    .iter()
                    .enumerate()
                    .filter_map(|(k, &t)| inside(self, t).map(|t| (k, t)))
                    .collect();
                let (lo, hi) = (hits[0].0, hits[hits.len() - 1].0);
                let dflt = self.labels[hits[0].1];
                let mut ls = vec![dflt; hi - lo + 1];
                for &(k, t) in &hits {
                    ls[k - lo] = self.labels[t];
                    need.push(t);
                }
                self.load(INT, *reg);
                self.c
                    .tableswitch(first_key.wrapping_add(lo as i32), &ls, dflt);
            }
            Insn::SparseSwitch { reg, cases } => {
                let pairs: Vec<(i32, Label)> = cases
                    .iter()
                    .filter_map(|&(k, t)| inside(self, t).map(|t| (k, t)))
                    .map(|(k, t)| {
                        need.push(t);
                        (k, self.labels[t])
                    })
                    .collect();
                self.load(INT, *reg);
                self.c.lookupswitch(&pairs, pairs[0].1);
            }
            _ => unreachable!("switch entries are switches"),
        }
    }

    /// A helper's exit stubs, after its body: each stores the slots the region wrote that
    /// are valid at the target, and returns the exit's number. The stub of the instruction
    /// after the region comes first, where the body falls through to it.
    pub(super) fn helper_exits(&mut self, body: &Body, buf: &mut FrameBuf, h: &Helper, cs: u16) {
        let region = h.region;
        let n = self.insns.len();
        let b = region.range.end;
        let mut bound = vec![false; n];
        // Only an exit: the instruction after the region may be a handler entered elsewhere.
        if b < n && region.exits.contains(&b) {
            self.c.bind(self.labels[b]);
            bound[b] = true;
        }
        let order = region
            .exits
            .iter()
            .enumerate()
            .filter(|e| *e.1 == b)
            .chain(region.exits.iter().enumerate().filter(|e| *e.1 != b));
        for (k, &x) in order {
            if !bound[x] {
                self.c.bind(self.labels[x]);
                bound[x] = true;
            }
            for &(hd, hx) in &region.handlers {
                if hx == x && !bound[hd] {
                    self.c.bind(self.labels[hd]);
                    bound[hd] = true;
                }
            }
            self.stub_frames.push((self.labels[x], StubFrame::Insn(x)));
            if !h.probe {
                let written = |s: usize| region.touched.written(s);
                let slots = crossing(body, h.layout, buf, x, written);
                self.store_carried(cs, &slots);
            }
            self.c.iconst(k as i32 + 1);
            self.c.return_value(JType::Int);
        }
    }

    /// A helper's return: the value goes to the carrier's last element, then exit 0.
    pub(super) fn helper_return(&mut self, cs: u16, value: Option<(&[RegType], u16)>) {
        if let Some((pre, src)) = value {
            self.c.load(JType::Ref, cs);
            self.c.iconst(cs as i32);
            if self.ret == REF {
                self.load_ref(pre, src, self.ret_ty);
            } else {
                self.load(self.ret, src);
            }
            let v = match self.ret {
                INT => VType::Int,
                LONG => VType::Long,
                FLOAT => VType::Float,
                DOUBLE => VType::Double,
                _ => VType::Null,
            };
            boxed(&mut self.c, &v);
            self.c.array_store(JType::Ref);
        }
        self.c.iconst(0);
        self.c.return_value(JType::Int);
    }
}
