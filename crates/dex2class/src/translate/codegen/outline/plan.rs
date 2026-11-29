//! Choosing the regions to outline: the method's control flow, which ranges qualify (their
//! entries, exits and outside handlers), and the search over them.

use std::ops::Range;

use super::super::Body;
use super::super::split::Touched;
use super::{Entry, Region};
use crate::dex::{Addr, Insn};
use crate::translate::types::{REF, RefType, can_throw};

/// Smallest region worth a helper, in code units.
const MIN_UNITS: u32 = 48;
/// Entries per region; each costs a stub with its own exit dispatch in the caller.
const MAX_ENTRIES: usize = 8;
/// Exit stubs per region (entries times exits).
const MAX_STUBS: usize = 2048;
/// Region checks per plan, to bound the search on methods with no valid regions.
const MAX_CHECKS: usize = 100_000;
/// Start candidates tried per region end.
const MAX_STARTS: usize = 96;

/// Dex control flow of a method, for region checks.
pub(super) struct Flow {
    /// Branch and switch edges `(from, to)` of reached instructions, by `from`.
    pub(super) by_src: Vec<(u32, u32)>,
    /// The same edges by `to`.
    by_dst: Vec<(u32, u32)>,
    /// Whether instruction `i` is reached and can continue to `i + 1`.
    pub(super) falls: Vec<bool>,
    /// Running counts: monitor instructions, and reached instructions that can throw.
    monitors: Vec<u32>,
    pub(super) throws: Vec<u32>,
    /// Tries as instruction ranges with their handlers' instruction indices.
    pub(super) tries: Vec<(Range<usize>, Vec<usize>)>,
    /// Whether instruction `i` is reached with no uninitialized object in its frame, so
    /// values can cross a region boundary there.
    crossable: Vec<bool>,
}

impl Flow {
    pub(super) fn new(body: &Body) -> Self {
        let insns = body.insns;
        let n = insns.len();
        let at = |a: Addr| insns.partition_point(|(x, _)| *x < a);
        let mut by_src = Vec::new();
        let mut falls = vec![false; n];
        let mut crossable = vec![false; n];
        let (mut monitors, mut throws) = (vec![0; n + 1], vec![0; n + 1]);
        for (i, (_, insn)) in insns.iter().enumerate() {
            let reached = body.types.frame(i).is_some();
            monitors[i + 1] = monitors[i]
                + matches!(insn, Insn::MonitorEnter { .. } | Insn::MonitorExit { .. }) as u32;
            throws[i + 1] = throws[i] + (reached && can_throw(insn)) as u32;
            let Some(regs) = body.types.frame(i) else {
                continue;
            };
            crossable[i] = regs.iter().all(|r| {
                r.cats & REF == 0
                    || !matches!(r.ref_type, Some(RefType::Uninit(_) | RefType::UninitThis))
            });
            let mut edge = |t: Addr| by_src.push((i as u32, at(t) as u32));
            match insn {
                Insn::Goto { target } => edge(*target),
                Insn::If { target, .. } | Insn::IfZ { target, .. } => edge(*target),
                Insn::PackedSwitch { targets, .. } => targets.iter().for_each(|&t| edge(t)),
                Insn::SparseSwitch { cases, .. } => cases.iter().for_each(|&(_, t)| edge(t)),
                _ => {}
            }
            falls[i] = !matches!(
                insn,
                Insn::Goto { .. } | Insn::Return { .. } | Insn::ReturnVoid | Insn::Throw { .. }
            );
        }
        let mut by_dst = by_src.clone();
        by_dst.sort_unstable_by_key(|&(s, d)| (d, s));
        let tries = body
            .code
            .tries
            .iter()
            .map(|t| {
                let hs = t.catches.iter().map(|c| c.1).chain(t.catch_all);
                (at(t.start)..at(t.end), hs.map(at).collect())
            })
            .collect();
        Flow {
            by_src,
            by_dst,
            falls,
            monitors,
            throws,
            tries,
            crossable,
        }
    }

    fn throws_in(&self, r: &Range<usize>) -> u32 {
        self.throws[r.end] - self.throws[r.start]
    }

