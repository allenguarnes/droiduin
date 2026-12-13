//! Method bodies: dex instructions to JVM bytecode (class file version 52), guided
//! by [`super::types::infer`].
//!
//! - **Locals:** one JVM local per (dex register, category), allocated on first
//!   use. Parameters are allocated first, in order, so they land in the JVM
//!   parameter slots (receiver in slot 0; in a constructor that reuses the receiver
//!   register before its super call, slot 0 is the ghost of `MethodTypes::ghost`).
//! - **Defs** store into every category the value is still valid and live in at the
//!   next instruction (from the inferred frames), so ambiguous constants get a typed
//!   copy per category something reads; a dead value is popped. **Uses** load the category the consumer needs. A use
//!   that needs a specific class of a reference whose type paths disagree on
//!   (frames say `java/lang/Object`) gets a `checkcast`.
//! - **Exceptions:** JVM ranges cover only the code of dex instructions that can
//!   throw (the JVM verifier merges every covered instruction's locals into the
//!   handler, dex only the throwing ones), and end before an instruction stores
//!   its result (the verifier also merges the locals after a store). Handlers
//!   enter through a trampoline after the body that stores or pops the
//!   exception, then jumps to the handler instruction, so a handler that is also
//!   a branch target sees an empty stack. See [`exceptions`].
//! - **Size:** a method over the JVM's 64 KB code limit is split into chained
//!   parts where no control flow crosses ([`split`]), else regions of it move into
//!   helpers called from where they were ([`outline`]); big `fill-array-data` tables are
//!   string constants copied in at run time ([`fill`]).
//! - **Static values** a `ConstantValue` cannot carry are assigned at the start of
//!   `<clinit>` ([`statics`]).
//! - **Frames** ([`frames`]) are registered after the whole method is emitted, at
//!   every instruction the type checker needs one: branch and switch targets,
//!   code after an unconditional transfer, handler instructions, trampolines.
//! - **Missing classes:** HotSpot's verifier loads the classes an assignability check
//!   needs (a value passed, stored, returned or thrown as a different class; a catch
//!   type) and fails the whole class when one does not exist. ART's verifier only
//!   soft-fails: the method runs, and an instruction fails when it runs and resolves the
//!   missing class (an `invoke` of its method, a field of it). So a value whose check would
//!   load a missing class gets a `checkcast` to the type it is used as: the verifier then
//!   compares names, and the code fails where ART's would (a `null` passes, as on ART), not
//!   at the method's entry. A catch of a missing type is dropped (ART never matches it).
//!   Field types and signatures load nothing.

mod bridge;
mod bypass;
mod exceptions;
mod fill;
mod frames;
mod init;
mod invoke;
mod outline;
mod redirect;
mod split;
mod statics;

pub(crate) use bridge::Tables as AccessTables;
pub(crate) use bypass::{Marks as BypassMarks, stub_code as bypass_stub_code};
use exceptions::Trampoline;
pub(crate) use frames::FrameBuf;
use frames::{Locals, width};
pub use init::MARKER as BYPASS_MARKER;
pub(crate) use init::{SyntheticInit, synthetic_init, synthetic_inits};
pub(crate) use redirect::{is_bypass_class, is_lsposed_class};
use split::TOO_LONG;
pub(crate) use statics::{any as has_runtime_statics, clinit as statics_clinit};

use crate::class::{ArithOp, ClassFile, Code, CodeBuilder, Cond, HandleKind, JStr, JType, Label};
use crate::desc::{self, internal};
use crate::dex::*;
use crate::translate::types::{
    DOUBLE, FLOAT, INT, LONG, MethodTypes, REF, RefType, RegType, TypeId, WIDE, can_throw,
    cat_of_desc, infer, method_name, move_cats, num_cat, unary_cats,
};
use crate::translate::{ClassKind, Translator, meta};
use crate::{Error, Result};

/// The JVM `Code` for `method`, built with `cf.code()`. `None` for abstract and native methods.
pub(crate) fn method_code(
    t: &Translator,
    def: &ClassDef,
    method: &Method,
    cf: &mut ClassFile,
    buf: &mut FrameBuf,
) -> Result<Option<Code>> {
    let dex = t.dex;
    let Some(code) = &method.code else {
        return Ok(None);
    };
    // The verifier loads every catch type; ART skips one it cannot resolve.
    let missing = |&(ty, _): &(u32, Addr)| t.kind(ty) == ClassKind::Missing;
    let without_missing;
    let (method, code) = if code.tries.iter().any(|tr| tr.catches.iter().any(missing)) {
        let mut m = method.clone();
        if let Some(c) = &mut m.code {
            for tr in &mut c.tries {
                tr.catches.retain(|c| !missing(c));
            }
        }
        without_missing = m;
        (
            &without_missing,
            without_missing.code.as_ref().unwrap_or(code),
        )
    } else {
        (method, code)
    };
    let fail = |at: Option<Addr>, e: Error| {
        let at = at.map_or(String::new(), |a| format!(" @{a:#06x}"));
        Error(format!(
            "codegen: {}{at}: {}",
            method_name(dex, method.method),
            e.0
        ))
    };
    let insns = decode(&code.insns).map_err(|e| fail(None, e))?;
    dex.check_refs(&insns).map_err(|e| fail(None, e))?;
    // The parameters (and receiver) are types and fit the registers that hold them, as
    // ART's verifier demands: the slots below are assigned from them.
    let params = &dex.protos[dex.methods[method.method as usize].proto as usize].params;
    let cats: Vec<u8> = params
        .iter()
        .map(|&t| cat_of_desc(&dex.type_desc(t)))
        .collect();
    let wide = cats.iter().map(|&c| width(c)).sum::<u16>()
        + u16::from(method.access & access::STATIC == 0);
    if cats.contains(&0) || wide > code.ins || code.ins > code.registers {
        return Err(fail(
            None,
            Error("parameters are no types or do not fit the registers".into()),
        ));
    }
    let types = infer(dex, def.ty, method, &insns)?;
    let clinit = access::STATIC | access::CONSTRUCTOR;
    let body = Body {
        t,
        def,
        method,
        code,
        insns: &insns,
        types: &types,
        statics: method.access & clinit == clinit && statics::any(dex, def),
    };
    // Over 64 KB, the method is split into parts.
    let mut layout = None;
    match body.emit_framed(cf, buf, Scope::Whole, &mut layout) {
        Err((at, e)) if e.0.contains(TOO_LONG) => match layout {
            Some(layout) => split::emit_parts(&body, cf, buf, &layout).or_else(|(at, e)| {
                match e.0.contains(split::UNSPLITTABLE) {
                    true => outline::emit_outlined(&body, cf, buf, &layout),
                    false => Err((at, e)),
                }
            }),
            _ => Err((at, e)),
        },
        r => r,
    }
    .map(Some)
    .map_err(|(at, e)| fail(at, e))
}

