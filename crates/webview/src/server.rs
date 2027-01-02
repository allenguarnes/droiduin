//! The helper's end of the connection to its app: sending events, the reader thread that
//! turns requests into work on CEF's UI thread, replies the app owes us (override decisions,
//! assets, dialogs, certificate errors, credentials), the origins pages used (for
//! `WebStorage.deleteAllData`), the release thread that hands released frame slots back to their views
//! (`protocol::release`), and the views by id. When the app closes the socket, every browser closes and the
//! message loop quits.

use std::{
    collections::{BTreeSet, HashMap},
    os::{
        fd::{BorrowedFd, OwnedFd},
        unix::net::{UnixDatagram, UnixStream},
    },
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicBool, AtomicU32, Ordering},
        mpsc,
    },
    time::Duration,
};

use webview::{
    channel::{self, Receiver},
    protocol::{Event, Request, release},
};

use crate::{
    browser::View,
    cef::{self, Ref, TID_UI, call},
    cookies, profile,
};

/// How long a page's navigation waits for the app's `shouldOverrideUrlLoading`.
const OVERRIDE_TIMEOUT: Duration = Duration::from_secs(10);

/// What to do with the app's answer, and the descriptor that came with it, if any.
type Reply = Box<dyn FnOnce(Request, Option<OwnedFd>) + Send>;

pub struct Helper {
    socket: UnixStream,
    out: Mutex<Vec<u8>>,
    views: Mutex<HashMap<u32, Arc<View>>>,
    replies: Mutex<HashMap<u32, Reply>>,
    next_id: AtomicU32,
    closing: AtomicBool,
    /// `pauseTimers` is in effect (for every view, new ones included).
    timers_paused: AtomicBool,
    /// The web origins of every frame loaded since the helper started.
    origins: Mutex<BTreeSet<String>>,
}

static HELPER: OnceLock<Helper> = OnceLock::new();

pub fn helper() -> &'static Helper {
    HELPER.get().expect("the helper is connected")
}

/// Sets up the connection over `socket` (before CEF starts calling us). Requests are read
/// once [`listen`] is called.
pub fn connect(socket: UnixStream) -> std::io::Result<(&'static Helper, Receiver)> {
    let writer = socket.try_clone()?;
    let helper = HELPER.get_or_init(|| Helper {
        socket: writer,
        out: Mutex::new(Vec::with_capacity(4096)),
        views: Mutex::new(HashMap::new()),
        replies: Mutex::new(HashMap::new()),
        next_id: AtomicU32::new(1),
        closing: AtomicBool::new(false),
        timers_paused: AtomicBool::new(false),
        origins: Mutex::new(BTreeSet::new()),
    });
    Ok((helper, Receiver::new(socket)))
}

/// Starts reading requests (CEF is initialized); `owner` is let go once the app is gone.
pub fn listen(rx: Receiver, owner: profile::Owner) -> std::io::Result<()> {
    std::thread::Builder::new()
        .name("webview-reader".into())
        .spawn(move || read_loop(rx, owner))?;
    Ok(())
}

impl Helper {
    pub fn send(&self, event: &Event) {
        self.send_with(event, None);
    }

    pub fn send_fd(&self, event: &Event, fd: BorrowedFd<'_>) {
        self.send_with(event, Some(fd));
    }

    fn send_with(&self, event: &Event, fd: Option<BorrowedFd<'_>>) {
        let mut out = self.out.lock().unwrap_or_else(|e| e.into_inner());
        out.clear();
        event.encode(&mut out);
        // A failed send means the app is gone; the reader sees the socket close and quits.
        if let Err(e) = channel::send(&self.socket, &out, fd)
            && !self.closing.load(Ordering::Relaxed)
        {
            eprintln!("webview: sending to the app failed: {e}");
        }
    }

    /// Registers `on_reply` for the app's answer to a message with the returned id.
    pub fn expect_reply(&self, on_reply: Reply) -> u32 {
        let id = self.next_id.fetch_add(1, Ordering::Relaxed);
        self.replies.lock().unwrap().insert(id, on_reply);
        id
    }

    /// Drops the reply expected for `id`; false if it came already.
    pub fn forget_reply(&self, id: u32) -> bool {
        self.replies.lock().unwrap().remove(&id).is_some()
    }

