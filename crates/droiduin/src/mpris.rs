//! The app's active `MediaSession` as a desktop MPRIS player: the bus name
//! `org.mpris.MediaPlayer2.droiduin_<package>` with `org.mpris.MediaPlayer2` and
//! `org.mpris.MediaPlayer2.Player` at `/org/mpris/MediaPlayer2`, so shell media widgets and
//! desktop media keys see and control Android players.
//!
//! One thread per process owns its own bus connection (not the notifications', which may
//! use another bus and blocks on its server's replies). The framework hands it whole
//! [`Snapshot`]s of the session; the thread owns the name while a session is active, answers
//! property reads (`Position` is extrapolated from the last playback state, like Android
//! controllers do), emits `PropertiesChanged` and `Seeked` from the difference between
//! snapshots, and turns player method calls into [`Command`]s for the framework. The name
//! goes with the connection when the process exits.
//!
//! The desktop shell decodes the artwork file it is given. In the sandbox that is never a
//! file the app can write: the app's cached PNG is decoded and encoded again in a confined
//! process by its sandbox host, once per artwork ([`host_art`]), into the per-run dir; and a
//! `file:` art URL of the app's own is dropped.
//!
//! Spec: <https://specifications.freedesktop.org/mpris-spec/latest/>.

use std::{
    env, fs,
    io::{self, Write},
    path::{Path, PathBuf},
};

use dbus_lite::{Arg, Connection, MethodCall, PROPERTIES, Value};

use crate::{
    audio::monotonic_nanos,
    bus_thread::{BusThread, Inbox},
    desktop,
};

const PATH: &str = "/org/mpris/MediaPlayer2";
const ROOT: &str = "org.mpris.MediaPlayer2";
const PLAYER: &str = "org.mpris.MediaPlayer2.Player";
const NO_TRACK: &str = "/org/mpris/MediaPlayer2/TrackList/NoTrack";

/// `android.media.session.PlaybackState` states and actions.
const STATE_PAUSED: i32 = 2;
const STATE_PLAYING: i32 = 3;
const ACTION_STOP: i64 = 1;
const ACTION_PAUSE: i64 = 1 << 1;
const ACTION_PLAY: i64 = 1 << 2;
const ACTION_SKIP_TO_PREVIOUS: i64 = 1 << 4;
const ACTION_SKIP_TO_NEXT: i64 = 1 << 5;
const ACTION_SEEK_TO: i64 = 1 << 8;
const ACTION_PLAY_PAUSE: i64 = 1 << 9;

/// A jump of the extrapolated position larger than this is reported as `Seeked`.
const SEEK_THRESHOLD_US: i64 = 1_000_000;

/// The exported session, as the framework last described it.
#[derive(Clone, Debug, Default, PartialEq)]
pub(crate) struct Snapshot {
    pub package: String,
    pub identity: String,
    /// `PlaybackState.getState()`.
    pub state: i32,
    /// `PlaybackState.getActions()`.
    pub actions: i64,
    pub position_ms: i64,
    /// `CLOCK_MONOTONIC` milliseconds (`SystemClock.elapsedRealtime`) of `position_ms`.
    pub update_ms: i64,
    pub speed: f32,
    pub can_raise: bool,
    pub media_id: Option<String>,
    pub title: Option<String>,
    pub artist: Option<String>,
    pub album: Option<String>,
    /// Negative when unknown (live streams).
    pub duration_ms: i64,
    /// A `file:` or `http(s):` URL; replaced by the cached bitmap when there is one.
    pub art_url: Option<String>,
}

/// Artwork pixels to cache as a PNG under `dir`, numbered by `generation`.
pub(crate) struct Art {
    pub generation: i32,
    pub dir: PathBuf,
    pub width: i32,
    /// Unpremultiplied `0xAARRGGBB` rows (`Bitmap.getPixels`).
    pub argb: Vec<i32>,
}

pub(crate) enum Request {
    /// A new snapshot, with new art pixels, or the generation of the art already cached
    /// (negative: none).
    Update(Box<Snapshot>, Option<Art>, i32),
    Withdraw,
}

