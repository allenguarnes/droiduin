//! The Privacy page: what new permission requests get, the custom location that apps allowed
//! privately see instead of yours, the apps' recent accesses to real data (the access log, read
//! again when it changes), and each permission with the apps that declare it, as one card per
//! permission. The sandbox's parts of the page (status, Storage) live in
//! `crate::sandbox`. The answer control ([`grant_choice`]), the notes beside it
//! ([`not_asked`], [`last_access`]), each app's "Install other apps" row ([`install_apps`])
//! and its VPN row ([`vpn`]) are shared with an app's page, whose "Background activity" row
//! ([`background_activity`]) lives here with them, as does the default it follows
//! ([`default_background_activity`], on the Advanced page). Google Play services' Location answer
//! also decides what apps asking it for location get, so allowing it asks first and an
//! allowed app's row says so ([`play_services_note`]). Without a location service on the
//! machine (`system::location_source`, asked once when the page opens) the Location card says
//! so, since Allow then gives apps no location. The custom location's coordinates field also
//! takes a pasted map link ([`crate::map_link`]).

use std::{
    cmp::Reverse,
    time::{Duration, SystemTime, UNIX_EPOCH},
};

use gpui::{
    App, AppContext as _, Context, Entity, EventEmitter, IntoElement, ParentElement as _, Render,
    SharedString, Styled as _, Subscription, Window, div, prelude::FluentBuilder as _,
};
use gpui_component::{
    ActiveTheme as _, Icon, IconName, Selectable as _, Sizable as _, WindowExt as _,
    button::{Button, ButtonGroup},
    h_flex,
    input::{Input, InputEvent, InputState},
    label::Label,
    radio::{Radio, RadioGroup},
    switch::Switch,
    v_flex,
};
use gpui_kit_assets::IconName as Lucide;
use settings::{AccessLog, BackgroundActivity, Grant, Group, NewRequests, Permissions, Place};

use crate::{
    map_link,
    monitor::OpenApp,
    prefs::Prefs,
    sandbox,
    toc::Toc,
    ui::{self, AppIcon, Card, Page, Row},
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

/// Google Play services (microG's GmsCore). Apps that ask it for location get what its own
/// Location answer gives them, and never more than theirs does.
const PLAY_SERVICES: &str = prefix::microg::PACKAGES[0];

/// Whether choosing `chosen` over `current` for `package`'s `group` asks first: allowing
/// Google Play services the real location, which it then holds and gives to apps allowed it.
fn asks_before(package: &str, group: Group, current: Option<Grant>, chosen: Grant) -> bool {
    package == PLAY_SERVICES
        && group == Group::Location
        && chosen == Grant::Allow
        && current != Some(Grant::Allow)
}

/// The note beside `package`'s answer `grant` for `group` when it allows the real location
/// while Google Play services, installed (`play_services_installed`), is not allowed it: what
/// the app asks Google Play services for comes from Google Play services' own answer.
pub fn play_services_note(
    perms: &Permissions,
    play_services_installed: bool,
    package: &str,
    group: Group,
    grant: Option<Grant>,
) -> Option<&'static str> {
    (group == Group::Location
        && grant == Some(Grant::Allow)
        && package != PLAY_SERVICES
        && play_services_installed
        && perms.grant(PLAY_SERVICES, Group::Location) != Some(Grant::Allow))
    .then_some(
        "This app may still see the stand-in place when it asks Google Play services. Google \
         Play services has its own location setting.",
    )
}

/// Whether Google Play services is among `installed`.
pub fn play_services_installed(installed: &[prefix::packages::Package]) -> bool {
    installed.iter().any(|p| p.name == PLAY_SERVICES)
}

/// The segmented control that sets `package`'s answer for `group`: the group's choices, the
/// stored one selected (none while not asked). Allowing Google Play services location asks
/// first ([`asks_before`]).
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
    ui::segmented(
        SharedString::from(format!("perm-{package}-{}", group.key())),
        choices.iter().map(|c| (c.key(), c.label())),
        choices.iter().position(|c| Some(*c) == selected),
        move |i, window, cx| {
            let chosen = choices[i];
            let asks = asks_before(&owned, group, grant, chosen);
            let (prefs, owned) = (prefs.clone(), owned.clone());
            let set = move |cx: &mut App| {
                eprintln!("hub: {owned} {} = {}", group.key(), chosen.key());
                prefs.update(cx, |p, cx| {
                    p.edit_permissions(cx, |ps| ps.set_grant(&owned, group, Some(chosen)))
                });
            };
            if !asks {
                return set(cx);
            }
            let set = std::rc::Rc::new(set);
            window.open_alert_dialog(cx, move |alert, _, _| {
                let set = set.clone();
                alert
                    .title(prefix::microg::REAL_LOCATION_TITLE)
                    .description(prefix::microg::REAL_LOCATION_BODY)
                    .confirm()
                    .ok_text("Allow")
                    .on_ok(move |_, _, cx| {
                        set(cx);
                        true
                    })
            });
        },
    )
}

