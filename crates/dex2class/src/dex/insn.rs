//! Dalvik instructions, decoded into a semantic form for the translator.
//!
//! Format reference: <https://source.android.com/docs/core/runtime/dalvik-bytecode>
//! and <https://source.android.com/docs/core/runtime/instruction-formats>.
//!
//! Normalization rules (the translator relies on them):
//! - Size variants collapse: `move/from16`, `move/16` -> `Move`; `goto/16`, `goto/32` -> `Goto`;
//!   `const/4`, `const/16`, `const`, `const/high16` -> `Const` with the final 32-bit value.
//! - `/range` invoke and `filled-new-array` forms expand to an explicit register list.
//! - `/2addr` binary forms become `Binary` with `dst == a`.
//! - Branch, switch, and payload targets are absolute addresses, not offsets.
//! - Switch and `fill-array-data` payloads are resolved into their instruction;
//!   payload pseudo-instructions do not appear in the decoded list.
//! - Odex/quickened and unused opcodes are an error.

use crate::Result;

/// Register number.
pub type Reg = u16;
/// Absolute code-unit offset within a method's `insns`.
pub type Addr = u32;

/// Register width/category for moves and returns.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ValueKind {
    /// 32-bit non-reference (int, float, boolean, ...).
    Single,
    /// 64-bit pair (long, double).
    Wide,
    Object,
}

