//! Stack map frames for class version 50+: the [`VType`] verification types,
//! [`CodeBuilder::frame`] registration, the check in `finish` that every
//! instruction the type checker needs a frame at has one, and `StackMapTable`
//! encoding with the compact frame forms.
//!
//! The writer does no type inference: callers supply full frames, the writer
//! only validates their placement and encodes them.
//!
//! Spec references: JVMS §4.7.4 (`StackMapTable`), §4.10.1 (verification by
//! type checking: where frames are required).

use super::{CodeBuilder, GOTO, Label, Op};
use crate::{Error, Result};

/// A verification type (JVMS §4.10.1.2) in a frame passed to [`CodeBuilder::frame`].
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub enum VType {
    Top,
    /// Also `boolean`, `byte`, `char` and `short`.
    Int,
    Float,
    Long,
    Double,
    Null,
    /// `this` in a constructor before the super/this `<init>` call.
    UninitializedThis,
    /// Internal name (`java/lang/String`) or array descriptor (`[I`).
    Object(String),
    /// The result of the `new` instruction bound at the label, before `<init>`.
    Uninitialized(Label),
}

/// [`VType`] with the class interned, so frames are `Copy` and cheap to compare.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Item {
    Top,
    Int,
    Float,
    Long,
    Double,
    Null,
    UninitThis,
    Object(u16),
    Uninit(Label),
}

impl Item {
    fn slots(self) -> u32 {
        match self {
            Item::Long | Item::Double => 2,
            _ => 1,
        }
    }
}

/// One registered frame: `locals` then `stack` items starting at `start`.
#[derive(Debug)]
struct Frame {
    label: Label,
    start: u32,
    locals: u16,
    stack: u16,
}

/// All frames of one method; items stored flat to avoid a `Vec` per frame.
#[derive(Debug, Default)]
pub(super) struct Frames {
    items: Vec<Item>,
    list: Vec<Frame>,
}

impl Frames {
    fn get(&self, k: usize) -> (&[Item], &[Item]) {
        let f = &self.list[k];
        let s = f.start as usize;
        let l = s + f.locals as usize;
        (&self.items[s..l], &self.items[l..l + f.stack as usize])
    }
}

const NO_FRAME: u32 = u32::MAX;

