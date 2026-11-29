//! Which slots the caller's stubs move between its locals and the carrier.
//!
//! A slot the caller's own code touches lives in a local there, and in the carrier for the
//! helpers. Moving every such slot at every entry and exit costs a load or store per slot
//! per stub, which in a method of hundreds of live registers and hundreds of stubs outgrows
//! the method itself. Three dataflow passes over the caller (its own instructions, and per
//! region one point per entry stub and per exit landing) move only what is stale:
//!
//! - **carrier current** (forward, must): no own instruction wrote the slot since the last
//!   entry stub, which stores the region's slots, or landing, after which the helper's
//!   writes are in the carrier. An entry stub stores the region's slots not current there.
//! - **local needed** (backward, may): own code may read the local, or an entry stub store
//!   it, before an own instruction or a region that writes it does (a region's landings
//!   load what it wrote and is needed). A landing loads what the region wrote and is needed.
//! - **local current** (forward, must): no region wrote the slot since the last own write
//!   or landing load. The caller's frames declare only these.
//!
//! The method's start counts as a stale carrier and current locals. Exceptions from own code
//! reach a handler with the state before the instruction for locals and after it for the
//! carrier (both the safe side); an outlined handler's `move-exception` stays a point, whose
//! write is the trampoline's store, before the region's entry after it. Exceptions leaving a
//! helper leave the method.

use super::super::Body;
use super::Entry;
use super::plan::Flow;
use crate::dex::Insn;

/// What one region looks like to the passes.
pub(super) struct RegionSlots<'r> {
    pub(super) range: std::ops::Range<usize>,
    pub(super) entries: &'r [Entry],
    pub(super) exits: &'r [usize],
    pub(super) reaches: &'r [Vec<bool>],
    /// Slots the helper reads or writes.
    pub(super) keep: &'r [bool],
    /// Slots the helper writes.
    pub(super) written: Vec<bool>,
}

#[derive(Clone, Copy)]
enum Point {
    /// An own instruction.
    Own,
    /// An instruction inside a region, not entered there: no point.
    Inert,
    /// An entry of region `.0`.
    Entry(usize),
    /// An exit's landing of region `.0`.
    Landing(usize),
}

/// The result: per point, rows of `words` bits by slot.
pub(in crate::translate::codegen) struct Sync {
    words: usize,
    /// Entry point per region and entry; landing point per region and exit.
    entry_pt: Vec<Vec<usize>>,
    landing_pt: Vec<Vec<usize>>,
    /// Per point: own locals current there (entries and landings: before their moves).
    local: Vec<u64>,
    /// Per entry point: slots its stub stores. Per landing point: slots it loads.
    moves: Vec<u64>,
}

fn has(row: &[u64], s: usize) -> bool {
    row.get(s / 64).is_some_and(|w| w >> (s % 64) & 1 != 0)
}

fn bits(words: usize, v: &[bool]) -> Vec<u64> {
    let mut row = vec![0; words];
    for (s, _) in v.iter().enumerate().filter(|x| *x.1) {
        row[s / 64] |= 1 << (s % 64);
    }
    row
}