    /// Asks the app whether to cancel a navigation (`ShouldOverride`, its id filled in here)
    /// and waits for the answer; proceeds if none comes in time.
    pub fn ask_override(&self, mut event: Event) -> bool {
        let (tx, rx) = mpsc::channel();
        let id = self.expect_reply(Box::new(move |reply, _| {
            if let Request::OverrideReply { cancel, .. } = reply {
                _ = tx.send(cancel);
            }
        }));
        if let Event::ShouldOverride { id: slot, .. } = &mut event {
            *slot = id;
        }
        self.send(&event);
        let cancel = rx.recv_timeout(OVERRIDE_TIMEOUT).unwrap_or(false);
        self.replies.lock().unwrap().remove(&id);
        cancel
    }

    /// A frame loads `url`: its origin may now hold web storage.
    pub fn used_url(&self, url: &str) {
        if let Some(origin) = web_origin(url) {
            self.origins.lock().unwrap().insert(origin);
        }
    }

    /// View `id`, unless it closed.
    pub fn view(&self, id: u32) -> Option<Arc<View>> {
        self.views.lock().unwrap().get(&id).cloned()
    }

    /// The browser of view `id` closed (UI thread).
    pub fn closed(&self, id: u32) {
        let mut views = self.views.lock().unwrap();
        views.remove(&id);
        if self.closing.load(Ordering::Relaxed) && views.is_empty() {
            // SAFETY: on the UI thread, inside the message loop.
            unsafe { cef::lib().cef_quit_message_loop() };
        }
    }

    /// The app is gone: close every browser, then quit the message loop (UI thread).
    fn shut_down(&self) {
        self.closing.store(true, Ordering::Relaxed);
        let views: Vec<Arc<View>> = self.views.lock().unwrap().values().cloned().collect();
        if views.is_empty() {
            // SAFETY: on the UI thread, inside the message loop.
            unsafe { cef::lib().cef_quit_message_loop() };
        }
        for view in views {
            view.handle(Request::Close { view: view.id() });
        }
        View::close_pending_popups();
    }
}

fn read_loop(mut rx: Receiver, owner: profile::Owner) {
    loop {
        let request = match rx.recv(Request::decode) {
            Ok(Some(r)) => r,
            // The app is gone (an exit may reset the socket rather than close it).
            Ok(None) => break,
            Err(e) if e.kind() == std::io::ErrorKind::ConnectionReset => break,
            Err(e) => {
                eprintln!("webview: bad message from the app: {e}");
                break;
            }
        };
        let helper = helper();
        match request {
            // Replies and acknowledgements don't need the UI thread (which may be waiting
            // for them).
            Request::OverrideReply { id, .. }
            | Request::AssetReply { id, .. }
            | Request::DialogReply { id, .. }
            | Request::SslReply { id, .. }
            | Request::AuthReply { id, .. }
            | Request::PermissionReply { id, .. }
            | Request::InterceptReply { id, .. } => {
                let fd = matches!(request, Request::InterceptReply { body: true, .. })
                    .then(|| rx.take_fd())
                    .flatten();
                let reply = helper.replies.lock().unwrap().remove(&id);
                if let Some(reply) = reply {
                    reply(request, fd);
                }
            }
            Request::Releases {} => match rx.take_fd() {
                Some(fd) => {
                    if let Err(e) = std::thread::Builder::new()
                        .name("webview-release".into())
                        .spawn(move || release_loop(fd))
                    {
                        eprintln!("webview: no release thread: {e}");
                    }
                }
                None => eprintln!("webview: release socket without a descriptor"),
            },
            request => {
                cef::post(TID_UI, move || on_ui(request));
            }
        }
    }
    // The app's next process may have the profile once this one has quit.
    drop(owner);
    // Quit even if the browsers never finish closing.
    std::thread::spawn(|| {
        std::thread::sleep(Duration::from_secs(5));
        std::process::exit(0);
    });
    if !cef::post(TID_UI, || helper().shut_down()) {
        std::process::exit(0);
    }
}

/// Hands each released frame slot back to its view (for the process's life: a datagram
/// socket sees no end).
fn release_loop(fd: OwnedFd) {
    let socket = UnixDatagram::from(fd);
    let mut buf = [0; release::LEN + 1];
    loop {
        match socket.recv(&mut buf) {
            Ok(n) => match release::decode(&buf[..n]) {
                Some((view, generation, slot)) => {
                    if let Some(view) = helper().view(view) {
                        view.release(generation, slot);
                    }
                }
                None => eprintln!("webview: bad frame release ({n} bytes)"),
            },
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {}
            Err(e) => {
                eprintln!("webview: frame releases stopped: {e}");
                break;
            }
        }
    }
}

