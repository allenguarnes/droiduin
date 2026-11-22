//! Method bodies: dex instructions to JVM bytecode (class file version 52), guided
//! by [`super::types::infer`].
//!
//! - **Locals:** one JVM local per (dex register, category), allocated on first
//!   use. Parameters are allocated first, in order, so they land in the JVM
//!   parameter slots (receiver in slot 0; in a constructor that reuses the receiver
//!   register before its super call, slot 0 is the ghost of `MethodTypes::ghost`).
//! - **Defs** store into every category the value is still valid in at the next
//!   instruction (from the inferred frames), so ambiguous constants get a typed
//!   copy per category. **Uses** load the category the consumer needs. A use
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
//!   parts where no control flow crosses ([`split`]).
//! - **Frames** ([`frames`]) are registered after the whole method is emitted, at
//!   every instruction the type checker needs one: branch and switch targets,
//!   code after an unconditional transfer, handler instructions, trampolines.
//! - **Missing classes:** HotSpot's verifier loads the classes an assignability check
//!   needs (a value passed, stored, returned or thrown as a different class; a catch
//!   type) and fails the whole class when one does not exist. ART fails only the code
//!   that runs. So a method whose checks need a missing class becomes one that throws
//!   `NoClassDefFoundError` naming it, and a catch of a missing type is dropped (ART
//!   never matches it). Field types and signatures load nothing.

mod exceptions;
mod frames;
mod init;
mod invoke;
mod split;

use exceptions::Trampoline;
pub(crate) use frames::FrameBuf;
use frames::{Locals, width};
pub(crate) use init::{SyntheticInit, synthetic_init, synthetic_inits};

use crate::class::{ArithOp, ClassFile, Code, CodeBuilder, Cond, JStr, JType, Label};
use crate::desc::{self, internal};
use crate::dex::*;
use crate::translate::types::{
    DOUBLE, FLOAT, INT, LONG, MethodTypes, REF, RefType, RegType, TypeId, WIDE, can_throw,
    cat_of_desc, infer, kind_mask, method_name, num_cat, unary_cats,
};
use crate::translate::{ClassKind, Translator, meta};
use crate::{Error, Result};

/// Error prefix of an emission that needs a missing class, followed by its internal name.
const MISSING: &str = "needs missing class ";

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
    let types = infer(dex, def.ty, method, &insns)?;
    let body = Body {
        t,
        def,
        method,
        code,
        insns: &insns,
        types: &types,
    };
    // Over 32 KB, a conditional branch may widen to `goto_w`, whose fallthrough
    // then needs a frame. Rare, so only then rebuild with one after every branch.
    // Over 64 KB, the method is split into parts.
    let mut layout = None;
    match body.emit(cf, buf, false, None, &mut layout, None) {
        Err((_, e)) if e.0.contains("widened to goto_w") => {
            body.emit(cf, buf, true, None, &mut layout, None)
        }
        Err((at, e)) if e.0.contains(split::TOO_LONG) => match layout {
            Some(layout) => split::emit_parts(&body, cf, buf, &layout),
            _ => Err((at, e)),
        },
        r => r,
    }
    .or_else(|(at, e)| match e.0.strip_prefix(MISSING) {
        Some(class) => missing_class_code(dex, method, cf, class).map_err(|e| (None, e)),
        None => Err((at, e)),
    })
    .map(Some)
    .map_err(|(at, e)| fail(at, e))
}

/// Code for `method` that throws `NoClassDefFoundError(class)`: what ART does when a
/// method whose verification needs the missing `class` runs.
fn missing_class_code(dex: &Dex, method: &Method, cf: &mut ClassFile, class: &str) -> Result<Code> {
    let proto = &dex.protos[dex.methods[method.method as usize].proto as usize];
    let recv = (method.access & access::STATIC == 0) as u16;
    let params: u16 = proto
        .params
        .iter()
        .map(|&t| width(cat_of_desc(&dex.type_desc(t))))
        .sum();
    let error = "java/lang/NoClassDefFoundError";
    let mut c = cf.code();
    c.new_(error);
    c.dup();
    c.ldc_str(class);
    c.invokespecial(error, "<init>", "(Ljava/lang/String;)V");
    c.athrow();
    c.finish(recv + params)
}

