//! The desktop's file chooser, through xdg-desktop-portal's FileChooser: what Android's
//! document picker (`ACTION_OPEN_DOCUMENT`, `ACTION_GET_CONTENT`, `ACTION_CREATE_DOCUMENT`,
//! `ACTION_OPEN_DOCUMENT_TREE`) shows on a phone. `natives::documents` calls [`choose`] in an
//! unsandboxed app; in the sandbox the host process does (`sandbox::host`), since the app
//! never reaches the desktop's bus.
//!
//! The portal runs on the session bus, or on the bus `DROIDUIN_PORTAL_BUS` names (tests run a
//! fake one on a private bus); under `DROIDUIN_HOST=none` only on the latter.
//!
//! Spec: <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.FileChooser.html>,
//! <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Request.html>.

use std::{
    env, fs,
    io::{self, ErrorKind},
    os::{fd::AsRawFd as _, unix::ffi::OsStrExt as _},
    path::PathBuf,
    sync::atomic::{AtomicU32, Ordering},
};

use dbus_lite::{Arg, Connection, Value};

const DESTINATION: &str = "org.freedesktop.portal.Desktop";
const PATH: &str = "/org/freedesktop/portal/desktop";
const INTERFACE: &str = "org.freedesktop.portal.FileChooser";
const REQUEST: &str = "org.freedesktop.portal.Request";

/// What the user is asked for.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Kind {
    /// Existing files (`OpenFile`).
    Open,
    /// A folder (`OpenFile` with `directory`).
    Tree,
    /// Where to save a new file (`SaveFile`).
    Save,
}

impl Kind {
    pub(crate) fn key(self) -> &'static str {
        match self {
            Kind::Open => "open",
            Kind::Tree => "tree",
            Kind::Save => "save",
        }
    }

    pub(crate) fn from_key(key: &str) -> Option<Kind> {
        [Kind::Open, Kind::Tree, Kind::Save]
            .into_iter()
            .find(|k| k.key() == key)
    }
}

/// One file chooser dialog.
#[derive(Debug, Clone)]
pub(crate) struct Request {
    pub kind: Kind,
    /// Several files may be picked (`Open` only).
    pub multiple: bool,
    pub title: String,
    /// The suggested file name (`Save`).
    pub name: String,
    /// MIME types the files may have; none (or `*/*`) for any.
    pub mime_types: Vec<String>,
}

/// Shows the dialog and waits for the user. The chosen paths, absolute and existing (a file
/// chosen to save to is created empty); none when the user cancelled.
pub(crate) fn choose(request: &Request) -> io::Result<Vec<PathBuf>> {
    let mut conn = connect()?;
    static NEXT: AtomicU32 = AtomicU32::new(0);
    let token = format!(
        "droiduin{}_{}",
        std::process::id(),
        NEXT.fetch_add(1, Ordering::Relaxed)
    );
    // The request object's path is known before the call, so the answer can't be missed.
    let sender = conn.unique_name().trim_start_matches(':').replace('.', "_");
    let expected = format!("{PATH}/request/{sender}/{token}");
    conn.add_match(&format!(
        "type='signal',interface='{REQUEST}',member='Response',path='{expected}'"
    ))?;
    let filters: Vec<(String, String)> = request
        .mime_types
        .iter()
        .filter(|m| !m.is_empty() && m.as_str() != "*/*")
        .map(|m| (m.clone(), m.clone()))
        .collect();
    let filter_args: Vec<Arg> = filters
        .iter()
        .map(|(name, mime)| {
            Arg::Struct(vec![
                Arg::Str(name),
                Arg::Array("(us)", vec![Arg::Struct(vec![Arg::U32(1), Arg::Str(mime)])]),
            ])
        })
        .collect();
    let mut options = vec![
        ("handle_token", Arg::Str(&token)),
        ("modal", Arg::Bool(true)),
    ];
    if !filter_args.is_empty() {
        // A list of the types too, so one choice shows every allowed file.
        let all: Vec<Arg> = filters
            .iter()
            .map(|(_, mime)| Arg::Struct(vec![Arg::U32(1), Arg::Str(mime)]))
            .collect();
        let mut list = vec![Arg::Struct(vec![
            Arg::Str("Supported files"),
            Arg::Array("(us)", all),
        ])];
        if filter_args.len() > 1 {
            list.extend(filter_args);
        }
        options.push(("filters", Arg::Array("(sa(us))", list)));
    }
    let method = match request.kind {
        Kind::Open | Kind::Tree => {
            options.push(("multiple", Arg::Bool(request.multiple)));
            options.push(("directory", Arg::Bool(request.kind == Kind::Tree)));
            "OpenFile"
        }
        Kind::Save => {
            options.push(("current_name", Arg::Str(&request.name)));
            "SaveFile"
        }
    };
    let reply = conn.call(
        DESTINATION,
        PATH,
        INTERFACE,
        method,
        &[Arg::Str(""), Arg::Str(&request.title), Arg::Dict(options)],
    )?;
    let handle = match reply.first() {
        Some(Value::Str(h)) => h.clone(),
        _ => expected.clone(),
    };
    if handle != expected {
        conn.add_match(&format!(
            "type='signal',interface='{REQUEST}',member='Response',path='{handle}'"
        ))?;
    }
    let (code, results) = wait_response(&mut conn, &expected, &handle)?;
    if code != 0 {
        return Ok(Vec::new());
    }
    let uris = results
        .iter()
        .find_map(|entry| match entry {
            Value::Struct(kv) if kv.first() == Some(&Value::Str("uris".into())) => kv.get(1),
            _ => None,
        })
        .map(Value::inner);
    let Some(Value::Array(uris)) = uris else {
        return Ok(Vec::new());
    };
    let mut paths = Vec::new();
    for uri in uris {
        let Value::Str(uri) = uri else { continue };
        let path =
            file_path(uri).ok_or_else(|| io::Error::other(format!("not a local file: {uri}")))?;
        if request.kind == Kind::Save && !path.exists() {
            fs::OpenOptions::new()
                .write(true)
                .create(true)
                .truncate(false)
                .open(&path)?;
        }
        let ok = match request.kind {
            Kind::Tree => path.is_dir(),
            _ => path.is_file(),
        };
        if !ok {
            return Err(io::Error::new(
                ErrorKind::NotFound,
                format!(
                    "{} is not a {}",
                    path.display(),
                    match request.kind {
                        Kind::Tree => "folder",
                        _ => "file",
                    }
                ),
            ));
        }
        paths.push(path);
    }
    if !request.multiple {
        paths.truncate(1);
    }
    Ok(paths)
}

