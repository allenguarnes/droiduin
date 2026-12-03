//! Doctor's checks of what `install.sh` and `droiduin setup` installed, or a release package
//! (`prefix::system_install`): the prefix and its setup for the installation in use, free
//! space, the framework and `bin/droiduin` (required); `bin/` on `PATH`, a package and a
//! source install side by side, the hub and its desktop entry, and the broker's systemd units
//! (install).

use std::{
    fs,
    path::{Path, PathBuf},
    process::{Command, Stdio},
};

use super::{Check, Context, Group, Status, size};
use crate::{VERSION, apk_set, desktop, manifest, setup};

/// How to restore what an installation lacks: reinstall the package it came in, or run the
/// source install again.
pub(super) fn reinstall() -> &'static str {
    match prefix::system_install() {
        Some(_) => "Reinstall the Droiduin package",
        None => "Run install.sh again (or `droiduin setup`)",
    }
}

/// Where release packages install Droiduin (`packaging/`): a distribution package's, and the
/// tarball's suggested place.
const SYSTEM_INSTALLS: [&str; 2] = ["/usr/lib/droiduin", "/usr/local/lib/droiduin"];

/// The prefix's directories the runtime expects, which an empty directory restores.
const DIRS: [&str; 4] = ["data/app", "data/data", "data/system", "log"];

/// Below this much free space, doctor warns (installs and AOT caches take gigabytes).
const LOW_SPACE: u64 = 2 << 30;

pub(super) fn required(ctx: &Context) -> Vec<Check> {
    vec![
        prefix(ctx),
        set_up(ctx),
        disk_space(ctx),
        framework(ctx),
        binary(ctx),
    ]
}

pub(super) fn install(ctx: &Context) -> Vec<Check> {
    vec![path(ctx), installations(ctx), hub(ctx), broker_units(ctx)]
}

fn prefix(ctx: &Context) -> Check {
    let root = ctx.prefix.root.clone();
    let new =
        |status, detail: String| Check::new("prefix", Group::Required, "Prefix", status, detail);
    if !root.is_dir() && prefix::system_install().is_some() {
        // A package's user before their first command: nothing is missing yet.
        return new(
            Status::Info,
            format!(
                "{} is made the first time you install or open an app",
                root.display()
            ),
        );
    }
    if !root.is_dir() {
        return new(
            Status::Error,
            format!("{} does not exist: Droiduin is not set up", root.display()),
        )
        .hint(reinstall());
    }
    if rustix::fs::access(&root, rustix::fs::Access::WRITE_OK).is_err() {
        return new(Status::Error, format!("{} is not writable", root.display()))
            .hint("Give your user write access to it");
    }
    let missing: Vec<&str> = DIRS
        .into_iter()
        .filter(|d| !root.join(d).is_dir())
        .collect();
    if missing.is_empty() {
        return new(Status::Ok, root.display().to_string());
    }
    let what = missing.join(", ");
    new(Status::Warn, format!("{}: {what} missing", root.display())).fix(move || {
        for dir in &missing {
            fs::create_dir_all(root.join(dir))?;
        }
        Ok(format!("Created {}", missing.join(", ")))
    })
}

/// For a system installation: whether the prefix was set up for it (its setup stamp), which
/// the first command that uses the prefix does by itself (`setup::ensure_set_up`).
fn set_up(ctx: &Context) -> Check {
    let new =
        |status, detail: String| Check::new("setup", Group::Required, "Setup", status, detail);
    let Some(root) = prefix::system_install() else {
        return new(
            Status::Ok,
            "source install: install.sh sets the prefix up".into(),
        );
    };
    if !ctx.prefix.root.is_dir() {
        // A package's user before their first command: nothing to set up yet.
        return new(
            Status::Info,
            format!(
                "{} is set up the first time you install or open an app",
                ctx.prefix.root.display()
            ),
        );
    }
    if setup::is_set_up(&ctx.prefix) {
        return new(
            Status::Ok,
            format!(
                "{} is set up for {}",
                ctx.prefix.root.display(),
                root.display()
            ),
        );
    }
    new(
        Status::Warn,
        format!(
            "{} is not set up for {} {VERSION} yet: the first app you install or open does it",
            ctx.prefix.root.display(),
            root.display()
        ),
    )
    .fix(|| {
        let out = Command::new(crate::self_exe()?)
            .arg("setup")
            .stdin(Stdio::null())
            .output()?;
        match out.status.success() {
            true => Ok("Set up the prefix".to_owned()),
            false => Err(String::from_utf8_lossy(&out.stderr)
                .trim()
                .to_owned()
                .into()),
        }
    })
}

