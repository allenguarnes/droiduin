//! The transfer function and worklist of register type inference.
//!
//! Frames live in one flat `RegType` buffer, so visiting an instruction copies
//! and joins plain data and allocates nothing.

use super::*;
use crate::{Error, Result};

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

/// Why an instruction does not type-check.
struct Fault {
    msg: String,
    /// An operand holds a value, but of a category the instruction cannot take: ART's
    /// verifier rejects the class (a hard failure). The instruction throws `VerifyError`
    /// instead, so the rest of the class still runs (see [`MethodTypes::rejected`]).
    operand: bool,
}

impl From<String> for Fault {
    fn from(msg: String) -> Self {
        Fault {
            msg,
            operand: false,
        }
    }
}

impl From<&str> for Fault {
    fn from(msg: &str) -> Self {
        msg.to_string().into()
    }
}

type Msg<T> = std::result::Result<T, Fault>;

fn get(f: &[RegType], r: Reg) -> Msg<RegType> {
    f.get(r as usize)
        .copied()
        .ok_or_else(|| format!("v{r} out of range").into())
}

/// Checks that `r` is valid in at least one category of `mask`.
fn need(f: &[RegType], r: Reg, mask: u8) -> Msg<RegType> {
    let v = get(f, r)?;
    if v.cats & mask == 0 {
        return Err(Fault {
            msg: format!(
                "v{r} must be {} but is {}",
                cats_name(mask),
                cats_name(v.cats)
            ),
            // No valid value (a conflict or a dead wide half) stays an error: in valid code it
            // can only come from the inference itself.
            operand: v.cats != 0,
        });
    }
    Ok(v)
}

/// Writes `v` to `r`, maintaining the wide-pair invariants.
fn set(f: &mut [RegType], r: Reg, v: RegType) -> Msg<()> {
    let (r, n) = (r as usize, f.len());
    let wide = v.cats & WIDE != 0;
    if r >= n || (wide && r + 1 >= n) {
        return Err(format!("write of v{r} out of range").into());
    }
    if r > 0 && f[r - 1].cats & WIDE != 0 {
        f[r - 1] = f[r - 1].only(!WIDE);
    }
    if wide {
        f[r + 1] = RegType::default();
    }
    f[r] = v;
    Ok(())
}

struct Ctx<'a> {
    dex: &'a Dex,
    insns: &'a [(Addr, Insn)],
    class: TypeId,
    /// Category of the return type.
    ret: u8,
    /// Exception type seen by `move-exception`, by handler instruction index.
    catch: Vec<(usize, RefType)>,
    table: TypeTable,
}