impl Sync {
    /// Runs the passes. `own` marks the slots the caller's own code touches; `log` is its
    /// probe emission's accesses (see [`super::super::split::Touched::log`]).
    pub(super) fn new(
        body: &Body,
        flow: &Flow,
        regions: &[RegionSlots],
        own: &[bool],
        slots: usize,
        log: &[(u32, u16, bool)],
    ) -> Self {
        let n = body.insns.len();
        let words = slots.div_ceil(64).max(1);

        // Points: instructions, then per region its switch entries' and landings' points.
        let mut kind = vec![Point::Own; n];
        let mut entry_pt = Vec::with_capacity(regions.len());
        let mut landing_pt = Vec::with_capacity(regions.len());
        let mut in_region = vec![usize::MAX; n];
        for (r, region) in regions.iter().enumerate() {
            for i in region.range.clone() {
                kind[i] = Point::Inert;
                in_region[i] = r;
            }
        }
        for (r, region) in regions.iter().enumerate() {
            let mut es = Vec::with_capacity(region.entries.len());
            for &entry in region.entries {
                let p = match entry {
                    Entry::At(t) => t,
                    Entry::Switch(_) => {
                        kind.push(Point::Entry(r));
                        kind.len() - 1
                    }
                };
                kind[p] = Point::Entry(r);
                es.push(p);
            }
            entry_pt.push(es);
            landing_pt.push(
                (0..region.exits.len())
                    .map(|_| {
                        kind.push(Point::Landing(r));
                        kind.len() - 1
                    })
                    .collect::<Vec<_>>(),
            );
        }
        let points = kind.len();

        // Own instructions' reads and writes.
        let mut rd = vec![0u64; n * words];
        let mut wr = vec![0u64; n * words];
        for &(i, s, write) in log {
            let (i, s) = (i as usize, s as usize);
            if i < n && s < slots {
                let v = if write { &mut wr } else { &mut rd };
                v[i * words + s / 64] |= 1 << (s % 64);
            }
        }

        // Edges `(from, to, exceptional)`, by `from`.
        let mut edges: Vec<(u32, u32, bool)> = Vec::new();
        let target = |i: usize, d: usize| -> usize {
            let r = in_region[d];
            if r == usize::MAX {
                return d;
            }
            let switch = matches!(
                body.insns[i].1,
                Insn::PackedSwitch { .. } | Insn::SparseSwitch { .. }
            );
            match regions[r]
                .entries
                .iter()
                .position(|e| *e == Entry::Switch(i))
            {
                Some(e) if switch => entry_pt[r][e],
                _ => d,
            }
        };
        // Outlined `move-exception`s own code throws to: the caller's trampoline stores the
        // exception (logged at the handler) and enters the region after it.
        let mut tramps = Vec::new();
        let mut by_src = 0;
        for i in 0..n {
            if !matches!(kind[i], Point::Own) || body.types.frame(i).is_none() {
                continue;
            }
            if flow.falls[i] && i + 1 < n {
                edges.push((i as u32, i as u32 + 1, false));
            }
            while by_src < flow.by_src.len() && (flow.by_src[by_src].0 as usize) < i {
                by_src += 1;
            }
            for &(_, d) in flow.by_src[by_src..]
                .iter()
                .take_while(|e| e.0 as usize == i)
            {
                edges.push((i as u32, target(i, d as usize) as u32, false));
            }
            if flow.throws[i + 1] > flow.throws[i] {
                for (t, hs) in &flow.tries {
                    if t.contains(&i) {
                        for &h in hs {
                            edges.push((i as u32, h as u32, true));
                            if in_region[h] != usize::MAX {
                                tramps.push(h);
                            }
                        }
                    }
                }
            }
        }
        tramps.sort_unstable();
        tramps.dedup();
        for h in tramps {
            kind[h] = Point::Own;
            edges.push((h as u32, h as u32 + 1, false));
        }
        for (r, region) in regions.iter().enumerate() {
            for (e, &p) in entry_pt[r].iter().enumerate() {
                for (k, &l) in landing_pt[r].iter().enumerate() {
                    if region.reaches[e][k] {
                        edges.push((p as u32, l as u32, false));
                    }
                }
            }
            for (k, &l) in landing_pt[r].iter().enumerate() {
                edges.push((l as u32, region.exits[k] as u32, false));
            }
        }
        edges.sort_unstable_by_key(|e| e.0);
        let succ = |p: usize| {
            let lo = edges.partition_point(|e| (e.0 as usize) < p);
            edges[lo..].iter().take_while(move |e| e.0 as usize == p)
        };

        let own = bits(words, own);
        let keep: Vec<Vec<u64>> = regions.iter().map(|r| bits(words, r.keep)).collect();
        let written: Vec<Vec<u64>> = regions.iter().map(|r| bits(words, &r.written)).collect();
        let mut out = vec![0u64; words];

        // Carrier current, forward from the start (stale there).
        let mut cur = vec![!0u64; points * words];
        cur[..words].fill(0);
        let mut changed = true;
        while changed {
            changed = false;
            for p in 0..points {
                if matches!(kind[p], Point::Inert) {
                    continue;
                }
                for (w, o) in out.iter_mut().enumerate() {
                    let c = cur[p * words + w];
                    *o = match kind[p] {
                        Point::Own | Point::Inert => c & !wr[p * words + w],
                        Point::Entry(r) => c | keep[r][w],
                        Point::Landing(r) => c | written[r][w],
                    };
                }
                for &(_, to, _) in succ(p) {
                    let to = to as usize * words;
                    for (w, o) in out.iter().enumerate() {
                        let v = cur[to + w] & o;
                        changed |= v != cur[to + w];
                        cur[to + w] = v;
                    }
                }
            }
        }
        // Entry stores: the region's own slots stale in the carrier.
        let mut moves = vec![0u64; points * words];
        for p in 0..points {
            if let Point::Entry(r) = kind[p] {
                for w in 0..words {
                    moves[p * words + w] = keep[r][w] & own[w] & !cur[p * words + w];
                }
            }
        }

        // Local needed, backward.
        let mut need = vec![0u64; points * words];
        let (mut normal, mut exc) = (vec![0u64; words], vec![0u64; words]);
        changed = true;
        while changed {
            changed = false;
            for p in (0..points).rev() {
                if matches!(kind[p], Point::Inert) {
                    continue;
                }
                normal.fill(0);
                exc.fill(0);
                for &(_, to, x) in succ(p) {
                    let v = if x { &mut exc } else { &mut normal };
                    for (w, o) in v.iter_mut().enumerate() {
                        *o |= need[to as usize * words + w];
                    }
                }
                for w in 0..words {
                    let v = match kind[p] {
                        Point::Own | Point::Inert => {
                            rd[p * words + w] | normal[w] & !wr[p * words + w] | exc[w]
                        }
                        Point::Entry(..) => moves[p * words + w] | normal[w],
                        Point::Landing(r) => normal[w] & !written[r][w],
                    };
                    if v != need[p * words + w] {
                        need[p * words + w] = v;
                        changed = true;
                    }
                }
            }
        }
        // Landing loads: what the region wrote that its target needs.
        for (r, ls) in landing_pt.iter().enumerate() {
            for (k, &l) in ls.iter().enumerate() {
                let x = regions[r].exits[k];
                for w in 0..words {
                    moves[l * words + w] = written[r][w] & own[w] & need[x * words + w];
                }
            }
        }

        // Local current, forward from the start (all current there).
        let mut local = vec![!0u64; points * words];
        changed = true;
        while changed {
            changed = false;
            for p in 0..points {
                if matches!(kind[p], Point::Inert) {
                    continue;
                }
                for (w, o) in out.iter_mut().enumerate() {
                    let l = local[p * words + w];
                    *o = match kind[p] {
                        Point::Own | Point::Inert => l | wr[p * words + w],
                        Point::Entry(..) => l,
                        Point::Landing(r) => l & !written[r][w] | moves[p * words + w],
                    };
                }
                for &(_, to, x) in succ(p) {
                    let to = to as usize * words;
                    for (w, o) in out.iter().enumerate() {
                        // Exceptions leave before the instruction's writes.
                        let o = if x { local[p * words + w] } else { *o };
                        let v = local[to + w] & o;
                        changed |= v != local[to + w];
                        local[to + w] = v;
                    }
                }
            }
        }
        for p in 0..points {
            for w in 0..words {
                local[p * words + w] &= own[w];
                if let Point::Landing(r) = kind[p] {
                    local[p * words + w] &= !written[r][w];
                }
            }
        }
        Sync {
            words,
            entry_pt,
            landing_pt,
            local,
            moves,
        }
    }

    fn row(&self, p: usize) -> &[u64] {
        &self.local[p * self.words..(p + 1) * self.words]
    }

    /// Whether the local of slot `s` is current at instruction `i` (frames declare it).
    pub(in crate::translate::codegen) fn local(&self, i: usize, s: usize) -> bool {
        has(self.row(i), s)
    }

    /// Whether the landing of exit `k` of region `r` keeps slot `s` before its loads.
    pub(in crate::translate::codegen) fn landing_local(
        &self,
        r: usize,
        k: usize,
        s: usize,
    ) -> bool {
        has(self.row(self.landing_pt[r][k]), s)
    }

    /// Whether entry `e` of region `r` stores slot `s` into the carrier.
    pub(super) fn stores(&self, r: usize, e: usize, s: usize) -> bool {
        let p = self.entry_pt[r][e];
        has(&self.moves[p * self.words..(p + 1) * self.words], s)
    }

    /// Whether the landing of exit `k` of region `r` loads slot `s` from the carrier.
    pub(super) fn loads(&self, r: usize, k: usize, s: usize) -> bool {
        let p = self.landing_pt[r][k];
        has(&self.moves[p * self.words..(p + 1) * self.words], s)
    }
}
