//! Register type inference: the lattice, the per-method result, and descriptor ids.
//!
//! Dex registers are untyped; JVM locals are typed. Codegen gives each dex
//! register one JVM local per *category* (int, float, long, double, ref).
//! [`infer`] computes, before each instruction, which categories of each
//! register hold a valid current value, plus the reference type where it
//! matters (array element types, `null`, uninitialized objects).
//!
//! A value of ambiguous type (`const 0`, `const-wide`) is valid in every
//! category it could be; codegen stores it into each of them that is live. Uses then pick a
//! category the operand must have (from method, field, array, or op types).
//!
//! Wide values live in the low register's categories; the high register is
//! invalid (cats 0) while the pair holds a wide value.
//!
//! Categories nothing reads later are dropped ([`live`]), so a value is stored only where
//! it is used, and dead registers are `Top` in stack map frames.
//!
//! Reference types are [`TypeId`]s, so frames are plain `Copy` data. Uninitialized
//! objects (JVMS 4.10.1.2) are tracked so codegen can emit verification types.

mod infer;
mod live;

use std::borrow::Cow;

use crate::class::JType;
use crate::dex::*;

pub use infer::infer;

pub const INT: u8 = 1;
pub const FLOAT: u8 = 2;
pub const LONG: u8 = 4;
pub const DOUBLE: u8 = 8;
pub const REF: u8 = 16;
/// `LONG | DOUBLE`.
pub const WIDE: u8 = LONG | DOUBLE;

/// A type descriptor: an index into `dex.types`, or, from `dex.types.len()` on,
/// into the method's table of derived descriptors the dex lacks. Read it with
/// [`MethodTypes::desc`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TypeId(pub u32);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RefType {
    /// Only `null` reaches here.
    Null,
    Known(TypeId),
    /// Paths disagree on the type.
    Unknown,
    /// Result of the `new-instance` at this address, before its `<init>`.
    Uninit(Addr),
    /// The receiver of a constructor before its super or this `<init>` call.
    UninitThis,
}

impl RefType {
    fn join(self, o: RefType) -> RefType {
        match (self, o) {
            _ if self == o => self,
            (RefType::Null, k @ RefType::Known(_)) | (k @ RefType::Known(_), RefType::Null) => k,
            _ => RefType::Unknown,
        }
    }
}

/// Valid categories of one register. `ref_type` is `Some` iff `cats & REF != 0`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct RegType {
    pub cats: u8,
    pub ref_type: Option<RefType>,
}

impl RegType {
    pub fn prim(cats: u8) -> RegType {
        RegType {
            cats,
            ref_type: None,
        }
    }

    pub fn reference(t: RefType) -> RegType {
        RegType {
            cats: REF,
            ref_type: Some(t),
        }
    }

    /// Keeps only the categories in `mask`.
    fn only(self, mask: u8) -> RegType {
        let cats = self.cats & mask;
        RegType {
            cats,
            ref_type: self.ref_type.filter(|_| cats & REF != 0),
        }
    }

    fn join(self, o: RegType) -> RegType {
        let mut cats = self.cats & o.cats;
        let ref_type = match (self.ref_type, o.ref_type) {
            (Some(a), Some(b)) if cats & REF != 0 => {
                let j = a.join(b);
                let uninit = |t| matches!(t, RefType::Uninit(_) | RefType::UninitThis);
                // An uninitialized object merged with anything else is unusable, as
                // in ART; the JVM assigns it only to itself and top (JVMS §4.10.1.2).
                if j == RefType::Unknown && (uninit(a) || uninit(b)) {
                    cats &= !REF;
                    None
                } else {
                    Some(j)
                }
            }
            _ => None,
        };
        RegType { cats, ref_type }
    }
}