/// The "Install other apps" row of `package` (Android's "install unknown apps" special
/// access): its switch and what it means.
pub fn install_apps(prefs: &Entity<Prefs>, package: &str, cx: &App) -> Row {
    const LABEL: &str = "Install other apps";
    let on = prefs.read(cx).permissions().install_packages(package);
    let (prefs, owned) = (prefs.clone(), package.to_owned());
    let switch = Switch::new(SharedString::from(format!("install-apps-{package}")))
        .checked(on)
        .accessibility_label(LABEL)
        .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
            let on = *on;
            eprintln!("hub: {owned} install packages = {on}");
            prefs.update(cx, |p, cx| {
                p.edit_permissions(cx, |ps| {
                    ps.apps.entry(owned.clone()).or_default().install_packages = on
                })
            });
        });
    Row::new(LABEL)
        .description(
            "Lets the app add apps of its own choosing, such as its plugins, without asking \
             you each time. Apps from unknown sources can harm your data: turn this on only \
             for an app you trust.",
        )
        .control(switch)
}

/// The help icon's tooltip beside the "Background activity" controls, for an app's own and
/// for the default.
const BACKGROUND_HELP: &str = "What it does:
• Enabled, the app can run while closed: alarms, syncs, push messages, background \
    services, and other apps waking it
• Disabled, none of these start it while it is closed, and it ends soon after its last \
    window closes. That saves memory, but reminders and messages wait until you open it
When it is disabled by default, these stay allowed so nothing breaks: Google Play services \
    (microG), Droiduin's built-in Calendar and Contacts Storage, and packages installed \
    from the Components page. An app's own choice on its page always wins.";

/// The help icon ([`BACKGROUND_HELP`]) and `control`.
fn with_background_help(id: impl Into<SharedString>, control: impl IntoElement) -> gpui::Div {
    h_flex()
        .gap_1()
        .child(ui::help(
            id.into(),
            "About background activity",
            BACKGROUND_HELP,
        ))
        .child(control)
}

/// The label of the choice to follow the default, saying what that gives the app: `exempt`
/// ([`prefix::background_exempt`]) or not, while the default is off (`restricted`) or on.
fn follow_default(restricted: bool, exempt: bool) -> &'static str {
    match (restricted, exempt) {
        (false, _) => "Use default (Allowed)",
        (true, false) => "Use default (Disabled)",
        (true, true) => "Use default (Allowed — system)",
    }
}

/// The "Background activity" row of `package`, installed by `installer` (Android's "Allow
/// background usage": off denies the app op `RUN_ANY_IN_BACKGROUND`): follow the default, or
/// a choice of its own. `droiduin-system` reads it whenever it would start the app or deliver
/// its alarms, and the app's running processes read it live: off, they all end once its last
/// window is gone.
pub fn background_activity(
    prefs: &Entity<Prefs>,
    package: &str,
    installer: Option<&str>,
    cx: &App,
) -> Row {
    const LABEL: &str = "Background activity";
    let perms = prefs.read(cx).permissions();
    let follow = follow_default(
        perms.default_background_restricted,
        prefix::background_exempt(package, installer),
    );
    let own = perms.apps.get(package).and_then(|a| a.background);
    let options = [
        (None, follow),
        (Some(BackgroundActivity::Allow), "Enable"),
        (Some(BackgroundActivity::Restrict), "Disable"),
    ];
    let selected = options.iter().position(|(o, _)| *o == own).unwrap_or(0);
    let (prefs, owned) = (prefs.clone(), package.to_owned());
    let menu = ui::menu_button(
        SharedString::from(format!("background-{package}")),
        LABEL,
        options.iter().map(|(_, l)| (*l).into()).collect(),
        selected,
        move |i, _, cx| {
            let own = options[i].0;
            eprintln!(
                "hub: {owned} background activity = {}",
                own.map_or("default", BackgroundActivity::key)
            );
            prefs.update(cx, |p, cx| {
                p.edit_permissions(cx, |ps| {
                    ps.apps.entry(owned.clone()).or_default().background = own
                })
            });
        },
    );
    Row::new(LABEL)
        .description(
            "Lets the app start and run while you're not using it, for its alarms, syncs and \
             messages. Disabled, it runs only while open, and what it scheduled waits until \
             you open it.",
        )
        .control(with_background_help(
            format!("background-{package}-help"),
            menu,
        ))
}

