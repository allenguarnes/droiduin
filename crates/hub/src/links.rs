//! Links between apps: the URL schemes an app opens (the `x-scheme-handler/` types
//! `droiduin install` put in its desktop entry), and which program the desktop opens such
//! links with. An app's page shows its schemes ([`app_links`]); the Links page
//! ([`LinksPage`]) shows the schemes more than one installed app claims. "Make default" sets
//! the desktop's default on the user's click only (`prefix::mimeapps`); installing never does.
//! The Links page also has who picks pictures and files for apps (`crate::pickers`).
//!
//! Whichever app's entry the desktop launches, a link reaches an app whose filters take its
//! whole address (`droiduin run` hands it on), so a default only decides among apps that
//! all take a link; a program that is not a Droiduin app gets every link of the scheme.

use std::fs;

use gpui::{
    App, Context, Entity, IntoElement, ParentElement as _, Render, SharedString, Styled as _,
    Window, prelude::FluentBuilder as _,
};
use gpui_component::{
    IconName, Selectable as _, Sizable as _,
    button::{Button, ButtonVariants as _},
    v_flex,
};
use prefix::{
    Prefix,
    mimeapps::{self, Dirs, desktop_id},
    packages::Package,
};

use crate::{
    paths, pickers,
    prefs::Prefs,
    ui::{self, AppIcon, Card, Page, Row},
};

/// The schemes `package`'s desktop entry claims; none without an entry.
fn schemes(package: &str) -> Vec<String> {
    fs::read_to_string(paths::desktop_entry(package))
        .map_or_else(|_| Vec::new(), |t| mimeapps::entry_schemes(&t))
}

/// Who opens `scheme` links: the default's desktop file id and name (an installed app's
/// label, else the entry's `Name=`, else the id), or None if the desktop has none set.
fn opener(dirs: &Dirs, scheme: &str, packages: &[Package]) -> Option<(String, String)> {
    let id = dirs.default_app(&mimeapps::scheme_type(scheme))?;
    let name = packages
        .iter()
        .find(|p| desktop_id(&p.name) == id)
        .map(|p| p.label.clone())
        .or_else(|| dirs.app_name(&id))
        .unwrap_or_else(|| id.clone());
    Some((id, name))
}

/// What the desktop does with `scheme` links, for a note.
fn opened_by(opener: &Option<(String, String)>, package: Option<&str>) -> String {
    match opener {
        Some((id, _)) if package.is_some_and(|p| desktop_id(p) == *id) => {
            "This app opens the ones several apps accept.".into()
        }
        Some((id, name)) if id.starts_with("droiduin-") => {
            format!("{name} opens the ones several apps accept.")
        }
        Some((_, name)) => format!("Opened by {name}."),
        None => {
            "No default set: of several apps that accept a link, your desktop picks one.".into()
        }
    }
}

/// "Default" (selected) when `package` opens `scheme` links, else "Make default", which
/// makes it the desktop's default.
fn make_default(scheme: &str, package: &str, is_default: bool) -> Button {
    let button = Button::new(SharedString::from(format!("link-{scheme}-{package}"))).small();
    match is_default {
        true => button
            .label("Default")
            .icon(IconName::Check)
            .primary()
            .selected(true),
        false => {
            let (scheme, id) = (scheme.to_owned(), desktop_id(package));
            button
                .label("Make default")
                .outline()
                .on_click(move |_, window, _| {
                    let dirs = Dirs::from_env();
                    match dirs.set_default(&mimeapps::scheme_type(&scheme), &id) {
                        Ok(()) => eprintln!("hub: links: {scheme} default set to {id}"),
                        Err(e) => eprintln!("hub: links: setting the {scheme} default failed: {e}"),
                    }
                    eprintln!(
                        "hub: links: {scheme} now opened by {:?}",
                        dirs.default_app(&mimeapps::scheme_type(&scheme))
                    );
                    window.refresh();
                })
        }
    }
}

/// `package`'s link schemes on its page, each with the desktop's default for it; nothing
/// when it claims none.
pub fn app_links(package: &str, packages: &[Package], cx: &App) -> Option<impl IntoElement> {
    let schemes = schemes(package);
    if schemes.is_empty() {
        return None;
    }
    let dirs = Dirs::from_env();
    let rows = schemes.iter().map(|scheme| {
        let opener = opener(&dirs, scheme, packages);
        let is_default = opener
            .as_ref()
            .is_some_and(|(id, _)| *id == desktop_id(package));
        Row::new(format!("{scheme}: links"))
            .description(opened_by(&opener, Some(package)))
            .control(make_default(scheme, package, is_default))
    });
    Some(
        ui::section(
            "Links",
            "Links this app can open, from other apps and your desktop. A link goes to the \
             app that accepts its address; the default opens it when several do.",
            cx,
        )
        .child(Card::new().children(rows)),
    )
}