/// Element/field kind of array and field accesses.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MemberKind {
    /// `aget`/`iget`/`sget` plain: int or float.
    Int,
    /// long or double.
    Wide,
    Object,
    Boolean,
    Byte,
    Char,
    Short,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CmpOp {
    /// `cmpl-float`: NaN yields -1.
    LtFloat,
    /// `cmpg-float`: NaN yields 1.
    GtFloat,
    LtDouble,
    GtDouble,
    Long,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum IfOp {
    Eq,
    Ne,
    Lt,
    Ge,
    Gt,
    Le,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum InvokeKind {
    Virtual,
    Super,
    Direct,
    Static,
    Interface,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UnaryOp {
    NegInt,
    NotInt,
    NegLong,
    NotLong,
    NegFloat,
    NegDouble,
    IntToLong,
    IntToFloat,
    IntToDouble,
    LongToInt,
    LongToFloat,
    LongToDouble,
    FloatToInt,
    FloatToLong,
    FloatToDouble,
    DoubleToInt,
    DoubleToLong,
    DoubleToFloat,
    IntToByte,
    IntToChar,
    IntToShort,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BinaryOp {
    Add,
    Sub,
    Mul,
    Div,
    Rem,
    And,
    Or,
    Xor,
    Shl,
    Shr,
    Ushr,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NumType {
    Int,
    Long,
    Float,
    Double,
}

/// Ops of `binop/lit16` and `binop/lit8` (int only). `Rsub` is `lit - src`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LitOp {
    Add,
    Rsub,
    Mul,
    Div,
    Rem,
    And,
    Or,
    Xor,
    Shl,
    Shr,
    Ushr,
}

/// One decoded instruction. `u32` operands are table indices into [`super::Dex`]
/// (`ty` = type, `field`, `method`, `string`, `proto`, `handle`, `call_site`).
#[derive(Debug, Clone, PartialEq)]
pub enum Insn {
    Nop,
    Move {
        kind: ValueKind,
        dst: Reg,
        src: Reg,
    },
    MoveResult {
        kind: ValueKind,
        dst: Reg,
    },
    MoveException {
        dst: Reg,
    },
    ReturnVoid,
    Return {
        kind: ValueKind,
        src: Reg,
    },
    /// 32-bit constant: int, float bits, or 0 meaning `null`. Type comes from use.
    Const {
        dst: Reg,
        value: i32,
    },
    /// 64-bit constant: long or double bits.
    ConstWide {
        dst: Reg,
        value: i64,
    },
    ConstString {
        dst: Reg,
        string: u32,
    },
    ConstClass {
        dst: Reg,
        ty: u32,
    },
    ConstMethodHandle {
        dst: Reg,
        handle: u32,
    },
    ConstMethodType {
        dst: Reg,
        proto: u32,
    },
    MonitorEnter {
        reg: Reg,
    },
    MonitorExit {
        reg: Reg,
    },
    CheckCast {
        reg: Reg,
        ty: u32,
    },
    InstanceOf {
        dst: Reg,
        src: Reg,
        ty: u32,
    },
    ArrayLength {
        dst: Reg,
        array: Reg,
    },
    NewInstance {
        dst: Reg,
        ty: u32,
    },
    NewArray {
        dst: Reg,
        size: Reg,
        ty: u32,
    },
    /// Result is delivered by a following `MoveResult`.
    FilledNewArray {
        ty: u32,
        args: Vec<Reg>,
    },
    /// Payload resolved: `data` holds `element_width`-byte little-endian elements.
    FillArrayData {
        array: Reg,
        element_width: u16,
        data: Vec<u8>,
    },
    Throw {
        reg: Reg,
    },
    Goto {
        target: Addr,
    },
    PackedSwitch {
        reg: Reg,
        first_key: i32,
        targets: Vec<Addr>,
    },
    SparseSwitch {
        reg: Reg,
        cases: Vec<(i32, Addr)>,
    },
    Cmp {
        op: CmpOp,
        dst: Reg,
        a: Reg,
        b: Reg,
    },
    If {
        op: IfOp,
        a: Reg,
        b: Reg,
        target: Addr,
    },
    IfZ {
        op: IfOp,
        reg: Reg,
        target: Addr,
    },
    ArrayGet {
        kind: MemberKind,
        dst: Reg,
        array: Reg,
        index: Reg,
    },
    ArrayPut {
        kind: MemberKind,
        src: Reg,
        array: Reg,
        index: Reg,
    },
    InstanceGet {
        kind: MemberKind,
        dst: Reg,
        object: Reg,
        field: u32,
    },
    InstancePut {
        kind: MemberKind,
        src: Reg,
        object: Reg,
        field: u32,
    },
    StaticGet {
        kind: MemberKind,
        dst: Reg,
        field: u32,
    },
    StaticPut {
        kind: MemberKind,
        src: Reg,
        field: u32,
    },
    /// `args` is the register list as encoded: a wide argument occupies two consecutive registers.
    Invoke {
        kind: InvokeKind,
        method: u32,
        args: Vec<Reg>,
    },
    InvokePolymorphic {
        method: u32,
        proto: u32,
        args: Vec<Reg>,
    },
    InvokeCustom {
        call_site: u32,
        args: Vec<Reg>,
    },
    Unary {
        op: UnaryOp,
        dst: Reg,
        src: Reg,
    },
    Binary {
        op: BinaryOp,
        ty: NumType,
        dst: Reg,
        a: Reg,
        b: Reg,
    },
    BinaryLit {
        op: LitOp,
        dst: Reg,
        src: Reg,
        lit: i32,
    },
}

/// Decodes a method's code units into `(address, instruction)` pairs in address order.
/// Payload pseudo-instructions are consumed by the instructions that reference them.
/// Every branch and switch target is checked to be the address of a decoded instruction.
pub fn decode(insns: &[u16]) -> Result<Vec<(Addr, Insn)>> {
    let mut out = Vec::new();
    let mut pc = 0usize;
    while pc < insns.len() {
        let w = insns[pc];
        if w & 0xff == 0 && w != 0 {
            // Payload pseudo-instruction: skip it.
            pc = pc
                .checked_add(payload_len(insns, pc)?)
                .ok_or_else(|| err(pc, "payload size overflow"))?;
            if pc > insns.len() {
                return Err(err(pc, "payload runs past end of code"));
            }
            continue;
        }
        let (insn, len) = decode_one(insns, pc)?;
        out.push((pc as Addr, insn));
        pc += len;
    }
    // Branch targets must land on an instruction.
    for (addr, insn) in &out {
        let is_insn = |t: &Addr| out.binary_search_by_key(t, |(a, _)| *a).is_ok();
        let ok = match insn {
            Insn::Goto { target } | Insn::If { target, .. } | Insn::IfZ { target, .. } => {
                is_insn(target)
            }
            Insn::PackedSwitch { targets, .. } => targets.iter().all(is_insn),
            Insn::SparseSwitch { cases, .. } => cases.iter().all(|(_, t)| is_insn(t)),
            _ => true,
        };
        if !ok {
            return Err(err(*addr as usize, "branch target is not an instruction"));
        }
    }
    Ok(out)
}

fn err(pc: usize, msg: &str) -> crate::Error {
    crate::Error(format!("insn @{pc:#06x}: {msg}"))
}

/// Code-unit length of the payload at `pc` (its first unit is the ident).
fn payload_len(insns: &[u16], pc: usize) -> Result<usize> {
    let size = *insns
        .get(pc + 1)
        .ok_or_else(|| err(pc, "truncated payload"))? as usize;
    Ok(match insns[pc] {
        0x0100 => 4 + size * 2,
        0x0200 => 2 + size * 4,
        0x0300 => {
            let count = u32_at(insns, pc + 2)? as usize;
            let bytes = count
                .checked_mul(size)
                .ok_or_else(|| err(pc, "fill-array-data size overflow"))?;
            4 + bytes.div_ceil(2)
        }
        _ => return Err(err(pc, "nop with nonzero high byte")),
    })
}

fn unit(insns: &[u16], i: usize) -> Result<u16> {
    insns
        .get(i)
        .copied()
        .ok_or_else(|| err(i, "truncated instruction"))
}

fn u32_at(insns: &[u16], i: usize) -> Result<u32> {
    Ok(unit(insns, i)? as u32 | (unit(insns, i + 1)? as u32) << 16)
}

/// `pc + off` as an absolute address inside `insns`.
fn target(insns: &[u16], pc: usize, off: i32) -> Result<Addr> {
    let t = (pc as i64) + off as i64;
    if t < 0 || t as usize >= insns.len() {
        return Err(err(pc, "branch target out of range"));
    }
    Ok(t as Addr)
}

/// Resolves the payload referenced by a 31t instruction at `pc` and checks its ident.
fn payload(insns: &[u16], pc: usize, ident: u16) -> Result<usize> {
    let p = target(insns, pc, u32_at(insns, pc + 1)? as i32)? as usize;
    if insns[p] != ident {
        return Err(err(pc, "payload has wrong ident"));
    }
    let end = p
        .checked_add(payload_len(insns, p)?)
        .ok_or_else(|| err(pc, "payload size overflow"))?;
    if end > insns.len() {
        return Err(err(pc, "payload runs past end of code"));
    }
    Ok(p)
}

fn i32_at(insns: &[u16], i: usize) -> i32 {
    // Callers bounds-checked the payload.
    (insns[i] as u32 | (insns[i + 1] as u32) << 16) as i32
}

/// Register list of a 35c/45cc instruction: count in A, registers C D E F G.
fn regs35c(insns: &[u16], pc: usize) -> Result<Vec<Reg>> {
    let w = insns[pc];
    let count = (w >> 12) as usize;
    if count > 5 {
        return Err(err(pc, "35c argument count > 5"));
    }
    let fedc = unit(insns, pc + 2)?;
    let all = [
        fedc & 0xf,
        (fedc >> 4) & 0xf,
        (fedc >> 8) & 0xf,
        fedc >> 12,
        (w >> 8) & 0xf,
    ];
    Ok(all[..count].to_vec())
}

/// Register list of a 3rc/4rcc instruction: count in AA, first register in CCCC.
fn regs3rc(insns: &[u16], pc: usize) -> Result<Vec<Reg>> {
    let count = insns[pc] >> 8;
    let first = unit(insns, pc + 2)?;
    if first as u32 + count as u32 > 0x1_0000 {
        return Err(err(pc, "register range overflows"));
    }
    Ok((0..count).map(|i| first + i).collect())
}

const MEMBER: [MemberKind; 7] = [
    MemberKind::Int,
    MemberKind::Wide,
    MemberKind::Object,
    MemberKind::Boolean,
    MemberKind::Byte,
    MemberKind::Char,
    MemberKind::Short,
];
const VALUE: [ValueKind; 3] = [ValueKind::Single, ValueKind::Wide, ValueKind::Object];
const IF: [IfOp; 6] = [IfOp::Eq, IfOp::Ne, IfOp::Lt, IfOp::Ge, IfOp::Gt, IfOp::Le];
const INVOKE: [InvokeKind; 5] = [
    InvokeKind::Virtual,
    InvokeKind::Super,
    InvokeKind::Direct,
    InvokeKind::Static,
    InvokeKind::Interface,
];
const CMP: [CmpOp; 5] = [
    CmpOp::LtFloat,
    CmpOp::GtFloat,
    CmpOp::LtDouble,
    CmpOp::GtDouble,
    CmpOp::Long,
];
const UNARY: [UnaryOp; 21] = {
    use UnaryOp::*;
    [
        NegInt,
        NotInt,
        NegLong,
        NotLong,
        NegFloat,
        NegDouble,
        IntToLong,
        IntToFloat,
        IntToDouble,
        LongToInt,
        LongToFloat,
        LongToDouble,
        FloatToInt,
        FloatToLong,
        FloatToDouble,
        DoubleToInt,
        DoubleToLong,
        DoubleToFloat,
        IntToByte,
        IntToChar,
        IntToShort,
    ]
};
/// `binop` opcodes 0x90..=0xaf in order (the `/2addr` forms 0xb0..=0xcf repeat it).
const BINARY: [(BinaryOp, NumType); 32] = {
    use BinaryOp::*;
    use NumType::*;
    [
        (Add, Int),
        (Sub, Int),
        (Mul, Int),
        (Div, Int),
        (Rem, Int),
        (And, Int),
        (Or, Int),
        (Xor, Int),
        (Shl, Int),
        (Shr, Int),
        (Ushr, Int),
        (Add, Long),
        (Sub, Long),
        (Mul, Long),
        (Div, Long),
        (Rem, Long),
        (And, Long),
        (Or, Long),
        (Xor, Long),
        (Shl, Long),
        (Shr, Long),
        (Ushr, Long),
        (Add, Float),
        (Sub, Float),
        (Mul, Float),
        (Div, Float),
        (Rem, Float),
        (Add, Double),
        (Sub, Double),
        (Mul, Double),
        (Div, Double),
        (Rem, Double),
    ]
};
const LIT: [LitOp; 11] = {
    use LitOp::*;
    [Add, Rsub, Mul, Div, Rem, And, Or, Xor, Shl, Shr, Ushr]
};

/// Decodes the instruction at `pc` and returns it with its length in code units.
fn decode_one(insns: &[u16], pc: usize) -> Result<(Insn, usize)> {
    let w = insns[pc];
    let op = (w & 0xff) as u8;
    let aa = w >> 8; // AA of formats with an 8-bit first operand
    let a = (w >> 8) & 0xf; // A of B|A|op formats
    let b = w >> 12; // B of B|A|op formats
    let u1 = || unit(insns, pc + 1);
    // 23x / 22b second unit: CC|BB.
    let bb = || Ok::<_, crate::Error>(u1()? & 0xff);
    let cc = || Ok::<_, crate::Error>(u1()? >> 8);
    use Insn::*;
    let (insn, len) = match op {
        0x00 => (Nop, 1),
        0x01..=0x09 => {
            let kind = VALUE[(op as usize - 1) / 3];
            match (op - 1) % 3 {
                0 => (
                    Move {
                        kind,
                        dst: a,
                        src: b,
                    },
                    1,
                ),
                1 => (
                    Move {
                        kind,
                        dst: aa,
                        src: u1()?,
                    },
                    2,
                ),
                _ => (
                    Move {
                        kind,
                        dst: unit(insns, pc + 1)?,
                        src: unit(insns, pc + 2)?,
                    },
                    3,
                ),
            }
        }
        0x0a..=0x0c => (
            MoveResult {
                kind: VALUE[op as usize - 0x0a],
                dst: aa,
            },
            1,
        ),
        0x0d => (MoveException { dst: aa }, 1),
        0x0e => (ReturnVoid, 1),
        0x0f..=0x11 => (
            Return {
                kind: VALUE[op as usize - 0x0f],
                src: aa,
            },
            1,
        ),
        0x12 => (
            Const {
                dst: a,
                value: ((w as i16) >> 12) as i32,
            },
            1,
        ),
        0x13 => (
            Const {
                dst: aa,
                value: u1()? as i16 as i32,
            },
            2,
        ),
        0x14 => (
            Const {
                dst: aa,
                value: u32_at(insns, pc + 1)? as i32,
            },
            3,
        ),
        0x15 => (
            Const {
                dst: aa,
                value: ((u1()? as u32) << 16) as i32,
            },
            2,
        ),
        0x16 => (
            ConstWide {
                dst: aa,
                value: u1()? as i16 as i64,
            },
            2,
        ),
        0x17 => (
            ConstWide {
                dst: aa,
                value: u32_at(insns, pc + 1)? as i32 as i64,
            },
            3,
        ),
        0x18 => {
            let lo = u32_at(insns, pc + 1)? as u64;
            let hi = u32_at(insns, pc + 3)? as u64;
            (
                ConstWide {
                    dst: aa,
                    value: (lo | hi << 32) as i64,
                },
                5,
            )
        }
        0x19 => (
            ConstWide {
                dst: aa,
                value: ((u1()? as u64) << 48) as i64,
            },
            2,
        ),
        0x1a => (
            ConstString {
                dst: aa,
                string: u1()? as u32,
            },
            2,
        ),
        0x1b => (
            ConstString {
                dst: aa,
                string: u32_at(insns, pc + 1)?,
            },
            3,
        ),
        0x1c => (
            ConstClass {
                dst: aa,
                ty: u1()? as u32,
            },
            2,
        ),
        0x1d => (MonitorEnter { reg: aa }, 1),
        0x1e => (MonitorExit { reg: aa }, 1),
        0x1f => (
            CheckCast {
                reg: aa,
                ty: u1()? as u32,
            },
            2,
        ),
        0x20 => (
            InstanceOf {
                dst: a,
                src: b,
                ty: u1()? as u32,
            },
            2,
        ),
        0x21 => (ArrayLength { dst: a, array: b }, 1),
        0x22 => (
            NewInstance {
                dst: aa,
                ty: u1()? as u32,
            },
            2,
        ),
        0x23 => (
            NewArray {
                dst: a,
                size: b,
                ty: u1()? as u32,
            },
            2,
        ),
        0x24 => (
            FilledNewArray {
                ty: u1()? as u32,
                args: regs35c(insns, pc)?,
            },
            3,
        ),
        0x25 => (
            FilledNewArray {
                ty: u1()? as u32,
                args: regs3rc(insns, pc)?,
            },
            3,
        ),
        0x26 => {
            let p = payload(insns, pc, 0x0300)?;
            let width = insns[p + 1];
            if !matches!(width, 1 | 2 | 4 | 8) {
                return Err(err(pc, "fill-array-data element width not 1, 2, 4 or 8"));
            }
            let n = i32_at(insns, p + 2) as u32 as usize * width as usize;
            let data = insns[p + 4..]
                .iter()
                .flat_map(|u| u.to_le_bytes())
                .take(n)
                .collect();
            (
                FillArrayData {
                    array: aa,
                    element_width: width,
                    data,
                },
                3,
            )
        }
        0x27 => (Throw { reg: aa }, 1),
        0x28 => (
            Goto {
                target: target(insns, pc, (w as i16 >> 8) as i32)?,
            },
            1,
        ),
        0x29 => (
            Goto {
                target: target(insns, pc, u1()? as i16 as i32)?,
            },
            2,
        ),
        0x2a => (
            Goto {
                target: target(insns, pc, u32_at(insns, pc + 1)? as i32)?,
            },
            3,
        ),
        0x2b => {
            let p = payload(insns, pc, 0x0100)?;
            let size = insns[p + 1] as usize;
            let first_key = i32_at(insns, p + 2);
            let targets = (0..size)
                .map(|i| target(insns, pc, i32_at(insns, p + 4 + 2 * i)))
                .collect::<Result<_>>()?;
            (
                PackedSwitch {
                    reg: aa,
                    first_key,
                    targets,
                },
                3,
            )
        }
        0x2c => {
            let p = payload(insns, pc, 0x0200)?;
            let size = insns[p + 1] as usize;
            let cases = (0..size)
                .map(|i| {
                    let key = i32_at(insns, p + 2 + 2 * i);
                    Ok((
                        key,
                        target(insns, pc, i32_at(insns, p + 2 + 2 * size + 2 * i))?,
                    ))
                })
                .collect::<Result<_>>()?;
            (SparseSwitch { reg: aa, cases }, 3)
        }
        0x2d..=0x31 => (
            Cmp {
                op: CMP[op as usize - 0x2d],
                dst: aa,
                a: bb()?,
                b: cc()?,
            },
            2,
        ),
        0x32..=0x37 => {
            let t = target(insns, pc, u1()? as i16 as i32)?;
            (
                If {
                    op: IF[op as usize - 0x32],
                    a,
                    b,
                    target: t,
                },
                2,
            )
        }
        0x38..=0x3d => {
            let t = target(insns, pc, u1()? as i16 as i32)?;
            (
                IfZ {
                    op: IF[op as usize - 0x38],
                    reg: aa,
                    target: t,
                },
                2,
            )
        }
        0x44..=0x4a => (
            ArrayGet {
                kind: MEMBER[op as usize - 0x44],
                dst: aa,
                array: bb()?,
                index: cc()?,
            },
            2,
        ),
        0x4b..=0x51 => (
            ArrayPut {
                kind: MEMBER[op as usize - 0x4b],
                src: aa,
                array: bb()?,
                index: cc()?,
            },
            2,
        ),
        0x52..=0x58 => {
            let kind = MEMBER[op as usize - 0x52];
            (
                InstanceGet {
                    kind,
                    dst: a,
                    object: b,
                    field: u1()? as u32,
                },
                2,
            )
        }
        0x59..=0x5f => {
            let kind = MEMBER[op as usize - 0x59];
            (
                InstancePut {
                    kind,
                    src: a,
                    object: b,
                    field: u1()? as u32,
                },
                2,
            )
        }
        0x60..=0x66 => (
            StaticGet {
                kind: MEMBER[op as usize - 0x60],
                dst: aa,
                field: u1()? as u32,
            },
            2,
        ),
        0x67..=0x6d => (
            StaticPut {
                kind: MEMBER[op as usize - 0x67],
                src: aa,
                field: u1()? as u32,
            },
            2,
        ),
        0x6e..=0x72 => {
            let kind = INVOKE[op as usize - 0x6e];
            (
                Invoke {
                    kind,
                    method: u1()? as u32,
                    args: regs35c(insns, pc)?,
                },
                3,
            )
        }
        0x74..=0x78 => {
            let kind = INVOKE[op as usize - 0x74];
            (
                Invoke {
                    kind,
                    method: u1()? as u32,
                    args: regs3rc(insns, pc)?,
                },
                3,
            )
        }
        0x7b..=0x8f => (
            Unary {
                op: UNARY[op as usize - 0x7b],
                dst: a,
                src: b,
            },
            1,
        ),
        0x90..=0xaf => {
            let (op, ty) = BINARY[op as usize - 0x90];
            (
                Binary {
                    op,
                    ty,
                    dst: aa,
                    a: bb()?,
                    b: cc()?,
                },
                2,
            )
        }
        0xb0..=0xcf => {
            let (op, ty) = BINARY[op as usize - 0xb0];
            (
                Binary {
                    op,
                    ty,
                    dst: a,
                    a,
                    b,
                },
                1,
            )
        }
        0xd0..=0xd7 => {
            let lit = u1()? as i16 as i32;
            (
                BinaryLit {
                    op: LIT[op as usize - 0xd0],
                    dst: a,
                    src: b,
                    lit,
                },
                2,
            )
        }
        0xd8..=0xe2 => {
            let lit = cc()? as u8 as i8 as i32;
            (
                BinaryLit {
                    op: LIT[op as usize - 0xd8],
                    dst: aa,
                    src: bb()?,
                    lit,
                },
                2,
            )
        }
        0xfa => {
            let proto = unit(insns, pc + 3)? as u32;
            (
                InvokePolymorphic {
                    method: u1()? as u32,
                    proto,
                    args: regs35c(insns, pc)?,
                },
                4,
            )
        }
        0xfb => {
            let proto = unit(insns, pc + 3)? as u32;
            (
                InvokePolymorphic {
                    method: u1()? as u32,
                    proto,
                    args: regs3rc(insns, pc)?,
                },
                4,
            )
        }
        0xfc => (
            InvokeCustom {
                call_site: u1()? as u32,
                args: regs35c(insns, pc)?,
            },
            3,
        ),
        0xfd => (
            InvokeCustom {
                call_site: u1()? as u32,
                args: regs3rc(insns, pc)?,
            },
            3,
        ),
        0xfe => (
            ConstMethodHandle {
                dst: aa,
                handle: u1()? as u32,
            },
            2,
        ),
        0xff => (
            ConstMethodType {
                dst: aa,
                proto: u1()? as u32,
            },
            2,
        ),
        _ => return Err(err(pc, &format!("unused or odex opcode {op:#04x}"))),
    };
    if pc + len > insns.len() {
        return Err(err(pc, "truncated instruction"));
    }
    Ok((insn, len))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn decodes_basic_forms() {
        // const/4 v1, -1; add-int/2addr v1, v2; if-eqz v1, +3; goto -3; return-void
        let code = [0xf112, 0x21b0, 0x0138, 0x0003, 0xfd28, 0x000e];
        let d = decode(&code).unwrap();
        assert_eq!(d[0], (0, Insn::Const { dst: 1, value: -1 }));
        assert_eq!(
            d[1],
            (
                1,
                Insn::Binary {
                    op: BinaryOp::Add,
                    ty: NumType::Int,
                    dst: 1,
                    a: 1,
                    b: 2
                }
            )
        );
        assert_eq!(
            d[2],
            (
                2,
                Insn::IfZ {
                    op: IfOp::Eq,
                    reg: 1,
                    target: 5
                }
            )
        );
        assert_eq!(d[3], (4, Insn::Goto { target: 1 }));
        assert_eq!(d[4], (5, Insn::ReturnVoid));
    }

    #[test]
    fn resolves_packed_switch_and_skips_payload() {
        // packed-switch v0, +4; return-void; nop(pad); payload {size 2, first 10, +3, +3}
        let code = [0x002b, 0x0004, 0x0000, 0x000e, 0x0100, 2, 10, 0, 3, 0, 3, 0];
        let d = decode(&code).unwrap();
        assert_eq!(d.len(), 2);
        assert_eq!(
            d[0].1,
            Insn::PackedSwitch {
                reg: 0,
                first_key: 10,
                targets: vec![3, 3]
            }
        );
    }

    #[test]
    fn malformed_is_error() {
        assert!(decode(&[0x003e]).is_err()); // unused opcode
        assert!(decode(&[0x0014, 1]).is_err()); // truncated const
        assert!(decode(&[0x0526, 0xffff, 0x7fff]).is_err()); // payload out of range
        assert!(decode(&[0x0100]).is_err()); // truncated payload
        assert!(decode(&[0x7f28]).is_err()); // goto past end
    }
}