/// Code for `method` that throws a new `error` (internal name) with message `message`.
fn throw_code(
    dex: &Dex,
    method: &Method,
    cf: &mut ClassFile,
    error: &str,
    message: &str,
) -> Result<Code> {
    let proto = &dex.protos[dex.methods[method.method as usize].proto as usize];
    let recv = (method.access & access::STATIC == 0) as u16;
    let params: u16 = proto
        .params
        .iter()
        .map(|&t| width(cat_of_desc(&dex.type_desc(t))))
        .sum();
    let mut c = cf.code();
    throw_new(&mut c, error, message);
    c.finish(recv + params)
}

/// `throw new <error>(message)`, `error` an internal name.
pub(crate) fn throw_new(c: &mut CodeBuilder, error: &str, message: &str) {
    c.new_(error);
    c.dup();
    c.ldc_str(message);
    c.invokespecial(error, "<init>", "(Ljava/lang/String;)V");
    c.athrow();
}

/// Everything one method's code generation reads.
struct Body<'a> {
    t: &'a Translator<'a>,
    def: &'a ClassDef,
    method: &'a Method,
    code: &'a crate::dex::Code,
    insns: &'a [(Addr, Insn)],
    types: &'a MethodTypes,
    /// A `<clinit>` that first assigns static values ([`statics`]).
    statics: bool,
}

/// What [`Body::emit`] emits.
#[derive(Clone, Copy)]
enum Scope<'p, 'l> {
    /// The whole method.
    Whole,
    /// One part of a split method ([`split`]).
    Part(&'p split::Part<'l>),
    /// The method around its outlined regions ([`outline`]).
    Caller(&'p outline::Caller<'l>),
    /// One outlined region's helper.
    Helper(&'p outline::Helper<'l>),
}

/// What an instruction emitted.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Emitted {
    Nothing,
    /// Code that can continue to the next instruction.
    Falls,
    /// Code ending in an unconditional transfer (goto, return, throw, switch).
    Ends,
    /// Nothing: the instruction is in a region outlined into a helper ([`outline`]).
    Outlined,
}

impl Body<'_> {
    /// [`Self::emit`] without `touched`. Over 32 KB a conditional branch may widen to
    /// `goto_w`, whose fallthrough then needs a frame: rare, so only then it emits again
    /// with a frame after every conditional branch.
    fn emit_framed(
        &self,
        cf: &mut ClassFile,
        buf: &mut FrameBuf,
        scope: Scope,
        layout: &mut Option<Locals>,
    ) -> std::result::Result<Code, (Option<Addr>, Error)> {
        match self.emit(cf, buf, false, scope, layout, None) {
            Err((_, e)) if e.0.contains("widened to goto_w") => {
                self.emit(cf, buf, true, scope, layout, None)
            }
            r => r,
        }
    }

    /// Emits what `scope` says: the method, a part of it (see [`split`]), or the method
    /// around outlined regions or one of their helpers (see [`outline`]). `cond_frames`
    /// registers a frame after every conditional branch. Leaves the final slot map in
    /// `layout`, also when the code turns out too long. With `touched`, records there the
    /// slots the instructions read and write. Errors carry the address of the failing
    /// instruction, if any.
    fn emit(
        &self,
        cf: &mut ClassFile,
        buf: &mut FrameBuf,
        cond_frames: bool,
        scope: Scope,
        layout: &mut Option<Locals>,
        touched: Option<&mut split::Touched>,
    ) -> std::result::Result<Code, (Option<Addr>, Error)> {
        let (dex, code, insns) = (self.t.dex, self.code, self.insns);
        let mut c = cf.code();
        let labels: Vec<Label> = (0..insns.len()).map(|_| c.new_label()).collect();
        let mut index = vec![u32::MAX; code.insns.len()];
        for (i, (a, _)) in insns.iter().enumerate() {
            index[*a as usize] = i as u32;
        }
        let mref = dex.methods[self.method.method as usize];
        let proto = &dex.protos[mref.proto as usize];
        let mut g = Gen {
            t: self.t,
            dex,
            def: self.def,
            insns,
            tries: &code.tries,
            types: self.types,
            index,
            labels,
            locals: Locals::new(self.types.regs()),
            c,
            ret: cat_of_desc(&dex.type_desc(proto.return_type)),
            ret_ty: proto.return_type,
            split: None,
            touched,
            carrier: None,
            store_at: vec![None; insns.len()],
            news: Vec::new(),
            ends: false,
            tramps: Vec::new(),
            outline: None,
            replays: Vec::new(),
            helper: None,
            stub_frames: Vec::new(),
        };

        // Instructions that need a frame beyond those `frames` finds (see `outline`).
        let mut need = Vec::new();
        let mut cs = 0;
        let range = match scope {
            Scope::Part(p) => {
                g.locals = p.layout.clone();
                g.carrier = p.enter(&mut g.c, &mut g.locals);
                if p.range.start == 0 && self.statics {
                    statics::assign(self.t, self.def, &mut g.c).map_err(|e| (None, e))?;
                }
                p.range.clone()
            }
            Scope::Helper(h) => {
                g.locals = h.layout.clone();
                cs = g.locals.extra();
                g.helper = Some(cs);
                if !h.probe {
                    g.carrier = Some((&h.region.keep, cs));
                }
                g.helper_entries(self, buf, h, cs, &mut need);
                h.region.range.clone()
            }
            Scope::Whole | Scope::Caller(_) => {
                if let Scope::Caller(caller) = scope {
                    g.locals = caller.layout.clone();
                }
                // Parameters first: they take the JVM parameter slots in order. A
                // constructor's ghost takes the receiver's slot, and the receiver register
                // a copy, when the dex overwrites it while `this` is uninitialized.
                let recv = code.registers - code.ins;
                let ghost = self.types.ghost();
                let mut r = recv;
                if self.method.access & access::STATIC == 0 {
                    g.locals.slot(ghost.unwrap_or(r), REF);
                    r += 1;
                }
                for &t in &proto.params {
                    let cat = cat_of_desc(&dex.type_desc(t));
                    g.locals.slot(r, cat);
                    r += width(cat);
                }
                if ghost.is_some() {
                    g.c.load(JType::Ref, 0);
                    let s = g.locals.slot(recv, REF);
                    g.c.store(JType::Ref, s);
                }
                if let Scope::Caller(caller) = scope {
                    cs = g.locals.extra();
                    if !caller.probe {
                        g.carrier = Some((&caller.keep, cs));
                    }
                    g.caller_prologue(self, buf, caller, cs);
                    g.outline = Some(caller);
                    for (r, region) in caller.regions.iter().enumerate() {
                        for e in &region.entries {
                            if let outline::Entry::Switch(s) = *e {
                                let l = g.c.new_label();
                                g.replays.push((s, r, l));
                            }
                        }
                    }
                }
                if self.statics {
                    statics::assign(self.t, self.def, &mut g.c).map_err(|e| (None, e))?;
                }
                0..insns.len()
            }
        };

        let mut emitted = vec![Emitted::Nothing; insns.len()];
        let (mut i, mut next_region) = (range.start, 0);
        while i < range.end {
            if let Some(caller) = g.outline
                && let Some(region) = caller.regions.get(next_region)
                && region.range.start == i
            {
                g.caller_stubs(self, buf, caller, next_region, cs);
                emitted[region.range.clone()].fill(Emitted::Outlined);
                need.extend_from_slice(&region.exits);
                need.push(region.range.end);
                i = region.range.end;
                next_region += 1;
                continue;
            }
            g.c.bind(g.labels[i]);
            if let Some(t) = g.touched.as_deref_mut() {
                t.at = i as u32;
            }
            if let Some(pre) = self.types.frame(i) {
                g.split = can_throw(&insns[i].1).then_some(i);
                emitted[i] = g.insn(i, pre).map_err(|e| (Some(insns[i].0), e))?;
            }
            i += 1;
        }
        g.split = None;
        match scope {
            Scope::Part(p) => {
                if let Some(next) = &p.next {
                    next.call(&mut g.c, g.ret);
                }
            }
            Scope::Helper(h) => g.helper_exits(self, buf, h, cs),
            _ => {}
        }
        let none = |e| (None, e);
        g.exceptions(&emitted).map_err(none)?;
        g.frames(&emitted, cond_frames, buf, &need);
        let max_locals = g.locals.max().map_err(none)?;
        *layout = Some(g.locals);
        g.c.finish(max_locals).map_err(none)
    }
}

