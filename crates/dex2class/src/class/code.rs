//! Bytecode assembler for one method body (JVMS chapter 6, `Code` attribute §4.7.3).

use super::Constant;
use super::mutf8::JStr;
use super::pool::ConstantPool;
use crate::{Error, Result};

/// A branch target. Create with [`CodeBuilder::new_label`], place with [`CodeBuilder::bind`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct Label(u32);

/// JVM value kinds. Sub-int kinds (`Boolean`, `Byte`, `Char`, `Short`) behave as
/// `Int` for locals, returns and arithmetic, and select the element type for
/// arrays (`baload`, `newarray T_CHAR`, ...).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum JType {
    Boolean,
    Byte,
    Char,
    Short,
    Int,
    Long,
    Float,
    Double,
    Ref,
}

impl JType {
    /// Operand stack / local variable slots taken by a value of this type.
    pub fn slots(self) -> u16 {
        match self {
            JType::Long | JType::Double => 2,
            _ => 1,
        }
    }

    /// Opcode offset in the i/l/f/d/a instruction families.
    fn family(self) -> u8 {
        match self {
            JType::Long => 1,
            JType::Float => 2,
            JType::Double => 3,
            JType::Ref => 4,
            _ => 0,
        }
    }
}

/// Comparison for `if<cond>` and `if_icmp<cond>`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Cond {
    Eq,
    Ne,
    Lt,
    Ge,
    Gt,
    Le,
}

/// Arithmetic and bitwise operations, typed by the [`JType`] passed alongside.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ArithOp {
    Add,
    Sub,
    Mul,
    Div,
    Rem,
    Neg,
    Shl,
    Shr,
    Ushr,
    And,
    Or,
    Xor,
}

/// A finished method body, ready to attach to a [`super::Method`].
///
/// Constant-pool references inside it belong to the [`super::ClassFile`] whose
/// builder produced it; attach it only to a method of that class.
#[derive(Debug, Clone)]
pub struct Code {
    pub(crate) bytes: Vec<u8>,
    pub(crate) max_stack: u16,
    pub(crate) max_locals: u16,
    /// `[start_pc, end_pc, handler_pc, catch_type]`.
    pub(crate) exception_table: Vec<[u16; 4]>,
}

impl Code {
    pub fn bytes(&self) -> &[u8] {
        &self.bytes
    }

    pub fn max_stack(&self) -> u16 {
        self.max_stack
    }

    pub fn max_locals(&self) -> u16 {
        self.max_locals
    }
}

#[derive(Debug)]
enum Op {
    /// Fixed encoding. `athrow` and the returns end their block.
    Plain { bytes: [u8; 6], len: u8 },
    /// `goto` or a conditional branch (`if*`, `ifnull`, `ifnonnull`).
    Branch { opcode: u8, target: Label },
    TableSwitch {
        low: i32,
        targets: Vec<Label>,
        default: Label,
    },
    LookupSwitch {
        pairs: Vec<(i32, Label)>,
        default: Label,
    },
}

#[derive(Debug)]
struct Insn {
    op: Op,
    pops: u16,
    pushes: u16,
}

#[derive(Debug)]
struct Handler {
    start: Label,
    end: Label,
    handler: Label,
    catch_type: u16,
}

const GOTO: u8 = 0xa7;
const GOTO_W: u8 = 0xc8;
const WIDE: u8 = 0xc4;
const MAX_CODE: usize = 65535;

/// Assembles one method's bytecode with symbolic operands.
///
/// Obtain it from [`super::ClassFile::code`]. Misuse (bad descriptor, label bound
/// twice, wrong type for an instruction) is recorded and reported by [`finish`](Self::finish).
pub struct CodeBuilder<'a> {
    pool: &'a mut ConstantPool,
    insns: Vec<Insn>,
    /// Instruction index each label is bound to.
    labels: Vec<Option<usize>>,
    handlers: Vec<Handler>,
    locals_used: u32,
    error: Option<Error>,
}

impl<'a> CodeBuilder<'a> {
    pub(crate) fn new(pool: &'a mut ConstantPool) -> Self {
        CodeBuilder {
            pool,
            insns: Vec::new(),
            labels: Vec::new(),
            handlers: Vec::new(),
            locals_used: 0,
            error: None,
        }
    }

