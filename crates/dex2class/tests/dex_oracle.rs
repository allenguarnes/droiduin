//! Checks the parser and decoder against `dexdump -d` on the checked-in fixtures,
//! plus structural checks that need no external tool.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::process::Command;

use dex2class::dex::*;

fn fixture(name: &str) -> (PathBuf, Dex) {
    let path = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("tests/fixtures")
        .join(name);
    let dex = Dex::parse(&std::fs::read(&path).unwrap()).unwrap();
    (path, dex)
}

fn dexdump() -> Option<PathBuf> {
    let p =
        PathBuf::from(std::env::var("HOME").ok()?).join("Android/Sdk/build-tools/36.0.0/dexdump");
    p.exists().then_some(p)
}

/// `Class.name:(params)ret`, the method header format of `dexdump -d`.
fn method_key(dex: &Dex, idx: u32) -> String {
    let m = dex.methods[idx as usize];
    let p = &dex.protos[m.proto as usize];
    let class = dex.type_desc(m.class);
    let class = class[1..class.len() - 1].replace('/', ".");
    let params: String = p.params.iter().map(|&t| dex.type_desc(t)).collect();
    format!(
        "{class}.{}:({params}){}",
        dex.str(m.name),
        dex.type_desc(p.return_type)
    )
}

/// `CamelCase` Debug name to `kebab-case`.
fn kebab(v: impl std::fmt::Debug) -> String {
    let mut s = String::new();
    for c in format!("{v:?}").chars() {
        if c.is_ascii_uppercase() && !s.is_empty() {
            s.push('-');
        }
        s.push(c.to_ascii_lowercase());
    }
    s
}

fn suffix(kind: MemberKind) -> &'static str {
    match kind {
        MemberKind::Int => "",
        MemberKind::Wide => "-wide",
        MemberKind::Object => "-object",
        MemberKind::Boolean => "-boolean",
        MemberKind::Byte => "-byte",
        MemberKind::Char => "-char",
        MemberKind::Short => "-short",
    }
}

fn vsuffix(kind: ValueKind) -> &'static str {
    match kind {
        ValueKind::Single => "",
        ValueKind::Wide => "-wide",
        ValueKind::Object => "-object",
    }
}

/// The dexdump mnemonic of `insn` without its `/size` suffix.
fn mnemonic(insn: &Insn) -> String {
    use Insn::*;
    match insn {
        Move { kind, .. } => format!("move{}", vsuffix(*kind)),
        MoveResult { kind, .. } => format!("move-result{}", vsuffix(*kind)),
        Return { kind, .. } => format!("return{}", vsuffix(*kind)),
        Cmp { op, .. } => match op {
            CmpOp::LtFloat => "cmpl-float",
            CmpOp::GtFloat => "cmpg-float",
            CmpOp::LtDouble => "cmpl-double",
            CmpOp::GtDouble => "cmpg-double",
            CmpOp::Long => "cmp-long",
        }
        .into(),
        If { op, .. } => format!("if-{}", kebab(op)),
        IfZ { op, .. } => format!("if-{}z", kebab(op)),
        ArrayGet { kind, .. } => format!("aget{}", suffix(*kind)),
        ArrayPut { kind, .. } => format!("aput{}", suffix(*kind)),
        InstanceGet { kind, .. } => format!("iget{}", suffix(*kind)),
        InstancePut { kind, .. } => format!("iput{}", suffix(*kind)),
        StaticGet { kind, .. } => format!("sget{}", suffix(*kind)),
        StaticPut { kind, .. } => format!("sput{}", suffix(*kind)),
        Invoke { kind, .. } => format!("invoke-{}", kebab(kind)),
        Unary { op, .. } => kebab(op),
        Binary { op, ty, .. } => format!("{}-{}", kebab(op), kebab(ty)),
        BinaryLit {
            op: LitOp::Rsub, ..
        } => "rsub-int".into(),
        BinaryLit { op, .. } => format!("{}-int", kebab(op)),
        other => {
            // Remaining variants are named after their mnemonic.
            let dbg = format!("{other:?}");
            let name = dbg.split([' ', '{', '(']).next().unwrap();
            let mut s = String::new();
            for c in name.chars() {
                if c.is_ascii_uppercase() && !s.is_empty() {
                    s.push('-');
                }
                s.push(c.to_ascii_lowercase());
            }
            s
        }
    }
}

/// Per method: `(address, mnemonic without /suffix, absolute branch target)`.
type Listing = Vec<(u32, String, Option<u32>)>;

