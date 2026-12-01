//! The Networking page's Activity section: the network activity log (`settings::netlog`),
//! off by default, turned on for every app or for one. It lists each app's recorded
//! connections, lookups and blocked attempts; an app's detail shows its destinations and
//! domains (optionally the blocked ones only), with quick actions that block an address for
//! that app (an IP block rule, `settings::firewall`) or a domain for every app (a blocked
//! domain, `settings::dns`), and a button that clears its log.
//!
//! Turning the log off for an app, or for all apps, deletes the entries it no longer
//! records ([`stopped`]); the app's broker, if it runs, deletes them too when it sees the
//! change. The logs are read off the UI thread whenever the page reads its status again.

use std::{collections::HashMap, net::IpAddr, path::PathBuf};

use gpui::{App, Context, ParentElement as _, SharedString, Styled as _, Window, div};
use gpui_component::{
    ActiveTheme as _, Disableable as _, Icon, Sizable as _, StyledExt as _,
    button::{Button, ButtonVariants as _},
    h_flex,
    switch::Switch,
};
use gpui_kit_assets::IconName as Lucide;
use settings::{
    Permissions,
    dns::DomainRule,
    firewall::{BlockRule, Transport},
    netlog::{self, Answer, Entry, Key, Outcome, Via},
};

use super::{NetworkingPage, Scope, add_rule};
use crate::ui::{self, AppIcon, Card, Row};

/// The most entries an app's detail shows (the latest).
const SHOWN: usize = 200;

/// What an app's log holds, in short.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub(super) struct Summary {
    pub connections: u64,
    pub queries: u64,
    pub blocked: u64,
    /// When something was last recorded (Unix seconds).
    pub last: u64,
}

impl Summary {
    fn of(entries: &[Entry]) -> Summary {
        let mut s = Summary::default();
        for e in entries {
            match e.key {
                Key::Connection { .. } => s.connections += e.count,
                Key::Query { .. } => s.queries += e.count,
            }
            if e.blocked() {
                s.blocked += e.count;
            }
            s.last = s.last.max(e.last);
        }
        s
    }
}

/// The section's part of the page's state.
pub(super) struct ActivityState {
    dir: PathBuf,
    summaries: HashMap<String, Summary>,
    /// The app whose detail shows.
    selected: Option<String>,
    /// Its entries, latest first.
    entries: Vec<Entry>,
    blocked_only: bool,
    /// Set until the page has scrolled to the section (opened from an app's page).
    pub jump: bool,
}

/// What a read of the logs found.
#[derive(Debug, Default, PartialEq)]
pub(super) struct Read {
    summaries: HashMap<String, Summary>,
    entries: Vec<Entry>,
}

impl ActivityState {
    pub(super) fn new(prefix: &prefix::Prefix) -> ActivityState {
        ActivityState {
            dir: netlog::dir(&prefix.root),
            summaries: HashMap::new(),
            selected: None,
            entries: Vec::new(),
            blocked_only: false,
            jump: false,
        }
    }

    /// What to read, off the UI thread: the directory and the selected app.
    pub(super) fn to_read(&self) -> (PathBuf, Option<String>) {
        (self.dir.clone(), self.selected.clone())
    }

    /// Takes what [`read`] found; whether it changed.
    pub(super) fn take(&mut self, read: Read, selected: Option<String>) -> bool {
        if selected != self.selected {
            return false;
        }
        let changed = read.summaries != self.summaries || read.entries != self.entries;
        self.summaries = read.summaries;
        self.entries = read.entries;
        changed
    }

    /// Whether the section shows times ("Last 5 min ago"): some app has a log.
    pub(super) fn shows_times(&self) -> bool {
        !self.summaries.is_empty()
    }

    /// Shows `package`'s detail.
    pub(super) fn select(&mut self, package: &str) {
        if self.selected.as_deref() != Some(package) {
            self.selected = Some(package.to_owned());
            self.entries.clear();
        }
    }
}

/// Reads every app's log in `dir` (its summary), and `selected`'s entries.
pub(super) fn read(dir: &std::path::Path, selected: Option<&str>) -> Read {
    let now = now();
    let mut out = Read::default();
    for package in netlog::packages(dir) {
        let entries = netlog::read(dir, &package, now).unwrap_or_default();
        out.summaries.insert(package.clone(), Summary::of(&entries));
        if selected == Some(package.as_str()) {
            out.entries = entries;
        }
    }
    out
}

