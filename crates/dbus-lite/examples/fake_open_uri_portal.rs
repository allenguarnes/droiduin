//! A fake xdg-desktop-portal OpenURI for tests: `fake_open_uri_portal <bus address> <browser>`
//! owns `org.freedesktop.portal.Desktop` on that bus (a private one, never the session bus),
//! prints `OpenURI <uri>` for each call on stdout, "opens" the URI by running `<browser> <uri>`
//! (a test's stand-in for the desktop's browser, never a real one) and answers the request as
//! done. Prints `ready` once it owns the name.
//!
//! Spec: <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.OpenURI.html>.

use std::{
    env,
    io::{self, Write},
    process::{Command, Stdio},
    thread,
};

use dbus_lite::{Arg, Connection, MethodCall, Value};

const NAME: &str = "org.freedesktop.portal.Desktop";
const PATH: &str = "/org/freedesktop/portal/desktop";
const OPEN_URI: &str = "org.freedesktop.portal.OpenURI";
const REQUEST: &str = "org.freedesktop.portal.Request";

fn main() -> io::Result<()> {
    let mut args = env::args().skip(1);
    let usage = "usage: fake_open_uri_portal <bus address> <browser>";
    let address = args.next().expect(usage);
    let browser = args.next().expect(usage);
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
        match (call.interface.as_deref(), call.member.as_str()) {
            (Some(OPEN_URI), "OpenURI") => {
                let uri = match call.body.get(1) {
                    Some(Value::Str(s)) => s.clone(),
                    _ => String::new(),
                };
                println!("OpenURI {uri}");
                let sender = call.sender.clone().unwrap_or_default();
                let token = option(&call, 2, "handle_token").unwrap_or_else(|| "t".into());
                let handle = format!(
                    "{PATH}/request/{}/{token}",
                    sender.trim_start_matches(':').replace('.', "_")
                );
                conn.reply(&call, &[Arg::ObjectPath(&handle)])?;
                let code = match Command::new(&browser)
                    .arg(&uri)
                    .stdin(Stdio::null())
                    .spawn()
                {
                    Ok(mut child) => {
                        thread::spawn(move || child.wait());
                        0
                    }
                    Err(e) => {
                        eprintln!("fake_open_uri_portal: {browser}: {e}");
                        2
                    }
                };
                conn.emit(
                    Some(&sender),
                    &handle,
                    REQUEST,
                    "Response",
                    &[Arg::U32(code), Arg::Dict(Vec::new())],
                )?;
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

/// The string option `key` of the call's `a{sv}` argument at `index`.
fn option(call: &MethodCall, index: usize, key: &str) -> Option<String> {
    let Some(Value::Array(entries)) = call.body.get(index) else {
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