    /// The exits of `region` (by index) that control entering at `entry` reaches.
    fn reaches(&self, body: &Body, region: &Region, entry: Entry) -> Vec<bool> {
        let r = &region.range;
        let mut seen = vec![false; r.len()];
        let mut out = vec![false; region.exits.len()];
        let mut work: Vec<usize> = match entry {
            Entry::At(t) => vec![t],
            Entry::Switch(s) => {
                let lo = self.by_src.partition_point(|e| (e.0 as usize) < s);
                self.by_src[lo..]
                    .iter()
                    .take_while(|e| e.0 as usize == s)
                    .map(|e| e.1 as usize)
                    .filter(|d| r.contains(d))
                    .collect()
            }
        };
        for &t in &work {
            seen[t - r.start] = true;
        }
        let mut go = |d: usize, work: &mut Vec<usize>| {
            if r.contains(&d) {
                if !seen[d - r.start] {
                    seen[d - r.start] = true;
                    work.push(d);
                }
            } else if let Ok(k) = region.exits.binary_search(&d) {
                out[k] = true;
            }
        };
        while let Some(i) = work.pop() {
            if self.falls[i] {
                go(i + 1, &mut work);
            }
            let lo = self.by_src.partition_point(|e| (e.0 as usize) < i);
            for e in self.by_src[lo..].iter().take_while(|e| e.0 as usize == i) {
                go(e.1 as usize, &mut work);
            }
            if self.throws[i + 1] > self.throws[i] {
                // Dex tries do not overlap.
                let k = self.tries.partition_point(|(t, _)| t.end <= i);
                if let Some((t, hs)) = self.tries.get(k)
                    && t.contains(&i)
                {
                    for &h in hs {
                        let x = match body.insns[h].1 {
                            Insn::MoveException { .. } if !r.contains(&h) => h + 1,
                            _ => h,
                        };
                        go(x, &mut work);
                    }
                }
            }
        }
        out
    }
}

/// A region's entries, exits and outside handlers, if `a..b` can be outlined.
/// `replays` are switches regions chosen so far replay; `chosen` the regions themselves.
fn check(
    body: &Body,
    flow: &Flow,
    r: Range<usize>,
    replays: &[usize],
    chosen: &[Region],
) -> Option<Region> {
    let insns = body.insns;
    let n = insns.len();
    let (a, b) = (r.start, r.end);
    if flow.monitors[b] != flow.monitors[a] {
        return None;
    }
    let boundary = |i: usize| {
        i < n
            && matches!(
                insns[i].1,
                Insn::MoveResult { .. } | Insn::MoveException { .. }
            )
    };
    if boundary(a) || b < n && matches!(insns[b].1, Insn::MoveResult { .. }) {
        return None;
    }
    if replays.iter().any(|s| r.contains(s)) {
        return None;
    }
    let in_chosen = |i: usize| chosen.iter().any(|c| c.range.contains(&i));

    // Entries.
    let mut entries: Vec<Entry> = Vec::new();
    let mut switches: Vec<(usize, usize, bool)> = Vec::new(); // (switch, first target, several)
    if a == 0 || flow.falls[a - 1] {
        entries.push(Entry::At(a));
    }
    let lo = flow.by_dst.partition_point(|e| (e.1 as usize) < a);
    for &(s, d) in &flow.by_dst[lo..] {
        let (s, d) = (s as usize, d as usize);
        if d >= b {
            break;
        }
        if r.contains(&s) {
            continue;
        }
        let switch = matches!(
            insns[s].1,
            Insn::PackedSwitch { .. } | Insn::SparseSwitch { .. }
        );
        if switch && s < a && !in_chosen(s) {
            match switches.iter_mut().find(|x| x.0 == s) {
                Some(x) => x.2 |= x.1 != d,
                None => switches.push((s, d, false)),
            }
        } else if !entries.contains(&Entry::At(d)) {
            entries.push(Entry::At(d));
        }
        if entries.len() + switches.len() > MAX_ENTRIES {
            return None;
        }
    }
    for (s, d, several) in switches {
        let e = if several {
            Entry::Switch(s)
        } else {
            Entry::At(d)
        };
        if !entries.contains(&e) {
            entries.push(e);
        }
    }
    // The stub of the region's first instruction comes first: code before falls into it,
    // and try ranges before end there.
    match entries.iter().position(|e| *e == Entry::At(a)) {
        Some(k) => entries.swap(0, k),
        None if entries.is_empty() => return None,
        None => {}
    }

    // Exits.
    let mut exits = Vec::new();
    let mut handlers = Vec::new();
    let lo = flow.by_src.partition_point(|e| (e.0 as usize) < a);
    for &(s, d) in &flow.by_src[lo..] {
        if s as usize >= b {
            break;
        }
        if !r.contains(&(d as usize)) {
            exits.push(d as usize);
        }
    }
    if flow.falls[b - 1] {
        if b == n {
            return None;
        }
        exits.push(b);
    }
    for (t, hs) in &flow.tries {
        let overlap = t.start.max(a)..t.end.min(b);
        let inside = if overlap.start < overlap.end {
            flow.throws_in(&overlap)
        } else {
            0
        };
        for &h in hs {
            if r.contains(&h) {
                if flow.throws_in(t) != inside {
                    // Code outside throws to it: a `move-exception` (stored by the
                    // thrower's helper exit or the caller's trampoline) is entered after.
                    let after = Entry::At(h + 1);
                    if !matches!(insns[h].1, Insn::MoveException { .. }) || !r.contains(&(h + 1)) {
                        return None;
                    }
                    if !entries.contains(&after) {
                        entries.push(after);
                        if entries.len() > MAX_ENTRIES {
                            return None;
                        }
                    }
                }
            } else if inside > 0 {
                let x = match insns[h].1 {
                    Insn::MoveException { .. } => h + 1,
                    _ => h,
                };
                exits.push(x);
                if !handlers.contains(&(h, x)) {
                    handlers.push((h, x));
                }
            }
        }
    }
    exits.sort_unstable();
    exits.dedup();
    if entries.len() * (exits.len() + 1) > MAX_STUBS {
        return None;
    }
    // Values cross at entries and exits: none may be uninitialized.
    let crossable = |i: usize| flow.crossable[i];
    let entry_ok = |e: &Entry| match *e {
        Entry::At(t) => !boundary(t) && crossable(t),
        Entry::Switch(s) => crossable(s),
    };
    if !entries.iter().all(entry_ok) || !exits.iter().all(|&x| crossable(x)) {
        return None;
    }
    Some(Region {
        range: r,
        entries,
        exits,
        handlers,
        reaches: Vec::new(),
        name: String::new(),
        touched: Touched::default(),
        keep: Vec::new(),
    })
}