impl Ctx<'_> {
    fn named(&mut self, desc: &'static str) -> RegType {
        RegType::reference(RefType::Known(
            self.table.intern(self.dex, Derived::Named(desc)),
        ))
    }

    /// Checks invoke arguments against `proto` and returns the pending result.
    fn invoke(&self, f: &[RegType], proto: u32, recv: bool, args: &[Reg]) -> Msg<RegType> {
        let p = &self.dex.protos[proto as usize];
        let mut i = 0;
        if recv {
            need(f, *args.first().ok_or("invoke without receiver")?, REF)?;
            i = 1;
        }
        for &t in &p.params {
            let c = type_cat(self.dex, t);
            need(f, *args.get(i).ok_or("too few invoke arguments")?, c)?;
            i += if c & WIDE != 0 { 2 } else { 1 };
        }
        if i != args.len() {
            return Err("too many invoke arguments".into());
        }
        Ok(value_of_type(self.dex, p.return_type))
    }

    /// Applies instruction `i` at `addr` to `f` (the pre-frame registers), turning
    /// it into the normal post-frame. `result` is the pending result before it;
    /// returns the pending result after it.
    fn step(
        &mut self,
        i: usize,
        addr: Addr,
        insn: &Insn,
        f: &mut [RegType],
        result: RegType,
    ) -> Msg<RegType> {
        use Insn::*;
        let d = self.dex;
        let field = |i: u32| d.fields[i as usize].ty;
        match insn {
            Nop | Goto { .. } | ReturnVoid => {}
            Move { kind, dst, src } => {
                let v = need(f, *src, kind_mask(*kind))?;
                set(f, *dst, v.only(move_cats(*kind, v)))?;
            }
            MoveResult { kind, dst } => {
                let m = kind_mask(*kind);
                if result.cats & m == 0 {
                    return Err(format!(
                        "move-result into v{dst} without a pending {}",
                        cats_name(m)
                    )
                    .into());
                }
                set(f, *dst, result.only(m))?;
            }
            MoveException { dst } => {
                let t = self
                    .catch
                    .iter()
                    .find(|c| c.0 == i)
                    .ok_or("move-exception outside a handler")?
                    .1;
                set(f, *dst, RegType::reference(t))?;
            }
            Return { kind, src } => {
                need(f, *src, kind_mask(*kind) & self.ret)?;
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
            ConstString { dst, .. } => {
                let v = self.named("Ljava/lang/String;");
                set(f, *dst, v)?
            }
            ConstClass { dst, .. } => {
                let v = self.named("Ljava/lang/Class;");
                set(f, *dst, v)?
            }
            ConstMethodHandle { dst, .. } => {
                let v = self.named("Ljava/lang/invoke/MethodHandle;");
                set(f, *dst, v)?
            }
            ConstMethodType { dst, .. } => {
                let v = self.named("Ljava/lang/invoke/MethodType;");
                set(f, *dst, v)?
            }
            MonitorEnter { reg } | MonitorExit { reg } | Throw { reg } => {
                need(f, *reg, REF)?;
            }
            CheckCast { reg, ty } => {
                // The value is unchanged, so other valid categories (a null const's int) stay valid.
                need(f, *reg, REF)?;
                f[*reg as usize].ref_type = Some(RefType::Known(TypeId(*ty)));
            }
            InstanceOf { dst, src, .. } => {
                need(f, *src, REF)?;
                set(f, *dst, RegType::prim(INT))?;
            }
            ArrayLength { dst, array } => {
                need(f, *array, REF)?;
                set(f, *dst, RegType::prim(INT))?;
            }
            NewInstance { dst, .. } => set(f, *dst, RegType::reference(RefType::Uninit(addr)))?,
            NewArray { dst, size, ty } => {
                need(f, *size, INT)?;
                set(f, *dst, value_of_type(d, *ty))?;
            }
            FilledNewArray { ty, args } => {
                let b = &d.strings[d.types[*ty as usize] as usize];
                let c = cat_of_bytes(b.get(1..).unwrap_or(&[]));
                for &a in args {
                    need(f, a, c)?;
                }
                return Ok(value_of_type(d, *ty));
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
                    return Err(format!("v{a} and v{b} share no int or ref value").into());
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
                // On a null array, any category of the kind.
                let v = self.elem(f, *kind, *array, *index)?;
                need(f, *src, v.cats)?;
            }
            InstanceGet {
                dst,
                object,
                field: i,
                ..
            } => {
                need(f, *object, REF)?;
                set(f, *dst, value_of_type(d, field(*i)))?;
            }
            InstancePut {
                src,
                object,
                field: i,
                ..
            } => {
                need(f, *object, REF)?;
                need(f, *src, type_cat(d, field(*i)))?;
            }
            StaticGet { dst, field: i, .. } => set(f, *dst, value_of_type(d, field(*i)))?,
            StaticPut { src, field: i, .. } => {
                need(f, *src, type_cat(d, field(*i)))?;
            }
            Invoke { kind, method, args } => {
                let m = d.methods[*method as usize];
                let r = self.invoke(f, m.proto, *kind != InvokeKind::Static, args)?;
                if *kind == InvokeKind::Direct && d.strings[m.name as usize] == b"<init>" {
                    // Initializes every copy of the receiver.
                    let from = f[args[0] as usize].ref_type;
                    let to = match from {
                        Some(RefType::Uninit(a)) => RefType::Known(TypeId(
                            new_instance_class(self.insns, a).unwrap_or(m.class),
                        )),
                        Some(RefType::UninitThis) => RefType::Known(self.class),
                        _ => return Ok(r),
                    };
                    for v in f.iter_mut().filter(|v| v.ref_type == from) {
                        v.ref_type = Some(to);
                    }
                }
                return Ok(r);
            }
            InvokePolymorphic { proto, args, .. } => {
                return self.invoke(f, *proto, true, args);
            }
            InvokeCustom { call_site, args } => {
                let proto = match d.call_sites.get(*call_site as usize).and_then(|s| s.get(2)) {
                    Some(EncodedValue::MethodType(p)) => *p,
                    _ => return Err(format!("call site {call_site} has no method type").into()),
                };
                return self.invoke(f, proto, false, args);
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
        Ok(RegType::default())
    }

    /// Element value of an array access.
    fn elem(&mut self, f: &[RegType], kind: MemberKind, array: Reg, index: Reg) -> Msg<RegType> {
        need(f, index, INT)?;
        let t = need(f, array, REF)?.ref_type.unwrap_or(RefType::Unknown);
        let c = self
            .table
            .elem_cat(self.dex, t, kind)
            .ok_or_else(|| Fault::from(format!("v{array} is an array of unknown type ({t:?})")))?;
        if c != REF {
            return Ok(RegType::prim(c));
        }
        Ok(RegType::reference(match t {
            RefType::Known(a) if self.table.is_array(self.dex, a) => {
                RefType::Known(self.table.elem(self.dex, a))
            }
            RefType::Null => RefType::Null,
            _ => RefType::Unknown,
        }))
    }
}

/// Infers the pre-state of every instruction of `method` (declared in class type `class_ty`).
/// `insns` is [`decode`] of the method's code.
/// Frames hold only live categories ([`super::live`]).
pub fn infer(
    dex: &Dex,
    class_ty: u32,
    method: &Method,
    insns: &[(Addr, Insn)],
) -> Result<MethodTypes> {
    infer_valid(dex, class_ty, method, insns, true)
}

/// [`infer`]; with `prune` false, frames keep every valid category, dead or not.
fn infer_valid(
    dex: &Dex,
    class_ty: u32,
    method: &Method,
    insns: &[(Addr, Insn)],
    prune: bool,
) -> Result<MethodTypes> {
    let name = || method_name(dex, method.method);
    let code = method
        .code
        .as_ref()
        .ok_or_else(|| Error(format!("types: {}: no code", name())))?;
    let fail = |addr: Addr, msg: String| Error(format!("types: {} @{addr:#06x}: {msg}", name()));
    if insns.is_empty() {
        return Err(fail(0, "empty code".into()));
    }
    let mref = dex.methods[method.method as usize];
    let proto = &dex.protos[mref.proto as usize];
    let regs = code.registers as usize;
    let is_static = method.access & access::STATIC != 0;
    let ctor = !is_static && dex.strings[mref.name as usize] == b"<init>";
    // Constructors get one more register past the dex ones: the ghost of the JVM's slot 0,
    // which holds `this` until its `<init>` call however the dex reuses the receiver
    // register (see `MethodTypes::ghost`).
    let n = regs + ctor as usize;
    let index = |addr: Addr, a: Addr| {
        insns
            .binary_search_by_key(&a, |(x, _)| *x)
            .map_err(|_| fail(addr, format!("target {a:#06x} is not an instruction")))
    };

    // Entry frame: arguments fill the last `ins` registers; the extra slot is the pending result.
    let mut cur = vec![RegType::default(); n + 1];
    let mut r = regs
        .checked_sub(code.ins as usize)
        .ok_or_else(|| fail(0, "ins exceeds registers".into()))?;
    let recv = (!is_static).then(|| {
        RegType::reference(if ctor {
            RefType::UninitThis
        } else {
            RefType::Known(TypeId(class_ty))
        })
    });
    let params = proto.params.iter().map(|&t| value_of_type(dex, t));
    for v in recv.into_iter().chain(params) {
        let w = if v.cats & WIDE != 0 { 2 } else { 1 };
        if r + w > regs {
            return Err(fail(0, "arguments exceed ins".into()));
        }
        cur[r] = v;
        r += w;
    }
    if r != regs {
        return Err(fail(0, "ins does not match the arguments".into()));
    }
    if ctor {
        cur[regs] = RegType::reference(RefType::UninitThis);
    }

    let mut ctx = Ctx {
        dex,
        insns,
        class: TypeId(class_ty),
        ret: type_cat(dex, proto.return_type),
        catch: Vec::new(),
        table: TypeTable::default(),
    };
    // Handler instruction indices per try, flattened: try `k` owns `handlers[spans[k]..spans[k + 1]]`.
    let mut handlers: Vec<usize> = Vec::new();
    let mut spans = Vec::with_capacity(code.tries.len() + 1);
    spans.push(0);
    for t in &code.tries {
        for (ty, h) in t
            .catches
            .iter()
            .map(|&(ty, h)| (Some(ty), h))
            .chain(t.catch_all.map(|h| (None, h)))
        {
            let hi = index(t.start, h)?;
            handlers.push(hi);
            let k = RefType::Known(match ty {
                Some(ty) => TypeId(ty),
                None => ctx
                    .table
                    .intern(dex, Derived::Named("Ljava/lang/Throwable;")),
            });
            match ctx.catch.iter_mut().find(|c| c.0 == hi) {
                Some(c) => c.1 = c.1.join(k),
                None => ctx.catch.push((hi, k)),
            }
        }
        spans.push(handlers.len());
    }

    let mut w = Work {
        width: n + 1,
        slots: vec![RegType::default(); insns.len() * (n + 1)],
        reached: vec![false; insns.len()],
        queued: vec![false; insns.len()],
        list: Vec::new(),
    };
    w.flow(0, &cur);

    // Instructions whose latest visit failed, with the message. A visit before the fixpoint
    // can see a state no path ends in (`null` not yet joined with an array type), so an
    // error counts only if it still stands when the worklist is empty; a failed visit flows
    // nothing on.
    let mut failed: Vec<(usize, Fault)> = Vec::new();
    while let Some(i) = w.list.pop() {
        w.queued[i] = false;
        let (addr, insn) = &insns[i];
        cur.copy_from_slice(&w.slots[i * (n + 1)..][..n + 1]);
        let result = std::mem::take(&mut cur[n]);

        let to_handlers = |w: &mut Work, cur: &[RegType]| {
            for (k, t) in code.tries.iter().enumerate() {
                if (t.start..t.end).contains(addr) {
                    for &h in &handlers[spans[k]..spans[k + 1]] {
                        w.flow(h, cur);
                    }
                }
            }
        };
        if can_throw(insn) {
            to_handlers(&mut w, &cur);
        }
        // The JVM checks a handler of `invokespecial <init>` on a new instance against the
        // frame after the call, with the object initialized (JVMS §4.10.1.9); dex against
        // the one before. Flowing both leaves the object unusable in the handler.
        let inits = match insn {
            Insn::Invoke {
                kind: InvokeKind::Direct,
                method,
                args,
            } if dex.strings[dex.methods[*method as usize].name as usize] == b"<init>" => args
                .first()
                .and_then(|&r| cur[..regs].get(r as usize)?.ref_type),
            _ => None,
        };

        match ctx.step(i, *addr, insn, &mut cur[..regs], result) {
            Ok(v) => {
                cur[n] = v;
                if !failed.is_empty() {
                    failed.retain(|f| f.0 != i);
                }
            }
            Err(m) => {
                match failed.iter_mut().find(|f| f.0 == i) {
                    Some(f) => f.1 = m,
                    None => failed.push((i, m)),
                }
                continue;
            }
        }
        match inits {
            Some(RefType::Uninit(_)) => to_handlers(&mut w, &cur),
            Some(RefType::UninitThis) if ctor => {
                cur[regs] = RegType::reference(RefType::Known(TypeId(class_ty)));
            }
            _ => {}
        }

        let (targets, cases, falls): (&[Addr], &[(i32, Addr)], bool) = match insn {
            Insn::Goto { target } => (std::slice::from_ref(target), &[], false),
            Insn::Return { .. } | Insn::ReturnVoid | Insn::Throw { .. } => (&[], &[], false),
            Insn::If { target, .. } | Insn::IfZ { target, .. } => {
                (std::slice::from_ref(target), &[], true)
            }
            Insn::PackedSwitch { targets, .. } => (targets, &[], true),
            Insn::SparseSwitch { cases, .. } => (&[], cases, true),
            _ => (&[], &[], true),
        };
        for &a in targets.iter().chain(cases.iter().map(|c| &c.1)) {
            let s = index(*addr, a)?;
            w.flow(s, &cur);
        }
        if falls {
            if i + 1 >= insns.len() {
                return Err(fail(*addr, "falls off the end of the code".into()));
            }
            w.flow(i + 1, &cur);
        }
    }
    failed.sort_unstable_by_key(|f| f.0);
    if let Some(k) = failed.iter().position(|f| !f.1.operand) {
        let (i, f) = failed.swap_remove(k);
        return Err(fail(insns[i].0, f.msg));
    }
    if prune {
        let rejected_at: Vec<usize> = failed.iter().map(|f| f.0).collect();
        let method_live = live::Method {
            dex,
            table: &ctx.table,
            insns,
            tries: &code.tries,
            handlers: &handlers,
            spans: &spans,
            regs,
            ret: ctx.ret,
        };
        live::prune(
            &method_live,
            &rejected_at,
            &mut w.slots,
            w.width,
            &w.reached,
        );
    }
    let rejected = failed
        .into_iter()
        .map(|(i, f)| (i, format!("{} @{:#06x}: {}", name(), insns[i].0, f.msg)))
        .collect();
    Ok(MethodTypes {
        regs: n,
        ghost: ctor.then_some(regs as Reg),
        slots: w.slots,
        reached: w.reached,
        rejected,
        table: ctx.table,
    })
}

struct Work {
    /// Slots per frame.
    width: usize,
    slots: Vec<RegType>,
    reached: Vec<bool>,
    queued: Vec<bool>,
    list: Vec<usize>,
}

impl Work {
    /// Merges `f` into the pre-frame of `to`, queueing it if that changed anything.
    fn flow(&mut self, to: usize, f: &[RegType]) {
        let dst = &mut self.slots[to * self.width..][..self.width];
        if !self.reached[to] {
            self.reached[to] = true;
            dst.copy_from_slice(f);
        } else {
            let mut changed = false;
            for (d, &s) in dst.iter_mut().zip(f) {
                let j = d.join(s);
                changed |= j != *d;
                *d = j;
            }
            if !changed {
                return;
            }
        }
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
    fn setup(params: &[&str], ret: &str, registers: u16) -> (Dex, u32, Method) {
        let mut dex = Dex::default();
        let class = ty(&mut dex, "LT;");
        let return_type = ty(&mut dex, ret);
        let params: Vec<u32> = params.iter().map(|p| ty(&mut dex, p)).collect();
        let ins = params
            .iter()
            .map(|&p| if type_cat(&dex, p) & WIDE != 0 { 2 } else { 1 })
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
            ..Code::default()
        };
        let m = Method {
            method: 0,
            access: access::STATIC,
            code: Some(code),
            ..Method::default()
        };
        (dex, class, m)
    }

    /// Adds `class-><init>()V` and returns its method index.
    fn init(dex: &mut Dex, class: u32) -> u32 {
        let v = ty(dex, "V");
        dex.strings.push(b"<init>".to_vec());
        let name = dex.strings.len() as u32 - 1;
        dex.protos.push(Proto {
            shorty: name,
            return_type: v,
            params: vec![],
        });
        dex.methods.push(MethodRef {
            class,
            proto: dex.protos.len() as u32 - 1,
            name,
        });
        dex.methods.len() as u32 - 1
    }

    /// Infers `insns`, giving instruction `i` address `i`.
    fn run(s: &(Dex, u32, Method), insns: Vec<Insn>) -> Result<MethodTypes> {
        infer_valid(&s.0, s.1, &s.2, &addressed(insns), false)
    }

    /// [`run`] with frames narrowed to live categories, as [`infer`] returns them.
    fn run_live(s: &(Dex, u32, Method), insns: Vec<Insn>) -> Result<MethodTypes> {
        infer(&s.0, s.1, &s.2, &addressed(insns))
    }

    fn addressed(insns: Vec<Insn>) -> Vec<(Addr, Insn)> {
        insns
            .into_iter()
            .enumerate()
            .map(|(i, x)| (i as Addr, x))
            .collect()
    }

    fn reg(t: &MethodTypes, i: usize, r: usize) -> RegType {
        t.frame(i).unwrap()[r]
    }

    fn known(t: u32) -> RegType {
        RegType::reference(RefType::Known(TypeId(t)))
    }

    use Insn::*;

    #[test]
    fn const_zero_is_int_and_null() {
        let mut s = setup(&[], "V", 3);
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
        // A non-zero constant is no reference: ART rejects the instance-of.
        let t = run(&s, prog(1)).unwrap();
        assert_eq!(
            t.rejected(),
            [(
                1,
                "LT;->m()V @0x0001: v0 must be ref but is int|float".to_string()
            )]
        );
        assert_eq!(t.frame(2), None);
    }

    #[test]
    fn moves_keep_zero_constants() {
        // ART copies a zero constant's type through any move: `move` then a null use,
        // `move-object` then an int use.
        let mut s = setup(&[], "I", 3);
        let obj = ty(&mut s.0, "Ljava/lang/Object;");
        let t = run(
            &s,
            vec![
                Const { dst: 0, value: 0 },
                Move {
                    kind: ValueKind::Single,
                    dst: 1,
                    src: 0,
                },
                Move {
                    kind: ValueKind::Object,
                    dst: 2,
                    src: 0,
                },
                InstanceOf {
                    dst: 0,
                    src: 1,
                    ty: obj,
                },
                Return {
                    kind: ValueKind::Single,
                    src: 2,
                },
            ],
        )
        .unwrap();
        assert!(t.rejected().is_empty(), "{:?}", t.rejected());
        assert_eq!(reg(&t, 3, 1), reg(&t, 1, 0));
        assert_eq!(reg(&t, 3, 2), reg(&t, 1, 0));
    }

    #[test]
    fn float_and_int_bits() {
        let s = setup(&[], "F", 3);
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
        assert_eq!(run(&s, prog(2)).unwrap().rejected()[0].0, 3);
    }

    #[test]
    fn wide_pair_overwrite() {
        let s = setup(&[], "J", 4);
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
        let s = setup(&["I"], "V", 2);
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
        let t = run(&s, prog(MonitorEnter { reg: 0 })).unwrap();
        assert_eq!(
            t.rejection(4),
            Some("LT;->m(I)V @0x0004: v0 must be ref but is int|float")
        );
    }

    #[test]
    fn loop_reaches_fixed_point() {
        let mut s = setup(&["I"], "I", 3);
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
                CheckCast { reg: 1, ty: obj },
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
        // The back edge narrows const 0 to int, and null joins with the cast object.
        assert_eq!(reg(&t, 2, 0), RegType::prim(INT));
        assert_eq!(reg(&t, 2, 1).ref_type, Some(RefType::Known(TypeId(obj))));
        assert!(t.frame(5).is_some() && t.frame(6).is_none());
    }

    #[test]
    fn handler_sees_pre_frame() {
        let mut s = setup(&[], "I", 2);
        let ioe = ty(&mut s.0, "Ljava/io/IOException;");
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
                ConstString { dst: 0, string: 0 },
                Throw { reg: 0 },
                MoveException { dst: 1 },
                Return {
                    kind: ValueKind::Single,
                    src: 0,
                },
            ],
        )
        .unwrap();
        // const-string threw before writing v0, so the handler still sees the int.
        assert_eq!(reg(&t, 3, 0), RegType::prim(INT | FLOAT));
        assert_eq!(reg(&t, 4, 1), known(ioe));
        let Some(RefType::Known(str_ty)) = reg(&t, 2, 0).ref_type else {
            panic!()
        };
        assert_eq!(t.desc(&s.0, str_ty), "Ljava/lang/String;");
    }

    #[test]
    fn live_categories_only() {
        let s = setup(&[], "I", 2);
        let t = run_live(
            &s,
            vec![
                Const { dst: 0, value: 5 },
                Const { dst: 1, value: 9 },
                BinaryLit {
                    op: LitOp::Add,
                    dst: 1,
                    src: 0,
                    lit: 1,
                },
                Return {
                    kind: ValueKind::Single,
                    src: 1,
                },
            ],
        )
        .unwrap();
        // v0 is read as an int only: its float copy is dead.
        assert_eq!(reg(&t, 1, 0), RegType::prim(INT));
        // The second const is overwritten before any read, v0 dies after its read.
        assert_eq!(reg(&t, 2, 1), RegType::default());
        assert_eq!(reg(&t, 3, 0), RegType::default());
        assert_eq!(reg(&t, 3, 1), RegType::prim(INT));
    }

    #[test]
    fn aput_reads_the_element_category() {
        // v0-v1 a wide constant, v2 an int constant, v3 the index, v4 the array.
        let put = |array_ty: &str, kind, src| {
            let s = setup(&[array_ty], "V", 5);
            run_live(
                &s,
                vec![
                    ConstWide { dst: 0, value: 7 },
                    Const { dst: 2, value: 7 },
                    Const { dst: 3, value: 0 },
                    ArrayPut {
                        kind,
                        src,
                        array: 4,
                        index: 3,
                    },
                    ReturnVoid,
                ],
            )
            .unwrap()
        };
        let wide = MemberKind::Wide;
        // A `const-wide` into a long[] or double[] is live in that category only.
        assert_eq!(reg(&put("[J", wide, 0), 3, 0), RegType::prim(LONG));
        assert_eq!(reg(&put("[D", wide, 0), 3, 0), RegType::prim(DOUBLE));
        assert_eq!(
            reg(&put("[I", MemberKind::Int, 2), 3, 2),
            RegType::prim(INT)
        );
        assert_eq!(
            reg(&put("[F", MemberKind::Int, 2), 3, 2),
            RegType::prim(FLOAT)
        );

        // One constant stored into a long[] and a double[] is live as both.
        let s = setup(&["[J", "[D"], "V", 5);
        let put = |array| ArrayPut {
            kind: wide,
            src: 0,
            array,
            index: 2,
        };
        let t = run_live(
            &s,
            vec![
                ConstWide { dst: 0, value: 7 },
                Const { dst: 2, value: 0 },
                put(3),
                put(4),
                ReturnVoid,
            ],
        )
        .unwrap();
        assert_eq!(reg(&t, 2, 0), RegType::prim(WIDE));
        assert_eq!(reg(&t, 3, 0), RegType::prim(DOUBLE));

        // On a null array (it throws), both categories of the kind stay live.
        let s = setup(&[], "V", 4);
        let t = run_live(
            &s,
            vec![
                ConstWide { dst: 0, value: 7 },
                Const { dst: 2, value: 0 },
                Const { dst: 3, value: 0 },
                ArrayPut {
                    kind: wide,
                    src: 0,
                    array: 3,
                    index: 2,
                },
                ReturnVoid,
            ],
        )
        .unwrap();
        assert_eq!(reg(&t, 3, 0), RegType::prim(WIDE));
    }

    #[test]
    fn live_through_handler_before_the_write() {
        let mut s = setup(&[], "I", 2);
        let ioe = ty(&mut s.0, "Ljava/io/IOException;");
        s.2.code.as_mut().unwrap().tries = vec![Try {
            start: 0,
            end: 2,
            catches: vec![(ioe, 3)],
            catch_all: None,
        }];
        let t = run_live(
            &s,
            vec![
                Const { dst: 0, value: 7 },
                ConstString { dst: 0, string: 0 },
                Throw { reg: 0 },
                MoveException { dst: 1 },
                Return {
                    kind: ValueKind::Single,
                    src: 0,
                },
            ],
        )
        .unwrap();
        // The handler reads v0's int, which const-string throws before overwriting.
        assert_eq!(reg(&t, 1, 0), RegType::prim(INT));
        assert_eq!(reg(&t, 3, 0), RegType::prim(INT));
        // The caught exception is never read.
        assert_eq!(reg(&t, 4, 1), RegType::default());
    }

    #[test]
    fn dead_uninitialized_this_stays() {
        let mut s = setup(&[], "V", 2);
        let obj = ty(&mut s.0, "Ljava/lang/Object;");
        let sup = init(&mut s.0, obj);
        s.0.methods[0].name = s.0.methods[sup as usize].name;
        s.2.access = 0;
        s.2.code.as_mut().unwrap().ins = 1;
        let t = run_live(
            &s,
            vec![
                Move {
                    kind: ValueKind::Object,
                    dst: 0,
                    src: 1,
                },
                Invoke {
                    kind: InvokeKind::Direct,
                    method: sup,
                    args: vec![0],
                },
                ReturnVoid,
            ],
        )
        .unwrap();
        // v1 is never read again, but frames carry `flagThisUninit` only through a local
        // holding `uninitializedThis`.
        assert_eq!(reg(&t, 1, 1), RegType::reference(RefType::UninitThis));
        assert_eq!(reg(&t, 2, 1), RegType::default());
    }

    #[test]
    fn aget_by_array_type() {
        let s = setup(&["[I", "[F"], "V", 5);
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
        let s = setup(&["I", "[I", "[F"], "V", 4);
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

    #[test]
    fn aget_object_element_type() {
        let s = setup(&["[[Ljava/lang/String;"], "V", 3);
        let t = run(
            &s,
            vec![
                Const { dst: 1, value: 0 },
                ArrayGet {
                    kind: MemberKind::Object,
                    dst: 0,
                    array: 2,
                    index: 1,
                },
                ArrayGet {
                    kind: MemberKind::Object,
                    dst: 0,
                    array: 0,
                    index: 1,
                },
                ReturnVoid,
            ],
        )
        .unwrap();
        let desc = |i| match reg(&t, i, 0).ref_type {
            Some(RefType::Known(id)) => t.desc(&s.0, id).into_owned(),
            r => panic!("{r:?}"),
        };
        assert_eq!(desc(2), "[Ljava/lang/String;");
        assert_eq!(desc(3), "Ljava/lang/String;");
    }

    #[test]
    fn superclass_init_on_new_instance_initializes_as_the_new_class() {
        // R8 output: `new-instance C` initialized by `Object.<init>` (C's trivial
        // constructor was inlined away). The receiver becomes a C, not an Object.
        let mut s = setup(&[], "V", 1);
        let obj = ty(&mut s.0, "Ljava/lang/Object;");
        let c = ty(&mut s.0, "LC;");
        let init = init(&mut s.0, obj);
        let t = run(
            &s,
            vec![
                NewInstance { dst: 0, ty: c },
                Invoke {
                    kind: InvokeKind::Direct,
                    method: init,
                    args: vec![0],
                },
                ReturnVoid,
            ],
        )
        .unwrap();
        assert_eq!(reg(&t, 2, 0), known(c));
    }

    #[test]
    fn init_initializes_every_copy() {
        let mut s = setup(&[], "V", 3);
        let obj = ty(&mut s.0, "Ljava/lang/Object;");
        let init = init(&mut s.0, obj);
        let t = run(
            &s,
            vec![
                NewInstance { dst: 0, ty: obj },
                NewInstance { dst: 2, ty: obj },
                Move {
                    kind: ValueKind::Object,
                    dst: 1,
                    src: 0,
                },
                Invoke {
                    kind: InvokeKind::Direct,
                    method: init,
                    args: vec![1],
                },
                ReturnVoid,
            ],
        )
        .unwrap();
        let uninit = |a| RegType::reference(RefType::Uninit(a));
        assert_eq!(reg(&t, 3, 0), uninit(0));
        assert_eq!(reg(&t, 3, 1), uninit(0));
        assert_eq!(reg(&t, 4, 0), known(obj));
        assert_eq!(reg(&t, 4, 1), known(obj));
        // Another new-instance stays uninitialized.
        assert_eq!(reg(&t, 4, 2), uninit(1));
    }

    #[test]
    fn handler_of_new_instance_init_sees_it_unusable() {
        let mut s = setup(&[], "V", 2);
        let obj = ty(&mut s.0, "Ljava/lang/Object;");
        let init = init(&mut s.0, obj);
        s.2.code.as_mut().unwrap().tries = vec![Try {
            start: 1,
            end: 2,
            catches: Vec::new(),
            catch_all: Some(3),
        }];
        let t = run(
            &s,
            vec![
                NewInstance { dst: 0, ty: obj },
                Invoke {
                    kind: InvokeKind::Direct,
                    method: init,
                    args: vec![0],
                },
                ReturnVoid,
                MoveException { dst: 1 },
                ReturnVoid,
            ],
        )
        .unwrap();
        // Dex sees it uninitialized there, the JVM initialized: neither may use it.
        assert_eq!(reg(&t, 3, 0).cats & REF, 0);
    }

    #[test]
    fn constructor_receiver_is_uninit_this() {
        let mut s = setup(&[], "V", 2);
        let obj = ty(&mut s.0, "Ljava/lang/Object;");
        let sup = init(&mut s.0, obj);
        // Make `m` an instance `<init>`: v1 = this.
        s.0.methods[0].name = s.0.methods[sup as usize].name;
        s.2.access = 0;
        s.2.code.as_mut().unwrap().ins = 1;
        let t = run(
            &s,
            vec![
                Move {
                    kind: ValueKind::Object,
                    dst: 0,
                    src: 1,
                },
                Invoke {
                    kind: InvokeKind::Direct,
                    method: sup,
                    args: vec![0],
                },
                ReturnVoid,
            ],
        )
        .unwrap();
        let this = RegType::reference(RefType::UninitThis);
        assert_eq!(reg(&t, 1, 0), this);
        assert_eq!(reg(&t, 1, 1), this);
        // The super `<init>` initializes it as the declaring class, not the super class.
        assert_eq!(reg(&t, 2, 0), known(s.1));
        assert_eq!(reg(&t, 2, 1), known(s.1));
    }
}