fn now() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_secs())
}

/// The packages among `packages` whose log `before` recorded and `after` doesn't: their
/// entries are deleted.
pub(super) fn stopped(
    before: &Permissions,
    after: &Permissions,
    packages: &[String],
) -> Vec<String> {
    packages
        .iter()
        .filter(|p| before.activity_logged(p) && !after.activity_logged(p))
        .cloned()
        .collect()
}

/// The quick action "block this address" for `package`: a rule for `ip` alone, that app's.
pub(super) fn block_address(p: &mut Permissions, package: &str, ip: IpAddr) {
    let rule = BlockRule {
        ip,
        len: if ip.is_ipv4() { 32 } else { 128 },
        transport: None,
        ports: None,
    };
    add_rule(p, &Scope::App(package.to_owned()), rule);
}

/// The quick action "block this domain": the name, for every app (as blocked domains are).
pub(super) fn block_domain(p: &mut Permissions, name: &str) {
    if let Some(rule) = DomainRule::parse(name)
        && !p.dns.blocked.contains(&rule)
    {
        p.dns.blocked.push(rule);
    }
}

/// How long ago `at` was, at `now`: "just now", "5 min ago", "3 h ago", "2 days ago".
fn ago(at: u64, now: u64) -> String {
    let secs = now.saturating_sub(at);
    match secs {
        0..60 => "just now".into(),
        60..3600 => format!("{} min ago", secs / 60),
        3600..86_400 => format!("{} h ago", secs / 3600),
        86_400..172_800 => "1 day ago".into(),
        _ => format!("{} days ago", secs / 86_400),
    }
}

fn times(count: u64) -> String {
    match count {
        1 => "once".into(),
        n => format!("{n} times"),
    }
}

/// An entry's title and description, as its row shows them.
fn describe(e: &Entry, now: u64) -> (String, String) {
    let seen = format!("{}, last {}", times(e.count), ago(e.last, now));
    match &e.key {
        Key::Connection {
            transport,
            ip,
            port,
            outcome,
            via,
        } => {
            let transport = match transport {
                Some(Transport::Tcp) => "TCP",
                Some(Transport::Udp) => "UDP",
                None => "Other",
            };
            let title = match (ip, e.detail.is_empty()) {
                (None, _) => "Any address".to_owned(),
                (Some(IpAddr::V6(v6)), true) => format!("[{v6}]:{port}"),
                (Some(ip), true) => format!("{ip}:{port}"),
                (Some(ip), false) => format!("{} ({ip}) port {port}", e.detail),
            };
            let outcome = match outcome {
                Outcome::Allowed => "allowed".to_owned(),
                Outcome::Rule(rule) => format!("blocked by the rule {rule}"),
                // 0.0.0.0 or ::, what a blocked domain's lookup answers.
                Outcome::Host if ip.is_some_and(|ip| ip.is_unspecified()) => {
                    "refused: the address of a blocked domain".to_owned()
                }
                Outcome::Host => "refused: a service of this computer".to_owned(),
                Outcome::NoAccess => "blocked: no network access".to_owned(),
                Outcome::Failed(e) => format!("failed ({e})"),
            };
            let via = match via {
                Via::Direct => "",
                Via::Vpn => " through the VPN",
                Via::Socks => " through the SOCKS proxy",
            };
            (title, format!("{transport}, {outcome}{via}. {seen}."))
        }
        Key::Query {
            name,
            qtype,
            answer,
        } => {
            let kind = match qtype {
                1 => "A".to_owned(),
                28 => "AAAA".to_owned(),
                5 => "CNAME".to_owned(),
                33 => "SRV".to_owned(),
                16 => "TXT".to_owned(),
                65 => "HTTPS".to_owned(),
                12 => "PTR".to_owned(),
                n => format!("type {n}"),
            };
            let answer = match answer {
                Answer::Answered if e.detail.is_empty() => "no addresses".to_owned(),
                Answer::Answered => e.detail.replace(',', ", "),
                Answer::Blocked => "blocked domain".to_owned(),
                Answer::NoName => "no such name".to_owned(),
                Answer::Failed => "lookup failed".to_owned(),
            };
            (
                format!("Lookup {name}"),
                format!("{kind}: {answer}. {seen}."),
            )
        }
    }
}