impl CodeBuilder<'_> {
    /// Register the frame at `at` (class version 50+; ignored below).
    ///
    /// `locals` is indexed by JVM slot: a `Long`/`Double` at slot n is followed
    /// by `Top` at n+1 (dropped when encoding). Trailing `Top`s may be omitted.
    /// `stack` lists values bottom to top, one entry per value (a `Long` is one
    /// entry).
    ///
    /// `finish` requires a frame at every branch, switch and handler target and
    /// at every instruction following `goto`, a return, `athrow` or a switch.
    pub fn frame(&mut self, at: Label, locals: &[VType], stack: &[VType]) {
        if self.version < 50 {
            return;
        }
        let start = self.frames.items.len();
        let mut i = 0;
        while i < locals.len() {
            let it = self.item(&locals[i]);
            self.frames.items.push(it);
            i += 1;
            if matches!(it, Item::Long | Item::Double) {
                match locals.get(i) {
                    Some(VType::Top) => i += 1,
                    None => {}
                    Some(_) => {
                        self.frames.items.truncate(start);
                        return self.fail(format!(
                            "frame at label {}: {:?} in slot {} is not followed by Top",
                            at.0,
                            locals[i - 1],
                            i - 1
                        ));
                    }
                }
            }
        }
        while self.frames.items.len() > start && self.frames.items.last() == Some(&Item::Top) {
            self.frames.items.pop();
        }
        let n_locals = self.frames.items.len() - start;
        for v in stack {
            let it = self.item(v);
            self.frames.items.push(it);
        }
        let (Ok(start), Ok(locals), Ok(stack)) = (
            u32::try_from(start),
            u16::try_from(n_locals),
            u16::try_from(stack.len()),
        ) else {
            return self.fail("frame too large");
        };
        self.frames.list.push(Frame {
            label: at,
            start,
            locals,
            stack,
        });
    }

    fn item(&mut self, v: &VType) -> Item {
        match v {
            VType::Top => Item::Top,
            VType::Int => Item::Int,
            VType::Float => Item::Float,
            VType::Long => Item::Long,
            VType::Double => Item::Double,
            VType::Null => Item::Null,
            VType::UninitializedThis => Item::UninitThis,
            VType::Object(name) => Item::Object(self.pool.class(name)),
            VType::Uninitialized(l) => Item::Uninit(*l),
        }
    }

    /// Validate frame placement and encode the `StackMapTable` body (empty when
    /// the method needs no frames). `depth` is the stack depth per instruction.
    pub(super) fn stack_map(
        &self,
        pos: &impl Fn(Label) -> Result<usize>,
        handlers: &[(usize, usize, usize, u16)],
        offsets: &[usize],
        wide: &[bool],
        depth: &[Option<u32>],
        max_locals: u16,
    ) -> Result<Vec<u8>> {
        let n = self.insns.len();
        // Frame index registered at each instruction.
        let mut at = vec![NO_FRAME; n];
        for (k, f) in self.frames.list.iter().enumerate() {
            let i = pos(f.label)?;
            if i >= n {
                return Err(Error(format!(
                    "frame at label {} is past the code",
                    f.label.0
                )));
            }
            if at[i] != NO_FRAME {
                if self.frames.get(at[i] as usize) != self.frames.get(k) {
                    return Err(Error(format!(
                        "conflicting frames at insn {i} (label {})",
                        f.label.0
                    )));
                }
                continue;
            }
            at[i] = k as u32;
            self.check_frame(k, i, pos, depth, max_locals)?;
        }

        let missing = |i: usize| at[i] == NO_FRAME;
        let need = |l: Label, what: &str| -> Result<()> {
            let i = pos(l)?;
            if missing(i) {
                return Err(Error(format!(
                    "{what} label {} (offset {}) has no frame",
                    l.0, offsets[i]
                )));
            }
            Ok(())
        };
        for (&(_, _, t, _), h) in handlers.iter().zip(&self.handlers) {
            if missing(t) {
                need(h.handler, "exception handler")?;
            }
        }
        for (i, insn) in self.insns.iter().enumerate() {
            let ends_block = match &insn.op {
                Op::Plain { bytes, .. } => matches!(bytes[0], 0xac..=0xb1 | 0xbf),
                Op::Branch { opcode, target } => {
                    need(*target, "branch target")?;
                    // ponytail: a widened conditional becomes `if!cond +8; goto_w`, which
                    // makes the fallthrough both a branch target and the instruction after
                    // a `goto_w`. The writer cannot infer its frame (the frame before the
                    // branch minus the popped operands), so the caller must register one.
                    if wide[i] && *opcode != GOTO && i + 1 < n && missing(i + 1) {
                        return Err(Error(format!(
                            "insn {i}: conditional branch widened to goto_w needs a frame at \
                             its fallthrough (offset {})",
                            offsets[i + 1]
                        )));
                    }
                    *opcode == GOTO
                }
                Op::TableSwitch {
                    targets, default, ..
                } => {
                    need(*default, "switch target")?;
                    targets.iter().try_for_each(|t| need(*t, "switch target"))?;
                    true
                }
                Op::LookupSwitch { pairs, default } => {
                    need(*default, "switch target")?;
                    pairs.iter().try_for_each(|p| need(p.1, "switch target"))?;
                    true
                }
            };
            // The type checker needs a frame here even when the code is dead.
            if ends_block && i + 1 < n && missing(i + 1) {
                return Err(Error(format!(
                    "insn {} (offset {}) follows an unconditional transfer but has no frame",
                    i + 1,
                    offsets[i + 1]
                )));
            }
        }

        if self.frames.list.is_empty() {
            return Ok(Vec::new());
        }
        let uninit = |l: Label| pos(l).map_or(0, |j| offsets[j] as u16);
        let mut out = Vec::with_capacity(2 + 8 * self.frames.list.len());
        out.extend_from_slice(&[0, 0]);
        let mut count = 0u16;
        let mut prev: Option<(usize, &[Item])> = None;
        for (i, &k) in at.iter().enumerate() {
            if k == NO_FRAME {
                continue;
            }
            let (locals, stack) = self.frames.get(k as usize);
            let off = offsets[i];
            let delta = prev.map_or(off, |(p, _)| off - p - 1) as u16;
            write_frame(&mut out, delta, prev.map(|p| p.1), locals, stack, &uninit);
            prev = Some((off, locals));
            count += 1;
        }
        out[..2].copy_from_slice(&count.to_be_bytes());
        Ok(out)
    }

    /// Check frame `k`, placed at instruction `i`, against the computed stack
    /// depth, `max_locals`, and its `Uninitialized` labels.
    fn check_frame(
        &self,
        k: usize,
        i: usize,
        pos: &impl Fn(Label) -> Result<usize>,
        depth: &[Option<u32>],
        max_locals: u16,
    ) -> Result<()> {
        let label = self.frames.list[k].label.0;
        let (locals, stack) = self.frames.get(k);
        let stack_slots: u32 = stack.iter().map(|t| t.slots()).sum();
        if let Some(d) = depth[i]
            && d != stack_slots
        {
            return Err(Error(format!(
                "frame at label {label}: {stack_slots} stack slots but the stack depth is {d}"
            )));
        }
        let local_slots: u32 = locals.iter().map(|t| t.slots()).sum();
        if local_slots > max_locals as u32 {
            return Err(Error(format!(
                "frame at label {label}: {local_slots} local slots exceed max_locals {max_locals}"
            )));
        }
        for t in locals.iter().chain(stack) {
            if let Item::Uninit(l) = t {
                let j = pos(*l)?;
                if !matches!(self.insns.get(j).map(|x| &x.op), Some(Op::Plain { bytes, .. }) if bytes[0] == 0xbb)
                {
                    return Err(Error(format!(
                        "frame at label {label}: Uninitialized label {} is not at a `new`",
                        l.0
                    )));
                }
            }
        }
        Ok(())
    }
}

