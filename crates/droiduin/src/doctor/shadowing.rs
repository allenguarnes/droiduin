//! Doctor's check, from a system installation, for a source install left in the prefix that
//! shadows it: `bin/droiduin` and `bin/droiduin-hub`, which an older `droiduin setup` put
//! there, and the user's `droiduin-hub.desktop`, which comes before the package's entry in the
//! app menu and keeps opening the old Hub. The fix removes only those files, never the
//! prefix's data. An entry that runs a Droiduin from somewhere else is reported, not removed:
//! that installation may be in use.

use std::{
    fs, io,
    path::{Path, PathBuf},
};

use super::{Check, Context, Group, Status, apps};
use crate::{desktop, setup::same_file};

/// What shadows a system installation.
#[derive(Debug, Default, PartialEq, Eq)]
struct Shadows {
    /// The prefix's source install: its binaries and the menu entry that runs them.
    source: Vec<PathBuf>,
    /// The user's Hub entry, when it runs a Droiduin outside the prefix, and what it runs.
    other: Option<(PathBuf, PathBuf)>,
}

/// What shadows the installation at `system`.
fn find(ctx: &Context, system: &Path) -> Shadows {
    let (bin, system_bin) = (ctx.prefix.root.join("bin"), system.join("bin"));
    let mut shadows = Shadows::default();
    // Links to the installation in use, or a prefix that is the installation, shadow nothing.
    for name in ["droiduin", "droiduin-hub"] {
        let file = bin.join(name);
        if file.is_file() && !same_file(&file, &system_bin.join(name)) {
            shadows.source.push(file);
        }
    }
    let Some(data_home) = &ctx.data_home else {
        return shadows;
    };
    let entry = data_home.join("applications/droiduin-hub.desktop");
    let program = fs::read_to_string(&entry)
        .ok()
        .and_then(|text| apps::main_exec(&text))
        .map(|exec| exec.program);
    match program {
        // By name (a copy of the package's entry): whichever Hub `PATH` finds.
        Some(p) if !p.is_absolute() || same_file(&p, &system_bin.join("droiduin-hub")) => {}
        Some(p) if p.starts_with(&bin) => shadows.source.push(entry),
        Some(p) => shadows.other = Some((entry, p)),
        None => {}
    }
    shadows
}

/// The `installations` check of a system installation at `system` that something shadows, or
/// `None`. `runs`: which installation `droiduin` on `PATH` is.
pub(super) fn check(ctx: &Context, system: &Path, runs: &str) -> Option<Check> {
    let Shadows { source, other } = find(ctx, system);
    let new = |detail: String| {
        Check::new(
            "installations",
            Group::Install,
            "Installations",
            Status::Warn,
            detail,
        )
    };
    let other = other.map(|(entry, program)| {
        (
            format!(
                "{} opens {} instead of the Hub in {}",
                entry.display(),
                program.display(),
                system.display()
            ),
            format!("Delete {} to open this one's Hub", entry.display()),
        )
    });
    if source.is_empty() {
        let (detail, hint) = other?;
        return Some(new(detail).hint(hint));
    }
    let names: Vec<String> = source.iter().map(|p| p.display().to_string()).collect();
    let names = names.join(", ");
    let mut detail = format!(
        "a source install shadows the package in {}: {names}; {runs}",
        system.display()
    );
    let mut hint = "To keep the package, delete them or run `droiduin doctor --fix` (apps and \
                    data stay); to keep the source install, uninstall the package"
        .to_owned();
    if let Some((what, how)) = other {
        detail = format!("{detail}; {what}");
        hint = format!("{hint}. {how}");
    }
    let data_home = ctx.data_home.clone();
    Some(new(detail).hint(hint).fix(move || {
        for path in &source {
            match fs::remove_file(path) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => {
                    return Err(format!("{}: {e}", path.display()).into());
                }
                _ => {}
            }
        }
        if let Some(data_home) = data_home {
            desktop::refresh(&data_home);
        }
        Ok(format!("Removed {names}"))
    }))
}

#[cfg(test)]
mod tests {
    use prefix::Prefix;

    use super::*;

    /// A prefix and a system installation under target/, never /tmp: removed when dropped.
    struct Setup {
        dir: PathBuf,
        ctx: Context,
        system: PathBuf,
    }

