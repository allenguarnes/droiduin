//! `android.app.NotificationManager` natives: notifications shown by the desktop's
//! notification server (`org.freedesktop.Notifications` on the session bus), from the app
//! process, with no daemon of ours.
//!
//! The framework assigns each posted (tag, id) a key. `nNotify` and `nCancel` queue a request
//! for one worker thread that owns the bus connection, so the main thread never waits on a
//! round trip. The worker maps keys to server ids (an update replaces its notification) and
//! listens on the same connection for `ActionInvoked` and `NotificationClosed`, which it
//! reports through `NotificationManager.onAction(int, String, String)` and
//! `onClosed(int, int)` (those post to the main Looper). The server's `ActivationToken`
//! (spec 1.2: sent just before `ActionInvoked`) goes with the action, so the app's window
//! can ask for focus with it.
//!
//! The framework paces updates (a few per second at most); should the server still reject a
//! `Notify` (KDE answers a client that posts too fast with `ExcessNotificationGeneration`),
//! the worker backs off: it keeps only the latest state of each notification and tries again
//! after [`MIN_BACKOFF`], doubling up to [`MAX_BACKOFF`] while the server keeps refusing. The
//! first refusal logs one warning; later ones show only in detailed logs.
//!
//! The worker starts on the first `nNotify`. Without a session bus or a notification server
//! it logs one line and exits; requests are then dropped and the framework only records
//! notifications. `DROIDUIN_HOST=none` (tests) never uses the desktop's session bus: only a
//! bus named by `DROIDUIN_NOTIFICATIONS_BUS`, if any.
//!
//! Spec: <https://specifications.freedesktop.org/notification-spec/latest/>.

use std::{
    collections::HashMap,
    env,
    ffi::c_void,
    sync::OnceLock,
    time::{Duration, Instant},
};

use dbus_lite::{Arg, Connection, Signal, Value};
use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{JClass, JIntArray, JObject, JObjectArray, JString, JValue},
    sys::jint,
};

use crate::{
    bus_thread::{BusThread, Inbox},
    desktop,
};

const MANAGER: &str = "android/app/NotificationManager";

const DESTINATION: &str = "org.freedesktop.Notifications";
const PATH: &str = "/org/freedesktop/Notifications";
const INTERFACE: &str = "org.freedesktop.Notifications";

/// `nNotify` flags (`NotificationManager.FLAG_*`).
const FLAG_RESIDENT: jint = 1;
const FLAG_TRANSIENT: jint = 2;
const FLAG_SILENT: jint = 4;

/// The first wait after the server refuses a `Notify`, doubled per refusal up to the second.
const MIN_BACKOFF: Duration = Duration::from_secs(1);
const MAX_BACKOFF: Duration = Duration::from_secs(30);

/// One notification as the framework hands it over.
struct Note {
    key: i32,
    app_name: String,
    package: String,
    summary: String,
    body: String,
    /// `[key, label, key, label, ...]`.
    actions: Vec<String>,
    urgency: u8,
    category: Option<String>,
    flags: jint,
    /// 0..=100, or negative for none.
    progress: i32,
    /// Milliseconds, 0 for the server's default.
    timeout: i32,
    /// Width, height and RGBA rows.
    image: Option<(i32, i32, Vec<u8>)>,
}

enum Request {
    Notify(Note),
    Close(i32),
}

/// The queue into the worker thread.
struct Worker(BusThread<Request>);

static WORKER: OnceLock<Worker> = OnceLock::new();

impl Worker {
    fn start(vm: JavaVM) -> std::io::Result<Worker> {
        BusThread::spawn("notifications", move |inbox| run(&inbox, &vm)).map(Worker)
    }

    fn send(&self, request: Request) {
        // Dropped once the worker has exited (no bus or server).
        self.0.send(request);
    }
}