/// A descriptor missing from `dex.types`.
#[derive(Debug, Clone, Copy)]
enum Derived {
    /// `dex.types[ty]` without its first `skip` bytes: an array's element type.
    Elem {
        ty: u32,
        skip: u32,
    },
    Named(&'static str),
}

/// The descriptors [`TypeId`]s of one method refer to.
#[derive(Debug, Clone, Default)]
struct TypeTable {
    derived: Vec<Derived>,
}

impl TypeTable {
    fn bytes<'d>(&self, dex: &'d Dex, t: TypeId) -> &'d [u8] {
        let n = dex.types.len();
        match (t.0 as usize).checked_sub(n) {
            None => &dex.strings[dex.types[t.0 as usize] as usize],
            Some(i) => match self.derived[i] {
                Derived::Elem { ty, skip } => {
                    &dex.strings[dex.types[ty as usize] as usize][skip as usize..]
                }
                Derived::Named(s) => s.as_bytes(),
            },
        }
    }

    fn desc<'d>(&self, dex: &'d Dex, t: TypeId) -> Cow<'d, str> {
        let n = dex.types.len();
        match (t.0 as usize).checked_sub(n) {
            None => dex.type_desc(t.0),
            Some(i) => match self.derived[i] {
                // The skipped bytes are ASCII `[`s, so they skip the same in decoded text.
                Derived::Elem { ty, skip } => match dex.type_desc(ty) {
                    Cow::Borrowed(s) => Cow::Borrowed(&s[skip as usize..]),
                    Cow::Owned(s) => Cow::Owned(s[skip as usize..].to_owned()),
                },
                Derived::Named(s) => Cow::Borrowed(s),
            },
        }
    }

    fn is_array(&self, dex: &Dex, t: TypeId) -> bool {
        self.bytes(dex, t).first() == Some(&b'[')
    }

    /// The id of `d`: its dex type if the dex has one, else a derived entry.
    fn intern(&mut self, dex: &Dex, d: Derived) -> TypeId {
        let b: &[u8] = match d {
            Derived::Elem { ty, skip } => {
                &dex.strings[dex.types[ty as usize] as usize][skip as usize..]
            }
            Derived::Named(s) => s.as_bytes(),
        };
        // Type ids sort by descriptor in UTF-16 code units, which raw MUTF-8 byte order matches.
        if let Ok(i) = dex
            .types
            .binary_search_by(|&s| dex.strings[s as usize].as_slice().cmp(b))
        {
            return TypeId(i as u32);
        }
        let n = dex.types.len();
        let i =
            match (0..self.derived.len()).find(|&i| self.bytes(dex, TypeId((n + i) as u32)) == b) {
                Some(i) => i,
                None => {
                    self.derived.push(d);
                    self.derived.len() - 1
                }
            };
        TypeId((n + i) as u32)
    }

    /// Element type of array type `t`.
    fn elem(&mut self, dex: &Dex, t: TypeId) -> TypeId {
        let d = match (t.0 as usize).checked_sub(dex.types.len()) {
            None => Derived::Elem { ty: t.0, skip: 1 },
            Some(i) => match self.derived[i] {
                Derived::Elem { ty, skip } => Derived::Elem { ty, skip: skip + 1 },
                Derived::Named(s) => Derived::Named(&s[1..]),
            },
        };
        self.intern(dex, d)
    }

    /// Element category of an `aget`/`aput` of `kind` on an array of type `array`.
    /// `None` when the array type is not known and the category matters (`Int`
    /// and `Wide` kinds). On a `null` array the access always throws, so the value is
    /// every category of the kind (`Int` INT|FLOAT, `Wide` LONG|DOUBLE): that keeps the
    /// result monotone as `null` joins into an array type during inference.
    fn elem_cat(&self, dex: &Dex, array: RefType, kind: MemberKind) -> Option<u8> {
        use MemberKind as K;
        match (kind, array) {
            (K::Boolean | K::Byte | K::Char | K::Short, _) => Some(INT),
            (_, RefType::Known(t)) if self.is_array(dex, t) => {
                Some(cat_of_bytes(&self.bytes(dex, t)[1..]))
            }
            (K::Object, _) => Some(REF),
            (K::Wide, RefType::Null) => Some(WIDE),
            (_, RefType::Null) => Some(INT | FLOAT),
            _ => None,
        }
    }
}

