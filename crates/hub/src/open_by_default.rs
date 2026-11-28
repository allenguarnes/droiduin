//! An app's "Open by default" section, as Android 12+'s Settings → Apps → <app> → Open by
//! default: its "Open supported links" switch, and the web domains it declares (App Links,
//! `system::domains`) with their verification state. A domain the app's site doesn't verify
//! can be chosen for it by the user, one app at a time: choosing it takes it from the app
//! that had it (`settings::Permissions::choose_link_host`), and a domain another app is
//! verified for can't be chosen, as Android's "Supported links" dialog says ("Opens in
//! <app>") and disables it. "Check again" asks the sites again (`droiduin verify-links`).
//!
//! The states come from the app dirs' `domains` files and the choices from
//! `permissions.toml`, the files `droiduin-system` reads for each web link, so a change
//! applies from the next link, the app running or not.
//!
//! Spec: AOSP `packages/apps/Settings/src/com/android/settings/applications/intentpicker/`
//! (`AppLaunchSettings`, `SupportedLinkWrapper`).
//!
//! It also has the app's "Open supported files" switch: whether its desktop entry lists the
//! file types it opens, so the desktop can offer it for them (`droiduin open-files`, which
//! keeps the choice in `permissions.toml`; unset, it is on only while no other program on
//! the desktop opens any of them).

use std::process::{Command, Stdio};

use gpui::{App, ClickEvent, Entity, ParentElement as _, SharedString, Window};
use gpui_component::{
    Disableable as _, IconName, Sizable as _, button::Button, checkbox::Checkbox, switch::Switch,
    tag::Tag,
};
use prefix::{Prefix, packages::Package};
use system::domains::{self, Domains, State};

use crate::{
    prefs::Prefs,
    ui::{self, Card, Row},
};

/// The domain states of the open app and of the other installed apps, read when its page
/// opens and after a check.
#[derive(Default)]
pub struct Links {
    own: Domains,
    /// The other apps, in install order (one the user chose for a domain may verify none).
    others: Vec<(String, Domains)>,
}

impl Links {
    /// Reads `package`'s domains and those of the rest of `packages`.
    pub fn read(prefix: &Prefix, package: &str, packages: &[Package]) -> Links {
        let mut sorted: Vec<&Package> = packages.iter().filter(|p| p.name != package).collect();
        sorted.sort_by_key(|p| p.install_time_ms);
        Links {
            own: Domains::read(&prefix.app_dir(package)),
            others: sorted
                .into_iter()
                .map(|p| (p.name.clone(), Domains::read(&prefix.app_dir(&p.name))))
                .collect(),
        }
    }
}

/// The file types the open app opens and whether its desktop entry lists them, read when
/// its page opens and after a change.
#[derive(Debug, Default, PartialEq)]
pub struct Files {
    on: bool,
    types: Vec<String>,
}

impl Files {
    /// `package`'s, from `droiduin open-files`, which with `set` stores the user's choice and
    /// rewrites the entry first; none when it fails.
    pub fn read(package: &str, set: Option<bool>) -> Files {
        let mut cmd = Command::new(crate::paths::droiduin());
        cmd.args(["open-files", package]);
        if let Some(on) = set {
            cmd.arg(if on { "on" } else { "off" });
        }
        match cmd.stdin(Stdio::null()).stderr(Stdio::null()).output() {
            Ok(out) if out.status.success() => Files::parse(&String::from_utf8_lossy(&out.stdout)),
            Ok(out) => {
                eprintln!("hub: {package}: open files: {}", out.status);
                Files::default()
            }
            Err(e) => {
                eprintln!("hub: {package}: open files: {e}");
                Files::default()
            }
        }
    }

    fn parse(text: &str) -> Files {
        let mut lines = text.lines();
        Files {
            on: lines.next() == Some("on"),
            types: lines.filter(|l| !l.is_empty()).map(str::to_owned).collect(),
        }
    }

    /// The types for a row's description: the first few, then how many more.
    fn shown(&self) -> String {
        const SHOWN: usize = 4;
        let mut text = self.types[..self.types.len().min(SHOWN)].join(", ");
        if self.types.len() > SHOWN {
            text.push_str(&format!(" and {} more", self.types.len() - SHOWN));
        }
        text
    }
}

/// Another app that opens a domain's links.
#[derive(Debug, PartialEq)]
struct Owner {
    package: String,
    /// Its site names it: the user can't take the domain from it.
    verified: bool,
}

/// One of the app's domains as its page shows it.
#[derive(Debug, PartialEq)]
struct Host {
    host: String,
    state: State,
    /// The user chose this app for it.
    chosen: bool,
    /// The app that opens it now instead, if one does: of the other apps approved for it,
    /// a verified one before a chosen one, the last installed of those.
    owner: Option<Owner>,
}

