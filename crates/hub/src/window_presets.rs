//! The Windows page's lists of sizes and ratios ([`PresetList`]): the user's own presets
//! (`settings::WindowPresets`), which the Hub's size choices offer and, when shown, the title
//! bar's size menu. Each entry can be renamed, edited, moved, hidden from the title bar or
//! deleted; new ones are added at the end, and "Restore defaults" brings back the built-in
//! list. Apps pick up changes the next time their size menu opens.

use gpui::{
    App, AppContext as _, Context, Entity, Focusable as _, IntoElement, ParentElement as _, Render,
    SharedString, Styled as _, Subscription, Window, div, prelude::FluentBuilder as _,
};
use gpui_component::{
    ActiveTheme as _, Disableable as _, Icon, IconName, Sizable as _, WindowExt as _,
    button::{Button, ButtonVariant, ButtonVariants as _},
    h_flex,
    input::{Input, InputEvent, InputState},
    label::Label,
    switch::Switch,
    v_flex,
};
use gpui_kit_assets::IconName as Lucide;
use settings::{
    PresetKind, WindowPreset, WindowPresets,
    window::{MAX_DP, MAX_NAME, MAX_PRESETS, MIN_DP, clean_name},
};

use crate::{
    prefs::Prefs,
    ui::{self, Card, Row},
};

/// Words for a list: its section title, one entry, and the separator between its fields.
struct Words {
    title: &'static str,
    one: &'static str,
    description: &'static str,
    between: &'static str,
    sep: char,
}

fn words(kind: PresetKind) -> Words {
    match kind {
        PresetKind::Size => Words {
            title: "Sizes",
            one: "size",
            description: "Window sizes in dp, for the default size, locked sizes and the title \
                bar's size menu. Switched-on sizes appear in that menu, in this order.",
            between: "×",
            sep: 'x',
        },
        PresetKind::Ratio => Words {
            title: "Ratios",
            one: "ratio",
            description: "Shapes (width : height) for locked ratios and the title bar's size \
                menu. Switched-on ratios appear in that menu, in this order.",
            between: ":",
            sep: ':',
        },
    }
}

/// What's wrong with a typed value, for `kind`.
pub fn value_error(kind: PresetKind) -> SharedString {
    match kind {
        PresetKind::Size => format!("Type a width and height from {MIN_DP} to {MAX_DP} dp.").into(),
        PresetKind::Ratio => {
            "Type two whole numbers, the longer side at most 10 times the shorter.".into()
        }
    }
}

/// Checks a typed entry against `list` (where it replaces entry `replacing`): its value
/// parsed, and no other entry with it.
fn check(
    kind: PresetKind,
    list: &[WindowPreset],
    replacing: Option<usize>,
    name: &str,
    typed: &str,
) -> Result<WindowPreset, SharedString> {
    let dims = kind.parse(typed).ok_or_else(|| value_error(kind))?;
    if let Some(other) = list
        .iter()
        .enumerate()
        .find(|&(i, p)| p.dims == dims && Some(i) != replacing)
    {
        return Err(format!(
            "{} already has this {}.",
            other.1.label(kind),
            words(kind).one
        )
        .into());
    }
    Ok(WindowPreset {
        name: clean_name(name),
        dims,
        shown: replacing.is_none_or(|i| list[i].shown),
    })
}

/// One of the two lists.
pub struct PresetList {
    prefs: Entity<Prefs>,
    kind: PresetKind,
    name: Entity<InputState>,
    first: Entity<InputState>,
    second: Entity<InputState>,
    /// The entry being edited: `Some(Some(i))` entry `i`, `Some(None)` a new one.
    editing: Option<Option<usize>>,
    error: Option<SharedString>,
    _subscriptions: Vec<Subscription>,
}