/// A desktop control for the session's callback: the framework's `Mpris.onCommand` names.
#[derive(Debug, PartialEq)]
pub(crate) enum Command {
    Play,
    Pause,
    PlayPause,
    Stop,
    Next,
    Previous,
    SeekTo(i64),
    Raise,
}

impl Command {
    pub(crate) fn name(&self) -> &'static str {
        match self {
            Command::Play => "Play",
            Command::Pause => "Pause",
            Command::PlayPause => "PlayPause",
            Command::Stop => "Stop",
            Command::Next => "Next",
            Command::Previous => "Previous",
            Command::SeekTo(_) => "SeekTo",
            Command::Raise => "Raise",
        }
    }
}

/// The queue into the player thread.
pub(crate) struct Player(BusThread<Request>);

impl Player {
    /// Starts the thread; it connects on its own and gives up (dropping later requests) if
    /// there is no usable bus.
    pub(crate) fn start(on_command: impl Fn(Command) + Send + 'static) -> io::Result<Player> {
        BusThread::spawn("mpris", move |inbox| run(&inbox, on_command)).map(Player)
    }

    pub(crate) fn send(&self, request: Request) {
        self.0.send(request);
    }
}

/// The connection this process may use: never the desktop's under `DROIDUIN_HOST=none`.
fn connect() -> io::Result<Connection> {
    if let Ok(address) = env::var("DROIDUIN_MPRIS_BUS") {
        return Connection::open(&address);
    }
    if env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none") {
        return Err(io::Error::other(
            "DROIDUIN_HOST=none and no DROIDUIN_MPRIS_BUS",
        ));
    }
    Connection::session()
}

/// What the thread exports.
struct Exported {
    snapshot: Snapshot,
    /// Bus name while owned.
    name: Option<String>,
    art: Option<(i32, PathBuf)>,
}

fn run(inbox: &Inbox<Request>, on_command: impl Fn(Command)) {
    let mut conn = match connect() {
        Ok(conn) => conn,
        Err(e) => {
            eprintln!("I/droiduin: media sessions are not shown on the desktop: no bus ({e})");
            return;
        }
    };
    let mut exported = Exported {
        snapshot: Snapshot::default(),
        name: None,
        art: None,
    };
    let mut active = false;
    loop {
        while let Some(request) = inbox.next() {
            let result = match request {
                Request::Update(snapshot, art, generation) => {
                    let result = update(&mut conn, &mut exported, *snapshot, art, generation);
                    active = exported.name.is_some();
                    result
                }
                Request::Withdraw => {
                    active = false;
                    withdraw(&mut conn, &mut exported)
                }
            };
            if let Err(e) = result {
                eprintln!("W/droiduin: MPRIS player not updated: {e}");
            }
        }
        match conn.drain_calls() {
            Ok(calls) => {
                for call in calls {
                    let snapshot = active.then_some(&exported.snapshot);
                    if let Err(e) = answer(&mut conn, &call, snapshot, &on_command) {
                        eprintln!("W/droiduin: MPRIS call {} not answered: {e}", call.member);
                    }
                }
            }
            Err(e) => {
                eprintln!("W/droiduin: MPRIS player stopped, the bus went away: {e}");
                return;
            }
        }
        inbox.wait(Some(&conn));
    }
}

/// The bus name of `package`'s player. Android package segments start with a letter and
/// hold only `[A-Za-z0-9_]`, so they are valid bus name elements as they are.
pub(crate) fn bus_name(package: &str) -> String {
    format!("{ROOT}.droiduin_{package}")
}

