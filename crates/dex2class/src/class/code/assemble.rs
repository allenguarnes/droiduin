//! Assembly passes behind [`CodeBuilder::finish`]: control-flow successors,
//! stack-depth data flow for `max_stack`, offset layout with `goto_w` widening of
//! far branches, and byte encoding including `tableswitch`/`lookupswitch` padding.
//!
//! Spec references: JVMS §4.7.3 (`Code`), §4.9.2 (structural constraints: stack
//! depth, 65535-byte limit), §6.5 (`goto_w`, `tableswitch`, `lookupswitch`).

use super::{CodeBuilder, GOTO, Label, Op};
use crate::{Error, Result};

const GOTO_W: u8 = 0xc8;
const MAX_CODE: usize = 65535;

impl CodeBuilder<'_> {
    /// Replaces `out` with the instructions control can reach from `i`.
    fn successors(
        &self,
        i: usize,
        pos: &impl Fn(Label) -> Result<usize>,
        out: &mut Vec<usize>,
    ) -> Result<()> {
        out.clear();
        match &self.insns[i].op {
            Op::Plain { bytes, .. } => {
                if !matches!(bytes[0], 0xac..=0xb1 | 0xbf) {
                    out.push(i + 1);
                }
            }
            Op::Branch { opcode, target } => {
                if *opcode != GOTO {
                    out.push(i + 1);
                }
                out.push(pos(*target)?);
            }
            Op::TableSwitch {
                targets, default, ..
            } => {
                out.push(pos(*default)?);
                for t in targets {
                    out.push(pos(*t)?);
                }
            }
            Op::LookupSwitch { pairs, default, .. } => {
                out.push(pos(*default)?);
                for (_, t) in pairs {
                    out.push(pos(*t)?);
                }
            }
        }
        Ok(())
    }

    /// Data-flow over the instruction graph: the stack depth at every reachable
    /// instruction must be unique; handlers are entered with depth 1. Returns
    /// `max_stack` and the depth before each instruction (`None` if unreachable).
    pub(super) fn max_stack(
        &self,
        pos: &impl Fn(Label) -> Result<usize>,
        handlers: &[(usize, usize, usize, u16)],
    ) -> Result<(u16, Vec<Option<u32>>)> {
        let mut depth: Vec<Option<u32>> = vec![None; self.insns.len()];
        let mut work = Vec::new();
        let mut succ = Vec::new();
        let mut max = 0u32;
        fn reach(
            depth: &mut [Option<u32>],
            work: &mut Vec<usize>,
            i: usize,
            d: u32,
            from: usize,
        ) -> Result<()> {
            match depth.get(i) {
                None => Err(Error(format!(
                    "insn {from}: control falls off the end of the code"
                ))),
                Some(None) => {
                    depth[i] = Some(d);
                    work.push(i);
                    Ok(())
                }
                Some(Some(old)) if *old == d => Ok(()),
                Some(Some(old)) => Err(Error(format!(
                    "insn {i}: stack depth {d} from insn {from} conflicts with {old}"
                ))),
            }
        }
        reach(&mut depth, &mut work, 0, 0, 0)?;
        while let Some(i) = work.pop() {
            let d = depth[i].unwrap();
            for &(s, e, t, _) in handlers {
                if (s..e).contains(&i) {
                    reach(&mut depth, &mut work, t, 1, i)?;
                }
            }
            let insn = &self.insns[i];
            let pops = insn.pops as u32;
            if pops > d {
                return Err(Error(format!(
                    "insn {i}: pops {pops} slots from a stack of {d}"
                )));
            }
            let nd = d - pops + insn.pushes as u32;
            self.successors(i, pos, &mut succ)?;
            for &s in &succ {
                reach(&mut depth, &mut work, s, nd, i)?;
            }
            // Includes the pushed values even when nothing follows (e.g. `athrow`).
            max = max.max(d).max(nd);
        }
        let max =
            u16::try_from(max).map_err(|_| Error(format!("max_stack {max} exceeds 65535")))?;
        Ok((max, depth))
    }

    fn size(&self, i: usize, offset: usize, wide: bool) -> usize {
        let pad = |o: usize| (4 - (o + 1) % 4) % 4;
        match &self.insns[i].op {
            Op::Plain { len, .. } => *len as usize,
            Op::Branch { opcode, .. } => match (wide, *opcode == GOTO) {
                (false, _) => 3,
                (true, true) => 5,
                // Inverted conditional (3) skipping a goto_w (5).
                (true, false) => 8,
            },
            Op::TableSwitch { targets, .. } => 1 + pad(offset) + 12 + 4 * targets.len(),
            Op::LookupSwitch { pairs, .. } => 1 + pad(offset) + 8 + 8 * pairs.len(),
        }
    }

    /// Assign offsets, widening branches whose displacement exceeds 16 bits until stable.
    /// Returns offsets for every instruction plus the end of code, and the wide flags.
    pub(super) fn layout(
        &self,
        pos: &impl Fn(Label) -> Result<usize>,
    ) -> Result<(Vec<usize>, Vec<bool>)> {
        let n = self.insns.len();
        let mut wide = vec![false; n];
        loop {
            let mut offsets = Vec::with_capacity(n + 1);
            let mut off = 0;
            for (i, &w) in wide.iter().enumerate() {
                offsets.push(off);
                off += self.size(i, off, w);
            }
            offsets.push(off);
            // Sizes only grow, so this bound holds for every later iteration.
            if off > MAX_CODE {
                return Err(Error(format!("code length {off} exceeds {MAX_CODE} bytes")));
            }
            let mut changed = false;
            for i in 0..n {
                if let Op::Branch { target, .. } = &self.insns[i].op
                    && !wide[i]
                {
                    let delta = offsets[pos(*target)?] as i64 - offsets[i] as i64;
                    if i16::try_from(delta).is_err() {
                        wide[i] = true;
                        changed = true;
                    }
                }
            }
            if !changed {
                return Ok((offsets, wide));
            }
        }
    }

    pub(super) fn encode(
        &self,
        pos: &impl Fn(Label) -> Result<usize>,
        offsets: &[usize],
        wide: &[bool],
    ) -> Result<Vec<u8>> {
        let mut out = Vec::with_capacity(offsets[self.insns.len()]);
        let rel = |from: usize, to: Label| -> Result<i32> {
            Ok(offsets[pos(to)?] as i32 - offsets[from] as i32)
        };
        for (i, insn) in self.insns.iter().enumerate() {
            debug_assert_eq!(out.len(), offsets[i]);
            match &insn.op {
                Op::Plain { bytes, len } => out.extend_from_slice(&bytes[..*len as usize]),
                Op::Branch { opcode, target } => {
                    let d = rel(i, *target)?;
                    if !wide[i] {
                        out.push(*opcode);
                        out.extend_from_slice(&(d as i16).to_be_bytes());
                    } else if *opcode == GOTO {
                        out.push(GOTO_W);
                        out.extend_from_slice(&d.to_be_bytes());
                    } else {
                        out.push(invert(*opcode));
                        out.extend_from_slice(&8i16.to_be_bytes());
                        out.push(GOTO_W);
                        out.extend_from_slice(&(d - 3).to_be_bytes());
                    }
                }
                Op::TableSwitch {
                    low,
                    targets,
                    default,
                } => {
                    out.push(0xaa);
                    while !out.len().is_multiple_of(4) {
                        out.push(0);
                    }
                    out.extend_from_slice(&rel(i, *default)?.to_be_bytes());
                    out.extend_from_slice(&low.to_be_bytes());
                    out.extend_from_slice(&(low + (targets.len() as i32 - 1)).to_be_bytes());
                    for t in targets {
                        out.extend_from_slice(&rel(i, *t)?.to_be_bytes());
                    }
                }
                Op::LookupSwitch { pairs, default } => {
                    out.push(0xab);
                    while !out.len().is_multiple_of(4) {
                        out.push(0);
                    }
                    out.extend_from_slice(&rel(i, *default)?.to_be_bytes());
                    out.extend_from_slice(&(pairs.len() as i32).to_be_bytes());
                    for (k, t) in pairs {
                        out.extend_from_slice(&k.to_be_bytes());
                        out.extend_from_slice(&rel(i, *t)?.to_be_bytes());
                    }
                }
            }
        }
        Ok(out)
    }
}