    fn fail(&mut self, msg: impl Into<String>) {
        if self.error.is_none() {
            self.error = Some(Error(format!("insn {}: {}", self.insns.len(), msg.into())));
        }
    }

    fn plain(&mut self, b: &[u8], pops: u16, pushes: u16) {
        let mut bytes = [0u8; 6];
        bytes[..b.len()].copy_from_slice(b);
        self.insns.push(Insn {
            op: Op::Plain {
                bytes,
                len: b.len() as u8,
            },
            pops,
            pushes,
        });
    }

    fn with_u16(&mut self, opcode: u8, idx: u16, pops: u16, pushes: u16) {
        let [hi, lo] = idx.to_be_bytes();
        self.plain(&[opcode, hi, lo], pops, pushes);
    }

    // ---- labels and exception handlers ----

    pub fn new_label(&mut self) -> Label {
        self.labels.push(None);
        Label(self.labels.len() as u32 - 1)
    }

    /// Bind `label` to the next instruction emitted.
    pub fn bind(&mut self, label: Label) {
        match self.labels.get_mut(label.0 as usize) {
            Some(slot @ None) => *slot = Some(self.insns.len()),
            Some(Some(_)) => self.fail(format!("label {} bound twice", label.0)),
            None => self.fail(format!("label {} is not from this builder", label.0)),
        }
    }

    /// Add an exception table entry covering `[start, end)`. `catch_type` is an
    /// internal class name, or `None` to catch everything. Entries are searched
    /// in the order added.
    pub fn try_catch(
        &mut self,
        start: Label,
        end: Label,
        handler: Label,
        catch_type: Option<&str>,
    ) {
        let catch_type = catch_type.map_or(0, |c| self.pool.class(c));
        self.handlers.push(Handler {
            start,
            end,
            handler,
            catch_type,
        });
    }

    // ---- constants ----

    pub fn nop(&mut self) {
        self.plain(&[0x00], 0, 0);
    }

    pub fn aconst_null(&mut self) {
        self.plain(&[0x01], 0, 1);
    }

    fn ldc_index(&mut self, idx: u16, slots: u16) {
        if slots == 2 {
            self.with_u16(0x14, idx, 0, 2);
        } else if idx < 256 {
            self.plain(&[0x12, idx as u8], 0, 1);
        } else {
            self.with_u16(0x13, idx, 0, 1);
        }
    }

    /// Push an int: `iconst_*`, `bipush`, `sipush`, or `ldc`/`ldc_w`.
    pub fn iconst(&mut self, v: i32) {
        match v {
            -1..=5 => self.plain(&[(0x03 + v) as u8], 0, 1),
            -128..=127 => self.plain(&[0x10, v as u8], 0, 1),
            -32768..=32767 => {
                let [hi, lo] = (v as i16).to_be_bytes();
                self.plain(&[0x11, hi, lo], 0, 1)
            }
            _ => {
                let i = self.pool.integer(v);
                self.ldc_index(i, 1)
            }
        }
    }

    /// Push a long: `lconst_0/1` or `ldc2_w`.
    pub fn lconst(&mut self, v: i64) {
        match v {
            0 | 1 => self.plain(&[0x09 + v as u8], 0, 2),
            _ => {
                let i = self.pool.long(v);
                self.ldc_index(i, 2)
            }
        }
    }

    /// Push a float: `fconst_0/1/2` (positive zero only) or `ldc`/`ldc_w`.
    pub fn fconst(&mut self, v: f32) {
        match v.to_bits() {
            0 => self.plain(&[0x0b], 0, 1),
            b if b == 1f32.to_bits() => self.plain(&[0x0c], 0, 1),
            b if b == 2f32.to_bits() => self.plain(&[0x0d], 0, 1),
            _ => {
                let i = self.pool.float(v);
                self.ldc_index(i, 1)
            }
        }
    }

    /// Push a double: `dconst_0/1` (positive zero only) or `ldc2_w`.
    pub fn dconst(&mut self, v: f64) {
        match v.to_bits() {
            0 => self.plain(&[0x0e], 0, 2),
            b if b == 1f64.to_bits() => self.plain(&[0x0f], 0, 2),
            _ => {
                let i = self.pool.double(v);
                self.ldc_index(i, 2)
            }
        }
    }

