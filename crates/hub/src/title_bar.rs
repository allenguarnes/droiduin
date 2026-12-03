//! The Hub's own title bar (client-side decorations), drawn only while the compositor leaves
//! the window's decorations to it. The window asks for server-side decorations; gpui reports
//! `Decorations::Client` where the compositor has no xdg-decoration (GNOME's Mutter) or
//! answers client-side, and `Decorations::Server` where it draws its own bar (KWin), which
//! then stays the only one.
//!
//! The bar is gpui-component's `TitleBar` with the window title: dragging it moves the
//! window, a double click maximizes or restores it, a right click opens the compositor's
//! window menu, and its buttons minimize, maximize or restore (as the compositor's
//! capabilities allow) and close. The frame around the window under client-side decorations
//! (shadow, inset, border, resize edges) is gpui-component's `Root` (`window_border`), which
//! follows the decorations by itself. Colors come from the theme (`title_bar`,
//! `title_bar_border`, `window_border`), so the bar follows night mode and the accent.
//!
//! `DROIDUIN_CAPTION=off` never draws it, as it turns off Droiduin's bar on app windows:
//! `tools/wl-inject` sets it unless a test sets it otherwise, since cage leaves decorations
//! to clients and click coordinates would then include the bar.

use std::sync::LazyLock;

use gpui::{Decorations, ParentElement as _, Styled as _, Window, div};
use gpui_component::{ActiveTheme as _, StyledExt as _, TitleBar};

/// The window title, which the bar shows too.
pub(crate) const TITLE: &str = "Droiduin Hub";

/// Whether `DROIDUIN_CAPTION` lets the bar be drawn at all.
static ALLOWED: LazyLock<bool> =
    LazyLock::new(|| allowed(std::env::var("DROIDUIN_CAPTION").ok().as_deref()));

fn allowed(caption: Option<&str>) -> bool {
    caption != Some("off")
}

/// Whether the bar shows with the window's current decorations.
pub(crate) fn shown(window: &Window) -> bool {
    *ALLOWED && matches!(window.window_decorations(), Decorations::Client { .. })
}

/// The bar, for the top of the window while [`shown`].
pub(crate) fn title_bar(cx: &gpui::App) -> TitleBar {
    TitleBar::new().child(
        div()
            .flex()
            .items_center()
            .text_sm()
            .font_medium()
            .text_color(cx.theme().foreground)
            .child(TITLE),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn caption_off_alone_hides_the_bar() {
        assert!(allowed(None));
        assert!(allowed(Some("")));
        assert!(allowed(Some("always")));
        assert!(!allowed(Some("off")));
    }
}