/// Everything one method's code generation reads.
struct Body<'a> {
    t: &'a Translator<'a>,
    def: &'a ClassDef,
    method: &'a Method,
    code: &'a crate::dex::Code,
    insns: &'a [(Addr, Insn)],
    types: &'a MethodTypes,
}

/// What an instruction emitted.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Emitted {
    Nothing,
    /// Code that can continue to the next instruction.
    Falls,
    /// Code ending in an unconditional transfer (goto, return, throw, switch).
    Ends,
}

impl Body<'_> {
    /// Emits the method, or with `part`, one part of it (see [`split`]). `cond_frames`
    /// registers a frame after every conditional branch. Leaves the final slot map in
    /// `layout`, also when the code turns out too long. With `touched`, records there the
    /// slots the instructions read and write. Errors carry the address of the failing
    /// instruction, if any.
    fn emit(
        &self,
        cf: &mut ClassFile,
        buf: &mut FrameBuf,
        cond_frames: bool,
        part: Option<&split::Part>,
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
            missing: None,
        };

        let range = match part {
            Some(p) => {
                g.locals = p.layout.clone();
                g.carrier = p.enter(&mut g.c, &mut g.locals);
                p.range.clone()
            }
            None => {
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
                0..insns.len()
            }
        };

        let mut emitted = vec![Emitted::Nothing; insns.len()];
        for i in range {
            g.c.bind(g.labels[i]);
            if let Some(pre) = self.types.frame(i) {
                g.split = can_throw(&insns[i].1).then_some(i);
                emitted[i] = g.insn(i, pre).map_err(|e| (Some(insns[i].0), e))?;
            }
        }
        g.split = None;
        if let Some(class) = g.missing.take() {
            return Err((None, Error(format!("{MISSING}{class}"))));
        }
        if let Some(next) = part.and_then(|p| p.next.as_ref()) {
            next.call(&mut g.c, g.ret);
        }
        let none = |e| (None, e);
        g.exceptions(&code.tries, &emitted).map_err(none)?;
        g.frames(&emitted, cond_frames, buf);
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
    /// The first class a verifier check of the code so far needs but cannot load.
    missing: Option<String>,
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

    /// Records in `missing` a class that the verifier's check that a value of type `from`
    /// is assignable to `to` (a descriptor, with its type index if any) cannot load.
    fn check_assign(&mut self, from: TypeId, to: &str, to_ty: Option<u32>) {
        if self.missing.is_some() || to_ty == Some(from.0) {
            return;
        }
        let from_ty = (from.0 < self.dex.types.len() as u32).then_some(from.0);
        let from = self.types.desc(self.dex, from);
        self.missing = self.t.missing_in_assign(&from, from_ty, to, to_ty);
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
        let insn = &self.insns[i].1;
        match insn {
            // Consumed by the preceding invoke / filled-new-array, or by the handler trampoline.
            Nop | MoveResult { .. } | MoveException { .. } => return Ok(Emitted::Nothing),
            Move { kind, dst, src } => {
                let cats = self.post(i, *dst) & kind_mask(*kind);
                for cat in each_cat(cats) {
                    self.load(cat, *src);
                    self.store(cat, *dst);
                }
                return Ok(code(cats != 0));
            }
            ReturnVoid => self.c.return_void(),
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
                self.c.new_(internal(&d.type_desc(*ty)));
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
                let ls: Vec<Label> = targets.iter().map(|&t| self.label(t)).collect();
                self.load(INT, *reg);
                self.c.tableswitch(*first_key, &ls, self.labels[i + 1]);
            }
            SparseSwitch { reg, cases } => {
                if cases.is_empty() {
                    return Ok(Emitted::Nothing);
                }
                let pairs: Vec<(i32, Label)> =
                    cases.iter().map(|&(k, t)| (k, self.label(t))).collect();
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
                let cat = self.field(0xb4, *field);
                self.def(i, *dst, cat);
            }
            InstancePut {
                src, object, field, ..
            } => {
                let f = d.fields[*field as usize];
                self.load_ref(pre, *object, f.class);
                self.load_args(pre, &[f.ty], &[*src]);
                self.field(0xb5, *field);
            }
            StaticGet { dst, field, .. } => {
                let cat = self.field(0xb2, *field);
                self.def(i, *dst, cat);
            }
            StaticPut { src, field, .. } => {
                let ty = d.fields[*field as usize].ty;
                self.load_args(pre, &[ty], &[*src]);
                self.field(0xb3, *field);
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

    /// Emits a field access (`opcode` is get/putstatic or get/putfield) and returns
    /// the field's category.
    fn field(&mut self, opcode: u8, field: u32) -> u8 {
        let d = self.dex;
        let f = d.fields[field as usize];
        let owner = d.type_desc(f.class);
        let (owner, name, desc) = (internal(&owner), d.str(f.name), d.type_desc(f.ty));
        match opcode {
            0xb2 => self.c.getstatic(owner, &name, &desc),
            0xb3 => self.c.putstatic(owner, &name, &desc),
            0xb4 => self.c.getfield(owner, &name, &desc),
            _ => self.c.putfield(owner, &name, &desc),
        }
        cat_of_desc(&desc)
    }

    fn fill_array_data(&mut self, pre: &[RegType], array: Reg, w: u16, data: &[u8]) -> Result<()> {
        let t = Self::ref_type(pre, array);
        let desc = match t {
            RefType::Null => {
                self.throw_null();
                return Ok(());
            }
            RefType::Known(id) => self.types.desc(self.dex, id),
            _ => "".into(),
        };
        let Some(elem) = desc.strip_prefix('[').map(jtype_of_desc) else {
            return Err(Error(format!(
                "fill-array-data on v{array} of type {t:?} {desc}"
            )));
        };
        let ok = match elem {
            JType::Boolean | JType::Byte => w == 1,
            JType::Char | JType::Short => w == 2,
            JType::Int | JType::Float => w == 4,
            JType::Long | JType::Double => w == 8,
            JType::Ref => false,
        };
        if !ok {
            return Err(Error(format!(
                "fill-array-data width {w} for {elem:?} elements"
            )));
        }
        let n = data.len() / w as usize;
        if n >= PACKED_FILL && elem != JType::Boolean {
            return self.fill_packed(array, elem, data, n);
        }
        for (k, e) in data.chunks_exact(w as usize).enumerate() {
            let mut b = [0u8; 8];
            b[..e.len()].copy_from_slice(e);
            let v = u64::from_le_bytes(b);
            self.load(REF, array);
            self.c.iconst(k as i32);
            match elem {
                JType::Boolean | JType::Byte => self.c.iconst(v as u8 as i8 as i32),
                JType::Char => self.c.iconst(v as u16 as i32),
                JType::Short => self.c.iconst(v as u16 as i16 as i32),
                JType::Int => self.c.iconst(v as u32 as i32),
                JType::Float => self.c.fconst(f32::from_bits(v as u32)),
                JType::Long => self.c.lconst(v as i64),
                _ => self.c.dconst(f64::from_bits(v)),
            }
            self.c.array_store(elem);
        }
        Ok(())
    }

    /// `fill-array-data` of `n` elements of type `elem` from string constants, one byte per
    /// char (Latin-1), copied in by `System.arraycopy` (bytes) or a little-endian `ByteBuffer`
    /// view's bulk `get`. The last element is read first, so a too short (or null) array
    /// throws before anything is stored, as on ART.
    fn fill_packed(&mut self, array: Reg, elem: JType, data: &[u8], n: usize) -> Result<()> {
        self.load(REF, array);
        self.c.iconst(n as i32 - 1);
        self.c.array_load(elem);
        if matches!(elem, JType::Long | JType::Double) {
            self.c.pop2();
        } else {
            self.c.pop();
        }
        let w = data.len() / n;
        let view = match elem {
            JType::Char => Some(("asCharBuffer", "java/nio/CharBuffer", "[C")),
            JType::Short => Some(("asShortBuffer", "java/nio/ShortBuffer", "[S")),
            JType::Int => Some(("asIntBuffer", "java/nio/IntBuffer", "[I")),
            JType::Float => Some(("asFloatBuffer", "java/nio/FloatBuffer", "[F")),
            JType::Long => Some(("asLongBuffer", "java/nio/LongBuffer", "[J")),
            JType::Double => Some(("asDoubleBuffer", "java/nio/DoubleBuffer", "[D")),
            _ => None,
        };
        let mut text = Vec::with_capacity(PACKED_CHUNK * 2);
        for (k, chunk) in data.chunks(PACKED_CHUNK).enumerate() {
            text.clear();
            for &b in chunk {
                // Modified UTF-8 of char `b`.
                match b {
                    1..=0x7f => text.push(b),
                    _ => text.extend([0xc0 | b >> 6, 0x80 | (b & 0x3f)]),
                }
            }
            self.c.ldc_str(JStr::from_mutf8(text.as_slice()));
            self.c.getstatic(
                "java/nio/charset/StandardCharsets",
                "ISO_8859_1",
                "Ljava/nio/charset/Charset;",
            );
            self.c.invokevirtual(
                "java/lang/String",
                "getBytes",
                "(Ljava/nio/charset/Charset;)[B",
            );
            let (at, len) = ((k * PACKED_CHUNK / w) as i32, (chunk.len() / w) as i32);
            match view {
                None => {
                    self.c.iconst(0);
                    self.load(REF, array);
                    self.c.iconst(at);
                    self.c.iconst(len);
                    self.c.invokestatic(
                        "java/lang/System",
                        "arraycopy",
                        "(Ljava/lang/Object;ILjava/lang/Object;II)V",
                    );
                }
                Some((as_view, buffer, array_desc)) => {
                    let bb = "java/nio/ByteBuffer";
                    self.c.invokestatic(bb, "wrap", "([B)Ljava/nio/ByteBuffer;");
                    let order = "Ljava/nio/ByteOrder;";
                    self.c
                        .getstatic("java/nio/ByteOrder", "LITTLE_ENDIAN", order);
                    self.c
                        .invokevirtual(bb, "order", &format!("({order})L{bb};"));
                    self.c.invokevirtual(bb, as_view, &format!("()L{buffer};"));
                    self.load(REF, array);
                    self.c.iconst(at);
                    self.c.iconst(len);
                    self.c
                        .invokevirtual(buffer, "get", &format!("({array_desc}II)L{buffer};"));
                    self.c.pop();
                }
            }
        }
        Ok(())
    }
}

/// Elements from which `fill-array-data` is packed into string constants
/// ([`Gen::fill_packed`]). Its fixed cost (about 45 bytes of code, three small allocations
/// per run) beats one store per element (4 to 7 bytes) well before this; the margin keeps
/// short arrays built on every call unrolled.
const PACKED_FILL: usize = 32;

/// Data bytes per string constant: a multiple of every element width whose modified UTF-8
/// (up to two bytes per char) fits a constant's 65535 bytes.
const PACKED_CHUNK: usize = 32760;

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
    use crate::translate::{ClassInfo, ClassKind, run_on_jvm};

    /// Classes whose name starts with `Missing` do not exist.
    struct SomeMissing;

    impl ClassInfo for SomeMissing {
        fn kind(&self, name: &str) -> ClassKind {
            match name.starts_with("Missing") {
                true => ClassKind::Missing,
                false => ClassKind::Class,
            }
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
    fn method_needing_a_missing_class_throws_when_called() {
        // HotSpot would fail all of Lib: `bad` passes a Missing as a Number, and `safe`
        // catches MissingEx.
        let mut b = DexBuilder::default();
        let (obj, num) = ("Ljava/lang/Object;", "Ljava/lang/Number;");
        let println = b.method("Ljava/io/PrintStream;", "println", &[obj], "V");
        let out = b.field("Ljava/lang/System;", "Ljava/io/PrintStream;", "out");
        let good = b.method("LLib;", "good", &[], "V");
        let safe = b.method("LLib;", "safe", &[], "V");
        let bad = b.method("LLib;", "bad", &["LMissing;"], "V");
        let take = b.method("LLib;", "take", &[num], "V");
        let main = b.method("LMain;", "main", &["[Ljava/lang/String;"], "V");
        let (s_good, missing_ex) = (b.s("good"), b.t("LMissingEx;"));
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
                        0x000e, // return-void
                    ],
                    vec![],
                ),
                method(take, 1, 1, vec![0x000e], vec![]),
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
            "good\ngood\njava.lang.NoClassDefFoundError: Missing\n"
        );
    }
}
