//! The Appearance and Developer pages: controls bound to the settings store through
//! [`Prefs`]. Each control writes its key at once; "follow host" switches show what the
//! desktop currently says.

use gpui::{
    AppContext as _, Context, Entity, Hsla, IntoElement, ParentElement as _, Render, Rgba,
    Styled as _, Subscription, Window, div, prelude::FluentBuilder as _, px, rgb,
};
use gpui_component::{
    ActiveTheme as _, Sizable as _,
    color_picker::{ColorPicker, ColorPickerEvent, ColorPickerState},
    h_flex,
    slider::{Slider, SliderEvent, SliderState},
    switch::Switch,
    v_flex,
};
use settings::{Effective, NightMode, Pref, Renderer, Store};

use crate::{
    prefs::Prefs,
    ui::{self, Card, Page, Row},
};

/// Fallback accent for the picker when neither the store nor the host has one.
const DEFAULT_ACCENT: u32 = 0x4285f4;

fn hsla(rgb24: u32) -> Hsla {
    rgb(rgb24).into()
}

fn rgb24(color: Hsla) -> u32 {
    let c = Rgba::from(color);
    let byte = |v: f32| (v.clamp(0., 1.) * 255.).round() as u32;
    byte(c.r) << 16 | byte(c.g) << 8 | byte(c.b)
}

/// A slider writing a `Pref<f32>`-like value to the store on release.
fn slider<T: 'static>(
    prefs: &Entity<Prefs>,
    range: (f32, f32, f32),
    value: f32,
    write: fn(&mut Store, f32),
    cx: &mut Context<T>,
) -> (Entity<SliderState>, Subscription) {
    let (min, max, step) = range;
    let state = cx.new(|_| {
        SliderState::new()
            .min(min)
            .max(max)
            .step(step)
            .default_value(value)
    });
    let prefs = prefs.clone();
    let sub = cx.subscribe(&state, move |_, _, e: &SliderEvent, cx| {
        if let SliderEvent::Release(v) = e {
            let v = v.start();
            prefs.update(cx, |p, cx| p.edit(cx, |s| write(s, v)));
        }
    });
    (state, sub)
}

/// The night mode choices, in order: value, id, label.
const NIGHT_OPTIONS: [(Pref<NightMode>, &str, &str); 3] = [
    (Pref::FollowHost, "night-follow", "Match desktop"),
    (Pref::Set(NightMode::Light), "night-light", "Light"),
    (Pref::Set(NightMode::Dark), "night-dark", "Dark"),
];

/// How wide a slider in a row is.
const SLIDER_WIDTH: f32 = 200.;

/// A slider in a row, with its value after it.
fn slider_control(state: &Entity<SliderState>, label: &'static str, value: String) -> gpui::Div {
    h_flex()
        .gap_3()
        .child(
            Slider::new(state)
                .accessibility_label(label)
                .w(px(SLIDER_WIDTH)),
        )
        .child(div().w(px(44.)).text_sm().child(value))
}

/// A "Match desktop" switch.
fn follow_switch(id: &'static str, label: &'static str, on: bool) -> Switch {
    Switch::new(id)
        .label("Match desktop")
        .accessibility_label(format!("{label}: match desktop"))
        .checked(on)
}

/// How a page shows a desktop setting the host doesn't report.
const NOT_DETECTED: &str = "not detected";

pub struct AppearancePage {
    prefs: Entity<Prefs>,
    accent: Entity<ColorPickerState>,
    font_scale: Entity<SliderState>,
    _subscriptions: Vec<Subscription>,
}

impl AppearancePage {
    pub fn new(prefs: Entity<Prefs>, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let p = prefs.read(cx);
        let seed = p.effective().accent.unwrap_or(DEFAULT_ACCENT);
        let scale = p.effective().font_scale;
        let accent = cx.new(|cx| ColorPickerState::new(window, cx).default_value(hsla(seed)));
        let (font_scale, font_sub) = slider(
            &prefs,
            (0.85, 2.0, 0.05),
            scale,
            |s, v| s.set_font_scale(Pref::Set(v)),
            cx,
        );
        let prefs2 = prefs.clone();
        let accent_sub = cx.subscribe(&accent, move |_, _, e: &ColorPickerEvent, cx| {
            if let ColorPickerEvent::Change(Some(color)) = e {
                let v = rgb24(*color);
                prefs2.update(cx, |p, cx| p.edit(cx, |s| s.set_accent(Pref::Set(v))));
            }
        });
        AppearancePage {
            _subscriptions: vec![
                cx.observe(&prefs, |_, _, cx| cx.notify()),
                font_sub,
                accent_sub,
            ],
            prefs,
            accent,
            font_scale,
        }
    }

    fn edit(&self, cx: &mut Context<Self>, f: impl FnOnce(&mut Store)) {
        self.prefs.update(cx, |p, cx| p.edit(cx, f));
    }
}

