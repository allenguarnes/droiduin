//! Links between apps: the URL schemes an app opens (the `x-scheme-handler/` types
//! `droiduin install` put in its desktop entry), and which program the desktop opens such
//! links with. An app's page shows its schemes ([`app_links`]); the Links page
//! ([`LinksPage`]) shows the schemes more than one installed app claims. "Make default" sets
//! the desktop's default on the user's click only (`mimeapps`); installing never does.

mod mimeapps;

use std::fs;

use gpui::{
    App, Context, IntoElement, ParentElement as _, Render, SharedString, Styled as _, Window, div,
    img,
};
use gpui_component::{
    ActiveTheme as _, IconName, Selectable as _, Sizable as _, StyledExt as _,
    button::{Button, ButtonGroup, ButtonVariants as _},
    label::Label,
    v_flex,
};
use prefix::{Prefix, packages::Package};

use crate::{
    paths,
    preferences::{page, section},
    privacy,
};
use mimeapps::Dirs;

/// The schemes `package`'s desktop entry claims; none without an entry.
fn schemes(package: &str) -> Vec<String> {
    let entry = paths::data_home()
        .join("applications")
        .join(paths::desktop_id(package));
    fs::read_to_string(entry).map_or_else(|_| Vec::new(), |t| mimeapps::entry_schemes(&t))
}

fn mime(scheme: &str) -> String {
    format!("x-scheme-handler/{scheme}")
}

/// Who opens `scheme` links: the default's desktop file id and name (an installed app's
/// label, else the entry's `Name=`, else the id), or None if the desktop has none set.
fn opener(dirs: &Dirs, scheme: &str, packages: &[Package]) -> Option<(String, String)> {
    let id = dirs.default_app(&mime(scheme))?;
    let name = packages
        .iter()
        .find(|p| paths::desktop_id(&p.name) == id)
        .map(|p| p.label.clone())
        .or_else(|| dirs.app_name(&id))
        .unwrap_or_else(|| id.clone());
    Some((id, name))
}

/// What the desktop does with `scheme` links, for a note.
fn opened_by(opener: &Option<(String, String)>, package: Option<&str>) -> String {
    match opener {
        Some((id, _)) if package.is_some_and(|p| paths::desktop_id(p) == *id) => {
            "This app opens these links.".into()
        }
        Some((_, name)) => format!("Opened by {name}."),
        None => "No default set: the desktop picks one of the apps that can open them.".into(),
    }
}

/// "Default" (selected) when `package` opens `scheme` links, else "Make default", which
/// makes it the desktop's default.
fn make_default(scheme: &str, package: &str, is_default: bool) -> ButtonGroup {
    let key = format!("link-{scheme}-{package}");
    let button = Button::new(SharedString::from(key.clone())).small();
    let button = match is_default {
        true => button
            .label("Default")
            .icon(IconName::Check)
            .primary()
            .selected(true),
        false => {
            let (scheme, id) = (scheme.to_owned(), paths::desktop_id(package));
            button
                .label("Make default")
                .outline()
                .on_click(move |_, window, _| {
                    let dirs = Dirs::from_env();
                    match dirs.set_default(&mime(&scheme), &id) {
                        Ok(()) => eprintln!("hub: links: {scheme} default set to {id}"),
                        Err(e) => eprintln!("hub: links: setting the {scheme} default failed: {e}"),
                    }
                    eprintln!(
                        "hub: links: {scheme} now opened by {:?}",
                        dirs.default_app(&mime(&scheme))
                    );
                    window.refresh();
                })
        }
    };
    ButtonGroup::new(SharedString::from(format!("{key}-group"))).child(button)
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
            .is_some_and(|(id, _)| *id == paths::desktop_id(package));
        privacy::permission_row(
            None,
            format!("{scheme}: links"),
            Some(opened_by(&opener, Some(package))),
            make_default(scheme, package, is_default),
            cx,
        )
    });
    Some(
        v_flex()
            .pt_2()
            .child(Label::new("Links").text_sm().font_semibold())
            .child(
                Label::new(
                    "Links this app can open, from other apps and your desktop. The default \
                     opens them when you click one.",
                )
                .text_sm()
                .text_color(cx.theme().muted_foreground),
            )
            .children(rows),
    )
}

/// The Links page: schemes more than one installed app claims, each with the desktop's
/// default and the apps to choose from.
pub struct LinksPage {
    prefix: Prefix,
}

impl LinksPage {
    pub fn new(prefix: Prefix) -> LinksPage {
        LinksPage { prefix }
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
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        // Read on each render (renders follow clicks and page switches), like the Privacy
        // page's package list.
        let packages = prefix::packages::read(&self.prefix.packages_list()).unwrap_or_default();
        let dirs = Dirs::from_env();
        let cards = shared(&packages, schemes)
            .into_iter()
            .map(|(scheme, apps)| {
                let opener = opener(&dirs, &scheme, &packages);
                let rows = apps.into_iter().map(|p| {
                    let is_default = opener
                        .as_ref()
                        .is_some_and(|(id, _)| *id == paths::desktop_id(&p.name));
                    privacy::permission_row(
                        Some(img(paths::icon(&p.name, 28., window.scale_factor()))),
                        p.label.clone(),
                        None,
                        make_default(&scheme, &p.name, is_default),
                        cx,
                    )
                });
                v_flex()
                    .border_1()
                    .border_color(cx.theme().border)
                    .rounded(cx.theme().radius)
                    .overflow_hidden()
                    .child(
                        v_flex()
                            .px_3()
                            .py_2()
                            .bg(cx.theme().secondary)
                            .child(div().font_semibold().child(format!("{scheme}: links")))
                            .child(
                                div()
                                    .text_xs()
                                    .text_color(cx.theme().muted_foreground)
                                    .child(opened_by(&opener, None)),
                            ),
                    )
                    .children(rows)
            });
        let cards: Vec<_> = cards.collect();
        let empty = cards.is_empty();
        page().child(
            section(
                "Links between apps",
                "Kinds of links that more than one installed app can open, and which one your \
                 desktop opens them with. Each app's own links are under its permissions on \
                 the Apps page.",
                cx,
            )
            .child(v_flex().gap_3().children(cards))
            .children(empty.then(|| {
                Label::new("No two apps open the same kind of link.")
                    .text_sm()
                    .text_color(cx.theme().muted_foreground)
            })),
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
        let id = paths::desktop_id("a.b");
        let this = Some((id, "A".to_owned()));
        assert_eq!(opened_by(&this, Some("a.b")), "This app opens these links.");
        assert_eq!(opened_by(&this, Some("c.d")), "Opened by A.");
        assert_eq!(opened_by(&this, None), "Opened by A.");
        assert!(opened_by(&None, None).starts_with("No default set"));
    }
}