/// The opposite conditional: ifeq<->ifne, iflt<->ifge, ..., ifnull<->ifnonnull.
fn invert(opcode: u8) -> u8 {
    match opcode {
        0x99..=0xa6 => {
            if (opcode - 0x99).is_multiple_of(2) {
                opcode + 1
            } else {
                opcode - 1
            }
        }
        0xc6 => 0xc7,
        0xc7 => 0xc6,
        _ => unreachable!("not a conditional branch: {opcode:#x}"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::class::pool::ConstantPool;

    #[test]
    fn inverts_conditionals() {
        assert_eq!(invert(0x99), 0x9a); // ifeq -> ifne
        assert_eq!(invert(0x9c), 0x9b); // ifge -> iflt
        assert_eq!(invert(0xa4), 0xa3); // if_icmple -> if_icmpgt
        assert_eq!(invert(0xa5), 0xa6); // if_acmpeq -> if_acmpne
        assert_eq!(invert(0xc6), 0xc7);
    }

    #[test]
    fn tableswitch_up_to_int_max() {
        let mut pool = ConstantPool::default();
        let mut c = CodeBuilder::new(&mut pool, 49);
        let (a, b) = (c.new_label(), c.new_label());
        c.iconst(0);
        c.tableswitch(i32::MAX - 1, &[a, b], a);
        c.bind(a);
        c.bind(b);
        c.return_void();
        let code = c.finish(0).unwrap();
        // tableswitch, 2 bytes of padding, default, low, high.
        assert_eq!(code.bytes[12..16], i32::MAX.to_be_bytes());
    }

    #[test]
    fn stack_underflow_is_an_error() {
        let mut pool = ConstantPool::default();
        let mut c = CodeBuilder::new(&mut pool, 49);
        c.pop();
        c.return_void();
        assert!(c.finish(0).is_err());
    }
}