impl Render for AppearancePage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let p = self.prefs.read(cx);
        let (store, host, eff) = (p.store(), p.host(), p.effective().clone());
        let night = store.night_mode();
        let accent_follow = store.accent() == Pref::FollowHost;
        let font_follow = store.font_scale() == Pref::FollowHost;
        let host_night = match host.night_mode {
            Some(NightMode::Dark) => "dark",
            Some(NightMode::Light) => "light",
            None => NOT_DETECTED,
        };
        let palette = match eff.palette() {
            Some(palette) => v_flex()
                .w_full()
                .border_1()
                .border_color(cx.theme().border)
                .rounded(cx.theme().radius)
                .overflow_hidden()
                .children(palette.colors.iter().map(|tones| {
                    h_flex().w_full().children(
                        tones
                            .iter()
                            .map(|&argb| div().h(px(16.)).flex_1().bg(hsla(argb & 0xff_ffff))),
                    )
                }))
                .into_any_element(),
            None => ui::muted("No accent color: apps use their own default colors.", cx)
                .into_any_element(),
        };
        let this = cx.entity();
        let theme = ui::segmented(
            "night",
            NIGHT_OPTIONS.map(|(_, id, l)| (id, l)),
            NIGHT_OPTIONS.iter().position(|(v, ..)| *v == night),
            move |i, _, cx| {
                let v = NIGHT_OPTIONS[i].0;
                this.update(cx, |this, cx| this.edit(cx, |s| s.set_night_mode(v)));
            },
        );

        Page::new("appearance-page", "Appearance")
            .description("How apps look. Each setting can follow your desktop's.")
            .child(
                Card::new()
                    .child(
                        Row::new("Theme")
                            .description(format!(
                                "Light or dark look for apps. Your desktop: {host_night}."
                            ))
                            .control(theme),
                    )
                    .child(
                        Row::new("Accent color")
                            .description(format!(
                                "Apps that use dynamic colors (Material You) build their colors \
                                 from it. Your desktop: {}.",
                                host.accent
                                    .map_or(NOT_DETECTED.into(), |a| format!("#{a:06x}"))
                            ))
                            .control(
                                h_flex()
                                    .gap_4()
                                    .when(!accent_follow, |d| {
                                        d.child(ColorPicker::new(&self.accent).small())
                                    })
                                    .child(
                                        follow_switch(
                                            "accent-follow",
                                            "Accent color",
                                            accent_follow,
                                        )
                                        .on_click(
                                            cx.listener(|this, on: &bool, _, cx| {
                                                let v = if *on {
                                                    Pref::FollowHost
                                                } else {
                                                    Pref::Set(rgb24(
                                                        this.accent
                                                            .read(cx)
                                                            .value()
                                                            .unwrap_or(hsla(DEFAULT_ACCENT)),
                                                    ))
                                                };
                                                this.edit(cx, |s| s.set_accent(v));
                                            }),
                                        ),
                                    ),
                            )
                            .below(palette),
                    )
                    .child(
                        Row::new("Font size")
                            .description(format!(
                                "Size of text in apps: {:.2}×. Your desktop: {}.",
                                eff.font_scale,
                                host.font_scale
                                    .map_or(NOT_DETECTED.into(), |s| format!("{s:.2}×"))
                            ))
                            .control(
                                h_flex()
                                    .gap_4()
                                    .when(!font_follow, |d| {
                                        d.child(
                                            Slider::new(&self.font_scale)
                                                .accessibility_label("Font size")
                                                .w(px(SLIDER_WIDTH)),
                                        )
                                    })
                                    .child(
                                        follow_switch("font-follow", "Font size", font_follow)
                                            .on_click(cx.listener(|this, on: &bool, _, cx| {
                                                let v = if *on {
                                                    Pref::FollowHost
                                                } else {
                                                    Pref::Set(
                                                        this.font_scale.read(cx).value().start(),
                                                    )
                                                };
                                                this.edit(cx, |s| s.set_font_scale(v));
                                            })),
                                    ),
                            ),
                    ),
            )
    }
}

/// An animation scale on the Developer page: its title, its effective value, and how a
/// slider writes it to the store.
struct Scale {
    title: &'static str,
    value: fn(&Effective) -> f32,
    write: fn(&mut Store, f32),
}

const SCALES: [Scale; 3] = [
    Scale {
        title: "Window animation scale",
        value: |e| e.window_animation_scale,
        write: |s, v| s.set_window_animation_scale(Pref::Set(v)),
    },
    Scale {
        title: "Transition animation scale",
        value: |e| e.transition_animation_scale,
        write: |s, v| s.set_transition_animation_scale(Pref::Set(v)),
    },
    Scale {
        title: "Animator duration scale",
        value: |e| e.animator_duration_scale,
        write: |s, v| s.set_animator_duration_scale(Pref::Set(v)),
    },
];

pub struct DeveloperPage {
    prefs: Entity<Prefs>,
    /// One slider per entry of `SCALES`.
    scales: [Entity<SliderState>; 3],
    density: Entity<SliderState>,
    _subscriptions: Vec<Subscription>,
}

