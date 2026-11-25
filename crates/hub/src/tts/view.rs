//! The Speech page's view: its three sections (Engine, Voice, Natural voices) over the
//! page's state (`super`).

use std::sync::atomic::Ordering;

use gpui::{
    Context, Entity, IntoElement, ParentElement as _, Render, SharedString, Styled as _, Window,
    div, prelude::FluentBuilder as _, px,
};
use gpui_component::{
    Disableable as _, IconName, Sizable as _,
    alert::Alert,
    button::{Button, ButtonVariants as _},
    h_flex,
    label::Label,
    progress::Progress as ProgressBar,
    slider::{Slider, SliderState},
    spinner::Spinner,
    tag::Tag,
    v_flex,
};
use speech::engine::kokoro;

use super::{
    JobKind, SpeechPage, helper, megabytes,
    natural::{self, CREDITS, State},
    voices,
};
use crate::ui::{self, Card, Page, Row};

impl SpeechPage {
    fn engine_section(&self, default: Option<&str>, cx: &mut Context<Self>) -> gpui::Div {
        let rows = self.engines().into_iter().enumerate().map(|(i, e)| {
            let control = if default == Some(e.id.as_str()) {
                Tag::primary().outline().child("Default").into_any_element()
            } else {
                let id = e.id.clone();
                Button::new(("tts-default", i))
                    .label("Make default")
                    .small()
                    .outline()
                    .disabled(!e.available)
                    .accessibility_label(format!("Make {} the default", e.label))
                    .on_click(cx.listener(move |this, _, _, cx| this.make_default(id.clone(), cx)))
                    .into_any_element()
            };
            Row::new(e.label)
                .description_opt((!e.description.is_empty()).then_some(e.description))
                .control(control)
        });
        let mut section = ui::section(
            "Engine",
            "Apps read aloud with the default engine unless they choose another.",
            cx,
        )
        .child(Card::new().children(rows));
        if let Some(Err(e)) = &self.listing {
            section = section.child(ui::muted(
                format!("Couldn't ask the speech helper for its engines: {e}"),
                cx,
            ));
        }
        section
    }

