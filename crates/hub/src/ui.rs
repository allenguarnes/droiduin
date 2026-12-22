//! The hub's visual system, shared by every page: the scrolling [`Page`] with its title (and
//! [`reveal`], which scrolls one to a part of it), a
//! [`section`] (heading and a short description) or a [`CollapsedSection`], a [`Card`] of setting [`Row`]s, the
//! [`segmented`] choice, the [`menu_button`] choice, the [`help`] icon, the [`use_button`] of one option, the [`slider`] with its value, the
//! [`AppIcon`], the [`full_logs_row`]
//! (on two pages), and the icons the hub draws ([`Assets`]). Pages build from these instead of styling their
//! own, so spacing, type sizes and colors (all from the theme) match across pages and themes.
//!
//! The rules:
//! - type: page title `text_2xl` semibold; section heading `text_base` semibold; row label
//!   `text_sm` medium; descriptions `text_sm` in the muted color;
//! - spacing: pages are a column at most [`CONTENT_WIDTH`] wide, padded 32 px on the sides;
//!   32 px between sections, 12 px between a section's heading and its card; rows are padded
//!   16 px across and 12 px down, with a divider between them;
//! - a row is a label with an optional description on the left and its control on the
//!   right edge; when the window is too narrow for both, the control wraps under the label.

use std::{cell::Cell, rc::Rc};

use gpui::{
    Anchor, AnyElement, App, ElementId, Entity, InteractiveElement as _, IntoElement,
    ParentElement, Pixels, RenderOnce, ScrollHandle, SharedString, StatefulInteractiveElement as _,
    Styled as _, Window, canvas, div, img, point, prelude::FluentBuilder as _, px,
};
use gpui_component::{
    ActiveTheme as _, Disableable as _, Icon, Selectable as _, Sizable as _, StyledExt as _,
    button::{Button, ButtonGroup, ButtonVariants as _},
    h_flex,
    menu::{DropdownMenu as _, PopupMenuItem},
    scroll::ScrollableElement as _,
    slider::{Slider, SliderState},
    switch::Switch,
    v_flex,
};
use gpui_kit_assets::IconName as Lucide;
use settings::TimeFormat;

use crate::paths;

gpui_kit_assets::icon_assets!(
    ExtraIcons,
    [Speech, CircleStop, LayoutList, LayoutGrid, KeyRound, Wifi]
);

/// The hub's assets: gpui-component's default icons, plus the few others the hub uses
/// (`gpui_kit_assets::IconName::{Speech, CircleStop, LayoutList, LayoutGrid, KeyRound, Wifi}`), so the full
/// catalog stays out of the binary.
pub struct Assets;

impl gpui::AssetSource for Assets {
    fn load(&self, path: &str) -> gpui::Result<Option<std::borrow::Cow<'static, [u8]>>> {
        match ExtraIcons.load(path)? {
            Some(bytes) => Ok(Some(bytes)),
            None => gpui_kit_assets::Assets.load(path),
        }
    }

    fn list(&self, path: &str) -> gpui::Result<Vec<SharedString>> {
        let mut all = gpui_kit_assets::Assets.list(path)?;
        all.extend(ExtraIcons.list(path)?);
        Ok(all)
    }
}

/// The widest a page's content gets; wider windows leave the rest empty, so lines stay
/// readable.
const CONTENT_WIDTH: Pixels = px(760.);

/// A page: a scrolling column with the page's title (and optionally an icon, a tag, a
/// description, an action on the right and a back button above), then its sections. A page
/// that scrolls itself (to an entry) passes its own [`ScrollHandle`].
#[derive(IntoElement)]
pub struct Page {
    id: ElementId,
    title: SharedString,
    after_title: Option<AnyElement>,
    description: Option<SharedString>,
    details: Option<AnyElement>,
    icon: Option<AnyElement>,
    tag: Option<AnyElement>,
    action: Option<AnyElement>,
    back: Option<AnyElement>,
    scroll: Option<ScrollHandle>,
    children: Vec<AnyElement>,
}

impl Page {
    /// `id` keeps each page's scroll position its own.
    pub fn new(id: impl Into<ElementId>, title: impl Into<SharedString>) -> Page {
        Page {
            id: id.into(),
            title: title.into(),
            after_title: None,
            description: None,
            details: None,
            icon: None,
            tag: None,
            action: None,
            back: None,
            scroll: None,
            children: Vec::new(),
        }
    }

