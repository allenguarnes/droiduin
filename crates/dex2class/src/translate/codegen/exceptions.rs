//! Dex try blocks to the JVM exception table, and the handler trampolines that
//! enter each handler instruction (JVMS §4.7.3 `exception_table`, §4.10.1.6).

use super::{Emitted, Gen};
use crate::Result;
use crate::class::Label;
use crate::desc::internal;
use crate::dex::{Insn, Try};
use crate::translate::types::{REF, can_throw};

/// An exception handler's entry: binds `label`, stores or pops the exception, jumps to `handler`.
#[derive(Debug, Clone, Copy)]
pub(super) struct Trampoline {
    /// Instruction index of the handler.
    pub(super) handler: usize,
    pub(super) label: Label,
    /// Shared catch type of the try entries targeting it; `None` = `java/lang/Throwable`.
    pub(super) catch: Option<u32>,
}

/// The catch type a handler trampoline sees: the type of every try entry that
/// targets the handler when they agree, else `None` (`java/lang/Throwable`).
/// `entry` is `None` for a catch-all. `prev` is the result so far (`None` for the first entry).
fn merge_catch(prev: Option<Option<u32>>, entry: Option<u32>) -> Option<u32> {
    match prev {
        None => entry,
        Some(p) if p == entry => p,
        Some(_) => None,
    }
}

impl Gen<'_, '_> {
    /// Exception table and handler trampolines, after the body.
    ///
    /// Each dex try becomes one JVM range per run of throwing instructions (code-free
    /// instructions don't break a run; non-throwing ones and result stores do), with
    /// the try's catches in order, then its catch-all.
    pub(super) fn exceptions(&mut self, tries: &[Try], emitted: &[Emitted]) -> Result<()> {
        if tries.is_empty() {
            return Ok(());
        }
        let end = self.c.new_label();
        self.c.bind(end);
        let mut runs: Vec<(Label, Label)> = Vec::new();
        let n = self.insns.len();
        for t in tries {
            let a = self.insns.partition_point(|(x, _)| *x < t.start);
            let b = self.insns.partition_point(|(x, _)| *x < t.end);
            runs.clear();
            let mut open = false;
            for (i, &e) in emitted.iter().enumerate().take(b).skip(a) {
                match e {
                    Emitted::Nothing => continue,
                    // The helper call there must not be covered.
                    Emitted::Outlined => {
                        open = false;
                        continue;
                    }
                    _ => {}
                }
                if !can_throw(&self.insns[i].1) {
                    open = false;
                    continue;
                }
                let stop = match self.store_at[i] {
                    Some(l) => l,
                    None if i + 1 < n => self.labels[i + 1],
                    None => end,
                };
                match runs.last_mut() {
                    Some(r) if open => r.1 = stop,
                    _ => runs.push((self.labels[i], stop)),
                }
                open = self.store_at[i].is_none();
            }
            for &(s, e) in &runs {
                let handlers = t.catches.iter().map(|&(ty, h)| (Some(ty), h));
                for (ty, h) in handlers.chain(t.catch_all.map(|h| (None, h))) {
                    let hi = self.at(h);
                    let k = match self.tramps.iter().position(|x| x.handler == hi) {
                        Some(k) => {
                            let x = &mut self.tramps[k];
                            x.catch = merge_catch(Some(x.catch), ty);
                            k
                        }
                        None => {
                            let label = self.c.new_label();
                            self.tramps.push(Trampoline {
                                handler: hi,
                                label,
                                catch: ty,
                            });
                            self.tramps.len() - 1
                        }
                    };
                    let desc = ty.map(|ty| self.dex.type_desc(ty));
                    let tramp = self.tramps[k].label;
                    self.c.try_catch(s, e, tramp, desc.as_deref().map(internal));
                }
            }
        }
        for k in 0..self.tramps.len() {
            let Trampoline { handler, label, .. } = self.tramps[k];
            self.c.bind(label);
            match self.insns[handler].1 {
                Insn::MoveException { dst } => self.def(handler, dst, REF),
                _ => self.c.pop(),
            }
            self.c.goto(self.labels[handler]);
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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
