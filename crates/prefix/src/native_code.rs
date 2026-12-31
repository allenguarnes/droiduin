//! An installed app's native libraries: where they are, and what they run as, from what its
//! install recorded. Shared by the CLI, which extracts them and writes the stamp, and the hub,
//! which shows it.
//!
//! `droiduin install` extracts them to `data/app/<pkg>/lib/<isa>/`, as Android lays out an
//! app's code dir (`PackageAbiHelperImpl.deriveNativeLibraryPaths` @ android-15.0.0_r36): the
//! `lib/` dir is the app's `nativeLibraryRootDir` ([`LIB_ROOT`]), each ABI's libraries are in
//! the dir of its instruction set (`VMRuntime.getInstructionSet`: `x86_64`, `arm64`), and the
//! one the app's processes load from is its `nativeLibraryDir`. Protection libraries find the
//! app dir by stripping those components from their own path. The first line of the
//! `lib/.stamp` says when ARM (`arm64-v8a`) libraries run through ARM translation (the arm64
//! bridge).
//!
//! Earlier versions extracted the libraries straight into `lib/` (the ARM ones a hybrid app
//! translates in `lib/arm64/`). [`migrate_flat`] moves such an install's into place.

use std::{
    ffi::CString,
    fs::{self, File},
    io,
    os::unix::ffi::OsStrExt,
    path::{Path, PathBuf},
};

/// The app dir's library dir, Android's `nativeLibraryRootDir`: a dir per instruction set,
/// and the stamp ([`STAMP`]).
pub const LIB_ROOT: &str = "lib";

/// The stamp of the extracted libraries, in the app dir.
pub const STAMP: &str = "lib/.stamp";

/// The instruction set of `arm64-v8a` (`VMRuntime.getInstructionSet`): the dir in
/// [`LIB_ROOT`] of the ARM libraries the bridge runs.
pub const ARM64_ISA: &str = "arm64";

/// The first line of a library dir's stamp when it holds the `arm64-v8a` libraries instead of
/// the device's, all run through the bridge.
pub const BRIDGED_STAMP: &str = "abi arm64-v8a\n";

/// The first line of a library dir's stamp when it holds the device's libraries and, in
/// `arm64/`, the `arm64-v8a` ones the device's set lacks, which run through the bridge.
pub const HYBRID_STAMP: &str = "abi x86_64+arm64-v8a\n";

/// What an app's native code runs as.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NativeCode {
    /// None: the app is all Java (or Kotlin) code.
    None,
    /// The device's own libraries (x86_64 on a PC).
    Native,
    /// An arm64 app (ARM code only, or a phone profile), all translated.
    Bridged,
    /// The device's libraries with some ARM ones translated.
    Hybrid,
}

impl NativeCode {
    /// Reads it for the app installed at `app_dir` (`Prefix::app_dir`): its stamp, no more.
    pub fn installed(app_dir: &Path) -> NativeCode {
        match fs::read_to_string(app_dir.join(STAMP)) {
            Ok(stamp) => NativeCode::of_stamp(&stamp),
            // Extracted nothing: no stamp.
            Err(_) => NativeCode::None,
        }
    }

    /// What a library dir's stamp (its whole text) says.
    pub fn of_stamp(stamp: &str) -> NativeCode {
        if stamp.starts_with(BRIDGED_STAMP) {
            NativeCode::Bridged
        } else if stamp.starts_with(HYBRID_STAMP) {
            NativeCode::Hybrid
        } else {
            NativeCode::Native
        }
    }

    /// Whether any of it runs through ARM translation.
    pub fn translated(self) -> bool {
        matches!(self, NativeCode::Bridged | NativeCode::Hybrid)
    }

