//! The Networking page: the network Droiduin apps see ([`status`]: the computer's
//! connection and the running Android VPN, read again when [`watch`] sees a change while
//! the page shows), each app's network access, the IP block rules for every app and for one app
//! (`settings::firewall`), and the DNS settings ([`dns`]: Private DNS, custom servers,
//! blocked domains and blocklist subscriptions, [`blocklists`]) and the proxies ([`proxy`]:
//! Android's HTTP proxy, Droiduin's SOCKS5 proxy), and the network activity log
//! ([`activity`]: off by default, per app or for all apps; its "Last …" times redrawn every
//! [`TICK`] while the page shows them). Settings go to `permissions.toml` through [`Prefs`], and each
//! running app's network broker applies them at once: rules to its next connection or
//! unconnected UDP send, access taken away by stopping the app (Android stops an app whose
//! runtime permission is revoked; GrapheneOS's Network permission is one), access given
//! back to its next socket. The access switch ([`access_row`]) is shared with an app's page.
//!
//! An app's network access is the effect of Android's INTERNET permission: an app whose
//! manifest declares it holds it unless switched off here; an app that doesn't declare it
//! has none and gets no switch, as on Android. Apps with Full access run outside the
//! sandbox and its network broker, so neither the switch nor the rules apply to them.

mod activity;
mod blocklists;
mod dns;
mod proxy;
pub mod status;
mod system_wide;
mod watch;

use std::{collections::HashMap, time::Duration};

use gpui::{
    App, AppContext as _, Context, Entity, EventEmitter, IntoElement, ParentElement as _, Render,
    SharedString, Styled as _, Subscription, Window, div, prelude::FluentBuilder as _,
};
use gpui_component::{
    ActiveTheme as _, Disableable as _, Icon, IconName, Sizable as _,
    button::{Button, ButtonVariants as _},
    h_flex,
    input::{Input, InputEvent, InputState},
    label::Label,
    switch::Switch,
    v_flex,
};
use gpui_kit_assets::IconName as Lucide;
use prefix::packages::Package;
use settings::{Permissions, firewall::BlockRule};

pub use self::activity::view_row as activity_row;
use self::status::Status;
use crate::{
    monitor::OpenApp,
    prefs::Prefs,
    privacy,
    toc::Toc,
    ui::{self, AppIcon, Card, Page, Row},
};

/// How often the activity's times ("5 min ago") are redrawn while the page shows them.
const TICK: Duration = Duration::from_secs(60);
/// How often the whole-computer service's state is read while it is on.
const POLL: Duration = Duration::from_secs(2);

/// The permission whose effect the access switch is.
const INTERNET: &str = "android.permission.INTERNET";

/// The "Network access" row of `package`, for an app whose manifest declares the INTERNET
/// permission (`declared`); `None` for one that doesn't: it has no network and, as on
/// Android, no switch.
pub fn access_row(prefs: &Entity<Prefs>, package: &str, declared: bool, cx: &App) -> Option<Row> {
    const LABEL: &str = "Network access";
    if !declared {
        return None;
    }
    let p = prefs.read(cx).permissions();
    let switch = access_switch(prefs, package, "network", LABEL.into(), cx);
    let description = match p.full_access(package) {
        true => {
            "The app has Full access: it runs outside the sandbox, so this switch and the \
             block rules don't apply to it."
        }
        false => {
            "Lets the app use the internet and your local network. Turning it off stops the \
             app if it runs; it then can't connect anywhere."
        }
    };
    Some(Row::new(LABEL).description(description).control(switch))
}

/// The switch of `package`'s network access (element id `<id>-<package>`).
fn access_switch(
    prefs: &Entity<Prefs>,
    package: &str,
    id: &str,
    label: SharedString,
    cx: &App,
) -> Switch {
    let on = prefs.read(cx).permissions().network_allowed(package);
    let (prefs, owned) = (prefs.clone(), package.to_owned());
    Switch::new(SharedString::from(format!("{id}-{package}")))
        .checked(on)
        .accessibility_label(label)
        .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
            let on = *on;
            eprintln!("hub: {owned} network = {on}");
            prefs.update(cx, |p, cx| {
                p.edit_permissions(cx, |ps| {
                    ps.apps.entry(owned.clone()).or_default().network_off = !on
                })
            });
        })
}