    /// Scrolls with `handle`, for a page that scrolls to its own content.
    pub fn scroll(mut self, handle: &ScrollHandle) -> Page {
        self.scroll = Some(handle.clone());
        self
    }

    pub fn description(mut self, description: impl Into<SharedString>) -> Page {
        self.description = Some(description.into());
        self
    }

    /// A line under the title in place of a description, for one with controls in it (an
    /// app's package name with its copy button).
    pub fn details(mut self, details: impl IntoElement) -> Page {
        self.details = Some(details.into_any_element());
        self
    }

    /// A small control right after the title (its copy button), before the tag.
    pub fn after_title(mut self, control: impl IntoElement) -> Page {
        self.after_title = Some(control.into_any_element());
        self
    }

    /// An image before the title (an app's icon).
    pub fn icon(mut self, icon: impl IntoElement) -> Page {
        self.icon = Some(icon.into_any_element());
        self
    }

    /// A tag after the title.
    pub fn tag(mut self, tag: impl IntoElement) -> Page {
        self.tag = Some(tag.into_any_element());
        self
    }

    /// The page's main action, at the title's right.
    pub fn action(mut self, action: impl IntoElement) -> Page {
        self.action = Some(action.into_any_element());
        self
    }

    /// A button back to the page this one was opened from, above the title.
    pub fn back(mut self, back: impl IntoElement) -> Page {
        self.back = Some(back.into_any_element());
        self
    }
}

impl ParentElement for Page {
    fn extend(&mut self, elements: impl IntoIterator<Item = AnyElement>) {
        self.children.extend(elements);
    }
}

impl RenderOnce for Page {
    fn render(self, _: &mut Window, cx: &mut App) -> impl IntoElement {
        let header = h_flex()
            .gap_4()
            .flex_wrap()
            .child(
                h_flex()
                    .flex_1()
                    .min_w(px(240.))
                    .gap_4()
                    .children(self.icon)
                    .child(
                        v_flex()
                            .min_w_0()
                            .gap_1()
                            .child(
                                h_flex()
                                    .gap_2()
                                    .child(
                                        div()
                                            .min_w_0()
                                            .truncate()
                                            .text_2xl()
                                            .font_semibold()
                                            .child(self.title),
                                    )
                                    .children(self.after_title)
                                    .children(self.tag),
                            )
                            .when_some(self.description, |d, text| d.child(muted(text, cx)))
                            .children(self.details),
                    ),
            )
            .children(self.action);
        let content = v_flex()
            .w_full()
            .max_w(CONTENT_WIDTH)
            .mx_auto()
            .px_8()
            .pt_6()
            .pb_10()
            .gap_8()
            .child(
                v_flex()
                    .gap_3()
                    .children(self.back.map(|b| h_flex().child(b)))
                    .child(header),
            )
            .children(self.children);
        let page = div().id(self.id).size_full();
        match self.scroll {
            None => page
                .child(content)
                .overflow_y_scrollbar()
                .into_any_element(),
            Some(handle) => div()
                .relative()
                .size_full()
                .child(
                    page.track_scroll(&handle)
                        .overflow_y_scroll()
                        .child(content),
                )
                .vertical_scrollbar(&handle)
                .into_any_element(),
        }
    }
}

/// Scrolls the page that scrolls with `scroll` ([`Page::scroll`]) so the element this is
/// drawn over starts near its top, and clears `pending`: added (while `pending` is set) as a
/// child of that element, which must be `relative`. It measures the element where it is drawn.
pub fn reveal(scroll: ScrollHandle, pending: Rc<Cell<bool>>) -> impl IntoElement {
    canvas(
        move |bounds, window, _| {
            let viewport = scroll.bounds();
            if viewport.size.height <= px(0.) {
                window.refresh();
                return;
            }
            pending.set(false);
            let offset = scroll.offset();
            let max = scroll.max_offset().y;
            let y = offset.y - (bounds.top() - viewport.top() - px(16.));
            let y = y.min(px(0.)).max(-max);
            scroll.set_offset(point(offset.x, y));
            window.refresh();
        },
        |_, _, _, _| {},
    )
    // At the element's top: an absolute child without insets would sit after its content.
    .absolute()
    .top_0()
    .left_0()
    .size_full()
}

