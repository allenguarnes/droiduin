//! Printing through xdg-desktop-portal's Print interface: `PreparePrint` shows the desktop's
//! print dialog (printer, paper, copies, pages), and `Print` sends a PDF to what the user
//! chose there. The framework's `android.print.PrintSpooler` drives the app's
//! `PrintDocumentAdapter` in between (natives in `natives/print.rs`).
//!
//! An unsandboxed app calls the portal itself; a sandboxed one asks its host process
//! (`print-present`, `print-prepare`, `print`; `sandbox::host`). The portal's bus is the file
//! chooser's (`DROIDUIN_PORTAL_BUS` in tests).
//!
//! Spec: <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Print.html>.

use std::{
    fs::File,
    io,
    os::fd::{AsFd as _, BorrowedFd},
    path::Path,
    sync::OnceLock,
};

use dbus_lite::{Arg, PROPERTIES, Value};

use crate::{file_chooser, sandbox};

const DESTINATION: &str = "org.freedesktop.portal.Desktop";
const PATH: &str = "/org/freedesktop/portal/desktop";
const INTERFACE: &str = "org.freedesktop.portal.Print";

/// Whether the desktop prints for apps (its portal has the Print interface), asked once per
/// run.
pub(crate) fn available() -> bool {
    static AVAILABLE: OnceLock<bool> = OnceLock::new();
    *AVAILABLE.get_or_init(|| {
        if sandbox::host_socket().is_some() {
            return sandbox::request_values(&["print-present"], false)
                .is_ok_and(|a| a.first().is_some_and(|a| a == "yes"));
        }
        present_on_bus().unwrap_or(false)
    })
}

/// The Print interface's `version`, on the portal's bus: whether the portal has it.
pub(crate) fn present_on_bus() -> io::Result<bool> {
    let mut conn = file_chooser::connect()?;
    let reply = conn.call(
        DESTINATION,
        PATH,
        PROPERTIES,
        "Get",
        &[Arg::Str(INTERFACE), Arg::Str("version")],
    )?;
    Ok(matches!(
        reply.first().map(Value::inner),
        Some(Value::Uint(_))
    ))
}

/// Shows the print dialog titled `title` and waits for the user: what they chose, as
/// `token=<n>` first, then `settings.<key>=<value>` and `page-setup.<key>=<value>`; `None`
/// when they cancelled.
pub(crate) fn prepare(title: &str) -> io::Result<Option<Vec<String>>> {
    if sandbox::host_socket().is_some() {
        let chosen = sandbox::request_values(&["print-prepare", title], true)?;
        return Ok((!chosen.is_empty()).then_some(chosen));
    }
    prepare_on_bus(title)
}

/// `PreparePrint`, on the portal's bus ([`prepare`]).
pub(crate) fn prepare_on_bus(title: &str) -> io::Result<Option<Vec<String>>> {
    let mut conn = file_chooser::connect()?;
    let (code, results) = file_chooser::portal_request(
        &mut conn,
        INTERFACE,
        "PreparePrint",
        vec![
            Arg::Str(&crate::parent_window::portal()),
            Arg::Str(title),
            Arg::Dict(Vec::new()),
            Arg::Dict(Vec::new()),
        ],
        vec![("modal", Arg::Bool(true))],
        &[],
    )?;
    if code != 0 {
        return Ok(None);
    }
    let mut token = 0;
    let mut chosen = Vec::new();
    for (key, value) in entries(&results) {
        match (key, value) {
            ("token", Value::Uint(t)) => token = *t,
            ("settings" | "page-setup", Value::Array(dict)) => {
                for (k, v) in entries(dict) {
                    if let Some(v) = text(v) {
                        chosen.push(format!("{key}.{k}={v}"));
                    }
                }
            }
            _ => {}
        }
    }
    chosen.insert(0, format!("token={token}"));
    Ok(Some(chosen))
}

/// Sends the PDF at `path` (a file of the app's own) to what the user chose in the dialog
/// `token` came from. `Ok(false)` when the user cancelled.
pub(crate) fn print(title: &str, path: &Path, token: u32) -> io::Result<bool> {
    if sandbox::host_socket().is_some() {
        let path = path
            .to_str()
            .ok_or_else(|| io::Error::other("not a UTF-8 path"))?;
        let answer = sandbox::request_values(&["print", title, &token.to_string(), path], true)?;
        return Ok(answer.first().is_some_and(|a| a == "printed"));
    }
    print_on_bus(title, File::open(path)?.as_fd(), token)
}

/// `Print`, on the portal's bus ([`print`]).
pub(crate) fn print_on_bus(title: &str, pdf: BorrowedFd, token: u32) -> io::Result<bool> {
    let mut conn = file_chooser::connect()?;
    let (code, _) = file_chooser::portal_request(
        &mut conn,
        INTERFACE,
        "Print",
        vec![
            Arg::Str(&crate::parent_window::portal()),
            Arg::Str(title),
            Arg::Fd(0),
        ],
        vec![("modal", Arg::Bool(true)), ("token", Arg::U32(token))],
        &[pdf],
    )?;
    match code {
        0 => Ok(true),
        1 => Ok(false),
        _ => Err(io::Error::other("the desktop could not print")),
    }
}

/// The entries of an `a{sv}` (values looked through their variants).
fn entries(dict: &[Value]) -> impl Iterator<Item = (&str, &Value)> {
    dict.iter().filter_map(|e| match e {
        Value::Struct(kv) => match (kv.first(), kv.get(1)) {
            (Some(Value::Str(k)), Some(v)) => Some((k.as_str(), v.inner())),
            _ => None,
        },
        _ => None,
    })
}

/// A basic value as text: strings as they are, numbers in Rust's shortest form.
fn text(value: &Value) -> Option<String> {
    match value {
        Value::Str(s) => Some(s.clone()),
        Value::Double(d) => Some(d.to_string()),
        Value::Int(i) => Some(i.to_string()),
        Value::Uint(u) => Some(u.to_string()),
        Value::Bool(b) => Some(b.to_string()),
        _ => None,
    }
}
