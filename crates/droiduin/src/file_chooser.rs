//! The desktop's file chooser, through xdg-desktop-portal's FileChooser: what Android's
//! document picker (`ACTION_OPEN_DOCUMENT`, `ACTION_GET_CONTENT`, `ACTION_CREATE_DOCUMENT`,
//! `ACTION_OPEN_DOCUMENT_TREE`) shows on a phone. `natives::documents` calls [`choose`] in an
//! unsandboxed app; in the sandbox the host process does (`sandbox::host`), since the app
//! never reaches the desktop's bus.
//!
//! The chooser opens in a folder the app can already see ([`start_folder`]); the user may
//! still go anywhere. It is a dialog of the app's window (`crate::parent_window`).
//!
//! The portal runs on the session bus, or on the bus `DROIDUIN_PORTAL_BUS` names (tests run a
//! fake one on a private bus); under `DROIDUIN_HOST=none` only on the latter.
//!
//! Spec: <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.FileChooser.html>,
//! <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Request.html>.

use std::{
    env, fs,
    io::{self, ErrorKind},
    os::{
        fd::{AsRawFd as _, BorrowedFd},
        unix::ffi::OsStrExt as _,
    },
    path::{Path, PathBuf},
    sync::atomic::{AtomicU32, Ordering},
};

use dbus_lite::{Arg, Connection, Value};
use settings::DocumentGrant;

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
    /// The folder the dialog opens in; the desktop's choice when `None`.
    pub current_folder: Option<PathBuf>,
}

/// Where the chooser opens for `kind` and `mime_types`, the first of these that is a folder:
/// 1. `initial` (the intent's `EXTRA_INITIAL_URI`), which the caller checked the app holds a
///    grant for, or a file's folder;
/// 2. the latest of the app's `kept` grants, or a file's folder;
/// 3. what the app sees as shared storage (`shared`: its host folder, and the host folders
///    mapped over its shared folders); to open or save files, the mapped `Documents` or
///    `Download` when every MIME type suggests the same one.
pub(crate) fn start_folder(
    kind: Kind,
    mime_types: &[String],
    initial: Option<&Path>,
    kept: &[DocumentGrant],
    shared: &(PathBuf, Vec<(&'static str, PathBuf)>),
) -> Option<PathBuf> {
    let folder = |p: &Path| match p.is_dir() {
        true => Some(p.to_owned()),
        false => p.parent().filter(|d| d.is_dir()).map(Path::to_owned),
    };
    let latest = kept.iter().max_by_key(|g| g.time_ms);
    let suggested = match kind {
        Kind::Tree => None,
        Kind::Open | Kind::Save => suggested_folder(mime_types),
    }
    .and_then(|name| shared.1.iter().find(|(n, _)| *n == name))
    .map(|(_, path)| path.as_path());
    initial
        .and_then(folder)
        .or_else(|| latest.and_then(|g| folder(&g.path)))
        .or_else(|| suggested.filter(|p| p.is_dir()).map(Path::to_owned))
        .or_else(|| Some(shared.0.clone()).filter(|p| p.is_dir()))
}

/// `path` with symbolic links resolved, when one of `grants` covers it there: what an app may
/// name as the chooser's start (`initial` of [`start_folder`]).
pub(crate) fn granted<'a>(
    path: &Path,
    mut grants: impl Iterator<Item = &'a DocumentGrant>,
) -> Option<PathBuf> {
    let path = fs::canonicalize(path).ok()?;
    grants
        .any(|g| {
            fs::canonicalize(&g.path)
                .is_ok_and(|root| path == root || (g.tree && path.starts_with(&root)))
        })
        .then_some(path)
}

/// The shared folder that files of `mime_types` usually go in: `Documents` for documents,
/// `Download` for other `application/` types; `None` for anything else, or a mix.
fn suggested_folder(mime_types: &[String]) -> Option<&'static str> {
    let mut wanted = None;
    for m in mime_types.iter().filter(|m| !m.is_empty() && *m != "*/*") {
        let document = m.starts_with("text/")
            || m.starts_with("application/vnd.oasis.opendocument")
            || m.starts_with("application/vnd.openxmlformats-officedocument")
            || m.starts_with("application/vnd.ms-")
            || ["application/pdf", "application/rtf", "application/msword"].contains(&m.as_str());
        let name = match document {
            true => "Documents",
            false if m.starts_with("application/") => "Download",
            false => return None,
        };
        if wanted.is_some_and(|w| w != name) {
            return None;
        }
        wanted = Some(name);
    }
    wanted
}

