//! The Privacy page: what new permission requests get, the custom location that apps allowed
//! privately see instead of yours, and each permission with the apps that declare it, as one
//! card per permission. The sandbox's parts of the page (status, Storage) live in
//! `crate::sandbox`. The answer control ([`grant_choice`]), the row layout
//! ([`permission_row`]) and the recent-access line ([`last_access`]) are shared with the Apps
//! page, which also shows each app's "Install other apps" switch ([`install_apps`]).

use std::time::{Duration, SystemTime, UNIX_EPOCH};

use gpui::{
    App, AppContext as _, Context, Div, Entity, Img, IntoElement, ParentElement as _, Render,
    SharedString, Styled as _, Subscription, Window, div, img, prelude::FluentBuilder as _, px,
};
use gpui_component::{
    ActiveTheme as _, Selectable as _, Sizable as _, StyledExt as _,
    button::{Button, ButtonGroup, ButtonVariants as _},
    h_flex,
    input::{Input, InputEvent, InputState},
    label::Label,
    radio::{Radio, RadioGroup},
    switch::Switch,
    v_flex,
};
use settings::{Grant, Group, NewRequests, Place};

use crate::{
    paths,
    preferences::{page, section},
    prefs::Prefs,
    sandbox,
};

/// The default's options, in order.
const NEW_REQUESTS: [(NewRequests, &str); 3] = [
    (
        NewRequests::AllowPrivately,
        "Allow privately without asking",
    ),
    (NewRequests::Ask, "Ask each time"),
    (NewRequests::Deny, "Don't allow without asking"),
];

/// City centers offered as the custom location.
const PLACES: [(&str, f64, f64); 10] = [
    ("Paris", 48.8566, 2.3522),
    ("London", 51.5072, -0.1276),
    ("Berlin", 52.5200, 13.4050),
    ("New York", 40.7128, -74.0060),
    ("San Francisco", 37.7749, -122.4194),
    ("São Paulo", -23.5505, -46.6333),
    ("Tokyo", 35.6812, 139.7671),
    ("Singapore", 1.2903, 103.8520),
    ("Manila", 14.5995, 120.9842),
    ("Sydney", -33.8688, 151.2093),
];

/// The segmented control that sets `package`'s answer for `group`: the group's choices, the
/// stored one selected (none while not asked).
pub fn grant_choice(
    prefs: &Entity<Prefs>,
    package: &str,
    group: Group,
    grant: Option<Grant>,
) -> ButtonGroup {
    let choices = group.choices();
    let selected = grant.map(|g| match g {
        Grant::DenyFixed => Grant::Deny,
        g => g,
    });
    let (prefs, owned) = (prefs.clone(), package.to_owned());
    ButtonGroup::new(SharedString::from(format!(
        "perm-{package}-{}",
        group.key()
    )))
    .small()
    .children(choices.iter().map(|c| {
        let on = selected == Some(*c);
        let button = Button::new(c.key()).label(c.label()).selected(on);
        // The stored answer in the accent color, the others outlined.
        if on {
            button.primary()
        } else {
            button.outline()
        }
    }))
    .on_click(move |clicked: &Vec<usize>, _, cx| {
        let Some(&i) = clicked.first() else {
            return;
        };
        let grant = choices[i];
        eprintln!("hub: {owned} {} = {}", group.key(), grant.key());
        prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.set_grant(&owned, group, Some(grant)))
        });
    })
}

/// One answer row: an optional app icon, a name with an optional note under it, and the
/// answer control on the right.
pub fn permission_row(
    icon: Option<Img>,
    name: impl Into<SharedString>,
    note: Option<String>,
    control: impl IntoElement,
    cx: &App,
) -> Div {
    h_flex()
        .gap_3()
        .px_3()
        .py_2()
        .border_t_1()
        .border_color(cx.theme().border)
        .when_some(icon, |d, icon| d.child(icon.size(px(28.)).flex_shrink_0()))
        .child(
            v_flex()
                .flex_1()
                .min_w_0()
                .child(div().truncate().child(name.into()))
                .when_some(note, |d, n| {
                    d.child(
                        div()
                            .text_xs()
                            .text_color(cx.theme().muted_foreground)
                            .child(n),
                    )
                }),
        )
        .child(div().flex_shrink_0().child(control))
}

/// The "Install other apps" switch of `package` (Android's "install unknown apps" special
/// access), as a permission row with what it means.
pub fn install_apps(prefs: &Entity<Prefs>, package: &str, cx: &App) -> Div {
    let on = prefs.read(cx).permissions().install_packages(package);
    let (prefs, owned) = (prefs.clone(), package.to_owned());
    let switch = Switch::new(SharedString::from(format!("install-apps-{package}")))
        .checked(on)
        .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
            let on = *on;
            eprintln!("hub: {owned} install packages = {on}");
            prefs.update(cx, |p, cx| {
                p.edit_permissions(cx, |ps| {
                    ps.apps.entry(owned.clone()).or_default().install_packages = on
                })
            });
        });
    permission_row(
        None,
        "Install other apps",
        Some(
            "Lets the app add apps of its own choosing, such as its plugins, without asking \
             you each time. Apps from unknown sources can harm your data: turn this on only \
             for an app you trust."
                .to_owned(),
        ),
        switch,
        cx,
    )
}