    /// Push a `java.lang.String` constant. Accepts `&str` or [`JStr`] (raw MUTF-8).
    pub fn ldc_str(&mut self, s: impl Into<JStr>) {
        let i = self.pool.string(&s.into());
        self.ldc_index(i, 1);
    }

    /// Push a `java.lang.Class` constant (internal name or array descriptor).
    pub fn ldc_class(&mut self, name: &str) {
        let i = self.pool.class(name);
        self.ldc_index(i, 1);
    }

    /// Push any constant, using the shortest encoding.
    pub fn ldc(&mut self, c: &Constant) {
        match c {
            Constant::Int(v) => self.iconst(*v),
            Constant::Long(v) => self.lconst(*v),
            Constant::Float(v) => self.fconst(*v),
            Constant::Double(v) => self.dconst(*v),
            Constant::String(s) => self.ldc_str(s.clone()),
            Constant::Class(n) => self.ldc_class(n),
        }
    }

    // ---- locals ----

    fn local(&mut self, short_base: u8, long_op: u8, ty: JType, slot: u16) {
        self.locals_used = self.locals_used.max(slot as u32 + ty.slots() as u32);
        let f = ty.family();
        let (pops, pushes) = if long_op < 0x36 {
            (0, ty.slots())
        } else {
            (ty.slots(), 0)
        };
        if slot <= 3 {
            self.plain(&[short_base + f * 4 + slot as u8], pops, pushes);
        } else if slot <= 255 {
            self.plain(&[long_op + f, slot as u8], pops, pushes);
        } else {
            let [hi, lo] = slot.to_be_bytes();
            self.plain(&[WIDE, long_op + f, hi, lo], pops, pushes);
        }
    }

    /// `iload`/`lload`/`fload`/`dload`/`aload`, short or `wide` form as needed.
    pub fn load(&mut self, ty: JType, slot: u16) {
        self.local(0x1a, 0x15, ty, slot);
    }

    /// `istore`/`lstore`/`fstore`/`dstore`/`astore`, short or `wide` form as needed.
    pub fn store(&mut self, ty: JType, slot: u16) {
        self.local(0x3b, 0x36, ty, slot);
    }

    /// `iinc`, or `wide iinc` when the slot or delta needs it.
    pub fn iinc(&mut self, slot: u16, delta: i16) {
        self.locals_used = self.locals_used.max(slot as u32 + 1);
        if slot <= 255 && (-128..=127).contains(&delta) {
            self.plain(&[0x84, slot as u8, delta as u8], 0, 0);
        } else {
            let [s1, s2] = slot.to_be_bytes();
            let [d1, d2] = delta.to_be_bytes();
            self.plain(&[WIDE, 0x84, s1, s2, d1, d2], 0, 0);
        }
    }

    // ---- arithmetic, conversions, comparisons ----

    /// Typed arithmetic. Bitwise ops and shifts take `Int` or `Long` only.
    pub fn arith(&mut self, op: ArithOp, ty: JType) {
        let w = ty.slots();
        let f = ty.family();
        if f == 4 {
            return self.fail(format!("{op:?} on a reference"));
        }
        let (base, pops) = match op {
            ArithOp::Add => (0x60, 2 * w),
            ArithOp::Sub => (0x64, 2 * w),
            ArithOp::Mul => (0x68, 2 * w),
            ArithOp::Div => (0x6c, 2 * w),
            ArithOp::Rem => (0x70, 2 * w),
            ArithOp::Neg => (0x74, w),
            _ if f >= 2 => return self.fail(format!("{op:?} on {ty:?}")),
            // Shift count is always an int.
            ArithOp::Shl => (0x78, w + 1),
            ArithOp::Shr => (0x7a, w + 1),
            ArithOp::Ushr => (0x7c, w + 1),
            ArithOp::And => (0x7e, 2 * w),
            ArithOp::Or => (0x80, 2 * w),
            ArithOp::Xor => (0x82, 2 * w),
        };
        self.plain(&[base + f], pops, w);
    }

