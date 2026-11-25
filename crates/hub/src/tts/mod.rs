//! The Speech page: text-to-speech for apps (`android.speech.tts`, served by the prefix's
//! `droiduin-speech` helper). Sections:
//! - Engine: the engines apps can use (System voices through speech-dispatcher, with a hint
//!   when it isn't running; Natural voices once downloaded; any other the helper offers) and
//!   the default one, `droiduin.tts_engine`. When Natural voices finish installing and no
//!   default was chosen, they become the default.
//! - Voice: what apps get when they set nothing themselves: the default engine's voice
//!   (`droiduin.tts_voice_<engine>`), rate and pitch (`droiduin.tts_rate`, `tts_pitch`; the
//!   helper fills them in, as Android's `Settings.Secure.TTS_DEFAULT_*`), and a preview.
//! - Natural voices: the Kokoro component (`natural`): download with progress and cancel,
//!   update when this hub installs a newer version, check its files, remove; and the credits
//!   of what it downloads.
//!
//! The helper is asked for its engines when the page is first shown and after the component
//! changes, never at the hub's start. Network, disk and helper work runs on threads, with
//! results coming back over channels. Log lines start with `hub: speech`.

mod helper;
mod natural;
mod playback;
mod voices;

use std::{
    path::PathBuf,
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
    },
};

use gpui::{
    AppContext as _, Context, Entity, IntoElement, ParentElement as _, Render, SharedString,
    Styled as _, Subscription, Window, div, prelude::FluentBuilder as _, px,
};
use gpui_component::{
    Disableable as _, IconName, Sizable as _,
    alert::Alert,
    button::{Button, ButtonVariants as _},
    h_flex,
    label::Label,
    progress::Progress as ProgressBar,
    slider::{Slider, SliderEvent, SliderState},
    spinner::Spinner,
    tag::Tag,
    v_flex,
};
use prefix::{Prefix, components::Component};
use speech::engine::kokoro::{self, component::Progress};

use self::{
    helper::{Listing, Spoken, Stopper, Utterance},
    natural::{CREDITS, State},
};
use crate::{
    prefs::Prefs,
    ui::{self, Card, Page, Row},
};

/// speech-dispatcher's engine id.
const SYSTEM: &str = "speechd";

/// The rate and pitch sliders' ranges: (min, max, step).
const RATE_RANGE: (f32, f32, f32) = (0.25, 4.0, 0.05);
const PITCH_RANGE: (f32, f32, f32) = (0.5, 2.0, 0.05);

pub struct SpeechPage {
    root: PathBuf,
    prefs: Entity<Prefs>,
    kokoro: Component,
    /// Bytes a download fetches.
    download_size: u64,
    /// The helper's engines; `None` until first asked.
    listing: Option<Result<Listing, String>>,
    listing_busy: bool,
    /// The Natural voices job running.
    job: Option<Job>,
    /// The last job's result.
    message: Option<SharedString>,
    /// The preview speaking.
    preview: Option<Arc<Stopper>>,
    /// The last preview's error.
    preview_message: Option<SharedString>,
    rate: Entity<SliderState>,
    pitch: Entity<SliderState>,
    _subscriptions: Vec<Subscription>,
}

#[derive(Clone, Copy, PartialEq)]
enum JobKind {
    Install,
    Verify,
}

struct Job {
    kind: JobKind,
    progress: Option<Progress>,
    cancel: Arc<AtomicBool>,
}

enum Report {
    Progress(Progress),
    Done(Result<String, String>),
}

/// An engine as the page shows it.
struct Shown {
    id: String,
    label: String,
    description: String,
    available: bool,
}

/// `v` to two decimals, `None` for normal (1.0), as the store keeps it.
fn factor(v: f32) -> Option<f32> {
    let v = (v * 100.).round() / 100.;
    (v != 1.0).then_some(v)
}