    /// The instruction set of the libraries the app's processes load, on a device whose own
    /// is `device_isa`: [`ARM64_ISA`] when all of it is translated (as with ART's native
    /// bridge, the app is then an `arm64-v8a` app), else the device's.
    pub fn instruction_set(self, device_isa: &'static str) -> &'static str {
        match self {
            NativeCode::Bridged => ARM64_ISA,
            _ => device_isa,
        }
    }
}

/// Moves the libraries an earlier version extracted straight into `app_dir`'s [`LIB_ROOT`]
/// into the dir of their instruction set: [`ARM64_ISA`] when the stamp says they are all
/// ARM ([`NativeCode::Bridged`]), else `device_isa`. Dirs already there (a hybrid app's
/// `arm64/`) and the stamp stay as they are, so the stamp still matches the APKs and nothing
/// is extracted again. Returns whether it moved anything.
///
/// Atomic: the new layout is built of hard links in a dir beside it, which then takes the
/// old one's place in one `renameat2(RENAME_EXCHANGE)`, so a reader sees the old layout or
/// the new one, never a mix. Where the file system can't exchange, two renames do, and a
/// crash between them leaves no `lib/`, which the next run extracts again. Idempotent, and
/// concurrent runs serialize on a lock of the old dir. Costs a read of `lib/` when there is
/// nothing to do.
pub fn migrate_flat(app_dir: &Path, device_isa: &'static str) -> io::Result<bool> {
    let lib = app_dir.join(LIB_ROOT);
    let stage = app_dir.join(".lib.migrate");
    if !is_flat(&lib)? {
        // A migration that stopped after the exchange (or between the two renames) left the
        // old layout here.
        for left in [stage.clone(), stage.with_extension("old")] {
            if fs::symlink_metadata(&left).is_ok() {
                let _ = fs::remove_dir_all(&left);
            }
        }
        return Ok(false);
    }
    // flock(LOCK_EX) on the old dir: a run that waited for it finds the new one in its place.
    let lock = File::open(&lib)?;
    lock.lock()?;
    if !is_flat(&lib)? {
        return Ok(false);
    }
    let isa = NativeCode::installed(app_dir).instruction_set(device_isa);
    remove_if_there(&stage)?;
    let staged = stage_layout(&lib, &stage, isa);
    let swapped = staged.and_then(|()| exchange(&stage, &lib));
    if let Err(e) = swapped {
        let _ = fs::remove_dir_all(&stage);
        return Err(io::Error::new(e.kind(), format!("{}: {e}", lib.display())));
    }
    remove_if_there(&stage)?;
    Ok(true)
}

/// Whether `lib` has files of its own (not hidden ones: the stamp), as earlier versions laid
/// it out; false when it isn't there.
fn is_flat(lib: &Path) -> io::Result<bool> {
    let entries = match fs::read_dir(lib) {
        Ok(entries) => entries,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(false),
        Err(e) => return Err(e),
    };
    for e in entries {
        let e = e?;
        if !e.file_type()?.is_dir() && !e.file_name().as_bytes().starts_with(b".") {
            return Ok(true);
        }
    }
    Ok(false)
}

/// Builds the new layout of `lib` in `stage`: its files in `stage/<isa>/`, its dirs' and its
/// hidden files where they are, all hard links.
fn stage_layout(lib: &Path, stage: &Path, isa: &str) -> io::Result<()> {
    fs::create_dir_all(stage.join(isa))?;
    for e in fs::read_dir(lib)? {
        let e = e?;
        let name = e.file_name();
        if e.file_type()?.is_dir() {
            let to = stage.join(&name);
            fs::create_dir_all(&to)?;
            for f in fs::read_dir(e.path())? {
                let f = f?;
                fs::hard_link(f.path(), to.join(f.file_name()))?;
            }
        } else if name.as_bytes().starts_with(b".") {
            fs::hard_link(e.path(), stage.join(&name))?;
        } else {
            fs::hard_link(e.path(), stage.join(isa).join(&name))?;
        }
    }
    Ok(())
}

/// Swaps dirs `a` and `b` in one step where the file system can; else in three renames,
/// through `a` with the extension `old`.
fn exchange(a: &Path, b: &Path) -> io::Result<()> {
    let c = |p: &Path| CString::new(p.as_os_str().as_bytes()).map_err(io::Error::other);
    let (ca, cb) = (c(a)?, c(b)?);
    // SAFETY: plain syscall on two C strings.
    let r = unsafe {
        libc::renameat2(
            libc::AT_FDCWD,
            ca.as_ptr(),
            libc::AT_FDCWD,
            cb.as_ptr(),
            libc::RENAME_EXCHANGE,
        )
    };
    if r == 0 {
        return Ok(());
    }
    let e = io::Error::last_os_error();
    if !matches!(e.raw_os_error(), Some(libc::EINVAL | libc::ENOSYS)) {
        return Err(e);
    }
    let old: PathBuf = a.with_extension("old");
    remove_if_there(&old)?;
    fs::rename(b, &old)?;
    fs::rename(a, b)?;
    fs::rename(&old, a)
}

fn remove_if_there(dir: &Path) -> io::Result<()> {
    match fs::remove_dir_all(dir) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
        _ => Ok(()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_stamps_first_line_says_what_is_translated() {
        let libs = "libmain.so size=1 crc32=00000000\n";
        assert_eq!(NativeCode::of_stamp(libs), NativeCode::Native);
        let bridged = format!("{BRIDGED_STAMP}{libs}");
        assert_eq!(NativeCode::of_stamp(&bridged), NativeCode::Bridged);
        let hybrid = format!("{HYBRID_STAMP}{libs}arm64-v8a/libyoga.so size=1 crc32=0\n");
        assert_eq!(NativeCode::of_stamp(&hybrid), NativeCode::Hybrid);
        assert!(NativeCode::Bridged.translated() && NativeCode::Hybrid.translated());
        assert!(!NativeCode::Native.translated() && !NativeCode::None.translated());
        let none = std::env::temp_dir().join("droiduin-native-code-no-such-app");
        assert_eq!(NativeCode::installed(&none), NativeCode::None);
        assert_eq!(NativeCode::Bridged.instruction_set("x86_64"), ARM64_ISA);
        assert_eq!(NativeCode::Hybrid.instruction_set("x86_64"), "x86_64");
        assert_eq!(NativeCode::Native.instruction_set("x86_64"), "x86_64");
    }

    /// An app dir under target/ (never /tmp), empty.
    fn app_dir(name: &str) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/prefix-tests/native-code")
            .join(name);
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(dir.join(LIB_ROOT)).unwrap();
        dir
    }

    /// The files under `dir`, relative, with their contents.
    fn tree(dir: &Path) -> Vec<(String, String)> {
        let mut out = Vec::new();
        let mut todo = vec![dir.to_owned()];
        while let Some(d) = todo.pop() {
            for e in fs::read_dir(&d).unwrap() {
                let p = e.unwrap().path();
                if p.is_dir() {
                    todo.push(p);
                } else {
                    let rel = p.strip_prefix(dir).unwrap().display().to_string();
                    out.push((rel, fs::read_to_string(&p).unwrap()));
                }
            }
        }
        out.sort();
        out
    }

    fn files(list: &[(&str, &str)]) -> Vec<(String, String)> {
        list.iter()
            .map(|(a, b)| (a.to_string(), b.to_string()))
            .collect()
    }

    #[test]
    fn a_flat_install_moves_into_its_instruction_sets_dir_once() {
        let dir = app_dir("native");
        let lib = dir.join(LIB_ROOT);
        let stamp = "liba.so size=1 crc32=00000000\n";
        fs::write(lib.join("liba.so"), "a").unwrap();
        fs::write(lib.join("libb.so"), "b").unwrap();
        fs::write(dir.join(STAMP), stamp).unwrap();
        assert!(migrate_flat(&dir, "x86_64").unwrap());
        let want = [
            (".stamp", stamp),
            ("x86_64/liba.so", "a"),
            ("x86_64/libb.so", "b"),
        ];
        assert_eq!(tree(&lib), files(&want));
        assert!(!dir.join(".lib.migrate").exists());
        // Idempotent.
        assert!(!migrate_flat(&dir, "x86_64").unwrap());
        assert_eq!(tree(&lib), files(&want));
    }

    #[test]
    fn bridged_and_hybrid_installs_keep_their_arm_libraries_in_arm64() {
        let bridged = app_dir("bridged");
        fs::write(bridged.join("lib/libarm.so"), "arm").unwrap();
        let stamp = format!("{BRIDGED_STAMP}libarm.so size=3 crc32=0\n");
        fs::write(bridged.join(STAMP), &stamp).unwrap();
        assert!(migrate_flat(&bridged, "x86_64").unwrap());
        let want = [(".stamp", stamp.as_str()), ("arm64/libarm.so", "arm")];
        assert_eq!(tree(&bridged.join(LIB_ROOT)), files(&want));

        let hybrid = app_dir("hybrid");
        fs::create_dir_all(hybrid.join("lib/arm64")).unwrap();
        fs::write(hybrid.join("lib/arm64/libyoga.so"), "yoga").unwrap();
        fs::write(hybrid.join("lib/libmain.so"), "main").unwrap();
        fs::write(hybrid.join(STAMP), HYBRID_STAMP).unwrap();
        assert!(migrate_flat(&hybrid, "x86_64").unwrap());
        let want = [
            (".stamp", HYBRID_STAMP),
            ("arm64/libyoga.so", "yoga"),
            ("x86_64/libmain.so", "main"),
        ];
        assert_eq!(tree(&hybrid.join(LIB_ROOT)), files(&want));
    }

    #[test]
    fn nothing_to_migrate_is_left_alone_and_leftovers_are_cleared() {
        // No libraries at all.
        let none = app_dir("none");
        fs::remove_dir(none.join(LIB_ROOT)).unwrap();
        assert!(!migrate_flat(&none, "x86_64").unwrap());
        // A migration that crashed after the exchange left the old layout beside the new.
        let done = app_dir("done");
        fs::create_dir_all(done.join("lib/x86_64")).unwrap();
        fs::write(done.join("lib/x86_64/liba.so"), "a").unwrap();
        fs::create_dir_all(done.join(".lib.migrate")).unwrap();
        fs::write(done.join(".lib.migrate/liba.so"), "a").unwrap();
        assert!(!migrate_flat(&done, "x86_64").unwrap());
        assert!(!done.join(".lib.migrate").exists());
        assert_eq!(
            tree(&done.join(LIB_ROOT)),
            files(&[("x86_64/liba.so", "a")])
        );
        // One that crashed while staging: staged again from the old layout.
        let staging = app_dir("staging");
        fs::write(staging.join("lib/liba.so"), "a").unwrap();
        fs::create_dir_all(staging.join(".lib.migrate/x86_64")).unwrap();
        fs::write(staging.join(".lib.migrate/x86_64/stale.so"), "s").unwrap();
        assert!(migrate_flat(&staging, "x86_64").unwrap());
        let want = [("x86_64/liba.so", "a")];
        assert_eq!(tree(&staging.join(LIB_ROOT)), files(&want));
    }

    #[test]
    fn exchange_swaps_two_dirs() {
        let dir = app_dir("exchange");
        fs::create_dir_all(dir.join("a")).unwrap();
        fs::create_dir_all(dir.join("b")).unwrap();
        fs::write(dir.join("a/x"), "a").unwrap();
        fs::write(dir.join("b/x"), "b").unwrap();
        exchange(&dir.join("a"), &dir.join("b")).unwrap();
        assert_eq!(fs::read_to_string(dir.join("a/x")).unwrap(), "b");
        assert_eq!(fs::read_to_string(dir.join("b/x")).unwrap(), "a");
    }
}
