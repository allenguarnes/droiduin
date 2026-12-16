//! Signers of APKs signed by `apksigner` at test time (v1, v2, v3 and v3.1 with a key
//! rotation, v2 with an EC key), verified and compared with the keys' certificates as
//! `keytool` exports them; DSA signers and a rotation away from DSA; and copies altered
//! after signing, which must not verify.

mod common;

use std::{fs, fs::File, io, path::Path, process::Command};

use apk::{
    jar,
    signing::{self, Signers},
};

fn block_signers(path: &Path) -> io::Result<Option<Signers>> {
    signing::signers(&mut File::open(path)?)
}

fn jar_signers(path: &Path) -> io::Result<Option<Vec<Vec<u8>>>> {
    let list = Command::new("unzip").arg("-Z1").arg(path).output()?.stdout;
    let names: Vec<String> = String::from_utf8_lossy(&list)
        .lines()
        .map(str::to_owned)
        .collect();
    jar::signers(&names, &mut |name, out| {
        out.write_all(&common::unzip(path, name))
    })
}

/// A copy of `apk` named `name` with `edit` applied to its bytes.
fn altered(apk: &Path, name: &str, edit: impl FnOnce(&mut Vec<u8>)) -> std::path::PathBuf {
    let mut bytes = fs::read(apk).unwrap();
    edit(&mut bytes);
    let out = apk.with_file_name(name);
    fs::write(&out, bytes).unwrap();
    out
}

fn replace(bytes: &mut [u8], from: &[u8], to: &[u8]) {
    assert_eq!(from.len(), to.len());
    let at = bytes.windows(from.len()).position(|w| w == from).unwrap();
    bytes[at..at + to.len()].copy_from_slice(to);
}

#[test]
fn v1_signer_verified() {
    if !common::have_apksigner() {
        return;
    }
    let apks = common::signed_apks();
    assert_eq!(block_signers(&apks.v1).unwrap(), None);
    assert_eq!(
        jar_signers(&apks.v1).unwrap(),
        Some(vec![apks.cert_a.clone()])
    );
    // x.txt rewritten in the zip (a valid entry, CRC and all) after signing.
    let dir = apks.v1.with_file_name("v1-tampered");
    fs::create_dir_all(&dir).unwrap();
    fs::copy(&apks.v1, dir.join("t.apk")).unwrap();
    fs::write(dir.join("x.txt"), "y\n").unwrap();
    let zipped = Command::new("zip")
        .current_dir(&dir)
        .args(["-q", "t.apk", "x.txt"])
        .status();
    assert!(zipped.unwrap().success());
    let e = jar_signers(&dir.join("t.apk")).unwrap_err().to_string();
    assert!(e.contains("does not match"), "{e}");
}

#[test]
fn v2_signer_verified() {
    if !common::have_apksigner() {
        return;
    }
    let apks = common::signed_apks();
    let s = block_signers(&apks.v2).unwrap().unwrap();
    assert_eq!((s.scheme, s.certs), (2, vec![apks.cert_a.clone()]));
    assert!(s.history.is_empty());
    let tampered = altered(&apks.v2, "v2-tampered.apk", |b| replace(b, b"x\n", b"y\n"));
    let e = block_signers(&tampered).unwrap_err().to_string();
    assert!(e.contains("content digest"), "{e}");
    let ec = block_signers(&apks.v2_ec).unwrap().unwrap();
    assert_eq!(ec.certs, std::slice::from_ref(&apks.cert_c));
}

/// The attack signatures exist against: an APK claiming another signer's certificate.
#[test]
fn copied_certificate_does_not_verify() {
    if !common::have_apksigner() {
        return;
    }
    let apks = common::signed_apks();
    if apks.cert_a.len() != apks.cert_b.len() {
        eprintln!("skipping: the test certificates differ in length");
        return;
    }
    let forged = altered(&apks.v2, "v2-forged.apk", |b| {
        replace(b, &apks.cert_a, &apks.cert_b)
    });
    let e = block_signers(&forged).unwrap_err().to_string();
    assert!(e.contains("not its certificate"), "{e}");
}

#[test]
fn v3_rotated_signer_and_lineage() {
    if !common::have_apksigner() {
        return;
    }
    let apks = common::signed_apks();
    // Rotated in the v3 block for every SDK, or targeted at SDK 33 (v3.1, as Threads is
    // signed: its v3 block has the original key, for older platforms): Android 15 takes the
    // rotated signer and its lineage, original first, either way.
    for apk in [&apks.v3, &apks.v31] {
        let s = block_signers(apk).unwrap().unwrap();
        assert_eq!(s.scheme, 3);
        assert_eq!(s.certs, std::slice::from_ref(&apks.cert_b));
        assert_eq!(s.history, [apks.cert_a.clone(), apks.cert_b.clone()]);
    }
    let pair = |apk: &Path, id: u32| {
        let bytes = fs::read(apk).unwrap();
        bytes.windows(4).any(|w| w == id.to_le_bytes())
    };
    assert!(!pair(&apks.v3, 0x1b93_ad61), "v3.apk has no v3.1 block");
    assert!(pair(&apks.v31, 0x1b93_ad61), "v31.apk has a v3.1 block");
}

/// A DSA key signs directly (v1, SHA-256withDSA; v2, `DSA_WITH_SHA256`) and proves a
/// rotation to an RSA key in a v3.1 lineage, as WhatsApp's original 2009 key does.
#[test]
fn dsa_signers_and_rotation_from_dsa() {
    if !common::have_apksigner() {
        return;
    }
    let apks = common::signed_apks();
    assert_eq!(
        jar_signers(&apks.v1_dsa).unwrap(),
        Some(vec![apks.cert_d.clone()])
    );
    let s = block_signers(&apks.v2_dsa).unwrap().unwrap();
    assert_eq!((s.scheme, s.certs), (2, vec![apks.cert_d.clone()]));
    let tampered = altered(&apks.v2_dsa, "v2-dsa-tampered.apk", |b| {
        replace(b, b"x\n", b"y\n")
    });
    let e = block_signers(&tampered).unwrap_err().to_string();
    assert!(e.contains("content digest"), "{e}");
    let s = block_signers(&apks.v31_dsa).unwrap().unwrap();
    assert_eq!(s.certs, std::slice::from_ref(&apks.cert_a));
    assert_eq!(s.history, [apks.cert_d.clone(), apks.cert_a.clone()]);
}
