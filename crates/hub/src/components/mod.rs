//! The Components page: the one place for the parts Droiduin downloads separately, each an
//! entry of the same shape (`card`): the WebView engine (`webview`, CEF behind
//! `android.webkit.WebView`), Natural voices (`natural`, Kokoro for text-to-speech),
//! Google Play services (`microg`, microG's GmsCore and Companion; its accounts and settings
//! are on the Google Play services page, which its entry links to once installed) and ARM
//! translation (`arm`, the translator for apps built only for ARM phones; experimental, so
//! listed only while the Developer page's ARM translation switch is on).
//!
//! Another page (Speech's "Get Natural voices") or a command line (`--page
//! components:natural`, an app's `ACTION_INSTALL_TTS_DATA`) can open the page at one entry:
//! it scrolls to it and highlights it for a few seconds.

pub mod arm;
mod card;
pub mod microg;
pub mod natural;
mod webview;

use std::{cell::Cell, rc::Rc, time::Duration};

use gpui::{
    Context, EventEmitter, IntoElement, ParentElement as _, Render, Styled as _, Window, canvas,
    point, prelude::FluentBuilder as _, px,
};
use prefix::Prefix;

use self::{arm::Arm, card::ComponentCard, microg::MicroG, natural::Natural, webview::WebView};
use crate::{prefs::Prefs, toc::Toc, ui::Page};

/// The entries' keys, in page order.
const ENTRIES: [&str; 4] = [webview::KEY, natural::KEY, microg::KEY, arm::KEY];

/// The entries' titles for the sidebar, in page order; ARM translation's is last.
const TITLES: [&str; 4] = [
    "WebView",
    "Natural voices",
    "Google Play services",
    "ARM translation",
];

/// How long an entry stays highlighted after the page was opened at it.
const HIGHLIGHT: Duration = Duration::from_secs(4);

pub struct ComponentsPage {
    webview: WebView,
    natural: Natural,
    microg: MicroG,
    arm: Arm,
    toc: Toc,
    /// The entry the page was opened at, highlighted.
    focus: Option<&'static str>,
    /// Set until the page has scrolled to `focus`.
    reveal: Rc<Cell<bool>>,
    /// Counts focus requests, so an older one's timer doesn't end a newer highlight.
    requests: u32,
}

/// What other pages hear from this one.
pub enum Event {
    /// Natural voices were installed or removed.
    NaturalVoicesChanged,
    /// microG's entry asks for the Google Play services page.
    ShowPlayServices,
}

impl EventEmitter<Event> for ComponentsPage {}

/// `bytes` in MB, rounded.
fn megabytes(bytes: u64) -> u64 {
    (bytes + (1 << 19)) >> 20
}

/// The sidebar's titles: ARM translation's only while its switch is on.
fn titles(prefs: &gpui::Entity<Prefs>, cx: &gpui::App) -> &'static [&'static str] {
    match prefs.read(cx).store().arm_translation() {
        true => &TITLES,
        false => &TITLES[..3],
    }
}

impl ComponentsPage {
    pub fn new(
        prefix: &Prefix,
        prefs: gpui::Entity<Prefs>,
        cx: &mut Context<Self>,
    ) -> ComponentsPage {
        let mut page = ComponentsPage {
            webview: WebView::new(prefix),
            natural: Natural::new(prefix, prefs.clone()),
            microg: MicroG::new(prefix),
            arm: Arm::new(prefix),
            toc: Toc::new(titles(&prefs, cx)),
            focus: None,
            reveal: Rc::default(),
            requests: 0,
        };
        WebView::start(&mut page, cx);
        cx.observe(&prefs, |p, prefs, cx| p.toc.set_titles(titles(&prefs, cx)))
            .detach();
        page
    }

    /// The page's entries, for the sidebar.
    pub fn toc(&self) -> &Toc {
        &self.toc
    }

    /// Whether microG is installed (the Google Play services page is offered).
    pub fn microg_installed(&self) -> bool {
        self.microg.installed()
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
        let scroll = self.toc.scroll().clone();
        let i = ENTRIES.iter().position(|k| *k == key).unwrap_or(0);
        self.toc
            .section(i, card.highlighted(focused))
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
        let microg = self.microg.card(cx);
        let arm = (self.toc.titles().len() == TITLES.len()).then(|| self.arm.card(cx));
        Page::new("components-page", "Components")
            .description("Parts that some apps need, downloaded separately.")
            .scroll(self.toc.scroll())
            .child(self.entry(webview::KEY, webview))
            .child(self.entry(natural::KEY, natural))
            .child(self.entry(microg::KEY, microg))
            .children(arm.map(|arm| self.entry(arm::KEY, arm)))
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
        assert!(ComponentsPage::has("arm"));
        assert!(!ComponentsPage::has("nope"));
    }
}