/// Binds the natives, if the framework is on the class path.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(MANAGER) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    env.register_native_methods(
        class,
        &[
            NativeMethod {
                name: "nNotify".into(),
                sig: "(ILjava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;\
                      [Ljava/lang/String;ILjava/lang/String;IIII[I)V"
                    .into(),
                fn_ptr: notify as *mut c_void,
            },
            NativeMethod {
                name: "nCancel".into(),
                sig: "(I)V".into(),
                fn_ptr: cancel as *mut c_void,
            },
        ],
    )
}

#[allow(clippy::too_many_arguments)]
extern "system" fn notify<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    key: jint,
    app_name: JString<'l>,
    package: JString<'l>,
    summary: JString<'l>,
    body: JString<'l>,
    actions: JObjectArray<'l>,
    urgency: jint,
    category: JString<'l>,
    flags: jint,
    progress: jint,
    timeout: jint,
    image_width: jint,
    image_pixels: JIntArray<'l>,
) {
    let Some(worker) = worker(&mut env) else {
        return;
    };
    let note = (|| -> jni::errors::Result<Note> {
        let mut string = |s: &JString| -> jni::errors::Result<String> {
            Ok(if s.is_null() {
                String::new()
            } else {
                env.get_string(s)?.into()
            })
        };
        let app_name = string(&app_name)?;
        let package = string(&package)?;
        let summary = string(&summary)?;
        let body = string(&body)?;
        let category = (!category.is_null())
            .then(|| string(&category))
            .transpose()?;
        let mut action_list = Vec::new();
        for i in 0..env.get_array_length(&actions)? {
            let item = JString::from(env.get_object_array_element(&actions, i)?);
            action_list.push(env.get_string(&item)?.into());
        }
        let image = if image_pixels.is_null() || image_width <= 0 {
            None
        } else {
            let len = env.get_array_length(&image_pixels)?;
            let mut argb = vec![0; len as usize];
            env.get_int_array_region(&image_pixels, 0, &mut argb)?;
            let height = len / image_width;
            Some((image_width, height, rgba(&argb)))
        };
        Ok(Note {
            key,
            app_name,
            package,
            summary,
            body,
            actions: action_list,
            urgency: urgency.clamp(0, 2) as u8,
            category,
            flags,
            progress,
            timeout,
            image,
        })
    })();
    match note {
        Ok(note) => worker.send(Request::Notify(note)),
        Err(e) => eprintln!("W/droiduin: notification {key} not shown: {e}"),
    }
}

extern "system" fn cancel<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, key: jint) {
    if let Some(worker) = worker(&mut env) {
        worker.send(Request::Close(key));
    }
}

/// The worker, started on first use; `None` if it could not even start (no thread).
fn worker(env: &mut JNIEnv) -> Option<&'static Worker> {
    if let Some(w) = WORKER.get() {
        return Some(w);
    }
    let vm = env.get_java_vm().ok()?;
    match Worker::start(vm) {
        Ok(w) => Some(WORKER.get_or_init(|| w)),
        Err(e) => {
            eprintln!("W/droiduin: notifications unavailable: {e}");
            None
        }
    }
}

/// Unpremultiplied `0xAARRGGBB` pixels (`Bitmap.getPixels`) as `image-data` RGBA bytes.
fn rgba(argb: &[i32]) -> Vec<u8> {
    let mut out = Vec::with_capacity(argb.len() * 4);
    for &c in argb {
        let [a, r, g, b] = (c as u32).to_be_bytes();
        out.extend_from_slice(&[r, g, b, a]);
    }
    out
}

/// The connection this process may use: never the desktop's under `DROIDUIN_HOST=none`.
pub(crate) fn connect() -> std::io::Result<Connection> {
    if let Ok(address) = env::var("DROIDUIN_NOTIFICATIONS_BUS") {
        return Connection::open(&address);
    }
    if env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none") {
        return Err(std::io::Error::other(
            "DROIDUIN_HOST=none and no DROIDUIN_NOTIFICATIONS_BUS",
        ));
    }
    Connection::session()
}

