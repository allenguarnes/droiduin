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
    slider::{Slider, SliderEvent, SliderState},
    switch::Switch,
    v_flex,
};
use settings::{NightMode, Pref, Renderer, Store};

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
fn section(title: &str, detail: impl Into<gpui::SharedString>, cx: &gpui::App) -> gpui::Div {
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

fn page() -> gpui::Stateful<gpui::Div> {
    use gpui::{InteractiveElement as _, StatefulInteractiveElement as _};
    v_flex()
        .id("page")
        .size_full()
        .p_6()
        .gap_4()
        .overflow_y_scroll()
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
            None => "not reported",
        };
        let palette = eff.palette();

        page()
            .child(
                section(
                    "Night mode",
                    format!("Host: {host_night}. Apps see uiMode night bits from this."),
                    cx,
                )
                .child(
                    RadioGroup::horizontal("night")
                        .children(["Follow host", "Light", "Dark"].map(|l| Radio::new(l).label(l)))
                        .selected_index(Some(match night {
                            Pref::FollowHost => 0,
                            Pref::Set(NightMode::Light) => 1,
                            Pref::Set(NightMode::Dark) => 2,
                        }))
                        .on_click(cx.listener(|this, i: &usize, _, cx| {
                            let v = match i {
                                1 => Pref::Set(NightMode::Light),
                                2 => Pref::Set(NightMode::Dark),
                                _ => Pref::FollowHost,
                            };
                            this.edit(cx, |s| s.set_night_mode(v));
                        })),
                ),
            )
            .child(
                section(
                    "Accent color",
                    match host.accent {
                        Some(a) => {
                            format!("Host: #{a:06x}. Seeds the Material You system palette.")
                        }
                        None => "Host: not reported. Seeds the Material You system palette.".into(),
                    },
                    cx,
                )
                .child(
                    h_flex()
                        .gap_4()
                        .child(
                            Switch::new("accent-follow")
                                .label("Follow host")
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
                    None => Label::new("No accent: apps keep framework-res's built-in palette.")
                        .text_sm()
                        .into_any_element(),
                }),
            )
            .child(
                section(
                    "Font scale",
                    format!(
                        "Host: {}. Effective: {:.2}.",
                        host.font_scale
                            .map_or("not reported".into(), |s| format!("{s:.2}")),
                        eff.font_scale
                    ),
                    cx,
                )
                .child(
                    Switch::new("font-follow")
                        .label("Follow host")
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

pub struct DeveloperPage {
    prefs: Entity<Prefs>,
    /// Window, transition and animator duration scales, in that order.
    scales: [Entity<SliderState>; 3],
    density: Entity<SliderState>,
    _subscriptions: Vec<Subscription>,
}

const SCALE_TITLES: [&str; 3] = [
    "Window animation scale",
    "Transition animation scale",
    "Animator duration scale",
];

impl DeveloperPage {
    pub fn new(prefs: Entity<Prefs>, _: &mut Window, cx: &mut Context<Self>) -> Self {
        let eff = prefs.read(cx).effective().clone();
        let mut subs = vec![cx.observe(&prefs, |_, _, cx| cx.notify())];
        let range = (0.0, 10.0, 0.5);
        let mut make = |value, write: fn(&mut Store, f32), cx: &mut Context<Self>| {
            let (state, sub) = slider(&prefs, range, value, write, cx);
            subs.push(sub);
            state
        };
        let scales = [
            make(
                eff.window_animation_scale,
                |s, v| s.set_window_animation_scale(Pref::Set(v)),
                cx,
            ),
            make(
                eff.transition_animation_scale,
                |s, v| s.set_transition_animation_scale(Pref::Set(v)),
                cx,
            ),
            make(
                eff.animator_duration_scale,
                |s, v| s.set_animator_duration_scale(Pref::Set(v)),
                cx,
            ),
        ];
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
        let values = [
            eff.window_animation_scale,
            eff.transition_animation_scale,
            eff.animator_duration_scale,
        ];
        let host_anim = p
            .host()
            .animation_scale
            .map_or("not reported".into(), |s| format!("{s:.1}"));
        let renderer = eff.renderer;
        let density = eff.density_factor;
        let renderers = [
            (Renderer::Auto, "Auto"),
            (Renderer::Vulkan, "Vulkan"),
            (Renderer::Gl, "GL"),
            (Renderer::Raster, "Raster"),
        ];
        page()
            .children((0..3).map(|i| {
                section(
                    SCALE_TITLES[i],
                    format!(
                        "{:.1}× (host: {host_anim}; 0 turns animations off)",
                        values[i]
                    ),
                    cx,
                )
                .child(Slider::new(&self.scales[i]).w(px(320.)))
            }))
            .child(
                section("Renderer", "How apps draw: Auto picks Vulkan, then GL.", cx).child(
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
                    "Density factor",
                    format!("{density:.2}× the output's density."),
                    cx,
                )
                .child(Slider::new(&self.density).w(px(320.))),
            )
    }
}