    /// Primitive conversion (`i2l`, `d2f`, `i2b`, ...). `to` may be `Byte`/`Char`/`Short` from `Int`.
    pub fn convert(&mut self, from: JType, to: JType) {
        use JType::*;
        let op = match (from, to) {
            (Int, Long) => 0x85,
            (Int, Float) => 0x86,
            (Int, Double) => 0x87,
            (Long, Int) => 0x88,
            (Long, Float) => 0x89,
            (Long, Double) => 0x8a,
            (Float, Int) => 0x8b,
            (Float, Long) => 0x8c,
            (Float, Double) => 0x8d,
            (Double, Int) => 0x8e,
            (Double, Long) => 0x8f,
            (Double, Float) => 0x90,
            (Int, Byte) => 0x91,
            (Int, Char) => 0x92,
            (Int, Short) => 0x93,
            _ => return self.fail(format!("no conversion from {from:?} to {to:?}")),
        };
        self.plain(&[op], from.slots(), to.slots());
    }

    pub fn lcmp(&mut self) {
        self.plain(&[0x94], 4, 1);
    }
    pub fn fcmpl(&mut self) {
        self.plain(&[0x95], 2, 1);
    }
    pub fn fcmpg(&mut self) {
        self.plain(&[0x96], 2, 1);
    }
    pub fn dcmpl(&mut self) {
        self.plain(&[0x97], 4, 1);
    }
    pub fn dcmpg(&mut self) {
        self.plain(&[0x98], 4, 1);
    }

    // ---- control flow ----

    fn branch(&mut self, opcode: u8, target: Label, pops: u16) {
        self.insns.push(Insn {
            op: Op::Branch { opcode, target },
            pops,
            pushes: 0,
        });
    }

    /// `ifeq`..`ifle`: compare an int with zero.
    pub fn if_zero(&mut self, cond: Cond, target: Label) {
        self.branch(0x99 + cond as u8, target, 1);
    }

    /// `if_icmpeq`..`if_icmple`: compare two ints.
    pub fn if_icmp(&mut self, cond: Cond, target: Label) {
        self.branch(0x9f + cond as u8, target, 2);
    }

    pub fn if_acmpeq(&mut self, target: Label) {
        self.branch(0xa5, target, 2);
    }
    pub fn if_acmpne(&mut self, target: Label) {
        self.branch(0xa6, target, 2);
    }
    pub fn ifnull(&mut self, target: Label) {
        self.branch(0xc6, target, 1);
    }
    pub fn ifnonnull(&mut self, target: Label) {
        self.branch(0xc7, target, 1);
    }
    pub fn goto(&mut self, target: Label) {
        self.branch(GOTO, target, 0);
    }

    /// `tableswitch` over keys `low ..= low + targets.len() - 1`.
    pub fn tableswitch(&mut self, low: i32, targets: &[Label], default: Label) {
        if targets.is_empty() || low.checked_add(targets.len() as i32 - 1).is_none() {
            return self.fail("tableswitch range is empty or overflows");
        }
        let op = Op::TableSwitch {
            low,
            targets: targets.to_vec(),
            default,
        };
        self.insns.push(Insn {
            op,
            pops: 1,
            pushes: 0,
        });
    }

    /// `lookupswitch`. Pairs may be given in any order; keys must be distinct.
    pub fn lookupswitch(&mut self, pairs: &[(i32, Label)], default: Label) {
        let mut pairs = pairs.to_vec();
        pairs.sort_by_key(|p| p.0);
        if pairs.windows(2).any(|w| w[0].0 == w[1].0) {
            return self.fail("lookupswitch has duplicate keys");
        }
        self.insns.push(Insn {
            op: Op::LookupSwitch { pairs, default },
            pops: 1,
            pushes: 0,
        });
    }

    pub fn return_void(&mut self) {
        self.plain(&[0xb1], 0, 0);
    }

    /// `ireturn`/`lreturn`/`freturn`/`dreturn`/`areturn`.
    pub fn return_value(&mut self, ty: JType) {
        self.plain(&[0xac + ty.family()], ty.slots(), 0);
    }

    pub fn athrow(&mut self) {
        self.plain(&[0xbf], 1, 0);
    }

    // ---- fields and methods ----