/// Whether the app in `app_dir` declares the INTERNET permission.
pub fn declares_internet(app_dir: &std::path::Path) -> bool {
    system::index::Index::read(app_dir)
        .uses
        .iter()
        .any(|p| p == INTERNET)
}

/// Where a block rule applies: every app, or one.
#[derive(Debug, Clone, PartialEq, Eq)]
enum Scope {
    All,
    App(String),
}

/// The block rules, every app's first, then each app's in package order.
fn rules(p: &Permissions) -> Vec<(Scope, BlockRule)> {
    let all = p.blocked.iter().map(|r| (Scope::All, *r));
    let apps = p.apps.iter().flat_map(|(package, app)| {
        app.blocked
            .iter()
            .map(move |r| (Scope::App(package.clone()), *r))
    });
    all.chain(apps).collect()
}

/// Adds `rule` for `scope` (once).
fn add_rule(p: &mut Permissions, scope: &Scope, rule: BlockRule) {
    let list = match scope {
        Scope::All => &mut p.blocked,
        Scope::App(package) => &mut p.apps.entry(package.clone()).or_default().blocked,
    };
    if !list.contains(&rule) {
        list.push(rule);
    }
}

/// Removes `rule` from `scope`.
fn remove_rule(p: &mut Permissions, scope: &Scope, rule: BlockRule) {
    match scope {
        Scope::All => p.blocked.retain(|r| *r != rule),
        Scope::App(package) => {
            if let Some(app) = p.apps.get_mut(package) {
                app.blocked.retain(|r| *r != rule);
            }
        }
    }
}

pub struct NetworkingPage {
    prefix: prefix::Prefix,
    prefs: Entity<Prefs>,
    status: Status,
    system_wide: system_wide::State,
    /// A timer reads the whole-computer service's state.
    polling: bool,
    /// The helper is being switched (its password prompt may be open).
    switching: bool,
    /// Why the last switch failed.
    switch_error: Option<SharedString>,
    /// Installed apps, by label, with whether each declares the INTERNET permission.
    apps: Vec<(Package, bool)>,
    /// Whether an app declares INTERNET, by package and install time, so an app's index is
    /// read once per install.
    declared: HashMap<(String, u64), bool>,
    shown: bool,
    /// [`watch`] runs (from the first show on).
    watching: bool,
    /// The activity's times are redrawn (the loop ends at its next turn once they aren't
    /// shown).
    ticking: bool,
    rule: Entity<InputState>,
    /// The rule's scope: 0 every app, else the app at `apps[i - 1]`.
    scope: usize,
    /// Why the typed rule was not taken, if it wasn't.
    rule_error: Option<SharedString>,
    dns: dns::DnsState,
    proxy: proxy::ProxyState,
    activity: activity::ActivityState,
    /// The provider host name editor shows (Private DNS's host name mode chosen, or being
    /// set up).
    show_host: bool,
    toc: Toc,
    _subscriptions: Vec<Subscription>,
}

impl EventEmitter<OpenApp> for NetworkingPage {}

