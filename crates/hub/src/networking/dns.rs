//! The Networking page's DNS settings (`settings::dns`), which every running app's DNS
//! resolver applies from its next lookup: Private DNS (Off, Automatic, a provider's host
//! name, as Android's), custom DNS servers, blocked domains, blocklist subscriptions
//! ([`super::blocklists`]) and the apps the blocked domains don't apply to.
//!
//! A Private DNS host name also applies to apps a VPN app covers, as on Android, so a VPN
//! app that filters DNS (a local ad blocker) no longer sees their lookups: the page says so.

use std::{collections::HashMap, path::PathBuf, time::Duration};

use gpui::{
    AppContext as _, Context, Entity, ParentElement as _, SharedString, Styled as _, Subscription,
    Window, div, prelude::FluentBuilder as _,
};
use gpui_component::{
    ActiveTheme as _, Icon, IconName, Sizable as _,
    alert::Alert,
    button::{Button, ButtonVariants as _},
    h_flex,
    input::{Input, InputEvent, InputState},
    label::Label,
    v_flex,
};
use gpui_kit_assets::IconName as Lucide;
use settings::{
    Permissions,
    dns::{self, DomainRule, PrivateDnsMode},
};

use super::{
    NetworkingPage,
    blocklists::{self, ListState},
};
use crate::ui::{self, AppIcon, Card, Row};

/// How often stale subscriptions are looked for while the hub runs.
const CHECK_LISTS: Duration = Duration::from_secs(3600);

/// The DNS part of the page's state.
pub(super) struct DnsState {
    host: Entity<InputState>,
    servers: Entity<InputState>,
    domain: Entity<InputState>,
    list: Entity<InputState>,
    host_error: Option<SharedString>,
    servers_error: Option<SharedString>,
    domain_error: Option<SharedString>,
    list_error: Option<SharedString>,
    /// The subscriptions' states, by URL.
    lists: HashMap<String, ListState>,
    /// Where their compiled files are.
    dir: PathBuf,
}

impl DnsState {
    /// The state for `p`'s settings, and the subscriptions that keep the page following its
    /// inputs.
    pub(super) fn new(
        p: &Permissions,
        dir: PathBuf,
        window: &mut Window,
        cx: &mut Context<NetworkingPage>,
    ) -> (DnsState, Vec<Subscription>) {
        let host = cx.new(|cx| {
            InputState::new(window, cx)
                .placeholder("Provider host name, like dns.google")
                .default_value(p.dns.private_dns_host.clone())
        });
        let servers = cx.new(|cx| {
            InputState::new(window, cx)
                .placeholder("Addresses, like 9.9.9.9, 2620:fe::fe")
                .default_value(dns::format_servers(&p.dns.servers))
        });
        let domain = cx.new(|cx| {
            InputState::new(window, cx).placeholder("Domain, like ads.example.com or *.example.com")
        });
        let list = cx.new(|cx| {
            InputState::new(window, cx).placeholder("List address, like https://example.com/hosts")
        });
        let lists = p
            .dns
            .lists
            .iter()
            .map(|url| (url.clone(), blocklists::read(&dir, url)))
            .collect();
        let on_enter =
            |input: &Entity<InputState>,
             window: &mut Window,
             cx: &mut Context<NetworkingPage>,
             act: fn(&mut NetworkingPage, &mut Context<NetworkingPage>)| {
                cx.subscribe_in(input, window, move |this, _, e: &InputEvent, _, cx| {
                    if matches!(e, InputEvent::PressEnter { .. }) {
                        act(this, cx);
                    }
                })
            };
        let subscriptions = vec![
            on_enter(&host, window, cx, NetworkingPage::save_host),
            on_enter(&servers, window, cx, NetworkingPage::save_servers),
            on_enter(&domain, window, cx, NetworkingPage::add_domain),
            on_enter(&list, window, cx, NetworkingPage::add_list),
        ];
        let state = DnsState {
            host,
            servers,
            domain,
            list,
            host_error: None,
            servers_error: None,
            domain_error: None,
            list_error: None,
            lists,
            dir,
        };
        (state, subscriptions)
    }
}

