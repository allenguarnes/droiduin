//! Register type inference.
//!
//! Dex registers are untyped; JVM locals are typed. Codegen gives each dex
//! register one JVM local per *category* (int, float, long, double, ref). This
//! pass computes, before each instruction, which categories of each register
//! hold a valid current value, plus the reference type where it matters
//! (array element types, `null`).
//!
//! A value of ambiguous type (`const 0`, `const-wide`) is valid in every
//! category it could be; codegen stores it into each of them. Uses then pick a
//! category the operand must have (from method, field, array, or op types).
//!
//! Wide values live in the low register's categories; the high register is
//! invalid (cats 0) while the pair holds a wide value.

use std::collections::HashMap;

use crate::dex::*;
use crate::{Error, Result};

pub const INT: u8 = 1;
pub const FLOAT: u8 = 2;
pub const LONG: u8 = 4;
pub const DOUBLE: u8 = 8;
pub const REF: u8 = 16;
/// `LONG | DOUBLE`.
pub const WIDE: u8 = LONG | DOUBLE;

#[derive(Debug, Clone, PartialEq)]
pub enum RefType {
    /// Only `null` reaches here.
    Null,
    /// Type descriptor, e.g. `Ljava/lang/String;` or `[I`.
    Known(String),
    /// Paths disagree on the type.
    Unknown,
}

impl RefType {
    fn join(&self, o: &RefType) -> RefType {
        match (self, o) {
            (RefType::Null, x) | (x, RefType::Null) => x.clone(),
            (RefType::Known(a), RefType::Known(b)) if a == b => self.clone(),
            _ => RefType::Unknown,
        }
    }
}

/// Valid categories of one register. `ref_type` is `Some` iff `cats & REF != 0`.
#[derive(Debug, Clone, PartialEq, Default)]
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

    fn known(desc: &str) -> RegType {
        RegType::reference(RefType::Known(desc.to_owned()))
    }

    /// Keeps only the categories in `mask`.
    fn only(&self, mask: u8) -> RegType {
        let cats = self.cats & mask;
        RegType {
            cats,
            ref_type: self.ref_type.clone().filter(|_| cats & REF != 0),
        }
    }

    fn join(&self, o: &RegType) -> RegType {
        let cats = self.cats & o.cats;
        let ref_type = match (&self.ref_type, &o.ref_type) {
            (Some(a), Some(b)) if cats & REF != 0 => Some(a.join(b)),
            _ => None,
        };
        RegType { cats, ref_type }
    }
}

/// Register state before one instruction.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Frame {
    pub regs: Vec<RegType>,
    /// Pending value for a following `move-result`, set only by invokes and `filled-new-array`.
    pub result: Option<RegType>,
}

impl Frame {
    fn join(&self, o: &Frame) -> Frame {
        Frame {
            regs: self
                .regs
                .iter()
                .zip(&o.regs)
                .map(|(a, b)| a.join(b))
                .collect(),
            result: match (&self.result, &o.result) {
                (Some(a), Some(b)) => Some(a.join(b)),
                _ => None,
            },
        }
    }
}

#[derive(Debug, Clone, Default)]
pub struct MethodTypes {
    /// Pre-state per decoded instruction index; `None` = unreachable.
    pub frames: Vec<Option<Frame>>,
}

/// Category of a type descriptor; 0 for `V`.
pub fn cat_of_desc(desc: &str) -> u8 {
    match desc.as_bytes().first() {
        Some(b'Z' | b'B' | b'S' | b'C' | b'I') => INT,
        Some(b'F') => FLOAT,
        Some(b'J') => LONG,
        Some(b'D') => DOUBLE,
        Some(b'L' | b'[') => REF,
        _ => 0,
    }
}

/// The value a descriptor-typed slot (field, return, parameter) holds.
pub fn value_of_desc(desc: &str) -> RegType {
    match cat_of_desc(desc) {
        REF => RegType::known(desc),
        c => RegType::prim(c),
    }
}

