//! Doctor's checks of the hub's components: the WebView (CEF), the natural voices (Kokoro),
//! microG and ARM translation (the arm64 bridge), installed or not, and installs with parts
//! missing; the system libraries an installed WebView needs; and ARM translation turned on
//! without its component. Doctor never installs or repairs them: the hub's Components page
//! manages them, which every hint points to.

use std::{
    fs,
    path::Path,
    process::{Command, Stdio},
};

use prefix::{components::Component, microg, packages::Package};

use super::{Check, Context, Group, Status};

const HUB: &str = "Install it again on the Hub's Components page";

/// The natural voices' component dir in the prefix (`speech::engine::kokoro::component`,
/// which droiduin builds without).
const KOKORO_DIR: &str = "components/speech/kokoro";

pub(super) fn checks(ctx: &Context) -> Vec<Check> {
    let installed = prefix::packages::read(&ctx.prefix.packages_list()).unwrap_or_default();
    let arm = crate::arm64_bridge::switch_on(&ctx.prefix, None);
    let mut checks = vec![cef(ctx)];
    checks.extend(cef_libraries(ctx));
    checks.extend([
        natural_voices(ctx),
        microg(&installed),
        arm_translation(arm, active(&ctx.prefix.arm64_bridge())),
    ]);
    checks
}

fn new(
    id: &'static str,
    title: &'static str,
    component: &'static str,
    status: Status,
    detail: String,
) -> Check {
    Check::new(id, Group::Components, title, status, detail).component(component)
}

/// A component's active version, `Err` with what is wrong when `current` names a version
/// that is not there, `Ok(None)` when it is not installed.
fn active(c: &Component) -> Result<Option<String>, String> {
    if let Some(version) = c.current() {
        return Ok(Some(version));
    }
    match fs::read_to_string(c.dir.join("current")) {
        Ok(v) => Err(format!("its version {} is missing", v.trim())),
        Err(_) => Ok(None),
    }
}