/// The worker thread: connects, then serves requests and signals until the bus goes away.
fn run(inbox: &Inbox<Request>, vm: &JavaVM) {
    let mut conn = match connect() {
        Ok(conn) => conn,
        Err(e) => {
            eprintln!("I/droiduin: notifications are recorded, not shown: no session bus ({e})");
            return;
        }
    };
    let markup = match body_markup(&mut conn) {
        Ok(markup) => markup,
        Err(e) => {
            eprintln!(
                "I/droiduin: notifications are recorded, not shown: no notification server ({e})"
            );
            return;
        }
    };
    let rule =
        format!("type='signal',sender='{DESTINATION}',path='{PATH}',interface='{INTERFACE}'");
    if let Err(e) = conn.add_match(&rule) {
        eprintln!("W/droiduin: notification clicks and dismissals are not received: {e}");
    }
    // Framework key -> server id, for the notifications currently shown.
    let mut ids: HashMap<i32, u32> = HashMap::new();
    // Server id -> the activation token for its next action.
    let mut tokens: HashMap<u32, String> = HashMap::new();
    // Notifications to send, the latest state of each, oldest first.
    let mut held: Vec<Note> = Vec::new();
    let mut backoff = Backoff::default();
    loop {
        while let Some(request) = inbox.next() {
            match request {
                Request::Notify(note) => {
                    held.retain(|n| n.key != note.key);
                    held.push(note);
                    // In order with the closes around it, unless backing off.
                    flush(&mut conn, &mut held, &mut ids, &mut backoff, markup);
                }
                Request::Close(key) => {
                    held.retain(|n| n.key != key);
                    if let Some(id) = ids.remove(&key)
                        && let Err(e) = conn.call(
                            DESTINATION,
                            PATH,
                            INTERFACE,
                            "CloseNotification",
                            &[Arg::U32(id)],
                        )
                    {
                        eprintln!("W/droiduin: notification not closed: {e}");
                    }
                }
            }
        }
        flush(&mut conn, &mut held, &mut ids, &mut backoff, markup);
        match conn.drain_signals() {
            Ok(signals) => {
                for signal in signals {
                    if let Err(e) = deliver(vm, &signal, &mut ids, &mut tokens) {
                        eprintln!("W/droiduin: notification event not delivered: {e}");
                    }
                }
            }
            Err(e) => {
                eprintln!("W/droiduin: notifications stopped, the session bus went away: {e}");
                return;
            }
        }
        let timeout = if held.is_empty() {
            None
        } else {
            backoff.remaining()
        };
        inbox.wait_for(Some(&conn), timeout);
    }
}

/// Sends the held notifications, oldest first, until the server refuses one (it stays held).
fn flush(
    conn: &mut Connection,
    held: &mut Vec<Note>,
    ids: &mut HashMap<i32, u32>,
    backoff: &mut Backoff,
    markup: bool,
) {
    while !held.is_empty() && backoff.remaining().is_none() {
        let note = held.remove(0);
        let replaces = ids.get(&note.key).copied().unwrap_or(0);
        match send_notify(conn, &note, replaces, markup) {
            Ok(id) => {
                ids.insert(note.key, id);
                backoff.succeeded();
            }
            Err(e) => {
                backoff.failed(note.key, &e);
                held.insert(0, note);
            }
        }
    }
}

/// How long `Notify` waits after the server refused one.
#[derive(Default)]
struct Backoff {
    /// When the next try may go out; `None` while the server accepts.
    until: Option<Instant>,
    /// The wait after the next refusal.
    next: Duration,
    /// The one warning has been logged.
    warned: bool,
}

impl Backoff {
    /// The time left to wait, or `None` when a `Notify` may go out.
    fn remaining(&self) -> Option<Duration> {
        let left = self.until?.saturating_duration_since(Instant::now());
        (!left.is_zero()).then_some(left)
    }

    fn succeeded(&mut self) {
        self.until = None;
        self.next = MIN_BACKOFF;
    }