/// Inferred register types of one method.
#[derive(Debug, Clone)]
pub struct MethodTypes {
    /// Registers per frame: the dex ones, plus the ghost in constructors.
    regs: usize,
    /// In a constructor, the register past the dex ones that stands for the JVM's local 0:
    /// `UninitThis` until the `<init>` call on `this`, then the class. The JVM keeps
    /// `flagThisUninit` (JVMS §4.10.1.4) until that call even when the dex overwrites every
    /// copy of the receiver (a `move-exception` into it in a handler before the super call),
    /// and a frame can carry the flag only through a local holding `uninitializedThis`.
    ghost: Option<Reg>,
    /// Pre-frames, `regs + 1` slots per instruction; the last slot is the pending
    /// `move-result` value (cats 0 = none), set only after invokes and `filled-new-array`.
    slots: Vec<RegType>,
    reached: Vec<bool>,
    /// Instructions with an operand of a category they cannot take, by index, with the
    /// error message: code ART's verifier rejects (the whole class, VerifyError on first
    /// use). Codegen makes each throw `VerifyError` instead, so only the path through it
    /// fails. Never in code d8 or javac emits; R8 has produced it (an interface call on an
    /// unboxed enum's int).
    rejected: Vec<(usize, String)>,
    table: TypeTable,
}

impl MethodTypes {
    /// Number of instructions.
    pub fn len(&self) -> usize {
        self.reached.len()
    }

    pub fn is_empty(&self) -> bool {
        self.reached.is_empty()
    }

    /// Registers per frame: the dex ones, plus the ghost in constructors.
    pub fn regs(&self) -> usize {
        self.regs
    }

    /// The constructor's ghost register, when the JVM's local 0 must stay its own: some
    /// reached frame has `this` uninitialized in the ghost but in no dex register.
    pub fn ghost(&self) -> Option<Reg> {
        let g = self.ghost?;
        let uninit = |v: &RegType| v.ref_type == Some(RefType::UninitThis);
        (0..self.len())
            .filter_map(|i| self.frame(i))
            .any(|f| uninit(&f[g as usize]) && !f[..g as usize].iter().any(uninit))
            .then_some(g)
    }

    /// Register types before instruction `i`, the ghost included; `None` when unreachable.
    pub fn frame(&self, i: usize) -> Option<&[RegType]> {
        let w = self.regs + 1;
        self.reached
            .get(i)
            .filter(|&&r| r)
            .map(|_| &self.slots[i * w..i * w + self.regs])
    }

    /// The rejected instructions (see the field), sorted by index.
    pub fn rejected(&self) -> &[(usize, String)] {
        &self.rejected
    }

    /// The error message if instruction `i` is rejected.
    pub fn rejection(&self, i: usize) -> Option<&str> {
        let k = self.rejected.binary_search_by_key(&i, |r| r.0).ok()?;
        Some(&self.rejected[k].1)
    }

    /// Descriptor of `t`, e.g. `Ljava/lang/String;` or `[I`.
    pub fn desc<'d>(&self, dex: &'d Dex, t: TypeId) -> Cow<'d, str> {
        self.table.desc(dex, t)
    }

    /// See [`TypeTable::elem_cat`].
    pub fn elem_cat(&self, dex: &Dex, array: RefType, kind: MemberKind) -> Option<u8> {
        self.table.elem_cat(dex, array, kind)
    }
}

fn cat_of_bytes(desc: &[u8]) -> u8 {
    match crate::desc::kind(desc) {
        Some(JType::Boolean | JType::Byte | JType::Char | JType::Short | JType::Int) => INT,
        Some(JType::Float) => FLOAT,
        Some(JType::Long) => LONG,
        Some(JType::Double) => DOUBLE,
        Some(JType::Ref) => REF,
        None => 0,
    }
}

/// Category of a type descriptor; 0 for `V`.
pub fn cat_of_desc(desc: &str) -> u8 {
    cat_of_bytes(desc.as_bytes())
}