impl NetworkingPage {
    /// Fetches the stale subscriptions now and every [`CHECK_LISTS`] while the hub runs.
    pub(super) fn keep_lists_fresh(&mut self, cx: &mut Context<Self>) {
        cx.spawn(async move |this, cx| {
            loop {
                let alive = this.update(cx, |p, cx| p.refresh_lists(true, cx));
                if alive.is_err() {
                    break;
                }
                cx.background_executor().timer(CHECK_LISTS).await;
            }
        })
        .detach();
    }

    /// Fetches every subscription (`only_stale`: those a day old or never fetched).
    fn refresh_lists(&mut self, only_stale: bool, cx: &mut Context<Self>) {
        let urls = self.prefs.read(cx).permissions().dns.lists.clone();
        for url in urls {
            if !only_stale || blocklists::stale(&self.dns.dir, &url) {
                self.fetch_list(url, cx);
            }
        }
    }

    /// Fetches `url`'s list off the UI thread.
    fn fetch_list(&mut self, url: String, cx: &mut Context<Self>) {
        let state = self.dns.lists.entry(url.clone()).or_default();
        if state.busy {
            return;
        }
        state.busy = true;
        cx.notify();
        let dir = self.dns.dir.clone();
        cx.spawn(async move |this, cx| {
            let fetched_url = url.clone();
            let result = cx
                .background_executor()
                .spawn(async move { blocklists::fetch(&dir, &fetched_url) })
                .await;
            _ = this.update(cx, |p, cx| {
                let state = p.dns.lists.entry(url.clone()).or_default();
                state.busy = false;
                match result {
                    Ok(info) => {
                        eprintln!("hub: blocklist {url}: {} domains", info.entries);
                        state.info = Some(info);
                        state.error = None;
                    }
                    Err(e) => {
                        eprintln!("hub: blocklist {url}: {e}");
                        state.error = Some(e);
                    }
                }
                cx.notify();
            });
        })
        .detach();
    }