    fn field(&mut self, opcode: u8, owner: &str, name: &str, desc: &str) {
        let Some(w) = field_slots(desc) else {
            return self.fail(format!("bad field descriptor {desc:?}"));
        };
        let idx = self.pool.field_ref(owner, name, desc);
        let (pops, pushes) = match opcode {
            0xb2 => (0, w),
            0xb3 => (w, 0),
            0xb4 => (1, w),
            _ => (1 + w, 0),
        };
        self.with_u16(opcode, idx, pops, pushes);
    }

    pub fn getstatic(&mut self, owner: &str, name: &str, desc: &str) {
        self.field(0xb2, owner, name, desc);
    }
    pub fn putstatic(&mut self, owner: &str, name: &str, desc: &str) {
        self.field(0xb3, owner, name, desc);
    }
    pub fn getfield(&mut self, owner: &str, name: &str, desc: &str) {
        self.field(0xb4, owner, name, desc);
    }
    pub fn putfield(&mut self, owner: &str, name: &str, desc: &str) {
        self.field(0xb5, owner, name, desc);
    }

    fn invoke(&mut self, opcode: u8, owner: &str, name: &str, desc: &str) {
        let Some((args, ret)) = method_slots(desc) else {
            return self.fail(format!("bad method descriptor {desc:?}"));
        };
        let receiver = u16::from(opcode != 0xb8);
        let idx = self.pool.method_ref(owner, name, desc, opcode == 0xb9);
        let pops = args + receiver;
        let [hi, lo] = idx.to_be_bytes();
        if opcode == 0xb9 {
            if pops > 255 {
                return self.fail("invokeinterface with more than 255 argument slots");
            }
            self.plain(&[opcode, hi, lo, pops as u8, 0], pops, ret);
        } else {
            self.plain(&[opcode, hi, lo], pops, ret);
        }
    }

    pub fn invokevirtual(&mut self, owner: &str, name: &str, desc: &str) {
        self.invoke(0xb6, owner, name, desc);
    }
    pub fn invokespecial(&mut self, owner: &str, name: &str, desc: &str) {
        self.invoke(0xb7, owner, name, desc);
    }
    pub fn invokestatic(&mut self, owner: &str, name: &str, desc: &str) {
        self.invoke(0xb8, owner, name, desc);
    }
    pub fn invokeinterface(&mut self, owner: &str, name: &str, desc: &str) {
        self.invoke(0xb9, owner, name, desc);
    }

    // ---- objects and arrays ----

    pub fn new_(&mut self, class: &str) {
        let i = self.pool.class(class);
        self.with_u16(0xbb, i, 0, 1);
    }

    /// `newarray` for a primitive element type.
    pub fn newarray(&mut self, elem: JType) {
        let atype = match elem {
            JType::Boolean => 4,
            JType::Char => 5,
            JType::Float => 6,
            JType::Double => 7,
            JType::Byte => 8,
            JType::Short => 9,
            JType::Int => 10,
            JType::Long => 11,
            JType::Ref => return self.fail("newarray of references; use anewarray"),
        };
        self.plain(&[0xbc, atype], 1, 1);
    }

    /// `anewarray` with the element class (internal name or array descriptor).
    pub fn anewarray(&mut self, elem_class: &str) {
        let i = self.pool.class(elem_class);
        self.with_u16(0xbd, i, 1, 1);
    }

    /// `multianewarray` with the full array descriptor (`[[I`) and the dimensions to pop.
    pub fn multianewarray(&mut self, array_desc: &str, dims: u8) {
        if dims == 0 || array_desc.bytes().take_while(|&b| b == b'[').count() < dims as usize {
            return self.fail(format!(
                "multianewarray {array_desc:?} with {dims} dimensions"
            ));
        }
        let [hi, lo] = self.pool.class(array_desc).to_be_bytes();
        self.plain(&[0xc5, hi, lo, dims], dims as u16, 1);
    }

    pub fn arraylength(&mut self) {
        self.plain(&[0xbe], 1, 1);
    }

    /// `iaload`/`laload`/`faload`/`daload`/`aaload`/`baload`/`caload`/`saload`.
    pub fn array_load(&mut self, elem: JType) {
        self.plain(&[0x2e + array_family(elem)], 2, elem.slots());
    }

    /// `iastore`/.../`sastore`.
    pub fn array_store(&mut self, elem: JType) {
        self.plain(&[0x4f + array_family(elem)], 2 + elem.slots(), 0);
    }

