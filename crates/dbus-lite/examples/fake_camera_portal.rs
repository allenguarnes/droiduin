//! A fake xdg-desktop-portal Camera for tests: `fake_camera_portal <bus address> <PipeWire
//! socket> [present|absent] [allow|deny]` owns `org.freedesktop.portal.Desktop` on that bus (a
//! private one, never the session bus), prints one line per call on stdout, answers
//! `AccessCamera` with the given answer, and hands out a new connection to the PipeWire socket
//! (a private daemon's) from `OpenPipeWireRemote`.
//!
//! Output lines: `ready`, then `IsCameraPresent`, `AccessCamera`, `OpenPipeWireRemote`.
//!
//! Spec: <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Camera.html>.

use std::{
    env,
    io::{self, Write},
    os::{fd::AsFd, unix::net::UnixStream},
};

use dbus_lite::{Arg, Connection, MethodCall, PROPERTIES, Value};

const NAME: &str = "org.freedesktop.portal.Desktop";
const PATH: &str = "/org/freedesktop/portal/desktop";
const CAMERA: &str = "org.freedesktop.portal.Camera";
const REQUEST: &str = "org.freedesktop.portal.Request";

fn main() -> io::Result<()> {
    let mut args = env::args().skip(1);
    let usage = "usage: fake_camera_portal <bus address> <PipeWire socket> [present] [allow]";
    let address = args.next().expect(usage);
    let socket = args.next().expect(usage);
    let present = args.next().is_none_or(|a| a == "present");
    let allow = args.next().is_none_or(|a| a == "allow");
    let mut conn = Connection::open(&address)?;
    conn.request_name(NAME)?;
    println!("ready");
    io::stdout().flush()?;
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
        let str_at = |c: &MethodCall, i: usize| match c.body.get(i) {
            Some(Value::Str(s)) => s.clone(),
            _ => String::new(),
        };
        match (call.interface.as_deref(), call.member.as_str()) {
            (Some(PROPERTIES), "Get") if str_at(&call, 0) == CAMERA => {
                let name = str_at(&call, 1);
                println!("{name}");
                let value = match name.as_str() {
                    "IsCameraPresent" => Arg::Bool(present),
                    _ => Arg::U32(1),
                };
                conn.reply(&call, &[Arg::Variant(Box::new(value))])?;
            }
            (Some(CAMERA), "AccessCamera") => {
                println!("AccessCamera");
                let token = option(&call, "handle_token").unwrap_or_else(|| "t".into());
                let sender = call.sender.clone().unwrap_or_default();
                let handle = format!(
                    "{PATH}/request/{}/{token}",
                    sender.trim_start_matches(':').replace('.', "_")
                );
                conn.reply(&call, &[Arg::ObjectPath(&handle)])?;
                conn.emit(
                    Some(&sender),
                    &handle,
                    REQUEST,
                    "Response",
                    &[Arg::U32(if allow { 0 } else { 1 }), Arg::Dict(Vec::new())],
                )?;
            }
            (Some(CAMERA), "OpenPipeWireRemote") => {
                println!("OpenPipeWireRemote");
                match UnixStream::connect(&socket) {
                    Ok(remote) => conn.reply_fds(&call, &[Arg::Fd(0)], &[remote.as_fd()])?,
                    Err(e) => conn.reply_error(
                        &call,
                        "org.freedesktop.portal.Error.Failed",
                        &e.to_string(),
                    )?,
                }
            }
            _ => conn.reply_error(
                &call,
                "org.freedesktop.DBus.Error.UnknownMethod",
                "not faked",
            )?,
        }
        io::stdout().flush()?;
    }
}

/// The string option `key` of the call's `a{sv}` argument.
fn option(call: &MethodCall, key: &str) -> Option<String> {
    let Some(Value::Array(entries)) = call.body.first() else {
        return None;
    };
    entries.iter().find_map(|e| match e {
        Value::Struct(kv) if kv.first() == Some(&Value::Str(key.into())) => {
            match kv.get(1).map(Value::inner) {
                Some(Value::Str(s)) => Some(s.clone()),
                _ => None,
            }
        }
        _ => None,
    })
}