fn update(
    conn: &mut Connection,
    exported: &mut Exported,
    mut snapshot: Snapshot,
    art: Option<Art>,
    generation: i32,
) -> io::Result<()> {
    let art_result = match art {
        Some(art) => cache_art(&art).map(|path| {
            if let Some((_, old)) = exported.art.replace((art.generation, path)) {
                let _ = fs::remove_file(old);
            }
        }),
        None => {
            if generation < 0
                && let Some((_, old)) = exported.art.take()
            {
                let _ = fs::remove_file(old);
            }
            Ok(())
        }
    };
    if let Some((_, path)) = &exported.art {
        snapshot.art_url = Some(file_url(path));
    } else if crate::sandbox::host_socket().is_some()
        && snapshot
            .art_url
            .as_deref()
            .is_some_and(|u| u.starts_with("file:"))
    {
        snapshot.art_url = None;
    }
    let previous = std::mem::replace(&mut exported.snapshot, snapshot);
    let now = now_ms();
    if exported.name.is_none() {
        let name = bus_name(&exported.snapshot.package);
        conn.request_name(&name)?;
        exported.name = Some(name);
    } else {
        let next = &exported.snapshot;
        let changed = changed_properties(&previous, next);
        if !changed.is_empty() {
            let derived = Derived::of(next);
            let values = changed
                .iter()
                .map(|&name| (name, player_property(next, &derived, name, now).unwrap()))
                .collect();
            conn.emit_properties_changed(PATH, PLAYER, values, &[])?;
        }
        if previous.identity != next.identity || previous.can_raise != next.can_raise {
            conn.emit_properties_changed(
                PATH,
                ROOT,
                vec![
                    ("Identity", Arg::Str(&next.identity)),
                    ("CanRaise", Arg::Bool(next.can_raise)),
                ],
                &[],
            )?;
        }
        if track_id(&previous) == track_id(next)
            && (position_us(&previous, now) - position_us(next, now)).abs() > SEEK_THRESHOLD_US
        {
            conn.emit(
                None,
                PATH,
                PLAYER,
                "Seeked",
                &[Arg::I64(position_us(next, now))],
            )?;
        }
    }
    art_result.map_err(|e| io::Error::other(format!("artwork not cached: {e}")))
}

fn withdraw(conn: &mut Connection, exported: &mut Exported) -> io::Result<()> {
    if let Some((_, path)) = exported.art.take() {
        let _ = fs::remove_file(path);
    }
    match exported.name.take() {
        Some(name) => conn.release_name(&name),
        None => Ok(()),
    }
}

/// Writes the art as `art-<generation>.png` in its directory; in the sandbox, the file the
/// desktop gets is the host's copy of it ([`host_art`]), and this one goes.
fn cache_art(art: &Art) -> io::Result<PathBuf> {
    use skia_safe::{AlphaType, ColorType, Data, EncodedImageFormat, ImageInfo, images};
    let height = art.argb.len() as i32 / art.width.max(1);
    let info = ImageInfo::new(
        (art.width, height),
        ColorType::BGRA8888,
        AlphaType::Unpremul,
        None,
    );
    // Little-endian 0xAARRGGBB words are B, G, R, A bytes.
    let bytes: Vec<u8> = art.argb.iter().flat_map(|c| c.to_le_bytes()).collect();
    let png = images::raster_from_data(&info, Data::new_copy(&bytes), art.width as usize * 4)
        .and_then(|image| image.encode(None, EncodedImageFormat::PNG, None))
        .ok_or_else(|| io::Error::other("PNG encoding failed"))?;
    fs::create_dir_all(&art.dir)?;
    let path = art.dir.join(format!("art-{}.png", art.generation));
    fs::File::create(&path)?.write_all(png.as_bytes())?;
    if crate::sandbox::host_socket().is_none() {
        return Ok(path);
    }
    let copy = crate::sandbox::request_values(&["mpris-art", &art.generation.to_string()], false);
    let _ = fs::remove_file(&path);
    copy?
        .into_iter()
        .next()
        .map(PathBuf::from)
        .ok_or_else(|| io::Error::other("no artwork path"))
}