struct Gen<'a, 'c> {
    t: &'a Translator<'a>,
    dex: &'a Dex,
    def: &'a ClassDef,
    insns: &'a [(Addr, Insn)],
    /// Try blocks, without catches of missing classes.
    tries: &'a [Try],
    types: &'a MethodTypes,
    /// Instruction index by address; `u32::MAX` inside an instruction.
    index: Vec<u32>,
    /// One label per instruction, bound at its first emitted byte.
    labels: Vec<Label>,
    locals: Locals,
    c: CodeBuilder<'c>,
    /// Category and dex type of the return value.
    ret: u8,
    ret_ty: u32,
    /// The instruction being emitted, while it can throw and has stored nothing yet.
    split: Option<usize>,
    /// Where to record the slots instructions read and write.
    touched: Option<&'c mut split::Touched>,
    /// In a part entered through a carrier (see [`split`]): the slots it touches, the only
    /// ones its frames declare, and the carrier's slot.
    carrier: Option<(&'c [bool], u16)>,
    /// Per instruction: a label bound before its first store, which ends its try ranges.
    store_at: Vec<Option<Label>>,
    /// `(new-instance address, label at its `new`)`, by address.
    news: Vec<(Addr, Label)>,
    /// The current instruction ended in an unconditional transfer mid-way (`throw null`).
    ends: bool,
    tramps: Vec<Trampoline>,
    /// Emitting the method around outlined regions ([`outline`]).
    outline: Option<&'c outline::Caller<'c>>,
    /// In such a caller: `(switch, region, label)`, where the switch sends the keys that
    /// lead into the region (the helper replays the switch).
    replays: Vec<(usize, usize, Label)>,
    /// In an outlined region's helper: the carrier's slot.
    helper: Option<u16>,
    /// Frames of the stubs `outline` adds.
    stub_frames: Vec<(Label, outline::StubFrame)>,
}

impl Gen<'_, '_> {
    fn load(&mut self, cat: u8, r: Reg) {
        let s = self.locals.slot(r, cat);
        if let Some(t) = &mut self.touched {
            t.mark(s, false);
        }
        self.c.load(jt(cat), s);
    }

    fn store(&mut self, cat: u8, r: Reg) {
        if let Some(i) = self.split.take() {
            let l = self.c.new_label();
            self.c.bind(l);
            self.store_at[i] = Some(l);
        }
        let s = self.locals.slot(r, cat);
        if let Some(t) = &mut self.touched {
            t.mark(s, true);
        }
        self.c.store(jt(cat), s);
    }

    /// Loads reference `r` for a use that needs it to be of dex type `ty`. When
    /// paths disagree on its type, the frames say `java/lang/Object`, so it gets a
    /// `checkcast` (not to interfaces: the verifier treats them as `Object`, and
    /// dex does not guarantee the cast would succeed).
    fn load_ref(&mut self, pre: &[RegType], r: Reg, ty: u32) {
        self.load(REF, r);
        let desc = self.dex.type_desc(ty);
        match Self::ref_type(pre, r) {
            RefType::Unknown => {
                if desc != "Ljava/lang/Object;" && !self.t.is_interface(ty) {
                    self.c.checkcast(internal(&desc));
                }
            }
            RefType::Known(from) => self.check_assign(from, &desc, Some(ty)),
            _ => {}
        }
    }

    /// Casts the value of type `from` on the stack to `to` (a descriptor, with its type index
    /// if any) when the verifier's check that it is assignable would load a missing class.
    fn check_assign(&mut self, from: TypeId, to: &str, to_ty: Option<u32>) {
        if to_ty == Some(from.0) {
            return;
        }
        let from_ty = (from.0 < self.dex.types.len() as u32).then_some(from.0);
        let from = self.types.desc(self.dex, from);
        if self.t.assign_loads_missing(&from, from_ty, to, to_ty) {
            self.c.checkcast(internal(to));
        }
    }

    /// Loads array `r` for an access of `kind` (`None` for `arraylength`). An array
    /// whose type paths disagree on is cast to the array type the access implies.
    fn load_array(&mut self, pre: &[RegType], r: Reg, kind: Option<MemberKind>) -> Result<()> {
        self.load(REF, r);
        if Self::ref_type(pre, r) == RefType::Unknown {
            // Disagreeing paths must still agree on the element kind; for a
            // reference or `arraylength`, every reference array is an `Object[]`.
            let to = match kind {
                None | Some(MemberKind::Object) => "[Ljava/lang/Object;",
                Some(MemberKind::Boolean) => "[Z",
                Some(MemberKind::Byte) => "[B",
                Some(MemberKind::Char) => "[C",
                Some(MemberKind::Short) => "[S",
                Some(k) => return Err(Error(format!("v{r} is an array of unknown type ({k:?})"))),
            };
            self.c.checkcast(to);
        }
        Ok(())
    }

    /// Loads invoke arguments `args` for parameter types `params`.
    fn load_args(&mut self, pre: &[RegType], params: &[u32], args: &[Reg]) {
        let mut a = 0;
        for &t in params {
            let cat = cat_of_desc(&self.dex.type_desc(t));
            if cat == REF {
                self.load_ref(pre, args[a], t);
            } else {
                self.load(cat, args[a]);
            }
            a += width(cat) as usize;
        }
    }

    /// Categories `r` is valid in after instruction `i` (the pre-frame of `i + 1`,
    /// its only normal successor when `i` defines a register).
    fn post(&self, i: usize, r: Reg) -> u8 {
        self.types.frame(i + 1).map_or(0, |f| f[r as usize].cats)
    }