    fn set_private_dns(&mut self, mode: PrivateDnsMode, cx: &mut Context<Self>) {
        if mode == PrivateDnsMode::Hostname
            && self
                .prefs
                .read(cx)
                .permissions()
                .dns
                .private_dns_host
                .is_empty()
        {
            // Stored once a valid name is saved, as Android's dialog does.
            self.dns.host_error = Some("Type the provider's host name and save it.".into());
            self.show_host = true;
            cx.notify();
            return;
        }
        eprintln!("hub: private dns {}", mode.key());
        self.show_host = mode == PrivateDnsMode::Hostname;
        self.dns.host_error = None;
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.dns.private_dns = mode)
        });
        cx.notify();
    }

    fn save_host(&mut self, cx: &mut Context<Self>) {
        let host = self.dns.host.read(cx).value().trim().to_ascii_lowercase();
        if dns::parse_provider(&host).is_none() {
            self.dns.host_error = Some(
                "Type a host name, like dns.google or one.one.one.one: an IP address doesn't \
                 work, as the certificate is checked against the name."
                    .into(),
            );
            cx.notify();
            return;
        }
        eprintln!("hub: private dns host {host}");
        self.dns.host_error = None;
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| {
                ps.dns.private_dns = PrivateDnsMode::Hostname;
                ps.dns.private_dns_host = host;
            })
        });
        cx.notify();
    }

    fn save_servers(&mut self, cx: &mut Context<Self>) {
        let text = self.dns.servers.read(cx).value().to_string();
        let servers = dns::parse_servers(&text);
        let typed = text.split(',').filter(|s| !s.trim().is_empty()).count();
        if servers.len() < typed {
            self.dns.servers_error =
                Some("Type IPv4 or IPv6 addresses, separated by commas.".into());
            cx.notify();
            return;
        }
        eprintln!("hub: dns servers {}", dns::format_servers(&servers));
        self.dns.servers_error = None;
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.dns.servers = servers)
        });
        cx.notify();
    }

    fn add_domain(&mut self, cx: &mut Context<Self>) {
        let text = self.dns.domain.read(cx).value().to_string();
        let Some(rule) = DomainRule::parse(&text) else {
            self.dns.domain_error = Some(
                "Type a domain, like ads.example.com, or *.example.com for it and every name \
                 under it."
                    .into(),
            );
            cx.notify();
            return;
        };
        eprintln!("hub: block domain {rule}");
        self.dns.domain_error = None;
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| {
                if !ps.dns.blocked.contains(&rule) {
                    ps.dns.blocked.push(rule)
                }
            })
        });
        cx.notify();
    }

    fn add_list(&mut self, cx: &mut Context<Self>) {
        let url = self.dns.list.read(cx).value().trim().to_owned();
        if !blocklists::valid_url(&url) {
            self.dns.list_error = Some(
                "Type the list's https:// address (http:// lists could be changed on the way)."
                    .into(),
            );
            cx.notify();
            return;
        }
        eprintln!("hub: blocklist add {url}");
        self.dns.list_error = None;
        let added = url.clone();
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| {
                if !ps.dns.lists.contains(&added) {
                    ps.dns.lists.push(added)
                }
            })
        });
        self.fetch_list(url, cx);
    }

    fn remove_list(&mut self, url: &str, cx: &mut Context<Self>) {
        eprintln!("hub: blocklist remove {url}");
        let owned = url.to_owned();
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.dns.lists.retain(|u| *u != owned))
        });
        blocklists::remove(&self.dns.dir, url);
        self.dns.lists.remove(url);
        cx.notify();
    }

    fn set_filtered(&mut self, package: String, filtered: bool, cx: &mut Context<Self>) {
        eprintln!("hub: {package} dns filter = {filtered}");
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| {
                ps.apps.entry(package).or_default().dns_filter_off = !filtered
            })
        });
    }

    pub(super) fn dns_section(&self, cx: &mut Context<Self>) -> gpui::Div {
        let p = self.prefs.read(cx).permissions();
        let mode = p.dns.private_dns;
        let strict = p.dns.strict_provider().map(|(h, _)| h.to_owned());
        let description = match (mode, &strict) {
            (PrivateDnsMode::Off, _) => "Apps' lookups go unencrypted to the DNS servers.",
            (PrivateDnsMode::Automatic, _) | (_, None) => {
                "Lookups are encrypted (DNS over TLS) when the DNS servers support it, and \
                 unencrypted otherwise."
            }
            (PrivateDnsMode::Hostname, Some(_)) => {
                "Lookups go encrypted to this provider only, its certificate checked; when it \
                 can't be reached, they fail."
            }
        };
        let options = [
            ("dns-off", "Off"),
            ("dns-automatic", "Automatic"),
            ("dns-hostname", "Provider host name"),
        ];
        let selected = match (mode, self.show_host) {
            (_, true) | (PrivateDnsMode::Hostname, _) => 2,
            (PrivateDnsMode::Off, _) => 0,
            (PrivateDnsMode::Automatic, _) => 1,
        };
        let entity = cx.entity();
        let choice = ui::segmented("private-dns", options, Some(selected), move |i, _, cx| {
            entity.update(cx, |p, cx| p.set_private_dns(PrivateDnsMode::ALL[i], cx))
        });
        let host_editor = (selected == 2).then(|| {
            let saved = strict
                .as_ref()
                .map(|h| format!("Using {h}."))
                .unwrap_or_else(|| "No provider saved yet.".into());
            v_flex()
                .gap_2()
                .child(
                    h_flex()
                        .gap_2()
                        .flex_wrap()
                        .child(div().w_72().child(Input::new(&self.dns.host)))
                        .child(
                            Button::new("dns-host-save")
                                .label("Save")
                                .outline()
                                .on_click(cx.listener(|this, _, _, cx| this.save_host(cx))),
                        ),
                )
                .child(ui::muted(saved, cx))
                .when_some(self.dns.host_error.clone(), |d, e| {
                    d.child(Label::new(e).text_sm().text_color(cx.theme().danger))
                })
        });
        let servers = v_flex()
            .gap_2()
            .child(
                h_flex()
                    .gap_2()
                    .flex_wrap()
                    .child(div().w_72().child(Input::new(&self.dns.servers)))
                    .child(
                        Button::new("dns-servers-save")
                            .label("Save")
                            .outline()
                            .on_click(cx.listener(|this, _, _, cx| this.save_servers(cx))),
                    ),
            )
            .when_some(self.dns.servers_error.clone(), |d, e| {
                d.child(Label::new(e).text_sm().text_color(cx.theme().danger))
            });
        let card = Card::new()
            .child(
                Row::new("Private DNS")
                    .description(description)
                    .control(choice)
                    .when_some(host_editor, |r, e| r.below(e)),
            )
            .child(
                Row::new("Custom DNS servers")
                    .description(
                        "Used instead of your computer's DNS servers; empty uses your \
                         computer's. Apps a VPN app covers use the VPN's. With a Private DNS \
                         provider, they only look its address up.",
                    )
                    .below(servers),
            );
        ui::section(
            "DNS",
            "How your apps look up names: every lookup goes through Droiduin.",
            cx,
        )
        .when(strict.is_some(), |s| {
            s.child(Alert::warning(
                "private-dns-vpn",
                "The provider also answers apps a VPN app covers, so VPN apps that filter DNS, \
                 such as local ad blockers, don't see their lookups. Blocked domains below \
                 still apply.",
            ))
        })
        .child(card)
    }

    pub(super) fn domains_section(&self, cx: &mut Context<Self>) -> gpui::Div {
        let p = self.prefs.read(cx).permissions();
        let error = |e: &Option<SharedString>| {
            e.clone()
                .map(|e| Label::new(e).text_sm().text_color(cx.theme().danger))
        };
        let add = v_flex()
            .gap_2()
            .child(
                h_flex()
                    .gap_2()
                    .flex_wrap()
                    .child(div().w_72().child(Input::new(&self.dns.domain)))
                    .child(
                        Button::new("domain-add")
                            .label("Block")
                            .outline()
                            .on_click(cx.listener(|this, _, _, cx| this.add_domain(cx))),
                    ),
            )
            .children(error(&self.dns.domain_error));
        let rules: Vec<Row> = p
            .dns
            .blocked
            .iter()
            .enumerate()
            .map(|(i, rule)| {
                let what = match rule.subdomains {
                    true => format!("{} and every name under it", rule.name),
                    false => "Only this name".into(),
                };
                let removed = rule.clone();
                Row::new(rule.to_string()).description(what).control(
                    Button::new(SharedString::from(format!("domain-remove-{i}")))
                        .icon(IconName::Close)
                        .small()
                        .ghost()
                        .accessibility_label(format!("Unblock {rule}"))
                        .tooltip("Remove")
                        .on_click(cx.listener(move |this, _, _, cx| {
                            eprintln!("hub: unblock domain {removed}");
                            let removed = removed.clone();
                            this.prefs.update(cx, |p, cx| {
                                p.edit_permissions(cx, |ps| {
                                    ps.dns.blocked.retain(|r| *r != removed)
                                })
                            });
                        })),
                )
            })
            .collect();
        let domains = Card::new().child(ui::block(add)).children(rules);

        let add_list = v_flex()
            .gap_2()
            .child(
                h_flex()
                    .gap_2()
                    .flex_wrap()
                    .child(div().w_72().child(Input::new(&self.dns.list)))
                    .child(
                        Button::new("list-add")
                            .label("Subscribe")
                            .outline()
                            .on_click(cx.listener(|this, _, _, cx| this.add_list(cx))),
                    )
                    .when(!p.dns.lists.is_empty(), |d| {
                        d.child(
                            Button::new("lists-refresh")
                                .label("Refresh all")
                                .ghost()
                                .on_click(
                                    cx.listener(|this, _, _, cx| this.refresh_lists(false, cx)),
                                ),
                        )
                    }),
            )
            .children(error(&self.dns.list_error));
        let lists: Vec<Row> = p
            .dns
            .lists
            .iter()
            .enumerate()
            .map(|(i, url)| {
                let state = self.dns.lists.get(url).cloned().unwrap_or_default();
                let (refresh, remove) = (url.clone(), url.clone());
                Row::new(url.clone())
                    .description(list_status(&state))
                    .control(
                        h_flex()
                            .gap_1()
                            .child(
                                Button::new(SharedString::from(format!("list-refresh-{i}")))
                                    .icon(Icon::new(Lucide::RefreshCw))
                                    .small()
                                    .ghost()
                                    .loading(state.busy)
                                    .accessibility_label(format!("Refresh {url}"))
                                    .tooltip("Refresh")
                                    .on_click(cx.listener(move |this, _, _, cx| {
                                        this.fetch_list(refresh.clone(), cx)
                                    })),
                            )
                            .child(
                                Button::new(SharedString::from(format!("list-remove-{i}")))
                                    .icon(IconName::Close)
                                    .small()
                                    .ghost()
                                    .accessibility_label(format!("Unsubscribe from {url}"))
                                    .tooltip("Remove")
                                    .on_click(cx.listener(move |this, _, _, cx| {
                                        this.remove_list(&remove, cx)
                                    })),
                            ),
                    )
            })
            .collect();
        let subscriptions = Card::new()
            .header(
                "Blocklist subscriptions",
                Some(
                    "Lists of domains in hosts or plain format, as ad blockers use, downloaded \
                     by Droiduin and refreshed daily."
                        .into(),
                ),
            )
            .child(ui::block(add_list))
            .children(lists);

        let exempt: Vec<(String, String)> = self
            .apps
            .iter()
            .filter(|(pkg, _)| !p.dns_filtered(&pkg.name))
            .map(|(pkg, _)| (pkg.name.clone(), pkg.label.clone()))
            .collect();
        let candidates: Vec<(String, String)> = self
            .apps
            .iter()
            .filter(|(pkg, declared)| *declared && p.dns_filtered(&pkg.name))
            .map(|(pkg, _)| (pkg.name.clone(), pkg.label.clone()))
            .collect();
        let mut options: Vec<SharedString> = vec!["Choose an app".into()];
        options.extend(
            candidates
                .iter()
                .map(|(_, label)| SharedString::from(label.clone())),
        );
        let entity = cx.entity();
        let picker = ui::menu_button(
            "dns-exempt",
            "Let an app look up blocked domains",
            options,
            0,
            move |i, _, cx| {
                if let Some((package, _)) = i.checked_sub(1).and_then(|i| candidates.get(i)) {
                    let package = package.clone();
                    entity.update(cx, |p, cx| p.set_filtered(package, false, cx));
                }
            },
        );
        let exempt_rows: Vec<Row> = exempt
            .into_iter()
            .map(|(package, label)| {
                let back = package.clone();
                Row::new(label.clone())
                    .leading(AppIcon::new(&package, &label, 32.))
                    .control(
                        Button::new(SharedString::from(format!("dns-exempt-remove-{package}")))
                            .icon(IconName::Close)
                            .small()
                            .ghost()
                            .accessibility_label(format!("Filter {label} again"))
                            .tooltip("Filter again")
                            .on_click(cx.listener(move |this, _, _, cx| {
                                this.set_filtered(back.clone(), true, cx)
                            })),
                    )
            })
            .collect();
        let exemptions = Card::new()
            .header(
                "Apps not filtered",
                Some("These apps look blocked domains up as any other.".into()),
            )
            .child(ui::block(picker))
            .children(exempt_rows);

        ui::section(
            "Blocked domains",
            "Names apps can't look up: they get 0.0.0.0, so connections to them fail at once. \
             This applies to apps a VPN app covers too.",
            cx,
        )
        .child(domains)
        .child(subscriptions)
        .child(exemptions)
    }
}

