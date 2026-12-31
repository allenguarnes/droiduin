//! `droiduin doctor [--fix] [--json]`: diagnoses the installation and, with `--fix`, repairs
//! what Droiduin can rebuild by itself.
//!
//! Every check is a plain function returning a [`Check`]: a stable id (the hub's Diagnostics
//! page keys on it), its group, a status (`ok`, `info`, `warn`, `error`), what was found, what
//! the user can do, and, when Droiduin can repair it safely, a fix. Checks only read: no
//! broker, app or JVM is started, and no D-Bus service is activated. The groups:
//! - `host.rs`: the machine and session (required: platform, Wayland, the JDK; optional:
//!   the GPU and its drivers, FFmpeg, FDK AAC, PipeWire, libpulse, user namespaces, the
//!   sandbox, the display's security context, the keyring, the location service);
//! - `security.rs`: Polkit and the fingerprint service behind apps' authentication prompts,
//!   how apps' Android Keystores are kept (optional), and the apps with Full access (apps);
//! - `installation.rs`: the prefix, its framework and binaries (required), and what setup
//!   puts on the desktop and in systemd (install);
//! - `shadowing.rs`: for a system installation, a source install in the prefix that shadows
//!   it (part of `installation.rs`'s Installations check);
//! - `components.rs`: the hub's components (CEF, the natural voices, microG, ARM
//!   translation), installed or not, broken installs, and system libraries the WebView needs
//!   that aren't found; doctor never installs them (the hub's Components page does);
//! - `apps.rs`: installed apps' files, desktop entries and caches, and data
//!   left by uninstalled apps (reported, never deleted).
//!
//! `--fix` applies the fixes of the checks that have one, then runs every check again and
//! reports that second run, each fixed check with what was done (`fixed`). Fixes touch only
//! what Droiduin regenerates: desktop entries it wrote, stale caches, missing prefix
//! directories, the broker's systemd units; and, from a system installation, the programs and
//! Hub entry of a source install that shadows it. Never app data or logs, never downloads,
//! never processes, never desktop settings.
//!
//! Output: one line per check under group headings and a summary, or with `--json` a single
//! JSON object (`version`, `checks`). The exit status is 1 when a check is an `error`.

mod apps;
mod components;
mod host;
mod installation;
mod security;
mod shadowing;

use std::{
    collections::HashMap,
    fmt::Write as _,
    io::{self, Write as _},
    path::PathBuf,
    process::exit,
};

use prefix::Prefix;
use serde_json::{Map, Value, json};

use crate::{Result, VERSION, desktop};

const USAGE: &str = "usage: droiduin doctor [--fix] [--json]";

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) enum Status {
    Ok,
    Info,
    Warn,
    Error,
}

impl Status {
    fn name(self) -> &'static str {
        match self {
            Status::Ok => "ok",
            Status::Info => "info",
            Status::Warn => "warn",
            Status::Error => "error",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Group {
    Required,
    Optional,
    Install,
    Components,
    Apps,
}

impl Group {
    const ALL: [Group; 5] = [
        Group::Required,
        Group::Optional,
        Group::Install,
        Group::Components,
        Group::Apps,
    ];

    fn name(self) -> &'static str {
        match self {
            Group::Required => "required",
            Group::Optional => "optional",
            Group::Install => "install",
            Group::Components => "components",
            Group::Apps => "apps",
        }
    }

    fn heading(self) -> &'static str {
        match self {
            Group::Required => "Required",
            Group::Optional => "Optional",
            Group::Install => "Install",
            Group::Components => "Components",
            Group::Apps => "Apps",
        }
    }
}

/// A repair: what was done, or why it failed.
type Fix = Box<dyn FnOnce() -> Result<String>>;

/// One check's result.
pub(crate) struct Check {
    id: &'static str,
    group: Group,
    title: &'static str,
    status: Status,
    detail: String,
    hint: Option<String>,
    /// The hub component the check is about: `cef`, `natural`, `microg` or `arm`.
    component: Option<&'static str>,
    fix: Option<Fix>,
    /// After `--fix`: what the fix did.
    fixed: Option<String>,
}

impl Check {
    fn new(
        id: &'static str,
        group: Group,
        title: &'static str,
        status: Status,
        detail: impl Into<String>,
    ) -> Check {
        Check {
            id,
            group,
            title,
            status,
            detail: detail.into(),
            hint: None,
            component: None,
            fix: None,
            fixed: None,
        }
    }

    fn hint(mut self, hint: impl Into<String>) -> Check {
        self.hint = Some(hint.into());
        self
    }

