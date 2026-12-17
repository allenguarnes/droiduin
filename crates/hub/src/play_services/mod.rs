//! The Google Play services page, in the sidebar while microG is installed (Components
//! installs, updates and removes it): the Google accounts (`accounts`) and microG's settings
//! that are the user's to choose, the Google device check and push notifications
//! (`switches`). Both are read again whenever the page is shown or the hub's window is
//! activated: microG's sign-in screen and its own settings are other windows.

mod accounts;
mod switches;

use gpui::{Context, IntoElement, ParentElement as _, Render, Subscription, Window};

use self::{accounts::Accounts, switches::Switches};
use crate::ui::{self, Card, Page};

pub struct PlayServicesPage {
    accounts: Accounts,
    switches: Switches,
    _activation: Subscription,
}

impl PlayServicesPage {
    pub fn new(window: &mut Window, cx: &mut Context<Self>) -> PlayServicesPage {
        PlayServicesPage {
            accounts: Accounts::default(),
            switches: Switches::default(),
            _activation: cx.observe_window_activation(window, |page, window, cx| {
                if window.is_window_active() {
                    page.shown(cx);
                }
            }),
        }
    }

    /// The page is (about to be) looked at: what it shows is read again when it next draws.
    pub fn shown(&mut self, cx: &mut Context<Self>) {
        self.accounts.reset();
        self.switches.reset();
        cx.notify();
    }
}

impl Render for PlayServicesPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let accounts = Accounts::rows(self, cx);
        let switches = Switches::rows(self, cx);
        Page::new("play-services-page", "Google Play services")
            .description("Your Google accounts and what microG may do for apps.")
            .child(
                ui::section("Accounts", "The Google accounts apps can ask to use.", cx)
                    .child(Card::new().children(accounts)),
            )
            .child(
                ui::section(
                    "Settings",
                    "What microG may do with Google for your apps.",
                    cx,
                )
                .child(Card::new().children(switches)),
            )
    }
}
