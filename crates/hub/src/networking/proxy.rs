//! The Networking page's proxies (`settings::proxy`), which every running app's network
//! broker and framework apply at once:
//!
//! - **HTTP proxy**, Android's (a Wi-Fi network's proxy settings): None or Manual (host,
//!   port, hosts that bypass it), validated as Android's dialog does. Apps that honor the
//!   system proxy use it, and so does WebView (from the app's next start); others connect
//!   directly, as on Android. No PAC (proxy auto-config) URL: evaluating one needs a
//!   JavaScript engine.
//! - **SOCKS5 proxy**, Droiduin's: off or on (host, port, optional user name and password,
//!   kept in a file of their own only the hub and the brokers read). Every app TCP connection
//!   that leaves through the computer's network goes through it; UDP and DNS lookups don't.
//!   While it is on, "Block traffic the proxy can't carry" (on by default) refuses apps' UDP
//!   and ping traffic instead of letting it go around the proxy (DNS to Droiduin's resolver
//!   and a VPN's tunnel excepted).

use gpui::{
    AppContext as _, Context, Entity, ParentElement as _, SharedString, Styled as _, Subscription,
    Window, div, prelude::FluentBuilder as _,
};
use gpui_component::{
    ActiveTheme as _,
    button::Button,
    h_flex,
    input::{Input, InputEvent, InputState},
    label::Label,
    switch::Switch,
    v_flex,
};
use settings::{
    Permissions,
    proxy::{self, Invalid, Server, SocksLogin},
};

use super::NetworkingPage;
use crate::ui::{self, Card, Row};

/// The proxy part of the page's state.
pub(super) struct ProxyState {
    http_host: Entity<InputState>,
    http_port: Entity<InputState>,
    bypass: Entity<InputState>,
    socks_host: Entity<InputState>,
    socks_port: Entity<InputState>,
    user: Entity<InputState>,
    password: Entity<InputState>,
    http_error: Option<SharedString>,
    socks_error: Option<SharedString>,
    /// The HTTP proxy's editor shows (Manual chosen, or being set up).
    show_http: bool,
    /// The SOCKS proxy's editor shows (on, or being set up).
    show_socks: bool,
    /// Whether a SOCKS login is saved.
    has_login: bool,
}

impl ProxyState {
    /// The state for `p`'s settings and the login saved in `prefix`, and the subscriptions
    /// that save on Enter.
    pub(super) fn new(
        p: &Permissions,
        prefix: &prefix::Prefix,
        window: &mut Window,
        cx: &mut Context<NetworkingPage>,
    ) -> (ProxyState, Vec<Subscription>) {
        let login = SocksLogin::load(&proxy::socks_login_path(&prefix.root))
            .ok()
            .flatten();
        let mut input = |placeholder: &'static str, value: String, masked: bool| {
            cx.new(|cx| {
                InputState::new(window, cx)
                    .placeholder(placeholder)
                    .masked(masked)
                    .default_value(value)
            })
        };
        let http = p.proxy.http.as_ref();
        let socks = p.proxy.socks.as_ref();
        let port = |s: Option<&Server>| s.map(|s| s.port.to_string()).unwrap_or_default();
        let host = |s: Option<&Server>| s.map(|s| s.host.clone()).unwrap_or_default();
        let state = ProxyState {
            http_host: input("Host, like proxy.example.com", host(http), false),
            http_port: input("Port, like 8080", port(http), false),
            bypass: input(
                "Bypass for, like example.com, *.example.org",
                p.proxy.http_bypass.join(", "),
                false,
            ),
            socks_host: input("Host, like 127.0.0.1", host(socks), false),
            socks_port: input("Port, like 1080", port(socks), false),
            user: input(
                "User name (optional)",
                login.as_ref().map(|l| l.user.clone()).unwrap_or_default(),
                false,
            ),
            password: input(
                "Password (optional)",
                login
                    .as_ref()
                    .map(|l| l.password.clone())
                    .unwrap_or_default(),
                true,
            ),
            http_error: None,
            socks_error: None,
            show_http: http.is_some(),
            show_socks: socks.is_some(),
            has_login: login.is_some(),
        };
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
        let mut subscriptions = Vec::new();
        for input in [&state.http_host, &state.http_port, &state.bypass] {
            subscriptions.push(on_enter(input, window, cx, NetworkingPage::save_http_proxy));
        }
        for input in [
            &state.socks_host,
            &state.socks_port,
            &state.user,
            &state.password,
        ] {
            subscriptions.push(on_enter(input, window, cx, NetworkingPage::save_socks));
        }
        (state, subscriptions)
    }
}