/// `mpris-art <generation>` of the sandbox host: the app's `art-<generation>.png` (where
/// [`cache_art`] writes it, `cache/mpris` in its data dir), decoded and encoded again in a
/// confined process (`icons::reencode`) into `mpris/` of the per-run dir `run_dir`, which
/// the app can't write, in place of the previous one. The path of that copy.
pub(crate) fn host_art(
    prefix: &prefix::Prefix,
    package: &str,
    run_dir: &Path,
    generation: &str,
) -> io::Result<PathBuf> {
    let generation: u32 = generation
        .parse()
        .map_err(|_| io::Error::other("bad artwork generation"))?;
    let data_dir = prefix.data_dir(package);
    let own = data_dir.canonicalize()?;
    let staged = data_dir.join(format!("cache/mpris/art-{generation}.png"));
    let png = crate::pinned_shortcuts::own_png(&own, &staged)
        .and_then(|png| crate::icons::reencode(&[png]))
        .and_then(|mut pngs| pngs.pop())
        .ok_or_else(|| io::Error::other("artwork is not a PNG of the app's own"))?;
    let dir = run_dir.join("mpris");
    fs::create_dir_all(&dir)?;
    for e in fs::read_dir(&dir)?.flatten() {
        let _ = fs::remove_file(e.path());
    }
    let path = dir.join(format!("art-{generation}.png"));
    fs::write(&path, png)?;
    Ok(path)
}

/// `file://` URL of an absolute path, bytes outside the unreserved set percent-encoded.
fn file_url(path: &Path) -> String {
    let mut url = String::from("file://");
    for &b in path.as_os_str().as_encoded_bytes() {
        if b.is_ascii_alphanumeric() || b"/-._~".contains(&b) {
            url.push(b as char);
        } else {
            url.push_str(&format!("%{b:02X}"));
        }
    }
    url
}

fn now_ms() -> i64 {
    monotonic_nanos() / 1_000_000
}

fn playback_status(s: &Snapshot) -> &'static str {
    match s.state {
        STATE_PAUSED => "Paused",
        // Fast-forwarding, rewinding, buffering, connecting and skipping keep playing.
        3..=6 | 8..=11 => "Playing",
        _ => "Stopped",
    }
}

fn can(s: &Snapshot, actions: i64) -> bool {
    s.actions & actions != 0
}

/// The position now, in microseconds: moving at the playback speed while playing.
fn position_us(s: &Snapshot, now_ms: i64) -> i64 {
    let mut ms = s.position_ms;
    if s.state == STATE_PLAYING {
        ms += ((now_ms - s.update_ms) as f64 * s.speed as f64) as i64;
    }
    if s.duration_ms > 0 {
        ms = ms.min(s.duration_ms);
    }
    ms.max(0) * 1000
}

/// `mpris:trackid`: an object path derived from the media id (else the title).
fn track_id(s: &Snapshot) -> String {
    match s.media_id.as_deref().or(s.title.as_deref()) {
        Some(id) => {
            // FNV-1a: stable across runs, unlike the std hasher.
            let hash = id.bytes().fold(0xcbf29ce484222325u64, |h, b| {
                (h ^ b as u64).wrapping_mul(0x100000001b3)
            });
            format!("/org/droiduin/track/{hash:016x}")
        }
        None => NO_TRACK.into(),
    }
}

fn metadata<'a>(s: &'a Snapshot, track: &'a str, artist: &'a [&'a str]) -> Arg<'a> {
    let mut entries = vec![("mpris:trackid", Arg::ObjectPath(track))];
    if s.duration_ms > 0 {
        entries.push(("mpris:length", Arg::I64(s.duration_ms * 1000)));
    }
    if let Some(url) = &s.art_url {
        entries.push(("mpris:artUrl", Arg::Str(url)));
    }
    if let Some(title) = &s.title {
        entries.push(("xesam:title", Arg::Str(title)));
    }
    if !artist.is_empty() {
        entries.push(("xesam:artist", Arg::StrArray(artist)));
    }
    if let Some(album) = &s.album {
        entries.push(("xesam:album", Arg::Str(album)));
    }
    Arg::Dict(entries)
}

const PLAYER_PROPERTIES: [&str; 13] = [
    "PlaybackStatus",
    "Rate",
    "Metadata",
    "Volume",
    "Position",
    "MinimumRate",
    "MaximumRate",
    "CanGoNext",
    "CanGoPrevious",
    "CanPlay",
    "CanPause",
    "CanSeek",
    "CanControl",
];

/// Values derived from a snapshot that its properties borrow.
struct Derived<'a> {
    track: String,
    artist: Vec<&'a str>,
}