    /// Stores the value of category `cat` on the stack into `dst`, or drops it when
    /// `dst` is dead in that category after instruction `i`.
    fn def(&mut self, i: usize, dst: Reg, cat: u8) {
        if self.post(i, dst) & cat != 0 {
            self.store(cat, dst);
        } else if cat & WIDE != 0 {
            self.c.pop2();
        } else {
            self.c.pop();
        }
    }

    /// Delivers the pending result of instruction `i` (category `cat`, 0 for void)
    /// to a following `move-result`, which then emits nothing.
    fn result(&mut self, i: usize, cat: u8) {
        if cat == 0 {
            return;
        }
        match self.insns.get(i + 1) {
            Some((_, Insn::MoveResult { dst, .. })) => self.def(i + 1, *dst, cat),
            _ if cat & WIDE != 0 => self.c.pop2(),
            _ => self.c.pop(),
        }
    }

    /// Instruction index of `addr`.
    fn at(&self, addr: Addr) -> usize {
        self.index[addr as usize] as usize
    }

    fn label(&self, addr: Addr) -> Label {
        self.labels[self.at(addr)]
    }

    fn ref_type(pre: &[RegType], r: Reg) -> RefType {
        pre[r as usize].ref_type.unwrap_or(RefType::Unknown)
    }

    /// `throw null`: an access through an always-null reference.
    fn throw_null(&mut self) {
        self.c.aconst_null();
        self.c.athrow();
        self.ends = true;
    }