    fn failed(&mut self, key: i32, e: &std::io::Error) {
        let wait = self.next.clamp(MIN_BACKOFF, MAX_BACKOFF);
        self.until = Some(Instant::now() + wait);
        self.next = (wait * 2).min(MAX_BACKOFF);
        if !self.warned {
            self.warned = true;
            eprintln!(
                "W/droiduin: notification not shown, retrying in {} s: {e} \
                 (further refusals only in detailed logs)",
                wait.as_secs()
            );
        } else if crate::run::verbose() {
            eprintln!(
                "I/droiduin: notification {key} refused, retrying in {} s: {e}",
                wait.as_secs()
            );
        }
    }
}

/// `Notify(s app_name, u replaces_id, s app_icon, s summary, s body, as actions,
/// a{sv} hints, i expire_timeout) -> u id`.
fn send_notify(
    conn: &mut Connection,
    note: &Note,
    replaces: u32,
    markup: bool,
) -> std::io::Result<u32> {
    let app_id = desktop::app_id(&note.package);
    let body = if markup {
        escape_markup(&note.body)
    } else {
        note.body.clone()
    };
    let actions: Vec<&str> = note.actions.iter().map(String::as_str).collect();
    let mut hints = vec![
        ("urgency", Arg::Byte(note.urgency)),
        ("desktop-entry", Arg::Str(&app_id)),
    ];
    if let Some(category) = note.category.as_deref().and_then(category) {
        hints.push(("category", Arg::Str(category)));
    }
    for (flag, hint) in [
        (FLAG_RESIDENT, "resident"),
        (FLAG_TRANSIENT, "transient"),
        (FLAG_SILENT, "suppress-sound"),
    ] {
        if note.flags & flag != 0 {
            hints.push((hint, Arg::Bool(true)));
        }
    }
    if note.progress >= 0 {
        hints.push(("value", Arg::I32(note.progress)));
    }
    if let Some((width, height, pixels)) = &note.image {
        hints.push((
            "image-data",
            Arg::Struct(vec![
                Arg::I32(*width),
                Arg::I32(*height),
                Arg::I32(width * 4),
                Arg::Bool(true),
                Arg::I32(8),
                Arg::I32(4),
                Arg::Bytes(pixels),
            ]),
        ));
    }
    let body_reply = conn.call(
        DESTINATION,
        PATH,
        INTERFACE,
        "Notify",
        &[
            Arg::Str(&note.app_name),
            Arg::U32(replaces),
            // The desktop entry's icon: our installer names it like the entry.
            Arg::Str(&app_id),
            Arg::Str(&note.summary),
            Arg::Str(&body),
            Arg::StrArray(&actions),
            Arg::Dict(hints),
            Arg::I32(if note.timeout > 0 { note.timeout } else { -1 }),
        ],
    )?;
    match body_reply.first() {
        Some(Value::Uint(id)) => Ok(*id as u32),
        _ => Err(std::io::Error::other("Notify returned no id")),
    }
}

/// `ActionInvoked(u id, s action_key)` (with the token an `ActivationToken(u id, s token)`
/// before it brought) and `NotificationClosed(u id, u reason)` of our notifications, to the
/// framework. Other apps' notifications are not in `ids`.
fn deliver(
    vm: &JavaVM,
    signal: &Signal,
    ids: &mut HashMap<i32, u32>,
    tokens: &mut HashMap<u32, String>,
) -> jni::errors::Result<()> {
    if signal.interface != INTERFACE {
        return Ok(());
    }
    let id = match signal.body.first() {
        Some(Value::Uint(id)) => *id as u32,
        _ => return Ok(()),
    };
    let Some(key) = ids.iter().find(|(_, v)| **v == id).map(|(k, _)| *k) else {
        return Ok(());
    };
    if let ("ActivationToken", Some(Value::Str(token))) =
        (signal.member.as_str(), signal.body.get(1))
    {
        tokens.insert(id, token.clone());
        return Ok(());
    }
    let mut env = vm.attach_current_thread_permanently()?;
    let result = match (signal.member.as_str(), signal.body.get(1)) {
        ("ActionInvoked", Some(Value::Str(action))) => {
            let action = env.new_string(action)?;
            let token = match tokens.remove(&id) {
                Some(t) => JObject::from(env.new_string(t)?),
                None => JObject::null(),
            };
            env.call_static_method(
                MANAGER,
                "onAction",
                "(ILjava/lang/String;Ljava/lang/String;)V",
                &[
                    JValue::Int(key),
                    JValue::Object(&action),
                    JValue::Object(&token),
                ],
            )
            .map(drop)
        }
        ("NotificationClosed", Some(Value::Uint(reason))) => {
            ids.remove(&key);
            tokens.remove(&id);
            env.call_static_method(
                MANAGER,
                "onClosed",
                "(II)V",
                &[JValue::Int(key), JValue::Int(*reason as i32)],
            )
            .map(drop)
        }
        _ => Ok(()),
    };
    if env.exception_check()? {
        env.exception_describe()?;
        env.exception_clear()?;
    }
    result
}