    impl Drop for Setup {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.dir);
        }
    }

    impl Setup {
        fn new(name: &str) -> Setup {
            let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
                "../../target/doctor-tests/shadowing-{name}-{}",
                std::process::id()
            ));
            let _ = fs::remove_dir_all(&dir);
            let setup = Setup {
                ctx: Context {
                    prefix: Prefix {
                        root: dir.join("prefix"),
                    },
                    data_home: Some(dir.join("share")),
                    own_prefix: true,
                },
                system: dir.join("system"),
                dir,
            };
            for file in [
                "system/bin/droiduin",
                "system/bin/droiduin-hub",
                "prefix/data/data/a.b/kept",
            ] {
                setup.write(file, "");
            }
            setup
        }

        fn write(&self, file: &str, text: &str) -> PathBuf {
            let path = self.dir.join(file);
            fs::create_dir_all(path.parent().unwrap()).unwrap();
            fs::write(&path, text).unwrap();
            path
        }

        /// The user's Hub entry as setup writes it for `hub`.
        fn entry(&self, hub: &Path) -> PathBuf {
            let text = crate::setup::hub_entry(&[hub.display().to_string()]);
            self.write("share/applications/droiduin-hub.desktop", &text)
        }

        fn check(&self) -> Option<Check> {
            check(&self.ctx, &self.system, "no `droiduin` on PATH")
        }
    }

    #[test]
    fn a_system_install_alone_is_not_shadowed() {
        let s = Setup::new("alone");
        assert!(s.check().is_none());
        // The helpers and data a prefix may have, and entries that open the package's Hub.
        s.write("prefix/bin/droiduin-system", "");
        s.entry(&s.system.join("bin/droiduin-hub"));
        assert!(s.check().is_none());
        s.entry(Path::new("droiduin-hub"));
        assert!(s.check().is_none());
        // A link to the installation in use.
        std::os::unix::fs::symlink(
            s.system.join("bin/droiduin"),
            s.ctx.prefix.root.join("bin/droiduin"),
        )
        .unwrap();
        assert!(s.check().is_none());
    }

    #[test]
    fn fix_removes_a_shadowing_source_install_only() {
        let s = Setup::new("stale");
        let hub = s.write("prefix/bin/droiduin-hub", "old");
        let droiduin = s.write("prefix/bin/droiduin", "old");
        let helper = s.write("prefix/bin/droiduin-system", "old");
        let entry = s.entry(&hub);
        let app = s.write("share/applications/droiduin-a.b.desktop", "");
        let check = s.check().unwrap();
        assert_eq!(check.status, Status::Warn);
        for path in [&hub, &droiduin, &entry] {
            assert!(
                check.detail.contains(&path.display().to_string()),
                "{}",
                check.detail
            );
        }
        assert!(check.hint.as_deref().unwrap().contains("doctor --fix"));
        check.fix.unwrap()().unwrap();
        assert!(!hub.exists() && !droiduin.exists() && !entry.exists());
        assert!(helper.exists() && app.exists());
        assert!(s.ctx.prefix.root.join("data/data/a.b/kept").exists());
        assert!(s.system.join("bin/droiduin-hub").exists());
        assert!(s.check().is_none());
    }

    #[test]
    fn an_entry_whose_source_hub_is_gone_still_shadows() {
        let s = Setup::new("entry");
        let entry = s.entry(&s.ctx.prefix.root.join("bin/droiduin-hub"));
        s.check().unwrap().fix.unwrap()().unwrap();
        assert!(!entry.exists());
    }

    #[test]
    fn an_entry_for_another_droiduin_is_reported_not_removed() {
        let s = Setup::new("other");
        let entry = s.entry(Path::new("/elsewhere/bin/droiduin-hub"));
        let check = s.check().unwrap();
        assert_eq!(check.status, Status::Warn);
        assert!(
            check.detail.contains("/elsewhere/bin/droiduin-hub"),
            "{}",
            check.detail
        );
        assert!(check.fix.is_none() && entry.exists());
    }

    #[test]
    fn a_source_install_does_not_shadow_itself() {
        let mut s = Setup::new("itself");
        let hub = s.write("prefix/bin/droiduin-hub", "");
        s.write("prefix/bin/droiduin", "");
        s.entry(&hub);
        // Running from `<prefix>/bin`: the installation in use is the prefix.
        s.system = s.ctx.prefix.root.clone();
        assert!(s.check().is_none());
    }
}