/// The portal's bus: never the desktop's under `DROIDUIN_HOST=none`.
fn connect() -> io::Result<Connection> {
    if let Some(address) = env::var("DROIDUIN_PORTAL_BUS")
        .ok()
        .filter(|a| !a.is_empty())
    {
        return Connection::open(&address);
    }
    if env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none") {
        return Err(io::Error::other(
            "DROIDUIN_HOST=none and no DROIDUIN_PORTAL_BUS",
        ));
    }
    Connection::session()
}

/// Blocks until the request at `expected` (or `handle`) answers: its response code and
/// results.
fn wait_response(
    conn: &mut Connection,
    expected: &str,
    handle: &str,
) -> io::Result<(u64, Vec<Value>)> {
    loop {
        for signal in conn.drain_signals()? {
            let ours = signal
                .path
                .as_deref()
                .is_some_and(|p| p == expected || p == handle);
            if !ours || signal.interface != REQUEST || signal.member != "Response" {
                continue;
            }
            let code = match signal.body.first() {
                Some(Value::Uint(c)) => *c,
                _ => 2,
            };
            let results = match signal.body.into_iter().nth(1) {
                Some(Value::Array(r)) => r,
                _ => Vec::new(),
            };
            return Ok((code, results));
        }
        let mut pfd = libc::pollfd {
            fd: conn.fd().as_raw_fd(),
            events: libc::POLLIN,
            revents: 0,
        };
        // SAFETY: poll(2) on one live pollfd.
        if unsafe { libc::poll(&mut pfd, 1, -1) } < 0 {
            let e = io::Error::last_os_error();
            if e.kind() != ErrorKind::Interrupted {
                return Err(e);
            }
        }
    }
}

/// The path of a `file://` URI (percent-decoded); `None` for anything else.
fn file_path(uri: &str) -> Option<PathBuf> {
    let rest = uri.strip_prefix("file://")?;
    // An authority before the path: only the local host.
    let path = match rest.find('/') {
        Some(0) => rest,
        Some(i) if &rest[..i] == "localhost" => &rest[i..],
        _ => return None,
    };
    let mut bytes = Vec::with_capacity(path.len());
    let mut it = path.bytes();
    while let Some(b) = it.next() {
        if b == b'%' {
            let hex = [it.next()?, it.next()?];
            let s = std::str::from_utf8(&hex).ok()?;
            bytes.push(u8::from_str_radix(s, 16).ok()?);
        } else {
            bytes.push(b);
        }
    }
    let path = PathBuf::from(std::ffi::OsStr::from_bytes(&bytes));
    (path.is_absolute() && !bytes.contains(&0)).then_some(path)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn file_uris_decode() {
        assert_eq!(
            file_path("file:///home/u/My%20Files/a%25b.txt"),
            Some(PathBuf::from("/home/u/My Files/a%b.txt"))
        );
        assert_eq!(
            file_path("file://localhost/tmp/x"),
            Some(PathBuf::from("/tmp/x"))
        );
        assert_eq!(file_path("file://other/tmp/x"), None);
        assert_eq!(file_path("https://example.com/x"), None);
        assert_eq!(file_path("file:///a%00b"), None);
        assert_eq!(file_path("file:///a%2"), None);
    }
}