impl NetworkingPage {
    /// Shows `package`'s activity, and scrolls to the section once drawn.
    pub fn show_activity(&mut self, package: &str, cx: &mut Context<Self>) {
        self.activity.select(package);
        self.activity.jump = true;
        self.refresh(cx);
        cx.notify();
    }

    /// Turns the log on or off for every app (`package` `None`) or one; entries the log no
    /// longer records are deleted.
    fn set_logging(&mut self, package: Option<String>, on: bool, cx: &mut Context<Self>) {
        eprintln!(
            "hub: activity log {} = {on}",
            package.as_deref().unwrap_or("all apps")
        );
        let before = self.prefs.read(cx).permissions().clone();
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| match &package {
                None => ps.activity_log = on,
                Some(pkg) => ps.apps.entry(pkg.clone()).or_default().activity_log = on,
            })
        });
        let after = self.prefs.read(cx).permissions();
        let logged = netlog::packages(&self.activity.dir);
        for gone in stopped(&before, after, &logged) {
            self.clear_log(&gone);
        }
        self.refresh(cx);
    }

    fn clear_log(&mut self, package: &str) {
        eprintln!("hub: clear activity log {package}");
        if let Err(e) = netlog::clear(&self.activity.dir, package) {
            eprintln!("hub: clearing the activity log of {package} failed: {e}");
        }
        self.activity.summaries.remove(package);
        if self.activity.selected.as_deref() == Some(package) {
            self.activity.entries.clear();
        }
    }

    pub(super) fn activity_section(&self, cx: &mut Context<Self>) -> gpui::Div {
        let perms = self.prefs.read(cx).permissions();
        let all = perms.activity_log;
        let switch_all = Switch::new("activity-all")
            .checked(all)
            .accessibility_label("Record network activity of all apps")
            .on_click(cx.listener(|this, on: &bool, _, cx| this.set_logging(None, *on, cx)));
        let mut card = Card::new().child(
            Row::new("Record network activity of all apps")
                .description(
                    "Off by default. While on, Droiduin records which addresses apps connect \
                     to and which names they look up, kept on this computer for 7 days and \
                     shown only here. Apps can't read it. Turning it off deletes what was \
                     recorded.",
                )
                .control(switch_all),
        );
        let now = now();
        let using = self.apps.iter().filter(|(_, declared)| *declared);
        for (p, _) in using {
            let own = perms.apps.get(&p.name).is_some_and(|a| a.activity_log);
            let summary = self.activity.summaries.get(&p.name);
            let description = match (perms.activity_logged(&p.name), summary) {
                (_, Some(s)) => format!(
                    "{} connections, {} lookups, {} blocked. Last {}.",
                    s.connections,
                    s.queries,
                    s.blocked,
                    ago(s.last, now)
                ),
                (true, None) => "Recording: nothing yet.".to_owned(),
                (false, None) => "Not recorded.".to_owned(),
            };
            let (package, label) = (p.name.clone(), p.label.clone());
            let switch = Switch::new(SharedString::from(format!("activity-{}", p.name)))
                .checked(own || all)
                .disabled(all)
                .accessibility_label(SharedString::from(format!(
                    "Record network activity of {label}"
                )))
                .on_click(cx.listener(move |this, on: &bool, _, cx| {
                    this.set_logging(Some(package.clone()), *on, cx)
                }));
            let package = p.name.clone();
            let selected = self.activity.selected.as_deref() == Some(p.name.as_str());
            let details = Button::new(SharedString::from(format!("activity-show-{}", p.name)))
                .label(if selected { "Hide" } else { "Details" })
                .small()
                .outline()
                .disabled(summary.is_none() && !selected)
                .on_click(cx.listener(move |this, _, _, cx| {
                    match this.activity.selected.as_deref() == Some(package.as_str()) {
                        true => this.activity.selected = None,
                        false => this.activity.select(&package),
                    }
                    this.refresh(cx);
                    cx.notify();
                }));
            card = card.child(
                Row::new(p.label.clone())
                    .leading(AppIcon::new(&p.name, &p.label, 32.))
                    .description(description)
                    .control(h_flex().gap_2().child(details).child(switch)),
            );
        }
        let section = ui::section(
            "Activity",
            "What your apps reach on the network and the names they look up, NetGuard-style. \
             Recorded only while you turn it on.",
            cx,
        )
        .child(card);
        match self.activity.selected.clone() {
            Some(package) => section.child(self.detail_card(&package, now, cx)),
            None => section,
        }
    }

    fn detail_card(&self, package: &str, now: u64, cx: &mut Context<Self>) -> Card {
        let label = self.label(package).to_owned();
        let blocked_only = self.activity.blocked_only;
        let shown: Vec<&Entry> = self
            .activity
            .entries
            .iter()
            .filter(|e| !blocked_only || e.blocked())
            .take(SHOWN)
            .collect();
        let filter = Switch::new("activity-blocked-only")
            .checked(blocked_only)
            .label("Blocked only")
            .small()
            .on_click(cx.listener(|this, on: &bool, _, cx| {
                this.activity.blocked_only = *on;
                cx.notify();
            }));
        let owned = package.to_owned();
        let clear = Button::new("activity-clear")
            .label("Clear log")
            .small()
            .outline()
            .on_click(cx.listener(move |this, _, _, cx| {
                this.clear_log(&owned);
                cx.notify();
            }));
        let perms = self.prefs.read(cx).permissions();
        let header = h_flex()
            .gap_3()
            .flex_wrap()
            .child(
                div()
                    .flex_1()
                    .font_semibold()
                    .child(format!("{label}: network activity")),
            )
            .child(filter)
            .child(clear);
        let mut card = Card::new().child(ui::block(header));
        if shown.is_empty() {
            let text = match blocked_only {
                true => "Nothing blocked.",
                false => "Nothing recorded.",
            };
            return card.child(ui::block(ui::muted(text, cx)));
        }
        for (i, e) in shown.into_iter().enumerate() {
            let (title, description) = describe(e, now);
            let action = match &e.key {
                Key::Connection { ip: Some(ip), .. } => {
                    let ip = *ip;
                    let ruled = perms.blocked_for(package).any(|r| {
                        r.matches(ip, 0, None) && r.ports.is_none() && r.transport.is_none()
                    });
                    let owned = package.to_owned();
                    (!ruled).then(|| {
                        Button::new(SharedString::from(format!("activity-block-{i}")))
                            .label("Block address")
                            .small()
                            .ghost()
                            .accessibility_label(format!("Block {ip} for {label}"))
                            .on_click(cx.listener(move |this, _, _, cx| {
                                eprintln!("hub: block address {ip} for {owned}");
                                let owned = owned.clone();
                                this.prefs.update(cx, |p, cx| {
                                    p.edit_permissions(cx, |ps| block_address(ps, &owned, ip))
                                });
                            }))
                    })
                }
                Key::Query { name, answer, .. } if *answer != Answer::Blocked => {
                    let name = name.clone();
                    let listed =
                        DomainRule::parse(&name).is_some_and(|r| perms.dns.blocked.contains(&r));
                    (!listed && DomainRule::parse(&name).is_some()).then(|| {
                        Button::new(SharedString::from(format!("activity-block-{i}")))
                            .label("Block domain")
                            .small()
                            .ghost()
                            .accessibility_label(format!("Block {name} for every app"))
                            .on_click(cx.listener(move |this, _, _, cx| {
                                eprintln!("hub: block domain {name}");
                                let name = name.clone();
                                this.prefs.update(cx, |p, cx| {
                                    p.edit_permissions(cx, |ps| block_domain(ps, &name))
                                });
                            }))
                    })
                }
                _ => None,
            };
            let icon = match (&e.key, e.blocked()) {
                (_, true) => Lucide::ShieldOff,
                (Key::Query { .. }, false) => Lucide::Search,
                (Key::Connection { .. }, false) => Lucide::ArrowUpRight,
            };
            let row = Row::new(title)
                .leading(Icon::new(icon).small().text_color(match e.blocked() {
                    true => cx.theme().danger,
                    false => cx.theme().muted_foreground,
                }))
                .description(description);
            card = card.child(match action {
                Some(button) => row.control(button),
                None => row,
            });
        }
        card
    }
}