/// What allowing `group` privately (or, without a private answer, allowing it) gives apps.
fn grant_meaning(group: Group) -> &'static str {
    match group {
        Group::Location => "Allowed privately, apps see your custom location instead of yours.",
        Group::Contacts => "Allowed privately, apps see an empty address book.",
        Group::Calendar => "Allowed privately, apps see an empty calendar.",
        Group::CallLog => "Allowed privately, apps see no calls.",
        Group::Phone => "This computer has no phone: apps see none.",
        Group::Sms => "Allowed privately, apps see no messages.",
        Group::Camera => "Allowed privately, apps see no camera.",
        Group::Microphone => "Allowed privately, apps see no microphone.",
        Group::NearbyDevices => "Allowed privately, apps find no devices nearby.",
        Group::BodySensors | Group::PhysicalActivity => {
            "Allowed privately, apps get no sensor readings."
        }
        Group::Notifications => "Allowed, the app's notifications show on your desktop.",
        Group::Storage => "Allowed privately, apps get storage of their own, not your files.",
    }
}

/// What the default gives a group nobody answered, as a note beside its controls.
pub fn not_asked(group: Group, default: NewRequests) -> String {
    match group.default_grant(default) {
        None => "Not asked yet: the app will ask.".into(),
        Some(g) => format!("Not asked yet: {} when the app asks.", g.label()),
    }
}

/// "Used your real location 5 minutes ago", from the access log.
pub fn last_access(group: Group, ms: u64) -> String {
    let at = UNIX_EPOCH + Duration::from_millis(ms);
    let secs = SystemTime::now()
        .duration_since(at)
        .unwrap_or_default()
        .as_secs();
    format!(
        "Used your real {} {}.",
        group.label().to_lowercase(),
        crate::ago::ago(secs)
    )
}

pub struct PrivacyPage {
    prefix: prefix::Prefix,
    prefs: Entity<Prefs>,
    place_name: Entity<InputState>,
    coordinates: Entity<InputState>,
    /// Why the typed place was not taken, if it wasn't.
    place_error: Option<SharedString>,
    _subscriptions: Vec<Subscription>,
}

impl PrivacyPage {
    pub fn new(
        prefix: prefix::Prefix,
        prefs: Entity<Prefs>,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> Self {
        let place = prefs.read(cx).permissions().stand_in.clone();
        let place_name = cx.new(|cx| {
            InputState::new(window, cx)
                .placeholder("Place name")
                .default_value(place.name.clone())
        });
        let coordinates = cx.new(|cx| {
            InputState::new(window, cx)
                .placeholder("Latitude, longitude")
                .default_value(format!("{}, {}", place.latitude, place.longitude))
        });
        let on_enter = |this: &mut Self,
                        _: &Entity<InputState>,
                        e: &InputEvent,
                        _: &mut Window,
                        cx: &mut Context<Self>| {
            if matches!(e, InputEvent::PressEnter { .. }) {
                this.use_typed_place(cx);
            }
        };
        PrivacyPage {
            _subscriptions: vec![
                cx.observe(&prefs, |_, _, cx| cx.notify()),
                cx.subscribe_in(&place_name, window, on_enter),
                cx.subscribe_in(&coordinates, window, on_enter),
            ],
            prefix,
            prefs,
            place_name,
            coordinates,
            place_error: None,
        }
    }

    fn set_place(&mut self, place: Place, cx: &mut Context<Self>) {
        eprintln!("hub: custom location {place:?}");
        self.place_error = None;
        self.prefs
            .update(cx, |p, cx| p.edit_permissions(cx, |ps| ps.stand_in = place));
    }

    fn use_typed_place(&mut self, cx: &mut Context<Self>) {
        let name = self.place_name.read(cx).value().trim().to_owned();
        match settings::parse_coordinates(&self.coordinates.read(cx).value()) {
            Some((latitude, longitude)) => {
                let name = if name.is_empty() {
                    "Custom place".into()
                } else {
                    name
                };
                self.set_place(
                    Place {
                        name,
                        latitude,
                        longitude,
                    },
                    cx,
                );
            }
            None => {
                self.place_error = Some(
                    "Type the latitude and longitude in degrees, like 48.8566, 2.3522.".into(),
                );
                cx.notify();
            }
        }
    }
}

impl Render for PrivacyPage {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let perms = self.prefs.read(cx).permissions().clone();
        let place = perms.stand_in.clone();
        // ponytail: read on each render (renders follow clicks and store changes only); a
        // shared package list entity if the list grows large.
        let installed = prefix::packages::read(&self.prefix.packages_list()).unwrap_or_default();
        let label = |pkg: &str| {
            installed
                .iter()
                .find(|p| p.name == pkg)
                .map_or(pkg.to_owned(), |p| p.label.clone())
        };

