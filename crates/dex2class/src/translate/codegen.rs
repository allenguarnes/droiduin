//! Method bodies: dex instructions to JVM bytecode, guided by [`super::types::infer`].
//!
//! - **Locals:** one JVM local per (dex register, category), allocated on first
//!   use. Parameters are allocated first, in order, so they land in the JVM
//!   parameter slots (receiver in slot 0).
//! - **Defs** store into every category the value is still valid in at the next
//!   instruction (from the inferred frames), so ambiguous constants get a typed
//!   copy per category. **Uses** load the category the consumer needs.
//! - **Exceptions:** JVM ranges cover only the code of dex instructions that can
//!   throw (the JVM verifier merges every covered instruction's locals into the
//!   handler, dex only the throwing ones). Handlers enter through a trampoline
//!   after the body that stores or pops the exception, then jumps to the handler
//!   instruction, so a handler that is also a branch target sees an empty stack.

use crate::class::{ArithOp, ClassFile, Code, CodeBuilder, Cond, JStr, JType, Label, access};
use crate::dex::*;
use crate::translate::meta;
use crate::translate::types::{
    DOUBLE, FLOAT, INT, LONG, MethodTypes, REF, RefType, RegType, WIDE, can_throw, cat_of_desc,
    infer, kind_mask, method_name, num_cat, unary_cats,
};
use crate::{Error, Result};

/// The JVM `Code` for `method`, built with `cf.code()`. `None` for abstract and native methods.
pub(crate) fn method_code(
    dex: &Dex,
    def: &ClassDef,
    method: &Method,
    cf: &mut ClassFile,
) -> Result<Option<Code>> {
    let Some(code) = &method.code else {
        return Ok(None);
    };
    let fail = |at: Option<Addr>, e: Error| {
        let at = at.map_or(String::new(), |a| format!(" @{a:#06x}"));
        Error(format!(
            "codegen: {}{at}: {}",
            method_name(dex, method.method),
            e.0
        ))
    };
    let mref = dex.methods[method.method as usize];
    if def.access as u16 & access::INTERFACE != 0 && &*dex.str(mref.name) != "<clinit>" {
        return Err(fail(None, unsupported("interface method with code")));
    }
    let insns = decode(&code.insns).map_err(|e| fail(None, e))?;
    let types = infer(dex, def.ty, method, &insns)?;

    let mut c = cf.code();
    let labels: Vec<Label> = (0..insns.len()).map(|_| c.new_label()).collect();
    let mut index = vec![u32::MAX; code.insns.len()];
    for (i, (a, _)) in insns.iter().enumerate() {
        index[*a as usize] = i as u32;
    }
    let mut g = Gen {
        dex,
        def,
        insns: &insns,
        types: &types,
        index,
        labels,
        locals: Locals::new(code.registers),
        c,
    };

    // Parameters first: they take the JVM parameter slots in order.
    let proto = &dex.protos[mref.proto as usize];
    let mut r = code.registers - code.ins;
    if method.access & access::STATIC as u32 == 0 {
        g.locals.slot(r, REF);
        r += 1;
    }
    for &t in &proto.params {
        let cat = cat_of_desc(&dex.type_desc(t));
        g.locals.slot(r, cat);
        r += width(cat);
    }
    let ret = cat_of_desc(&dex.type_desc(proto.return_type));

    let mut emitted = vec![false; insns.len()];
    for i in 0..insns.len() {
        g.c.bind(g.labels[i]);
        if let Some(pre) = types.frame(i) {
            emitted[i] = g.insn(i, pre, ret).map_err(|e| fail(Some(insns[i].0), e))?;
        }
    }
    g.exceptions(&code.tries, &emitted)
        .map_err(|e| fail(None, e))?;
    let max_locals = g.locals.max().map_err(|e| fail(None, e))?;
    g.c.finish(max_locals).map(Some).map_err(|e| fail(None, e))
}

fn unsupported(what: &str) -> Error {
    Error(format!("unsupported {what} (needs class file 52+)"))
}

