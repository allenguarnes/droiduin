//! Dex try blocks to the JVM exception table, and the handler trampolines that
//! enter each handler instruction (JVMS §4.7.3 `exception_table`, §4.10.1.6).

use super::{Emitted, Gen};
use crate::Result;
use crate::class::Label;
use crate::desc::internal;
use crate::dex::Insn;
use crate::translate::types::{REF, can_throw};
use crate::translate::{Supers, Translator};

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

/// Whether a catch of `catch` (an internal name) can catch a failure to load a class,
/// a `LinkageError` (`NoClassDefFoundError`, `IllegalAccessError`, ...): it is
/// `LinkageError`, one of its superclasses or subclasses, or a class whose superclass
/// chain is unknown.
fn catches_linkage_error(t: &Translator, catch: &str) -> bool {
    if matches!(catch, "java/lang/Throwable" | "java/lang/Error") {
        return true;
    }
    let mut c = catch.to_owned();
    for _ in 0..64 {
        match c.as_str() {
            "java/lang/LinkageError" => return true,
            // Exception, or an ancestor other than LinkageError: not a LinkageError.
            "java/lang/Throwable"
            | "java/lang/Error"
            | "java/lang/Exception"
            | "java/lang/RuntimeException" => return false,
            _ => {}
        }
        match t.supers(&c) {
            Some(Supers {
                superclass: Some(s),
                ..
            }) => c = s,
            Some(_) => return false,
            None => return true,
        }
    }
    true
}

impl Gen<'_, '_> {
    /// Whether a handler of a try covering instruction `i` can catch a failure to load a
    /// class: a catch-all, or a catch that [`catches_linkage_error`].
    pub(super) fn catches_load_failure(&self, i: usize) -> bool {
        let addr = self.insns[i].0;
        self.tries
            .iter()
            .filter(|t| (t.start..t.end).contains(&addr))
            .any(|t| {
                t.catch_all.is_some()
                    || t.catches.iter().any(|&(ty, _)| {
                        catches_linkage_error(self.t, internal(&self.dex.type_desc(ty)))
                    })
            })
    }

    /// Exception table and handler trampolines, after the body.
    ///
    /// Each dex try becomes one JVM range per run of throwing instructions (code-free
    /// instructions don't break a run; non-throwing ones and result stores do), with
    /// the try's catches in order, then its catch-all.
    pub(super) fn exceptions(&mut self, emitted: &[Emitted]) -> Result<()> {
        let tries = self.tries;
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
            if let Some(t) = self.touched.as_deref_mut() {
                t.at = handler as u32; // The store of its `move-exception`.
            }
            let target = match self.insns[handler].1 {
                Insn::MoveException { dst } => {
                    self.def(handler, dst, REF);
                    // In a caller, an outlined handler is entered after it.
                    match emitted[handler] {
                        Emitted::Outlined => handler + 1,
                        _ => handler,
                    }
                }
                _ => {
                    self.c.pop();
                    handler
                }
            };
            self.c.goto(self.labels[target]);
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