impl DeveloperPage {
    pub fn new(prefs: Entity<Prefs>, _: &mut Window, cx: &mut Context<Self>) -> Self {
        let eff = prefs.read(cx).effective().clone();
        let mut subs = vec![cx.observe(&prefs, |_, _, cx| cx.notify())];
        let scales = SCALES.each_ref().map(|scale| {
            let value = (scale.value)(&eff);
            let (state, sub) = slider(&prefs, (0.0, 10.0, 0.5), value, scale.write, cx);
            subs.push(sub);
            state
        });
        let (density, sub) = slider(
            &prefs,
            (0.5, 2.0, 0.05),
            eff.density_factor,
            |s, v| s.set_density_factor(Some(v)),
            cx,
        );
        subs.push(sub);
        DeveloperPage {
            prefs,
            scales,
            density,
            _subscriptions: subs,
        }
    }
}

/// The renderer choices, in order: value, id, label.
const RENDERERS: [(Renderer, &str, &str); 4] = [
    (Renderer::Auto, "renderer-auto", "Auto"),
    (Renderer::Vulkan, "renderer-vulkan", "Vulkan"),
    (Renderer::Gl, "renderer-gl", "OpenGL"),
    (Renderer::Raster, "renderer-raster", "Software"),
];

impl Render for DeveloperPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let p = self.prefs.read(cx);
        let eff = p.effective();
        let host_anim = p
            .host()
            .animation_scale
            .map_or(NOT_DETECTED.into(), |s| format!("{s:.1}×"));
        let renderer = eff.renderer;
        let density = eff.density_factor;
        let detailed_logs = p.store().detailed_logs();
        let scales = SCALES.iter().zip(&self.scales).map(|(scale, state)| {
            Row::new(scale.title).control(slider_control(
                state,
                scale.title,
                format!("{:.1}×", (scale.value)(eff)),
            ))
        });
        let prefs = self.prefs.clone();
        let renderers = ui::segmented(
            "renderer",
            RENDERERS.map(|(_, id, l)| (id, l)),
            RENDERERS.iter().position(|(r, ..)| *r == renderer),
            move |i, _, cx| {
                let r = RENDERERS[i].0;
                prefs.update(cx, |p, cx| p.edit(cx, |s| s.set_renderer(r)));
            },
        );
        Page::new("developer-page", "Developer")
            .description("Settings for testing and debugging apps.")
            .child(
                ui::section(
                    "Animations",
                    format!("0 turns animations off. Your desktop: {host_anim}."),
                    cx,
                )
                .child(Card::new().children(scales)),
            )
            .child(
                ui::section("Display", "How apps draw, and how big.", cx).child(
                    Card::new()
                        .child(
                            Row::new("Renderer")
                                .description(
                                    "Auto uses Vulkan when it can, then OpenGL, then software.",
                                )
                                .control(renderers),
                        )
                        .child(
                            Row::new("Display size")
                                .description("Larger values make everything in apps bigger.")
                                .control(slider_control(
                                    &self.density,
                                    "Display size",
                                    format!("{density:.2}×"),
                                )),
                        ),
                ),
            )
            .child(
                ui::section(
                    "Troubleshooting",
                    "For reporting a problem with an app.",
                    cx,
                )
                .child(
                    Card::new().child(
                        Row::new("Detailed logs")
                            .description(
                                "Adds Droiduin's own diagnostics to each app's log. Turn on, \
                                 reproduce the problem, then attach the log to your report.",
                            )
                            .control(
                                Switch::new("detailed-logs")
                                    .accessibility_label("Detailed logs")
                                    .checked(detailed_logs)
                                    .on_click(cx.listener(|this, on: &bool, _, cx| {
                                        let on = *on;
                                        this.prefs.update(cx, |p, cx| {
                                            p.edit(cx, |s| s.set_detailed_logs(on))
                                        });
                                    })),
                            ),
                    ),
                ),
            )
    }
}

#[cfg(test)]
mod tests {
    use settings::Host;

    use super::*;

    #[test]
    fn each_scale_slider_writes_the_scale_it_shows() {
        for (i, scale) in SCALES.iter().enumerate() {
            let mut store = Store::default();
            (scale.write)(&mut store, 2.5);
            let eff = Effective::resolve(&store, &Host::default());
            for (j, other) in SCALES.iter().enumerate() {
                let want = if i == j { 2.5 } else { 1.0 };
                assert_eq!(
                    (other.value)(&eff),
                    want,
                    "{} wrote {}",
                    scale.title,
                    other.title
                );
            }
        }
    }

    #[test]
    fn night_options_cover_every_store_value_once() {
        for pref in [
            Pref::FollowHost,
            Pref::Set(NightMode::Light),
            Pref::Set(NightMode::Dark),
        ] {
            let mut store = Store::default();
            store.set_night_mode(pref);
            let hits = NIGHT_OPTIONS
                .iter()
                .filter(|(v, ..)| *v == store.night_mode());
            assert_eq!(hits.count(), 1, "{pref:?}");
        }
    }

    #[test]
    fn accent_round_trips_through_the_color_picker() {
        for rgb in [0x000000, 0xffffff, 0x4285f4, 0x123456, 0xfe0102] {
            assert_eq!(rgb24(hsla(rgb)), rgb, "#{rgb:06x}");
        }
    }
}