impl NetworkingPage {
    pub fn new(
        prefix: prefix::Prefix,
        prefs: Entity<Prefs>,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> Self {
        let rule = cx.new(|cx| {
            InputState::new(window, cx).placeholder("Address or range, like 203.0.113.0/24")
        });
        let permissions = prefs.read(cx).permissions().clone();
        let dir = blocklists::system_dir(&prefix);
        let (dns, dns_subscriptions) = dns::DnsState::new(&permissions, dir, window, cx);
        let (proxy, proxy_subscriptions) =
            proxy::ProxyState::new(&permissions, &prefix, window, cx);
        let mut subscriptions = vec![
            cx.observe(&prefs, |_, _, cx| cx.notify()),
            cx.subscribe_in(&rule, window, |this, _, e: &InputEvent, _, cx| {
                if matches!(e, InputEvent::PressEnter { .. }) {
                    this.add_typed_rule(cx);
                }
            }),
        ];
        subscriptions.extend(dns_subscriptions);
        subscriptions.extend(proxy_subscriptions);
        let mut page = NetworkingPage {
            toc: Toc::new(&[
                "Status",
                "Network access",
                "Block rules",
                "DNS",
                "Blocked domains",
                "Proxy",
                "Activity",
            ]),
            _subscriptions: subscriptions,
            show_host: permissions.dns.private_dns == settings::dns::PrivateDnsMode::Hostname,
            dns,
            proxy,
            activity: activity::ActivityState::new(&prefix),
            status: Status::default(),
            system_wide: system_wide::State::default(),
            polling: false,
            switching: false,
            switch_error: None,
            apps: Vec::new(),
            declared: HashMap::new(),
            shown: false,
            watching: false,
            ticking: false,
            rule,
            scope: 0,
            rule_error: None,
            prefix,
            prefs,
        };
        page.read_apps();
        page.keep_lists_fresh(cx);
        page
    }

    /// The page's sections, for the sidebar.
    pub fn toc(&self) -> &Toc {
        &self.toc
    }

    /// The page shows or not: while it shows, what it reads is read again when [`watch`]
    /// sees a change.
    pub fn set_shown(&mut self, shown: bool, cx: &mut Context<Self>) {
        if self.shown == shown {
            return;
        }
        self.shown = shown;
        if !shown {
            return;
        }
        self.refresh(cx);
        self.tick(cx);
        self.poll_system_wide(cx);
        if self.watching {
            return;
        }
        self.watching = true;
        let changes = watch::start(&self.prefix.root);
        cx.spawn(async move |this, cx| {
            while changes.recv().await.is_ok() {
                let alive = this.update(cx, |p, cx| {
                    if p.shown {
                        p.refresh(cx);
                    }
                });
                if alive.is_err() {
                    break;
                }
            }
        })
        .detach();
    }

    /// Redraws the activity's times every [`TICK`] while the page shows any (reading the
    /// logs again too: entries older than they keep drop out).
    fn tick(&mut self, cx: &mut Context<Self>) {
        if self.ticking || !self.shown || !self.activity.shows_times() {
            return;
        }
        self.ticking = true;
        cx.spawn(async move |this, cx| {
            loop {
                cx.background_executor().timer(TICK).await;
                let go_on = this.update(cx, |p, cx| {
                    p.ticking = p.shown && p.activity.shows_times();
                    if p.ticking {
                        p.refresh(cx);
                        cx.notify();
                    }
                    p.ticking
                });
                if !matches!(go_on, Ok(true)) {
                    break;
                }
            }
        })
        .detach();
    }

    /// Reads the installed apps and, off the UI thread, the status and the activity logs.
    fn refresh(&mut self, cx: &mut Context<Self>) {
        if self.read_apps() {
            cx.notify();
        }
        let root = self.prefix.root.clone();
        let (dir, selected) = self.activity.to_read();
        cx.spawn(async move |this, cx| {
            let (status, system_wide, read, selected) = cx
                .background_executor()
                .spawn(async move {
                    let read = activity::read(&dir, selected.as_deref());
                    let system_wide = system_wide::State::read();
                    (Status::read(&root), system_wide, read, selected)
                })
                .await;
            _ = this.update(cx, |p, cx| {
                let mut changed = p.activity.take(read, selected);
                if p.status != status || p.system_wide != system_wide {
                    p.status = status;
                    p.system_wide = system_wide;
                    p.poll_system_wide(cx);
                    changed = true;
                }
                if changed {
                    p.tick(cx);
                    cx.notify();
                }
            });
        })
        .detach();
    }

    /// Reads the installed apps again; whether they changed.
    fn read_apps(&mut self) -> bool {
        let mut installed =
            prefix::packages::read(&self.prefix.packages_list()).unwrap_or_default();
        installed.sort_by_key(|p| p.label.to_lowercase());
        let apps: Vec<(Package, bool)> = installed
            .into_iter()
            .map(|p| {
                let app_dir = self.prefix.app_dir(&p.name);
                let declared = *self
                    .declared
                    .entry((p.name.clone(), p.install_time_ms))
                    .or_insert_with(|| declares_internet(&app_dir));
                (p, declared)
            })
            .collect();
        let changed = apps.len() != self.apps.len()
            || apps
                .iter()
                .zip(&self.apps)
                .any(|((a, x), (b, y))| a.name != b.name || a.label != b.label || x != y);
        if changed {
            let scoped = self.scope_package().map(str::to_owned);
            self.apps = apps;
            self.scope = scoped
                .and_then(|s| self.apps.iter().position(|(p, _)| p.name == s))
                .map_or(0, |i| i + 1);
        }
        changed
    }

    fn scope_package(&self) -> Option<&str> {
        let i = self.scope.checked_sub(1)?;
        self.apps.get(i).map(|(p, _)| p.name.as_str())
    }

    fn label<'a>(&'a self, package: &'a str) -> &'a str {
        self.apps
            .iter()
            .find(|(p, _)| p.name == package)
            .map_or(package, |(p, _)| p.label.as_str())
    }

    fn add_typed_rule(&mut self, cx: &mut Context<Self>) {
        let text = self.rule.read(cx).value().trim().to_owned();
        let Some(rule) = BlockRule::parse(&text) else {
            self.rule_error = Some(
                "Type an IPv4 or IPv6 address or range, optionally tcp or udp and a port or \
                 port range: 203.0.113.0/24, 2001:db8::/32 udp, 192.0.2.7 tcp 443."
                    .into(),
            );
            cx.notify();
            return;
        };
        let scope = match self.scope_package() {
            Some(package) => Scope::App(package.to_owned()),
            None => Scope::All,
        };
        eprintln!("hub: block {rule} for {scope:?}");
        self.rule_error = None;
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| add_rule(ps, &scope, rule))
        });
        cx.notify();
    }

    fn set_system_wide(&mut self, on: bool, cx: &mut Context<Self>) {
        self.switching = true;
        self.switch_error = None;
        cx.notify();
        cx.spawn(async move |this, cx| {
            let done = cx
                .background_executor()
                .spawn(async move { system_wide::set(on) })
                .await;
            _ = this.update(cx, |p, cx| {
                p.switching = false;
                p.switch_error = done.err().map(|e| e.to_string().into());
                p.refresh(cx);
                cx.notify();
            });
        })
        .detach();
    }

    /// While it is on and the page shows, follows the service: its changes are not all
    /// network changes.
    fn poll_system_wide(&mut self, cx: &mut Context<Self>) {
        if self.polling || !self.shown || !self.system_wide.on {
            return;
        }
        self.polling = true;
        cx.spawn(async move |this, cx| {
            loop {
                cx.background_executor().timer(POLL).await;
                let go_on = this.update(cx, |p, cx| {
                    let now = system_wide::State::read();
                    if now != p.system_wide {
                        p.system_wide = now;
                        cx.notify();
                    }
                    p.polling = p.shown && now.on;
                    p.polling
                });
                if !matches!(go_on, Ok(true)) {
                    break;
                }
            }
        })
        .detach();
    }

    /// The whole-computer switch.
    fn system_wide_row(&self, cx: &mut Context<Self>) -> Row {
        let state = self.system_wide;
        let description: SharedString = match &self.switch_error {
            Some(why) => why.clone(),
            None => state.describe().into(),
        };
        let switch = Switch::new("vpn-system-wide")
            .checked(state.on)
            .disabled(self.switching || !state.installed)
            .accessibility_label("Use for the whole computer")
            .on_click(cx.listener(|p, on: &bool, _, cx| p.set_system_wide(*on, cx)));
        Row::new("Use for the whole computer")
            .description(description)
            .control(switch)
    }

    fn status_section(&self, cx: &mut Context<Self>) -> gpui::Div {
        let connection = match &self.status.link {
            Some(link) if link.up => Row::new("Connection").description(format!(
                "Online through {} ({}).",
                link.kind.label(),
                link.name
            )),
            Some(link) => Row::new("Connection").description(format!(
                "Offline: {} ({}) is down.",
                link.kind.label(),
                link.name
            )),
            None => Row::new("Connection").description("Offline: this computer has no network."),
        };
        let connection = connection.control(
            div()
                .text_sm()
                .text_color(match self.status.online() {
                    true => cx.theme().success,
                    false => cx.theme().danger,
                })
                .child(if self.status.online() {
                    "Online"
                } else {
                    "Offline"
                }),
        );
        let mut card = Card::new().child(connection);
        match &self.status.vpn {
            Some(vpn) => {
                let label = self.label(&vpn.owner).to_owned();
                let name = match vpn.session.is_empty() {
                    true => label.clone(),
                    false => format!("{} ({label})", vpn.session),
                };
                let owner = vpn.owner.clone();
                card = card
                    .child(
                        Row::new(format!("Android VPN: {name}"))
                            .leading(AppIcon::new(&vpn.owner, &label, 32.))
                            .description("Carries the traffic of the Droiduin apps it covers.")
                            .control(
                                Button::new("vpn-app")
                                    .label("App settings")
                                    .icon(Icon::new(Lucide::ChevronRight))
                                    .small()
                                    .outline()
                                    .on_click(cx.listener(move |_, _, _, cx| {
                                        cx.emit(OpenApp(owner.clone()))
                                    })),
                            ),
                    )
                    .children(privacy::vpn(&self.prefs, &vpn.owner, cx));
            }
            None => {
                card =
                    card.child(Row::new("Android VPN").description("None: no app runs a VPN now."))
            }
        }
        card = card.child(self.system_wide_row(cx));
        ui::section(
            "Status",
            "The network your Droiduin apps see: your computer's connection, and an Android \
             VPN app's tunnel for the apps it covers.",
            cx,
        )
        .child(card)
    }

    fn access_section(&self, cx: &mut Context<Self>) -> gpui::Div {
        let using: Vec<&Package> = self
            .apps
            .iter()
            .filter(|(_, declared)| *declared)
            .map(|(p, _)| p)
            .collect();
        let others = self.apps.len() - using.len();
        let mut description = String::from(
            "Apps that ask to use the network have it unless you turn it off. Turning it off \
             stops the app if it runs.",
        );
        if others > 0 {
            description.push_str(&match others {
                1 => " 1 app doesn't ask for the network and has none.".to_owned(),
                n => format!(" {n} apps don't ask for the network and have none."),
            });
        }
        let card =
            match using.is_empty() {
                true => Card::new().child(ui::block(ui::muted(
                    "No installed app uses the network.",
                    cx,
                ))),
                false => {
                    Card::new().children(using.into_iter().map(|p| {
                        let full = self.prefs.read(cx).permissions().full_access(&p.name);
                        let label = format!("Network access for {}", p.label).into();
                        Row::new(p.label.clone())
                    .leading(AppIcon::new(&p.name, &p.label, 32.))
                    .description_opt(full.then_some(
                        "Full access: outside the sandbox, the network settings don't apply.",
                    ))
                    .control(access_switch(&self.prefs, &p.name, "network-list", label, cx))
                    }))
                }
            };
        ui::section("Network access", description, cx).child(card)
    }

    fn rules_section(&self, cx: &mut Context<Self>) -> gpui::Div {
        let perms = self.prefs.read(cx).permissions();
        let mut scopes: Vec<SharedString> = vec!["All apps".into()];
        scopes.extend(
            self.apps
                .iter()
                .map(|(p, _)| SharedString::from(p.label.clone())),
        );
        let entity = cx.entity();
        let add = v_flex()
            .gap_2()
            .child(
                h_flex()
                    .gap_2()
                    .flex_wrap()
                    .child(div().w_72().child(Input::new(&self.rule)))
                    .child(ui::menu_button(
                        "rule-scope",
                        "Apply the rule to",
                        scopes,
                        self.scope,
                        move |i, _, cx| {
                            entity.update(cx, |p, cx| {
                                p.scope = i;
                                cx.notify();
                            })
                        },
                    ))
                    .child(
                        Button::new("rule-add")
                            .label("Block")
                            .outline()
                            .on_click(cx.listener(|this, _, _, cx| this.add_typed_rule(cx))),
                    ),
            )
            .when_some(self.rule_error.clone(), |d, e| {
                d.child(Label::new(e).text_sm().text_color(cx.theme().danger))
            });
        let rows: Vec<Row> = rules(perms)
            .into_iter()
            .enumerate()
            .map(|(i, (scope, rule))| {
                let applies = match &scope {
                    Scope::All => "All apps".to_owned(),
                    Scope::App(package) => self.label(package).to_owned(),
                };
                Row::new(rule.to_string()).description(applies).control(
                    Button::new(SharedString::from(format!("rule-remove-{i}")))
                        .icon(IconName::Close)
                        .small()
                        .ghost()
                        .accessibility_label(format!("Remove the rule {rule}"))
                        .tooltip("Remove")
                        .on_click(cx.listener(move |this, _, _, cx| {
                            eprintln!("hub: unblock {rule} for {scope:?}");
                            let scope = scope.clone();
                            this.prefs.update(cx, |p, cx| {
                                p.edit_permissions(cx, |ps| remove_rule(ps, &scope, rule))
                            });
                        })),
                )
            })
            .collect();
        let card = Card::new().child(ui::block(add));
        let card = match rows.is_empty() {
            true => card.child(ui::block(ui::muted(
                "No rules: apps reach every address your network does.",
                cx,
            ))),
            false => card.children(rows),
        };
        ui::section(
            "Block rules",
            "Addresses apps can't reach: connections to them fail at once, as to a host with \
             no route, and so do UDP datagrams sent to them, also through a VPN.",
            cx,
        )
        .child(card)
    }
}