/// Text in the muted color at the description size.
pub fn muted(text: impl Into<SharedString>, cx: &App) -> gpui::Div {
    div()
        .text_sm()
        .text_color(cx.theme().muted_foreground)
        .child(text.into())
}

/// A section: its heading and short description; its content (usually a [`Card`]) goes in
/// as children.
pub fn section(
    title: impl Into<SharedString>,
    description: impl Into<SharedString>,
    cx: &App,
) -> gpui::Div {
    v_flex()
        .gap_3()
        .child(section_heading(title, description, cx))
}

/// A [`section`]'s heading and description alone, for a section with a control beside them.
pub fn section_heading(
    title: impl Into<SharedString>,
    description: impl Into<SharedString>,
    cx: &App,
) -> gpui::Div {
    v_flex()
        .gap_1()
        .child(div().text_base().font_semibold().child(title.into()))
        .child(muted(description, cx))
}

/// A [`section`] that starts collapsed, for settings rarely needed: its heading, with a
/// chevron button, shows or hides its content (children). It stays open while the page
/// shows it.
#[derive(IntoElement)]
pub struct CollapsedSection {
    id: SharedString,
    title: SharedString,
    description: SharedString,
    children: Vec<AnyElement>,
}

impl CollapsedSection {
    pub fn new(
        id: impl Into<SharedString>,
        title: impl Into<SharedString>,
        description: impl Into<SharedString>,
    ) -> CollapsedSection {
        CollapsedSection {
            id: id.into(),
            title: title.into(),
            description: description.into(),
            children: Vec::new(),
        }
    }
}

impl ParentElement for CollapsedSection {
    fn extend(&mut self, elements: impl IntoIterator<Item = AnyElement>) {
        self.children.extend(elements);
    }
}

impl RenderOnce for CollapsedSection {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let state = window.use_keyed_state(self.id.clone(), cx, |_, _| false);
        let open = *state.read(cx);
        let toggle = move |cx: &mut App| {
            state.update(cx, |o, cx| {
                *o = !*o;
                cx.notify();
            })
        };
        let toggle_too = toggle.clone();
        let verb = if open { "Hide" } else { "Show" };
        v_flex()
            .gap_3()
            .child(
                h_flex()
                    .id(self.id.clone())
                    .gap_3()
                    .cursor_pointer()
                    .on_click(move |_, _, cx| toggle(cx))
                    .child(
                        v_flex()
                            .flex_1()
                            .gap_1()
                            .child(div().text_base().font_semibold().child(self.title.clone()))
                            .child(muted(self.description, cx)),
                    )
                    .child(
                        Button::new(SharedString::from(format!("{}-toggle", self.id)))
                            .icon(Icon::new(match open {
                                true => Lucide::ChevronDown,
                                false => Lucide::ChevronRight,
                            }))
                            .small()
                            .ghost()
                            .accessibility_label(format!("{verb} {}", self.title))
                            .tooltip(verb)
                            .on_click(move |_, _, cx| {
                                cx.stop_propagation();
                                toggle_too(cx);
                            }),
                    ),
            )
            .when(open, |d| d.children(self.children))
    }
}

/// A bordered list of rows, with a divider between them and an optional header (a title
/// and a note, on a tinted strip).
#[derive(IntoElement, Default)]
pub struct Card {
    header: Option<(SharedString, Option<SharedString>)>,
    children: Vec<AnyElement>,
}

impl Card {
    pub fn new() -> Card {
        Card::default()
    }

    pub fn header(mut self, title: impl Into<SharedString>, note: Option<SharedString>) -> Card {
        self.header = Some((title.into(), note));
        self
    }
}

impl ParentElement for Card {
    fn extend(&mut self, elements: impl IntoIterator<Item = AnyElement>) {
        self.children.extend(elements);
    }
}