/// The Links page: schemes more than one installed app claims, each with the desktop's
/// default and the apps to choose from.
pub struct LinksPage {
    prefix: Prefix,
    prefs: Entity<Prefs>,
}

impl LinksPage {
    pub fn new(prefix: Prefix, prefs: Entity<Prefs>, cx: &mut Context<Self>) -> LinksPage {
        cx.observe(&prefs, |_, _, cx| cx.notify()).detach();
        LinksPage { prefix, prefs }
    }
}

/// The schemes claimed by more than one of `packages`, sorted, each with its apps in list
/// order.
fn shared(
    packages: &[Package],
    schemes: impl Fn(&str) -> Vec<String>,
) -> Vec<(String, Vec<&Package>)> {
    let mut by_scheme: std::collections::BTreeMap<String, Vec<&Package>> = Default::default();
    for p in packages {
        for scheme in schemes(&p.name) {
            let apps = by_scheme.entry(scheme).or_default();
            if !apps.iter().any(|a| a.name == p.name) {
                apps.push(p);
            }
        }
    }
    by_scheme
        .into_iter()
        .filter(|(_, apps)| apps.len() > 1)
        .collect()
}

impl Render for LinksPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        // Read on each render (renders follow clicks and page switches), like the Privacy
        // page's package list.
        let packages = prefix::packages::read(&self.prefix.packages_list()).unwrap_or_default();
        let dirs = Dirs::from_env();
        let cards: Vec<_> = shared(&packages, schemes)
            .into_iter()
            .map(|(scheme, apps)| {
                let opener = opener(&dirs, &scheme, &packages);
                let rows = apps.into_iter().map(|p| {
                    let is_default = opener
                        .as_ref()
                        .is_some_and(|(id, _)| *id == desktop_id(&p.name));
                    Row::new(p.label.clone())
                        .leading(AppIcon::new(&p.name, &p.label, 32.))
                        .control(make_default(&scheme, &p.name, is_default))
                });
                Card::new()
                    .header(
                        format!("{scheme}: links"),
                        Some(opened_by(&opener, None).into()),
                    )
                    .children(rows)
            })
            .collect();
        let empty = cards.is_empty();
        let index = |p: &str| system::index::Index::read(&self.prefix.app_dir(p));
        let pickers = pickers::card(&self.prefs, &packages, index, cx);
        Page::new("links-page", "Links")
            .description(
                "Kinds of links that more than one installed app can open. A link goes to the \
                 app that accepts its address (a sign-in link names its app); when several \
                 do, the default opens it. Each app's own links are on its page in Apps. \
                 Below them, who picks pictures and files for apps.",
            )
            .child(
                v_flex()
                    .gap_4()
                    .children(cards)
                    .when(empty, |d| {
                        d.child(Card::new().child(ui::empty(
                            IconName::ExternalLink,
                            "No two apps open the same kind of link.",
                            cx,
                        )))
                    })
                    .child(pickers),
            )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn package(name: &str) -> Package {
        Package {
            name: name.into(),
            version_code: 1,
            version_name: "1".into(),
            label: name.to_uppercase(),
            apk: String::new(),
            install_time_ms: 0,
            installer: None,
            uid: None,
        }
    }

    #[test]
    fn shared_lists_schemes_of_two_or_more_apps() {
        let packages = [package("a"), package("b"), package("c")];
        let schemes = |p: &str| match p {
            "a" => vec!["x".into(), "y".into(), "x".into()],
            "b" => vec!["x".into()],
            _ => vec!["y".into(), "z".into()],
        };
        let got: Vec<(String, Vec<&str>)> = shared(&packages, schemes)
            .into_iter()
            .map(|(s, apps)| (s, apps.iter().map(|p| p.name.as_str()).collect()))
            .collect();
        assert_eq!(
            got,
            [("x".into(), vec!["a", "b"]), ("y".into(), vec!["a", "c"])]
        );
    }

    #[test]
    fn notes_name_the_default() {
        let id = desktop_id("a.b");
        let this = Some((id, "A".to_owned()));
        assert_eq!(
            opened_by(&this, Some("a.b")),
            "This app opens the ones several apps accept."
        );
        assert_eq!(
            opened_by(&this, Some("c.d")),
            "A opens the ones several apps accept."
        );
        let browser = Some(("firefox.desktop".to_owned(), "Firefox".to_owned()));
        assert_eq!(opened_by(&browser, None), "Opened by Firefox.");
        assert!(opened_by(&None, None).starts_with("No default set"));
    }
}