/// The Advanced page's "Default background activity" row: the background activity of apps
/// without their own choice.
pub fn default_background_activity(prefs: &Entity<Prefs>, cx: &App) -> Row {
    const LABEL: &str = "Default background activity";
    let on = !prefs.read(cx).permissions().default_background_restricted;
    let prefs = prefs.clone();
    let switch = Switch::new("background-default")
        .checked(on)
        .accessibility_label(LABEL)
        .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
            let on = *on;
            eprintln!("hub: default background activity = {on}");
            prefs.update(cx, |p, cx| {
                p.edit_permissions(cx, |ps| ps.default_background_restricted = !on)
            });
        });
    Row::new(LABEL)
        .description(
            "Lets apps start and run while you're not using them, unless you choose otherwise \
             on an app's page. Turn it off to save memory on a computer with little of it. \
             microG and Droiduin's system components stay allowed.",
        )
        .control(with_background_help("background-default-help", switch))
}

/// The "VPN" row of `package` while the user's consent to its VPN stands (Android's VPN
/// settings, where "Forget VPN" takes it back): its switch turns the consent off, which
/// stops the app's running VPN; the app asks again next time. `None` without consent.
pub fn vpn(prefs: &Entity<Prefs>, package: &str, cx: &App) -> Option<Row> {
    const LABEL: &str = "VPN";
    if !prefs.read(cx).permissions().vpn(package) {
        return None;
    }
    let (prefs, owned) = (prefs.clone(), package.to_owned());
    let switch = Switch::new(SharedString::from(format!("vpn-{package}")))
        .checked(true)
        .accessibility_label(LABEL)
        .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
            let on = *on;
            eprintln!("hub: {owned} vpn = {on}");
            prefs.update(cx, |p, cx| {
                p.edit_permissions(cx, |ps| ps.apps.entry(owned.clone()).or_default().vpn = on)
            });
        });
    Some(
        Row::new(LABEL)
            .description(
                "You allowed this app to set up a VPN for your Droiduin apps: it can see their \
                 network traffic, and your computer's too if you switch on Use for the whole \
                 computer. Turn this off to stop its VPN; it will ask again.",
            )
            .control(switch),
    )
}

/// What the location card says without a location service: Allow gives nothing then.
const NO_LOCATION_SERVICE: &str = "This computer has no location service, so apps you allow \
     see no location: allow them privately to give them your custom location. To share your \
     real location, install GeoClue (the geoclue package).";

/// `group`'s card description: [`grant_meaning`], and for Location without a location service
/// (`location_service`, `None` while not known) [`NO_LOCATION_SERVICE`].
fn card_meaning(group: Group, location_service: Option<bool>) -> String {
    match (group, location_service) {
        (Group::Location, Some(false)) => {
            format!("{} {NO_LOCATION_SERVICE}", grant_meaning(group))
        }
        _ => grant_meaning(group).into(),
    }
}

