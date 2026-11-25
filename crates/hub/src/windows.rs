//! App windows in the hub: the Windows page (the size new app windows open at, whether each
//! app's last size is remembered, whose title bar windows get, and which shortcuts work as
//! Back) and each app's "Window" section ([`AppWindow`]: its size mode, Automatic, Resizable,
//! a locked size or a locked ratio). All live in `permissions.toml` (`settings::window`);
//! apps read sizes and the title bar when they start, the Back shortcuts at once.

use gpui::{
    App, AppContext as _, Context, Entity, IntoElement, ParentElement as _, Render, SharedString,
    Styled as _, Subscription, Window, div, prelude::FluentBuilder as _,
};
use gpui_component::{
    ActiveTheme as _, Sizable as _,
    button::Button,
    h_flex,
    input::{Input, InputEvent, InputState},
    label::Label,
    switch::Switch,
    v_flex,
};
use settings::{
    Preset, SizeMode, TitleBar,
    window::{parse_ratio, parse_size},
};

use crate::{
    prefs::Prefs,
    ui::{self, Card, Page, Row},
};

/// When changes apply, said under every control here.
const NEXT_START: &str = "Takes effect the next time the app starts.";

/// The default size's choices: the built-in presets, then a custom size.
const PRESETS: [(&str, &str); 5] = [
    ("phone", "Phone"),
    ("tall_phone", "Tall phone"),
    ("tablet", "Tablet"),
    ("landscape", "Landscape"),
    ("custom", "Custom"),
];

/// The title bar choices.
const TITLE_BARS: [(&str, &str); 2] = [
    ("title-bar-droiduin", "Droiduin's"),
    ("title-bar-desktop", "The desktop's"),
];

/// The Back shortcut switches, label and description, in `BackKeys::fields`' order.
const BACK_KEYS: [(&str, &str); 4] = [
    ("Escape", "When the app doesn't use the key itself."),
    (
        "Mouse back button",
        "The side button browsers use for Back.",
    ),
    (
        "Alt+Left",
        "When the app doesn't use the keys itself; in a text field they move to the line \
         start.",
    ),
    (
        "Touchpad swipe right",
        "Two fingers, where nothing scrolls further left.",
    ),
];

/// An app's size modes.
const MODES: [(&str, &str); 4] = [
    ("auto", "Automatic"),
    ("resizable", "Resizable"),
    ("size", "Locked size"),
    ("ratio", "Locked ratio"),
];

/// The locked ratios offered (`settings::window::parse_ratio` reads them), then a custom
/// one.
const RATIOS: [&str; 4] = ["9:16", "3:4", "16:9", "Custom"];

/// What `preset` opens windows at, in words.
fn describe(preset: Preset) -> String {
    let (w, h) = preset.size_dp();
    let shape = match preset {
        Preset::Phone => ", about 9:19.5",
        Preset::TallPhone => ", about 9:20",
        Preset::Tablet => ", 3:4",
        Preset::Landscape => ", 16:9",
        Preset::Custom(..) => "",
    };
    format!("{w} × {h} dp{shape}")
}

/// Two number fields and an Apply button, for a custom size (`W × H`) or ratio (`W : H`).
fn pair_fields(
    first: &Entity<InputState>,
    second: &Entity<InputState>,
    between: &'static str,
    apply: Button,
    error: Option<SharedString>,
    cx: &App,
) -> gpui::Div {
    v_flex()
        .gap_2()
        .child(
            h_flex()
                .gap_2()
                .child(div().w_24().child(Input::new(first)))
                .child(div().text_sm().child(between))
                .child(div().w_24().child(Input::new(second)))
                .child(apply),
        )
        .when_some(error, |d, e| {
            d.child(Label::new(e).text_sm().text_color(cx.theme().danger))
        })
}

/// Reads the pair of fields as `"<first><sep><second>"` for a settings parser.
fn read_pair(
    first: &Entity<InputState>,
    second: &Entity<InputState>,
    sep: char,
    cx: &App,
) -> String {
    format!(
        "{}{sep}{}",
        first.read(cx).value().trim(),
        second.read(cx).value().trim()
    )
}

/// The Windows page.
pub struct WindowsPage {
    prefs: Entity<Prefs>,
    width: Entity<InputState>,
    height: Entity<InputState>,
    /// Custom is picked but no valid size typed yet.
    custom: bool,
    error: Option<SharedString>,
    _subscriptions: Vec<Subscription>,
}