/// The rows of `package`'s domains, from `links` and the user's choices `perms`.
fn hosts(package: &str, links: &Links, perms: &settings::Permissions) -> Vec<Host> {
    let chosen = perms.link_handling(package).1;
    links
        .own
        .entries
        .iter()
        .map(|e| {
            let mut owner: Option<(u8, &str)> = None;
            for (other, states) in &links.others {
                let (allowed, picked) = perms.link_handling(other);
                let level = domains::approval(states, allowed, picked, &e.host);
                if level > 0 && owner.is_none_or(|(l, _)| level >= l) {
                    owner = Some((level, other));
                }
            }
            Host {
                host: e.host.clone(),
                state: e.state,
                chosen: chosen.contains(&e.host),
                owner: owner.map(|(level, package)| Owner {
                    package: package.to_owned(),
                    verified: level == domains::VERIFIED,
                }),
            }
        })
        .collect()
}

/// What a domain's row says, with `label` naming its owner.
fn note(h: &Host, label: impl Fn(&str) -> String) -> String {
    let state = match h.state {
        State::Verified => return "Verified: the site names this app.".into(),
        State::Pending => "Not verified: the site hasn't answered yet.",
        State::Unverified => "Not verified: the site doesn't name this app.",
    };
    match &h.owner {
        Some(o) if o.verified => {
            format!("{state} Opens in {}, verified for it.", label(&o.package))
        }
        Some(o) => format!("{state} Opens in {}.", label(&o.package)),
        None => state.to_owned(),
    }
}

/// `package`'s "Open supported files" row; nothing when it opens no file types. `on_change`
/// runs when the switch changes.
fn files_row(
    package: &str,
    files: &Files,
    on_change: impl Fn(&bool, &mut Window, &mut App) + 'static,
) -> Option<Row> {
    if files.types.is_empty() {
        return None;
    }
    const OPEN: &str = "Open supported files";
    let description = match files.on {
        true => format!(
            "Your desktop can offer it for {}; files still open in the app you choose there.",
            files.shown()
        ),
        false => format!("Your desktop doesn't offer it for {}.", files.shown()),
    };
    Some(
        Row::new(OPEN).description(description).control(
            Switch::new(SharedString::from(format!("open-files-{package}")))
                .checked(files.on)
                .accessibility_label(OPEN)
                .on_click(on_change),
        ),
    )
}

/// `package`'s Open by default section; nothing when it declares no web domains and opens
/// no file types. `on_check` runs "Check again", `on_files` changes "Open supported files".
#[allow(clippy::too_many_arguments)]
pub fn section(
    prefs: &Entity<Prefs>,
    package: &str,
    links: &Links,
    files: &Files,
    packages: &[Package],
    on_check: impl Fn(&ClickEvent, &mut Window, &mut App) + 'static,
    on_files: impl Fn(&bool, &mut Window, &mut App) + 'static,
    cx: &App,
) -> Option<gpui::Div> {
    let files_row = files_row(package, files, on_files);
    if links.own.entries.is_empty() {
        return files_row.map(|row| {
            ui::section(
                "Open by default",
                "Files from your desktop's file manager and other programs.",
                cx,
            )
            .child(Card::new().child(row))
        });
    }
    const OPEN: &str = "Open supported links";
    let perms = prefs.read(cx).permissions();
    let open = perms.link_handling(package).0;
    let label = |name: &str| {
        packages
            .iter()
            .find(|p| p.name == name)
            .map_or_else(|| name.to_owned(), |p| p.label.clone())
    };
    let rows = hosts(package, links, perms).into_iter().map(|h| {
        let row = Row::new(h.host.clone()).description(note(&h, label));
        if h.state == State::Verified {
            return row.control(Tag::success().small().child("Verified"));
        }
        let (prefs, owned, host) = (prefs.clone(), package.to_owned(), h.host.clone());
        row.control(
            Checkbox::new(SharedString::from(format!(
                "link-host-{package}-{}",
                h.host
            )))
            .label("Open in this app")
            .checked(h.chosen)
            .disabled(!open || h.owner.as_ref().is_some_and(|o| o.verified))
            .on_click(move |chosen: &bool, _: &mut Window, cx: &mut App| {
                let chosen = *chosen;
                prefs.update(cx, |p, cx| {
                    p.edit_permissions(cx, |ps| {
                        let taken = ps.choose_link_host(&owned, &host, chosen);
                        eprintln!(
                            "hub: {owned} link host {host} = {chosen} (taken from {taken:?})"
                        );
                    })
                });
            }),
        )
    });
    let (prefs, owned) = (prefs.clone(), package.to_owned());
    let switch = Row::new(OPEN)
        .description(match open {
            true => "In the app: links to the domains below that it may open.",
            false => "In your browser: the app opens no web links of other apps.",
        })
        .control(
            Switch::new(SharedString::from(format!("open-links-{package}")))
                .checked(open)
                .accessibility_label(OPEN)
                .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
                    let on = *on;
                    eprintln!("hub: {owned} open supported links = {on}");
                    prefs.update(cx, |p, cx| {
                        p.edit_permissions(cx, |ps| ps.set_open_links(&owned, on))
                    });
                }),
        );
    let check = Row::new("Check again")
        .description("Asks the sites again whether they name this app.")
        .control(
            Button::new(SharedString::from(format!("check-links-{package}")))
                .icon(IconName::Redo)
                .label("Check again")
                .small()
                .outline()
                .on_click(on_check),
        );
    Some(
        ui::section(
            "Open by default",
            "Web links from other apps. A site can verify that this app may open its links; \
             you can also choose it for a domain no app is verified for.",
            cx,
        )
        .child(
            Card::new()
                .child(switch)
                .children(rows)
                .child(check)
                .children(files_row),
        ),
    )
}