impl<'a> Derived<'a> {
    fn of(s: &'a Snapshot) -> Self {
        Derived {
            track: track_id(s),
            artist: s.artist.iter().map(String::as_str).collect(),
        }
    }
}

/// A `Player` property, or `None` for an unknown name.
fn player_property<'a>(
    s: &'a Snapshot,
    d: &'a Derived<'a>,
    name: &str,
    now: i64,
) -> Option<Arg<'a>> {
    Some(match name {
        "PlaybackStatus" => Arg::Str(playback_status(s)),
        "Rate" => Arg::F64(if s.speed > 0.0 { s.speed as f64 } else { 1.0 }),
        "Metadata" => metadata(s, &d.track, &d.artist),
        "Volume" | "MinimumRate" | "MaximumRate" => Arg::F64(1.0),
        "Position" => Arg::I64(position_us(s, now)),
        "CanGoNext" => Arg::Bool(can(s, ACTION_SKIP_TO_NEXT)),
        "CanGoPrevious" => Arg::Bool(can(s, ACTION_SKIP_TO_PREVIOUS)),
        "CanPlay" => Arg::Bool(can(s, ACTION_PLAY | ACTION_PLAY_PAUSE)),
        "CanPause" => Arg::Bool(can(s, ACTION_PAUSE | ACTION_PLAY_PAUSE)),
        "CanSeek" => Arg::Bool(can(s, ACTION_SEEK_TO)),
        "CanControl" => Arg::Bool(true),
        _ => return None,
    })
}

const ROOT_PROPERTIES: [&str; 7] = [
    "CanQuit",
    "CanRaise",
    "HasTrackList",
    "Identity",
    "DesktopEntry",
    "SupportedUriSchemes",
    "SupportedMimeTypes",
];

fn root_property<'a>(s: &'a Snapshot, name: &str, entry: &'a str) -> Option<Arg<'a>> {
    Some(match name {
        "CanQuit" | "HasTrackList" => Arg::Bool(false),
        "CanRaise" => Arg::Bool(s.can_raise),
        "Identity" => Arg::Str(&s.identity),
        "DesktopEntry" => Arg::Str(entry),
        "SupportedUriSchemes" | "SupportedMimeTypes" => Arg::StrArray(&[]),
        _ => return None,
    })
}

/// `Player` properties whose emitted value differs between two snapshots (`Position` is
/// never emitted; `Seeked` covers jumps).
fn changed_properties(old: &Snapshot, new: &Snapshot) -> Vec<&'static str> {
    let mut changed = Vec::new();
    if playback_status(old) != playback_status(new) {
        changed.push("PlaybackStatus");
    }
    if old.speed != new.speed {
        changed.push("Rate");
    }
    if (
        &old.media_id,
        &old.title,
        &old.artist,
        &old.album,
        old.duration_ms,
        &old.art_url,
    ) != (
        &new.media_id,
        &new.title,
        &new.artist,
        &new.album,
        new.duration_ms,
        &new.art_url,
    ) {
        changed.push("Metadata");
    }
    for (name, actions) in [
        ("CanGoNext", ACTION_SKIP_TO_NEXT),
        ("CanGoPrevious", ACTION_SKIP_TO_PREVIOUS),
        ("CanPlay", ACTION_PLAY | ACTION_PLAY_PAUSE),
        ("CanPause", ACTION_PAUSE | ACTION_PLAY_PAUSE),
        ("CanSeek", ACTION_SEEK_TO),
    ] {
        if can(old, actions) != can(new, actions) {
            changed.push(name);
        }
    }
    changed
}