impl RenderOnce for Card {
    fn render(self, _: &mut Window, cx: &mut App) -> impl IntoElement {
        let border = cx.theme().border;
        v_flex()
            .w_full()
            .border_1()
            .border_color(border)
            .rounded(cx.theme().radius_lg)
            .bg(cx.theme().background)
            .overflow_hidden()
            .when_some(self.header, |d, (title, note)| {
                d.child(
                    v_flex()
                        .px_4()
                        .py_3()
                        .gap_0p5()
                        .bg(cx.theme().secondary.opacity(0.5))
                        .border_b_1()
                        .border_color(border)
                        .child(div().text_sm().font_semibold().child(title))
                        .when_some(note, |d, n| d.child(muted(n, cx))),
                )
            })
            .children(self.children.into_iter().enumerate().map(|(i, child)| {
                div()
                    .when(i > 0, |d| d.border_t_1().border_color(border))
                    .child(child)
            }))
    }
}

/// What a card shows when it has nothing to list: an icon over a short message, centered.
pub fn empty(icon: impl Into<Icon>, message: impl Into<SharedString>, cx: &App) -> gpui::Div {
    v_flex()
        .items_center()
        .gap_2()
        .px_4()
        .py_8()
        .child(
            Icon::new(icon)
                .size_6()
                .text_color(cx.theme().muted_foreground),
        )
        .child(muted(message, cx).text_center())
}

/// The control of one option of a choice among rows (which app does something): "In use"
/// (selected) for the chosen one, else "Use", which runs `choose`.
pub fn use_button(
    id: impl Into<SharedString>,
    chosen: bool,
    choose: impl Fn(&mut Window, &mut App) + 'static,
) -> Button {
    let button = Button::new(id.into()).small();
    if chosen {
        return button
            .label("In use")
            .icon(gpui_component::IconName::Check)
            .primary()
            .selected(true);
    }
    button
        .label("Use")
        .outline()
        .on_click(move |_, window, cx| choose(window, cx))
}

/// Content padded like a row, for a card's part that is not a setting (a group of radio
/// buttons, a note).
pub fn block(content: impl IntoElement) -> gpui::Div {
    div().px_4().py_3().child(content)
}

/// A setting row: an optional leading image, a label with an optional description, and
/// the control on the right; optionally content under it all (a preview).
#[derive(IntoElement)]
pub struct Row {
    label: SharedString,
    description: Option<SharedString>,
    leading: Option<AnyElement>,
    control: Option<AnyElement>,
    below: Option<AnyElement>,
}

impl Row {
    pub fn new(label: impl Into<SharedString>) -> Row {
        Row {
            label: label.into(),
            description: None,
            leading: None,
            control: None,
            below: None,
        }
    }

    pub fn description(mut self, description: impl Into<SharedString>) -> Row {
        self.description = Some(description.into());
        self
    }

    pub fn description_opt(mut self, description: Option<impl Into<SharedString>>) -> Row {
        self.description = description.map(Into::into);
        self
    }

    pub fn leading(mut self, leading: impl IntoElement) -> Row {
        self.leading = Some(leading.into_any_element());
        self
    }

    pub fn control(mut self, control: impl IntoElement) -> Row {
        self.control = Some(control.into_any_element());
        self
    }

    pub fn below(mut self, below: impl IntoElement) -> Row {
        self.below = Some(below.into_any_element());
        self
    }
}

impl RenderOnce for Row {
    fn render(self, _: &mut Window, cx: &mut App) -> impl IntoElement {
        v_flex()
            .px_4()
            .py_3()
            .gap_3()
            .child(
                h_flex()
                    .flex_wrap()
                    .gap_x_6()
                    .gap_y_2()
                    .child(
                        h_flex()
                            .flex_1()
                            .min_w(px(220.))
                            .gap_3()
                            .children(self.leading)
                            .child(
                                v_flex()
                                    .flex_1()
                                    .min_w_0()
                                    .gap_0p5()
                                    .child(div().text_sm().font_medium().child(self.label))
                                    .when_some(self.description, |d, text| {
                                        d.child(muted(text, cx))
                                    }),
                            ),
                    )
                    .when_some(self.control, |d, control| {
                        d.child(h_flex().ml_auto().flex_shrink_0().gap_2().child(control))
                    }),
            )
            .children(self.below)
    }
}