    pub fn checkcast(&mut self, class: &str) {
        let i = self.pool.class(class);
        self.with_u16(0xc0, i, 1, 1);
    }

    pub fn instanceof(&mut self, class: &str) {
        let i = self.pool.class(class);
        self.with_u16(0xc1, i, 1, 1);
    }

    pub fn monitorenter(&mut self) {
        self.plain(&[0xc2], 1, 0);
    }
    pub fn monitorexit(&mut self) {
        self.plain(&[0xc3], 1, 0);
    }

    // ---- stack manipulation (effects in slots) ----

    pub fn pop(&mut self) {
        self.plain(&[0x57], 1, 0);
    }
    pub fn pop2(&mut self) {
        self.plain(&[0x58], 2, 0);
    }
    pub fn dup(&mut self) {
        self.plain(&[0x59], 1, 2);
    }
    pub fn dup_x1(&mut self) {
        self.plain(&[0x5a], 2, 3);
    }
    pub fn dup_x2(&mut self) {
        self.plain(&[0x5b], 3, 4);
    }
    pub fn dup2(&mut self) {
        self.plain(&[0x5c], 2, 4);
    }
    pub fn dup2_x1(&mut self) {
        self.plain(&[0x5d], 3, 5);
    }
    pub fn dup2_x2(&mut self) {
        self.plain(&[0x5e], 4, 6);
    }
    pub fn swap(&mut self) {
        self.plain(&[0x5f], 2, 2);
    }

    // ---- finish ----

    /// Resolve labels, compute `max_stack`, and encode the method body.
    ///
    /// Fails on recorded misuse, unbound labels, stack underflow or inconsistent
    /// stack depth at a merge point, control falling off the end, local slots
    /// beyond `max_locals`, or code longer than 65535 bytes.
    pub fn finish(self, max_locals: u16) -> Result<Code> {
        if let Some(e) = self.error {
            return Err(e);
        }
        self.pool.check()?;
        if self.insns.is_empty() {
            return Err(Error("empty method body".into()));
        }
        if self.locals_used > max_locals as u32 {
            return Err(Error(format!(
                "code uses {} local slots but max_locals is {max_locals}",
                self.locals_used
            )));
        }
        let pos = |l: Label| -> Result<usize> {
            match self.labels.get(l.0 as usize) {
                Some(Some(i)) => Ok(*i),
                Some(None) => Err(Error(format!("label {} is never bound", l.0))),
                None => Err(Error(format!("label {} is not from this builder", l.0))),
            }
        };
        let mut handlers = Vec::with_capacity(self.handlers.len());
        for h in &self.handlers {
            let (s, e, t) = (pos(h.start)?, pos(h.end)?, pos(h.handler)?);
            if s >= e {
                return Err(Error(format!(
                    "empty try range for handler label {}",
                    h.handler.0
                )));
            }
            handlers.push((s, e, t, h.catch_type));
        }
        let max_stack = self.max_stack(&pos, &handlers)?;
        let (offsets, wide) = self.layout(&pos)?;
        let bytes = self.encode(&pos, &offsets, &wide)?;
        let exception_table = handlers
            .iter()
            .map(|&(s, e, t, c)| [offsets[s] as u16, offsets[e] as u16, offsets[t] as u16, c])
            .collect();
        Ok(Code {
            bytes,
            max_stack,
            max_locals,
            exception_table,
        })
    }

    fn successors(&self, i: usize, pos: &impl Fn(Label) -> Result<usize>) -> Result<Vec<usize>> {
        let mut out = Vec::new();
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
        Ok(out)
    }