/// What allowing `group` privately (or, without a private answer, allowing it; for a group with
/// a store of Droiduin's own, both) gives apps.
fn grant_meaning(group: Group) -> &'static str {
    match group {
        Group::Location => "Allowed privately, apps see your custom location instead of yours.",
        Group::Contacts => {
            "Allowed, apps share Droiduin's own contacts storage, never your desktop's \
             contacts. Allowed privately, each app gets contacts of its own that no other app \
             sees."
        }
        Group::Calendar => {
            "Allowed, apps share Droiduin's own calendar storage, never your desktop's \
             calendars. Allowed privately, each app gets a calendar of its own that no other \
             app sees."
        }
        Group::CallLog => {
            "Allowed, apps share Droiduin's own call log: this computer makes no calls. \
             Allowed privately, each app gets a call log of its own that no other app sees."
        }
        Group::Phone => "This computer has no phone: apps see none.",
        Group::Sms => "Allowed privately, apps see no messages.",
        Group::Camera => "Allowed privately, apps see a placeholder picture, not your camera.",
        Group::Microphone => "Allowed privately, apps record silence.",
        Group::NearbyDevices => "Allowed privately, apps find no devices nearby.",
        Group::BodySensors | Group::PhysicalActivity => {
            "Allowed privately, apps get no sensor readings."
        }
        Group::Notifications => {
            "Allowed, the app's notifications show on your desktop. Allowed privately, the app \
             believes notifications are on, but none are shown."
        }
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

/// How many accesses the Recent access card lists.
const RECENT: usize = 15;

/// The accesses in `log` by the apps `installed` accepts, newest first. The log keeps each
/// app's last access to each group, so an app shows once per group.
fn recent(log: &AccessLog, installed: impl Fn(&str) -> bool) -> Vec<(&str, Group, u64)> {
    let mut all: Vec<_> = log
        .apps
        .iter()
        .filter(|(pkg, _)| installed(pkg))
        .flat_map(|(pkg, groups)| groups.iter().map(|(&g, &ms)| (pkg.as_str(), g, ms)))
        .collect();
    all.sort_by_key(|&(_, _, ms)| Reverse(ms));
    all
}

pub struct PrivacyPage {
    prefix: prefix::Prefix,
    prefs: Entity<Prefs>,
    place_name: Entity<InputState>,
    coordinates: Entity<InputState>,
    /// Why the typed place was not taken, if it wasn't.
    place_error: Option<SharedString>,
    /// Whether the machine has a location service; `None` until known, or if it can't be
    /// asked.
    location_service: Option<bool>,
    access: AccessLog,
    toc: Toc,
    _subscriptions: Vec<Subscription>,
}

impl EventEmitter<OpenApp> for PrivacyPage {}

impl PrivacyPage {
    /// The page's sections, for the sidebar.
    pub fn toc(&self) -> &Toc {
        &self.toc
    }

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
                .placeholder("Latitude, longitude, or a map link")
                .default_value(format!("{}, {}", place.latitude, place.longitude))
        });
        let on_enter = |this: &mut Self,
                        _: &Entity<InputState>,
                        e: &InputEvent,
                        window: &mut Window,
                        cx: &mut Context<Self>| {
            if matches!(e, InputEvent::PressEnter { .. }) {
                this.use_typed_place(window, cx);
            }
        };
        cx.spawn(async move |page, cx| {
            let found = cx
                .background_spawn(async { system::location_source::available() })
                .await
                .inspect_err(|e| eprintln!("hub: location service not asked: {e}"))
                .ok();
            _ = page.update(cx, |page, cx| {
                page.location_service = found;
                cx.notify();
            });
        })
        .detach();
        let log = settings::access_log_path(&prefix.root);
        // Watched before the first read, so no access falls between the two.
        let changes = crate::packages::watch(&log);
        let access = AccessLog::load(&log).unwrap_or_default();
        match changes {
            Ok(changes) => cx
                .spawn(async move |page, cx| {
                    while changes.recv().await.is_ok() {
                        let access = AccessLog::load(&log).unwrap_or_default();
                        let alive = page.update(cx, |page, cx| {
                            page.access = access;
                            cx.notify();
                        });
                        if alive.is_err() {
                            break;
                        }
                    }
                })
                .detach(),
            Err(e) => eprintln!("hub: watching {} failed: {e}", log.display()),
        }
        PrivacyPage {
            toc: Toc::new(&[
                "New requests",
                "Custom location",
                "Recent access",
                "Permissions",
                "Storage",
                "Device identity",
            ]),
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
            location_service: None,
            access,
        }
    }

    fn set_place(&mut self, place: Place, cx: &mut Context<Self>) {
        eprintln!("hub: custom location {place:?}");
        self.place_error = None;
        self.prefs
            .update(cx, |p, cx| p.edit_permissions(cx, |ps| ps.stand_in = place));
    }

    /// The Recent access section: what the apps in `installed` last used, newest first.
    fn recent_access(
        &self,
        installed: &[prefix::packages::Package],
        cx: &mut Context<Self>,
    ) -> gpui::Div {
        let find = |pkg: &str| installed.iter().find(|p| p.name == pkg);
        let all = recent(&self.access, |pkg| find(pkg).is_some());
        let card = if all.is_empty() {
            Card::new().child(ui::empty(
                IconName::EyeOff,
                "No recent permission access recorded yet",
                cx,
            ))
        } else {
            let rows = all.iter().take(RECENT).map(|&(pkg, group, ms)| {
                let name = find(pkg).map_or(pkg, |p| &p.label).to_owned();
                let open = pkg.to_owned();
                Row::new(name.clone())
                    .leading(AppIcon::new(pkg, &name, 32.))
                    .description(last_access(group, ms))
                    .control(
                        Button::new(SharedString::from(format!("recent-{pkg}-{}", group.key())))
                            .label("App settings")
                            .icon(Icon::new(Lucide::ChevronRight))
                            .small()
                            .outline()
                            .accessibility_label(format!("{name} settings"))
                            .on_click(cx.listener(move |_, _, _, cx| {
                                eprintln!("hub: privacy: open {open}");
                                cx.emit(OpenApp(open.clone()));
                            })),
                    )
            });
            Card::new().children(rows).when(all.len() > RECENT, |card| {
                card.child(ui::block(ui::muted(
                    format!("Showing the {RECENT} most recent of {}.", all.len()),
                    cx,
                )))
            })
        };
        ui::section(
            "Recent access",
            "The last time each app used your real location, camera, microphone, contacts or calendar. Uses of the \
             made-up data it gets when allowed privately aren't listed.",
            cx,
        )
        .child(card)
    }

    fn use_typed_place(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let name = self.place_name.read(cx).value().trim().to_owned();
        let typed = self.coordinates.read(cx).value().to_string();
        let parsed = settings::parse_coordinates(&typed)
            .ok_or(map_link::LinkError::NoCoordinates)
            .or_else(|_| map_link::coordinates(&typed));
        match parsed {
            Ok((latitude, longitude)) => {
                // A link shows as the coordinates it gave.
                self.coordinates.update(cx, |s, cx| {
                    s.set_value(format!("{latitude}, {longitude}"), window, cx)
                });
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
            Err(map_link::LinkError::Short) => {
                self.place_error = Some(
                    "Short links can't be opened here: open it in your browser and paste the \
                     full link from the address bar."
                        .into(),
                );
                cx.notify();
            }
            Err(map_link::LinkError::NoCoordinates) => {
                self.place_error = Some(
                    "Type the latitude and longitude in degrees, like 48.8566, 2.3522, or paste \
                     a map link."
                        .into(),
                );
                cx.notify();
            }
        }
    }
}