/// A segmented choice: one button per option, the selected one in the accent color and the
/// others outlined. `on_click` gets the clicked option's index.
pub fn segmented(
    id: impl Into<ElementId>,
    options: impl IntoIterator<Item = (&'static str, &'static str)>,
    selected: Option<usize>,
    on_click: impl Fn(usize, &mut Window, &mut App) + 'static,
) -> ButtonGroup {
    ButtonGroup::new(id)
        .small()
        .children(options.into_iter().enumerate().map(|(i, (key, label))| {
            let on = selected == Some(i);
            let button = Button::new(key).label(label).selected(on);
            if on {
                button.primary()
            } else {
                button.outline()
            }
        }))
        .on_click(move |clicked: &Vec<usize>, window, cx| {
            if let Some(&i) = clicked.first() {
                on_click(i, window, cx);
            }
        })
}

/// The help icon beside a control: `text` as its tooltip, wrapped into a narrow block, one
/// paragraph or list item (`•`) per line.
pub fn help(id: impl Into<ElementId>, accessibility_label: &'static str, text: &str) -> Button {
    Button::new(id)
        .icon(Icon::new(Lucide::Info))
        .small()
        .ghost()
        .accessibility_label(accessibility_label)
        .tooltip(wrap(text, 60))
}

/// Tooltips size to their text: `text` with each line broken before `width` characters
/// (list items continue indented), so the help reads as a narrow block.
fn wrap(text: &str, width: usize) -> String {
    let mut out = String::with_capacity(text.len() + text.len() / width * 3);
    for line in text.lines() {
        let indent = if line.starts_with('•') { "  " } else { "" };
        let mut len = 0;
        for word in line.split(' ') {
            if len > 0 && len + 1 + word.chars().count() > width {
                out.push('\n');
                out.push_str(indent);
                len = indent.len();
            } else if len > 0 {
                out.push(' ');
                len += 1;
            }
            out.push_str(word);
            len += word.chars().count();
        }
        out.push('\n');
    }
    out.pop();
    out
}

/// A choice among many: an outlined button showing `options[selected]` that opens a menu of
/// them (scrolling when long), the selected one checked. `on_pick` gets the picked index.
pub fn menu_button(
    id: impl Into<ElementId>,
    accessibility_label: impl Into<SharedString>,
    options: Vec<SharedString>,
    selected: usize,
    on_pick: impl Fn(usize, &mut Window, &mut App) + 'static,
) -> impl IntoElement {
    let on_pick = std::rc::Rc::new(on_pick);
    Button::new(id)
        .label(options.get(selected).cloned().unwrap_or_default())
        .small()
        .outline()
        .dropdown_caret(true)
        .accessibility_label(accessibility_label)
        .dropdown_menu_with_anchor(Anchor::TopRight, move |mut menu, _, _| {
            menu = menu.scrollable(true).max_h(px(360.));
            for (i, label) in options.iter().enumerate() {
                let on_pick = on_pick.clone();
                menu = menu.item(
                    PopupMenuItem::new(label.clone())
                        .checked(i == selected)
                        .on_click(move |_, window, cx| on_pick(i, window, cx)),
                );
            }
            menu
        })
}

/// How wide a slider in a row is.
const SLIDER_WIDTH: Pixels = px(200.);

/// A slider with its value after it, as `show` writes it. The value is the slider's own, so
/// it follows the thumb while it is dragged; the page re-renders on the slider's
/// `SliderEvent::Change` and writes the setting on `Release`.
pub fn slider(
    state: &Entity<SliderState>,
    label: &'static str,
    show: impl Fn(f32) -> String,
    cx: &App,
) -> gpui::Div {
    h_flex()
        .gap_3()
        .child(
            Slider::new(state)
                .accessibility_label(label)
                .w(SLIDER_WIDTH),
        )
        .child(
            div()
                .w(px(44.))
                .text_sm()
                .child(show(state.read(cx).value().start())),
        )
}

/// An installed app's icon at `size` px, or, when it has none (an add-on), its label's
/// first letter on a tinted square.
#[derive(IntoElement)]
pub struct AppIcon {
    package: String,
    label: String,
    size: f32,
}

impl AppIcon {
    pub fn new(package: &str, label: &str, size: f32) -> AppIcon {
        AppIcon {
            package: package.to_owned(),
            label: label.to_owned(),
            size,
        }
    }
}

