//! A fake `org.freedesktop.Notifications` server for tests: owns the name on the session bus
//! (point `DBUS_SESSION_BUS_ADDRESS` at a private bus, never the desktop's), prints one line
//! per call it receives on stdout, and emits signals on request.
//!
//! Output lines: `ready`, then `Notify id=… app=… replaces=… icon=… summary=… body=…
//! actions=k|label|… hints=name:value,… timeout=…` (hints sorted; `image-data` as
//! `WxH`), `Notify refused summary=…`, `CloseNotification id=…`, `GetCapabilities`.
//! Newlines in strings print as `\n`.
//!
//! Test control on interface `org.droiduin.FakeNotifications` (e.g. with `dbus-send`):
//! `Invoke(u id, s action[, s token])` emits `ActionInvoked` (after `ActivationToken` with
//! the token, if given), `Close(u id, u reason)` emits `NotificationClosed`,
//! `Refuse(s summary, u count)` answers the next `count` `Notify` calls with that summary with
//! an error, as a server limiting a client that posts too fast does.
//!
//! Spec: <https://specifications.freedesktop.org/notification-spec/latest/>.

use std::io::{self, Write};

use dbus_lite::{Arg, Connection, MethodCall, Value};

const NAME: &str = "org.freedesktop.Notifications";
const PATH: &str = "/org/freedesktop/Notifications";
const CONTROL: &str = "org.droiduin.FakeNotifications";

fn main() -> io::Result<()> {
    let mut conn = Connection::session()?;
    conn.request_name(NAME)?;
    println!("ready");
    let mut next_id = 1u32;
    let mut refuse: Option<(String, u32)> = None;
    loop {
        let call = match conn.next_call() {
            Ok(call) => call,
            Err(e)
                if matches!(
                    e.kind(),
                    io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut
                ) =>
            {
                continue;
            }
            Err(e) => return Err(e),
        };
        match (call.interface.as_deref(), call.member.as_str()) {
            (Some(NAME), "GetCapabilities") => {
                println!("GetCapabilities");
                conn.reply(
                    &call,
                    &[Arg::StrArray(&[
                        "actions",
                        "body",
                        "body-markup",
                        "persistence",
                    ])],
                )?;
            }
            (Some(NAME), "GetServerInformation") => conn.reply(
                &call,
                &[
                    Arg::Str("fake"),
                    Arg::Str("droiduin"),
                    Arg::Str("1"),
                    Arg::Str("1.2"),
                ],
            )?,
            (Some(NAME), "Notify")
                if refuse.as_ref().is_some_and(|(summary, count)| {
                    *count > 0 && matches!(call.body.get(3), Some(Value::Str(s)) if s == summary)
                }) =>
            {
                let (summary, count) = refuse.as_mut().unwrap();
                *count -= 1;
                println!("Notify refused summary={summary}");
                conn.reply_error(
                    &call,
                    "org.freedesktop.Notifications.Error.ExcessNotificationGeneration",
                    "test server: too many notifications",
                )?;
            }
            (Some(NAME), "Notify") => {
                let replaces = uint(&call, 1);
                let id = if replaces != 0 {
                    replaces
                } else {
                    next_id += 1;
                    next_id - 1
                };
                println!("{}", describe_notify(&call, id));
                conn.reply(&call, &[Arg::U32(id)])?;
            }
            (Some(NAME), "CloseNotification") => {
                let id = uint(&call, 0);
                println!("CloseNotification id={id}");
                conn.reply(&call, &[])?;
                conn.emit(
                    None,
                    PATH,
                    NAME,
                    "NotificationClosed",
                    &[Arg::U32(id), Arg::U32(3)],
                )?;
            }
            (Some(CONTROL), "Invoke") => {
                conn.reply(&call, &[])?;
                let action = match call.body.get(1) {
                    Some(Value::Str(s)) => s.as_str(),
                    _ => "default",
                };
                if let Some(Value::Str(token)) = call.body.get(2) {
                    conn.emit(
                        None,
                        PATH,
                        NAME,
                        "ActivationToken",
                        &[Arg::U32(uint(&call, 0)), Arg::Str(token)],
                    )?;
                }
                conn.emit(
                    None,
                    PATH,
                    NAME,
                    "ActionInvoked",
                    &[Arg::U32(uint(&call, 0)), Arg::Str(action)],
                )?;
            }
            (Some(CONTROL), "Refuse") => {
                conn.reply(&call, &[])?;
                if let Some(Value::Str(summary)) = call.body.first() {
                    refuse = Some((summary.clone(), uint(&call, 1)));
                }
            }
            (Some(CONTROL), "Close") => {
                conn.reply(&call, &[])?;
                conn.emit(
                    None,
                    PATH,
                    NAME,
                    "NotificationClosed",
                    &[Arg::U32(uint(&call, 0)), Arg::U32(uint(&call, 1))],
                )?;
            }
            _ => conn.reply(&call, &[])?,
        }
        io::stdout().flush()?;
    }
}

fn uint(call: &MethodCall, i: usize) -> u32 {
    match call.body.get(i) {
        Some(Value::Uint(v)) => *v as u32,
        _ => 0,
    }
}

/// `Notify(s app, u replaces, s icon, s summary, s body, as actions, a{sv} hints, i timeout)`.
fn describe_notify(call: &MethodCall, id: u32) -> String {
    let b = &call.body;
    let s = |i: usize| match b.get(i) {
        Some(Value::Str(s)) => s.replace('\n', "\\n"),
        _ => String::new(),
    };
    let actions = match b.get(5) {
        Some(Value::Array(items)) => items
            .iter()
            .map(|v| match v {
                Value::Str(s) => s.as_str(),
                _ => "?",
            })
            .collect::<Vec<_>>()
            .join("|"),
        _ => String::new(),
    };
    let mut hints = Vec::new();
    if let Some(Value::Array(entries)) = b.get(6) {
        for entry in entries {
            let Value::Struct(kv) = entry else { continue };
            let (Some(Value::Str(k)), Some(v)) = (kv.first(), kv.get(1)) else {
                continue;
            };
            let value = match v.inner() {
                Value::Str(s) => s.clone(),
                Value::Bool(b) => b.to_string(),
                Value::Int(i) => i.to_string(),
                Value::Uint(u) => u.to_string(),
                Value::Struct(f) => match (f.first(), f.get(1)) {
                    (Some(Value::Int(w)), Some(Value::Int(h))) => format!("{w}x{h}"),
                    _ => "?".into(),
                },
                _ => "?".into(),
            };
            hints.push(format!("{k}:{value}"));
        }
    }
    hints.sort();
    let timeout = match b.get(7) {
        Some(Value::Int(t)) => *t,
        _ => 0,
    };
    format!(
        "Notify id={id} app={} replaces={} icon={} summary={} body={} actions={actions} hints={} timeout={timeout}",
        s(0),
        uint(call, 1),
        s(2),
        s(3),
        s(4),
        hints.join(",")
    )
}
