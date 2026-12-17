//! The microG switches on the Google Play services page, each off until the user turns it on:
//! - the Google device check: microG's DroidGuard and SafetyNet (Google's device-checking
//!   code, which microG downloads and runs). Apps such as YouTube need the result to keep
//!   playing;
//! - push notifications: microG's Cloud Messaging, a lasting connection to Google that keeps
//!   microG running and starts closed apps for their messages.
//!
//! Both come with microG's device registration (check-in, which gives this computer an
//! Android ID at Google), so one works at a time. The state is read and changed through
//! `droiduin microg <setting>`, which has microG change its own settings. Log lines start
//! with `hub: device check` and `hub: push notifications`.

use gpui::{Context, SharedString};
use gpui_component::{Disableable as _, switch::Switch};

use super::PlayServicesPage;
use crate::ui::Row;

/// One switch: a setting of `droiduin microg`.
pub struct Setting {
    /// Its name there.
    name: &'static str,
    /// Its name in log lines.
    log: &'static str,
    label: &'static str,
    explanation: &'static str,
}

const COUNT: usize = 2;

static SETTINGS: [Setting; COUNT] = [
    Setting {
        name: "device-check",
        log: "device check",
        label: "Google device check",
        explanation: "Lets apps prove to Google that they run on a real device, which \
            YouTube needs to keep playing. microG downloads and runs Google's checking code \
            (DroidGuard), and registers this computer with Google as a device. Off unless you \
            turn it on.",
    },
    Setting {
        name: "push",
        log: "push notifications",
        label: "Push notifications",
        explanation: "Lets apps get messages from their servers through Google (Firebase Cloud \
            Messaging), even while they are closed. microG then keeps running in the \
            background from login on, always connected to Google, and registers this computer \
            with Google as a device. Apps sign up for messages when you next open them. Off \
            unless you turn it on.",
    },
];

#[derive(Default)]
pub struct Switches {
    /// Whether each is on; `None` until read.
    on: Option<[bool; COUNT]>,
    busy: bool,
    /// What to say under each.
    messages: [Option<SharedString>; COUNT],
}

impl Switches {
    /// Forgets the state: the page reads it again when it next draws.
    pub fn reset(&mut self) {
        self.on = None;
    }

    /// The switches' rows, reading the state first if needed.
    pub fn rows(page: &mut PlayServicesPage, cx: &mut Context<PlayServicesPage>) -> Vec<Row> {
        if page.switches.on.is_none() && !page.switches.busy {
            Self::work(page, None, cx);
        }
        let s = &page.switches;
        SETTINGS
            .iter()
            .enumerate()
            .map(|(i, setting)| {
                let description = match &s.messages[i] {
                    Some(m) => format!("{}\n{m}", setting.explanation),
                    None => setting.explanation.to_owned(),
                };
                Row::new(setting.label).description(description).control(
                    Switch::new(setting.name)
                        .accessibility_label(setting.label)
                        .checked(s.on.is_some_and(|on| on[i]))
                        .disabled(s.busy || s.on.is_none())
                        .on_click(cx.listener(move |p, on: &bool, _, cx| {
                            Self::work(p, Some((i, *on)), cx);
                        })),
                )
            })
            .collect()
    }

    /// On a thread: turns setting `set.0` on or off (if any), then reads them all.
    fn work(
        page: &mut PlayServicesPage,
        set: Option<(usize, bool)>,
        cx: &mut Context<PlayServicesPage>,
    ) {
        let s = &mut page.switches;
        if s.busy {
            return;
        }
        s.busy = true;
        s.messages = Default::default();
        if let Some((i, on)) = set {
            s.messages[i] = Some(
                if on {
                    "Turning on…"
                } else {
                    "Turning off…"
                }
                .into(),
            );
        }
        cx.notify();
        let (tx, rx) = async_channel::bounded(1);
        std::thread::spawn(move || {
            let changed = set.map(|(i, on)| {
                let s = &SETTINGS[i];
                eprintln!("hub: {}: turning {}", s.log, word(on));
                cli(s.name, Some(on))
            });
            let now = SETTINGS.each_ref().map(|s| cli(s.name, None));
            _ = tx.send_blocking((changed, now));
        });
        cx.spawn(async move |this, cx| {
            let Ok((changed, now)) = rx.recv().await else {
                return;
            };
            _ = this.update(cx, |p, cx| {
                let s = &mut p.switches;
                s.busy = false;
                s.messages = Default::default();
                let mut failures = now.each_ref().map(|n| n.as_ref().err().cloned());
                if let (Some((i, _)), Some(Err(e))) = (set, changed) {
                    failures[i] = Some(e);
                }
                for (i, failure) in failures.into_iter().enumerate() {
                    let log = SETTINGS[i].log;
                    if let Some(e) = failure {
                        eprintln!("hub: {log}: failed: {e}");
                        s.messages[i] = Some(format!("Failed: {e}").into());
                    }
                    if let Ok(on) = now[i] {
                        eprintln!("hub: {log}: {}", word(on));
                    }
                }
                s.on = Some(now.map(|n| n.unwrap_or(false)));
                cx.notify();
            });
        })
        .detach();
    }
}

fn word(on: bool) -> &'static str {
    if on { "on" } else { "off" }
}

/// `droiduin microg <name> [on | off]`: what it is (now).
fn cli(name: &str, set: Option<bool>) -> Result<bool, String> {
    let out = std::process::Command::new(crate::paths::droiduin())
        .args(["microg", name])
        .args(set.map(word))
        .stdin(std::process::Stdio::null())
        .output()
        .map_err(|e| format!("droiduin: {e}"))?;
    if !out.status.success() {
        let text = String::from_utf8_lossy(&out.stderr);
        let last = text.lines().rev().find(|l| !l.trim().is_empty());
        return Err(last
            .unwrap_or("droiduin microg failed")
            .trim_start_matches("droiduin: ")
            .to_owned());
    }
    parse(&String::from_utf8_lossy(&out.stdout)).ok_or_else(|| "unexpected answer".to_owned())
}

fn parse(stdout: &str) -> Option<bool> {
    match stdout.trim() {
        "on" => Some(true),
        "off" => Some(false),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_answer() {
        assert_eq!(parse("on\n"), Some(true));
        assert_eq!(parse("off\n"), Some(false));
        assert_eq!(parse(""), None);
    }
}