/// The check of a component with files in `dir` the runtime needs (`needed`, relative to the
/// active version's dir) and helper binaries in the prefix's `bin/` (`helpers`).
fn component(
    ctx: &Context,
    (id, title, name): (&'static str, &'static str, &'static str),
    c: &Component,
    needed: &[&str],
    helpers: &[&str],
    not_installed: &str,
) -> Check {
    let version = match active(c) {
        Ok(Some(v)) => v,
        Ok(None) => {
            return new(
                id,
                title,
                name,
                Status::Info,
                format!("not installed: {not_installed}"),
            )
            .hint("Install it on the Hub's Components page");
        }
        Err(e) => return new(id, title, name, Status::Warn, format!("broken: {e}")).hint(HUB),
    };
    let dir = c.version_dir(&version);
    let bin = ctx.prefix.bin_dir();
    let missing: Vec<String> = needed
        .iter()
        .filter(|f| !dir.join(f).exists())
        .map(|f| f.to_string())
        .chain(
            helpers
                .iter()
                .filter(|h| !bin.join(h).is_file())
                .map(|h| bin.join(h).display().to_string()),
        )
        .collect();
    if !missing.is_empty() {
        return new(
            id,
            title,
            name,
            Status::Warn,
            format!("{version} broken: {} missing", missing.join(", ")),
        )
        .hint(HUB);
    }
    new(id, title, name, Status::Ok, format!("{version} installed"))
}

fn cef(ctx: &Context) -> Check {
    component(
        ctx,
        ("cef", "WebView", "cef"),
        &ctx.prefix.cef(),
        &["libcef.so"],
        &["droiduin-webview"],
        "apps' web views stay blank",
    )
}

/// The shared libraries the installed WebView's `libcef.so` and the `droiduin-webview` helper
/// need, directly or through each other, that the system's dynamic loader can't find; `None`
/// when the WebView or either file is not installed (the WebView's check says so).
///
/// The loader resolves them, through the system's `ldd`: that follows `RUNPATH` (`$ORIGIN`,
/// which `libcef.so` has), `LD_LIBRARY_PATH`, `ld.so.cache` and the default dirs, and every
/// library's own needs, as loading does, without running the files' code here. The crate's
/// ELF reader would give the direct `DT_NEEDED` entries only, with that search and
/// `ld.so.cache`'s format still to write.
fn cef_libraries(ctx: &Context) -> Option<Check> {
    let cef = ctx.prefix.cef();
    let version = active(&cef).ok().flatten()?;
    let files = [
        cef.version_dir(&version).join("libcef.so"),
        ctx.prefix.bin_dir().join("droiduin-webview"),
    ];
    if !files.iter().all(|f| f.is_file()) {
        return None;
    }
    let out = Command::new("ldd")
        .args(&files)
        .stdin(Stdio::null())
        .stderr(Stdio::null())
        .output();
    let out = match out {
        Ok(out) => String::from_utf8_lossy(&out.stdout).into_owned(),
        Err(e) => format!("ldd: {e}"),
    };
    Some(libraries(&out))
}

/// The check of what `ldd` printed (`out`): the libraries it found none of (`<soname> =>
/// not found`), each named once.
fn libraries(out: &str) -> Check {
    // No component: the Hub would offer its Components page, and installing the WebView
    // again brings none of these.
    let new = |status, detail: String| {
        Check::new(
            "cef-libraries",
            Group::Components,
            "WebView libraries",
            status,
            detail,
        )
    };
    let mut missing: Vec<&str> = out
        .lines()
        .filter_map(|l| l.trim().strip_suffix("=> not found"))
        .map(str::trim)
        .collect();
    missing.sort_unstable();
    missing.dedup();
    if missing.is_empty() {
        return match out.contains("=>") {
            true => new(Status::Ok, "every system library it needs is found".into()),
            false => new(
                Status::Info,
                format!(
                    "not checked: ldd listed nothing ({})",
                    out.lines().next().unwrap_or("no output").trim()
                ),
            ),
        };
    }
    let first = missing[0];
    new(
        Status::Warn,
        format!(
            "{} not found: apps' web views stay blank",
            missing.join(", ")
        ),
    )
    .hint(format!(
        "Install the packages that provide them from your distribution (to find one: \
         `apt-file search {first}`, `dnf provides '*/{first}'` or `pacman -F {first}`)"
    ))
}

fn natural_voices(ctx: &Context) -> Check {
    component(
        ctx,
        ("natural-voices", "Natural voices", "natural"),
        &Component::new(ctx.prefix.root.join(KOKORO_DIR)),
        &[],
        &[speech::connect::BINARY],
        "text-to-speech uses the system's voices (Speech Dispatcher), if any",
    )
}

/// microG's packages, installed from the hub (`microg::INSTALLER`), with their APKs.
fn microg(installed: &[Package]) -> Check {
    let (id, title, name) = ("microg", "microG", "microg");
    let ours: Vec<&Package> = installed
        .iter()
        .filter(|p| microg::PACKAGES.contains(&p.name.as_str()))
        .collect();
    if ours.is_empty() {
        return new(
            id,
            title,
            name,
            Status::Info,
            "not installed: apps that need Google Play services miss them".into(),
        )
        .hint("Install it on the Hub's Components page");
    }
    let mut broken: Vec<String> = microg::PACKAGES
        .iter()
        .filter(|p| !ours.iter().any(|o| o.name == **p))
        .map(|p| format!("{p} not installed"))
        .collect();
    broken.extend(
        ours.iter()
            .filter(|p| !Path::new(&p.apk).is_file())
            .map(|p| format!("{} missing", p.apk)),
    );
    if !broken.is_empty() {
        return new(
            id,
            title,
            name,
            Status::Warn,
            format!("broken: {}", broken.join(", ")),
        )
        .hint(HUB);
    }
    let version = &ours[0].version_name;
    new(id, title, name, Status::Ok, format!("{version} installed"))
}

/// ARM translation's component (`version`, as [`active`] gives it) and its switch (`on`).
fn arm_translation(on: bool, version: Result<Option<String>, String>) -> Check {
    let (id, title, name) = ("arm-translation", "ARM translation", "arm");
    const GET: &str = "Build or install it on the Hub's Components page (ARM translation), or \
        run `droiduin component build arm64-bridge`";
    match (version, on) {
        (Ok(Some(v)), true) => new(id, title, name, Status::Ok, format!("{v} installed, on")),
        (Ok(Some(v)), false) => new(
            id,
            title,
            name,
            Status::Info,
            format!("{v} installed, off (Hub: Developer → Experimental)"),
        ),
        (Ok(None), true) => new(
            id,
            title,
            name,
            Status::Warn,
            "ARM translation is on but its component isn't installed: apps built only for ARM \
             phones don't install or start"
                .into(),
        )
        .hint(GET),
        (Ok(None), false) => new(
            id,
            title,
            name,
            Status::Info,
            "off, not installed: apps built only for ARM phones don't install".into(),
        ),
        (Err(e), _) => new(id, title, name, Status::Warn, format!("broken: {e}")).hint(GET),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn libraries_ldd_did_not_find_are_named() {
        let out = "/c/libcef.so:\n\tlibc.so.6 => /usr/lib/libc.so.6 (0x7f00)\n\
                   \tlibcups.so.2 => not found\n\tlibatk-1.0.so.0 => not found\n\
                   /bin/droiduin-webview:\n\tlibcups.so.2 => not found\n";
        let c = libraries(out);
        assert_eq!(c.status, Status::Warn);
        assert_eq!(
            c.detail,
            "libatk-1.0.so.0, libcups.so.2 not found: apps' web views stay blank"
        );
        assert!(c.hint.unwrap().contains("pacman -F libatk-1.0.so.0"));
        assert_eq!(c.component, None);
        let found = libraries("\tlibc.so.6 => /usr/lib/libc.so.6 (0x7f00)\n");
        assert_eq!(found.status, Status::Ok);
        assert_eq!(libraries("ldd: No such file").status, Status::Info);
    }

    #[test]
    fn arm_translation_on_without_its_component_warns() {
        let c = arm_translation(true, Ok(None));
        assert_eq!(c.status, Status::Warn);
        assert!(
            c.detail
                .starts_with("ARM translation is on but its component isn't installed")
        );
        assert!(
            c.hint
                .unwrap()
                .contains("droiduin component build arm64-bridge")
        );
        assert_eq!(c.component, Some("arm"));
        assert_eq!(arm_translation(false, Ok(None)).status, Status::Info);
        assert_eq!(
            arm_translation(true, Ok(Some("1.0".into()))).status,
            Status::Ok
        );
        assert_eq!(
            arm_translation(true, Err("gone".into())).status,
            Status::Warn
        );
    }
}
