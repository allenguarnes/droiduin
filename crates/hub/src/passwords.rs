//! The Passwords & autofill page: which installed app's autofill service fills the other
//! apps' sign-in forms (Android's Settings > Passwords & autofill > Autofill service), or
//! none (the default). One service serves every app, as on Android; it is Settings.Secure
//! `autofill_service` in the prefix's settings store ([`settings::Store::autofill_service`]),
//! which apps read and never write. A password manager may also ask for it from its own
//! screens; Droiduin then confirms with the user outside the app.
//!
//! The services offered are the installed apps' services Android would list
//! ([`system::index::Index::autofill_services`]): guarded by `BIND_AUTOFILL_SERVICE`, taking
//! the `android.service.autofill.AutofillService` action.

use gpui::{
    Context, IntoElement, ParentElement as _, Render, SharedString, Styled as _, Window,
    prelude::FluentBuilder as _,
};
use gpui_component::{
    IconName, Selectable as _, Sizable as _,
    button::{Button, ButtonVariants as _},
    v_flex,
};
use prefix::{Prefix, packages::Package};

use crate::ui::{self, AppIcon, Card, Page, Row};

/// An installed app's autofill service: its package, label and service class.
#[derive(Debug, Clone, PartialEq)]
struct Service {
    package: String,
    label: String,
    class: String,
}

/// The autofill services of `packages`, in list order, from each app's component index
/// (`index` reads one app's).
fn services(packages: &[Package], index: impl Fn(&str) -> system::index::Index) -> Vec<Service> {
    let mut out = Vec::new();
    for p in packages {
        let index = index(&p.name);
        for c in index.autofill_services() {
            out.push(Service {
                package: p.name.clone(),
                label: p.label.clone(),
                class: c.name.clone(),
            });
        }
    }
    out
}

pub struct PasswordsPage {
    prefix: Prefix,
}

impl PasswordsPage {
    pub fn new(prefix: Prefix) -> PasswordsPage {
        PasswordsPage { prefix }
    }

    /// The chosen service, as (package, class).
    fn chosen(&self) -> Option<(String, String)> {
        settings::Store::load(&settings::store_path(&self.prefix.root))
            .ok()
            .and_then(|s| {
                s.autofill_service()
                    .map(|(p, c)| (p.to_owned(), c.to_owned()))
            })
    }
}

/// Makes `service` the autofill service (`None`: no autofill), loading the store first so
/// what changed meanwhile stays.
fn choose(prefix: &Prefix, service: Option<(&str, &str)>) {
    let path = settings::store_path(&prefix.root);
    let saved = settings::Store::load(&path).and_then(|mut store| {
        store.set_autofill_service(service);
        store.save(&path)
    });
    match saved {
        Ok(()) => eprintln!(
            "hub: autofill service {}",
            service.map_or_else(|| "none".to_owned(), |(p, c)| format!("{p}/{c}"))
        ),
        Err(e) => eprintln!("hub: setting the autofill service failed: {e}"),
    }
}

/// "In use" (selected) for the chosen option, else "Use", which chooses it.
fn use_button(
    id: String,
    chosen: bool,
    prefix: &Prefix,
    service: Option<(String, String)>,
) -> Button {
    let button = Button::new(SharedString::from(id)).small();
    if chosen {
        return button
            .label("In use")
            .icon(IconName::Check)
            .primary()
            .selected(true);
    }
    let prefix = prefix.clone();
    button.label("Use").outline().on_click(move |_, window, _| {
        choose(
            &prefix,
            service.as_ref().map(|(p, c)| (p.as_str(), c.as_str())),
        );
        window.refresh();
    })
}

impl Render for PasswordsPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        // Read on each render (renders follow clicks and page switches), as the Links page.
        let packages = prefix::packages::read(&self.prefix.packages_list()).unwrap_or_default();
        let found = services(&packages, |p| {
            system::index::Index::read(&self.prefix.app_dir(p))
        });
        let chosen = self.chosen();
        let none = Row::new("None")
            .description("Apps fill nothing in for you.")
            .control(use_button(
                "autofill-none".into(),
                chosen.is_none(),
                &self.prefix,
                None,
            ));
        let rows = found.iter().map(|s| {
            let is_chosen = chosen
                .as_ref()
                .is_some_and(|(p, c)| *p == s.package && *c == s.class);
            Row::new(s.label.clone())
                .leading(AppIcon::new(&s.package, &s.label, 32.))
                .description(s.package.clone())
                .control(use_button(
                    format!("autofill-{}-{}", s.package, s.class),
                    is_chosen,
                    &self.prefix,
                    Some((s.package.clone(), s.class.clone())),
                ))
        });
        let empty = found.is_empty();
        Page::new("passwords-page", "Passwords & autofill")
            .description(
                "The autofill service fills your saved usernames and passwords into the \
                 other apps' sign-in forms, and offers to save new ones. It sees what is on \
                 screen in the form you fill, while you fill it, never in Droiduin's own \
                 windows. One service serves every app; password managers can also ask for \
                 it, and Droiduin asks you first.",
            )
            .child(
                v_flex().gap_4().child(
                    Card::new()
                        .header("Autofill service", None)
                        .child(none)
                        .children(rows)
                        .when(empty, |c| {
                            c.child(ui::empty(
                                IconName::Info,
                                "No installed app offers an autofill service.",
                                cx,
                            ))
                        }),
                ),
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
    fn services_are_the_apps_autofill_services() {
        let vault = "droiduin-components 5\n\
            service\tcom.v.Fill\t3\tandroid.permission.BIND_AUTOFILL_SERVICE\tcom.v\n\
            filter\t0\n\
            action\tandroid.service.autofill.AutofillService\n\
            service\tcom.v.Other\t3\t-\tcom.v\n\
            filter\t0\n\
            action\tandroid.service.autofill.AutofillService\n";
        let packages = [package("com.v"), package("com.w")];
        let got = services(&packages, |p| match p {
            "com.v" => system::index::Index::parse(vault).unwrap(),
            _ => system::index::Index::parse("droiduin-components 5\n").unwrap(),
        });
        assert_eq!(
            got,
            [Service {
                package: "com.v".into(),
                label: "COM.V".into(),
                class: "com.v.Fill".into(),
            }]
        );
    }
}