/// The command a `Player`/root method call asks for, if the session allows it. `Err` names
/// an unknown method.
fn command(s: &Snapshot, call: &MethodCall, now: i64) -> Result<Option<Command>, ()> {
    let int = |i: usize| match call.body.get(i) {
        Some(Value::Int(v)) => Some(*v),
        _ => None,
    };
    let allowed = |ok: bool, c: Command| Ok(ok.then_some(c));
    match (call.interface.as_deref(), call.member.as_str()) {
        (Some(ROOT) | None, "Raise") => allowed(s.can_raise, Command::Raise),
        (Some(ROOT) | None, "Quit") => Ok(None),
        (Some(PLAYER) | None, member) => match member {
            "Play" => allowed(can(s, ACTION_PLAY | ACTION_PLAY_PAUSE), Command::Play),
            "Pause" => allowed(can(s, ACTION_PAUSE | ACTION_PLAY_PAUSE), Command::Pause),
            "PlayPause" => allowed(
                can(s, ACTION_PLAY | ACTION_PAUSE | ACTION_PLAY_PAUSE),
                Command::PlayPause,
            ),
            "Stop" => allowed(can(s, ACTION_STOP), Command::Stop),
            "Next" => allowed(can(s, ACTION_SKIP_TO_NEXT), Command::Next),
            "Previous" => allowed(can(s, ACTION_SKIP_TO_PREVIOUS), Command::Previous),
            "Seek" => {
                let Some(offset) = int(0) else { return Err(()) };
                let target = position_us(s, now) + offset;
                if s.duration_ms > 0 && target > s.duration_ms * 1000 {
                    return allowed(can(s, ACTION_SKIP_TO_NEXT), Command::Next);
                }
                allowed(
                    can(s, ACTION_SEEK_TO),
                    Command::SeekTo(target.max(0) / 1000),
                )
            }
            "SetPosition" => {
                let (Some(Value::Str(track)), Some(position)) = (call.body.first(), int(1)) else {
                    return Err(());
                };
                let valid = *track == track_id(s)
                    && position >= 0
                    && (s.duration_ms <= 0 || position <= s.duration_ms * 1000);
                allowed(
                    valid && can(s, ACTION_SEEK_TO),
                    Command::SeekTo(position / 1000),
                )
            }
            _ => Err(()),
        },
        _ => Err(()),
    }
}

const INTROSPECTION: &str = r#"<!DOCTYPE node PUBLIC "-//freedesktop//DTD D-BUS Object Introspection 1.0//EN" "http://www.freedesktop.org/standards/dbus/1.0/introspect.dtd">
<node>
 <interface name="org.freedesktop.DBus.Introspectable"><method name="Introspect"><arg type="s" direction="out"/></method></interface>
 <interface name="org.freedesktop.DBus.Peer"><method name="Ping"/></interface>
 <interface name="org.freedesktop.DBus.Properties">
  <method name="Get"><arg type="s" direction="in"/><arg type="s" direction="in"/><arg type="v" direction="out"/></method>
  <method name="GetAll"><arg type="s" direction="in"/><arg type="a{sv}" direction="out"/></method>
  <method name="Set"><arg type="s" direction="in"/><arg type="s" direction="in"/><arg type="v" direction="in"/></method>
  <signal name="PropertiesChanged"><arg type="s"/><arg type="a{sv}"/><arg type="as"/></signal>
 </interface>
 <interface name="org.mpris.MediaPlayer2">
  <method name="Raise"/><method name="Quit"/>
  <property name="CanQuit" type="b" access="read"/><property name="CanRaise" type="b" access="read"/>
  <property name="HasTrackList" type="b" access="read"/><property name="Identity" type="s" access="read"/>
  <property name="DesktopEntry" type="s" access="read"/>
  <property name="SupportedUriSchemes" type="as" access="read"/><property name="SupportedMimeTypes" type="as" access="read"/>
 </interface>
 <interface name="org.mpris.MediaPlayer2.Player">
  <method name="Next"/><method name="Previous"/><method name="Pause"/><method name="PlayPause"/>
  <method name="Stop"/><method name="Play"/>
  <method name="Seek"><arg type="x" direction="in"/></method>
  <method name="SetPosition"><arg type="o" direction="in"/><arg type="x" direction="in"/></method>
  <method name="OpenUri"><arg type="s" direction="in"/></method>
  <signal name="Seeked"><arg type="x"/></signal>
  <property name="PlaybackStatus" type="s" access="read"/><property name="Rate" type="d" access="readwrite"/>
  <property name="Metadata" type="a{sv}" access="read"/><property name="Volume" type="d" access="readwrite"/>
  <property name="Position" type="x" access="read"/>
  <property name="MinimumRate" type="d" access="read"/><property name="MaximumRate" type="d" access="read"/>
  <property name="CanGoNext" type="b" access="read"/><property name="CanGoPrevious" type="b" access="read"/>
  <property name="CanPlay" type="b" access="read"/><property name="CanPause" type="b" access="read"/>
  <property name="CanSeek" type="b" access="read"/><property name="CanControl" type="b" access="read"/>
 </interface>