impl WindowsPage {
    pub fn new(prefs: Entity<Prefs>, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let (w, h) = prefs.read(cx).permissions().window_defaults.size.size_dp();
        let width = cx.new(|cx| {
            InputState::new(window, cx)
                .placeholder("Width")
                .default_value(w.to_string())
        });
        let height = cx.new(|cx| {
            InputState::new(window, cx)
                .placeholder("Height")
                .default_value(h.to_string())
        });
        let on_enter = |this: &mut Self,
                        _: &Entity<InputState>,
                        e: &InputEvent,
                        _: &mut Window,
                        cx: &mut Context<Self>| {
            if matches!(e, InputEvent::PressEnter { .. }) {
                this.use_typed_size(cx);
            }
        };
        WindowsPage {
            _subscriptions: vec![
                cx.observe(&prefs, |_, _, cx| cx.notify()),
                cx.subscribe_in(&width, window, on_enter),
                cx.subscribe_in(&height, window, on_enter),
            ],
            prefs,
            width,
            height,
            custom: false,
            error: None,
        }
    }

    fn set_preset(&mut self, preset: Preset, cx: &mut Context<Self>) {
        eprintln!("hub: default window size = {}", preset.key());
        self.custom = false;
        self.error = None;
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.window_defaults.size = preset)
        });
    }

    fn use_typed_size(&mut self, cx: &mut Context<Self>) {
        match parse_size(&read_pair(&self.width, &self.height, 'x', cx)) {
            Some((w, h)) => self.set_preset(Preset::Custom(w, h), cx),
            None => {
                self.error = Some(size_error());
                cx.notify();
            }
        }
    }
}

fn size_error() -> SharedString {
    format!(
        "Type a width and height from {} to {} dp.",
        settings::window::MIN_DP,
        settings::window::MAX_DP
    )
    .into()
}

impl Render for WindowsPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let defaults = self.prefs.read(cx).permissions().window_defaults;
        let selected = match defaults.size {
            _ if self.custom => 4,
            Preset::Custom(..) => 4,
            p => Preset::BUILT_IN.iter().position(|b| *b == p).unwrap_or(0),
        };
        let page = cx.entity();
        let presets = ui::segmented(
            "window-size",
            PRESETS,
            Some(selected),
            move |i, window, cx| {
                page.update(cx, |this, cx| match Preset::BUILT_IN.get(i) {
                    Some(&preset) => this.set_preset(preset, cx),
                    None => {
                        // Custom: start from the current size.
                        let size = this.prefs.read(cx).permissions().window_defaults.size;
                        let (w, h) = size.size_dp();
                        this.width
                            .update(cx, |s, cx| s.set_value(w.to_string(), window, cx));
                        this.height
                            .update(cx, |s, cx| s.set_value(h.to_string(), window, cx));
                        this.custom = true;
                        cx.notify();
                    }
                })
            },
        );
        let size_row = Row::new("Default size")
            .description(format!(
                "New app windows open at {}.",
                describe(defaults.size)
            ))
            .control(presets)
            .when(selected == 4, |row| {
                row.below(pair_fields(
                    &self.width,
                    &self.height,
                    "×",
                    Button::new("window-size-custom")
                        .label("Use this size")
                        .small()
                        .outline()
                        .on_click(cx.listener(|this, _, _, cx| this.use_typed_size(cx))),
                    self.error.clone(),
                    cx,
                ))
            });
        let prefs = self.prefs.clone();
        let remember = Row::new("Remember each app's last size")
            .description(
                "On: an app opens at the size it had when you closed it. Off: always at the \
                 default size.",
            )
            .control(
                Switch::new("window-remember")
                    .checked(defaults.remember)
                    .accessibility_label("Remember each app's last size")
                    .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
                        let on = *on;
                        eprintln!("hub: remember window sizes = {on}");
                        prefs.update(cx, |p, cx| {
                            p.edit_permissions(cx, |ps| ps.window_defaults.remember = on)
                        });
                    }),
            );
        let prefs = self.prefs.clone();
        let title_bar = Row::new("Title bar")
            .description(match defaults.title_bar {
                TitleBar::Droiduin => {
                    "Droiduin's, with Back and the size menu. Takes the app's colors and \
                     follows dark mode."
                }
                TitleBar::Desktop => {
                    "The desktop's, as other apps have. Desktops that draw none (GNOME) show \
                     no title bar."
                }
            })
            .control(ui::segmented(
                "title-bar",
                TITLE_BARS,
                Some((defaults.title_bar == TitleBar::Desktop) as usize),
                move |i, _, cx| {
                    let t = [TitleBar::Droiduin, TitleBar::Desktop][i];
                    eprintln!("hub: title bar = {}", t.key());
                    prefs.update(cx, |p, cx| {
                        p.edit_permissions(cx, |ps| ps.window_defaults.title_bar = t)
                    });
                },
            ));
        let mut back = Card::new();
        for (i, (label, description)) in BACK_KEYS.into_iter().enumerate() {
            let prefs = self.prefs.clone();
            let mut keys = defaults.back;
            let on = *keys.fields()[i].1;
            back = back.child(
                Row::new(label).description(description).control(
                    Switch::new(("back-key", i))
                        .checked(on)
                        .accessibility_label(label)
                        .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
                            let on = *on;
                            eprintln!("hub: back {label} = {on}");
                            prefs.update(cx, |p, cx| {
                                p.edit_permissions(cx, |ps| {
                                    *ps.window_defaults.back.fields()[i].1 = on
                                })
                            });
                        }),
                ),
            );
        }
        Page::new("windows-page", "Windows")
            .description(
                "How app windows look and behave. An app's own size or shape, set on its \
                 page, comes first, then the size it last had, then the default here.",
            )
            .child(
                ui::section("New windows", NEXT_START, cx)
                    .child(Card::new().child(size_row).child(remember).child(title_bar)),
            )
            .child(
                ui::section(
                    "Back",
                    "Besides the title bar's Back button, these work as Android's Back. \
                     Changes apply at once.",
                    cx,
                )
                .child(back),
            )
    }
}

