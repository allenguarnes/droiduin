//! Every method of the checked-in fixtures infers without error.

mod common;

use dex2class::dex::decode;
use dex2class::translate::types::infer;

fn infer_all(name: &str) -> usize {
    let (_, dex) = common::fixture(name);
    let mut n = 0;
    for c in &dex.classes {
        for m in common::methods(c) {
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
