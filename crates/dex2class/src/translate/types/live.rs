//! Register liveness: which categories of each register a later instruction may still read.
//!
//! Inference says which categories hold a valid value; most stay valid long after their last
//! read (an ambiguous `const` is valid as int and float, though only one is ever read). The
//! inferred frames are narrowed to the live categories ([`prune`]), so codegen stores only
//! values something reads, and stack map frames declare dead locals `Top`: smaller code,
//! fewer locals, and frames that mostly match their neighbours (compact frame forms).
//!
//! Backward dataflow over the dex instructions: a category of a register is live before an
//! instruction if the instruction reads it, or if it is live after and the instruction does
//! not write the register. Every read counts, in every category the instruction can take
//! (a superset of what codegen loads); a write kills only the register it names (not the
//! high half of a wide pair: keeping more live is always safe). Exception edges leave an
//! instruction before it writes, so a handler's live set joins the instruction's live-in.
//!
//! `this` while uninitialized stays declared wherever it is valid: the JVM carries
//! `flagThisUninit` through frames only in a local holding it (JVMS §4.10.1.4).

use super::*;

const ALL: u8 = INT | FLOAT | LONG | DOUBLE | REF;

/// One method, as inference saw it.
pub(super) struct Method<'a> {
    pub dex: &'a Dex,
    /// Types of the inferred frames, for array element categories.
    pub table: &'a TypeTable,
    pub insns: &'a [(Addr, Insn)],
    pub tries: &'a [Try],
    /// Handler instruction indices per try: try `k` owns `handlers[spans[k]..spans[k + 1]]`.
    pub handlers: &'a [usize],
    pub spans: &'a [usize],
    /// Dex registers (not the ghost).
    pub regs: usize,
    /// Category of the return type.
    pub ret: u8,
}

/// Narrows every reached pre-frame in `slots` (`width` slots per instruction, the dex
/// registers first) to the categories live there. `rejected` (sorted instruction indices)
/// only throw.
pub(super) fn prune(
    m: &Method,
    rejected: &[usize],
    slots: &mut [RegType],
    width: usize,
    reached: &[bool],
) {
    let (insns, regs, n) = (m.insns, m.regs, m.insns.len());
    if regs == 0 {
        return;
    }
    let at = |a: Addr| insns.binary_search_by_key(&a, |x| x.0).ok();
    // Successors, flat: normal ones of `i` in `succ[normal[i]..exc[i]]`, then handlers up
    // to `normal[i + 1]`.
    let (mut succ, mut normal, mut exc) = (Vec::new(), Vec::with_capacity(n + 1), vec![0; n]);
    for i in 0..n {
        normal.push(succ.len());
        if !reached[i] {
            exc[i] = succ.len();
            continue;
        }
        let (addr, insn) = &insns[i];
        let rejected = rejected.binary_search(&i).is_ok();
        if !rejected {
            use Insn::*;
            let falls = match insn {
                Goto { target } => {
                    succ.extend(at(*target));
                    false
                }
                Return { .. } | ReturnVoid | Throw { .. } => false,
                If { target, .. } | IfZ { target, .. } => {
                    succ.extend(at(*target));
                    true
                }
                PackedSwitch { targets, .. } => {
                    succ.extend(targets.iter().filter_map(|&t| at(t)));
                    true
                }
                SparseSwitch { cases, .. } => {
                    succ.extend(cases.iter().filter_map(|&(_, t)| at(t)));
                    true
                }
                _ => true,
            };
            if falls && i + 1 < n {
                succ.push(i + 1);
            }
        }
        exc[i] = succ.len();
        if rejected || can_throw(insn) {
            for (k, t) in m.tries.iter().enumerate() {
                if (t.start..t.end).contains(addr) {
                    succ.extend_from_slice(&m.handlers[m.spans[k]..m.spans[k + 1]]);
                }
            }
        }
    }
    normal.push(succ.len());
    // Predecessors, flat, by counting sort.
    let mut pred_at = vec![0usize; n + 1];
    for &s in &succ {
        pred_at[s + 1] += 1;
    }
    for i in 0..n {
        pred_at[i + 1] += pred_at[i];
    }
    let mut fill = pred_at.clone();
    let mut pred = vec![0usize; succ.len()];
    for i in 0..n {
        for &s in &succ[normal[i]..normal[i + 1]] {
            pred[fill[s]] = i;
            fill[s] += 1;
        }
    }

    let mut live = vec![0u8; n * regs];
    let mut out = vec![0u8; regs];
    let mut list: Vec<usize> = (0..n).filter(|&i| reached[i]).collect();
    let mut queued = reached.to_vec();
    while let Some(i) = list.pop() {
        queued[i] = false;
        out.fill(0);
        for &s in &succ[normal[i]..exc[i]] {
            or_into(&mut out, &live[s * regs..][..regs]);
        }
        if rejected.binary_search(&i).is_err() {
            transfer(m, &insns[i].1, &slots[i * width..][..regs], &mut out);
        }
        for &h in &succ[exc[i]..normal[i + 1]] {
            or_into(&mut out, &live[h * regs..][..regs]);
        }
        let row = &mut live[i * regs..][..regs];
        if *row == *out {
            continue;
        }
        row.copy_from_slice(&out);
        for &p in &pred[pred_at[i]..pred_at[i + 1]] {
            if !queued[p] {
                queued[p] = true;
                list.push(p);
            }
        }
    }

    for i in (0..n).filter(|&i| reached[i]) {
        let frame = &mut slots[i * width..][..regs];
        for (v, &l) in frame.iter_mut().zip(&live[i * regs..][..regs]) {
            let keep = match v.ref_type {
                Some(RefType::UninitThis) => l | REF,
                _ => l,
            };
            if v.cats & !keep != 0 {
                *v = v.only(keep);
            }
        }
    }
}

