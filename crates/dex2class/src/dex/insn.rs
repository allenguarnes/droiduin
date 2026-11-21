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