        let presets = h_flex()
            .gap_2()
            .flex_wrap()
            .children(PLACES.map(|(name, lat, lon)| {
                Button::new(SharedString::from(format!("place-{name}")))
                    .label(name)
                    .small()
                    .outline()
                    .selected(place.name == name && place.latitude == lat && place.longitude == lon)
                    .on_click(cx.listener(move |this, _, window, cx| {
                        this.place_name
                            .update(cx, |s, cx| s.set_value(name, window, cx));
                        this.coordinates
                            .update(cx, |s, cx| s.set_value(format!("{lat}, {lon}"), window, cx));
                        this.set_place(
                            Place {
                                name: name.into(),
                                latitude: lat,
                                longitude: lon,
                            },
                            cx,
                        );
                    }))
            }));

        let groups = Group::ALL.into_iter().filter_map(|group| {
            let apps: Vec<_> = perms
                .apps
                .iter()
                .filter(|(_, a)| a.declared.contains(&group))
                .collect();
            if apps.is_empty() {
                return None;
            }
            let rows = apps.into_iter().map(|(pkg, app)| {
                let grant = app.grants.get(&group).copied();
                permission_row(
                    Some(img(paths::icon(pkg, 28., window.scale_factor()))),
                    label(pkg),
                    grant
                        .is_none()
                        .then(|| not_asked(group, perms.new_requests)),
                    grant_choice(&self.prefs, pkg, group, grant),
                    cx,
                )
            });
            Some(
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
                            .child(div().font_semibold().child(group.label()))
                            .child(
                                div()
                                    .text_xs()
                                    .text_color(cx.theme().muted_foreground)
                                    .child(grant_meaning(group)),
                            ),
                    )
                    .children(rows),
            )
        });

        page()
            .children(sandbox::status_note(&self.prefix, cx))
            .child(
                section(
                    "New permission requests",
                    "What an app gets the first time it asks for a permission such as your \
                     location or contacts. Allowed privately, the app works as if allowed, but \
                     sees made-up data you control instead of yours.",
                    cx,
                )
                .child(
                    RadioGroup::vertical("new-requests")
                        .children(NEW_REQUESTS.map(|(_, l)| Radio::new(l).label(l)))
                        .selected_index(
                            NEW_REQUESTS
                                .iter()
                                .position(|(v, _)| *v == perms.new_requests),
                        )
                        .on_click(cx.listener(|this, i: &usize, _, cx| {
                            let v = NEW_REQUESTS[*i].0;
                            eprintln!("hub: new requests {}", v.key());
                            this.prefs.update(cx, |p, cx| {
                                p.edit_permissions(cx, |ps| ps.new_requests = v)
                            });
                        })),
                ),
            )
            .child(
                section(
                    "Custom location",
                    format!(
                        "Apps you allow privately see this place instead of where you are: \
                         {} ({:.4}, {:.4}).",
                        place.name, place.latitude, place.longitude
                    ),
                    cx,
                )
                .child(presets)
                .child(
                    h_flex()
                        .gap_2()
                        .child(div().w_48().child(Input::new(&self.place_name)))
                        .child(div().w_64().child(Input::new(&self.coordinates)))
                        .child(
                            Button::new("place-custom")
                                .label("Use this place")
                                .small()
                                .primary()
                                .on_click(cx.listener(|this, _, _, cx| this.use_typed_place(cx))),
                        ),
                )
                .when_some(self.place_error.clone(), |d, e| {
                    d.child(Label::new(e).text_sm().text_color(cx.theme().danger))
                }),
            )
            .child(
                section(
                    "Permissions",
                    "Each permission and the apps that use it. Permissions with nothing real \
                     to share on a desktop (phone, SMS, sensors, ...) can only be allowed \
                     privately.",
                    cx,
                )
                .child(v_flex().gap_3().children(groups)),
            )
            .child(sandbox::storage_section(&self.prefs, cx))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn new_request_options_cover_every_default_once() {
        for n in NewRequests::ALL {
            assert_eq!(NEW_REQUESTS.iter().filter(|(v, _)| *v == n).count(), 1);
        }
    }

    #[test]
    fn places_are_valid_coordinates() {
        for (name, lat, lon) in PLACES {
            assert_eq!(
                settings::parse_coordinates(&format!("{lat},{lon}")),
                Some((lat, lon)),
                "{name}"
            );
        }
    }

    #[test]
    fn last_access_reads_as_time_ago() {
        let now = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_millis() as u64;
        assert_eq!(
            last_access(Group::Location, now),
            "Used your real location just now."
        );
        assert_eq!(
            last_access(Group::Location, now - 5 * 60_000),
            "Used your real location 5 minutes ago."
        );
    }
}