/// Category of dex type `t`.
fn type_cat(dex: &Dex, t: u32) -> u8 {
    cat_of_bytes(&dex.strings[dex.types[t as usize] as usize])
}

/// The value a slot of dex type `t` (field, return, parameter) holds.
fn value_of_type(dex: &Dex, t: u32) -> RegType {
    match type_cat(dex, t) {
        REF => RegType::reference(RefType::Known(TypeId(t))),
        c => RegType::prim(c),
    }
}

/// Categories a move or return of `kind` can carry.
/// The class a `new-instance` at `addr` of `insns` creates.
pub(crate) fn new_instance_class(insns: &[(Addr, Insn)], addr: Addr) -> Option<u32> {
    let i = insns.binary_search_by_key(&addr, |(a, _)| *a).ok()?;
    match insns[i].1 {
        Insn::NewInstance { ty, .. } => Some(ty),
        _ => None,
    }
}

/// Categories a `move` of `kind` carries from a source holding `v`. ART copies the
/// source's type as is (`RegisterLine::CopyRegister1`), so a zero constant stays int,
/// float and null through `move` and `move-object` alike.
pub(crate) fn move_cats(kind: ValueKind, v: RegType) -> u8 {
    match v.ref_type {
        Some(RefType::Null) if kind != ValueKind::Wide => v.cats & (INT | FLOAT | REF),
        _ => kind_mask(kind),
    }
}

pub(crate) fn kind_mask(kind: ValueKind) -> u8 {
    match kind {
        ValueKind::Single => INT | FLOAT,
        ValueKind::Wide => WIDE,
        ValueKind::Object => REF,
    }
}

pub(crate) fn num_cat(t: NumType) -> u8 {
    match t {
        NumType::Int => INT,
        NumType::Long => LONG,
        NumType::Float => FLOAT,
        NumType::Double => DOUBLE,
    }
}

/// (source category, result category).
pub(crate) fn unary_cats(op: UnaryOp) -> (u8, u8) {
    use UnaryOp::*;
    match op {
        NegInt | NotInt | IntToByte | IntToChar | IntToShort => (INT, INT),
        NegLong | NotLong => (LONG, LONG),
        NegFloat => (FLOAT, FLOAT),
        NegDouble => (DOUBLE, DOUBLE),
        IntToLong => (INT, LONG),
        IntToFloat => (INT, FLOAT),
        IntToDouble => (INT, DOUBLE),
        LongToInt => (LONG, INT),
        LongToFloat => (LONG, FLOAT),
        LongToDouble => (LONG, DOUBLE),
        FloatToInt => (FLOAT, INT),
        FloatToLong => (FLOAT, LONG),
        FloatToDouble => (FLOAT, DOUBLE),
        DoubleToInt => (DOUBLE, INT),
        DoubleToLong => (DOUBLE, LONG),
        DoubleToFloat => (DOUBLE, FLOAT),
    }
}

/// Whether `insn` can throw, and so flows its pre-frame into enclosing handlers.
/// Matches ART's verifier (`kThrow` in `dex_instruction_list.h`): of the arithmetic,
/// only integer division and remainder throw. Returns do not either: d8 places `return`
/// inside `synchronized` catch-all ranges after overwriting the monitor register.
pub fn can_throw(insn: &Insn) -> bool {
    use Insn::*;
    match insn {
        Nop
        | Move { .. }
        | MoveResult { .. }
        | MoveException { .. }
        | Return { .. }
        | ReturnVoid
        | Const { .. }
        | ConstWide { .. }
        | Goto { .. }
        | If { .. }
        | IfZ { .. }
        | PackedSwitch { .. }
        | SparseSwitch { .. }
        | Cmp { .. }
        | Unary { .. } => false,
        Binary { op, ty, .. } => {
            matches!(op, BinaryOp::Div | BinaryOp::Rem)
                && matches!(ty, NumType::Int | NumType::Long)
        }
        BinaryLit { op, .. } => matches!(op, LitOp::Div | LitOp::Rem),
        _ => true,
    }
}