/// A subscription's status line.
fn list_status(state: &ListState) -> String {
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_secs());
    let mut out = match (&state.info, state.busy) {
        (_, true) => "Downloading…".to_owned(),
        (Some(info), _) => {
            let mut s = format!(
                "{} domains, updated {}",
                info.entries,
                crate::ago::ago(now.saturating_sub(info.fetched))
            );
            if info.skipped > 0 {
                let first = info.first_error.as_deref().unwrap_or("");
                s.push_str(&format!(". {} lines skipped ({first})", info.skipped));
            }
            s
        }
        (None, _) => "Not downloaded yet".to_owned(),
    };
    if let Some(e) = &state.error {
        out.push_str(&format!(". Last download failed: {e}"));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use settings::blocklist::Info;

    #[test]
    fn list_status_lines() {
        assert_eq!(list_status(&ListState::default()), "Not downloaded yet");
        let state = ListState {
            info: Some(Info {
                url: "u".into(),
                fetched: 0,
                entries: 12,
                skipped: 2,
                first_error: Some("line 3: x y".into()),
            }),
            error: Some("timed out".into()),
            busy: false,
        };
        let line = list_status(&state);
        assert!(line.starts_with("12 domains, updated "), "{line}");
        assert!(line.contains("2 lines skipped (line 3: x y)"), "{line}");
        assert!(line.ends_with("Last download failed: timed out"), "{line}");
        let busy = ListState {
            busy: true,
            ..state
        };
        assert!(list_status(&busy).starts_with("Downloading…"));
    }
}