</node>"#;

const UNKNOWN_METHOD: &str = "org.freedesktop.DBus.Error.UnknownMethod";

/// Answers one incoming call; `snapshot` is `None` while no session is exported.
fn answer(
    conn: &mut Connection,
    call: &MethodCall,
    snapshot: Option<&Snapshot>,
    on_command: &impl Fn(Command),
) -> io::Result<()> {
    if call.path.as_deref() != Some(PATH) {
        return conn.reply_error(
            call,
            "org.freedesktop.DBus.Error.UnknownObject",
            "no such object",
        );
    }
    match (call.interface.as_deref(), call.member.as_str()) {
        (Some("org.freedesktop.DBus.Introspectable"), "Introspect") => {
            return conn.reply(call, &[Arg::Str(INTROSPECTION)]);
        }
        (Some("org.freedesktop.DBus.Peer"), "Ping") => return conn.reply(call, &[]),
        _ => {}
    }
    let Some(s) = snapshot else {
        return conn.reply_error(
            call,
            "org.freedesktop.DBus.Error.UnknownObject",
            "no active media session",
        );
    };
    let now = now_ms();
    if call.interface.as_deref() == Some(PROPERTIES) {
        return properties(conn, call, s, now);
    }
    if call.member == "OpenUri" {
        return conn.reply_error(
            call,
            "org.freedesktop.DBus.Error.NotSupported",
            "no supported URI schemes",
        );
    }
    match command(s, call, now) {
        Ok(c) => {
            if let Some(c) = c {
                on_command(c);
            }
            conn.reply(call, &[])
        }
        Err(()) => conn.reply_error(call, UNKNOWN_METHOD, &format!("no method {}", call.member)),
    }
}