impl PresetList {
    pub fn new(
        prefs: Entity<Prefs>,
        kind: PresetKind,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> Self {
        let name = cx.new(|cx| InputState::new(window, cx).placeholder("Name (optional)"));
        let first = cx.new(|cx| InputState::new(window, cx).placeholder("Width"));
        let second = cx.new(|cx| InputState::new(window, cx).placeholder("Height"));
        let on_enter = |this: &mut Self,
                        _: &Entity<InputState>,
                        e: &InputEvent,
                        _: &mut Window,
                        cx: &mut Context<Self>| {
            if matches!(e, InputEvent::PressEnter { .. }) {
                this.save(cx);
            }
        };
        PresetList {
            _subscriptions: vec![
                cx.observe(&prefs, |_, _, cx| cx.notify()),
                cx.subscribe_in(&name, window, on_enter),
                cx.subscribe_in(&first, window, on_enter),
                cx.subscribe_in(&second, window, on_enter),
            ],
            prefs,
            kind,
            name,
            first,
            second,
            editing: None,
            error: None,
        }
    }

    fn list(&self, cx: &App) -> Vec<WindowPreset> {
        self.prefs
            .read(cx)
            .permissions()
            .window_presets
            .list(self.kind)
            .clone()
    }

    /// Changes the list and saves it; logs the result as `hub: window <sizes|ratios> =` its
    /// values in order, hidden ones after a `-`.
    fn change(&mut self, cx: &mut Context<Self>, edit: impl FnOnce(&mut Vec<WindowPreset>)) {
        let kind = self.kind;
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| edit(ps.window_presets.list_mut(kind)))
        });
        let list = self.list(cx);
        let values: Vec<String> = list
            .iter()
            .map(|p| {
                let key = kind.key(p.dims);
                if p.shown { key } else { format!("-{key}") }
            })
            .collect();
        eprintln!(
            "hub: window {} = {}",
            words(kind).title.to_lowercase(),
            values.join(" ")
        );
    }

    /// Opens the editor on entry `at` (`None`: a new one).
    fn edit(&mut self, at: Option<usize>, window: &mut Window, cx: &mut Context<Self>) {
        let entry = at.and_then(|i| self.list(cx).get(i).cloned());
        let (name, a, b) = match &entry {
            Some(p) => (p.name.clone(), p.dims.0.to_string(), p.dims.1.to_string()),
            None => Default::default(),
        };
        self.name.update(cx, |s, cx| s.set_value(name, window, cx));
        self.first.update(cx, |s, cx| s.set_value(a, window, cx));
        self.second.update(cx, |s, cx| s.set_value(b, window, cx));
        self.editing = Some(at);
        self.error = None;
        self.name.read(cx).focus_handle(cx).focus(window, cx);
        cx.notify();
    }

    fn cancel(&mut self, cx: &mut Context<Self>) {
        self.editing = None;
        self.error = None;
        cx.notify();
    }

    fn save(&mut self, cx: &mut Context<Self>) {
        let Some(at) = self.editing else {
            return;
        };
        let typed = format!(
            "{}{}{}",
            self.first.read(cx).value().trim(),
            words(self.kind).sep,
            self.second.read(cx).value().trim()
        );
        let name = self.name.read(cx).value().to_string();
        match check(self.kind, &self.list(cx), at, &name, &typed) {
            Ok(entry) => {
                self.editing = None;
                self.error = None;
                self.change(cx, |list| match at {
                    Some(i) if i < list.len() => list[i] = entry,
                    _ if list.len() < MAX_PRESETS => list.push(entry),
                    _ => {}
                });
            }
            Err(e) => {
                self.error = Some(e);
                cx.notify();
            }
        }
    }

    fn confirm_restore(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let this = cx.entity();
        let w = words(self.kind);
        let defaults: Vec<String> = WindowPresets::defaults(self.kind)
            .iter()
            .map(|p| p.label(self.kind))
            .collect();
        window.open_alert_dialog(cx, move |alert, _, _| {
            let this = this.clone();
            alert
                .title(format!("Restore the default {}?", w.title.to_lowercase()))
                .description(format!(
                    "The list becomes {}, all shown in the title bar. Your own {} are \
                     removed; apps keep the ones they use.",
                    defaults.join(", "),
                    w.title.to_lowercase()
                ))
                .confirm()
                .ok_text("Restore defaults")
                .ok_variant(ButtonVariant::Danger)
                .on_ok(move |_, _, cx| {
                    this.update(cx, |this, cx| {
                        this.editing = None;
                        let kind = this.kind;
                        this.change(cx, |list| *list = WindowPresets::defaults(kind));
                    });
                    true
                })
        });
    }

    /// The editor's fields, its buttons and any error.
    fn editor(&self, cx: &mut Context<Self>) -> gpui::Div {
        let w = words(self.kind);
        let max = match self.kind {
            PresetKind::Size => MAX_DP,
            PresetKind::Ratio => 10_000,
        };
        v_flex()
            .px_4()
            .py_3()
            .gap_2()
            .child(
                h_flex()
                    .gap_2()
                    .flex_wrap()
                    .child(div().w_48().child(Input::new(&self.name)))
                    .child(
                        h_flex()
                            .gap_2()
                            .child(div().w_20().child(Input::new(&self.first)))
                            .child(div().text_sm().child(w.between))
                            .child(div().w_20().child(Input::new(&self.second))),
                    )
                    .child(
                        h_flex()
                            .gap_2()
                            .child(
                                Button::new(("preset-save", self.kind as usize))
                                    .label("Save")
                                    .small()
                                    .primary()
                                    .on_click(cx.listener(|this, _, _, cx| this.save(cx))),
                            )
                            .child(
                                Button::new(("preset-cancel", self.kind as usize))
                                    .label("Cancel")
                                    .small()
                                    .ghost()
                                    .on_click(cx.listener(|this, _, _, cx| this.cancel(cx))),
                            ),
                    ),
            )
            .child(match &self.error {
                Some(e) => Label::new(e.clone())
                    .text_sm()
                    .text_color(cx.theme().danger)
                    .into_any_element(),
                None => ui::muted(
                    format!(
                        "Whole numbers up to {max}. Without a name, the {} shows as its value; \
                         names keep at most {MAX_NAME} characters.",
                        w.one
                    ),
                    cx,
                )
                .into_any_element(),
            })
    }

    fn entry_row(
        &self,
        i: usize,
        p: &WindowPreset,
        last: usize,
        cx: &mut Context<Self>,
    ) -> impl IntoElement {
        let kind = self.kind;
        let label = p.label(kind);
        let id = |what: &'static str| (SharedString::from(format!("{what}-{kind:?}")), i);
        let icon_button = |what: &'static str, icon: Icon, tip: String| {
            Button::new(id(what))
                .icon(icon)
                .small()
                .ghost()
                .accessibility_label(tip.clone())
                .tooltip(tip)
        };
        let description = match kind {
            PresetKind::Size => Some(format!("{} dp", kind.dims(p.dims))),
            PresetKind::Ratio if !p.name.is_empty() => Some(kind.dims(p.dims)),
            PresetKind::Ratio => None,
        };
        let shown = p.shown;
        Row::new(label.clone())
            .description_opt(description)
            .control(
                h_flex()
                    .gap_1()
                    .child(
                        Switch::new(id("preset-shown"))
                            .checked(shown)
                            .small()
                            .accessibility_label(format!("Show {label} in the title bar"))
                            .tooltip("Show in the title bar's size menu")
                            .on_click(cx.listener(move |this, on: &bool, _, cx| {
                                let on = *on;
                                this.change(cx, |list| {
                                    if let Some(p) = list.get_mut(i) {
                                        p.shown = on;
                                    }
                                })
                            })),
                    )
                    .child(div().w_2())
                    .child(
                        icon_button("preset-up", Icon::new(Lucide::ChevronUp), "Move up".into())
                            .disabled(i == 0)
                            .on_click(cx.listener(move |this, _, _, cx| {
                                this.change(cx, |list| {
                                    if i > 0 && i < list.len() {
                                        list.swap(i - 1, i)
                                    }
                                })
                            })),
                    )
                    .child(
                        icon_button(
                            "preset-down",
                            Icon::new(Lucide::ChevronDown),
                            "Move down".into(),
                        )
                        .disabled(i == last)
                        .on_click(cx.listener(move |this, _, _, cx| {
                            this.change(cx, |list| {
                                if i + 1 < list.len() {
                                    list.swap(i, i + 1)
                                }
                            })
                        })),
                    )
                    .child(
                        Button::new(id("preset-edit"))
                            .label("Edit")
                            .small()
                            .ghost()
                            .accessibility_label(format!("Edit {label}"))
                            .on_click(cx.listener(move |this, _, window, cx| {
                                this.edit(Some(i), window, cx)
                            })),
                    )
                    .child(
                        Button::new(id("preset-delete"))
                            .label("Delete")
                            .small()
                            .ghost()
                            .accessibility_label(format!("Delete {label}"))
                            .on_click(cx.listener(move |this, _, _, cx| {
                                this.editing = None;
                                this.change(cx, |list| {
                                    if i < list.len() {
                                        list.remove(i);
                                    }
                                })
                            })),
                    ),
            )
    }
}

