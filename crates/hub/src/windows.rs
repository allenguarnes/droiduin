//! App windows in the hub: the Windows page (the size new app windows open at, the size mode
//! of apps without their own, whether each app's last size is remembered, whose title bar
//! windows get, the user's sizes and ratios ([`PresetList`]), and which shortcuts work as
//! Back, and a reset of every app's own size mode and remembered size) and each app's
//! "Window" section ([`AppWindow`]: the default mode, or its own:
//! Automatic, Resizable, a locked size or a locked ratio). All live in `permissions.toml`
//! (`settings::window`); apps read sizes, modes and the title bar when they start, the Back
//! shortcuts at once, and the lists each time their size menu opens.
//!
//! How apps are drawn is here too: the page's "Display" section has Display size (the
//! `droiduin.density_factor` setting) and Render resolution (`droiduin.render_scale`), and
//! an app's "Window" section its own of each, or the default. Apps read them when they start.

use gpui::{
    App, AppContext as _, Context, Entity, IntoElement, ParentElement as _, Render, SharedString,
    Styled as _, Subscription, Window, div, prelude::FluentBuilder as _,
};
use gpui_component::{
    ActiveTheme as _, Disableable as _, Sizable as _, WindowExt as _,
    button::{Button, ButtonVariant},
    h_flex,
    input::{Input, InputEvent, InputState},
    label::Label,
    slider::{SliderEvent, SliderState},
    switch::Switch,
    v_flex,
};
use settings::{
    PresetKind, SizeMode, TitleBar, WindowPresets,
    window::{RENDER_SCALES, parse_size},
};

use crate::{
    prefs::{Prefs, slider},
    toc::Toc,
    ui::{self, Card, Page, Row},
    window_presets::{PresetList, value_error},
};

/// When changes apply, said under every control here.
const NEXT_START: &str = "Takes effect the next time the app starts.";

/// The title bar choices, in [`TITLE_BAR_ORDER`].
const TITLE_BARS: [(&str, &str); 3] = [
    ("title-bar-droiduin", "Droiduin's"),
    ("title-bar-always", "Droiduin's, always"),
    ("title-bar-desktop", "The desktop's"),
];
const TITLE_BAR_ORDER: [TitleBar; 3] = [TitleBar::Droiduin, TitleBar::Always, TitleBar::Desktop];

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

/// The default mode's choices.
const DEFAULT_MODES: [(&str, &str); 4] = [
    ("auto", "Automatic"),
    ("resizable", "Resizable"),
    ("size", "Locked size"),
    ("ratio", "Locked ratio"),
];

/// An app's choices: the default mode, then its own.
const APP_MODES: [(&str, &str); 5] = [
    ("default", "Use default"),
    ("auto", "Automatic"),
    ("resizable", "Resizable"),
    ("size", "Locked size"),
    ("ratio", "Locked ratio"),
];

/// The Display size slider's range: from, to, step.
const DENSITY_RANGE: (f32, f32, f32) = (0.5, 2.0, 0.05);

/// What Display size does, and Render resolution.
const DENSITY_HELP: &str = "Larger values make everything in apps bigger.";
const RENDER_HELP: &str = "Apps draw at a higher resolution and are scaled down to the window. \
    Sharper text and higher-quality video; uses more GPU and memory.";

/// The Render resolution choices, in [`RENDER_SCALES`]' order.
const RENDER_CHOICES: [(&str, &str); 3] = [("1", "1×"), ("1.5", "1.5×"), ("2", "2×")];

/// An app's: the setting's, then its own.
const APP_RENDER_CHOICES: [(&str, &str); 4] = [
    ("default", "Use default"),
    RENDER_CHOICES[0],
    RENDER_CHOICES[1],
    RENDER_CHOICES[2],
];

/// An app's Display size choices: the setting's, or its own.
const APP_DENSITY_CHOICES: [(&str, &str); 2] = [("default", "Use default"), ("own", "Custom")];

/// `mode`'s key in [`DEFAULT_MODES`] and [`APP_MODES`].
fn mode_key(mode: SizeMode) -> &'static str {
    match mode {
        SizeMode::Auto => "auto",
        SizeMode::Resizable => "resizable",
        SizeMode::Size(..) => "size",
        SizeMode::Ratio(..) => "ratio",
    }
}

