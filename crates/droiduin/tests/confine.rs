//! `droiduin confine`: what a confined helper reaches (see `sandbox::confine`).

use std::{fs, path::Path, process::Command};

#[test]
fn confined_program_sees_only_what_it_is_given() {
    let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/confine");
    let _ = fs::remove_dir_all(&dir);
    let (ro, rw, other) = (dir.join("ro"), dir.join("rw"), dir.join("other"));
    for d in [&ro, &rw, &other] {
        fs::create_dir_all(d).unwrap();
    }
    fs::write(ro.join("f"), "given").unwrap();
    fs::write(other.join("f"), "secret").unwrap();
    let script = format!(
        "echo pid $$; cat {ro}/f; echo w > {rw}/x && echo wrote; \
         echo w > {ro}/y 2>/dev/null || echo ro refused; \
         cat {other}/f 2>/dev/null || echo other hidden; \
         ls -A /run /tmp | tr -d '\\n'; echo; \
         tail -n +3 /proc/net/dev | cut -d: -f1 | tr -d ' '; ls /dev | tr '\\n' ' '",
        ro = ro.display(),
        rw = rw.display(),
        other = other.display(),
    );
    let out = Command::new(env!("CARGO_BIN_EXE_droiduin"))
        .args(["confine", "--ro"])
        .arg(&ro)
        .arg("--rw")
        .arg(&rw)
        .args(["--", "/bin/sh", "-c", &script])
        .output()
        .unwrap();
    let text = String::from_utf8_lossy(&out.stdout);
    assert!(
        out.status.success(),
        "{text}{}",
        String::from_utf8_lossy(&out.stderr)
    );
    assert_eq!(
        text,
        "pid 1\ngivenwrote\nro refused\nother hidden\n/run:/tmp:\nlo\n\
         fd full null random shm urandom zero "
    );
    assert_eq!(fs::read_to_string(rw.join("x")).unwrap(), "w\n");
}