    fn fix(mut self, fix: impl FnOnce() -> Result<String> + 'static) -> Check {
        self.fix = Some(Box::new(fix));
        self
    }

    fn component(mut self, component: &'static str) -> Check {
        self.component = Some(component);
        self
    }
}

/// What the checks look at.
pub(crate) struct Context {
    prefix: Prefix,
    /// `$XDG_DATA_HOME` (desktop entries and icons), if it can be found.
    data_home: Option<PathBuf>,
    /// Whether the prefix is the user's own (no `DROIDUIN_ROOT`): only then does setup
    /// install the broker's systemd units.
    own_prefix: bool,
}

impl Context {
    fn from_env() -> Result<Context> {
        Ok(Context {
            prefix: Prefix::from_env()?,
            data_home: desktop::data_home().ok(),
            own_prefix: std::env::var_os("DROIDUIN_ROOT").is_none_or(|r| r.is_empty()),
        })
    }
}

pub fn run(args: &[String]) -> Result<()> {
    let (mut fix, mut json) = (false, false);
    for arg in args {
        match arg.as_str() {
            "--fix" => fix = true,
            "--json" => json = true,
            _ => return Err(USAGE.into()),
        }
    }
    let ctx = Context::from_env()?;
    let checks = diagnose(&ctx, fix, all);
    let mut out = io::stdout().lock();
    match json {
        true => writeln!(out, "{}", to_json(&checks))?,
        false => out.write_all(to_text(&checks).as_bytes())?,
    }
    out.flush()?;
    if checks.iter().any(|c| c.status == Status::Error) {
        exit(1);
    }
    Ok(())
}

/// Runs the checks (`all`); with `fix`, applies the fixes found and runs them again, the
/// second run carrying what each fix did.
fn diagnose(ctx: &Context, fix: bool, all: fn(&Context) -> Vec<Check>) -> Vec<Check> {
    let checks = all(ctx);
    if !fix {
        return checks;
    }
    let mut fixed = HashMap::new();
    for check in checks {
        if let Some(f) = check.fix {
            let what = f().unwrap_or_else(|e| {
                eprintln!("droiduin: doctor: {}: {e}", check.id);
                format!("Could not fix: {e}")
            });
            fixed.insert(check.id, what);
        }
    }
    let mut checks = all(ctx);
    for check in &mut checks {
        check.fixed = fixed.remove(check.id);
    }
    checks
}

fn all(ctx: &Context) -> Vec<Check> {
    let mut checks = host::required();
    checks.extend(installation::required(ctx));
    checks.extend(host::optional(ctx));
    checks.extend(security::optional(ctx));
    checks.extend(installation::install(ctx));
    checks.extend(components::checks(ctx));
    checks.extend(apps::checks(ctx));
    checks.push(security::full_access(ctx));
    checks
}

fn to_json(checks: &[Check]) -> String {
    let checks: Vec<Value> = checks
        .iter()
        .map(|c| {
            let mut o = Map::new();
            o.insert("id".into(), c.id.into());
            o.insert("group".into(), c.group.name().into());
            o.insert("title".into(), c.title.into());
            o.insert("status".into(), c.status.name().into());
            o.insert("detail".into(), c.detail.as_str().into());
            o.insert("hint".into(), c.hint.as_deref().into());
            o.insert("fixable".into(), c.fix.is_some().into());
            o.insert("fixed".into(), c.fixed.as_deref().into());
            o.insert("component".into(), c.component.into());
            Value::Object(o)
        })
        .collect();
    json!({ "version": VERSION, "checks": checks }).to_string()
}

fn to_text(checks: &[Check]) -> String {
    let mut out = String::new();
    let width = checks.iter().map(|c| c.title.len()).max().unwrap_or(0);
    for group in Group::ALL {
        let mut in_group = checks.iter().filter(|c| c.group == group).peekable();
        if in_group.peek().is_none() {
            continue;
        }
        let _ = writeln!(out, "{}", group.heading());
        for c in in_group {
            let _ = write!(
                out,
                "  {:<6} {:<width$} {}",
                c.status.name(),
                c.title,
                c.detail
            );
            if let Some(hint) = &c.hint {
                let _ = write!(out, ". {hint}");
            }
            out.push('\n');
            if let Some(fixed) = &c.fixed {
                let _ = writeln!(out, "  {:<6} {:<width$} {fixed}", "", "");
            }
        }
    }
    let count = |s| checks.iter().filter(|c| c.status == s).count();
    let (problems, warnings) = (count(Status::Error), count(Status::Warn));
    let fixable = checks.iter().filter(|c| c.fix.is_some()).count();
    let plural = |n: usize, one: &str, many: &str| match n {
        1 => format!("1 {one}"),
        n => format!("{n} {many}"),
    };
    let mut summary = match (problems, warnings) {
        (0, 0) => "No problems found".to_owned(),
        (p, 0) => plural(p, "problem", "problems"),
        (0, w) => plural(w, "warning", "warnings"),
        (p, w) => format!(
            "{}, {}",
            plural(p, "problem", "problems"),
            plural(w, "warning", "warnings")
        ),
    };
    if fixable > 0 {
        let _ = write!(
            summary,
            "; {fixable} can be fixed with `droiduin doctor --fix`"
        );
    }
    let _ = writeln!(out, "\n{summary}");
    out
}