    /// Emits instruction `i`, whose pre-frame is `pre`.
    fn insn(&mut self, i: usize, pre: &[RegType]) -> Result<Emitted> {
        use Insn::*;
        let d = self.dex;
        let code = |any: bool| {
            if any {
                Emitted::Falls
            } else {
                Emitted::Nothing
            }
        };
        if let Some(msg) = self.types.rejection(i) {
            // ART rejects the class; only this path fails here (see `MethodTypes::rejected`).
            throw_new(&mut self.c, "java/lang/VerifyError", msg);
            return Ok(Emitted::Ends);
        }
        let insn = &self.insns[i].1;
        match insn {
            // Consumed by the preceding invoke / filled-new-array, or by the handler trampoline.
            Nop | MoveResult { .. } | MoveException { .. } => return Ok(Emitted::Nothing),
            Move { kind, dst, src } => {
                let cats = self.post(i, *dst) & move_cats(*kind, pre[*src as usize]);
                for cat in each_cat(cats) {
                    self.load(cat, *src);
                    self.store(cat, *dst);
                }
                return Ok(code(cats != 0));
            }
            ReturnVoid => match self.helper {
                Some(cs) => self.helper_return(cs, None),
                None => self.c.return_void(),
            },
            Return { src, .. } if self.helper.is_some() => {
                let cs = self.helper.unwrap_or_default();
                self.helper_return(cs, Some((pre, *src)));
            }
            Return { src, .. } => {
                if self.ret == REF {
                    self.load_ref(pre, *src, self.ret_ty);
                } else {
                    self.load(self.ret, *src);
                }
                self.c.return_value(jt(self.ret));
            }
            Const { dst, value } => {
                let cats = self.post(i, *dst);
                for cat in each_cat(cats) {
                    match cat {
                        INT => self.c.iconst(*value),
                        FLOAT => self.c.fconst(f32::from_bits(*value as u32)),
                        _ => self.c.aconst_null(), // REF only when value == 0
                    }
                    self.store(cat, *dst);
                }
                return Ok(code(cats != 0));
            }
            ConstWide { dst, value } => {
                let cats = self.post(i, *dst) & WIDE;
                for cat in each_cat(cats) {
                    if cat == LONG {
                        self.c.lconst(*value);
                    } else {
                        self.c.dconst(f64::from_bits(*value as u64));
                    }
                    self.store(cat, *dst);
                }
                return Ok(code(cats != 0));
            }
            ConstString { dst, string } => {
                self.c
                    .ldc_str(JStr::from_mutf8(d.strings[*string as usize].as_slice()));
                self.def(i, *dst, REF);
            }
            ConstClass { dst, ty } => {
                // Loading a class runs no initializer, so an unread class constant is
                // dropped (class preloaders name thousands, each costing metaspace on
                // HotSpot), unless a handler sees it fail: feature checks such as
                // `try { X.class } catch (NoClassDefFoundError e)`.
                if self.post(i, *dst) & REF == 0 && !self.catches_load_failure(i) {
                    return Ok(Emitted::Nothing);
                }
                self.c.ldc_class(internal(&d.type_desc(*ty)));
                self.def(i, *dst, REF);
            }
            ConstMethodHandle { dst, handle } => {
                let h = self.handle(*handle)?;
                self.c
                    .ldc_method_handle(h.kind, &h.owner, &h.name, &h.desc, h.interface);
                self.def(i, *dst, REF);
            }
            ConstMethodType { dst, proto } => {
                self.c.ldc_method_type(&meta::method_descriptor(d, *proto)?);
                self.def(i, *dst, REF);
            }
            MonitorEnter { reg } => {
                self.load(REF, *reg);
                self.c.monitorenter();
            }
            MonitorExit { reg } => {
                self.load(REF, *reg);
                self.c.monitorexit();
            }
            CheckCast { reg, ty } => {
                self.load(REF, *reg);
                self.c.checkcast(internal(&d.type_desc(*ty)));
                self.def(i, *reg, REF);
            }
            InstanceOf { dst, src, ty } => {
                self.load(REF, *src);
                self.c.instanceof(internal(&d.type_desc(*ty)));
                self.def(i, *dst, INT);
            }
            ArrayLength { dst, array } => {
                self.load_array(pre, *array, None)?;
                self.c.arraylength();
                self.def(i, *dst, INT);
            }
            NewInstance { dst, ty } => {
                let l = self.c.new_label();
                self.c.bind(l);
                self.news.push((self.insns[i].0, l));
                let desc = d.type_desc(*ty);
                let class = internal(&desc);
                self.c.new_(redirect::new_class(class).unwrap_or(class));
                self.def(i, *dst, REF);
            }
            NewArray { dst, size, ty } => {
                self.load(INT, *size);
                self.new_array(&d.type_desc(*ty));
                self.def(i, *dst, REF);
            }
            FilledNewArray { ty, args } => {
                let desc = d.type_desc(*ty);
                let elem = desc.get(1..).unwrap_or("");
                let (cat, et) = (cat_of_desc(elem), jtype_of_desc(elem));
                if cat & WIDE != 0 {
                    return Err(Error(format!("filled-new-array of wide type {desc}")));
                }
                self.c.iconst(args.len() as i32);
                self.new_array(&desc);
                for (k, &r) in args.iter().enumerate() {
                    self.c.dup();
                    self.c.iconst(k as i32);
                    self.load(cat, r);
                    self.c.array_store(et);
                }
                self.result(i, REF);
            }
            FillArrayData {
                array,
                element_width,
                data,
            } => self.fill_array_data(pre, *array, *element_width, data)?,
            Throw { reg } => {
                self.load(REF, *reg);
                match Self::ref_type(pre, *reg) {
                    RefType::Unknown => self.c.checkcast("java/lang/Throwable"),
                    RefType::Known(t) => self.check_assign(t, "Ljava/lang/Throwable;", None),
                    _ => {}
                }
                self.c.athrow();
            }
            Goto { target } => {
                let l = self.label(*target);
                self.c.goto(l);
            }
            PackedSwitch {
                reg,
                first_key,
                targets,
            } => {
                if targets.is_empty() {
                    return Ok(Emitted::Nothing);
                }
                let ls: Vec<Label> = targets
                    .iter()
                    .map(|&t| self.switch_label(i, self.at(t)))
                    .collect();
                self.load(INT, *reg);
                self.c.tableswitch(*first_key, &ls, self.labels[i + 1]);
            }
            SparseSwitch { reg, cases } => {
                if cases.is_empty() {
                    return Ok(Emitted::Nothing);
                }
                let pairs: Vec<(i32, Label)> = cases
                    .iter()
                    .map(|&(k, t)| (k, self.switch_label(i, self.at(t))))
                    .collect();
                self.load(INT, *reg);
                self.c.lookupswitch(&pairs, self.labels[i + 1]);
            }
            Cmp { op, dst, a, b } => {
                let cat = match op {
                    CmpOp::Long => LONG,
                    CmpOp::LtFloat | CmpOp::GtFloat => FLOAT,
                    CmpOp::LtDouble | CmpOp::GtDouble => DOUBLE,
                };
                self.load(cat, *a);
                self.load(cat, *b);
                match op {
                    CmpOp::Long => self.c.lcmp(),
                    CmpOp::LtFloat => self.c.fcmpl(),
                    CmpOp::GtFloat => self.c.fcmpg(),
                    CmpOp::LtDouble => self.c.dcmpl(),
                    CmpOp::GtDouble => self.c.dcmpg(),
                }
                self.def(i, *dst, INT);
            }
            If { op, a, b, target } => {
                let l = self.label(*target);
                let common = pre[*a as usize].cats & pre[*b as usize].cats;
                if common & INT != 0 {
                    self.load(INT, *a);
                    self.load(INT, *b);
                    self.c.if_icmp(cond(*op), l);
                } else {
                    self.load(REF, *a);
                    self.load(REF, *b);
                    match op {
                        IfOp::Eq => self.c.if_acmpeq(l),
                        IfOp::Ne => self.c.if_acmpne(l),
                        _ => return Err(Error(format!("ordered compare {op:?} of references"))),
                    }
                }
            }
            IfZ { op, reg, target } => {
                let l = self.label(*target);
                if pre[*reg as usize].cats & INT != 0 {
                    self.load(INT, *reg);
                    self.c.if_zero(cond(*op), l);
                } else {
                    self.load(REF, *reg);
                    match op {
                        IfOp::Eq => self.c.ifnull(l),
                        IfOp::Ne => self.c.ifnonnull(l),
                        _ => return Err(Error(format!("ordered compare {op:?} of a reference"))),
                    }
                }
            }
            ArrayGet {
                kind,
                dst,
                array,
                index,
            } => {
                if let Some((cat, et)) = self.elem(pre, *kind, *array)? {
                    self.load_array(pre, *array, Some(*kind))?;
                    self.load(INT, *index);
                    self.c.array_load(et);
                    self.def(i, *dst, cat);
                }
            }
            ArrayPut {
                kind,
                src,
                array,
                index,
            } => {
                if let Some((cat, et)) = self.elem(pre, *kind, *array)? {
                    self.load_array(pre, *array, Some(*kind))?;
                    self.load(INT, *index);
                    self.load(cat, *src);
                    self.c.array_store(et);
                }
            }
            InstanceGet {
                dst, object, field, ..
            } => {
                let f = d.fields[*field as usize];
                self.load_ref(pre, *object, f.class);
                let cat = self.field(pre, 0xb4, *field, Some(*object));
                self.def(i, *dst, cat);
            }
            InstancePut {
                src, object, field, ..
            } => {
                let f = d.fields[*field as usize];
                self.load_ref(pre, *object, f.class);
                self.load_args(pre, &[f.ty], &[*src]);
                self.field(pre, 0xb5, *field, Some(*object));
            }
            StaticGet { dst, field, .. } => {
                let cat = self.field(pre, 0xb2, *field, None);
                self.def(i, *dst, cat);
            }
            StaticPut { src, field, .. } => {
                let ty = d.fields[*field as usize].ty;
                self.load_args(pre, &[ty], &[*src]);
                self.field(pre, 0xb3, *field, None);
            }
            Invoke { kind, method, args } => self.invoke(i, pre, *kind, *method, args)?,
            InvokePolymorphic {
                method,
                proto,
                args,
            } => {
                // Signature polymorphic (JVMS §2.9.3): the call site's own descriptor.
                let m = d.methods[*method as usize];
                let p = &d.protos[*proto as usize];
                self.load_ref(pre, args[0], m.class);
                self.load_args(pre, &p.params, &args[1..]);
                let owner = d.type_desc(m.class);
                let desc = meta::method_descriptor(d, *proto)?;
                self.c
                    .invokevirtual(internal(&owner), &d.str(m.name), &desc);
                self.result(i, cat_of_desc(&d.type_desc(p.return_type)));
            }
            InvokeCustom { call_site, args } => self.invoke_custom(i, pre, *call_site, args)?,
            Unary { op, dst, src } => {
                let (s, r) = unary_cats(*op);
                self.load(s, *src);
                use UnaryOp::*;
                match op {
                    NegInt | NegLong | NegFloat | NegDouble => self.c.arith(ArithOp::Neg, jt(s)),
                    NotInt => {
                        self.c.iconst(-1);
                        self.c.arith(ArithOp::Xor, JType::Int);
                    }
                    NotLong => {
                        self.c.lconst(-1);
                        self.c.arith(ArithOp::Xor, JType::Long);
                    }
                    IntToByte => self.c.convert(JType::Int, JType::Byte),
                    IntToChar => self.c.convert(JType::Int, JType::Char),
                    IntToShort => self.c.convert(JType::Int, JType::Short),
                    _ => self.c.convert(jt(s), jt(r)),
                }
                self.def(i, *dst, r);
            }
            Binary { op, ty, dst, a, b } => {
                let cat = num_cat(*ty);
                let shift = matches!(op, BinaryOp::Shl | BinaryOp::Shr | BinaryOp::Ushr);
                self.load(cat, *a);
                self.load(if shift { INT } else { cat }, *b);
                self.c.arith(arith(*op), jt(cat));
                self.def(i, *dst, cat);
            }
            BinaryLit { op, dst, src, lit } => {
                if *op == LitOp::Add && dst == src && i16::try_from(*lit).is_ok() {
                    if self.post(i, *dst) & INT != 0 {
                        let s = self.locals.slot(*dst, INT);
                        if let Some(t) = &mut self.touched {
                            t.mark(s, false);
                            t.mark(s, true);
                        }
                        self.c.iinc(s, *lit as i16);
                    }
                    return Ok(Emitted::Falls);
                }
                if *op == LitOp::Rsub {
                    self.c.iconst(*lit);
                    self.load(INT, *src);
                    self.c.arith(ArithOp::Sub, JType::Int);
                } else {
                    self.load(INT, *src);
                    self.c.iconst(*lit);
                    self.c.arith(lit_arith(*op), JType::Int);
                }
                self.def(i, *dst, INT);
            }
        }
        let ends = std::mem::take(&mut self.ends)
            || matches!(
                insn,
                Goto { .. }
                    | Return { .. }
                    | ReturnVoid
                    | Throw { .. }
                    | PackedSwitch { .. }
                    | SparseSwitch { .. }
            );
        Ok(if ends { Emitted::Ends } else { Emitted::Falls })
    }