/// Encode one `stack_map_frame`, choosing the most compact form relative to the
/// previous frame's locals. With no previous frame (the first explicit one,
/// whose predecessor is the implicit frame from the method descriptor, which
/// the writer does not know) it always writes a `full_frame`.
fn write_frame(
    out: &mut Vec<u8>,
    delta: u16,
    prev: Option<&[Item]>,
    locals: &[Item],
    stack: &[Item],
    uninit: &impl Fn(Label) -> u16,
) {
    let u16 = |out: &mut Vec<u8>, v: u16| out.extend_from_slice(&v.to_be_bytes());
    if let Some(prev) = prev {
        if locals == prev {
            match (stack, delta) {
                ([], 0..=63) => return out.push(delta as u8),
                ([], _) => {
                    out.push(251);
                    return u16(out, delta);
                }
                ([s], 0..=63) => {
                    out.push(64 + delta as u8);
                    return write_item(out, *s, uninit);
                }
                ([s], _) => {
                    out.push(247);
                    u16(out, delta);
                    return write_item(out, *s, uninit);
                }
                _ => {}
            }
        } else if stack.is_empty() {
            if locals.len() < prev.len()
                && prev.len() - locals.len() <= 3
                && prev.starts_with(locals)
            {
                out.push(251 - (prev.len() - locals.len()) as u8);
                return u16(out, delta);
            }
            if locals.len() > prev.len()
                && locals.len() - prev.len() <= 3
                && locals.starts_with(prev)
            {
                out.push(251 + (locals.len() - prev.len()) as u8);
                u16(out, delta);
                for t in &locals[prev.len()..] {
                    write_item(out, *t, uninit);
                }
                return;
            }
        }
    }
    out.push(255);
    u16(out, delta);
    u16(out, locals.len() as u16);
    for t in locals {
        write_item(out, *t, uninit);
    }
    u16(out, stack.len() as u16);
    for t in stack {
        write_item(out, *t, uninit);
    }
}