fn parse_dexdump(path: &Path) -> HashMap<String, Listing> {
    let out = Command::new(dexdump().unwrap())
        .arg("-d")
        .arg(path)
        .output()
        .unwrap();
    assert!(out.status.success());
    let text = String::from_utf8_lossy(&out.stdout);
    let mut map: HashMap<String, Listing> = HashMap::new();
    let mut cur = None;
    for line in text.lines() {
        let Some((_, rest)) = line.split_once('|') else {
            continue;
        };
        if let Some(header) = rest.strip_prefix('[') {
            let key = header.split_once("] ").unwrap().1.to_string();
            map.insert(key.clone(), Vec::new());
            cur = Some(key);
            continue;
        }
        let Some((addr, insn)) = rest.split_once(": ") else {
            continue;
        };
        let Ok(addr) = u32::from_str_radix(addr, 16) else {
            continue;
        };
        let name = insn.split(' ').next().unwrap();
        if matches!(
            name,
            "packed-switch-data" | "sparse-switch-data" | "array-data"
        ) {
            continue; // payload pseudo-instruction
        }
        let base = name.split('/').next().unwrap().to_string();
        // Branches print `..., TARGET // +OFFSET`.
        let target = (base == "goto" || base.starts_with("if-")).then(|| {
            let before = insn.split(" // ").next().unwrap();
            u32::from_str_radix(before.rsplit([' ', ',']).next().unwrap(), 16).unwrap()
        });
        map.get_mut(cur.as_ref().unwrap())
            .unwrap()
            .push((addr, base, target));
    }
    map
}

fn check_against_dexdump(name: &str) {
    let Some(_) = dexdump() else {
        eprintln!("dexdump not found, skipping oracle check");
        return;
    };
    let (path, dex) = fixture(name);
    let want = parse_dexdump(&path);
    let mut checked = 0;
    for c in &dex.classes {
        for m in c.direct_methods.iter().chain(&c.virtual_methods) {
            let Some(code) = &m.code else { continue };
            let key = method_key(&dex, m.method);
            let got: Listing = decode(&code.insns)
                .unwrap_or_else(|e| panic!("{key}: {e}"))
                .into_iter()
                .map(|(a, i)| {
                    let t = match &i {
                        Insn::Goto { target }
                        | Insn::If { target, .. }
                        | Insn::IfZ { target, .. } => Some(*target),
                        _ => None,
                    };
                    (a, mnemonic(&i), t)
                })
                .collect();
            assert_eq!(
                &got,
                want.get(&key)
                    .unwrap_or_else(|| panic!("{key} not in dexdump")),
                "{key}"
            );
            checked += 1;
        }
    }
    assert_eq!(checked, want.len(), "method count");
}

#[test]
fn basic_matches_dexdump() {
    check_against_dexdump("basic.dex");
}

#[test]
fn lambda_matches_dexdump() {
    check_against_dexdump("lambda.dex");
}

fn class<'a>(dex: &'a Dex, desc: &str) -> &'a ClassDef {
    dex.classes
        .iter()
        .find(|c| dex.type_desc(c.ty) == desc)
        .unwrap()
}

fn method<'a>(dex: &'a Dex, c: &'a ClassDef, name: &str) -> &'a Method {
    c.direct_methods
        .iter()
        .chain(&c.virtual_methods)
        .find(|m| dex.str(dex.methods[m.method as usize].name) == name)
        .unwrap()
}

fn insns(dex: &Dex, c: &ClassDef, name: &str) -> Vec<Insn> {
    let code = method(dex, c, name).code.as_ref().unwrap();
    decode(&code.insns)
        .unwrap()
        .into_iter()
        .map(|(_, i)| i)
        .collect()
}

