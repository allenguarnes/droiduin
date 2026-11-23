//! A fake xdg-desktop-portal FileChooser for tests: `fake_file_chooser <bus address>
//! <answers file>` owns `org.freedesktop.portal.Desktop` on that bus (a private one, never
//! the session bus) and answers each `OpenFile`/`SaveFile` with the first line of the
//! answers file, which it then removes:
//! - `cancel`: the user cancelled;
//! - paths separated by tabs: the user picked them; for `SaveFile`, a directory gets the
//!   suggested name (`current_name`) appended.
//!
//! No line left answers `cancel`. It prints `ready`, then one line per call:
//! `OpenFile title=<t> multiple=<b> directory=<b> filters=<mime,...> folder=<current_folder>`
//! or `SaveFile title=<t> name=<current_name> filters=<mime,...> folder=<current_folder>`.
//!
//! Spec: <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.FileChooser.html>.

use std::{
    env, fs,
    io::{self, Write},
    path::Path,
};

use dbus_lite::{Arg, Connection, MethodCall, Value};

const NAME: &str = "org.freedesktop.portal.Desktop";
const PATH: &str = "/org/freedesktop/portal/desktop";
const FILE_CHOOSER: &str = "org.freedesktop.portal.FileChooser";
const REQUEST: &str = "org.freedesktop.portal.Request";

fn main() -> io::Result<()> {
    let mut args = env::args().skip(1);
    let usage = "usage: fake_file_chooser <bus address> <answers file>";
    let address = args.next().expect(usage);
    let answers = args.next().expect(usage);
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
        let method = call.member.as_str();
        if call.interface.as_deref() != Some(FILE_CHOOSER)
            || !matches!(method, "OpenFile" | "SaveFile")
        {
            conn.reply_error(
                &call,
                "org.freedesktop.DBus.Error.UnknownMethod",
                &call.member,
            )?;
            continue;
        }
        let title = match call.body.get(1) {
            Some(Value::Str(t)) => t.clone(),
            _ => String::new(),
        };
        let option = |name: &str| option(&call, name);
        let flag = |name: &str| matches!(option(name), Some(Value::Bool(true)));
        let text = |name: &str| match option(name) {
            Some(Value::Str(s)) => s.clone(),
            _ => String::new(),
        };
        let filters = filters(option("filters"));
        let name = text("current_name");
        let folder = folder(option("current_folder"));
        match method {
            "OpenFile" => println!(
                "OpenFile title={title} multiple={} directory={} filters={filters} \
                 folder={folder}",
                flag("multiple"),
                flag("directory")
            ),
            _ => println!("SaveFile title={title} name={name} filters={filters} folder={folder}"),
        }
        io::stdout().flush()?;
        let sender = call
            .sender
            .as_deref()
            .unwrap_or_default()
            .trim_start_matches(':')
            .replace('.', "_");
        let handle = format!("{PATH}/request/{sender}/{}", text("handle_token"));
        conn.reply(&call, &[Arg::ObjectPath(&handle)])?;
        let answer = next_answer(Path::new(&answers))?;
        let uris: Vec<String> = match answer.as_str() {
            "cancel" | "" => Vec::new(),
            line => line
                .split('\t')
                .map(|p| {
                    let p = Path::new(p);
                    match method == "SaveFile" && p.is_dir() {
                        true => p.join(&name),
                        false => p.to_owned(),
                    }
                })
                .map(|p| format!("file://{}", encode(&p.display().to_string())))
                .collect(),
        };
        let uri_refs: Vec<&str> = uris.iter().map(String::as_str).collect();
        let (code, results) = match uris.is_empty() {
            true => (1, vec![]),
            false => (0, vec![("uris", Arg::StrArray(&uri_refs))]),
        };
        conn.emit(
            call.sender.as_deref(),
            &handle,
            REQUEST,
            "Response",
            &[Arg::U32(code), Arg::Dict(results)],
        )?;
    }
}

/// The value of an `a{sv}` option of the call's third argument.
fn option<'a>(call: &'a MethodCall, name: &str) -> Option<&'a Value> {
    let Some(Value::Array(entries)) = call.body.get(2) else {
        return None;
    };
    entries.iter().find_map(|e| match e {
        Value::Struct(kv) if kv.first() == Some(&Value::Str(name.into())) => {
            kv.get(1).map(Value::inner)
        }
        _ => None,
    })
}

/// The `current_folder` byte array without its NUL; `<no NUL>` when it lacks one.
fn folder(value: Option<&Value>) -> String {
    let Some(Value::Array(bytes)) = value else {
        return String::new();
    };
    let bytes: Vec<u8> = bytes
        .iter()
        .filter_map(|b| match b {
            Value::Uint(b) => Some(*b as u8),
            _ => None,
        })
        .collect();
    match bytes.split_last() {
        Some((0, path)) => String::from_utf8_lossy(path).into_owned(),
        _ => "<no NUL>".into(),
    }
}

/// The MIME types of `a(sa(us))` filters, comma-separated, each once.
fn filters(value: Option<&Value>) -> String {
    let mut mimes: Vec<String> = Vec::new();
    if let Some(Value::Array(filters)) = value {
        for f in filters {
            let Value::Struct(f) = f else { continue };
            let Some(Value::Array(patterns)) = f.get(1) else {
                continue;
            };
            for p in patterns {
                if let Value::Struct(p) = p
                    && let [Value::Uint(1), Value::Str(mime)] = &p[..]
                    && !mimes.contains(mime)
                {
                    mimes.push(mime.clone());
                }
            }
        }
    }
    mimes.join(",")
}

/// Takes the first line off the answers file.
fn next_answer(path: &Path) -> io::Result<String> {
    let text = fs::read_to_string(path).unwrap_or_default();
    let mut lines = text.lines();
    let first = lines.next().unwrap_or("cancel").to_owned();
    let rest: Vec<&str> = lines.collect();
    fs::write(
        path,
        rest.iter().map(|l| format!("{l}\n")).collect::<String>(),
    )?;
    Ok(first)
}

/// Percent-encodes what a file URI path can't hold as is.
fn encode(path: &str) -> String {
    let mut out = String::new();
    for b in path.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'/' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char)
            }
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}