    /// `newarray`/`anewarray` for array type `desc`, size on the stack.
    fn new_array(&mut self, desc: &str) {
        let elem = desc.get(1..).unwrap_or("");
        match jtype_of_desc(elem) {
            JType::Ref => self.c.anewarray(internal(elem)),
            t => self.c.newarray(t),
        }
    }

    /// Element (category, JVM type) of an array access, or `None` after emitting a
    /// `throw null` when the array is always null (the access throws an NPE).
    fn elem(
        &mut self,
        pre: &[RegType],
        kind: MemberKind,
        array: Reg,
    ) -> Result<Option<(u8, JType)>> {
        let t = Self::ref_type(pre, array);
        if t == RefType::Null {
            self.throw_null();
            return Ok(None);
        }
        let cat = self
            .types
            .elem_cat(self.dex, t, kind)
            .ok_or_else(|| Error(format!("v{array} is an array of unknown type")))?;
        let et = match kind {
            MemberKind::Boolean => JType::Boolean,
            MemberKind::Byte => JType::Byte,
            MemberKind::Char => JType::Char,
            MemberKind::Short => JType::Short,
            _ => jt(cat),
        };
        Ok(Some((cat, et)))
    }

    /// Emits a field access (`opcode` is get/putstatic or get/putfield; `object` the
    /// receiver of the latter) and returns the field's category.
    fn field(&mut self, pre: &[RegType], opcode: u8, field: u32, object: Option<Reg>) -> u8 {
        let d = self.dex;
        let f = d.fields[field as usize];
        let owner = d.type_desc(f.class);
        let (name, desc) = (d.str(f.name), d.type_desc(f.ty));
        if let Some(decl) = self.bridged(pre, bridge::MemberRef::Field(field), object) {
            let (kind, site) = match opcode {
                0xb2 => (HandleKind::GetStatic, format!("(){desc}")),
                0xb3 => (HandleKind::PutStatic, format!("({desc})V")),
                0xb4 => (HandleKind::GetField, format!("({owner}){desc}")),
                _ => (HandleKind::PutField, format!("({owner}{desc})V")),
            };
            self.bridge(&name, &site, decl, kind);
            return cat_of_desc(&desc);
        }
        let owner = internal(&owner);
        match opcode {
            0xb2 => self.c.getstatic(owner, &name, &desc),
            0xb3 => self.c.putstatic(owner, &name, &desc),
            0xb4 => self.c.getfield(owner, &name, &desc),
            _ => self.c.putfield(owner, &name, &desc),
        }
        cat_of_desc(&desc)
    }
}

fn jt(cat: u8) -> JType {
    match cat {
        INT => JType::Int,
        FLOAT => JType::Float,
        LONG => JType::Long,
        DOUBLE => JType::Double,
        _ => JType::Ref,
    }
}

/// Kind of the value field descriptor `desc` names.
fn jtype_of_desc(desc: &str) -> JType {
    desc::kind(desc.as_bytes()).unwrap_or(JType::Ref)
}

/// Single-category bits of `cats`, lowest first.
fn each_cat(cats: u8) -> impl Iterator<Item = u8> {
    [INT, FLOAT, LONG, DOUBLE, REF]
        .into_iter()
        .filter(move |c| cats & c != 0)
}

fn cond(op: IfOp) -> Cond {
    match op {
        IfOp::Eq => Cond::Eq,
        IfOp::Ne => Cond::Ne,
        IfOp::Lt => Cond::Lt,
        IfOp::Ge => Cond::Ge,
        IfOp::Gt => Cond::Gt,
        IfOp::Le => Cond::Le,
    }
}

fn arith(op: BinaryOp) -> ArithOp {
    match op {
        BinaryOp::Add => ArithOp::Add,
        BinaryOp::Sub => ArithOp::Sub,
        BinaryOp::Mul => ArithOp::Mul,
        BinaryOp::Div => ArithOp::Div,
        BinaryOp::Rem => ArithOp::Rem,
        BinaryOp::And => ArithOp::And,
        BinaryOp::Or => ArithOp::Or,
        BinaryOp::Xor => ArithOp::Xor,
        BinaryOp::Shl => ArithOp::Shl,
        BinaryOp::Shr => ArithOp::Shr,
        BinaryOp::Ushr => ArithOp::Ushr,
    }
}

fn lit_arith(op: LitOp) -> ArithOp {
    match op {
        LitOp::Add => ArithOp::Add,
        LitOp::Rsub => ArithOp::Sub,
        LitOp::Mul => ArithOp::Mul,
        LitOp::Div => ArithOp::Div,
        LitOp::Rem => ArithOp::Rem,
        LitOp::And => ArithOp::And,
        LitOp::Or => ArithOp::Or,
        LitOp::Xor => ArithOp::Xor,
        LitOp::Shl => ArithOp::Shl,
        LitOp::Shr => ArithOp::Shr,
        LitOp::Ushr => ArithOp::Ushr,
    }
}

#[cfg(test)]
mod tests {
    use crate::dex::{ClassDef, Code, DexBuilder, Method, Try, access};
    use crate::translate::{
        App, ClassInfo, ClassKind, NoClassInfo, Supers, Translator, run_on_jvm,
    };

    /// Classes whose name starts with `Missing` do not exist.
    struct SomeMissing;

    impl ClassInfo for SomeMissing {
        fn kind(&self, name: &str) -> ClassKind {
            match name.starts_with("Missing") {
                true => ClassKind::Missing,
                false => ClassKind::Class,
            }
        }

        fn supers(&self, name: &str) -> Option<Supers> {
            let superclass = match name {
                "java/lang/IllegalStateException" => "java/lang/RuntimeException",
                _ => return None,
            };
            Some(Supers {
                superclass: Some(superclass.to_owned()),
                interfaces: vec![],
            })
        }
    }

    fn method(m: u32, registers: u16, ins: u16, insns: Vec<u16>, tries: Vec<Try>) -> Method {
        Method {
            method: m,
            access: access::PUBLIC | access::STATIC,
            code: Some(Code {
                registers,
                ins,
                outs: 2,
                insns,
                tries,
            }),
            ..Method::default()
        }
    }

