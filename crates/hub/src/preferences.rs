//! The Appearance and Developer pages: controls bound to the settings store through
//! [`Prefs`]. Each control writes its key at once; "follow host" switches show what the
//! desktop currently says.

use gpui::{
    AppContext as _, Context, Entity, Hsla, IntoElement, ParentElement as _, Render, Rgba,
    Styled as _, Subscription, Window, div, prelude::FluentBuilder as _, px, rgb,
};
use gpui_component::{
    ActiveTheme as _, StyledExt as _,
    color_picker::{ColorPicker, ColorPickerEvent, ColorPickerState},
    h_flex,
    label::Label,
    radio::{Radio, RadioGroup},
    scroll::{Scrollable, ScrollableElement as _},
    slider::{Slider, SliderEvent, SliderState},
    switch::Switch,
    v_flex,
};
use settings::{Effective, NightMode, Pref, Renderer, Store};

use crate::prefs::Prefs;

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

/// A titled block of controls.
pub(crate) fn section(
    title: &str,
    detail: impl Into<gpui::SharedString>,
    cx: &gpui::App,
) -> gpui::Div {
    v_flex()
        .gap_2()
        .pb_4()
        .border_b_1()
        .border_color(cx.theme().border)
        .child(div().font_semibold().child(title.to_owned()))
        .child(
            div()
                .text_sm()
                .text_color(cx.theme().muted_foreground)
                .child(detail.into()),
        )
}

pub(crate) fn page() -> Scrollable<gpui::Stateful<gpui::Div>> {
    use gpui::InteractiveElement as _;
    v_flex()
        .id("page")
        .size_full()
        .p_6()
        .gap_4()
        .overflow_y_scrollbar()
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

/// The night mode radio buttons, in order.
const NIGHT_OPTIONS: [(Pref<NightMode>, &str); 3] = [
    (Pref::FollowHost, "Match desktop"),
    (Pref::Set(NightMode::Light), "Light"),
    (Pref::Set(NightMode::Dark), "Dark"),
];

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
        let palette = eff.palette();

        page()
            .child(
                section(
                    "Theme",
                    format!("Light or dark look for apps. Your desktop: {host_night}."),
                    cx,
                )
                .child(
                    RadioGroup::horizontal("night")
                        .children(NIGHT_OPTIONS.map(|(_, l)| Radio::new(l).label(l)))
                        .selected_index(NIGHT_OPTIONS.iter().position(|(v, _)| *v == night))
                        .on_click(cx.listener(|this, i: &usize, _, cx| {
                            let v = NIGHT_OPTIONS[*i].0;
                            this.edit(cx, |s| s.set_night_mode(v));
                        })),
                ),
            )
            .child(
                section(
                    "Accent color",
                    format!(
                        "Apps that use dynamic colors (Material You) build their colors from it. \
                         Your desktop: {}.",
                        host.accent
                            .map_or(NOT_DETECTED.into(), |a| format!("#{a:06x}"))
                    ),
                    cx,
                )
                .child(
                    h_flex()
                        .gap_4()
                        .child(
                            Switch::new("accent-follow")
                                .label("Match desktop")
                                .checked(accent_follow)
                                .on_click(cx.listener(|this, on: &bool, _, cx| {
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
                                })),
                        )
                        .when(!accent_follow, |d| {
                            d.child(ColorPicker::new(&self.accent).label("Custom"))
                        }),
                )
                .child(match palette {
                    Some(palette) => {
                        v_flex()
                            .w_full()
                            .gap_1()
                            .children(palette.colors.iter().map(|tones| {
                                h_flex().w_full().children(tones.iter().map(|&argb| {
                                    div().h(px(20.)).flex_1().bg(hsla(argb & 0xff_ffff))
                                }))
                            }))
                            .into_any_element()
                    }
                    None => Label::new("No accent color: apps use their own default colors.")
                        .text_sm()
                        .into_any_element(),
                }),
            )
            .child(
                section(
                    "Font size",
                    format!(
                        "Size of text in apps: {:.2}×. Your desktop: {}.",
                        eff.font_scale,
                        host.font_scale
                            .map_or(NOT_DETECTED.into(), |s| format!("{s:.2}×"))
                    ),
                    cx,
                )
                .child(
                    Switch::new("font-follow")
                        .label("Match desktop")
                        .checked(font_follow)
                        .on_click(cx.listener(|this, on: &bool, _, cx| {
                            let v = if *on {
                                Pref::FollowHost
                            } else {
                                Pref::Set(this.font_scale.read(cx).value().start())
                            };
                            this.edit(cx, |s| s.set_font_scale(v));
                        })),
                )
                .when(!font_follow, |d| {
                    d.child(Slider::new(&self.font_scale).w(px(320.)))
                }),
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
        let renderers = [
            (Renderer::Auto, "Auto"),
            (Renderer::Vulkan, "Vulkan"),
            (Renderer::Gl, "OpenGL"),
            (Renderer::Raster, "Software"),
        ];
        page()
            .children(SCALES.iter().zip(&self.scales).map(|(scale, state)| {
                section(
                    scale.title,
                    format!(
                        "{:.1}×. 0 turns animations off. Your desktop: {host_anim}.",
                        (scale.value)(eff)
                    ),
                    cx,
                )
                .child(Slider::new(state).w(px(320.)))
            }))
            .child(
                section(
                    "Renderer",
                    "How apps draw. Auto uses Vulkan when it can, then OpenGL, then software.",
                    cx,
                )
                .child(
                    RadioGroup::horizontal("renderer")
                        .children(renderers.map(|(_, l)| Radio::new(l).label(l)))
                        .selected_index(renderers.iter().position(|(r, _)| *r == renderer))
                        .on_click(cx.listener(move |this, i: &usize, _, cx| {
                            let r = renderers[*i].0;
                            this.prefs
                                .update(cx, |p, cx| p.edit(cx, |s| s.set_renderer(r)));
                        })),
                ),
            )
            .child(
                section(
                    "Display size",
                    format!("{density:.2}×. Larger values make everything in apps bigger."),
                    cx,
                )
                .child(Slider::new(&self.density).w(px(320.))),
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
                .filter(|(v, _)| *v == store.night_mode());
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