/// The list a locking mode takes its value from, and the value.
fn locked(mode: SizeMode) -> Option<(PresetKind, (u32, u32))> {
    match mode {
        SizeMode::Size(w, h) => Some((PresetKind::Size, (w, h))),
        SizeMode::Ratio(w, h) => Some((PresetKind::Ratio, (w, h))),
        _ => None,
    }
}

/// The mode a "Locked size" or "Locked ratio" choice starts at: the list's first entry,
/// else `fallback`.
fn first_lock(kind: PresetKind, presets: &WindowPresets, fallback: (u32, u32)) -> SizeMode {
    kind.mode(presets.list(kind).first().map_or(fallback, |p| p.dims))
}

/// What `mode` does, in words.
fn describe(mode: SizeMode, presets: &WindowPresets) -> String {
    match mode {
        SizeMode::Auto => "Follows the app: a screen made for one orientation or shape keeps \
            it, anything else resizes freely."
            .to_owned(),
        SizeMode::Resizable => "Any size, like other windows. Screens made for one orientation \
            may look stretched."
            .to_owned(),
        SizeMode::Size(w, h) => {
            let name = presets.label(mode);
            let dims = format!("{w} × {h}");
            let size = if name == dims {
                format!("{dims} dp")
            } else {
                format!("{name} ({dims} dp)")
            };
            format!(
                "Always {size}; you can't resize it. It turns when the app asks for the other \
                 orientation."
            )
        }
        SizeMode::Ratio(w, h) => {
            let name = presets.label(mode);
            let dims = format!("{w}:{h}");
            let shape = if name == dims {
                dims
            } else {
                format!("{name} ({dims})")
            };
            format!(
                "Keeps the {shape} shape while you resize it, and turns when the app asks for \
                 the other orientation. When the desktop holds the window at another size \
                 (maximized or tiled), bars fill the rest."
            )
        }
    }
}

/// A menu of `kind`'s presets (hidden ones too), `current` checked (listed after them when
/// none has it), then "Custom…" when `custom` is given (checked when it is `true`).
/// `on_pick` gets the picked value, `None` for Custom.
fn preset_menu(
    id: impl Into<gpui::ElementId>,
    kind: PresetKind,
    presets: &WindowPresets,
    current: Option<(u32, u32)>,
    custom: Option<bool>,
    on_pick: impl Fn(Option<(u32, u32)>, &mut Window, &mut App) + 'static,
) -> impl IntoElement {
    let mut values: Vec<(u32, u32)> = presets.list(kind).iter().map(|p| p.dims).collect();
    if let Some(c) = current
        && !values.contains(&c)
    {
        values.push(c);
    }
    let mut options: Vec<SharedString> = values
        .iter()
        .map(|&v| {
            let label = presets.label(kind.mode(v));
            let dims = kind.dims(v);
            if label == dims {
                dims.into()
            } else {
                format!("{label} ({dims})").into()
            }
        })
        .collect();
    let selected = match custom {
        Some(true) => values.len(),
        _ => current
            .and_then(|c| values.iter().position(|&v| v == c))
            .unwrap_or(0),
    };
    if custom.is_some() {
        options.push("Custom…".into());
    }
    let what = match kind {
        PresetKind::Size => "Size",
        PresetKind::Ratio => "Ratio",
    };
    ui::menu_button(id, what, options, selected, move |i, window, cx| {
        on_pick(values.get(i).copied(), window, cx)
    })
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
    prefix: prefix::Prefix,
    prefs: Entity<Prefs>,
    width: Entity<InputState>,
    height: Entity<InputState>,
    sizes: Entity<PresetList>,
    ratios: Entity<PresetList>,
    /// Display size.
    density: Entity<SliderState>,
    /// Custom is picked for the default size but no valid size typed yet.
    custom: bool,
    error: Option<SharedString>,
    toc: Toc,
    _subscriptions: Vec<Subscription>,
}

impl WindowsPage {
    /// The page's sections, for the sidebar.
    pub fn toc(&self) -> &Toc {
        &self.toc
    }