impl RenderOnce for AppIcon {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let size = px(self.size);
        let path = paths::icon(&self.package, self.size, window.scale_factor());
        if path.is_file() {
            return img(path).size(size).flex_shrink_0().into_any_element();
        }
        let initial = self
            .label
            .chars()
            .next()
            .map_or_else(String::new, |c| c.to_uppercase().collect());
        div()
            .size(size)
            .flex_shrink_0()
            .flex()
            .items_center()
            .justify_center()
            .rounded(size * 0.25)
            .bg(cx.theme().secondary)
            .border_1()
            .border_color(cx.theme().border)
            .text_color(cx.theme().muted_foreground)
            .font_semibold()
            .text_size(size * 0.45)
            .child(initial)
            .into_any_element()
    }
}

/// Who a [`full_logs_row`] is for.
pub enum FullLogsFor {
    /// Every app (the Advanced page's Troubleshooting section).
    All,
    /// One app (its page's Advanced section); `by_all`: the switch for all apps is on.
    App { by_all: bool },
}

/// The Full logs switch (`app_log` in the runtime): on while `until` (Unix seconds) is ahead
/// (`settings::full_logs_on`), showing when it turns itself off in the `format` clock; `set`
/// gets the new time, `None` to turn it off. An app's switch shows checked and locked while
/// the one for all apps is on.
pub fn full_logs_row(
    id: impl Into<ElementId>,
    who: FullLogsFor,
    until: Option<u64>,
    format: Option<TimeFormat>,
    set: impl Fn(Option<u64>, &mut App) + 'static,
) -> Row {
    let now = unix_now();
    let on = settings::full_logs_on(until, now);
    let by_all = matches!(who, FullLogsFor::App { by_all: true });
    let (saves, starts) = match who {
        FullLogsFor::All => ("everything apps log", "an app starts"),
        FullLogsFor::App { .. } => ("everything the app logs", "the app starts"),
    };
    let state = match (by_all, until.filter(|_| on)) {
        (true, _) => "On for all apps (Advanced → Troubleshooting).".to_owned(),
        (false, Some(until)) => format!("On until {}.", clock(until, now, format)),
        (false, None) => format!("Takes effect the next time {starts}."),
    };
    Row::new("Full logs")
        .description(format!(
            "Saves {saves}, for reporting a problem. Passwords and sign-in tokens are blanked \
             out. Turns itself off after a day. {state}"
        ))
        .control(
            Switch::new(id)
                .accessibility_label("Full logs")
                .checked(on || by_all)
                .disabled(by_all)
                .on_click(move |on: &bool, _, cx| {
                    set(on.then(|| unix_now() + settings::FULL_LOGS_FOR), cx)
                }),
        )
}

fn unix_now() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_secs())
}

/// Local time `at` (Unix seconds), with "tomorrow" when that is not today's date at `now`:
/// "14:32", "tomorrow 2:32 PM".
fn clock(at: u64, now: u64, format: Option<TimeFormat>) -> String {
    let (Some(t), Some(today)) = (local(at), local(now)) else {
        return String::new();
    };
    let time = match format {
        Some(TimeFormat::H12) => {
            let h = (t.tm_hour + 11) % 12 + 1;
            let half = if t.tm_hour < 12 { "AM" } else { "PM" };
            format!("{h}:{:02} {half}", t.tm_min)
        }
        _ => format!("{:02}:{:02}", t.tm_hour, t.tm_min),
    };
    match (t.tm_year, t.tm_yday) == (today.tm_year, today.tm_yday) {
        true => time,
        false => format!("tomorrow {time}"),
    }
}

/// `secs` (Unix seconds) in the local time zone.
fn local(secs: u64) -> Option<libc::tm> {
    let t = libc::time_t::try_from(secs).ok()?;
    // SAFETY: localtime_r(3) fills the zeroed `tm` from a valid time; both outlive the call.
    unsafe {
        let mut tm: libc::tm = std::mem::zeroed();
        (!libc::localtime_r(&t, &mut tm).is_null()).then_some(tm)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn help_wraps_into_a_narrow_block() {
        assert_eq!(
            wrap("one two three\n• four five six", 9),
            "one two\nthree\n• four\n  five\n  six"
        );
    }
}