/// Element value of an `aget`/`aput` of `kind` on an array of type `array`.
/// `None` when the array type is not known and the element category matters
/// (`Int` and `Wide` kinds). On a `null` array the access always throws, so
/// `Int` gives INT, `Wide` gives LONG, and `Object` gives a null reference.
pub fn array_elem(array: &RefType, kind: MemberKind) -> Option<RegType> {
    use MemberKind as K;
    match kind {
        K::Boolean | K::Byte | K::Char | K::Short => return Some(RegType::prim(INT)),
        _ => {}
    }
    match array {
        RefType::Known(d) if d.starts_with('[') => Some(value_of_desc(&d[1..])),
        RefType::Null => Some(match kind {
            K::Wide => RegType::prim(LONG),
            K::Object => RegType::reference(RefType::Null),
            _ => RegType::prim(INT),
        }),
        _ if kind == K::Object => Some(RegType::reference(RefType::Unknown)),
        _ => None,
    }
}

/// Categories a move or return of `kind` can carry.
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
/// Returns do not, matching ART's verifier: d8 places `return` inside
/// `synchronized` catch-all ranges after overwriting the monitor register.
pub fn can_throw(insn: &Insn) -> bool {
    use Insn::*;
    !matches!(
        insn,
        Nop | Move { .. }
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
    )
}

fn cats_name(c: u8) -> String {
    if c == 0 {
        return "nothing".into();
    }
    let names = ["int", "float", "long", "double", "ref"];
    (0..5)
        .filter(|i| c & (1 << i) != 0)
        .map(|i| names[i])
        .collect::<Vec<_>>()
        .join("|")
}

/// `Lcom/Foo;->bar(IJ)V`.
pub fn method_name(dex: &Dex, method: u32) -> String {
    let m = dex.methods[method as usize];
    let p = &dex.protos[m.proto as usize];
    let params: String = p.params.iter().map(|&t| dex.type_desc(t)).collect();
    format!(
        "{}->{}({params}){}",
        dex.type_desc(m.class),
        dex.str(m.name),
        dex.type_desc(p.return_type)
    )
}

type Msg<T> = std::result::Result<T, String>;

fn get(f: &Frame, r: Reg) -> Msg<&RegType> {
    f.regs
        .get(r as usize)
        .ok_or_else(|| format!("v{r} out of range"))
}

/// Checks that `r` is valid in at least one category of `mask`.
fn need(f: &Frame, r: Reg, mask: u8) -> Msg<&RegType> {
    let v = get(f, r)?;
    if v.cats & mask == 0 {
        return Err(format!(
            "v{r} must be {} but is {}",
            cats_name(mask),
            cats_name(v.cats)
        ));
    }
    Ok(v)
}

/// Writes `v` to `r`, maintaining the wide-pair invariants.
fn set(f: &mut Frame, r: Reg, v: RegType) -> Msg<()> {
    let (r, n) = (r as usize, f.regs.len());
    let wide = v.cats & WIDE != 0;
    if r >= n || (wide && r + 1 >= n) {
        return Err(format!("write of v{r} out of range"));
    }
    if r > 0 && f.regs[r - 1].cats & WIDE != 0 {
        f.regs[r - 1] = f.regs[r - 1].only(!WIDE);
    }
    if wide {
        f.regs[r + 1] = RegType::default();
    }
    f.regs[r] = v;
    Ok(())
}

struct Ctx<'a> {
    dex: &'a Dex,
    ret: String,
    /// Exception type seen by `move-exception` at each handler address.
    catch: HashMap<Addr, RefType>,
}