/// `Lcom/Foo;->bar(IJ)V`.
pub fn method_name(dex: &Dex, method: u32) -> String {
    let m = dex.methods[method as usize];
    format!(
        "{}->{}{}",
        dex.type_desc(m.class),
        dex.str(m.name),
        dex.proto_desc(m.proto).unwrap_or_default()
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_integer_division_throws_among_arithmetic() {
        use Insn::*;
        let bin = |op, ty| Binary {
            op,
            ty,
            dst: 0,
            a: 0,
            b: 2,
        };
        let lit = |op| BinaryLit {
            op,
            dst: 0,
            src: 0,
            lit: 3,
        };
        for (insn, throws) in [
            (bin(BinaryOp::Sub, NumType::Long), false),
            (bin(BinaryOp::Div, NumType::Float), false),
            (bin(BinaryOp::Rem, NumType::Double), false),
            (bin(BinaryOp::Div, NumType::Int), true),
            (bin(BinaryOp::Rem, NumType::Long), true),
            (lit(LitOp::Add), false),
            (lit(LitOp::Div), true),
            (lit(LitOp::Rem), true),
            (
                Cmp {
                    op: CmpOp::Long,
                    dst: 0,
                    a: 0,
                    b: 2,
                },
                false,
            ),
            (
                Unary {
                    op: UnaryOp::NegInt,
                    dst: 0,
                    src: 0,
                },
                false,
            ),
            (ArrayLength { dst: 0, array: 1 }, true),
        ] {
            assert_eq!(can_throw(&insn), throws, "{insn:?}");
        }
    }

    #[test]
    fn ref_join() {
        use RefType::*;
        let k = Known(TypeId(3));
        assert_eq!(Null.join(k), k);
        assert_eq!(k.join(Known(TypeId(4))), Unknown);
        assert_eq!(Uninit(2).join(Uninit(2)), Uninit(2));
        assert_eq!(Uninit(2).join(Uninit(5)), Unknown);
        assert_eq!(Uninit(2).join(Null), Unknown);
        assert_eq!(UninitThis.join(k), Unknown);
        // As register types, a merged uninitialized object is no reference at all.
        let r = |t| RegType {
            cats: INT | REF,
            ref_type: Some(t),
        };
        assert_eq!(r(Uninit(2)).join(r(k)), RegType::prim(INT));
        assert_eq!(r(Null).join(r(UninitThis)), RegType::prim(INT));
        assert_eq!(r(Uninit(2)).join(r(Uninit(2))), r(Uninit(2)));
        assert_eq!(r(k).join(r(Known(TypeId(4)))), r(Unknown));
    }

    #[test]
    fn interning() {
        // Sorted like a real dex: types order by descriptor.
        let descs = ["I", "Ljava/lang/String;", "[I", "[[Ljava/lang/String;"];
        let dex = Dex {
            strings: descs.iter().map(|d| d.as_bytes().to_vec()).collect(),
            types: (0..descs.len() as u32).collect(),
            ..Dex::default()
        };
        let mut t = TypeTable::default();
        // In the dex: the dex id.
        assert_eq!(t.elem(&dex, TypeId(2)), TypeId(0));
        assert_eq!(
            t.intern(&dex, Derived::Named("Ljava/lang/String;")),
            TypeId(1)
        );
        // Missing: derived ids, stable on reuse, and the element of a derived one.
        let a = t.elem(&dex, TypeId(3));
        assert_eq!(a, TypeId(4));
        assert_eq!(t.desc(&dex, a), "[Ljava/lang/String;");
        assert_eq!(t.elem(&dex, a), TypeId(1));
        let th = t.intern(&dex, Derived::Named("Ljava/lang/Throwable;"));
        assert_eq!(th, TypeId(5));
        assert_eq!(t.intern(&dex, Derived::Named("Ljava/lang/Throwable;")), th);
        assert_eq!(t.elem(&dex, TypeId(3)), a);
        assert_eq!(t.desc(&dex, th), "Ljava/lang/Throwable;");
    }
}