/// The "Network activity" row of an app's page, whose button (`open`) shows the app's
/// activity on this page; `logged`: its activity is recorded.
pub fn view_row(
    package: &str,
    logged: bool,
    open: impl Fn(&gpui::ClickEvent, &mut Window, &mut App) + 'static,
) -> Row {
    Row::new("Network activity")
        .description(match logged {
            true => "Recorded: see what the app connects to and looks up.",
            false => "Not recorded. Turn it on to see what the app connects to and looks up.",
        })
        .control(
            Button::new(SharedString::from(format!("activity-open-{package}")))
                .label("Open")
                .icon(Icon::new(Lucide::ChevronRight))
                .small()
                .outline()
                .on_click(open),
        )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(key: Key, count: u64, last: u64) -> Entry {
        Entry {
            key,
            detail: String::new(),
            first: last,
            last,
            count,
        }
    }

    fn conn(outcome: Outcome) -> Key {
        Key::Connection {
            transport: Some(Transport::Tcp),
            ip: Some("192.0.2.7".parse().unwrap()),
            port: 443,
            outcome,
            via: Via::Direct,
        }
    }

    #[test]
    fn summaries_count_and_flag_blocked() {
        let entries = [
            entry(conn(Outcome::Allowed), 3, 10),
            entry(conn(Outcome::Rule("192.0.2.7".into())), 2, 30),
            entry(
                Key::Query {
                    name: "ads.test".into(),
                    qtype: 1,
                    answer: Answer::Blocked,
                },
                4,
                20,
            ),
        ];
        assert_eq!(
            Summary::of(&entries),
            Summary {
                connections: 5,
                queries: 4,
                blocked: 6,
                last: 30
            }
        );
    }

    #[test]
    fn quick_actions_add_rules_once() {
        let mut p = Permissions::default();
        let ip: IpAddr = "192.0.2.7".parse().unwrap();
        block_address(&mut p, "org.x", ip);
        block_address(&mut p, "org.x", ip);
        assert_eq!(
            settings::firewall::format_rules(&p.apps["org.x"].blocked),
            "192.0.2.7"
        );
        assert!(settings::firewall::blocked(
            p.blocked_for("org.x"),
            ip,
            443,
            Some(Transport::Tcp)
        ));
        assert!(p.blocked.is_empty());
        block_address(&mut p, "org.x", "2001:db8::1".parse().unwrap());
        assert_eq!(p.apps["org.x"].blocked[1].to_string(), "2001:db8::1");
        block_domain(&mut p, "ads.test");
        block_domain(&mut p, "ads.test");
        block_domain(&mut p, "not a name");
        assert_eq!(settings::dns::format_domains(&p.dns.blocked), "ads.test");
    }

    #[test]
    fn turning_off_deletes_what_is_no_longer_recorded() {
        let mut before = Permissions::default();
        before.apps.entry("org.x".into()).or_default().activity_log = true;
        before.activity_log = true;
        let packages = ["org.x".to_owned(), "org.y".to_owned()];
        // All apps off: org.x keeps its own.
        let mut after = before.clone();
        after.activity_log = false;
        assert_eq!(stopped(&before, &after, &packages), ["org.y"]);
        let mut off = after.clone();
        off.apps.get_mut("org.x").unwrap().activity_log = false;
        assert_eq!(stopped(&after, &off, &packages), ["org.x"]);
        assert!(stopped(&off, &before, &packages).is_empty());
    }

    #[test]
    fn rows_read_well() {
        let mut e = entry(conn(Outcome::Allowed), 1, 100);
        assert_eq!(
            describe(&e, 100),
            (
                "192.0.2.7:443".into(),
                "TCP, allowed. once, last just now.".into()
            )
        );
        e.detail = "a.test".into();
        e.count = 3;
        assert_eq!(describe(&e, 400).0, "a.test (192.0.2.7) port 443");
        assert!(describe(&e, 400).1.ends_with("3 times, last 5 min ago."));
        let q = Entry {
            detail: "192.0.2.7,2001:db8::7".into(),
            ..entry(
                Key::Query {
                    name: "a.test".into(),
                    qtype: 28,
                    answer: Answer::Answered,
                },
                1,
                0,
            )
        };
        assert_eq!(
            describe(&q, 3 * 86_400),
            (
                "Lookup a.test".into(),
                "AAAA: 192.0.2.7, 2001:db8::7. once, last 3 days ago.".into()
            )
        );
        assert_eq!(ago(0, 7200), "2 h ago");
    }
}