/// Shows the dialog and waits for the user. The chosen paths, absolute and existing (a file
/// chosen to save to is created empty); none when the user cancelled.
pub(crate) fn choose(request: &Request) -> io::Result<Vec<PathBuf>> {
    let mut conn = connect()?;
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
    let mut options = vec![("modal", Arg::Bool(true))];
    // A NUL-terminated byte array.
    let folder = request.current_folder.as_ref().map(|f| {
        let mut bytes = f.as_os_str().as_bytes().to_vec();
        bytes.push(0);
        bytes
    });
    if let Some(folder) = &folder {
        options.push(("current_folder", Arg::Bytes(folder)));
    }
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
    // Over the app's window, as Android's picker shows in the app's task.
    let parent = crate::parent_window::portal();
    let (code, results) = portal_request(
        &mut conn,
        INTERFACE,
        method,
        vec![Arg::Str(&parent), Arg::Str(&request.title)],
        options,
        &[],
    )?;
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

/// The portal's bus: never the desktop's under `DROIDUIN_HOST=none`. Also the camera's
/// (`crate::camera::portal`) and printing's (`crate::print`).
pub(crate) fn connect() -> io::Result<Connection> {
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

/// Calls `method` of the portal's `interface` with `args`, then an options dict of `options`
/// and a fresh `handle_token`, sending `fds` along (`Arg::Fd` indexes them), and waits for its
/// Request to answer: the response code (0 done, 1 cancelled by the user, 2 failed) and
/// results.
pub(crate) fn portal_request(
    conn: &mut Connection,
    interface: &str,
    method: &str,
    args: Vec<Arg>,
    options: Vec<(&str, Arg)>,
    fds: &[BorrowedFd],
) -> io::Result<(u64, Vec<Value>)> {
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
    // Shorter-lived copies, to hold the token.
    let mut args: Vec<Arg> = args;
    let mut options: Vec<(&str, Arg)> = options;
    options.push(("handle_token", Arg::Str(&token)));
    args.push(Arg::Dict(options));
    let (reply, _) = conn.call_with_fds(DESTINATION, PATH, interface, method, &args, fds)?;
    let handle = match reply.first() {
        Some(Value::Str(h)) => h.clone(),
        _ => expected.clone(),
    };
    if handle != expected {
        conn.add_match(&format!(
            "type='signal',interface='{REQUEST}',member='Response',path='{handle}'"
        ))?;
    }
    wait_response(conn, &expected, &handle)
}

/// Blocks until the request at `expected` (or `handle`) answers: its response code and
/// results.
pub(crate) fn wait_response(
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
    // Without a trailing slash or `.` segments: the same folder always has the same path.
    (path.is_absolute() && !bytes.contains(&0)).then(|| path.components().collect())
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
        assert_eq!(
            file_path("file:///home/u/Manga/./"),
            Some(PathBuf::from("/home/u/Manga"))
        );
        assert_eq!(
            file_path("file:///home/u/Manga/")
                .unwrap()
                .display()
                .to_string(),
            "/home/u/Manga"
        );
    }

    #[test]
    fn start_folder_order() {
        let t = std::env::temp_dir().join(format!("droiduin-chooser-{}", std::process::id()));
        let dir = |p: &str| {
            let d = t.join(p);
            fs::create_dir_all(&d).unwrap();
            d
        };
        let (shared, docs, down, kept_dir, picked) = (
            dir("sdcard"),
            dir("Documents"),
            dir("Downloads"),
            dir("Manga"),
            dir("Picked/sub"),
        );
        fs::write(picked.join("a.txt"), "").unwrap();
        let storage = (
            shared.clone(),
            vec![("Documents", docs.clone()), ("Download", down.clone())],
        );
        let grant = |path: &Path, time_ms| DocumentGrant {
            path: path.to_owned(),
            tree: true,
            write: true,
            time_ms,
        };
        let kept = [grant(&shared, 1), grant(&kept_dir, 2)];
        let m = |types: &[&str]| types.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        let start = |kind, types: &[&str], initial: Option<&Path>, kept: &[DocumentGrant]| {
            start_folder(kind, &m(types), initial, kept, &storage)
        };
        // The initial URI's folder, or a file's folder.
        assert_eq!(
            start(Kind::Open, &[], Some(&picked), &kept),
            Some(picked.clone())
        );
        assert_eq!(
            start(Kind::Open, &[], Some(&picked.join("a.txt")), &kept),
            Some(picked.clone())
        );
        // The latest kept grant.
        assert_eq!(start(Kind::Tree, &[], None, &kept), Some(kept_dir.clone()));
        assert_eq!(
            start(Kind::Tree, &[], Some(&t.join("gone/x")), &kept),
            Some(kept_dir.clone())
        );
        // Shared storage, or the folder the MIME types suggest.
        assert_eq!(
            start(Kind::Tree, &["text/plain"], None, &[]),
            Some(shared.clone())
        );
        assert_eq!(
            start(Kind::Save, &["application/pdf"], None, &[]),
            Some(docs.clone())
        );
        assert_eq!(start(Kind::Open, &["text/plain"], None, &[]), Some(docs));
        assert_eq!(
            start(Kind::Save, &["application/zip"], None, &[]),
            Some(down)
        );
        assert_eq!(
            start(Kind::Open, &["text/plain", "application/zip"], None, &[]),
            Some(shared.clone())
        );
        assert_eq!(start(Kind::Open, &["image/png"], None, &[]), Some(shared));
        let unmapped = (t.join("sdcard"), Vec::new());
        assert_eq!(
            start_folder(Kind::Save, &m(&["application/pdf"]), None, &[], &unmapped),
            Some(t.join("sdcard"))
        );
        assert_eq!(
            start_folder(Kind::Open, &[], None, &[], &(t.join("none"), Vec::new())),
            None
        );

        // Only what a grant covers, after links.
        std::os::unix::fs::symlink(t.join("Documents"), kept_dir.join("out")).unwrap();
        assert_eq!(
            granted(&kept_dir.join("."), kept.iter()),
            Some(kept_dir.clone())
        );
        assert_eq!(granted(&kept_dir.join("out"), kept[1..].iter()), None);
        assert_eq!(granted(&kept_dir.join(".."), kept[1..].iter()), None);
        fs::remove_dir_all(&t).unwrap();
    }
}