impl Render for NetworkingPage {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let status = self.status_section(cx);
        let access = self.access_section(cx);
        let rules = self.rules_section(cx);
        let dns = self.dns_section(cx);
        let domains = self.domains_section(cx);
        let proxy = self.proxy_section(cx);
        let activity = self.activity_section(cx);
        if std::mem::take(&mut self.activity.jump) {
            // Once drawn (its place measured), the next frame scrolls to it.
            let page = cx.entity();
            window.on_next_frame(move |window, cx| {
                page.update(cx, |p, _| p.toc.jump(6, window));
            });
        }
        let toc = &self.toc;
        Page::new("networking-page", "Networking")
            .scroll(toc.scroll())
            .description(
                "How your Droiduin apps reach the network. Changes apply to running apps at once.",
            )
            .children(crate::sandbox::status_note(&self.prefix))
            .child(toc.section(0, status))
            .child(toc.section(1, access))
            .child(toc.section(2, rules))
            .child(toc.section(3, dns))
            .child(toc.section(4, domains))
            .child(toc.section(5, proxy))
            .child(toc.section(6, activity))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rule(t: &str) -> BlockRule {
        BlockRule::parse(t).unwrap()
    }

    #[test]
    fn rules_are_listed_added_and_removed_per_scope() {
        let mut p = Permissions::default();
        let org = Scope::App("org.x".into());
        add_rule(&mut p, &Scope::All, rule("203.0.113.0/24"));
        add_rule(&mut p, &org, rule("192.0.2.7 tcp 443"));
        add_rule(&mut p, &Scope::All, rule("2001:db8::/32 udp"));
        // Once per scope.
        add_rule(&mut p, &Scope::All, rule("203.0.113.0/24"));
        add_rule(&mut p, &org, rule("203.0.113.0/24"));
        let listed: Vec<(Scope, String)> = rules(&p)
            .into_iter()
            .map(|(s, r)| (s, r.to_string()))
            .collect();
        assert_eq!(
            listed,
            [
                (Scope::All, "203.0.113.0/24".to_owned()),
                (Scope::All, "2001:db8::/32 udp".to_owned()),
                (org.clone(), "192.0.2.7 tcp 443".to_owned()),
                (org.clone(), "203.0.113.0/24".to_owned()),
            ]
        );
        remove_rule(&mut p, &Scope::All, rule("203.0.113.0/24"));
        remove_rule(
            &mut p,
            &Scope::App("com.gone".into()),
            rule("192.0.2.7 tcp 443"),
        );
        assert_eq!(p.blocked, [rule("2001:db8::/32 udp")]);
        // The app's own rule of the same address stays.
        assert_eq!(p.blocked_for("org.x").count(), 3);
        remove_rule(&mut p, &org, rule("192.0.2.7 tcp 443"));
        assert_eq!(p.apps["org.x"].blocked, [rule("203.0.113.0/24")]);
    }

    #[test]
    fn internet_comes_from_the_index() {
        let dir = std::env::temp_dir().join(format!("hub-net-index-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        assert!(!declares_internet(&dir));
        let mut index = system::index::Index {
            uses: vec!["android.permission.CAMERA".into(), INTERNET.into()],
            ..Default::default()
        };
        index.write(&dir).unwrap();
        assert!(declares_internet(&dir));
        index.uses.pop();
        index.write(&dir).unwrap();
        assert!(!declares_internet(&dir));
        std::fs::remove_dir_all(&dir).unwrap();
    }
}