fn disk_space(ctx: &Context) -> Check {
    let new = |status, detail: String| {
        Check::new("disk-space", Group::Required, "Disk space", status, detail)
    };
    let (dir, free) = match apk_set::free_space(&ctx.prefix.root) {
        Ok(found) => found,
        Err(e) => return new(Status::Warn, format!("{}: {e}", ctx.prefix.root.display())),
    };
    let detail = format!("{} free on {}", size(free), dir.display());
    match free {
        f if f < apk_set::FREE_MARGIN => new(
            Status::Error,
            format!("{detail}: installs and app data can't be written"),
        )
        .hint("Free some disk space"),
        f if f < LOW_SPACE => new(
            Status::Warn,
            format!("{detail}: installing apps and their caches can fill it"),
        )
        .hint("Free some disk space"),
        _ => new(Status::Ok, detail),
    }
}

/// `system/framework/`, as setup installs it.
fn framework(ctx: &Context) -> Check {
    let dir = ctx.prefix.system_framework();
    let new = |status, detail: String| {
        Check::new("framework", Group::Required, "Framework", status, detail)
    };
    let apache = format!("{}.jar", manifest::APACHE_HTTP);
    let missing: Vec<&str> = ["framework.jar", "framework-res.apk", apache.as_str()]
        .into_iter()
        .filter(|f| !dir.join(f).is_file())
        .collect();
    if !missing.is_empty() {
        return new(
            Status::Error,
            format!("{} missing in {}", missing.join(", "), dir.display()),
        )
        .hint(reinstall());
    }
    let jars = fs::read_dir(&dir)
        .into_iter()
        .flatten()
        .flatten()
        .filter(|e| e.file_name().to_string_lossy().ends_with(".jar"))
        .count();
    if !dir.join("fonts").is_dir() {
        return new(
            Status::Warn,
            format!(
                "{}/fonts missing: apps use the system fonts, not Android's",
                dir.display()
            ),
        )
        .hint(reinstall());
    }
    new(
        Status::Ok,
        format!(
            "{} ({} jars, framework-res.apk, fonts)",
            dir.display(),
            jars
        ),
    )
}

/// `bin/droiduin`, of this binary's version, and the helpers setup puts beside it.
fn binary(ctx: &Context) -> Check {
    let bin = ctx.prefix.bin_dir();
    let installed = bin.join("droiduin");
    let new = |status, detail: String| {
        Check::new(
            "droiduin-binary",
            Group::Required,
            "Droiduin",
            status,
            detail,
        )
    };
    if !installed.is_file() {
        return new(
            Status::Error,
            format!(
                "{} missing: desktop entries can't launch apps",
                installed.display()
            ),
        )
        .hint(reinstall());
    }
    let version = installed_version(&installed);
    if version.as_deref() != Some(VERSION) {
        return new(
            Status::Warn,
            format!(
                "{} is {}, this droiduin is {VERSION}",
                installed.display(),
                version.as_deref().unwrap_or("of unknown version")
            ),
        )
        .hint(match prefix::system_install() {
            Some(_) => "Run the droiduin you want, or remove the other installation",
            None => {
                "Run install.sh again, or `droiduin setup` with the droiduin you want installed"
            }
        });
    }
    let missing: Vec<String> = [
        ("droiduin-system", "apps can't reach each other's services"),
        ("droiduin-webview", "no web views"),
        (speech::connect::BINARY, "no text-to-speech"),
    ]
    .into_iter()
    .filter(|(h, _)| !bin.join(h).is_file())
    .map(|(h, lost)| format!("{h} ({lost})"))
    .collect();
    if !missing.is_empty() {
        return new(
            Status::Warn,
            format!("missing in {}: {}", bin.display(), missing.join(", ")),
        )
        .hint(reinstall());
    }
    new(Status::Ok, format!("{VERSION} at {}", installed.display()))
}

