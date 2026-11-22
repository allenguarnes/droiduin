//! Signer certificates of APKs signed by `apksigner` at test time (v1, v2, v3 with a key
//! rotation), compared with the keys' certificates as `keytool` exports them.

mod common;

use std::fs::File;

use apk::signing::{self, Signers};

fn block_signers(path: &std::path::Path) -> Option<Signers> {
    let block = signing::find_signing_block(&mut File::open(path).unwrap()).unwrap()?;
    signing::block_signers(&block).unwrap()
}

#[test]
fn v1_certificates_from_pkcs7() {
    if !common::have_apksigner() {
        return;
    }
    let apks = common::signed_apks();
    assert_eq!(block_signers(&apks.v1), None);
    let der = common::unzip(&apks.v1, "META-INF/A.RSA");
    assert_eq!(
        signing::pkcs7_certificates(&der).unwrap(),
        [&apks.cert_a[..]]
    );
}

#[test]
fn v2_signer() {
    if !common::have_apksigner() {
        return;
    }
    let apks = common::signed_apks();
    let s = block_signers(&apks.v2).unwrap();
    assert_eq!((s.scheme, s.certs), (2, vec![apks.cert_a.clone()]));
    assert!(s.history.is_empty());
}

#[test]
fn v3_rotated_signer_and_lineage() {
    if !common::have_apksigner() {
        return;
    }
    let apks = common::signed_apks();
    let s = block_signers(&apks.v3).unwrap();
    assert_eq!(s.scheme, 3);
    assert_eq!(s.certs, std::slice::from_ref(&apks.cert_b));
    assert_eq!(s.history, [apks.cert_a.clone(), apks.cert_b.clone()]);
}