/// Makes all of `app_dir`'s domains due for a check, so `droiduin verify-links` asks every
/// site again rather than only those due.
pub fn make_due(app_dir: &std::path::Path) -> std::io::Result<()> {
    let mut states = Domains::read(app_dir);
    for e in &mut states.entries {
        e.next = 0;
    }
    states.write(app_dir)
}

#[cfg(test)]
mod tests {
    use super::*;
    use system::domains::Answer;

    fn states(hosts: &[(&str, Answer)]) -> Domains {
        let mut d = Domains::new(hosts.iter().map(|(h, _)| h.to_string()));
        for (h, a) in hosts {
            d.record(h, *a, 1);
        }
        d
    }

    #[test]
    fn hosts_show_state_choice_and_owner() {
        let links = Links {
            own: states(&[
                ("v.example", Answer::Yes),
                ("u.example", Answer::No),
                ("p.example", Answer::None),
                ("w.example", Answer::No),
            ]),
            others: vec![
                ("old".into(), states(&[("w.example", Answer::Yes)])),
                ("other".into(), Domains::default()),
                ("off".into(), states(&[("p.example", Answer::Yes)])),
            ],
        };
        let mut perms = settings::Permissions::default();
        perms.choose_link_host("other", "u.example", true);
        perms.choose_link_host("other", "w.example", true);
        perms.choose_link_host("me", "p.example", true);
        perms.set_open_links("off", false);
        let got = hosts("me", &links, &perms);
        let owner = |package: &str, verified| {
            Some(Owner {
                package: package.into(),
                verified,
            })
        };
        let host = |host: &str, state, chosen, owner| Host {
            host: host.into(),
            state,
            chosen,
            owner,
        };
        assert_eq!(
            got,
            [
                host("v.example", State::Verified, false, None),
                host("u.example", State::Unverified, false, owner("other", false)),
                // An app whose links are off opens none.
                host("p.example", State::Pending, true, None),
                // Verified beats chosen.
                host("w.example", State::Unverified, false, owner("old", true)),
            ]
        );
        let label = |p: &str| p.to_uppercase();
        assert_eq!(note(&got[0], label), "Verified: the site names this app.");
        assert_eq!(
            note(&got[1], label),
            "Not verified: the site doesn't name this app. Opens in OTHER."
        );
        assert_eq!(
            note(&got[2], label),
            "Not verified: the site hasn't answered yet."
        );
        assert!(note(&got[3], label).ends_with("Opens in OLD, verified for it."));
    }

    #[test]
    fn files_parse_and_show() {
        assert_eq!(Files::parse(""), Files::default());
        let files = Files::parse("on\na/1\na/2\na/3\na/4\na/5\na/6\n");
        assert!(files.on);
        assert_eq!(files.shown(), "a/1, a/2, a/3, a/4 and 2 more");
        let files = Files::parse("off\ntext/plain\n");
        assert!(!files.on);
        assert_eq!(files.shown(), "text/plain");
    }

    #[test]
    fn make_due_marks_every_domain() {
        let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join(format!("../../target/hub-tests/due-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        states(&[("a.example", Answer::Yes), ("b.example", Answer::No)])
            .write(&dir)
            .unwrap();
        make_due(&dir).unwrap();
        assert_eq!(Domains::read(&dir).due(0).count(), 2);
        std::fs::remove_dir_all(&dir).unwrap();
    }
}