fn or_into(out: &mut [u8], row: &[u8]) {
    for (o, &r) in out.iter_mut().zip(row) {
        *o |= r;
    }
}

/// Turns the live set after `insn` into the one before it (normal flow only). `pre` is the
/// inferred frame before `insn`.
fn transfer(m: &Method, insn: &Insn, pre: &[RegType], live: &mut [u8]) {
    use Insn::*;
    let dst = match insn {
        // A move reads what is read of its copy.
        Move { dst, src, .. } => {
            let read = live.get_mut(*dst as usize).map_or(0, std::mem::take);
            if let Some(l) = live.get_mut(*src as usize) {
                *l |= read;
            }
            return;
        }
        MoveResult { dst, .. }
        | MoveException { dst }
        | Const { dst, .. }
        | ConstWide { dst, .. }
        | ConstString { dst, .. }
        | ConstClass { dst, .. }
        | ConstMethodHandle { dst, .. }
        | ConstMethodType { dst, .. }
        | InstanceOf { dst, .. }
        | ArrayLength { dst, .. }
        | NewInstance { dst, .. }
        | NewArray { dst, .. }
        | Cmp { dst, .. }
        | ArrayGet { dst, .. }
        | InstanceGet { dst, .. }
        | StaticGet { dst, .. }
        | Unary { dst, .. }
        | Binary { dst, .. }
        | BinaryLit { dst, .. } => Some(*dst),
        _ => None,
    };
    if let Some(l) = dst.and_then(|d| live.get_mut(d as usize)) {
        *l = 0;
    }
    let mut add = |r: Reg, cats: u8| {
        if let Some(l) = live.get_mut(r as usize) {
            *l |= cats;
        }
    };
    uses(m, insn, pre, &mut add);
}