impl Ctx<'_> {
    /// Checks invoke arguments against `proto` and returns the pending result.
    fn invoke(&self, f: &Frame, proto: u32, recv: bool, args: &[Reg]) -> Msg<Option<RegType>> {
        let p = &self.dex.protos[proto as usize];
        let mut i = 0;
        if recv {
            need(f, *args.first().ok_or("invoke without receiver")?, REF)?;
            i = 1;
        }
        for &t in &p.params {
            let c = cat_of_desc(&self.dex.type_desc(t));
            need(f, *args.get(i).ok_or("too few invoke arguments")?, c)?;
            i += if c & WIDE != 0 { 2 } else { 1 };
        }
        if i != args.len() {
            return Err("too many invoke arguments".into());
        }
        let r = value_of_desc(&self.dex.type_desc(p.return_type));
        Ok(Some(r).filter(|r| r.cats != 0))
    }

    /// Applies `insn` to `f` (the pre-frame), turning it into the normal post-frame.
    fn step(&self, addr: Addr, insn: &Insn, f: &mut Frame) -> Msg<()> {
        use Insn::*;
        let d = self.dex;
        let desc = |t: u32| d.type_desc(t).into_owned();
        let field = |i: u32| desc(d.fields[i as usize].ty);
        let result = f.result.take();
        match insn {
            Nop | Goto { .. } | ReturnVoid => {}
            Move { kind, dst, src } => {
                let m = kind_mask(*kind);
                let v = need(f, *src, m)?.only(m);
                set(f, *dst, v)?;
            }
            MoveResult { kind, dst } => {
                let m = kind_mask(*kind);
                let v = result.filter(|v| v.cats & m != 0).ok_or_else(|| {
                    format!("move-result into v{dst} without a pending {}", cats_name(m))
                })?;
                set(f, *dst, v.only(m))?;
            }
            MoveException { dst } => {
                let t = self
                    .catch
                    .get(&addr)
                    .ok_or("move-exception outside a handler")?;
                set(f, *dst, RegType::reference(t.clone()))?;
            }
            Return { kind, src } => {
                need(f, *src, kind_mask(*kind) & cat_of_desc(&self.ret))?;
            }
            Const { dst, value } => {
                let v = if *value == 0 {
                    RegType {
                        cats: INT | FLOAT | REF,
                        ref_type: Some(RefType::Null),
                    }
                } else {
                    RegType::prim(INT | FLOAT)
                };
                set(f, *dst, v)?;
            }
            ConstWide { dst, .. } => set(f, *dst, RegType::prim(WIDE))?,
            ConstString { dst, .. } => set(f, *dst, RegType::known("Ljava/lang/String;"))?,
            ConstClass { dst, .. } => set(f, *dst, RegType::known("Ljava/lang/Class;"))?,
            ConstMethodHandle { dst, .. } => {
                set(f, *dst, RegType::known("Ljava/lang/invoke/MethodHandle;"))?
            }
            ConstMethodType { dst, .. } => {
                set(f, *dst, RegType::known("Ljava/lang/invoke/MethodType;"))?
            }
            MonitorEnter { reg } | MonitorExit { reg } | Throw { reg } => {
                need(f, *reg, REF)?;
            }
            CheckCast { reg, ty } => {
                // The value is unchanged, so other valid categories (a null const's int) stay valid.
                need(f, *reg, REF)?;
                f.regs[*reg as usize].ref_type = Some(RefType::Known(desc(*ty)));
            }
            InstanceOf { dst, src, .. } => {
                need(f, *src, REF)?;
                set(f, *dst, RegType::prim(INT))?;
            }
            ArrayLength { dst, array } => {
                need(f, *array, REF)?;
                set(f, *dst, RegType::prim(INT))?;
            }
            NewInstance { dst, ty } => set(f, *dst, RegType::known(&desc(*ty)))?,
            NewArray { dst, size, ty } => {
                need(f, *size, INT)?;
                set(f, *dst, RegType::known(&desc(*ty)))?;
            }
            FilledNewArray { ty, args } => {
                let t = desc(*ty);
                let c = cat_of_desc(t.get(1..).unwrap_or(""));
                for &a in args {
                    need(f, a, c)?;
                }
                f.result = Some(RegType::known(&t));
            }
            FillArrayData { array, .. } => {
                need(f, *array, REF)?;
            }
            PackedSwitch { reg, .. } | SparseSwitch { reg, .. } => {
                need(f, *reg, INT)?;
            }
            Cmp { op, dst, a, b } => {
                let c = match op {
                    CmpOp::Long => LONG,
                    CmpOp::LtFloat | CmpOp::GtFloat => FLOAT,
                    CmpOp::LtDouble | CmpOp::GtDouble => DOUBLE,
                };
                need(f, *a, c)?;
                need(f, *b, c)?;
                set(f, *dst, RegType::prim(INT))?;
            }
            If { a, b, .. } => {
                let common = get(f, *a)?.cats & get(f, *b)?.cats & (INT | REF);
                if common == 0 {
                    return Err(format!("v{a} and v{b} share no int or ref value"));
                }
            }
            IfZ { reg, .. } => {
                need(f, *reg, INT | REF)?;
            }
            ArrayGet {
                kind,
                dst,
                array,
                index,
            } => {
                let v = self.elem(f, *kind, *array, *index)?;
                set(f, *dst, v)?;
            }
            ArrayPut {
                kind,
                src,
                array,
                index,
            } => {
                let v = self.elem(f, *kind, *array, *index)?;
                // A null array always throws: accept either category of the kind.
                let null = f.regs[*array as usize].ref_type == Some(RefType::Null);
                let m = match kind {
                    MemberKind::Int if null => INT | FLOAT,
                    MemberKind::Wide if null => WIDE,
                    _ => v.cats,
                };
                need(f, *src, m)?;
            }
            InstanceGet {
                dst,
                object,
                field: i,
                ..
            } => {
                need(f, *object, REF)?;
                set(f, *dst, value_of_desc(&field(*i)))?;
            }
            InstancePut {
                src,
                object,
                field: i,
                ..
            } => {
                need(f, *object, REF)?;
                need(f, *src, cat_of_desc(&field(*i)))?;
            }
            StaticGet { dst, field: i, .. } => set(f, *dst, value_of_desc(&field(*i)))?,
            StaticPut { src, field: i, .. } => {
                need(f, *src, cat_of_desc(&field(*i)))?;
            }
            Invoke { kind, method, args } => {
                let proto = d.methods[*method as usize].proto;
                f.result = self.invoke(f, proto, *kind != InvokeKind::Static, args)?;
            }
            InvokePolymorphic { proto, args, .. } => {
                f.result = self.invoke(f, *proto, true, args)?;
            }
            InvokeCustom { call_site, args } => {
                let proto = match d.call_sites.get(*call_site as usize).and_then(|s| s.get(2)) {
                    Some(EncodedValue::MethodType(p)) => *p,
                    _ => return Err(format!("call site {call_site} has no method type")),
                };
                f.result = self.invoke(f, proto, false, args)?;
            }
            Unary { op, dst, src } => {
                let (s, r) = unary_cats(*op);
                need(f, *src, s)?;
                set(f, *dst, RegType::prim(r))?;
            }
            Binary { op, ty, dst, a, b } => {
                let c = num_cat(*ty);
                let shift = matches!(op, BinaryOp::Shl | BinaryOp::Shr | BinaryOp::Ushr);
                need(f, *a, c)?;
                need(f, *b, if shift && c == LONG { INT } else { c })?;
                set(f, *dst, RegType::prim(c))?;
            }
            BinaryLit { dst, src, .. } => {
                need(f, *src, INT)?;
                set(f, *dst, RegType::prim(INT))?;
            }
        }
        Ok(())
    }

    fn elem(&self, f: &Frame, kind: MemberKind, array: Reg, index: Reg) -> Msg<RegType> {
        need(f, index, INT)?;
        let t = need(f, array, REF)?
            .ref_type
            .clone()
            .unwrap_or(RefType::Unknown);
        array_elem(&t, kind).ok_or_else(|| format!("v{array} is an array of unknown type ({t:?})"))
    }
}