/// Regions to outline with at most `max_units` code units each, sorted.
pub(super) fn plan(body: &Body, flow: &Flow, max_units: u32) -> Vec<Region> {
    let insns = body.insns;
    let n = insns.len();
    let addr = |i: usize| {
        if i < n {
            insns[i].0
        } else {
            body.code.insns.len() as Addr
        }
    };
    // Candidate boundaries: block starts, try boundaries, the ends.
    let mut cut = vec![false; n + 1];
    cut[0] = true;
    cut[n] = true;
    for i in 1..n {
        cut[i] |= !flow.falls[i - 1];
    }
    for &(_, d) in &flow.by_src {
        cut[d as usize] = true;
    }
    for (t, hs) in &flow.tries {
        cut[t.start] = true;
        cut[t.end] = true;
        for &h in hs {
            cut[h] = true;
        }
    }
    // Never inside an invoke/`move-result` pair: no region starts or ends there.
    for i in 0..n {
        cut[i] &= !matches!(insns[i].1, Insn::MoveResult { .. });
    }
    let cands: Vec<usize> = (0..=n).filter(|&i| cut[i]).collect();

    let mut regions: Vec<Region> = Vec::new();
    let mut replays: Vec<usize> = Vec::new();
    let mut checks = 0;
    let mut hi = cands.len() - 1;
    while hi > 0 && checks < MAX_CHECKS {
        let b = cands[hi];
        let first = cands[..hi].partition_point(|&a| addr(b) - addr(a) > max_units);
        let span = hi.saturating_sub(first);
        let step = span.div_ceil(MAX_STARTS).max(1);
        let mut found = None;
        let mut k = first;
        while k < hi && addr(b) - addr(cands[k]) >= MIN_UNITS && checks < MAX_CHECKS {
            // No region starts at a handler's `move-exception`: no check spent there.
            if matches!(insns[cands[k]].1, Insn::MoveException { .. }) {
                k += step;
                continue;
            }
            checks += 1;
            if let Some(r) = check(body, flow, cands[k]..b, &replays, &regions) {
                found = Some((k, r));
                break;
            }
            k += step;
        }
        match found {
            Some((k, r)) => {
                replays.extend(r.entries.iter().filter_map(|e| match e {
                    Entry::Switch(s) => Some(*s),
                    Entry::At(_) => None,
                }));
                let mut r = r;
                r.reaches = r
                    .entries
                    .iter()
                    .map(|&e| flow.reaches(body, &r, e))
                    .collect();
                regions.push(r);
                hi = k;
            }
            None => hi -= 1,
        }
    }
    regions.reverse();
    regions
}