/// The version `droiduin` at `path` reports: this one's without running it when it is this
/// binary.
fn installed_version(path: &Path) -> Option<String> {
    let same = crate::self_exe()
        .ok()
        .and_then(|me| me.canonicalize().ok())
        .is_some_and(|me| path.canonicalize().is_ok_and(|p| p == me));
    if same {
        return Some(VERSION.to_owned());
    }
    let out = Command::new(path)
        .arg("--version")
        .stdin(Stdio::null())
        .stderr(Stdio::null())
        .output()
        .ok()?;
    let text = String::from_utf8(out.stdout).ok()?;
    text.trim().strip_prefix("droiduin ").map(str::to_owned)
}

fn path(ctx: &Context) -> Check {
    let installed = ctx.prefix.bin_dir().join("droiduin");
    let new = |status, detail: String| Check::new("path", Group::Install, "PATH", status, detail);
    let same = |a: &Path, b: &Path| {
        a == b
            || a.canonicalize()
                .is_ok_and(|a| b.canonicalize().is_ok_and(|b| a == b))
    };
    match setup::first_on_path() {
        Some(first) if same(&first, &installed) => new(
            Status::Ok,
            format!("{} is on PATH", ctx.prefix.bin_dir().display()),
        ),
        Some(first) => new(
            Status::Warn,
            format!(
                "{} comes first on PATH and is not this installation",
                first.display()
            ),
        )
        .hint(format!(
            "Remove it, or put {} before it",
            ctx.prefix.bin_dir().display()
        )),
        None => new(
            Status::Info,
            format!(
                "{} is not on PATH: droiduin runs from a shell only by its full path",
                ctx.prefix.bin_dir().display()
            ),
        )
        .hint(format!("Add {} to PATH", ctx.prefix.bin_dir().display())),
    }
}

/// A release package and a source install side by side: `droiduin` on `PATH` runs one, the
/// other only by its full path; both use the same prefix (apps, data), each with its own
/// framework.
fn installations(ctx: &Context) -> Check {
    let new = |status, detail: String| {
        Check::new(
            "installations",
            Group::Install,
            "Installations",
            status,
            detail,
        )
    };
    let source = ctx.prefix.root.join("bin/droiduin");
    let source = source.is_file().then_some(source);
    let mut packages: Vec<PathBuf> = SYSTEM_INSTALLS
        .iter()
        .map(PathBuf::from)
        .chain(prefix::system_install().map(Path::to_owned))
        .filter(|root| root.join(prefix::PACKAGED).is_file())
        .collect();
    packages.sort();
    packages.dedup();
    let this = crate::self_exe().unwrap_or_default();
    let runs = match setup::first_on_path() {
        Some(first) if setup::same_file(&first, &this) => {
            format!("`droiduin` runs this one ({})", this.display())
        }
        Some(first) => format!(
            "`droiduin` runs {} ({}), this doctor is {}",
            first.display(),
            first
                .canonicalize()
                .unwrap_or_else(|_| first.clone())
                .display(),
            this.display()
        ),
        None => format!("no `droiduin` on PATH; this doctor is {}", this.display()),
    };
    let package_text = |root: &PathBuf| {
        let kind = fs::read_to_string(root.join(prefix::PACKAGED)).unwrap_or_default();
        format!("{} ({})", root.display(), kind.trim())
    };
    match (packages.as_slice(), &source) {
        ([], None) => new(Status::Ok, "a cargo build: no installation".into()),
        ([], Some(source)) => new(
            Status::Ok,
            format!(
                "source install in {}",
                source.parent().unwrap_or(source).display()
            ),
        ),
        ([package], None) => new(Status::Ok, format!("package in {}", package_text(package))),
        (_, _) => {
            let mut all: Vec<String> = packages.iter().map(package_text).collect();
            all.extend(
                source
                    .iter()
                    .map(|s| format!("source install in {}", s.parent().unwrap_or(s).display())),
            );
            new(
                Status::Warn,
                format!(
                    "more than one Droiduin is installed: {}; {runs}",
                    all.join(", ")
                ),
            )
            .hint(format!(
                "Keep one. To keep the package, delete the source install's {} and {} \
                 (apps and data stay); to keep the source install, uninstall the package",
                ctx.prefix.root.join("bin").display(),
                ctx.prefix.root.join("system").display()
            ))
        }
    }
}