/// Infers the pre-state of every instruction of `method` (declared in class type `class_ty`).
/// `insns` is [`decode`] of the method's code.
pub fn infer(
    dex: &Dex,
    class_ty: u32,
    method: &Method,
    insns: &[(Addr, Insn)],
) -> Result<MethodTypes> {
    let name = || method_name(dex, method.method);
    let code = method
        .code
        .as_ref()
        .ok_or_else(|| Error(format!("types: {}: no code", name())))?;
    let fail = |addr: Addr, msg: String| Error(format!("types: {} @{addr:#06x}: {msg}", name()));
    let proto = &dex.protos[dex.methods[method.method as usize].proto as usize];
    let n = code.registers as usize;

    // Entry frame: arguments fill the last `ins` registers.
    let mut entry = Frame {
        regs: vec![RegType::default(); n],
        result: None,
    };
    let mut args: Vec<String> = proto
        .params
        .iter()
        .map(|&t| dex.type_desc(t).into_owned())
        .collect();
    if method.access & 0x8 == 0 {
        args.insert(0, dex.type_desc(class_ty).into_owned());
    }
    let mut r = n - code.ins as usize;
    for a in &args {
        let v = value_of_desc(a);
        let w = if v.cats & WIDE != 0 { 2 } else { 1 };
        if r + w > n {
            return Err(fail(0, "arguments exceed ins".into()));
        }
        entry.regs[r] = v;
        r += w;
    }
    if r != n {
        return Err(fail(0, "ins does not match the arguments".into()));
    }

    let mut catch: HashMap<Addr, RefType> = HashMap::new();
    for t in &code.tries {
        let handlers = t
            .catches
            .iter()
            .map(|&(ty, h)| (h, dex.type_desc(ty).into_owned()));
        let all = t.catch_all.map(|h| (h, "Ljava/lang/Throwable;".to_owned()));
        for (h, d) in handlers.chain(all) {
            let k = RefType::Known(d);
            let v = catch.get(&h).map_or(k.clone(), |o| o.join(&k));
            catch.insert(h, v);
        }
    }
    let ctx = Ctx {
        dex,
        ret: dex.type_desc(proto.return_type).into_owned(),
        catch,
    };

    let index = |addr: Addr, a: Addr| {
        insns
            .binary_search_by_key(&a, |(x, _)| *x)
            .map_err(|_| fail(addr, format!("target {a:#06x} is not an instruction")))
    };
    let mut w = Work {
        frames: vec![None; insns.len()],
        queued: vec![false; insns.len()],
        list: Vec::new(),
    };
    if insns.is_empty() {
        return Err(fail(0, "empty code".into()));
    }
    w.flow(0, &entry);

    while let Some(i) = w.list.pop() {
        w.queued[i] = false;
        let (addr, insn) = &insns[i];
        let pre = w.frames[i].clone().expect("queued frame");

        if can_throw(insn) {
            let exc = Frame {
                regs: pre.regs.clone(),
                result: None,
            };
            for t in code
                .tries
                .iter()
                .filter(|t| (t.start..t.end).contains(addr))
            {
                let hs = t.catches.iter().map(|c| c.1).chain(t.catch_all);
                for h in hs {
                    let h = index(*addr, h)?;
                    w.flow(h, &exc);
                }
            }
        }

        let mut post = pre;
        ctx.step(*addr, insn, &mut post)
            .map_err(|m| fail(*addr, m))?;

        let mut succ: Vec<Addr> = Vec::new();
        let falls = match insn {
            Insn::Goto { target } => {
                succ.push(*target);
                false
            }
            Insn::Return { .. } | Insn::ReturnVoid | Insn::Throw { .. } => false,
            Insn::If { target, .. } | Insn::IfZ { target, .. } => {
                succ.push(*target);
                true
            }
            Insn::PackedSwitch { targets, .. } => {
                succ.extend(targets);
                true
            }
            Insn::SparseSwitch { cases, .. } => {
                succ.extend(cases.iter().map(|c| c.1));
                true
            }
            _ => true,
        };
        for a in succ {
            let s = index(*addr, a)?;
            w.flow(s, &post);
        }
        if falls {
            if i + 1 >= insns.len() {
                return Err(fail(*addr, "falls off the end of the code".into()));
            }
            w.flow(i + 1, &post);
        }
    }
    Ok(MethodTypes { frames: w.frames })
}