    #[test]
    fn missing_class_fails_where_it_is_used() {
        // HotSpot would fail all of Lib: `bad` passes a Missing as a Number, and `safe`
        // catches MissingEx. As on ART, `bad` runs until it calls Missing's method.
        let mut b = DexBuilder::default();
        let (obj, num) = ("Ljava/lang/Object;", "Ljava/lang/Number;");
        let println = b.method("Ljava/io/PrintStream;", "println", &[obj], "V");
        let out = b.field("Ljava/lang/System;", "Ljava/io/PrintStream;", "out");
        let good = b.method("LLib;", "good", &[], "V");
        let safe = b.method("LLib;", "safe", &[], "V");
        let bad = b.method("LLib;", "bad", &["LMissing;"], "V");
        let take = b.method("LLib;", "take", &[num], "V");
        let use_missing = b.method("LMissing;", "m", &[], "V");
        let main = b.method("LMain;", "main", &["[Ljava/lang/String;"], "V");
        let (s_good, missing_ex) = (b.s("good"), b.t("LMissingEx;"));
        let s_took = b.s("took");
        let ncdfe = b.t("Ljava/lang/NoClassDefFoundError;");
        let lib = ClassDef {
            ty: b.t("LLib;"),
            access: access::PUBLIC,
            superclass: Some(b.t(obj)),
            direct_methods: vec![
                method(
                    good,
                    2,
                    0,
                    vec![
                        0x0062,
                        out as u16, // sget-object v0, System.out
                        0x011a,
                        s_good as u16, // const-string v1, "good"
                        0x206e,
                        println as u16,
                        0x0010, // invoke-virtual {v0, v1}, println(Object)
                        0x000e, // return-void
                    ],
                    vec![],
                ),
                method(
                    safe,
                    1,
                    0,
                    vec![
                        0x0071,
                        good as u16,
                        0x0000, // invoke-static {}, good
                        0x000e, // return-void
                        0x000d, // move-exception v0
                        0x000e, // return-void
                    ],
                    vec![Try {
                        start: 0,
                        end: 3,
                        catches: vec![(missing_ex, 4)],
                        catch_all: None,
                    }],
                ),
                method(
                    bad,
                    1,
                    1,
                    vec![
                        0x1071,
                        take as u16,
                        0x0000, // invoke-static {v0}, take(Number)
                        0x106e,
                        use_missing as u16,
                        0x0000, // invoke-virtual {v0}, Missing.m
                        0x000e, // return-void
                    ],
                    vec![],
                ),
                method(
                    take,
                    3,
                    1,
                    vec![
                        0x0062,
                        out as u16, // sget-object v0, System.out
                        0x011a,
                        s_took as u16, // const-string v1, "took"
                        0x206e,
                        println as u16,
                        0x0010, // invoke-virtual {v0, v1}, println(Object)
                        0x000e, // return-void
                    ],
                    vec![],
                ),
            ],
            ..ClassDef::default()
        };
        let main_def = ClassDef {
            ty: b.t("LMain;"),
            access: access::PUBLIC,
            superclass: Some(b.t(obj)),
            direct_methods: vec![method(
                main,
                3,
                1,
                vec![
                    0x0071,
                    good as u16,
                    0x0000, // invoke-static {}, good
                    0x0071,
                    safe as u16,
                    0x0000, // invoke-static {}, safe
                    0x0012, // const/4 v0, 0
                    0x1071,
                    bad as u16,
                    0x0000, // invoke-static {v0}, bad
                    0x000e, // return-void
                    0x000d, // move-exception v0
                    0x0162,
                    out as u16, // sget-object v1, System.out
                    0x206e,
                    println as u16,
                    0x0001, // invoke-virtual {v1, v0}, println(Object)
                    0x000e, // return-void
                ],
                vec![Try {
                    start: 7,
                    end: 10,
                    catches: vec![(ncdfe, 11)],
                    catch_all: None,
                }],
            )],
            ..ClassDef::default()
        };
        b.0.classes = vec![lib, main_def];
        assert_eq!(
            run_on_jvm(
                std::slice::from_ref(&b.0),
                &SomeMissing,
                "missing_class",
                "Main"
            ),
            "good\ngood\ntook\njava.lang.NoClassDefFoundError: Missing\n"
        );
    }

    #[test]
    fn ill_typed_operand_throws_verify_error_on_its_path() {
        // R8 has left an interface call on an int (an unboxed enum): ART rejects the
        // class; only the path through that call fails here.
        let mut b = DexBuilder::default();
        let obj = "Ljava/lang/Object;";
        let println_o = b.method("Ljava/io/PrintStream;", "println", &[obj], "V");
        let println_i = b.method("Ljava/io/PrintStream;", "println", &["I"], "V");
        let out = b.field("Ljava/lang/System;", "Ljava/io/PrintStream;", "out");
        let compare = b.method("Ljava/lang/Comparable;", "compareTo", &[obj], "I");
        let pick = b.method("LT;", "pick", &["I", "Z"], "I");
        let main = b.method("LMain;", "main", &["[Ljava/lang/String;"], "V");
        let t = ClassDef {
            ty: b.t("LT;"),
            access: access::PUBLIC,
            superclass: Some(b.t(obj)),
            direct_methods: vec![method(
                pick,
                3,
                2,
                vec![
                    0x0238,
                    0x0007, // 0: if-eqz v2, 7
                    0x2012, // 2: const/4 v0, 2
                    0x2072,
                    compare as u16,
                    0x0001, // 3: invoke-interface {v1, v0}, Comparable.compareTo
                    0x010a, // 6: move-result v1
                    0x010f, // 7: return v1
                ],
                vec![],
            )],
            ..ClassDef::default()
        };
        let main_def = ClassDef {
            ty: b.t("LMain;"),
            access: access::PUBLIC,
            superclass: Some(b.t(obj)),
            direct_methods: vec![method(
                main,
                3,
                1,
                vec![
                    0x5012, // 0: const/4 v0, 5
                    0x0112, // 1: const/4 v1, 0
                    0x2071,
                    pick as u16,
                    0x0010, // 2: invoke-static {v0, v1}, T.pick
                    0x000a, // 5: move-result v0
                    0x0162,
                    out as u16, // 6: sget-object v1, System.out
                    0x206e,
                    println_i as u16,
                    0x0001, // 8: invoke-virtual {v1, v0}, println(I)
                    0x5012, // 11: const/4 v0, 5
                    0x1112, // 12: const/4 v1, 1
                    0x2071,
                    pick as u16,
                    0x0010, // 13: invoke-static {v0, v1}, T.pick
                    0x000e, // 16: return-void
                    0x000d, // 17: move-exception v0
                    0x0162,
                    out as u16, // 18: sget-object v1, System.out
                    0x206e,
                    println_o as u16,
                    0x0001, // 20: invoke-virtual {v1, v0}, println(Object)
                    0x000e, // 23: return-void
                ],
                vec![Try {
                    start: 13,
                    end: 16,
                    catches: vec![(b.t("Ljava/lang/VerifyError;"), 17)],
                    catch_all: None,
                }],
            )],
            ..ClassDef::default()
        };
        b.0.classes = vec![t, main_def];
        let info = SomeMissing;
        let out = run_on_jvm(std::slice::from_ref(&b.0), &info, "ill_typed", "Main");
        assert_eq!(
            out,
            "5\njava.lang.VerifyError: LT;->pick(IZ)I @0x0003: v1 must be ref but is int\n"
        );
    }

