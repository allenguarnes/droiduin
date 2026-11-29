//! `droiduin translate` of dex with a method the translator cannot handle: by default it
//! succeeds and warns, naming the method (whose body then throws `VerifyError`, see
//! `dex2class::translate::Fallback`); with `DROIDUIN_TRANSLATE_STRICT=1` it fails.

use std::{fs, path::Path, process::Command};

use dex2class::dex::Dex;

/// dex2class's `basic.dex` fixture with the first instruction of one method replaced by an
/// unused opcode; the method's `class.name` (Java class name).
fn broken_dex() -> (Vec<u8>, String) {
    let fixture =
        Path::new(env!("CARGO_MANIFEST_DIR")).join("../dex2class/tests/fixtures/basic.dex");
    let mut bytes = fs::read(fixture).unwrap();
    let dex = Dex::parse(&bytes).unwrap();
    for def in &dex.classes {
        for m in def.direct_methods.iter().chain(&def.virtual_methods) {
            let Some(code) = m.code.as_ref().filter(|c| c.insns.len() >= 4) else {
                continue;
            };
            let units: Vec<u8> = code.insns.iter().flat_map(|u| u.to_le_bytes()).collect();
            let mut at = bytes
                .windows(units.len())
                .enumerate()
                .filter(|(_, w)| *w == units);
            let (Some((i, _)), None) = (at.next(), at.next()) else {
                continue;
            };
            bytes[i..i + 2].copy_from_slice(&0x003eu16.to_le_bytes());
            let class = dex.type_desc(def.ty);
            let class = class[1..class.len() - 1].replace('/', ".");
            let name = dex.str(dex.methods[m.method as usize].name);
            return (bytes, format!("{class}.{name}"));
        }
    }
    panic!("no method to break in basic.dex");
}

#[test]
fn untranslatable_method_warns_or_fails_when_strict() {
    let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/translate");
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).unwrap();
    let (bytes, method) = broken_dex();
    fs::write(dir.join("in.dex"), bytes).unwrap();
    let translate = |strict: bool| {
        let mut cmd = Command::new(env!("CARGO_BIN_EXE_droiduin"));
        cmd.arg("translate")
            .arg(dir.join("in.dex"))
            .arg(dir.join("out.jar"))
            .env("DROIDUIN_ROOT", dir.join("prefix"))
            .env("XDG_DATA_HOME", dir.join("xdg"))
            .env("XDG_CACHE_HOME", dir.join("cache"))
            .env_remove("DROIDUIN_TRANSLATE_STRICT");
        if strict {
            cmd.env("DROIDUIN_TRANSLATE_STRICT", "1");
        }
        let out = cmd.output().unwrap();
        (
            out.status.success(),
            String::from_utf8_lossy(&out.stderr).into_owned(),
        )
    };

    let (ok, err) = translate(false);
    assert!(ok, "{err}");
    assert!(
        err.contains("droiduin: warning: could not translate 1 method(s) and 0 class(es)"),
        "{err}"
    );
    let line = format!("droiduin: warning:   {method}(");
    assert!(err.lines().any(|l| l.starts_with(&line)), "{err}");

    let (ok, err) = translate(true);
    assert!(!ok, "{err}");
    assert!(err.contains("translate: 1 class(es) failed"), "{err}");
}