/// Runs `f` on a thread of its own (it blocks: network, disk, the helper); its result
/// arrives on the returned channel.
fn on_thread<T: Send + 'static>(
    f: impl FnOnce() -> T + Send + 'static,
) -> async_channel::Receiver<T> {
    let (tx, rx) = async_channel::bounded(1);
    std::thread::spawn(move || _ = tx.send_blocking(f()));
    rx
}

fn megabytes(bytes: u64) -> u64 {
    (bytes + (1 << 19)) >> 20
}

impl SpeechPage {
    pub fn new(prefix: &Prefix, prefs: Entity<Prefs>, cx: &mut Context<Self>) -> SpeechPage {
        let store = prefs.read(cx).store();
        let (rate, pitch) = (store.tts_rate(), store.tts_pitch());
        let slider = |range: (f32, f32, f32), value: Option<f32>, cx: &mut Context<Self>| {
            cx.new(|_| {
                SliderState::new()
                    .min(range.0)
                    .max(range.1)
                    .step(range.2)
                    .default_value(value.unwrap_or(1.0))
            })
        };
        let rate = slider(RATE_RANGE, rate, cx);
        let pitch = slider(PITCH_RANGE, pitch, cx);
        let subscriptions = vec![
            cx.observe(&prefs, |_, _, cx| cx.notify()),
            cx.subscribe(&rate, |this, _, e: &SliderEvent, cx| {
                if let SliderEvent::Release(v) = e {
                    let v = factor(v.start());
                    eprintln!("hub: speech: rate = {}", v.unwrap_or(1.0));
                    this.edit(cx, |s| s.set_tts_rate(v));
                }
            }),
            cx.subscribe(&pitch, |this, _, e: &SliderEvent, cx| {
                if let SliderEvent::Release(v) = e {
                    let v = factor(v.start());
                    eprintln!("hub: speech: pitch = {}", v.unwrap_or(1.0));
                    this.edit(cx, |s| s.set_tts_pitch(v));
                }
            }),
        ];
        SpeechPage {
            root: prefix.root.clone(),
            prefs,
            kokoro: kokoro::component(&prefix.root),
            download_size: kokoro::component::download_size(),
            listing: None,
            listing_busy: false,
            job: None,
            message: None,
            preview: None,
            preview_message: None,
            rate,
            pitch,
            _subscriptions: subscriptions,
        }
    }

    fn edit(&self, cx: &mut Context<Self>, f: impl FnOnce(&mut settings::Store)) {
        self.prefs.update(cx, |p, cx| p.edit(cx, f));
    }

    /// The page is being shown: asks the helper for its engines the first time.
    pub fn shown(&mut self, cx: &mut Context<Self>) {
        if self.listing.is_none() {
            self.refresh(cx);
        }
    }

    /// Asks the helper for its engines and voices again.
    fn refresh(&mut self, cx: &mut Context<Self>) {
        if self.listing_busy {
            return;
        }
        self.listing_busy = true;
        cx.notify();
        let root = self.root.clone();
        let listed = on_thread(move || helper::list(&root));
        cx.spawn(async move |this, cx| {
            let Ok(listing) = listed.recv().await else {
                return;
            };
            _ = this.update(cx, |p, cx| {
                match &listing {
                    Ok(l) => {
                        let ids: Vec<&str> = l.engines.iter().map(|e| e.info.id.as_str()).collect();
                        eprintln!(
                            "hub: speech: engines [{}] default {}",
                            ids.join(" "),
                            l.default
                        );
                    }
                    Err(e) => eprintln!("hub: speech: listing engines failed: {e}"),
                }
                p.listing = Some(listing);
                p.listing_busy = false;
                cx.notify();
            });
        })
        .detach();
    }

    fn listing(&self) -> Option<&Listing> {
        self.listing.as_ref().and_then(|l| l.as_ref().ok())
    }

