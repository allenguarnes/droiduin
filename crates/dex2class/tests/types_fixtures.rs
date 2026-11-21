//! Every method of the checked-in fixtures infers without error.

use std::path::Path;

use dex2class::dex::{Dex, decode};
use dex2class::translate::types::infer;

fn infer_all(name: &str) -> usize {
    let path = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("tests/fixtures")
        .join(name);
    let dex = Dex::parse(&std::fs::read(&path).unwrap()).unwrap();
    let mut n = 0;
    for c in &dex.classes {
        for m in c.direct_methods.iter().chain(&c.virtual_methods) {
            let Some(code) = &m.code else { continue };
            let insns = decode(&code.insns).unwrap();
            let t = infer(&dex, c.ty, m, &insns).unwrap_or_else(|e| panic!("{name}: {e}"));
            assert_eq!(t.frames.len(), insns.len());
            assert!(t.frames[0].is_some());
            n += 1;
        }
    }
    n
}

#[test]
fn basic_dex() {
    assert!(infer_all("basic.dex") > 0);
}

#[test]
fn lambda_dex() {
    assert!(infer_all("lambda.dex") > 0);
}
