//! A fake xdg-desktop-portal Print for tests: `fake_print_portal <bus address> <out dir>
//! <answer>...` owns `org.freedesktop.portal.Desktop` on that bus (a private one, never the
//! session bus) and prints one line per call on stdout. Each `PreparePrint` takes the next
//! answer: `ok` chooses fixed settings (A5 portrait, 2 copies, grayscale, short-edge duplex,
//! 600 dpi) with token 7, `cancel` is the user closing the dialog. `Print` writes what its fd
//! holds to `<out dir>/print-<n>.pdf` (n counts from 1).
//!
//! Output lines: `ready`, then `version`, `PreparePrint <title>`, `Print <title> token=<t>
//! file=<path>`.
//!
//! Spec: <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Print.html>.

use std::{
    env,
    fs::File,
    io::{self, Read, Write},
    path::PathBuf,
};

use dbus_lite::{Arg, Connection, MethodCall, PROPERTIES, Value};

const NAME: &str = "org.freedesktop.portal.Desktop";
const PATH: &str = "/org/freedesktop/portal/desktop";
const PRINT: &str = "org.freedesktop.portal.Print";
const REQUEST: &str = "org.freedesktop.portal.Request";

fn main() -> io::Result<()> {
    let mut args = env::args().skip(1);
    let usage = "usage: fake_print_portal <bus address> <out dir> <ok|cancel>...";
    let address = args.next().expect(usage);
    let out = PathBuf::from(args.next().expect(usage));
    let mut answers = args;
    let mut printed = 0;
    let mut conn = Connection::open(&address)?;
    conn.request_name(NAME)?;
    println!("ready");
    io::stdout().flush()?;
    loop {
        let mut call = match conn.next_call() {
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
            (Some(PROPERTIES), "Get") if str_at(&call, 0) == PRINT => {
                println!("{}", str_at(&call, 1));
                conn.reply(&call, &[Arg::Variant(Box::new(Arg::U32(4)))])?;
            }
            (Some(PRINT), "PreparePrint") => {
                println!("PreparePrint {}", str_at(&call, 1));
                let ok = answers.next().is_some_and(|a| a == "ok");
                let handle = request(&mut conn, &call, 4)?;
                let results = if ok {
                    vec![
                        (
                            "settings",
                            Arg::Dict(vec![
                                ("printer", Arg::Str("Test Printer")),
                                ("paper-format", Arg::Str("iso_a5")),
                                ("orientation", Arg::Str("portrait")),
                                ("n-copies", Arg::Str("2")),
                                ("use-color", Arg::Str("false")),
                                ("duplex", Arg::Str("vertical")),
                                ("resolution", Arg::Str("600")),
                            ]),
                        ),
                        (
                            "page-setup",
                            Arg::Dict(vec![
                                ("PPDName", Arg::Str("A5")),
                                ("Name", Arg::Str("iso_a5")),
                                ("DisplayName", Arg::Str("A5")),
                                ("Width", Arg::F64(148.0)),
                                ("Height", Arg::F64(210.0)),
                                ("MarginTop", Arg::F64(5.0)),
                                ("MarginBottom", Arg::F64(5.0)),
                                ("MarginLeft", Arg::F64(4.0)),
                                ("MarginRight", Arg::F64(4.0)),
                                ("Orientation", Arg::Str("portrait")),
                            ]),
                        ),
                        ("token", Arg::U32(7)),
                    ]
                } else {
                    Vec::new()
                };
                let code = if ok { 0 } else { 1 };
                respond(&mut conn, &call, &handle, code, results)?;
            }
            (Some(PRINT), "Print") => {
                let token = option_u32(&call, 3, "token").unwrap_or(0);
                let handle = request(&mut conn, &call, 3)?;
                let index = match call.body.get(2) {
                    Some(Value::Uint(i)) => *i as usize,
                    _ => usize::MAX,
                };
                let mut bytes = Vec::new();
                let read = match std::mem::take(&mut call.fds).into_iter().nth(index) {
                    Some(fd) => File::from(fd).read_to_end(&mut bytes).is_ok(),
                    None => false,
                };
                printed += 1;
                let file = out.join(format!("print-{printed}.pdf"));
                std::fs::write(&file, &bytes)?;
                println!(
                    "Print {} token={token} file={}",
                    str_at(&call, 1),
                    file.display()
                );
                let code = if read { 0 } else { 2 };
                respond(&mut conn, &call, &handle, code, Vec::new())?;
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

/// Answers `call` with its request object (named from the `handle_token` of its options
/// argument at `options`).
fn request(conn: &mut Connection, call: &MethodCall, options: usize) -> io::Result<String> {
    let token = option(call, options, "handle_token")
        .and_then(|v| match v {
            Value::Str(s) => Some(s.clone()),
            _ => None,
        })
        .unwrap_or_else(|| "t".into());
    let sender = call.sender.clone().unwrap_or_default();
    let handle = format!(
        "{PATH}/request/{}/{token}",
        sender.trim_start_matches(':').replace('.', "_")
    );
    conn.reply(call, &[Arg::ObjectPath(&handle)])?;
    Ok(handle)
}

fn respond(
    conn: &mut Connection,
    call: &MethodCall,
    handle: &str,
    code: u32,
    results: Vec<(&str, Arg)>,
) -> io::Result<()> {
    let sender = call.sender.clone().unwrap_or_default();
    conn.emit(
        Some(&sender),
        handle,
        REQUEST,
        "Response",
        &[Arg::U32(code), Arg::Dict(results)],
    )
}

/// Option `key` of the call's `a{sv}` argument at `index`.
fn option<'a>(call: &'a MethodCall, index: usize, key: &str) -> Option<&'a Value> {
    let Some(Value::Array(entries)) = call.body.get(index) else {
        return None;
    };
    entries.iter().find_map(|e| match e {
        Value::Struct(kv) if kv.first() == Some(&Value::Str(key.into())) => {
            kv.get(1).map(Value::inner)
        }
        _ => None,
    })
}

fn option_u32(call: &MethodCall, index: usize, key: &str) -> Option<u64> {
    match option(call, index, key) {
        Some(Value::Uint(u)) => Some(*u),
        _ => None,
    }
}