/// The spec's category for an Android `Notification.CATEGORY_*`, where one matches.
fn category(android: &str) -> Option<&'static str> {
    Some(match android {
        "msg" => "im.received",
        "email" => "email.arrived",
        "call" => "call.incoming",
        "missed_call" => "call.unanswered",
        "progress" => "transfer",
        _ => return None,
    })
}

/// Whether the notification server parses markup in bodies (`body-markup`).
pub(crate) fn body_markup(conn: &mut Connection) -> std::io::Result<bool> {
    let body = conn.call(DESTINATION, PATH, INTERFACE, "GetCapabilities", &[])?;
    Ok(matches!(body.first(), Some(Value::Array(caps))
        if caps.iter().any(|c| *c == Value::Str("body-markup".into()))))
}

/// Shows a notification of Droiduin's own (not one an app posts) on `conn`: `summary` and
/// `body`, plain text (escaped for a server that parses markup), with the icon of the app whose
/// desktop entry is `app_id`, `hints` and `expire_ms` (`-1`: the server's choice, `0`: never);
/// its id.
pub(crate) fn notify_own(
    conn: &mut Connection,
    app_id: &str,
    [summary, body]: [&str; 2],
    hints: Vec<(&str, Arg)>,
    expire_ms: i32,
) -> std::io::Result<u32> {
    let body = match body_markup(conn) {
        Ok(true) => escape_markup(body),
        _ => body.to_owned(),
    };
    let reply = conn.call(
        DESTINATION,
        PATH,
        INTERFACE,
        "Notify",
        &[
            Arg::Str("Droiduin"),
            Arg::U32(0),
            Arg::Str(app_id),
            Arg::Str(summary),
            Arg::Str(&body),
            Arg::StrArray(&[]),
            Arg::Dict(hints),
            Arg::I32(expire_ms),
        ],
    )?;
    match reply.first() {
        Some(Value::Uint(id)) => Ok(*id as u32),
        _ => Err(std::io::Error::other("Notify gave no id")),
    }
}

/// Body text for servers that parse markup: `&`, `<` and `>` escaped.
pub(crate) fn escape_markup(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for c in text.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            c => out.push(c),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn escapes_markup() {
        assert_eq!(escape_markup("a<b> & c"), "a&lt;b&gt; &amp; c");
    }

    #[test]
    fn converts_argb_to_rgba() {
        assert_eq!(rgba(&[0x80112233u32 as i32]), [0x11, 0x22, 0x33, 0x80]);
    }

    #[test]
    fn backs_off_doubling_until_accepted() {
        let mut backoff = Backoff::default();
        assert_eq!(backoff.remaining(), None);
        let e = std::io::Error::other("refused");
        let mut waits = Vec::new();
        for _ in 0..7 {
            backoff.failed(1, &e);
            waits.push(backoff.remaining().unwrap().as_secs_f32().round() as u64);
        }
        assert_eq!(waits, [1, 2, 4, 8, 16, 30, 30]);
        backoff.succeeded();
        assert_eq!(backoff.remaining(), None);
        backoff.failed(1, &e);
        assert!(backoff.remaining().unwrap() <= MIN_BACKOFF);
    }

    #[test]
    fn maps_categories() {
        assert_eq!(category("msg"), Some("im.received"));
        assert_eq!(category("alarm"), None);
    }
}