use prefix::size_text as size;

/// Up to the first few of `items`, comma-separated, with how many more there are.
fn list(items: &[String]) -> String {
    const SHOWN: usize = 5;
    let mut out = items
        .iter()
        .take(SHOWN)
        .cloned()
        .collect::<Vec<_>>()
        .join(", ");
    if items.len() > SHOWN {
        let _ = write!(out, " and {} more", items.len() - SHOWN);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn check(id: &'static str, status: Status) -> Check {
        Check::new(id, Group::Apps, "Title", status, "detail")
    }

    #[test]
    fn json_has_the_contract_fields() {
        let mut fixed = check("a", Status::Warn).hint("do this");
        fixed.fixed = Some("did it".into());
        let checks = [
            fixed,
            check("b", Status::Ok).component("cef"),
            check("c", Status::Info).fix(|| Ok(String::new())),
        ];
        let v: Value = serde_json::from_str(&to_json(&checks)).unwrap();
        assert_eq!(v["version"], VERSION);
        let a = &v["checks"][0];
        let keys: Vec<&str> = a.as_object().unwrap().keys().map(String::as_str).collect();
        let mut want = [
            "id",
            "group",
            "title",
            "status",
            "detail",
            "hint",
            "fixable",
            "fixed",
            "component",
        ];
        want.sort();
        let mut keys = keys;
        keys.sort();
        assert_eq!(keys, want);
        assert_eq!(a["group"], "apps");
        assert_eq!(a["status"], "warn");
        assert_eq!(a["hint"], "do this");
        assert_eq!(a["fixed"], "did it");
        assert_eq!(a["fixable"], false);
        assert_eq!(v["checks"][1]["hint"], Value::Null);
        assert_eq!(v["checks"][1]["fixed"], Value::Null);
        assert_eq!(v["checks"][1]["component"], "cef");
        assert_eq!(v["checks"][2]["fixable"], true);
    }

    #[test]
    fn text_groups_and_summarizes() {
        let mut checks = vec![
            Check::new("x", Group::Required, "Java", Status::Error, "none"),
            check("y", Status::Warn).fix(|| Ok(String::new())),
            check("z", Status::Warn),
        ];
        checks[0].hint = Some("Install a JDK".into());
        let text = to_text(&checks);
        assert!(text.starts_with("Required\n  error  Java "), "{text}");
        assert!(text.contains("none. Install a JDK\n"), "{text}");
        assert!(text.contains("\nApps\n"), "{text}");
        assert!(!text.contains("Optional"), "{text}");
        assert!(
            text.ends_with(
                "\n1 problem, 2 warnings; 1 can be fixed with `droiduin doctor --fix`\n"
            ),
            "{text}"
        );
        assert!(to_text(&[check("o", Status::Ok)]).ends_with("\nNo problems found\n"));
    }

    #[test]
    fn fix_runs_then_checks_again() {
        // Under target/, never /tmp.
        let root = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/doctor-tests/diagnose-{}",
            std::process::id()
        ));
        let _ = std::fs::remove_dir_all(&root);
        std::fs::create_dir_all(&root).unwrap();
        let ctx = Context {
            prefix: Prefix { root: root.clone() },
            data_home: Some(root.join("share")),
            own_prefix: false,
        };
        // A missing data dir is recreated, and the second run says so. (Not every check: the
        // host's would ask the session bus.)
        let checks = diagnose(&ctx, true, installation::required);
        let prefix = checks.iter().find(|c| c.id == "prefix").unwrap();
        assert_eq!(prefix.status, Status::Ok, "{}", prefix.detail);
        assert!(prefix.fixed.as_deref().unwrap().contains("data/app"));
        assert!(root.join("data/app").is_dir() && root.join("log").is_dir());
        std::fs::remove_dir_all(root).unwrap();
    }
}