#[test]
fn basic_structure() {
    let (_, dex) = fixture("basic.dex");
    assert_eq!(dex.version, 35);
    let ops = class(&dex, "LOps;");
    assert_eq!(dex.type_desc(ops.superclass.unwrap()), "LBase;");
    assert_eq!(dex.str(ops.source_file.unwrap()), "Ops.java");

    // Static values: S is first (sorted by field index), with MUTF-8 NUL and a surrogate pair.
    let s_idx = ops
        .static_fields
        .iter()
        .position(|f| dex.str(dex.fields[f.field as usize].name) == "S")
        .unwrap();
    let EncodedValue::String(s) = ops.static_values[s_idx] else {
        panic!()
    };
    assert_eq!(dex.str(s), "hello\0w\u{e9}rld\u{1F600}");

    // Class annotation with array, enum, and type elements.
    let tag = ops
        .annotations
        .iter()
        .find(|a| dex.type_desc(a.annotation.ty) == "LTag;")
        .unwrap();
    assert_eq!(tag.visibility, 1);
    let el = |n: &str| {
        &tag.annotation
            .elements
            .iter()
            .find(|(k, _)| dex.str(*k) == n)
            .unwrap()
            .1
    };
    assert_eq!(
        el("nums"),
        &EncodedValue::Array(vec![
            EncodedValue::Int(3),
            EncodedValue::Int(4),
            EncodedValue::Int(5)
        ])
    );
    let &EncodedValue::Enum(f) = el("color") else {
        panic!()
    };
    assert_eq!(dex.str(dex.fields[f as usize].name), "BLUE");
    let &EncodedValue::Type(t) = el("type") else {
        panic!()
    };
    assert_eq!(dex.type_desc(t), "Ljava/lang/String;");

    // Field, method, and parameter annotations.
    let wide = ops
        .instance_fields
        .iter()
        .find(|f| dex.str(dex.fields[f.field as usize].name) == "wide")
        .unwrap();
    assert_eq!(wide.annotations.len(), 1);
    assert_eq!(method(&dex, ops, "area").annotations.len(), 1);
    let params = &method(&dex, ops, "params").param_annotations;
    assert_eq!(params.iter().map(Vec::len).collect::<Vec<_>>(), [1, 0, 1]);
    // System annotations: Signature + Throws on max().
    assert!(
        method(&dex, ops, "max")
            .annotations
            .iter()
            .all(|a| a.visibility == 2)
    );
    assert_eq!(method(&dex, ops, "max").annotations.len(), 2);

    // Tries resolve to absolute addresses inside the code.
    let code = method(&dex, ops, "tryCatch").code.as_ref().unwrap();
    assert!(!code.tries.is_empty());
    let n = code.insns.len() as u32;
    for t in &code.tries {
        assert!(t.start < t.end && t.end <= n);
        assert!(t.catches.iter().all(|&(_, a)| a < n) && t.catch_all.is_none_or(|a| a < n));
    }
    assert!(code.tries.iter().any(|t| t.catch_all.is_some()));
    assert!(code.tries.iter().any(|t| t.catches.len() >= 2));

    // Payload-resolved instructions.
    let packed = insns(&dex, ops, "packed");
    assert!(packed.iter().any(
        |i| matches!(i, Insn::PackedSwitch { first_key: 1, targets, .. } if targets.len() == 5)
    ));
    let sparse = insns(&dex, ops, "sparse");
    let Some(Insn::SparseSwitch { cases, .. }) = sparse
        .iter()
        .find(|i| matches!(i, Insn::SparseSwitch { .. }))
    else {
        panic!()
    };
    assert_eq!(
        cases.iter().map(|c| c.0).collect::<Vec<_>>(),
        [-1000, 7, 99999, 1 << 20]
    );
    let clinit = insns(&dex, ops, "<clinit>");
    let fill = clinit.iter().find_map(|i| match i {
        Insn::FillArrayData {
            element_width: 4,
            data,
            ..
        } => Some(data),
        _ => None,
    });
    let want: Vec<u8> = (1..=8i32).flat_map(i32::to_le_bytes).collect();
    assert_eq!(fill, Some(&want));
    assert!(
        clinit.contains(&Insn::ConstWide {
            dst: 0,
            value: 0x123456789abcdef
        }) || clinit.iter().any(|i| matches!(
            i,
            Insn::ConstWide {
                value: 0x123456789abcdef,
                ..
            }
        ))
    );

    let e = class(&dex, "LColor;");
    assert_eq!(e.static_fields.len(), 4); // RED GREEN BLUE $VALUES
}

#[test]
fn lambda_call_sites_and_handles() {
    let (_, dex) = fixture("lambda.dex");
    assert_eq!(dex.version, 38);
    assert!(!dex.call_sites.is_empty());
    for site in &dex.call_sites {
        // bootstrap handle, name, method type, then extra args.
        let EncodedValue::MethodHandle(h) = site[0] else {
            panic!("{site:?}")
        };
        assert!((h as usize) < dex.method_handles.len());
        assert!(matches!(site[1], EncodedValue::String(_)));
        assert!(matches!(site[2], EncodedValue::MethodType(_)));
    }
    let c = class(&dex, "LLambdas;");
    assert!(
        insns(&dex, c, "hello")
            .iter()
            .any(|i| matches!(i, Insn::InvokeCustom { .. }))
    );
    assert!(
        insns(&dex, c, "polymorphic")
            .iter()
            .any(|i| matches!(i, Insn::InvokePolymorphic { args, .. } if args.len() == 2))
    );
}

#[test]
fn truncated_and_corrupted_never_panic() {
    let data =
        std::fs::read(Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/basic.dex"))
            .unwrap();
    // Every truncation must fail cleanly (file_size no longer fits).
    for len in (0..data.len()).step_by(7) {
        assert!(Dex::parse(&data[..len]).is_err());
    }
    // Deterministic byte flips: any result is fine, a panic is not.
    let mut seed = 0x2545_f491_4f6c_dd1du64;
    for _ in 0..3000 {
        let mut d = data.clone();
        for _ in 0..4 {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            let i = 0x70 + (seed as usize % (d.len() - 0x70));
            d[i] = (seed >> 32) as u8;
        }
        if let Ok(dex) = Dex::parse(&d) {
            for c in &dex.classes {
                for m in c.direct_methods.iter().chain(&c.virtual_methods) {
                    if let Some(code) = &m.code {
                        let _ = decode(&code.insns);
                    }
                }
            }
        }
    }
}