    pub fn new(
        prefix: prefix::Prefix,
        prefs: Entity<Prefs>,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> Self {
        let (w, h) = prefs.read(cx).permissions().window_defaults.size;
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
        let sizes = cx.new(|cx| PresetList::new(prefs.clone(), PresetKind::Size, window, cx));
        let ratios = cx.new(|cx| PresetList::new(prefs.clone(), PresetKind::Ratio, window, cx));
        let (density, density_sub) = slider(
            &prefs,
            DENSITY_RANGE,
            prefs.read(cx).effective().density_factor,
            |s, v| s.set_density_factor(Some(v)),
            cx,
        );
        WindowsPage {
            toc: Toc::new(&["New windows", "Display", "Sizes", "Ratios", "Back"]),
            density,
            _subscriptions: vec![
                density_sub,
                cx.observe(&prefs, |_, _, cx| cx.notify()),
                cx.subscribe_in(&width, window, on_enter),
                cx.subscribe_in(&height, window, on_enter),
            ],
            prefix,
            prefs,
            width,
            height,
            sizes,
            ratios,
            custom: false,
            error: None,
        }
    }

    fn set_size(&mut self, (w, h): (u32, u32), cx: &mut Context<Self>) {
        eprintln!("hub: default window size = {w}x{h}");
        self.custom = false;
        self.error = None;
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.window_defaults.size = (w, h))
        });
    }

    fn set_mode(&mut self, mode: SizeMode, cx: &mut Context<Self>) {
        eprintln!("hub: default window mode = {}", mode.key());
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.window_defaults.mode = mode)
        });
    }

    fn use_typed_size(&mut self, cx: &mut Context<Self>) {
        match parse_size(&read_pair(&self.width, &self.height, 'x', cx)) {
            Some(size) => self.set_size(size, cx),
            None => {
                self.error = Some(value_error(PresetKind::Size));
                cx.notify();
            }
        }
    }

    /// The "Default size" row: a size from the list, or a custom one.
    fn size_row(&self, cx: &mut Context<Self>) -> Row {
        let perms = self.prefs.read(cx).permissions();
        let size = perms.window_defaults.size;
        let page = cx.entity();
        let menu = preset_menu(
            "window-size",
            PresetKind::Size,
            &perms.window_presets,
            Some(size),
            Some(self.custom),
            move |picked, window, cx| {
                page.update(cx, |this, cx| match picked {
                    Some(size) => this.set_size(size, cx),
                    None => {
                        // Custom: start from the current size.
                        let (w, h) = this.prefs.read(cx).permissions().window_defaults.size;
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
        Row::new("Default size")
            .description(format!(
                "New app windows open at {} dp, unless the app remembers its own or locks one.",
                PresetKind::Size.dims(size)
            ))
            .control(menu)
            .when(self.custom, |row| {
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
            })
    }

    /// The "Size mode" row: the mode of apps without their own.
    fn mode_row(&self, cx: &mut Context<Self>) -> Row {
        let perms = self.prefs.read(cx).permissions();
        let mode = perms.window_defaults.mode;
        let presets = perms.window_presets.clone();
        let size = perms.window_defaults.size;
        let page = cx.entity();
        let first = presets.clone();
        let modes = ui::segmented(
            "window-mode-default",
            DEFAULT_MODES,
            DEFAULT_MODES.iter().position(|m| m.0 == mode_key(mode)),
            move |i, _, cx| {
                let mode = match DEFAULT_MODES[i].0 {
                    "auto" => SizeMode::Auto,
                    "resizable" => SizeMode::Resizable,
                    "size" => first_lock(PresetKind::Size, &first, size),
                    _ => first_lock(PresetKind::Ratio, &first, (9, 16)),
                };
                page.update(cx, |this, cx| this.set_mode(mode, cx))
            },
        );
        let below = locked(mode).map(|(kind, value)| {
            let page = cx.entity();
            let words = match kind {
                PresetKind::Size => "Sizes",
                PresetKind::Ratio => "Ratios",
            };
            h_flex()
                .gap_3()
                .child(preset_menu(
                    "window-mode-default-value",
                    kind,
                    &presets,
                    Some(value),
                    None,
                    move |picked, _, cx| {
                        if let Some(v) = picked {
                            page.update(cx, |this, cx| this.set_mode(kind.mode(v), cx))
                        }
                    },
                ))
                .child(ui::muted(format!("Add your own under {words} below."), cx))
        });
        Row::new("Size mode")
            .description(format!(
                "For apps without their own. {}",
                describe(mode, &presets)
            ))
            .control(modes)
            .when_some(below, |row, below| row.below(below))
    }

    /// The "Apps' own settings" row: how many apps have a size mode or a remembered size of
    /// their own, and a button that resets them after a confirmation.
    fn reset_row(&self, cx: &mut Context<Self>) -> Row {
        let apps = settings::custom_windows(&self.prefix, self.prefs.read(cx).permissions());
        let description = match apps.len() {
            0 => "No app has its own size mode or remembered size.".to_owned(),
            1 => "1 app has its own size mode or remembered size.".to_owned(),
            n => format!("{n} apps have their own size mode or remembered size."),
        };
        Row::new("Apps' own settings")
            .description(description)
            .control(
                Button::new("window-reset-apps")
                    .label("Reset all…")
                    .small()
                    .outline()
                    .disabled(apps.is_empty())
                    .on_click(cx.listener(move |this, _, window, cx| {
                        this.confirm_reset(apps.len(), window, cx)
                    })),
            )
    }

    /// Asks before making all `count` apps with window settings of their own follow the
    /// defaults.
    fn confirm_reset(&mut self, count: usize, window: &mut Window, cx: &mut Context<Self>) {
        let this = cx.entity();
        let apps = match count {
            1 => "1 app".to_owned(),
            n => format!("{n} apps"),
        };
        window.open_alert_dialog(cx, move |alert, _, _| {
            let this = this.clone();
            alert
                .title("Reset all apps' window settings?")
                .description(format!(
                    "Clears the size mode and remembered size of {apps}, which then follow \
                     the size mode and default size here. Your defaults, sizes and ratios, \
                     and the apps' other settings stay. Running apps keep their window, and \
                     remember its size again when it closes."
                ))
                .confirm()
                .ok_text("Reset")
                .ok_variant(ButtonVariant::Danger)
                .on_ok(move |_, _, cx| {
                    this.update(cx, |this, cx| this.reset_apps(cx));
                    true
                })
        });
    }

    /// The "Display" section: Display size and Render resolution, for apps without their
    /// own.
    fn display_section(&self, cx: &mut Context<Self>) -> gpui::Div {
        let render = self.prefs.read(cx).effective().render_scale;
        let prefs = self.prefs.clone();
        let scales = ui::segmented(
            "render-scale",
            RENDER_CHOICES,
            RENDER_SCALES.iter().position(|&r| r == render),
            move |i, _, cx| {
                let r = RENDER_SCALES[i];
                eprintln!("hub: render scale = {r}");
                prefs.update(cx, |p, cx| {
                    p.edit(cx, |s| s.set_render_scale((r != 1.0).then_some(r)))
                });
            },
        );
        ui::section(
            "Display",
            format!(
                "How big apps draw, and how sharp. An app's own values, set on its page, \
                     come first. {NEXT_START}"
            ),
            cx,
        )
        .child(
            Card::new()
                .child(
                    Row::new("Display size")
                        .description(DENSITY_HELP)
                        .control(ui::slider(
                            &self.density,
                            "Display size",
                            |v| format!("{v:.2}×"),
                            cx,
                        )),
                )
                .child(
                    Row::new("Render resolution")
                        .description(RENDER_HELP)
                        .control(scales),
                ),
        )
    }

    fn reset_apps(&mut self, cx: &mut Context<Self>) {
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, settings::Permissions::reset_windows)
        });
        let result = settings::forget_window_sizes(&self.prefix);
        eprintln!("hub: reset app windows: {result:?}");
        cx.notify();
    }
}

impl Render for WindowsPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let defaults = self.prefs.read(cx).permissions().window_defaults;
        let size_row = self.size_row(cx);
        let mode_row = self.mode_row(cx);
        let reset_row = self.reset_row(cx);
        let display = self.display_section(cx);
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
                    "Droiduin's, with Back and the size menu, where the desktop lets apps \
                     draw their own. Takes the app's colors and follows dark mode."
                }
                TitleBar::Always => {
                    "Droiduin's, even where the desktop wants to decorate windows itself \
                     (Hyprland, which draws no title bar). A desktop that draws its own then \
                     shows both."
                }
                TitleBar::Desktop => {
                    "The desktop's, as other apps have. Desktops that draw none (GNOME) show \
                     no title bar."
                }
            })
            .control(ui::segmented(
                "title-bar",
                TITLE_BARS,
                TITLE_BAR_ORDER
                    .iter()
                    .position(|&t| t == defaults.title_bar),
                move |i, _, cx| {
                    let t = TITLE_BAR_ORDER[i];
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
        let toc = &self.toc;
        Page::new("windows-page", "Windows")
            .scroll(toc.scroll())
            .description(
                "How app windows look and behave. An app's own size mode, set on its page or \
                 in its title bar, comes first, then the size mode here; a window that isn't \
                 locked to a size opens at the size it last had, else the default size.",
            )
            .child(
                toc.section(
                    0,
                    ui::section("New windows", NEXT_START, cx).child(
                        Card::new()
                            .child(size_row)
                            .child(mode_row)
                            .child(remember)
                            .child(title_bar)
                            .child(reset_row),
                    ),
                ),
            )
            .child(toc.section(1, display))
            .child(toc.section(2, self.sizes.clone()))
            .child(toc.section(3, self.ratios.clone()))
            .child(
                toc.section(
                    4,
                    ui::section(
                        "Back",
                        "Besides the title bar's Back button, these work as Android's Back. \
                     Changes apply at once.",
                        cx,
                    )
                    .child(back),
                ),
            )
    }
}

/// An app's "Window" section, for the app page that is open.
pub struct AppWindow {
    prefs: Entity<Prefs>,
    package: String,
    first: Entity<InputState>,
    second: Entity<InputState>,
    /// Custom fields are open for this list, not yet applied.
    custom: Option<PresetKind>,
    error: Option<SharedString>,
    /// The app's own Display size.
    density: Entity<SliderState>,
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
        let (min, max, step) = DENSITY_RANGE;
        let density = cx.new(|_| SliderState::new().min(min).max(max).step(step));
        let on_density = |this: &mut Self,
                          _: Entity<SliderState>,
                          e: &SliderEvent,
                          cx: &mut Context<Self>| match e {
            SliderEvent::Change(_) => cx.notify(),
            SliderEvent::Release(v) => this.set_density(Some(v.start()), cx),
        };
        AppWindow {
            _subscriptions: vec![
                cx.observe(&prefs, |_, _, cx| cx.notify()),
                cx.subscribe_in(&first, window, on_enter),
                cx.subscribe_in(&second, window, on_enter),
                cx.subscribe(&density, on_density),
            ],
            density,
            prefs,
            package: String::new(),
            first,
            second,
            custom: None,
            error: None,
        }
    }

    /// Shows `package`'s choice.
    pub fn show(&mut self, package: &str, window: &mut Window, cx: &mut Context<Self>) {
        if self.package == package {
            return;
        }
        self.package = package.to_owned();
        self.custom = None;
        self.error = None;
        let p = self.prefs.read(cx);
        let factor = (p.permissions().apps.get(package))
            .and_then(|a| a.density_factor)
            .unwrap_or(p.effective().density_factor);
        self.density
            .update(cx, |s, cx| s.set_value(factor, window, cx));
        cx.notify();
    }

    /// Makes `own` the app's own Display size (`None`: the setting's).
    fn set_density(&mut self, own: Option<f32>, cx: &mut Context<Self>) {
        // Whole steps of the slider, without float noise in the file.
        let own = own.map(|f| (f * 100.0).round() / 100.0);
        eprintln!("hub: {} display size = {own:?}", self.package);
        let package = self.package.clone();
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| {
                ps.apps.entry(package).or_default().density_factor = own
            })
        });
    }

    /// Makes `own` the app's own Render resolution (`None`: the setting's).
    fn set_render(&mut self, own: Option<f32>, cx: &mut Context<Self>) {
        eprintln!("hub: {} render scale = {own:?}", self.package);
        let package = self.package.clone();
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| {
                ps.apps.entry(package).or_default().render_scale = own
            })
        });
    }

    /// The app's "Display size" row: the setting's, or its own on a slider.
    fn density_row(&self, cx: &mut Context<Self>) -> Row {
        let p = self.prefs.read(cx);
        let default = p.effective().density_factor;
        let own = (p.permissions().apps.get(&self.package)).and_then(|a| a.density_factor);
        let section = cx.entity();
        let choices = ui::segmented(
            SharedString::from(format!("display-size-{}", self.package)),
            APP_DENSITY_CHOICES,
            Some(usize::from(own.is_some())),
            move |i, window, cx| {
                section.update(cx, |this, cx| {
                    // Its own starts at the setting's.
                    this.density
                        .update(cx, |s, cx| s.set_value(default, window, cx));
                    this.set_density((i == 1).then_some(default), cx)
                })
            },
        );
        let description = match own {
            None => {
                format!("Follows Display size on the Windows page ({default:.2}×). {DENSITY_HELP}")
            }
            Some(_) => DENSITY_HELP.to_owned(),
        };
        Row::new("Display size")
            .description(description)
            .control(choices)
            .when(own.is_some(), |row| {
                row.below(ui::slider(
                    &self.density,
                    "Display size",
                    |v| format!("{v:.2}×"),
                    cx,
                ))
            })
    }

    /// The app's "Render resolution" row: the setting's, or its own.
    fn render_row(&self, cx: &mut Context<Self>) -> Row {
        let p = self.prefs.read(cx);
        let default = p.effective().render_scale;
        let own = (p.permissions().apps.get(&self.package)).and_then(|a| a.render_scale);
        let section = cx.entity();
        let selected = match own {
            None => Some(0),
            Some(r) => RENDER_SCALES.iter().position(|&s| s == r).map(|i| i + 1),
        };
        let choices = ui::segmented(
            SharedString::from(format!("render-scale-{}", self.package)),
            APP_RENDER_CHOICES,
            selected,
            move |i, _, cx| {
                let own = i.checked_sub(1).map(|i| RENDER_SCALES[i]);
                section.update(cx, |this, cx| this.set_render(own, cx))
            },
        );
        let description = match own {
            None => {
                format!("Follows Render resolution on the Windows page ({default}×). {RENDER_HELP}")
            }
            Some(_) => RENDER_HELP.to_owned(),
        };
        Row::new("Render resolution")
            .description(description)
            .control(choices)
    }

    /// Makes `own` the app's own mode (`None`: the default mode).
    fn set(&mut self, own: Option<SizeMode>, cx: &mut Context<Self>) {
        eprintln!(
            "hub: {} window = {}",
            self.package,
            own.map_or_else(|| "default".to_owned(), |m| m.key())
        );
        self.custom = None;
        self.error = None;
        let package = self.package.clone();
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.apps.entry(package).or_default().window = own)
        });
    }

    /// Opens the custom fields for `kind`, filled with `value`.
    fn edit(
        &mut self,
        kind: PresetKind,
        (a, b): (u32, u32),
        window: &mut Window,
        cx: &mut Context<Self>,
    ) {
        self.first
            .update(cx, |s, cx| s.set_value(a.to_string(), window, cx));
        self.second
            .update(cx, |s, cx| s.set_value(b.to_string(), window, cx));
        self.custom = Some(kind);
        self.error = None;
        cx.notify();
    }

    fn apply_typed(&mut self, cx: &mut Context<Self>) {
        let Some(kind) = self.custom else {
            return;
        };
        let sep = match kind {
            PresetKind::Size => 'x',
            PresetKind::Ratio => ':',
        };
        match kind.parse(&read_pair(&self.first, &self.second, sep, cx)) {
            Some(v) => self.set(Some(kind.mode(v)), cx),
            None => {
                self.error = Some(value_error(kind));
                cx.notify();
            }
        }
    }
}