/// Calls `add` with every register `insn` reads and the categories it may read it in.
fn uses(m: &Method, insn: &Insn, pre: &[RegType], add: &mut impl FnMut(Reg, u8)) {
    let d = m.dex;
    let field_cat = |f: u32| type_cat(d, d.fields[f as usize].ty);
    // Arguments of a call to `proto`, after a receiver if `recv`.
    let args_of = |proto: Option<u32>, recv: bool, args: &[Reg], add: &mut dyn FnMut(Reg, u8)| {
        let Some(p) = proto.and_then(|p| d.protos.get(p as usize)) else {
            args.iter().for_each(|&r| add(r, ALL));
            return;
        };
        let mut k = 0;
        if recv {
            if let Some(&r) = args.first() {
                add(r, REF);
            }
            k = 1;
        }
        for &t in &p.params {
            let c = type_cat(d, t);
            if let Some(&r) = args.get(k) {
                add(r, c);
            }
            k += if c & WIDE != 0 { 2 } else { 1 };
        }
        args.iter().skip(k).for_each(|&r| add(r, ALL));
    };
    use Insn::*;
    match insn {
        Nop
        | Goto { .. }
        | ReturnVoid
        | Move { .. }
        | MoveResult { .. }
        | MoveException { .. }
        | Const { .. }
        | ConstWide { .. }
        | ConstString { .. }
        | ConstClass { .. }
        | ConstMethodHandle { .. }
        | ConstMethodType { .. }
        | NewInstance { .. }
        | StaticGet { .. } => {}
        Return { kind, src } => {
            let c = kind_mask(*kind) & m.ret;
            add(*src, if c == 0 { kind_mask(*kind) } else { c });
        }
        MonitorEnter { reg }
        | MonitorExit { reg }
        | Throw { reg }
        | CheckCast { reg, .. }
        | InstanceOf { src: reg, .. }
        | ArrayLength { array: reg, .. }
        | FillArrayData { array: reg, .. }
        | InstanceGet { object: reg, .. } => add(*reg, REF),
        NewArray { size: reg, .. }
        | PackedSwitch { reg, .. }
        | SparseSwitch { reg, .. }
        | BinaryLit { src: reg, .. } => add(*reg, INT),
        FilledNewArray { ty, args } => {
            let b = &d.strings[d.types[*ty as usize] as usize];
            let c = match cat_of_bytes(b.get(1..).unwrap_or(&[])) {
                0 => ALL,
                c => c,
            };
            args.iter().for_each(|&r| add(r, c));
        }
        Cmp { op, a, b, .. } => {
            let c = match op {
                CmpOp::Long => LONG,
                CmpOp::LtFloat | CmpOp::GtFloat => FLOAT,
                CmpOp::LtDouble | CmpOp::GtDouble => DOUBLE,
            };
            add(*a, c);
            add(*b, c);
        }
        If { a, b, .. } => {
            add(*a, INT | REF);
            add(*b, INT | REF);
        }
        IfZ { reg, .. } => add(*reg, INT | REF),
        ArrayGet { array, index, .. } => {
            add(*array, REF);
            add(*index, INT);
        }
        ArrayPut {
            kind,
            src,
            array,
            index,
        } => {
            // The element category of the inferred array type (codegen stores only that one:
            // a `const-wide` into a `long[]` needs no dead double), every category of the
            // kind when the array type is unknown or null.
            let t = pre
                .get(*array as usize)
                .and_then(|v| v.ref_type)
                .unwrap_or(RefType::Unknown);
            let c = match m.table.elem_cat(d, t, *kind) {
                Some(c) if c != 0 => c,
                _ => match kind {
                    MemberKind::Int => INT | FLOAT,
                    MemberKind::Wide => WIDE,
                    MemberKind::Object => REF,
                    _ => INT,
                },
            };
            add(*src, c);
            add(*array, REF);
            add(*index, INT);
        }
        InstancePut {
            src, object, field, ..
        } => {
            add(*src, field_cat(*field));
            add(*object, REF);
        }
        StaticPut { src, field, .. } => add(*src, field_cat(*field)),
        Invoke { kind, method, args } => {
            let proto = d.methods.get(*method as usize).map(|m| m.proto);
            args_of(proto, *kind != InvokeKind::Static, args, add);
        }
        InvokePolymorphic { proto, args, .. } => args_of(Some(*proto), true, args, add),
        InvokeCustom { call_site, args } => {
            let proto = match d.call_sites.get(*call_site as usize).and_then(|s| s.get(2)) {
                Some(EncodedValue::MethodType(p)) => Some(*p),
                _ => None,
            };
            args_of(proto, false, args, add);
        }
        Unary { op, src, .. } => add(*src, unary_cats(*op).0),
        Binary { op, ty, a, b, .. } => {
            let c = num_cat(*ty);
            let shift = matches!(op, BinaryOp::Shl | BinaryOp::Shr | BinaryOp::Ushr);
            add(*a, c);
            add(*b, if shift { INT } else { c });
        }
    }
}
