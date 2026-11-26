//! The Google accounts under microG's Components entry: what droiduin-system's account
//! manager holds for microG's account types (through `droiduin accounts`), each with Remove,
//! and Add account, which opens microG's own sign-in screen. Read when the entry first shows
//! microG installed, again after each change, and whenever the hub's window is activated
//! (coming back from the sign-in screen or an app that added or removed an account). Log lines start with `hub: accounts`.

use gpui::{Context, SharedString};
use gpui_component::{Disableable as _, Sizable as _, button::Button};

use super::{ComponentsPage, install};
use crate::ui::Row;

/// microG's account types (personal, work).
const TYPES: [&str; 2] = ["com.google", "com.google.work"];
const LOGIN_ACTIVITY: &str = "org.microg.gms.auth.login.LoginActivity";

#[derive(Default)]
pub struct Accounts {
    /// (type, name) of each account; `None` until read.
    list: Option<Vec<(String, String)>>,
    busy: bool,
    message: Option<SharedString>,
}

impl Accounts {
    /// Forgets the list (microG was installed or removed): the next card reads it again.
    pub fn reset(&mut self) {
        self.list = None;
    }

    /// The rows for the card, reading the list first if needed.
    pub fn rows(page: &mut ComponentsPage, cx: &mut Context<ComponentsPage>) -> Vec<Row> {
        let a = &page.microg.accounts;
        if a.list.is_none() && !a.busy {
            Self::work(page, None, cx);
        }
        let a = &page.microg.accounts;
        let busy = a.busy;
        let mut rows = Vec::new();
        for (kind, name) in a.list.iter().flatten() {
            let (k, n) = (kind.clone(), name.clone());
            rows.push(
                Row::new(name.clone())
                    .description(match kind.as_str() {
                        "com.google.work" => "Google work account",
                        _ => "Google account",
                    })
                    .control(
                        Button::new(SharedString::from(format!("account-remove-{name}")))
                            .label("Remove")
                            .small()
                            .outline()
                            .disabled(busy)
                            .on_click(cx.listener(move |p, _, _, cx| {
                                Self::work(p, Some((k.clone(), n.clone())), cx)
                            })),
                    ),
            );
        }
        let none = a.list.as_ref().is_some_and(Vec::is_empty);
        rows.push(
            Row::new(if none {
                "No Google account"
            } else {
                "Another account"
            })
            .description_opt(a.message.clone().or_else(|| {
                none.then_some(
                    "Sign in with Google here, or in an app that offers it. Your \
                         password goes to Google only; the account's keys are kept in your \
                         desktop's keyring."
                        .into(),
                )
            }))
            .control(
                Button::new("account-add")
                    .label("Add account")
                    .small()
                    .outline()
                    .disabled(busy)
                    .on_click(cx.listener(|_, _, _, _| {
                        eprintln!("hub: accounts: opening microG's sign-in");
                        let spawned = std::process::Command::new(crate::paths::droiduin())
                            .args(["run", "--log", "com.google.android.gms", "--component"])
                            .arg(LOGIN_ACTIVITY)
                            .stdin(std::process::Stdio::null())
                            .spawn();
                        if let Err(e) = spawned {
                            eprintln!("hub: accounts: droiduin run: {e}");
                        }
                    })),
            ),
        );
        rows
    }

    /// On a thread: removes `remove` (if any), then reads the list.
    fn work(
        page: &mut ComponentsPage,
        remove: Option<(String, String)>,
        cx: &mut Context<ComponentsPage>,
    ) {
        let a = &mut page.microg.accounts;
        if a.busy {
            return;
        }
        a.busy = true;
        let (tx, rx) = async_channel::bounded(1);
        std::thread::spawn(move || {
            let removed = remove.map(|(kind, name)| {
                eprintln!("hub: accounts: removing an account of type {kind}");
                install::droiduin(&["accounts", "remove", &kind, &name])
                    .map(|()| format!("Removed {name}"))
            });
            _ = tx.send_blocking((removed, list()));
        });
        cx.spawn(async move |this, cx| {
            let Ok((removed, list)) = rx.recv().await else {
                return;
            };
            _ = this.update(cx, |p, cx| {
                let a = &mut p.microg.accounts;
                a.busy = false;
                a.message = match (removed, &list) {
                    (Some(Err(e)), _) => Some(format!("Failed: {e}").into()),
                    (None, Err(e)) => Some(format!("Failed: {e}").into()),
                    (Some(Ok(m)), _) => Some(m.into()),
                    (None, Ok(_)) => None,
                };
                a.list = Some(list.unwrap_or_default());
                cx.notify();
            });
        })
        .detach();
    }
}

/// microG's accounts, from `droiduin accounts`.
fn list() -> Result<Vec<(String, String)>, String> {
    let out = std::process::Command::new(crate::paths::droiduin())
        .arg("accounts")
        .stdin(std::process::Stdio::null())
        .output()
        .map_err(|e| format!("droiduin: {e}"))?;
    if !out.status.success() {
        let text = String::from_utf8_lossy(&out.stderr);
        return Err(text
            .lines()
            .last()
            .unwrap_or("droiduin accounts failed")
            .to_owned());
    }
    Ok(parse(&String::from_utf8_lossy(&out.stdout)))
}

fn parse(text: &str) -> Vec<(String, String)> {
    text.lines()
        .filter_map(|l| l.split_once('\t'))
        .filter(|(kind, _)| TYPES.contains(kind))
        .map(|(kind, name)| (kind.to_owned(), name.to_owned()))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keeps_microg_accounts() {
        let text = "com.google\ta@example.com\ncom.example\tother\ncom.google.work\tb@corp\n";
        assert_eq!(
            parse(text),
            [
                ("com.google".to_owned(), "a@example.com".to_owned()),
                ("com.google.work".to_owned(), "b@corp".to_owned())
            ]
        );
    }
}