impl Render for PresetList {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let w = words(self.kind);
        let list = self.list(cx);
        let mut card = Card::new();
        let last = list.len().saturating_sub(1);
        for (i, p) in list.iter().enumerate() {
            card = if self.editing == Some(Some(i)) {
                card.child(self.editor(cx))
            } else {
                card.child(self.entry_row(i, p, last, cx))
            };
        }
        if list.is_empty() && self.editing != Some(None) {
            card = card.child(ui::block(ui::muted(
                format!(
                    "No {}. The title bar's size menu shows none.",
                    w.title.to_lowercase()
                ),
                cx,
            )));
        }
        if self.editing == Some(None) {
            card = card.child(self.editor(cx));
        }
        let full = list.len() >= MAX_PRESETS;
        let kind = self.kind as usize;
        card = card.child(ui::block(
            h_flex()
                .gap_2()
                .child(
                    Button::new(("preset-add", kind))
                        .icon(IconName::Plus)
                        .label(format!("Add {}", w.one))
                        .small()
                        .outline()
                        .disabled(full || self.editing.is_some())
                        .when(full, |b| {
                            b.tooltip(format!("At most {MAX_PRESETS} {}", w.title.to_lowercase()))
                        })
                        .on_click(cx.listener(|this, _, window, cx| this.edit(None, window, cx))),
                )
                .child(div().flex_1())
                .child(
                    Button::new(("preset-restore", kind))
                        .label("Restore defaults…")
                        .small()
                        .ghost()
                        .disabled(list == WindowPresets::defaults(self.kind))
                        .on_click(
                            cx.listener(|this, _, window, cx| this.confirm_restore(window, cx)),
                        ),
                ),
        ));
        ui::section(w.title, w.description, cx).child(card)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn typed_entries_are_checked() {
        let kind = PresetKind::Ratio;
        let list = WindowPresets::defaults(kind);
        let ok = check(kind, &list, None, "  Cinema ", "21:9").unwrap();
        assert_eq!(
            (ok.name.as_str(), ok.dims, ok.shown),
            ("Cinema", (21, 9), true)
        );
        assert_eq!(
            check(kind, &list, None, "", "16:9").unwrap_err(),
            "16:9 already has this ratio."
        );
        // Its own value is fine when editing an entry; it keeps its switch.
        let mut hidden = list.clone();
        hidden[3].shown = false;
        let same = check(kind, &hidden, Some(3), "Wide", "16:9").unwrap();
        assert!(!same.shown);
        assert_eq!(check(kind, &list, None, "", "0:9"), Err(value_error(kind)));
        assert_eq!(check(kind, &list, None, "", "1:20"), Err(value_error(kind)));
        let sizes = WindowPresets::defaults(PresetKind::Size);
        assert_eq!(
            check(PresetKind::Size, &sizes, None, "", "50x900"),
            Err(value_error(PresetKind::Size))
        );
        assert_eq!(
            check(PresetKind::Size, &sizes, None, "", "-5x900"),
            Err(value_error(PresetKind::Size))
        );
        assert!(check(PresetKind::Size, &sizes, None, "", "500x800").is_ok());
    }
}