/// An app's "Window" section, for the app page that is open.
pub struct AppWindow {
    prefs: Entity<Prefs>,
    package: String,
    first: Entity<InputState>,
    second: Entity<InputState>,
    /// The fields are being edited for this mode ("size" or "ratio"), not yet applied.
    editing: Option<&'static str>,
    error: Option<SharedString>,
    _subscriptions: Vec<Subscription>,
}

impl AppWindow {
    pub fn new(prefs: Entity<Prefs>, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let first = cx.new(|cx| InputState::new(window, cx));
        let second = cx.new(|cx| InputState::new(window, cx));
        let on_enter = |this: &mut Self,
                        _: &Entity<InputState>,
                        e: &InputEvent,
                        _: &mut Window,
                        cx: &mut Context<Self>| {
            if matches!(e, InputEvent::PressEnter { .. }) {
                this.apply_typed(cx);
            }
        };
        AppWindow {
            _subscriptions: vec![
                cx.observe(&prefs, |_, _, cx| cx.notify()),
                cx.subscribe_in(&first, window, on_enter),
                cx.subscribe_in(&second, window, on_enter),
            ],
            prefs,
            package: String::new(),
            first,
            second,
            editing: None,
            error: None,
        }
    }

    /// Shows `package`'s choice, its size or ratio in the fields.
    pub fn show(&mut self, package: &str, window: &mut Window, cx: &mut Context<Self>) {
        if self.package == package {
            return;
        }
        self.package = package.to_owned();
        let perms = self.prefs.read(cx).permissions();
        match perms.window(package) {
            SizeMode::Size(w, h) | SizeMode::Ratio(w, h) => self.edit("", (w, h), window, cx),
            _ => self.edit("", perms.window_defaults.size.size_dp(), window, cx),
        }
        self.editing = None;
    }

    fn set(&mut self, mode: SizeMode, cx: &mut Context<Self>) {
        eprintln!("hub: {} window = {}", self.package, mode.key());
        self.editing = None;
        self.error = None;
        let package = self.package.clone();
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| {
                ps.apps.entry(package).or_default().window =
                    (mode != SizeMode::Auto).then_some(mode)
            })
        });
    }

    /// Fills the fields with `a`, `b` for editing `what`.
    fn edit(
        &mut self,
        what: &'static str,
        (a, b): (u32, u32),
        window: &mut Window,
        cx: &mut Context<Self>,
    ) {
        self.first
            .update(cx, |s, cx| s.set_value(a.to_string(), window, cx));
        self.second
            .update(cx, |s, cx| s.set_value(b.to_string(), window, cx));
        self.editing = Some(what);
        self.error = None;
        cx.notify();
    }

    fn apply_typed(&mut self, cx: &mut Context<Self>) {
        let mode = self.prefs.read(cx).permissions().window(&self.package);
        let what = self.editing.unwrap_or(match mode {
            SizeMode::Ratio(..) => "ratio",
            _ => "size",
        });
        let typed = if what == "ratio" {
            parse_ratio(&read_pair(&self.first, &self.second, ':', cx))
                .map(|(w, h)| SizeMode::Ratio(w, h))
        } else {
            parse_size(&read_pair(&self.first, &self.second, 'x', cx))
                .map(|(w, h)| SizeMode::Size(w, h))
        };
        match typed {
            Some(mode) => self.set(mode, cx),
            None => {
                self.error = Some(if what == "ratio" {
                    "Type two whole numbers, the longer side at most 10 times the shorter.".into()
                } else {
                    size_error()
                });
                cx.notify();
            }
        }
    }
}