fn on_ui(request: Request) {
    let helper = helper();
    match request {
        Request::Create {
            view,
            popup,
            width,
            height,
            scale,
            settings,
            bridge_key,
        } => {
            let created = View::create(view, popup, width, height, scale, settings, bridge_key);
            if helper.timers_paused.load(Ordering::Relaxed) {
                created.freeze(true);
            }
            helper.views.lock().unwrap().insert(view, created);
        }
        Request::ClosePopup { id } => View::discard_pending_popup(id),
        Request::SetCookie { id, url, value } => cookies::set(id, &url, &value),
        Request::GetCookies { id, url } => cookies::get(id, &url),
        Request::RemoveAllCookies { id } => cookies::remove_all(id),
        Request::FlushCookies { id } => cookies::flush(id),
        Request::HasCookies { id } => cookies::any(id),
        Request::ClearSslPreferences {} => {
            // SAFETY: returns a new reference (or null).
            if let Some(context) =
                unsafe { Ref::own(cef::lib().cef_request_context_get_global_context()) }
            {
                call!(
                    context.get(),
                    clear_certificate_exceptions,
                    std::ptr::null_mut()
                );
            }
        }
        Request::DeleteStorage { origin } => {
            let origins: Vec<String> = if origin.is_empty() {
                helper.origins.lock().unwrap().iter().cloned().collect()
            } else {
                vec![origin]
            };
            // Storage is the profile's: any browser can delete it.
            let view = helper.views.lock().unwrap().values().next().cloned();
            match view {
                Some(view) => view.delete_storage(&origins),
                None => eprintln!("webview: no browser to delete web storage with"),
            }
        }
        Request::PauseTimers { paused } => {
            helper.timers_paused.store(paused, Ordering::Relaxed);
            let views: Vec<Arc<View>> = helper.views.lock().unwrap().values().cloned().collect();
            for view in views {
                view.freeze(paused);
            }
        }
        request => {
            let id = match &request {
                Request::Resize { view, .. }
                | Request::Close { view }
                | Request::LoadUrl { view, .. }
                | Request::LoadData { view, .. }
                | Request::Navigate { view, .. }
                | Request::Evaluate { view, .. }
                | Request::Configure { view, .. }
                | Request::Mouse { view, .. }
                | Request::Touch { view, .. }
                | Request::Key { view, .. }
                | Request::Focus { view, .. }
                | Request::ClearCache { view }
                | Request::ClearHistory { view }
                | Request::Pause { view, .. }
                | Request::PostUrl { view, .. }
                | Request::Find { view, .. }
                | Request::StopFinding { view, .. }
                | Request::Zoom { view, .. }
                | Request::PrintPdf { view, .. }
                | Request::Edit { view, .. }
                | Request::PostWebReply { view, .. } => *view,
                _ => return,
            };
            match helper.view(id) {
                Some(view) => view.handle(request),
                None => {
                    if let Request::Evaluate { view, id, .. } = request {
                        helper.send(&Event::JsResult {
                            view,
                            id,
                            json: "null".into(),
                        });
                    } else if let Request::PrintPdf { view, id, .. } = request {
                        helper.send(&Event::Pdf {
                            view,
                            id,
                            data: Vec::new(),
                            error: "no such view".into(),
                        });
                    }
                }
            }
        }
    }
}

/// The origin (`scheme://host[:port]`, default port left out) of an http(s) URL.
pub fn web_origin(url: &str) -> Option<String> {
    let (scheme, rest) = url.split_once("://")?;
    let scheme = scheme.to_ascii_lowercase();
    let default_port = match &scheme[..] {
        "http" => ":80",
        "https" => ":443",
        _ => return None,
    };
    let authority = rest.split(['/', '?', '#']).next()?;
    let host = authority.rsplit_once('@').map_or(authority, |(_, h)| h);
    let host = host.strip_suffix(default_port).unwrap_or(host);
    (!host.is_empty()).then(|| format!("{scheme}://{}", host.to_ascii_lowercase()))
}

#[cfg(test)]
mod tests {
    use super::web_origin;

    #[test]
    fn web_origins() {
        assert_eq!(
            web_origin("https://User@Example.org:443/a?b#c").as_deref(),
            Some("https://example.org")
        );
        assert_eq!(
            web_origin("http://127.0.0.1:8080/x").as_deref(),
            Some("http://127.0.0.1:8080")
        );
        assert_eq!(web_origin("data:text/html,x"), None);
        assert_eq!(web_origin("file:///android_asset/a.html"), None);
        assert_eq!(web_origin("about:blank"), None);
    }
}
