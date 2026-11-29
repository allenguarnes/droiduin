//! Doctor's checks of the hub's components: the WebView (CEF), the natural voices (Kokoro) and
//! microG, installed or not, and installs with parts missing. Doctor never installs or
//! repairs them: the hub's Components page manages them, which every hint points to.

use std::{fs, path::Path};

use prefix::{components::Component, microg, packages::Package};

use super::{Check, Context, Group, Status};

const HUB: &str = "Install it again on the Hub's Components page";

/// The natural voices' component dir in the prefix (`speech::engine::kokoro::component`,
/// which droiduin builds without).
const KOKORO_DIR: &str = "components/speech/kokoro";

pub(super) fn checks(ctx: &Context) -> Vec<Check> {
    let installed = prefix::packages::read(&ctx.prefix.packages_list()).unwrap_or_default();
    vec![cef(ctx), natural_voices(ctx), microg(&installed)]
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