impl NetworkingPage {
    fn set_http_manual(&mut self, manual: bool, cx: &mut Context<Self>) {
        self.proxy.show_http = manual;
        self.proxy.http_error = None;
        if manual {
            if self.prefs.read(cx).permissions().proxy.http.is_none() {
                // Stored once a valid host and port are saved, as Android's dialog does.
                self.proxy.http_error = Some("Type the proxy's host and port and save.".into());
            }
        } else {
            eprintln!("hub: http proxy none");
            self.prefs.update(cx, |p, cx| {
                p.edit_permissions(cx, |ps| ps.proxy.http = None)
            });
        }
        cx.notify();
    }

    fn save_http_proxy(&mut self, cx: &mut Context<Self>) {
        let host = self.proxy.http_host.read(cx).value().to_string();
        let port = self.proxy.http_port.read(cx).value().to_string();
        let bypass = self.proxy.bypass.read(cx).value().to_string();
        let saved = Server::http(&host, &port).and_then(|s| Ok((s, proxy::parse_bypass(&bypass)?)));
        let (server, bypass) =
            match saved {
                Ok(saved) => saved,
                Err(e) => {
                    self.proxy.http_error = Some(match e {
                    Invalid::Host => {
                        "Type a host name or IPv4 address, like proxy.example.com or \
                         192.168.1.10."
                    }
                    Invalid::Port => "Type a port from 1 to 65535.",
                    Invalid::Bypass => {
                        "Type host names separated by commas; * matches any characters, like \
                         *.example.com."
                    }
                }
                .into());
                    cx.notify();
                    return;
                }
            };
        eprintln!("hub: http proxy {server}, bypass {}", bypass.join(", "));
        self.proxy.http_error = None;
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| {
                ps.proxy.http = Some(server);
                ps.proxy.http_bypass = bypass;
            })
        });
        cx.notify();
    }

    fn set_socks(&mut self, on: bool, cx: &mut Context<Self>) {
        self.proxy.show_socks = on;
        self.proxy.socks_error = None;
        if on {
            if self.prefs.read(cx).permissions().proxy.socks.is_none() {
                self.proxy.socks_error = Some("Type the proxy's host and port and save.".into());
            }
        } else {
            eprintln!("hub: socks proxy off");
            self.prefs.update(cx, |p, cx| {
                p.edit_permissions(cx, |ps| ps.proxy.socks = None)
            });
        }
        cx.notify();
    }

    fn save_socks(&mut self, cx: &mut Context<Self>) {
        let read =
            |input: &Entity<InputState>, cx: &Context<Self>| input.read(cx).value().to_string();
        let host = read(&self.proxy.socks_host, cx);
        let port = read(&self.proxy.socks_port, cx);
        let login = SocksLogin {
            user: read(&self.proxy.user, cx),
            password: read(&self.proxy.password, cx),
        };
        let error = |this: &mut Self, e: &str, cx: &mut Context<Self>| {
            this.proxy.socks_error = Some(SharedString::from(e.to_owned()));
            cx.notify();
        };
        let server = match Server::socks(&host, &port) {
            Ok(server) => server,
            Err(Invalid::Port) => return error(self, "Type a port from 1 to 65535.", cx),
            Err(_) => {
                return error(
                    self,
                    "Type a host name or IP address, like 127.0.0.1, [::1] or proxy.example.com.",
                    cx,
                );
            }
        };
        let none = login.user.is_empty() && login.password.is_empty();
        if !none && !login.valid() {
            return error(
                self,
                "Type both a user name and a password (up to 255 bytes each), or neither.",
                cx,
            );
        }
        let path = proxy::socks_login_path(&self.prefix.root);
        if let Err(e) = SocksLogin::save(&path, (!none).then_some(&login)) {
            return error(self, &format!("The login could not be saved: {e}"), cx);
        }
        self.proxy.has_login = !none;
        eprintln!("hub: socks proxy {server}, login {}", !none);
        self.proxy.socks_error = None;
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.proxy.socks = Some(server))
        });
        cx.notify();
    }

    fn set_block_unproxied(&mut self, on: bool, cx: &mut Context<Self>) {
        eprintln!("hub: block traffic the proxy can't carry {on}");
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.proxy.block_unproxied = on)
        });
        cx.notify();
    }

    pub(super) fn proxy_section(&self, cx: &mut Context<Self>) -> gpui::Div {
        let p = &self.prefs.read(cx).permissions().proxy;
        let error = |e: &Option<SharedString>| {
            e.clone()
                .map(|e| Label::new(e).text_sm().text_color(cx.theme().danger))
        };
        let field = |input: &Entity<InputState>, width: gpui::Div| width.child(Input::new(input));
        let entity = cx.entity();
        let http_choice = ui::segmented(
            "http-proxy",
            [("http-proxy-none", "None"), ("http-proxy-manual", "Manual")],
            Some(usize::from(self.proxy.show_http)),
            move |i, _, cx| entity.update(cx, |p, cx| p.set_http_manual(i == 1, cx)),
        );
        let http_description = match &p.http {
            Some(server) => format!(
                "Apps that use the system proxy, and WebView, connect through {server}. Others \
                 connect directly, as on Android. WebView follows a change from the app's \
                 next start."
            ),
            None => "Apps connect directly.".to_owned(),
        };
        let http_editor = self.proxy.show_http.then(|| {
            v_flex()
                .gap_2()
                .child(
                    h_flex()
                        .gap_2()
                        .flex_wrap()
                        .child(field(&self.proxy.http_host, div().w_72()))
                        .child(field(&self.proxy.http_port, div().w_32())),
                )
                .child(
                    h_flex()
                        .gap_2()
                        .flex_wrap()
                        .child(field(&self.proxy.bypass, div().w_72()))
                        .child(
                            Button::new("http-proxy-save")
                                .label("Save")
                                .outline()
                                .on_click(cx.listener(|this, _, _, cx| this.save_http_proxy(cx))),
                        ),
                )
                .children(error(&self.proxy.http_error))
        });
        let entity = cx.entity();
        let socks_switch = Switch::new("socks-proxy")
            .checked(self.proxy.show_socks)
            .accessibility_label("SOCKS5 proxy")
            .on_click(move |on: &bool, _, cx| {
                let on = *on;
                entity.update(cx, |p, cx| p.set_socks(on, cx))
            });
        let socks_description = match &p.socks {
            Some(server) => format!(
                "Every app's TCP connections go through {server}{}, including a VPN app's own \
                 connection but not the traffic inside its tunnel. {} When the proxy can't be \
                 reached, connections fail.",
                if self.proxy.has_login {
                    ", with your user name and password"
                } else {
                    ""
                },
                if p.block_unproxied {
                    "UDP (such as calls and QUIC) can't go through it and is blocked; DNS \
                     lookups go directly."
                } else {
                    "UDP (such as calls and QUIC) and DNS lookups don't: they go directly."
                }
            ),
            None => "Off.".to_owned(),
        };
        let entity = cx.entity();
        let block_switch = Switch::new("socks-block-unproxied")
            .checked(p.block_unproxied)
            .accessibility_label("Block traffic the proxy can't carry")
            .on_click(move |on: &bool, _, cx| {
                let on = *on;
                entity.update(cx, |p, cx| p.set_block_unproxied(on, cx))
            });
        let block_row = p.socks.is_some().then(|| {
            Row::new("Block traffic the proxy can't carry")
                .description(
                    "Apps' UDP and ping traffic (calls, QUIC, games) is refused instead of \
                     going around the proxy. DNS lookups through Droiduin's resolver still go \
                     directly, and a VPN's tunnel is not affected.",
                )
                .control(block_switch)
        });
        let socks_editor = self.proxy.show_socks.then(|| {
            v_flex()
                .gap_2()
                .child(
                    h_flex()
                        .gap_2()
                        .flex_wrap()
                        .child(field(&self.proxy.socks_host, div().w_72()))
                        .child(field(&self.proxy.socks_port, div().w_32())),
                )
                .child(
                    h_flex()
                        .gap_2()
                        .flex_wrap()
                        .child(div().w_48().child(Input::new(&self.proxy.user)))
                        .child(
                            div()
                                .w_48()
                                .child(Input::new(&self.proxy.password).mask_toggle()),
                        )
                        .child(
                            Button::new("socks-proxy-save")
                                .label("Save")
                                .outline()
                                .on_click(cx.listener(|this, _, _, cx| this.save_socks(cx))),
                        ),
                )
                .children(error(&self.proxy.socks_error))
        });
        let card = Card::new()
            .child(
                Row::new("HTTP proxy")
                    .description(http_description)
                    .control(http_choice)
                    .when_some(http_editor, |r, e| r.below(e)),
            )
            .child(
                Row::new("SOCKS5 proxy")
                    .description(socks_description)
                    .control(socks_switch)
                    .when_some(socks_editor, |r, e| r.below(e)),
            )
            .children(block_row);
        ui::section(
            "Proxy",
            "Android's HTTP proxy, as on a phone's Wi-Fi network, and Droiduin's SOCKS5 proxy \
             for every app connection. Apps with Full access run outside the sandbox: only the \
             HTTP proxy applies to them.",
            cx,
        )
        .child(card)
    }
}