impl Render for AppWindow {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let perms = self.prefs.read(cx).permissions();
        let own = perms.own_window(&self.package);
        let default = perms.window_defaults.mode;
        let size = perms.window_defaults.size;
        let presets = perms.window_presets.clone();
        let shown = match (self.custom, own) {
            (Some(PresetKind::Size), _) => "size",
            (Some(PresetKind::Ratio), _) => "ratio",
            (None, None) => "default",
            (None, Some(m)) => mode_key(m),
        };
        let package = &self.package;
        let section = cx.entity();
        let first = presets.clone();
        let modes = ui::segmented(
            SharedString::from(format!("window-mode-{package}")),
            APP_MODES,
            APP_MODES.iter().position(|m| m.0 == shown),
            move |i, _, cx| {
                let own = match APP_MODES[i].0 {
                    "default" => None,
                    "auto" => Some(SizeMode::Auto),
                    "resizable" => Some(SizeMode::Resizable),
                    "size" => Some(first_lock(PresetKind::Size, &first, size)),
                    _ => Some(first_lock(PresetKind::Ratio, &first, (9, 16))),
                };
                section.update(cx, |this, cx| this.set(own, cx))
            },
        );
        let description = match own {
            None => format!(
                "Follows the default size mode on the Windows page. {}",
                describe(default, &presets)
            ),
            Some(m) => describe(m, &presets),
        };
        let below = match (self.custom, own.and_then(locked)) {
            (Some(kind), current) => Some((kind, current.map(|c| c.1))),
            (None, Some((kind, value))) => Some((kind, Some(value))),
            _ => None,
        }
        .map(|(kind, value)| {
            let section = cx.entity();
            let custom = self.custom == Some(kind);
            let fallback = match kind {
                PresetKind::Size => size,
                PresetKind::Ratio => (4, 3),
            };
            let menu = preset_menu(
                SharedString::from(format!("window-value-{package}")),
                kind,
                &presets,
                value.filter(|_| !custom),
                Some(custom),
                move |picked, window, cx| {
                    section.update(cx, |this, cx| match picked {
                        Some(v) => this.set(Some(kind.mode(v)), cx),
                        None => this.edit(kind, value.unwrap_or(fallback), window, cx),
                    })
                },
            );
            let (between, label) = match kind {
                PresetKind::Size => ("×", "Use this size"),
                PresetKind::Ratio => (":", "Use this ratio"),
            };
            v_flex()
                .gap_2()
                .child(h_flex().child(menu))
                .when(custom, |d| {
                    d.child(pair_fields(
                        &self.first,
                        &self.second,
                        between,
                        Button::new(SharedString::from(format!("window-apply-{package}")))
                            .label(label)
                            .small()
                            .outline()
                            .on_click(cx.listener(|this, _, _, cx| this.apply_typed(cx))),
                        self.error.clone(),
                        cx,
                    ))
                })
        });
        let density_row = self.density_row(cx);
        let render_row = self.render_row(cx);
        ui::section("Window", NEXT_START, cx).child(
            Card::new()
                .child(
                    Row::new("Size")
                        .description(description)
                        .control(modes)
                        .when_some(below, |row, below| row.below(below)),
                )
                .child(density_row)
                .child(render_row),
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn modes_are_described_with_the_users_names() {
        let mut p = WindowPresets::default();
        assert!(
            describe(SizeMode::Size(720, 960), &p).starts_with("Always Tablet (720 × 960 dp);")
        );
        assert!(describe(SizeMode::Size(500, 800), &p).starts_with("Always 500 × 800 dp;"));
        assert!(describe(SizeMode::Ratio(9, 16), &p).starts_with("Keeps the 9:16 shape"));
        p.ratios[0].name = "Phone".into();
        assert!(describe(SizeMode::Ratio(9, 16), &p).starts_with("Keeps the Phone (9:16) shape"));
        // Every mode has its choice, on the Windows page and on an app's.
        for m in [
            SizeMode::Auto,
            SizeMode::Resizable,
            SizeMode::Size(1, 1),
            SizeMode::Ratio(1, 1),
        ] {
            assert!(DEFAULT_MODES.iter().any(|c| c.0 == mode_key(m)));
            assert!(APP_MODES.iter().any(|c| c.0 == mode_key(m)));
        }
        assert_eq!(
            first_lock(PresetKind::Ratio, &p, (1, 1)),
            SizeMode::Ratio(9, 16)
        );
        p.ratios.clear();
        assert_eq!(
            first_lock(PresetKind::Ratio, &p, (1, 1)),
            SizeMode::Ratio(1, 1)
        );
    }

    #[test]
    fn render_choices_name_their_scales() {
        for (i, r) in RENDER_SCALES.into_iter().enumerate() {
            assert_eq!(RENDER_CHOICES[i].1, format!("{r}×"));
            assert_eq!(APP_RENDER_CHOICES[i + 1], RENDER_CHOICES[i]);
        }
    }
}