    /// The engines to show: System and Natural voices always, then any other the helper has.
    fn engines(&self) -> Vec<Shown> {
        let listing = self.listing();
        let has = |id: &str| listing.is_some_and(|l| l.engine(id).is_some());
        // Before the first listing, assume what is likely, so the page doesn't flicker.
        let known = listing.is_some() || self.listing.is_none();
        let system = Shown {
            id: SYSTEM.into(),
            label: "Droiduin System voices".into(),
            description: match (has(SYSTEM), known) {
                (false, true) if listing.is_some() => {
                    "Needs speech-dispatcher, which isn't running. Install it from your \
                     distribution (package speech-dispatcher) and its voices appear here."
                        .into()
                }
                _ => "Your desktop's voices, through speech-dispatcher.".into(),
            },
            available: has(SYSTEM),
        };
        let installed = self.kokoro.current().is_some();
        let natural = Shown {
            id: kokoro::ID.into(),
            label: "Droiduin Natural voices".into(),
            description: match installed {
                true => "Lifelike English voices that run on this computer.".into(),
                false => "Lifelike English voices that run on this computer. Download them \
                          below."
                    .into(),
            },
            available: has(kokoro::ID),
        };
        let mut out = vec![system, natural];
        for e in listing.map_or(&[][..], |l| &l.engines[..]) {
            if e.info.id != SYSTEM && e.info.id != kokoro::ID {
                out.push(Shown {
                    id: e.info.id.clone(),
                    label: e.info.label.clone(),
                    description: String::new(),
                    available: true,
                });
            }
        }
        out
    }

    /// The engine apps get by default: the user's choice when the helper has it, else the
    /// helper's (its first).
    fn default_engine(&self, cx: &Context<Self>) -> Option<String> {
        let chosen = self.prefs.read(cx).store().tts_engine().map(str::to_owned);
        let listing = self.listing()?;
        chosen
            .filter(|id| listing.engine(id).is_some())
            .or_else(|| (!listing.default.is_empty()).then(|| listing.default.clone()))
    }

    fn make_default(&mut self, id: String, cx: &mut Context<Self>) {
        eprintln!("hub: speech: default engine = {id}");
        self.edit(cx, |s| s.set_tts_engine(Some(&id)));
    }

    fn run(&mut self, kind: JobKind, cx: &mut Context<Self>) {
        if self.job.is_some() {
            return;
        }
        let cancel = Arc::new(AtomicBool::new(false));
        self.job = Some(Job {
            kind,
            progress: None,
            cancel: cancel.clone(),
        });
        self.message = None;
        cx.notify();
        let (tx, rx) = async_channel::unbounded::<Report>();
        let component = self.kokoro.clone();
        std::thread::spawn(move || {
            let result = match kind {
                JobKind::Install => {
                    eprintln!(
                        "hub: speech: downloading Natural voices {}",
                        kokoro::component::VERSION
                    );
                    natural::install(&component, cancel, &mut |p| {
                        _ = tx.send_blocking(Report::Progress(p));
                    })
                    .map(|()| "Natural voices installed".to_owned())
                }
                JobKind::Verify => match component.current_dir() {
                    Some(dir) => natural::verify(dir)
                        .map(|()| "All files are intact".to_owned())
                        .map_err(|e| format!("{e}. Remove the voices and download them again.")),
                    None => Err("not installed".into()),
                },
            };
            _ = tx.send_blocking(Report::Done(result));
        });
        cx.spawn(async move |this, cx| {
            while let Ok(report) = rx.recv().await {
                let alive = this.update(cx, |p, cx| {
                    match report {
                        Report::Progress(progress) => {
                            if let Some(job) = &mut p.job {
                                job.progress = Some(progress);
                            }
                        }
                        Report::Done(result) => p.finished(kind, result, cx),
                    }
                    cx.notify();
                });
                if alive.is_err() {
                    break;
                }
            }
        })
        .detach();
    }