fn properties(conn: &mut Connection, call: &MethodCall, s: &Snapshot, now: i64) -> io::Result<()> {
    let string = |i: usize| match call.body.get(i) {
        Some(Value::Str(v)) => v.as_str(),
        _ => "",
    };
    let (interface, name) = (string(0), string(1));
    let entry = desktop::app_id(&s.package);
    let derived = Derived::of(s);
    let property = |name: &str| match interface {
        ROOT => root_property(s, name, &entry),
        PLAYER => player_property(s, &derived, name, now),
        _ => None,
    };
    match call.member.as_str() {
        "Get" => match property(name) {
            Some(value) => conn.reply(call, &[Arg::Variant(Box::new(value))]),
            None => conn.reply_error(
                call,
                "org.freedesktop.DBus.Error.UnknownProperty",
                &format!("no property {interface}.{name}"),
            ),
        },
        "GetAll" => {
            let names: &[&str] = match interface {
                ROOT => &ROOT_PROPERTIES,
                PLAYER => &PLAYER_PROPERTIES,
                _ => &[],
            };
            let values = names.iter().map(|&n| (n, property(n).unwrap())).collect();
            conn.reply(call, &[Arg::Dict(values)])
        }
        // Rate and Volume are writable in the spec; the session decides both, so writes
        // are ignored.
        "Set" if interface == PLAYER && matches!(name, "Rate" | "Volume") => conn.reply(call, &[]),
        "Set" => conn.reply_error(
            call,
            "org.freedesktop.DBus.Error.PropertyReadOnly",
            &format!("{interface}.{name} is read-only"),
        ),
        _ => conn.reply_error(call, UNKNOWN_METHOD, &format!("no method {}", call.member)),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn playing() -> Snapshot {
        Snapshot {
            package: "org.example.radio".into(),
            identity: "Radio".into(),
            state: STATE_PLAYING,
            actions: ACTION_PLAY_PAUSE | ACTION_SKIP_TO_NEXT | ACTION_SEEK_TO,
            position_ms: 10_000,
            update_ms: 1_000,
            speed: 1.0,
            media_id: Some("station-1".into()),
            title: Some("Song".into()),
            duration_ms: 60_000,
            ..Snapshot::default()
        }
    }

    fn call(member: &str, body: Vec<Value>) -> MethodCall {
        MethodCall {
            serial: 1,
            sender: None,
            path: Some(PATH.into()),
            interface: Some(PLAYER.into()),
            member: member.into(),
            body,
            fds: Vec::new(),
        }
    }

    #[test]
    fn maps_states_and_actions() {
        let mut s = playing();
        assert_eq!(playback_status(&s), "Playing");
        s.state = STATE_PAUSED;
        assert_eq!(playback_status(&s), "Paused");
        s.state = 7; // error
        assert_eq!(playback_status(&s), "Stopped");
        assert!(can(&s, ACTION_PAUSE | ACTION_PLAY_PAUSE));
        assert!(!can(&s, ACTION_SKIP_TO_PREVIOUS));
    }

    #[test]
    fn extrapolates_position_while_playing() {
        let mut s = playing();
        assert_eq!(position_us(&s, 3_000), 12_000_000);
        s.speed = 2.0;
        assert_eq!(position_us(&s, 3_000), 14_000_000);
        assert_eq!(
            position_us(&s, 100_000),
            60_000_000,
            "clamped to the length"
        );
        s.state = STATE_PAUSED;
        assert_eq!(position_us(&s, 3_000), 10_000_000);
    }

    #[test]
    fn maps_player_calls_to_commands() {
        let s = playing();
        let at = |c: &MethodCall| command(&s, c, 1_000);
        assert_eq!(at(&call("PlayPause", vec![])), Ok(Some(Command::PlayPause)));
        assert_eq!(at(&call("Next", vec![])), Ok(Some(Command::Next)));
        assert_eq!(at(&call("Previous", vec![])), Ok(None), "not allowed");
        assert_eq!(at(&call("Stop", vec![])), Ok(None), "not allowed");
        assert_eq!(
            at(&call("Seek", vec![Value::Int(5_000_000)])),
            Ok(Some(Command::SeekTo(15_000)))
        );
        assert_eq!(
            at(&call("Seek", vec![Value::Int(-60_000_000)])),
            Ok(Some(Command::SeekTo(0)))
        );
        assert_eq!(
            at(&call("Seek", vec![Value::Int(90_000_000)])),
            Ok(Some(Command::Next)),
            "past the end skips"
        );
        let track = Value::Str(track_id(&s));
        assert_eq!(
            at(&call("SetPosition", vec![track, Value::Int(2_000_000)])),
            Ok(Some(Command::SeekTo(2_000)))
        );
        assert_eq!(
            at(&call(
                "SetPosition",
                vec![Value::Str(NO_TRACK.into()), Value::Int(2_000_000)]
            )),
            Ok(None),
            "stale track"
        );
        assert_eq!(at(&call("Bogus", vec![])), Err(()));
    }

    #[test]
    fn reports_changed_properties() {
        let old = playing();
        let mut new = old.clone();
        assert!(changed_properties(&old, &new).is_empty());
        new.position_ms = 20_000;
        assert!(
            changed_properties(&old, &new).is_empty(),
            "position is not emitted"
        );
        new.state = STATE_PAUSED;
        new.title = Some("Other".into());
        new.actions |= ACTION_SKIP_TO_PREVIOUS;
        assert_eq!(
            changed_properties(&old, &new),
            ["PlaybackStatus", "Metadata", "CanGoPrevious"]
        );
    }

    #[test]
    fn names_tracks_and_files() {
        let s = playing();
        assert!(track_id(&s).starts_with("/org/droiduin/track/"));
        assert_eq!(track_id(&s), track_id(&s.clone()));
        assert_eq!(track_id(&Snapshot::default()), NO_TRACK);
        assert_eq!(
            bus_name("org.y20k.transistor"),
            "org.mpris.MediaPlayer2.droiduin_org.y20k.transistor"
        );
        assert_eq!(
            file_url(Path::new("/a b/art-1.png")),
            "file:///a%20b/art-1.png"
        );
    }
}