fn write_item(out: &mut Vec<u8>, t: Item, uninit: &impl Fn(Label) -> u16) {
    let (tag, extra) = match t {
        Item::Top => (0, None),
        Item::Int => (1, None),
        Item::Float => (2, None),
        Item::Double => (3, None),
        Item::Long => (4, None),
        Item::Null => (5, None),
        Item::UninitThis => (6, None),
        Item::Object(c) => (7, Some(c)),
        Item::Uninit(l) => (8, Some(uninit(l))),
    };
    out.push(tag);
    if let Some(v) = extra {
        out.extend_from_slice(&v.to_be_bytes());
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::class::code::{Cond, JType};
    use crate::class::pool::ConstantPool;

    fn frame(delta: u16, prev: Option<&[Item]>, locals: &[Item], stack: &[Item]) -> Vec<u8> {
        let mut out = Vec::new();
        write_frame(&mut out, delta, prev, locals, stack, &|_| 0x1234);
        out
    }

    #[test]
    fn compact_forms() {
        use Item::*;
        let p: &[Item] = &[Int, Long, Object(9)];
        // First frame: always full.
        assert_eq!(frame(5, None, &[Int], &[]), [255, 0, 5, 0, 1, 1, 0, 0]);
        // same / same_frame_extended.
        assert_eq!(frame(63, Some(p), p, &[]), [63]);
        assert_eq!(frame(64, Some(p), p, &[]), [251, 0, 64]);
        // same_locals_1_stack_item / extended.
        assert_eq!(frame(2, Some(p), p, &[Float]), [66, 2]);
        assert_eq!(
            frame(100, Some(p), p, &[Uninit(Label(0))]),
            [247, 0, 100, 8, 0x12, 0x34]
        );
        // chop 1..3, append 1..3.
        assert_eq!(frame(1, Some(p), &[Int, Long], &[]), [250, 0, 1]);
        assert_eq!(frame(1, Some(p), &[], &[]), [248, 0, 1]);
        assert_eq!(
            frame(1, Some(&[Int]), &[Int, Double, Top], &[]),
            [253, 0, 1, 3, 0]
        );
        assert_eq!(frame(1, Some(&[]), p, &[]), [254, 0, 1, 1, 4, 7, 0, 9]);
        // Full: more than 3 appended, a changed local, or locals change with a stack.
        assert_eq!(frame(0, Some(&[]), &[Int; 4], &[])[0], 255);
        assert_eq!(frame(0, Some(p), &[Int, Long, Null], &[])[0], 255);
        assert_eq!(
            frame(0, Some(p), &[Int], &[Int]),
            [255, 0, 0, 0, 1, 1, 0, 1, 1]
        );
        assert_eq!(frame(0, Some(p), p, &[Int, Int])[0], 255);
    }

    /// Slot-indexed locals: the Top after a Long is dropped and trailing Tops trimmed.
    #[test]
    fn slot_locals_and_validation() {
        let mut pool = ConstantPool::default();
        let mut c = CodeBuilder::new(&mut pool, 52);
        let (top, end) = (c.new_label(), c.new_label());
        c.lconst(0);
        c.store(JType::Long, 0);
        c.iconst(0);
        c.store(JType::Int, 2);
        let full = [VType::Long, VType::Top, VType::Int, VType::Top, VType::Top];
        c.frame(top, &full, &[]);
        c.bind(top);
        c.load(JType::Int, 2);
        c.if_zero(Cond::Ne, end);
        c.iinc(2, 1);
        c.goto(top);
        c.frame(end, &[VType::Long, VType::Top], &[]);
        c.bind(end);
        c.return_void();
        let code = c.finish(4).unwrap();
        let map = code.stack_map.unwrap();
        // 2 frames: full [Long, Int] at offset 4, then chop 1 at offset 14.
        assert_eq!(map, [0, 2, 255, 0, 4, 0, 2, 4, 1, 0, 0, 250, 0, 9]);

        let mut pool = ConstantPool::default();
        let mut c = CodeBuilder::new(&mut pool, 52);
        let l = c.new_label();
        c.goto(l);
        c.bind(l);
        c.return_void();
        let err = c.finish(0).unwrap_err();
        assert!(err.0.contains("branch target label 0"), "{err}");

        let mut pool = ConstantPool::default();
        let mut c = CodeBuilder::new(&mut pool, 52);
        c.frame(Label(0), &[VType::Long, VType::Int], &[]);
        assert!(c.finish(2).unwrap_err().0.contains("not followed by Top"));
    }
}