/// `bin/droiduin-hub` and its desktop entry, as setup writes it.
fn hub(ctx: &Context) -> Check {
    let new = |status, detail: String| Check::new("hub", Group::Install, "Hub", status, detail);
    let hub = ctx.prefix.bin_dir().join("droiduin-hub");
    if !hub.is_file() {
        return new(
            Status::Warn,
            format!("{} missing: no Droiduin Hub", hub.display()),
        )
        .hint(reinstall());
    }
    let Some(data_home) = &ctx.data_home else {
        return new(
            Status::Warn,
            "neither XDG_DATA_HOME nor HOME is set: no desktop entry".into(),
        );
    };
    let entry = data_home.join("applications/droiduin-hub.desktop");
    if let Some(root) = prefix::system_install() {
        // The package's own entry, in the system's applications.
        let system = root.join("../../share/applications/droiduin-hub.desktop");
        if !system.is_file() {
            return new(
                Status::Warn,
                format!(
                    "{} missing: Droiduin Hub is not in the app menu",
                    system.display()
                ),
            )
            .hint(reinstall());
        }
        // Setup writes a per-user entry for a source install only.
        if entry.is_file() {
            return new(
                Status::Info,
                format!(
                    "{} (from a source install) comes before the package's entry in the app menu",
                    entry.display()
                ),
            )
            .hint(format!(
                "Delete {} to open the package's Hub from the menu",
                entry.display()
            ));
        }
        return new(
            Status::Ok,
            format!("{} with its desktop entry", hub.display()),
        );
    }
    let want = match desktop::launcher(&hub) {
        Ok(exec) => setup::hub_entry(&exec),
        Err(e) => return new(Status::Warn, e.to_string()),
    };
    let have = fs::read_to_string(&entry).ok();
    if have.as_deref() == Some(want.as_str()) {
        return new(
            Status::Ok,
            format!("{} with its desktop entry", hub.display()),
        );
    }
    let what = match have {
        None => "missing",
        Some(_) => "outdated",
    };
    let data_home = data_home.clone();
    new(
        Status::Warn,
        format!("desktop entry {} {what}", entry.display()),
    )
    .fix(move || {
        desktop::write_entry(&entry, &want)?;
        desktop::refresh(&data_home);
        Ok(format!("Wrote {}", entry.display()))
    })
}

/// The broker's systemd user units setup installs for the user's own prefix.
fn broker_units(ctx: &Context) -> Check {
    let new = |status, detail: String| {
        Check::new(
            "broker-units",
            Group::Install,
            "Broker units",
            status,
            detail,
        )
    };
    let on_demand = "apps start droiduin-system themselves";
    let bin = ctx.prefix.bin_dir();
    if !ctx.own_prefix {
        return new(
            Status::Info,
            format!("not used for a DROIDUIN_ROOT prefix: {on_demand}"),
        );
    }
    if !bin.join("droiduin-system").is_file() {
        return new(
            Status::Info,
            format!("{}/droiduin-system is not installed", bin.display()),
        );
    }
    let Some(dir) = setup::broker_units_dir() else {
        return new(Status::Info, format!("no config directory: {on_demand}"));
    };
    let stale: Vec<PathBuf> = setup::broker_unit_files(&bin)
        .into_iter()
        .map(|(name, text)| (dir.join(name), text))
        .filter(|(path, text)| fs::read_to_string(path).ok().as_deref() != Some(text.as_str()))
        .map(|(path, _)| path)
        .collect();
    if stale.is_empty() {
        return new(
            Status::Ok,
            format!("droiduin-system units in {}", dir.display()),
        );
    }
    if !ctx.prefix.root.is_dir() {
        // Before the first command, which sets the prefix up and writes them.
        return new(
            Status::Info,
            format!(
                "written to {} the first time you install or open an app",
                dir.display()
            ),
        );
    }
    // Setup writes them only for a systemd user instance.
    if !setup::has_systemd_user() {
        return new(
            Status::Info,
            format!("no systemd user instance: {on_demand}"),
        );
    }
    let names: Vec<String> = stale
        .iter()
        .map(|p| {
            p.file_name()
                .unwrap_or_default()
                .to_string_lossy()
                .into_owned()
        })
        .collect();
    new(
        Status::Warn,
        format!(
            "{} in {} missing or not for {}: {on_demand}",
            names.join(", "),
            dir.display(),
            bin.display()
        ),
    )
    .fix(move || {
        let written = setup::broker_units(&bin);
        match written.len() {
            3 => Ok(format!(
                "Wrote {} and enabled droiduin-system.socket",
                names.join(", ")
            )),
            _ => Err("the units were not written".into()),
        }
    })
}