    #[test]
    fn unread_class_constant_loads_only_where_a_handler_sees_it_fail() {
        // Loading MissingA (no try) or MissingC (only Exception handlers) would throw
        // uncaught; MissingB's and MissingD's handlers see the failure; String is read.
        let mut b = DexBuilder::default();
        let obj = "Ljava/lang/Object;";
        let println = b.method("Ljava/io/PrintStream;", "println", &[obj], "V");
        let out = b.field("Ljava/lang/System;", "Ljava/io/PrintStream;", "out");
        let main = b.method("LMain;", "main", &["[Ljava/lang/String;"], "V");
        let [a, bb, c, dd, string] = [
            "LMissingA;",
            "LMissingB;",
            "LMissingC;",
            "LMissingD;",
            "Ljava/lang/String;",
        ]
        .map(|t| b.t(t) as u16);
        let (ncdfe, ise, exc) = (
            b.t("Ljava/lang/NoClassDefFoundError;"),
            b.t("Ljava/lang/IllegalStateException;"),
            b.t("Ljava/lang/Exception;"),
        );
        let [s_ncdfe, s_exc, s_all] = ["ncdfe", "exception", "all"].map(|s| b.s(s) as u16);
        // A handler: print `s`, then go back to `to` (relative to the goto at `at`).
        let handler = |s: u16, at: i32, to: i32| {
            let off = (to - at) as i8 as u8 as u16;
            [
                0x000d,
                0x0162,
                out as u16,
                0x001a,
                s,
                0x206e,
                println as u16,
                0x0001,
            ]
            .into_iter()
            .chain([(off << 8) | 0x28])
        };
        let mut insns = vec![
            0x001c,
            a, // 0: const-class v0, MissingA (unread, no try)
            0x001c,
            bb, // 2: const-class v0, MissingB (unread, catch NoClassDefFoundError)
            0x001c,
            c, // 4: const-class v0, MissingC (unread, catch ISE, Exception)
            0x001c,
            dd, // 6: const-class v0, MissingD (unread, catch-all)
            0x001c,
            string, // 8: const-class v0, String (read)
            0x0162,
            out as u16, // 10: sget-object v1, System.out
            0x206e,
            println as u16,
            0x0001, // 12: invoke-virtual {v1, v0}, println(Object)
            0x000e, // 15: return-void
        ];
        insns.extend(handler(s_ncdfe, 24, 4)); // 16
        insns.extend(handler(s_exc, 33, 6)); // 25
        insns.extend(handler(s_all, 42, 8)); // 34
        let at = |start, end, catches, catch_all| Try {
            start,
            end,
            catches,
            catch_all,
        };
        let tries = vec![
            at(2, 4, vec![(ncdfe, 16)], None),
            at(4, 6, vec![(ise, 25), (exc, 25)], None),
            at(6, 8, vec![], Some(34)),
        ];
        b.0.classes = vec![ClassDef {
            ty: b.t("LMain;"),
            access: access::PUBLIC,
            superclass: Some(b.t(obj)),
            direct_methods: vec![method(main, 3, 1, insns, tries)],
            ..ClassDef::default()
        }];
        assert_eq!(
            run_on_jvm(
                std::slice::from_ref(&b.0),
                &SomeMissing,
                "dead_const_class",
                "Main"
            ),
            "ncdfe\nall\nclass java.lang.String\n"
        );
    }

    /// Long and double constant pool entries of class file `bytes`, and the pool's count.
    fn wide_constants(bytes: &[u8]) -> (usize, usize, usize) {
        let u16_at = |i: usize| u16::from_be_bytes([bytes[i], bytes[i + 1]]) as usize;
        let count = u16_at(8);
        let (mut longs, mut doubles, mut slot, mut at) = (0, 0, 1, 10);
        while slot < count {
            let tag = bytes[at];
            at += 1 + match tag {
                1 => 2 + u16_at(at + 1),
                5 | 6 => 8,
                3 | 4 | 9..=12 | 17 | 18 => 4,
                15 => 3,
                7 | 8 | 16 | 19 | 20 => 2,
                _ => panic!("constant pool tag {tag}"),
            };
            longs += (tag == 5) as usize;
            doubles += (tag == 6) as usize;
            slot += if matches!(tag, 5 | 6) { 2 } else { 1 };
        }
        (longs, doubles, count)
    }

    /// Class `LT;` with `methods` static methods `fK(array)`, each storing `per` distinct
    /// wide constants into consecutive elements of its argument, as R8 leaves a large
    /// table filled element by element (WhatsApp's `X.0Dn`). Returns [`wide_constants`]
    /// of its translation.
    fn wide_table(array: &str, methods: usize, per: usize) -> (usize, usize, usize) {
        let mut b = DexBuilder::default();
        let obj = b.t("Ljava/lang/Object;");
        let mut direct_methods = Vec::new();
        for k in 0..methods {
            let id = b.method("LT;", &format!("f{k}"), &[array], "V");
            let mut insns = Vec::with_capacity(per * 9 + 1);
            for i in 0..per {
                let n = (k * per + i) as u64;
                let v = n.wrapping_mul(0x9e37_79b9_7f4a_7c15) | 1 << 62;
                insns.push(0x0018); // const-wide v0, v
                insns.extend((0..4).map(|w| (v >> (16 * w)) as u16));
                insns.extend([0x0213, i as u16]); // const/16 v2, i
                insns.extend([0x004c, 0x0203]); // aput-wide v0, v3, v2
            }
            insns.push(0x000e); // return-void
            direct_methods.push(method(id, 4, 1, insns, vec![]));
        }
        b.0.classes = vec![ClassDef {
            ty: b.t("LT;"),
            access: access::PUBLIC,
            superclass: Some(obj),
            direct_methods,
            ..ClassDef::default()
        }];
        let app = App::new(std::slice::from_ref(&b.0), &NoClassInfo);
        let (_, bytes) = Translator::new(&app, 0).translate_class(0).unwrap();
        wide_constants(&bytes)
    }

    #[test]
    fn wide_stores_keep_only_the_element_constant() {
        let (longs, doubles, _) = wide_table("[J", 1, 100);
        assert_eq!((longs, doubles), (100, 0));
        let (longs, doubles, _) = wide_table("[D", 1, 100);
        assert_eq!((longs, doubles), (0, 100));
        // 16384 elements took 65536 slots of constants, a long and a dead double each: past
        // the pool's 65535.
        let (longs, doubles, count) = wide_table("[J", 8, 2048);
        assert_eq!((longs, doubles), (16384, 0));
        assert!(count < 32768 + 100, "{count}");
    }
}
