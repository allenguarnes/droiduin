//! The Passwords & passkeys page, Android 14+'s Settings > Passwords, passkeys & accounts:
//! - which installed app's autofill service fills the other apps' sign-in forms (Autofill
//!   service), or none (the default). One service serves every app, as on Android; it is
//!   Settings.Secure `autofill_service` in the prefix's settings store
//!   ([`settings::Store::autofill_service`]);
//! - which installed apps' credential providers answer Credential Manager (passwords and
//!   passkeys): any number enabled, one of them the primary, none by default
//!   (`credential_service` and `credential_service_primary`,
//!   [`settings::Store::credential_providers`]).
//!
//! Apps read these settings and never write them. A password manager may also ask from its
//! own screens; Droiduin then confirms with the user outside the app.
//!
//! The services offered are the installed apps' services Android would list
//! ([`system::index::Index::autofill_services`], [`system::index::Index::credential_providers`]):
//! guarded by `BIND_AUTOFILL_SERVICE` or `BIND_CREDENTIAL_PROVIDER_SERVICE`, taking the
//! service's action.

use gpui::{
    Context, IntoElement, ParentElement as _, Render, SharedString, Styled as _, Window,
    prelude::FluentBuilder as _,
};
use gpui_component::{
    IconName, Selectable as _, Sizable as _,
    button::{Button, ButtonVariants as _},
    h_flex,
    switch::Switch,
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

/// The services of `packages` that `find` picks from each app's component index (autofill
/// services or credential providers), in list order (`index` reads one app's).
fn services(
    packages: &[Package],
    index: impl Fn(&str) -> system::index::Index,
    find: for<'a> fn(
        &'a system::index::Index,
    ) -> Box<dyn Iterator<Item = &'a system::index::Component> + 'a>,
) -> Vec<Service> {
    let mut out = Vec::new();
    for p in packages {
        let index = index(&p.name);
        for c in find(&index) {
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

fn autofill_services(
    i: &system::index::Index,
) -> Box<dyn Iterator<Item = &system::index::Component> + '_> {
    Box::new(i.autofill_services())
}

fn credential_providers(
    i: &system::index::Index,
) -> Box<dyn Iterator<Item = &system::index::Component> + '_> {
    Box::new(i.credential_providers())
}

impl PasswordsPage {
    pub fn new(prefix: Prefix) -> PasswordsPage {
        PasswordsPage { prefix }
    }
}

/// Changes the settings store with `edit`, loading it first so what changed meanwhile stays;
/// logs `what`.
fn save(prefix: &Prefix, what: &str, edit: impl FnOnce(&mut settings::Store)) {
    let path = settings::store_path(&prefix.root);
    let saved = settings::Store::load(&path).and_then(|mut store| {
        edit(&mut store);
        store.save(&path)
    });
    match saved {
        Ok(()) => eprintln!("hub: {what}"),
        Err(e) => eprintln!("hub: saving the settings failed ({what}): {e}"),
    }
}

/// Makes `service` the autofill service (`None`: no autofill).
fn choose(prefix: &Prefix, service: Option<(&str, &str)>) {
    let what = format!(
        "autofill service {}",
        service.map_or_else(|| "none".to_owned(), |(p, c)| format!("{p}/{c}"))
    );
    save(prefix, &what, |s| s.set_autofill_service(service));
}

/// The switch enabling credential provider `s`, and its Primary button: "Primary"
/// (selected) for the primary, else "Make primary".
fn provider_controls(
    prefix: &Prefix,
    s: &Service,
    enabled: bool,
    primary: bool,
) -> impl IntoElement {
    let id = format!("{}-{}", s.package, s.class);
    let (p1, c1) = (s.package.clone(), s.class.clone());
    let toggle_prefix = prefix.clone();
    let toggle = Switch::new(SharedString::from(format!("credential-on-{id}")))
        .checked(enabled)
        .accessibility_label(SharedString::from(format!("Use {}", s.label)))
        .on_click(move |on: &bool, window: &mut Window, _| {
            let on = *on;
            save(
                &toggle_prefix,
                &format!(
                    "credential provider {p1}/{c1} {}",
                    if on { "on" } else { "off" }
                ),
                |st| st.set_credential_provider((&p1, &c1), on),
            );
            window.refresh();
        });
    let button = Button::new(SharedString::from(format!("credential-primary-{id}"))).small();
    let button = if primary {
        button
            .label("Primary")
            .icon(IconName::Check)
            .primary()
            .selected(true)
    } else {
        let (prefix, p2, c2) = (prefix.clone(), s.package.clone(), s.class.clone());
        button
            .label("Make primary")
            .outline()
            .on_click(move |_, window, _| {
                save(
                    &prefix,
                    &format!("primary credential provider {p2}/{c2}"),
                    |st| st.set_credential_primary(Some((&p2, &c2))),
                );
                window.refresh();
            })
    };
    h_flex().gap_2().items_center().child(button).child(toggle)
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
        let index = |p: &str| system::index::Index::read(&self.prefix.app_dir(p));
        let found = services(&packages, index, autofill_services);
        let providers = services(&packages, index, credential_providers);
        let store = settings::Store::load(&settings::store_path(&self.prefix.root)).ok();
        let chosen = store
            .as_ref()
            .and_then(|s| s.autofill_service())
            .map(|(p, c)| (p.to_owned(), c.to_owned()));
        let enabled: Vec<(String, String)> = store
            .as_ref()
            .map(|s| {
                s.credential_providers()
                    .into_iter()
                    .map(|(p, c)| (p.to_owned(), c.to_owned()))
                    .collect()
            })
            .unwrap_or_default();
        let primary = store
            .as_ref()
            .and_then(|s| s.credential_primary())
            .map(|(p, c)| (p.to_owned(), c.to_owned()));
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
        let provider_rows = providers.iter().map(|s| {
            let key = (s.package.clone(), s.class.clone());
            let on = enabled.contains(&key);
            let is_primary = primary.as_ref() == Some(&key);
            Row::new(s.label.clone())
                .leading(AppIcon::new(&s.package, &s.label, 32.))
                .description(s.package.clone())
                .control(provider_controls(&self.prefix, s, on, is_primary))
        });
        let empty = found.is_empty();
        let no_providers = providers.is_empty();
        Page::new("passwords-page", "Passwords & passkeys")
            .description(
                "Password managers fill your saved usernames and passwords into the other \
                 apps' sign-in forms (the autofill service), and give apps your passwords \
                 and passkeys when they ask Android's Credential Manager (the providers you \
                 turn on). They see only the form you fill or the app that asks, never \
                 Droiduin's own windows. Password managers can also ask from their own \
                 screens, and Droiduin asks you first.",
            )
            .child(
                v_flex()
                    .gap_4()
                    .child(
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
                    )
                    .child(
                        Card::new()
                            .header("Passwords, passkeys & accounts", None)
                            .children(provider_rows)
                            .when(no_providers, |c| {
                                c.child(ui::empty(
                                    IconName::Info,
                                    "No installed app offers passwords or passkeys to other apps.",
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
        let got = services(
            &packages,
            |p| match p {
                "com.v" => system::index::Index::parse(vault).unwrap(),
                _ => system::index::Index::parse("droiduin-components 5\n").unwrap(),
            },
            autofill_services,
        );
        assert_eq!(
            got,
            [Service {
                package: "com.v".into(),
                label: "COM.V".into(),
                class: "com.v.Fill".into(),
            }]
        );
    }

    #[test]
    fn providers_are_the_apps_credential_providers() {
        let keys = "droiduin-components 5\n\
            service\tcom.k.Keys\t3\tandroid.permission.BIND_CREDENTIAL_PROVIDER_SERVICE\tcom.k\n\
            filter\t0\n\
            action\tandroid.service.credentials.CredentialProviderService\n\
            service\tcom.k.Fill\t3\tandroid.permission.BIND_AUTOFILL_SERVICE\tcom.k\n\
            filter\t0\n\
            action\tandroid.service.autofill.AutofillService\n";
        let got = services(
            &[package("com.k")],
            |_| system::index::Index::parse(keys).unwrap(),
            credential_providers,
        );
        let classes: Vec<&str> = got.iter().map(|s| s.class.as_str()).collect();
        assert_eq!(classes, ["com.k.Keys"]);
    }
}