    /// Data-flow over the instruction graph: the stack depth at every reachable
    /// instruction must be unique; handlers are entered with depth 1.
    fn max_stack(
        &self,
        pos: &impl Fn(Label) -> Result<usize>,
        handlers: &[(usize, usize, usize, u16)],
    ) -> Result<u16> {
        let mut depth: Vec<Option<u32>> = vec![None; self.insns.len()];
        let mut work = Vec::new();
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
            for s in self.successors(i, pos)? {
                reach(&mut depth, &mut work, s, nd, i)?;
            }
            // Includes the pushed values even when nothing follows (e.g. `athrow`).
            max = max.max(d).max(nd);
        }
        u16::try_from(max).map_err(|_| Error(format!("max_stack {max} exceeds 65535")))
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
    fn layout(&self, pos: &impl Fn(Label) -> Result<usize>) -> Result<(Vec<usize>, Vec<bool>)> {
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

    fn encode(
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
                    out.extend_from_slice(&(low + targets.len() as i32 - 1).to_be_bytes());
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

fn array_family(elem: JType) -> u8 {
    match elem {
        JType::Int => 0,
        JType::Long => 1,
        JType::Float => 2,
        JType::Double => 3,
        JType::Ref => 4,
        JType::Boolean | JType::Byte => 5,
        JType::Char => 6,
        JType::Short => 7,
    }
}

/// Parse one field type at `b[*i..]`, returning its slot count.
fn parse_type(b: &[u8], i: &mut usize) -> Option<u16> {
    let c = *b.get(*i)?;
    *i += 1;
    match c {
        b'B' | b'C' | b'F' | b'I' | b'S' | b'Z' => Some(1),
        b'J' | b'D' => Some(2),
        b'L' => {
            let end = b[*i..].iter().position(|&x| x == b';')?;
            if end == 0 {
                return None;
            }
            *i += end + 1;
            Some(1)
        }
        b'[' => {
            while b.get(*i) == Some(&b'[') {
                *i += 1;
            }
            parse_type(b, i)?;
            Some(1)
        }
        _ => None,
    }
}

fn field_slots(desc: &str) -> Option<u16> {
    let b = desc.as_bytes();
    let mut i = 0;
    let w = parse_type(b, &mut i)?;
    (i == b.len()).then_some(w)
}

/// `(argument slots, return slots)` of a method descriptor.
fn method_slots(desc: &str) -> Option<(u16, u16)> {
    let b = desc.as_bytes();
    if b.first() != Some(&b'(') {
        return None;
    }
    let mut i = 1;
    let mut args = 0u16;
    while *b.get(i)? != b')' {
        args = args.checked_add(parse_type(b, &mut i)?)?;
    }
    i += 1;
    if b.get(i) == Some(&b'V') && i + 1 == b.len() {
        return Some((args, 0));
    }
    let ret = parse_type(b, &mut i)?;
    (i == b.len()).then_some((args, ret))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn descriptors() {
        assert_eq!(method_slots("()V"), Some((0, 0)));
        assert_eq!(method_slots("(IJ[DLjava/lang/String;)D"), Some((5, 2)));
        assert_eq!(method_slots("([[J)[J"), Some((1, 1)));
        assert_eq!(method_slots("(I"), None);
        assert_eq!(method_slots("(L;)V"), None);
        assert_eq!(method_slots("()VV"), None);
        assert_eq!(field_slots("J"), Some(2));
        assert_eq!(field_slots("V"), None);
    }

    #[test]
    fn inverts_conditionals() {
        assert_eq!(invert(0x99), 0x9a); // ifeq -> ifne
        assert_eq!(invert(0x9c), 0x9b); // ifge -> iflt
        assert_eq!(invert(0xa4), 0xa3); // if_icmple -> if_icmpgt
        assert_eq!(invert(0xa5), 0xa6); // if_acmpeq -> if_acmpne
        assert_eq!(invert(0xc6), 0xc7);
    }

    #[test]
    fn short_forms() {
        let mut pool = ConstantPool::default();
        let mut c = CodeBuilder::new(&mut pool);
        c.iconst(5);
        c.store(JType::Int, 0);
        c.iconst(100);
        c.store(JType::Int, 4);
        c.iconst(1000);
        c.store(JType::Int, 300);
        c.iinc(300, 1);
        c.return_void();
        let code = c.finish(301).unwrap();
        assert_eq!(
            code.bytes(),
            [
                0x08, 0x3b, 0x10, 100, 0x36, 4, 0x11, 0x03, 0xe8, WIDE, 0x36, 1, 44, WIDE, 0x84, 1,
                44, 0, 1, 0xb1
            ]
        );
        assert_eq!(code.max_stack(), 1);
    }

    #[test]
    fn stack_underflow_is_an_error() {
        let mut pool = ConstantPool::default();
        let mut c = CodeBuilder::new(&mut pool);
        c.pop();
        c.return_void();
        assert!(c.finish(0).is_err());
    }
}