    fn finished(&mut self, kind: JobKind, result: Result<String, String>, cx: &mut Context<Self>) {
        self.job = None;
        let line = match &result {
            Ok(m) => m.clone(),
            Err(e) if e == natural::CANCELLED => "Download cancelled".to_owned(),
            Err(e) => format!("Failed: {e}"),
        };
        eprintln!("hub: speech: {line}");
        self.message = Some(line.into());
        if kind == JobKind::Install && result.is_ok() {
            if self.prefs.read(cx).store().tts_engine().is_none() {
                eprintln!("hub: speech: Natural voices are now the default");
                self.edit(cx, |s| s.set_tts_engine(Some(kokoro::ID)));
            }
            self.refresh(cx);
        }
    }

    fn cancel(&mut self, cx: &mut Context<Self>) {
        if let Some(job) = &self.job {
            eprintln!("hub: speech: cancelling");
            job.cancel.store(true, Ordering::Relaxed);
            cx.notify();
        }
    }

    fn remove(&mut self, cx: &mut Context<Self>) {
        let line = match self.kokoro.remove_all() {
            Ok(()) => "Natural voices removed".to_owned(),
            Err(e) => format!("Failed: {e}"),
        };
        eprintln!("hub: speech: {line}");
        if self.prefs.read(cx).store().tts_engine() == Some(kokoro::ID) {
            // Back to the first engine the helper has, and Natural voices become the default
            // again when downloaded again.
            self.edit(cx, |s| s.set_tts_engine(None));
        }
        self.message = Some(line.into());
        self.refresh(cx);
    }

    fn listen(&mut self, cx: &mut Context<Self>) {
        let Some(engine) = self.default_engine(cx) else {
            return;
        };
        let store = self.prefs.read(cx).store();
        let voice = store.tts_voice(&engine).map(str::to_owned);
        let language = voice
            .as_deref()
            .and_then(|v| {
                self.listing()?
                    .engine(&engine)?
                    .voices
                    .iter()
                    .find(|x| x.name == v)
            })
            .map(|v| v.locale.clone())
            .unwrap_or_default();
        let u = Utterance {
            engine,
            voice: voice.unwrap_or_default(),
            language,
            rate: store.tts_rate().unwrap_or(1.0),
            pitch: store.tts_pitch().unwrap_or(1.0),
        };
        eprintln!("hub: speech: preview {u:?}");
        let stopper = Arc::new(Stopper::default());
        self.preview = Some(stopper.clone());
        self.preview_message = None;
        cx.notify();
        let root = self.root.clone();
        let spoken = on_thread(move || helper::speak(&root, &u, &stopper));
        cx.spawn(async move |this, cx| {
            let Ok(result) = spoken.recv().await else {
                return;
            };
            _ = this.update(cx, |p, cx| {
                match &result {
                    Ok(Spoken::Done(frames)) => {
                        eprintln!("hub: speech: preview done ({frames} frames)")
                    }
                    Ok(Spoken::Stopped) => eprintln!("hub: speech: preview stopped"),
                    Err(e) => {
                        eprintln!("hub: speech: preview failed: {e}");
                        p.preview_message = Some(format!("Couldn't speak: {e}").into());
                    }
                }
                p.preview = None;
                cx.notify();
            });
        })
        .detach();
    }

    fn stop(&mut self, cx: &mut Context<Self>) {
        if let Some(stopper) = &self.preview {
            stopper.stop();
            cx.notify();
        }
    }

    fn reset(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        eprintln!("hub: speech: rate and pitch reset");
        self.edit(cx, |s| {
            s.set_tts_rate(None);
            s.set_tts_pitch(None);
        });
        self.rate.update(cx, |s, cx| s.set_value(1.0, window, cx));
        self.pitch.update(cx, |s, cx| s.set_value(1.0, window, cx));
    }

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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stores_factors_rounded_and_normal_as_unset() {
        assert_eq!(factor(1.0), None);
        assert_eq!(factor(1.0000001), None);
        assert_eq!(factor(1.2500001), Some(1.25));
        assert_eq!(factor(0.5), Some(0.5));
        assert_eq!(megabytes(200 << 20), 200);
        assert_eq!(megabytes((1 << 20) - 1), 1);
    }
}
