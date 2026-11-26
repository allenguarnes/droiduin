//! One component's entry on the Components page, the same for every component: its name and
//! a short description, an update notice, a card with its status, version and download size
//! (plus any rows of its own), its actions, the running job's progress, the last job's
//! result, a section of its own below them (microG's accounts), and the credits of what it
//! downloads.

use gpui::{
    AnyElement, App, InteractiveElement as _, IntoElement, ParentElement as _, RenderOnce,
    SharedString, Styled as _, Window, div, prelude::FluentBuilder as _, px,
};
use gpui_component::{
    ActiveTheme as _, IconName, Sizable as _,
    alert::Alert,
    button::{Button, ButtonVariants as _},
    h_flex,
    label::Label,
    tag::Tag,
    v_flex,
};

use crate::ui::{self, Card, Row};

/// What is installed.
#[derive(Clone, Copy)]
pub enum Status {
    NotInstalled,
    Installed,
    /// Installed, and a newer version is available.
    Outdated,
}

/// One credit: what, whose, its license and where to read it.
pub struct Credit {
    pub name: &'static str,
    pub by: &'static str,
    pub license: &'static str,
    pub url: &'static str,
}

/// A component's entry. `key` prefixes its element ids.
#[derive(IntoElement)]
pub struct ComponentCard {
    key: &'static str,
    name: SharedString,
    description: SharedString,
    status: Status,
    version: Option<String>,
    size: Option<String>,
    notice: Option<SharedString>,
    rows: Vec<Row>,
    actions: Vec<AnyElement>,
    progress: Option<AnyElement>,
    message: Option<SharedString>,
    /// Below the actions: the entry's own section (microG's accounts).
    below: Option<AnyElement>,
    credits: &'static [Credit],
    /// Where the credited parts come from.
    source: &'static str,
    highlighted: bool,
}

impl ComponentCard {
    pub fn new(
        key: &'static str,
        name: impl Into<SharedString>,
        description: impl Into<SharedString>,
        status: Status,
        version: Option<String>,
    ) -> ComponentCard {
        ComponentCard {
            key,
            name: name.into(),
            description: description.into(),
            status,
            version,
            size: None,
            notice: None,
            rows: Vec::new(),
            actions: Vec::new(),
            progress: None,
            message: None,
            below: None,
            credits: &[],
            source: "",
            highlighted: false,
        }
    }

    /// The download's size, as shown ("200 MB").
    pub fn size(mut self, size: Option<String>) -> ComponentCard {
        self.size = size;
        self
    }

    /// An update notice above the card.
    pub fn notice(mut self, notice: Option<SharedString>) -> ComponentCard {
        self.notice = notice;
        self
    }

    /// A row of the component's own, after status, version and size.
    pub fn row(mut self, row: impl Into<Option<Row>>) -> ComponentCard {
        self.rows.extend(row.into());
        self
    }

    pub fn action(mut self, action: impl IntoElement) -> ComponentCard {
        self.actions.push(action.into_any_element());
        self
    }

    /// What the running job is doing.
    pub fn progress(mut self, progress: Option<impl IntoElement>) -> ComponentCard {
        self.progress = progress.map(IntoElement::into_any_element);
        self
    }

    /// The last job's result.
    pub fn message(mut self, message: Option<SharedString>) -> ComponentCard {
        self.message = message;
        self
    }

    pub fn below(mut self, below: impl IntoElement) -> ComponentCard {
        self.below = Some(below.into_any_element());
        self
    }

    pub fn credits(mut self, source: &'static str, credits: &'static [Credit]) -> ComponentCard {
        (self.source, self.credits) = (source, credits);
        self
    }

    /// Drawn with an accent border (the entry another page sent the user to).
    pub fn highlighted(mut self, on: bool) -> ComponentCard {
        self.highlighted = on;
        self
    }
}

impl RenderOnce for ComponentCard {
    fn render(self, _: &mut Window, cx: &mut App) -> impl IntoElement {
        let key = self.key;
        // Labels take their element id from where they were made: one each.
        let value = |id: &'static str, v: String| Label::new(v).id(id).text_sm();
        let status = match self.status {
            Status::Installed => Tag::success().outline().child("Installed"),
            Status::Outdated => Tag::warning().outline().child("Update available"),
            Status::NotInstalled => Tag::secondary().child("Not installed"),
        };
        let details = Card::new()
            .child(Row::new("Status").control(status))
            .child(
                Row::new("Version")
                    .control(value("version", self.version.unwrap_or_else(|| "–".into()))),
            )
            .when_some(self.size, |d, s| {
                d.child(Row::new("Download size").control(value("size", s)))
            })
            .children(self.rows);
        let credits = (!self.credits.is_empty()).then(|| {
            Card::new()
                .header("Credits", Some(self.source.into()))
                .children(self.credits.iter().enumerate().map(|(i, c)| {
                    let url = c.url;
                    Row::new(c.name)
                        .description(format!("{} · {}", c.by, c.license))
                        .control(
                            Button::new((SharedString::from(format!("{key}-license")), i))
                                .label("License")
                                .small()
                                .ghost()
                                .icon(IconName::ExternalLink)
                                .accessibility_label(format!("{} license", c.name))
                                .on_click(move |_, _, cx| cx.open_url(url)),
                        )
                }))
        });
        let section = ui::section(self.name, self.description, cx)
            .when_some(self.notice, |d, n| {
                d.child(Alert::info(SharedString::from(format!("{key}-notice")), n))
            })
            .child(details)
            .when(!self.actions.is_empty(), |d| {
                d.child(h_flex().gap_2().flex_wrap().children(self.actions))
            })
            .children(self.progress)
            .when_some(self.message, |d, m| d.child(ui::muted(m, cx)))
            .children(self.below)
            .children(credits);
        // The highlight's border and padding are always there (transparent when off), so the
        // entry doesn't move when it fades; a negative margin keeps the content aligned with
        // the page's other sections.
        div()
            .id(key)
            .m(px(-14.))
            .p_3()
            .rounded(cx.theme().radius_lg)
            .border_2()
            .border_color(match self.highlighted {
                true => cx.theme().primary,
                false => gpui::transparent_black(),
            })
            .child(v_flex().child(section))
    }
}
