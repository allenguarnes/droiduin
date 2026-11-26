//! The Components page: the one place for the parts Droiduin downloads separately, each an
//! entry of the same shape (`card`): the WebView engine (`webview`, CEF behind
//! `android.webkit.WebView`), Natural voices (`natural`, Kokoro for text-to-speech) and
//! Google Play services (`microg`, microG's GmsCore and Companion).
//!
//! Another page (Speech's "Get Natural voices") or a command line (`--page
//! components:natural`, an app's `ACTION_INSTALL_TTS_DATA`) can open the page at one entry:
//! it scrolls to it and highlights it for a few seconds.

mod card;
pub mod microg;
pub mod natural;
mod webview;

use std::{cell::Cell, rc::Rc, time::Duration};

use gpui::{
    Context, EventEmitter, IntoElement, ParentElement as _, Render, ScrollHandle, Styled as _,
    Subscription, Window, canvas, div, point, prelude::FluentBuilder as _, px,
};
use prefix::Prefix;

use self::{card::ComponentCard, microg::MicroG, natural::Natural, webview::WebView};
use crate::{
    prefs::Prefs,
    ui::{self, Page},
};

/// The entries' keys, in page order.
const ENTRIES: [&str; 3] = [webview::KEY, natural::KEY, microg::KEY];

/// How long an entry stays highlighted after the page was opened at it.
const HIGHLIGHT: Duration = Duration::from_secs(4);

pub struct ComponentsPage {
    webview: WebView,
    natural: Natural,
    microg: MicroG,
    scroll: ScrollHandle,
    /// The entry the page was opened at, highlighted.
    focus: Option<&'static str>,
    /// Set until the page has scrolled to `focus`.
    reveal: Rc<Cell<bool>>,
    /// Counts focus requests, so an older one's timer doesn't end a newer highlight.
    requests: u32,
    /// Re-reads microG's accounts when the hub's window is activated again: its sign-in
    /// screen is another app's window, so the hub learns of a new account on coming back.
    _activation: Subscription,
}

/// What other pages hear from this one.
pub enum Event {
    /// Natural voices were installed or removed.
    NaturalVoicesChanged,
}

impl EventEmitter<Event> for ComponentsPage {}

/// `bytes` in MB, rounded.
fn megabytes(bytes: u64) -> u64 {
    (bytes + (1 << 19)) >> 20
}

impl ComponentsPage {
    pub fn new(
        prefix: &Prefix,
        prefs: gpui::Entity<Prefs>,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> ComponentsPage {
        let mut page = ComponentsPage {
            webview: WebView::new(prefix),
            natural: Natural::new(prefix, prefs),
            microg: MicroG::new(prefix),
            scroll: ScrollHandle::new(),
            focus: None,
            reveal: Rc::default(),
            requests: 0,
            _activation: cx.observe_window_activation(window, |page, window, cx| {
                if window.is_window_active() && page.microg.installed() {
                    page.microg.reset_accounts();
                    cx.notify();
                }
            }),
        };
        WebView::start(&mut page, cx);
        page
    }

    /// Whether `key` names an entry (`--page components:<key>`).
    pub fn has(key: &str) -> bool {
        ENTRIES.contains(&key)
    }

    /// Scrolls to entry `key` and highlights it for a while.
    pub fn focus(&mut self, key: &str, cx: &mut Context<Self>) {
        let Some(key) = ENTRIES.into_iter().find(|k| *k == key) else {
            return;
        };
        eprintln!("hub: components: showing {key}");
        self.focus = Some(key);
        self.reveal.set(true);
        self.requests += 1;
        let request = self.requests;
        cx.notify();
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(HIGHLIGHT).await;
            _ = this.update(cx, |p, cx| {
                if p.requests == request {
                    p.focus = None;
                    cx.notify();
                }
            });
        })
        .detach();
    }

    /// `card`, highlighted and scrolled to when the page was opened at it.
    fn entry(&self, key: &'static str, card: ComponentCard) -> gpui::Div {
        let focused = self.focus == Some(key);
        let reveal = self.reveal.clone();
        let scroll = self.scroll.clone();
        div()
            .relative()
            .child(card.highlighted(focused))
            .when(focused && reveal.get(), |d| {
                // Measures the entry where it is drawn, and scrolls so it starts near the top.
                d.child(
                    canvas(
                        move |bounds, window, _| {
                            let viewport = scroll.bounds();
                            if viewport.size.height <= px(0.) {
                                window.refresh();
                                return;
                            }
                            reveal.set(false);
                            let offset = scroll.offset();
                            let max = scroll.max_offset().y;
                            let y = offset.y - (bounds.top() - viewport.top() - px(16.));
                            let y = y.min(px(0.)).max(-max);
                            scroll.set_offset(point(offset.x, y));
                            window.refresh();
                        },
                        |_, _, _, _| {},
                    )
                    // At the entry's top: an absolute child without insets would sit after
                    // the card.
                    .absolute()
                    .top_0()
                    .left_0()
                    .size_full(),
                )
            })
    }
}

impl Render for ComponentsPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let webview = self.webview.card(cx);
        let natural = self.natural.card(cx);
        let mut microg = self.microg.card(cx);
        if self.microg.installed() {
            let rows = microg::Accounts::rows(self, cx);
            microg = microg.below(ui::Card::new().header("Accounts", None).children(rows));
        }
        Page::new("components-page", "Components")
            .description("Parts that some apps need, downloaded separately.")
            .scroll(&self.scroll)
            .child(self.entry(webview::KEY, webview))
            .child(self.entry(natural::KEY, natural))
            .child(self.entry(microg::KEY, microg))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rounds_to_megabytes() {
        assert_eq!(megabytes(200 << 20), 200);
        assert_eq!(megabytes((1 << 20) - 1), 1);
        assert_eq!(megabytes(0), 0);
    }

    #[test]
    fn knows_its_entries() {
        assert!(ComponentsPage::has("natural"));
        assert!(ComponentsPage::has("webview"));
        assert!(ComponentsPage::has("microg"));
        assert!(!ComponentsPage::has("nope"));
    }
}