impl Render for AppWindow {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let perms = self.prefs.read(cx).permissions();
        let mode = perms.window(&self.package);
        let default = perms.window_defaults.size;
        let shown = self.editing.unwrap_or(match mode {
            SizeMode::Auto => "auto",
            SizeMode::Resizable => "resizable",
            SizeMode::Size(..) => "size",
            SizeMode::Ratio(..) => "ratio",
        });
        let package = &self.package;
        let section = cx.entity();
        let modes = ui::segmented(
            SharedString::from(format!("window-mode-{package}")),
            MODES,
            MODES.iter().position(|m| m.0 == shown),
            move |i, window, cx| {
                section.update(cx, |this, cx| match MODES[i].0 {
                    "auto" => this.set(SizeMode::Auto, cx),
                    "resizable" => this.set(SizeMode::Resizable, cx),
                    "size" => {
                        let size = default.size_dp();
                        this.set(SizeMode::Size(size.0, size.1), cx);
                        this.edit("", size, window, cx);
                        this.editing = None;
                    }
                    _ => this.set(SizeMode::Ratio(9, 16), cx),
                })
            },
        );
        let description = match mode {
            SizeMode::Auto => "Follows the app: a screen made for one orientation or shape \
                keeps it, anything else resizes freely."
                .to_owned(),
            SizeMode::Resizable => "Any size, like other windows. Screens made for one \
                orientation may look stretched."
                .to_owned(),
            SizeMode::Size(w, h) => format!(
                "Always {w} × {h} dp; you can't resize it. It turns when the app asks for the \
                 other orientation."
            ),
            SizeMode::Ratio(w, h) => format!(
                "Keeps the {w}:{h} shape while you resize it, and turns when the app asks for \
                 the other orientation. When the desktop holds the window at another size \
                 (maximized or tiled), bars fill the rest."
            ),
        };
        let apply = |id: &str, label: &'static str| {
            Button::new(SharedString::from(format!("{id}-{package}")))
                .label(label)
                .small()
                .outline()
                .on_click(cx.listener(|this, _, _, cx| this.apply_typed(cx)))
        };
        let below = match (shown, mode) {
            ("size", _) => Some(pair_fields(
                &self.first,
                &self.second,
                "×",
                apply("window-size-apply", "Use this size"),
                self.error.clone(),
                cx,
            )),
            ("ratio", mode) => {
                let ratio = match mode {
                    SizeMode::Ratio(w, h) => Some((w, h)),
                    _ => None,
                };
                let custom = self.editing == Some("ratio")
                    || ratio.is_some_and(|r| RATIOS.iter().all(|c| parse_ratio(c) != Some(r)));
                let selected = if custom {
                    Some(RATIOS.len() - 1)
                } else {
                    RATIOS
                        .iter()
                        .position(|c| ratio.is_some() && parse_ratio(c) == ratio)
                };
                let section = cx.entity();
                let chips = ui::segmented(
                    SharedString::from(format!("window-ratio-{package}")),
                    RATIOS.map(|r| (r, r)),
                    selected,
                    move |i, window, cx| {
                        section.update(cx, |this, cx| match parse_ratio(RATIOS[i]) {
                            Some((w, h)) => this.set(SizeMode::Ratio(w, h), cx),
                            None => this.edit("ratio", ratio.unwrap_or((4, 3)), window, cx),
                        })
                    },
                );
                Some(v_flex().gap_2().child(chips).when(custom, |d| {
                    d.child(pair_fields(
                        &self.first,
                        &self.second,
                        ":",
                        apply("window-ratio-apply", "Use this ratio"),
                        self.error.clone(),
                        cx,
                    ))
                }))
            }
            _ => None,
        };
        ui::section("Window", NEXT_START, cx).child(
            Card::new().child(
                Row::new("Size")
                    .description(description)
                    .control(modes)
                    .when_some(below, |row, below| row.below(below)),
            ),
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn presets_are_described_by_size_and_shape() {
        assert_eq!(describe(Preset::Phone), "420 × 900 dp, about 9:19.5");
        assert_eq!(describe(Preset::Custom(500, 800)), "500 × 800 dp");
        // Every built-in preset has its own choice, then Custom.
        assert_eq!(PRESETS.len(), Preset::BUILT_IN.len() + 1);
        for (p, (key, _)) in Preset::BUILT_IN.iter().zip(PRESETS) {
            assert_eq!(p.key(), key);
        }
    }
}
