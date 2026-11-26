//! The Google device check switch on the Google Play services page, off until the user
//! turns it on: microG's DroidGuard and SafetyNet (Google's device-checking code, which
//! microG downloads and runs) together with its device registration (check-in, which gives
//! this computer an Android ID at Google). Apps such as YouTube need the result to keep
//! playing. The state is read and changed through `droiduin microg device-check`, which has
//! microG change its own settings. Log lines start with `hub: device check`.

use gpui::{Context, SharedString};
use gpui_component::{Disableable as _, switch::Switch};

use super::PlayServicesPage;
use crate::ui::Row;

const LABEL: &str = "Google device check";

const EXPLANATION: &str = "Lets apps prove to Google that they run on a real device, which \
    YouTube needs to keep playing. microG downloads and runs Google's checking code \
    (DroidGuard), and registers this computer with Google as a device. Off unless you turn \
    it on.";

#[derive(Default)]
pub struct DeviceCheck {
    /// Whether it is on; `None` until read.
    on: Option<bool>,
    busy: bool,
    message: Option<SharedString>,
}

impl DeviceCheck {
    /// Forgets the state: the page reads it again when it next draws.
    pub fn reset(&mut self) {
        self.on = None;
    }

    /// The switch's row, reading the state first if needed.
    pub fn row(page: &mut PlayServicesPage, cx: &mut Context<PlayServicesPage>) -> Row {
        let d = &page.device_check;
        if d.on.is_none() && !d.busy {
            Self::work(page, None, cx);
        }
        let d = &page.device_check;
        let description = match &d.message {
            Some(m) => format!("{EXPLANATION}\n{m}"),
            None => EXPLANATION.to_owned(),
        };
        Row::new(LABEL).description(description).control(
            Switch::new("device-check")
                .accessibility_label(LABEL)
                .checked(d.on == Some(true))
                .disabled(d.busy || d.on.is_none())
                .on_click(cx.listener(|p, on: &bool, _, cx| Self::work(p, Some(*on), cx))),
        )
    }

    /// On a thread: sets the device check to `set` (if any), then reads it.
    fn work(page: &mut PlayServicesPage, set: Option<bool>, cx: &mut Context<PlayServicesPage>) {
        let d = &mut page.device_check;
        if d.busy {
            return;
        }
        d.busy = true;
        d.message = match set {
            Some(true) => Some("Turning on…".into()),
            Some(false) => Some("Turning off…".into()),
            None => None,
        };
        cx.notify();
        let (tx, rx) = async_channel::bounded(1);
        std::thread::spawn(move || {
            let changed = set.map(|on| {
                eprintln!("hub: device check: turning {}", word(on));
                cli(Some(on))
            });
            _ = tx.send_blocking((changed, cli(None)));
        });
        cx.spawn(async move |this, cx| {
            let Ok((changed, now)) = rx.recv().await else {
                return;
            };
            _ = this.update(cx, |p, cx| {
                let d = &mut p.device_check;
                d.busy = false;
                let failure = changed.and_then(Result::err).or(now.clone().err());
                if let Some(e) = &failure {
                    eprintln!("hub: device check: failed: {e}");
                }
                d.message = failure.map(|e| format!("Failed: {e}").into());
                if let Ok(on) = now {
                    eprintln!("hub: device check: {}", word(on));
                }
                d.on = Some(now.unwrap_or(false));
                cx.notify();
            });
        })
        .detach();
    }
}

fn word(on: bool) -> &'static str {
    if on { "on" } else { "off" }
}

/// `droiduin microg device-check [on | off]`: what it is (now).
fn cli(set: Option<bool>) -> Result<bool, String> {
    let out = std::process::Command::new(crate::paths::droiduin())
        .args(["microg", "device-check"])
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