/// Register count a value of category `cat` occupies.
fn width(cat: u8) -> u16 {
    if cat & WIDE != 0 { 2 } else { 1 }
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

fn jtype_of_desc(desc: &str) -> JType {
    match desc.as_bytes().first() {
        Some(b'Z') => JType::Boolean,
        Some(b'B') => JType::Byte,
        Some(b'C') => JType::Char,
        Some(b'S') => JType::Short,
        Some(b'I') => JType::Int,
        Some(b'J') => JType::Long,
        Some(b'F') => JType::Float,
        Some(b'D') => JType::Double,
        _ => JType::Ref,
    }
}

/// `Lcom/Foo;` to `com/Foo`; array descriptors stay as they are (JVM class refs use them).
fn internal(desc: &str) -> &str {
    desc.strip_prefix('L')
        .and_then(|d| d.strip_suffix(';'))
        .unwrap_or(desc)
}

/// Single-category bits of `cats`, lowest first.
fn each_cat(cats: u8) -> impl Iterator<Item = u8> {
    [INT, FLOAT, LONG, DOUBLE, REF]
        .into_iter()
        .filter(move |c| cats & c != 0)
}

/// JVM local slots: one per (dex register, category), assigned on first use.
struct Locals {
    /// `reg * 5 + category bit index`; `u16::MAX` = unassigned.
    slots: Vec<u16>,
    next: u32,
}

impl Locals {
    fn new(registers: u16) -> Self {
        Locals {
            slots: vec![u16::MAX; registers as usize * 5],
            next: 0,
        }
    }

    /// The slot of `r` in single category `cat`. Slots past 65535 wrap; [`Self::max`] reports them.
    fn slot(&mut self, r: Reg, cat: u8) -> u16 {
        let s = &mut self.slots[r as usize * 5 + cat.trailing_zeros() as usize];
        if *s == u16::MAX {
            *s = self.next as u16;
            self.next += width(cat) as u32;
        }
        *s
    }

    fn max(&self) -> Result<u16> {
        u16::try_from(self.next)
            .ok()
            .filter(|&n| n < u16::MAX)
            .ok_or_else(|| Error(format!("{} local slots exceed the JVM limit", self.next)))
    }
}

struct Gen<'a, 'c> {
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
}

impl Gen<'_, '_> {
    fn load(&mut self, cat: u8, r: Reg) {
        let s = self.locals.slot(r, cat);
        self.c.load(jt(cat), s);
    }

    fn store(&mut self, cat: u8, r: Reg) {
        let s = self.locals.slot(r, cat);
        self.c.store(jt(cat), s);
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

    fn label(&self, addr: Addr) -> Label {
        self.labels[self.index[addr as usize] as usize]
    }

    fn ref_type(pre: &[RegType], r: Reg) -> RefType {
        pre[r as usize].ref_type.unwrap_or(RefType::Unknown)
    }

    /// Emits instruction `i`. Returns whether it emitted any code.
    fn insn(&mut self, i: usize, pre: &[RegType], ret: u8) -> Result<bool> {
        use Insn::*;
        let d = self.dex;
        match &self.insns[i].1 {
            // Consumed by the preceding invoke / filled-new-array, or by the handler trampoline.
            Nop | MoveResult { .. } | MoveException { .. } => return Ok(false),
            Move { kind, dst, src } => {
                let cats = self.post(i, *dst) & kind_mask(*kind);
                for cat in each_cat(cats) {
                    self.load(cat, *src);
                    self.store(cat, *dst);
                }
                return Ok(cats != 0);
            }
            ReturnVoid => self.c.return_void(),
            Return { src, .. } => {
                self.load(ret, *src);
                self.c.return_value(jt(ret));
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
                return Ok(cats != 0);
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
                return Ok(cats != 0);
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
            ConstMethodHandle { .. } => return Err(unsupported("const-method-handle")),
            ConstMethodType { .. } => return Err(unsupported("const-method-type")),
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
                self.load(REF, *array);
                self.c.arraylength();
                self.def(i, *dst, INT);
            }
            NewInstance { dst, ty } => {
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
                    return Ok(false);
                }
                let ls: Vec<Label> = targets.iter().map(|&t| self.label(t)).collect();
                self.load(INT, *reg);
                self.c.tableswitch(*first_key, &ls, self.labels[i + 1]);
            }
            SparseSwitch { reg, cases } => {
                if cases.is_empty() {
                    return Ok(false);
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
                let Some((cat, et)) = self.elem(pre, *kind, *array)? else {
                    return Ok(true);
                };
                self.load(REF, *array);
                self.load(INT, *index);
                self.c.array_load(et);
                self.def(i, *dst, cat);
            }
            ArrayPut {
                kind,
                src,
                array,
                index,
            } => {
                let Some((cat, et)) = self.elem(pre, *kind, *array)? else {
                    return Ok(true);
                };
                self.load(REF, *array);
                self.load(INT, *index);
                self.load(cat, *src);
                self.c.array_store(et);
            }
            InstanceGet {
                dst, object, field, ..
            } => {
                self.load(REF, *object);
                let cat = self.field(0xb4, *field);
                self.def(i, *dst, cat);
            }
            InstancePut {
                src, object, field, ..
            } => {
                self.load(REF, *object);
                let cat = cat_of_desc(&d.type_desc(d.fields[*field as usize].ty));
                self.load(cat, *src);
                self.field(0xb5, *field);
            }
            StaticGet { dst, field, .. } => {
                let cat = self.field(0xb2, *field);
                self.def(i, *dst, cat);
            }
            StaticPut { src, field, .. } => {
                let cat = cat_of_desc(&d.type_desc(d.fields[*field as usize].ty));
                self.load(cat, *src);
                self.field(0xb3, *field);
            }
            Invoke { kind, method, args } => self.invoke(i, *kind, *method, args)?,
            InvokePolymorphic { .. } => return Err(unsupported("invoke-polymorphic")),
            InvokeCustom { .. } => return Err(unsupported("invoke-custom")),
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
                        self.c.iinc(s, *lit as i16);
                    }
                    return Ok(true);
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
        Ok(true)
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
            self.c.aconst_null();
            self.c.athrow();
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

    fn invoke(&mut self, i: usize, kind: InvokeKind, method: u32, args: &[Reg]) -> Result<()> {
        let d = self.dex;
        let m = d.methods[method as usize];
        if kind == InvokeKind::Static
            && m.class == self.def.ty
            && self.def.access as u16 & access::INTERFACE != 0
        {
            return Err(unsupported("invoke-static on an interface method"));
        }
        let p = &d.protos[m.proto as usize];
        let mut a = 0;
        if kind != InvokeKind::Static {
            self.load(REF, args[0]);
            a = 1;
        }
        for &t in &p.params {
            let cat = cat_of_desc(&d.type_desc(t));
            self.load(cat, args[a]);
            a += width(cat) as usize;
        }
        let owner = d.type_desc(m.class);
        let (owner, name) = (internal(&owner), d.str(m.name));
        let desc = meta::method_descriptor(d, m.proto)?;
        match kind {
            InvokeKind::Virtual => self.c.invokevirtual(owner, &name, &desc),
            InvokeKind::Super | InvokeKind::Direct => self.c.invokespecial(owner, &name, &desc),
            InvokeKind::Static => self.c.invokestatic(owner, &name, &desc),
            InvokeKind::Interface => self.c.invokeinterface(owner, &name, &desc),
        }
        self.result(i, cat_of_desc(&d.type_desc(p.return_type)));
        Ok(())
    }

    fn fill_array_data(&mut self, pre: &[RegType], array: Reg, w: u16, data: &[u8]) -> Result<()> {
        // ponytail: unrolled, hits the 64 KB method limit on huge tables; move to a static data decode helper if the corpus shows it
        let t = Self::ref_type(pre, array);
        let desc = match t {
            RefType::Null => {
                self.c.aconst_null();
                self.c.athrow();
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

    /// Exception table and handler trampolines, after the body.
    ///
    /// Each dex try becomes one JVM range per run of throwing instructions (code-free
    /// instructions don't break a run; non-throwing ones do), with the try's catches
    /// in order, then its catch-all.
    fn exceptions(&mut self, tries: &[Try], emitted: &[bool]) -> Result<()> {
        if tries.is_empty() {
            return Ok(());
        }
        let end = self.c.new_label();
        self.c.bind(end);
        let mut tramps: Vec<(Addr, Label)> = Vec::new();
        let mut runs: Vec<(usize, usize)> = Vec::new();
        let n = self.insns.len();
        for t in tries {
            let a = self.insns.partition_point(|(x, _)| *x < t.start);
            let b = self.insns.partition_point(|(x, _)| *x < t.end);
            runs.clear();
            let mut open = false;
            for (i, &code) in emitted.iter().enumerate().take(b).skip(a) {
                if code && can_throw(&self.insns[i].1) {
                    match runs.last_mut() {
                        Some(r) if open => r.1 = i + 1,
                        _ => runs.push((i, i + 1)),
                    }
                    open = true;
                } else if code {
                    open = false;
                }
            }
            for &(s, e) in &runs {
                let (s, e) = (self.labels[s], if e < n { self.labels[e] } else { end });
                let handlers = t.catches.iter().map(|&(ty, h)| (Some(ty), h));
                for (ty, h) in handlers.chain(t.catch_all.map(|h| (None, h))) {
                    let tramp = match tramps.iter().find(|x| x.0 == h) {
                        Some(x) => x.1,
                        None => {
                            let l = self.c.new_label();
                            tramps.push((h, l));
                            l
                        }
                    };
                    let desc = ty.map(|ty| self.dex.type_desc(ty));
                    self.c.try_catch(s, e, tramp, desc.as_deref().map(internal));
                }
            }
        }
        for (h, l) in tramps {
            let hi = self.index[h as usize] as usize;
            self.c.bind(l);
            match self.insns[hi].1 {
                Insn::MoveException { dst } => self.store(REF, dst),
                _ => self.c.pop(),
            }
            self.c.goto(self.labels[hi]);
        }
        Ok(())
    }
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
    use super::*;

    #[test]
    fn locals_one_slot_per_register_and_category() {
        // Static (JI)V with 5 registers: v2-v3 = long param, v4 = int param.
        let mut l = Locals::new(5);
        assert_eq!(l.slot(2, LONG), 0);
        assert_eq!(l.slot(4, INT), 2);
        // Other categories of a parameter register and other registers get fresh slots.
        assert_eq!(l.slot(4, FLOAT), 3);
        assert_eq!(l.slot(0, DOUBLE), 4);
        assert_eq!(l.slot(0, REF), 6);
        // Stable on reuse.
        assert_eq!(l.slot(2, LONG), 0);
        assert_eq!(l.slot(0, DOUBLE), 4);
        assert_eq!(l.max().unwrap(), 7);
    }
}