    fn voice_section(&self, default: Option<&str>, cx: &mut Context<Self>) -> gpui::Div {
        let store = self.prefs.read(cx).store();
        let engine = default.and_then(|id| self.listing()?.engine(id));
        let voice_row = match engine {
            Some(engine) => {
                let id = engine.info.id.clone();
                let offered: Vec<_> = engine
                    .voices
                    .iter()
                    .filter(|v| voices::offered(v))
                    .collect();
                let names: Vec<String> = offered.iter().map(|v| v.name.clone()).collect();
                let mut options: Vec<SharedString> = vec!["Automatic".into()];
                options.extend(offered.iter().map(|v| voices::label(&id, v).into()));
                let chosen = store.tts_voice(&id);
                let selected = chosen
                    .and_then(|c| names.iter().position(|n| n == c))
                    .map_or(0, |i| i + 1);
                let page = cx.entity().downgrade();
                Row::new("Voice")
                    .description(format!("For {}", engine.info.label))
                    .control(ui::menu_button(
                        "tts-voice",
                        "Voice",
                        options,
                        selected,
                        move |i, _, cx| {
                            let voice = i.checked_sub(1).and_then(|i| names.get(i)).cloned();
                            eprintln!(
                                "hub: speech: voice for {id} = {}",
                                voice.as_deref().unwrap_or("automatic")
                            );
                            let id = id.clone();
                            _ = page.update(cx, |p, cx| {
                                p.edit(cx, |s| s.set_tts_voice(&id, voice.as_deref()))
                            });
                        },
                    ))
                    .into_any_element()
            }
            None => Row::new("Voice")
                .description("Choose a default engine first.")
                .into_any_element(),
        };
        let slider = |state: &Entity<SliderState>, label: &'static str, value: f32| {
            h_flex()
                .gap_3()
                .child(Slider::new(state).accessibility_label(label).w(px(200.)))
                .child(div().w(px(44.)).text_sm().child(format!("{value:.2}×")))
        };
        let busy = self.preview.is_some();
        let listen = match busy {
            false => Button::new("tts-listen")
                .icon(IconName::Play)
                .label("Listen")
                .primary()
                .small()
                .disabled(engine.is_none())
                .on_click(cx.listener(|this, _, _, cx| this.listen(cx))),
            true => Button::new("tts-stop")
                .icon(gpui_kit_assets::IconName::CircleStop)
                .label("Stop")
                .outline()
                .small()
                .on_click(cx.listener(|this, _, _, cx| this.stop(cx))),
        };
        let normal = store.tts_rate().is_none() && store.tts_pitch().is_none();
        ui::section(
            "Voice",
            "What apps get when they don't set their own voice, rate or pitch.",
            cx,
        )
        .child(
            Card::new()
                .child(voice_row)
                .child(Row::new("Speech rate").control(slider(
                    &self.rate,
                    "Speech rate",
                    store.tts_rate().unwrap_or(1.0),
                )))
                .child(Row::new("Pitch").control(slider(
                    &self.pitch,
                    "Pitch",
                    store.tts_pitch().unwrap_or(1.0),
                )))
                .child(
                    Row::new("Normal rate and pitch").control(
                        Button::new("tts-reset")
                            .label("Reset")
                            .small()
                            .outline()
                            .disabled(normal)
                            .on_click(cx.listener(|this, _, window, cx| this.reset(window, cx))),
                    ),
                )
                .child(
                    Row::new("Preview")
                        .description(format!("“{}”", helper::SAMPLE))
                        .control(listen),
                ),
        )
        .when_some(self.preview_message.clone(), |d, m| {
            d.child(ui::muted(m, cx))
        })
    }

    fn natural_section(&self, cx: &mut Context<Self>) -> gpui::Div {
        let state = natural::state(&self.kokoro);
        let size = megabytes(self.download_size);
        let busy = self.job.is_some();
        let status = match &state {
            State::Installed => Tag::success().outline().child("Installed"),
            State::Outdated(_) => Tag::warning().outline().child("Update available"),
            State::NotInstalled => Tag::secondary().child("Not installed"),
        };
        let value = |v: String| Label::new(v).text_sm();
        let mut actions = h_flex().gap_2().flex_wrap();
        match &state {
            State::NotInstalled => {
                actions = actions.child(
                    Button::new("tts-download")
                        .icon(IconName::ArrowDown)
                        .label(format!("Download ({size} MB)"))
                        .primary()
                        .disabled(busy || self.download_size == 0)
                        .on_click(cx.listener(|this, _, _, cx| this.run(JobKind::Install, cx))),
                )
            }
            State::Outdated(_) => {
                actions = actions.child(
                    Button::new("tts-update")
                        .icon(IconName::ArrowDown)
                        .label(format!("Update ({size} MB)"))
                        .primary()
                        .disabled(busy)
                        .on_click(cx.listener(|this, _, _, cx| this.run(JobKind::Install, cx))),
                )
            }
            State::Installed => {}
        }
        if state != State::NotInstalled {
            actions = actions
                .child(
                    Button::new("tts-verify")
                        .label("Check files")
                        .outline()
                        .disabled(busy)
                        .on_click(cx.listener(|this, _, _, cx| this.run(JobKind::Verify, cx))),
                )
                .child(
                    Button::new("tts-remove")
                        .label("Remove")
                        .outline()
                        .disabled(busy)
                        .on_click(cx.listener(|this, _, _, cx| this.remove(cx))),
                );
        }
        let progress = self.job.as_ref().map(|job| {
            let (text, fraction) = match (job.kind, job.progress) {
                (JobKind::Verify, _) => ("Checking files…".to_owned(), None),
                (JobKind::Install, None) => ("Connecting…".to_owned(), None),
                (JobKind::Install, Some(p)) => (
                    format!(
                        "Downloading… {} of {} MB",
                        megabytes(p.done),
                        megabytes(p.total)
                    ),
                    Some(p.done as f32 / p.total.max(1) as f32),
                ),
            };
            let cancelling = job.cancel.load(Ordering::Relaxed);
            v_flex()
                .gap_2()
                .when_some(fraction, |d, f| {
                    d.child(
                        ProgressBar::new("tts-progress")
                            .value(f * 100.)
                            .accessibility_label("Download progress"),
                    )
                })
                .child(
                    h_flex()
                        .gap_2()
                        .child(Spinner::new().small())
                        .child(Label::new(text).text_sm())
                        .when(job.kind == JobKind::Install, |d| {
                            d.child(
                                Button::new("tts-cancel")
                                    .label("Cancel")
                                    .small()
                                    .ghost()
                                    .ml_auto()
                                    .disabled(cancelling)
                                    .on_click(cx.listener(|this, _, _, cx| this.cancel(cx))),
                            )
                        }),
                )
        });
        let credits = Card::new()
            .header(
                "Credits",
                Some("Downloaded from Hugging Face, GitHub and the Python Package Index.".into()),
            )
            .children(CREDITS.iter().enumerate().map(|(i, c)| {
                let url = c.url;
                Row::new(c.name)
                    .description(format!("{} · {}", c.by, c.license))
                    .control(
                        Button::new(("tts-license", i))
                            .label("License")
                            .small()
                            .ghost()
                            .icon(IconName::ExternalLink)
                            .accessibility_label(format!("{} license", c.name))
                            .on_click(move |_, _, cx| cx.open_url(url)),
                    )
            }));
        ui::section(
            "Natural voices",
            format!(
                "Kokoro's neural English voices, run on this computer's processor: what apps \
                 read aloud never leaves it. A one-time download of {size} MB."
            ),
            cx,
        )
        .when_some(
            match &state {
                State::Outdated(v) => Some(v.clone()),
                _ => None,
            },
            |d, v| {
                d.child(Alert::info(
                    "tts-update-notice",
                    format!(
                        "A newer version of the Natural voices is available ({} replaces {v}).",
                        kokoro::component::VERSION
                    ),
                ))
            },
        )
        .child(Card::new().child(Row::new("Status").control(status)).child(
            Row::new("Version").control(value(self.kokoro.current().unwrap_or_else(|| "–".into()))),
        ))
        .child(actions)
        .children(progress)
        .when_some(self.message.clone(), |d, m| d.child(ui::muted(m, cx)))
        .child(credits)
    }
}

impl Render for SpeechPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let default = self.default_engine(cx);
        let engines = self.engine_section(default.as_deref(), cx);
        let voice = self.voice_section(default.as_deref(), cx);
        let natural = self.natural_section(cx);
        Page::new("speech-page", "Speech")
            .description("Text-to-speech for apps that read aloud.")
            .when(self.listing_busy && self.listing.is_none(), |p| {
                p.action(Spinner::new().small())
            })
            .child(engines)
            .child(voice)
            .child(natural)
    }
}