struct Work {
    frames: Vec<Option<Frame>>,
    queued: Vec<bool>,
    list: Vec<usize>,
}

impl Work {
    /// Merges `f` into the pre-frame of `to`, queueing it if that changed anything.
    fn flow(&mut self, to: usize, f: &Frame) {
        let new = match &self.frames[to] {
            None => f.clone(),
            Some(old) => {
                let j = old.join(f);
                if j == *old {
                    return;
                }
                j
            }
        };
        self.frames[to] = Some(new);
        if !self.queued[to] {
            self.queued[to] = true;
            self.list.push(to);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ty(dex: &mut Dex, desc: &str) -> u32 {
        dex.strings.push(desc.as_bytes().to_vec());
        dex.types.push(dex.strings.len() as u32 - 1);
        dex.types.len() as u32 - 1
    }

    /// A static method `LT;->m(params)ret` with `registers` registers, plus its class type.
    fn setup(params: &[&str], ret: &str, registers: u16, tries: Vec<Try>) -> (Dex, u32, Method) {
        let mut dex = Dex::default();
        let class = ty(&mut dex, "LT;");
        let return_type = ty(&mut dex, ret);
        let params: Vec<u32> = params.iter().map(|p| ty(&mut dex, p)).collect();
        let ins = params
            .iter()
            .map(|&p| {
                if cat_of_desc(&dex.type_desc(p)) & WIDE != 0 {
                    2
                } else {
                    1
                }
            })
            .sum();
        dex.strings.push(b"m".to_vec());
        let name = dex.strings.len() as u32 - 1;
        dex.protos.push(Proto {
            shorty: name,
            return_type,
            params,
        });
        dex.methods.push(MethodRef {
            class,
            proto: 0,
            name,
        });
        let code = Code {
            registers,
            ins,
            tries,
            ..Code::default()
        };
        let m = Method {
            method: 0,
            access: 0x8,
            code: Some(code),
            ..Method::default()
        };
        (dex, class, m)
    }

    /// Infers `insns`, giving instruction `i` address `i`.
    fn run(s: &(Dex, u32, Method), insns: Vec<Insn>) -> Result<MethodTypes> {
        let insns: Vec<_> = insns
            .into_iter()
            .enumerate()
            .map(|(i, x)| (i as Addr, x))
            .collect();
        infer(&s.0, s.1, &s.2, &insns)
    }

    fn reg(t: &MethodTypes, i: usize, r: usize) -> RegType {
        t.frames[i].as_ref().unwrap().regs[r].clone()
    }

    use Insn::*;

    #[test]
    fn const_zero_is_int_and_null() {
        let mut s = setup(&[], "V", 3, vec![]);
        let obj = ty(&mut s.0, "Ljava/lang/Object;");
        let prog = |value| {
            vec![
                Const { dst: 0, value },
                InstanceOf {
                    dst: 1,
                    src: 0,
                    ty: obj,
                },
                BinaryLit {
                    op: LitOp::Add,
                    dst: 2,
                    src: 0,
                    lit: 1,
                },
                ReturnVoid,
            ]
        };
        let t = run(&s, prog(0)).unwrap();
        assert_eq!(
            reg(&t, 1, 0),
            RegType {
                cats: INT | FLOAT | REF,
                ref_type: Some(RefType::Null)
            }
        );
        assert_eq!(reg(&t, 3, 2), RegType::prim(INT));
        let e = run(&s, prog(1)).unwrap_err();
        assert!(e.0.contains("LT;->m()V @0x0001: v0 must be ref"), "{e}");
    }

    #[test]
    fn float_and_int_bits() {
        let s = setup(&[], "F", 3, vec![]);
        let prog = |ret| {
            vec![
                Const {
                    dst: 0,
                    value: 0x3f80_0000,
                },
                Binary {
                    op: BinaryOp::Add,
                    ty: NumType::Float,
                    dst: 1,
                    a: 0,
                    b: 0,
                },
                Binary {
                    op: BinaryOp::Add,
                    ty: NumType::Int,
                    dst: 2,
                    a: 0,
                    b: 0,
                },
                Return {
                    kind: ValueKind::Single,
                    src: ret,
                },
            ]
        };
        let t = run(&s, prog(1)).unwrap();
        assert_eq!(reg(&t, 3, 0), RegType::prim(INT | FLOAT));
        assert_eq!(reg(&t, 3, 1), RegType::prim(FLOAT));
        assert_eq!(reg(&t, 3, 2), RegType::prim(INT));
        assert!(run(&s, prog(2)).is_err());
    }

    #[test]
    fn wide_pair_overwrite() {
        let s = setup(&[], "J", 4, vec![]);
        let ret = Return {
            kind: ValueKind::Wide,
            src: 0,
        };
        // Writing the high half kills the pair.
        let e = run(
            &s,
            vec![
                ConstWide { dst: 0, value: 1 },
                Const { dst: 1, value: 5 },
                ret.clone(),
            ],
        );
        assert!(e.unwrap_err().0.contains("v0 must be long but is nothing"));
        // A wide write over v1 leaves v0 alone and invalidates v2.
        let t = run(
            &s,
            vec![
                Const { dst: 2, value: 1 },
                Const { dst: 0, value: 1 },
                ConstWide { dst: 1, value: 1 },
                Return {
                    kind: ValueKind::Wide,
                    src: 1,
                },
            ],
        )
        .unwrap();
        assert_eq!(reg(&t, 3, 0), RegType::prim(INT | FLOAT));
        assert_eq!(reg(&t, 3, 1), RegType::prim(WIDE));
        assert_eq!(reg(&t, 3, 2), RegType::default());
        // A wide write at v0 kills a pair at v1.
        let t = run(
            &s,
            vec![
                ConstWide { dst: 1, value: 1 },
                ConstWide { dst: 0, value: 2 },
                ret,
            ],
        )
        .unwrap();
        assert_eq!(reg(&t, 2, 1), RegType::default());
    }

    #[test]
    fn join_drops_category() {
        let s = setup(&["I"], "V", 2, vec![]);
        let prog = |last| {
            vec![
                IfZ {
                    op: IfOp::Eq,
                    reg: 1,
                    target: 3,
                },
                Const { dst: 0, value: 1 },
                Goto { target: 4 },
                Const { dst: 0, value: 0 },
                last,
                ReturnVoid,
            ]
        };
        let t = run(&s, prog(Nop)).unwrap();
        assert_eq!(reg(&t, 4, 0), RegType::prim(INT | FLOAT));
        assert!(run(&s, prog(MonitorEnter { reg: 0 })).is_err());
    }

    #[test]
    fn loop_reaches_fixed_point() {
        let mut s = setup(&["I"], "I", 3, vec![]);
        let obj = ty(&mut s.0, "Ljava/lang/Object;");
        let t = run(
            &s,
            vec![
                Const { dst: 0, value: 0 },
                Const { dst: 1, value: 0 },
                BinaryLit {
                    op: LitOp::Add,
                    dst: 0,
                    src: 0,
                    lit: 1,
                },
                NewInstance { dst: 1, ty: obj },
                If {
                    op: IfOp::Lt,
                    a: 0,
                    b: 2,
                    target: 2,
                },
                Return {
                    kind: ValueKind::Single,
                    src: 0,
                },
            ],
        )
        .unwrap();
        // The back edge narrows const 0 to int, and null joins with the new object.
        assert_eq!(reg(&t, 2, 0), RegType::prim(INT));
        assert_eq!(reg(&t, 2, 1), RegType::known("Ljava/lang/Object;"));
    }

    #[test]
    fn handler_sees_pre_frame() {
        let mut s = setup(&[], "I", 2, vec![]);
        let ioe = ty(&mut s.0, "Ljava/io/IOException;");
        let obj = ty(&mut s.0, "Ljava/lang/Object;");
        let code = s.2.code.as_mut().unwrap();
        code.tries = vec![Try {
            start: 0,
            end: 2,
            catches: vec![(ioe, 3)],
            catch_all: None,
        }];
        let t = run(
            &s,
            vec![
                Const { dst: 0, value: 7 },
                NewInstance { dst: 0, ty: obj },
                Throw { reg: 0 },
                MoveException { dst: 1 },
                Return {
                    kind: ValueKind::Single,
                    src: 0,
                },
            ],
        )
        .unwrap();
        // new-instance threw before writing v0, so the handler still sees the int.
        assert_eq!(reg(&t, 3, 0), RegType::prim(INT | FLOAT));
        assert_eq!(reg(&t, 4, 1), RegType::known("Ljava/io/IOException;"));
    }

    #[test]
    fn aget_by_array_type() {
        let s = setup(&["[I", "[F"], "V", 5, vec![]);
        let t = run(
            &s,
            vec![
                Const { dst: 1, value: 0 },
                ArrayGet {
                    kind: MemberKind::Int,
                    dst: 0,
                    array: 3,
                    index: 1,
                },
                ArrayGet {
                    kind: MemberKind::Int,
                    dst: 2,
                    array: 4,
                    index: 1,
                },
                ReturnVoid,
            ],
        )
        .unwrap();
        assert_eq!(reg(&t, 3, 0), RegType::prim(INT));
        assert_eq!(reg(&t, 3, 2), RegType::prim(FLOAT));

        // [I joined with [F: element category unknown.
        let s = setup(&["I", "[I", "[F"], "V", 4, vec![]);
        let e = run(
            &s,
            vec![
                IfZ {
                    op: IfOp::Eq,
                    reg: 1,
                    target: 3,
                },
                Move {
                    kind: ValueKind::Object,
                    dst: 0,
                    src: 2,
                },
                Goto { target: 4 },
                Move {
                    kind: ValueKind::Object,
                    dst: 0,
                    src: 3,
                },
                ArrayGet {
                    kind: MemberKind::Int,
                    dst: 1,
                    array: 0,
                    index: 1,
                },
                ReturnVoid,
            ],
        )
        .unwrap_err();
        assert!(e.0.contains("unknown type"), "{e}");
    }
}