impl Render for PrivacyPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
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
        let typed = v_flex()
            .gap_2()
            .child(
                h_flex()
                    .gap_2()
                    .flex_wrap()
                    .child(div().w_48().child(Input::new(&self.place_name)))
                    .child(div().w_64().child(Input::new(&self.coordinates)))
                    .child(
                        Button::new("place-custom")
                            .label("Use this place")
                            .outline()
                            .on_click(
                                cx.listener(|this, _, window, cx| this.use_typed_place(window, cx)),
                            ),
                    ),
            )
            .when_some(self.place_error.clone(), |d, e| {
                d.child(Label::new(e).text_sm().text_color(cx.theme().danger))
            });

        let play_services = play_services_installed(&installed);
        let groups = Group::ALL.into_iter().filter_map(|group| {
            let apps: Vec<_> = perms
                .apps
                .iter()
                // Only installed apps: an app's entry can outlive it (see `prefs`).
                .filter(|(pkg, a)| {
                    a.declared.contains(&group) && installed.iter().any(|p| &p.name == *pkg)
                })
                .collect();
            if apps.is_empty() {
                return None;
            }
            let rows = apps.into_iter().map(|(pkg, app)| {
                let grant = app.grants.get(&group).copied();
                let name = label(pkg);
                let note = match grant {
                    None => Some(not_asked(group, perms.new_requests)),
                    _ => {
                        play_services_note(&perms, play_services, pkg, group, grant).map(Into::into)
                    }
                };
                Row::new(name.clone())
                    .leading(AppIcon::new(pkg, &name, 32.))
                    .description_opt(note)
                    .control(grant_choice(&self.prefs, pkg, group, grant))
            });
            Some(
                Card::new()
                    .header(
                        group.label(),
                        Some(card_meaning(group, self.location_service).into()),
                    )
                    .children(rows),
            )
        });

        let recent_access = self.recent_access(&installed, cx);
        let toc = &self.toc;
        Page::new("privacy-page", "Privacy")
            .scroll(toc.scroll())
            .description(
                "Allowed privately, an app works as if allowed, but sees made-up data you \
                 control instead of yours.",
            )
            .children(sandbox::status_note(&self.prefix))
            .child(
                toc.section(
                    0,
                    ui::section(
                        "New permission requests",
                        "What an app gets the first time it asks for a permission such as your \
                     location or contacts.",
                        cx,
                    )
                    .child(
                        Card::new().child(ui::block(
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
                        )),
                    ),
                ),
            )
            .child(
                toc.section(
                    1,
                    ui::section(
                        "Custom location",
                        format!(
                            "Apps you allow privately see this place instead of where you are: \
                         {} ({:.4}, {:.4}).",
                            place.name, place.latitude, place.longitude
                        ),
                        cx,
                    )
                    .child(
                        Card::new()
                            .child(ui::block(presets))
                            .child(ui::block(typed)),
                    ),
                ),
            )
            .child(toc.section(2, recent_access))
            .child(
                toc.section(
                    3,
                    ui::section(
                        "Permissions",
                        "Each permission and the apps that use it. Permissions with nothing real \
                     to share on a desktop (phone, SMS, sensors, ...) can only be allowed \
                     privately.",
                        cx,
                    )
                    .child(v_flex().gap_4().children(groups)),
                ),
            )
            .child(toc.section(4, sandbox::storage_section(&self.prefs, cx)))
            .child(toc.section(5, crate::device::default_section(&self.prefs, cx)))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn location_card_says_when_there_is_no_location_service() {
        assert!(card_meaning(Group::Location, Some(false)).contains("no location service"));
        for known in [None, Some(true)] {
            assert_eq!(
                card_meaning(Group::Location, known),
                grant_meaning(Group::Location)
            );
        }
        assert_eq!(
            card_meaning(Group::Camera, Some(false)),
            grant_meaning(Group::Camera)
        );
    }

    #[test]
    fn following_the_background_default_says_what_it_gives() {
        assert_eq!(follow_default(false, false), "Use default (Allowed)");
        assert_eq!(follow_default(false, true), "Use default (Allowed)");
        assert_eq!(follow_default(true, false), "Use default (Disabled)");
        assert_eq!(follow_default(true, true), "Use default (Allowed — system)");
    }

    #[test]
    fn new_request_options_cover_every_default_once() {
        for n in NewRequests::ALL {
            assert_eq!(NEW_REQUESTS.iter().filter(|(v, _)| *v == n).count(), 1);
        }
    }

    /// Allowing Google Play services location asks first; an app allowed location hears that
    /// Google Play services may still give it the stand-in, until Google Play services is
    /// allowed too.
    #[test]
    fn play_services_location_warns_both_ways() {
        let loc = Group::Location;
        assert!(asks_before(
            PLAY_SERVICES,
            loc,
            Some(Grant::Private),
            Grant::Allow
        ));
        assert!(asks_before(PLAY_SERVICES, loc, None, Grant::Allow));
        assert!(!asks_before(
            PLAY_SERVICES,
            loc,
            Some(Grant::Allow),
            Grant::Allow
        ));
        assert!(!asks_before(PLAY_SERVICES, loc, None, Grant::Private));
        assert!(!asks_before(
            PLAY_SERVICES,
            Group::Camera,
            None,
            Grant::Allow
        ));
        assert!(!asks_before("org.example.maps", loc, None, Grant::Allow));

        let mut perms = Permissions::default();
        let app = "org.example.maps";
        let allow = Some(Grant::Allow);
        assert!(play_services_note(&perms, true, app, loc, allow).is_some());
        assert!(play_services_note(&perms, false, app, loc, allow).is_none());
        assert!(play_services_note(&perms, true, app, loc, Some(Grant::Private)).is_none());
        assert!(play_services_note(&perms, true, PLAY_SERVICES, loc, allow).is_none());
        perms.set_grant(PLAY_SERVICES, loc, allow);
        assert!(play_services_note(&perms, true, app, loc, allow).is_none());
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
    fn recent_access_is_newest_first_for_installed_apps() {
        let mut log = AccessLog::default();
        for (pkg, group, ms) in [
            ("a", Group::Camera, 1),
            ("a", Group::Location, 3),
            ("b", Group::Camera, 2),
            ("gone", Group::Camera, 4),
        ] {
            log.apps.entry(pkg.into()).or_default().insert(group, ms);
        }
        assert_eq!(
            recent(&log, |pkg| pkg != "gone"),
            [
                ("a", Group::Location, 3),
                ("b", Group::Camera, 2),
                ("a", Group::Camera, 1),
            ]
        );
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
