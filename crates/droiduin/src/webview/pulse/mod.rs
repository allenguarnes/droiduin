//! A PulseAudio endpoint for the WebView helper's Chromium, so that pages' sound plays and
//! records through the app's own audio (`crate::audio`), as an Android WebView's does through
//! its app's AudioTrack and AudioRecord:
//!
//! - a playback stream is one of the app's ring streams (`audio::stream`, of the music type):
//!   the app's PipeWire connection, stream volumes, audio effects and "playing media" signal
//!   (`crate::playback`), as an AudioTrack's;
//! - a record stream is one of the app's captures (`audio::capture`): the real microphone
//!   only while the app's RECORD_AUDIO answer is Allow, paced silence for Allow privately,
//!   refused without RECORD_AUDIO (the [`Microphone`] callback given to [`start`] asks the
//!   app as AudioRecord does); microphone mute and the sandbox's PipeWire permissions apply as
//!   to AudioRecord.
//!
//! Chromium reaches it through the system's libpulse: the helper finds it at `PULSE_SERVER`,
//! `/proc/self/fd/<n>/pulse` where `<n>` is a descriptor of the data dir it inherits (socket
//! paths are limited to 108 bytes; Chromium's audio runs in the helper's own process), and
//! authenticates with the cookie in `PULSE_COOKIE`, random per app process, so the socket in
//! the app's data dir serves only the helper. The helper never gets another sound server.
//!
//! The server has one sink and one source and no shared memory (audio travels inline in
//! packets). It takes no device or stream controls (volume and mute requests are refused:
//! the app's own volumes apply) and sends no subscription events. Each connection is served
//! on a thread of its own; a playback stream asks for data (`REQUEST`) from a thread woken
//! whenever the audio thread takes from its ring, and a record stream sends what its capture
//! records from a thread blocked on it.

mod streams;
mod wire;

use std::{
    collections::HashMap,
    ffi::OsString,
    fs,
    io::{self, Read, Write},
    os::{
        fd::{AsRawFd, OwnedFd, RawFd},
        unix::{
            fs::OpenOptionsExt,
            net::{UnixListener, UnixStream},
        },
    },
    path::{Path, PathBuf},
    sync::{Arc, Mutex, MutexGuard},
    thread,
    time::{Duration, SystemTime, UNIX_EPOCH},
};

use streams::{Playback, PlaybackAttr, Record};
use wire::{
    COMMAND_CHANNEL, ChannelMap, DESCRIPTOR, Descriptor, FLAG_SHM_MASK, INVALID, MAX_PAYLOAD,
    Malformed, Reader, SampleSpec, VOLUME_NORM, Writer, command, error, format, position,
};

use crate::audio::stream::{Encoding, Format};

/// What a page's microphone records, from the app's RECORD_AUDIO answer.
#[derive(Clone, Copy, PartialEq, Debug)]
pub(crate) enum Microphone {
    /// The app does not hold RECORD_AUDIO.
    Denied,
    /// Paced silence (Allow privately, or no PipeWire).
    Silence,
    /// The real microphone (Allow).
    Live,
}

/// The protocol version spoken (PulseAudio 15 and later).
const VERSION: u32 = 35;
/// The oldest client version served: every field it lacks is one of a version before this.
const MIN_VERSION: u32 = 22;
const COOKIE: usize = 256;
const SINK: &str = "droiduin-output";
const SOURCE: &str = "droiduin-input";
/// How long a write to the helper may block before the connection is given up.
const WRITE_TIMEOUT: Duration = Duration::from_secs(5);

/// The endpoint, listening: what a helper needs to reach it.
pub(super) struct Endpoint {
    /// The data dir (`O_PATH`), which the helper inherits.
    dir: OwnedFd,
    cookie: PathBuf,
}

impl Endpoint {
    /// The dir, which the helper inherits, and the cookie's path.
    pub(super) fn dir_and_cookie(&self) -> io::Result<(OwnedFd, PathBuf)> {
        Ok((self.dir.try_clone()?, self.cookie.clone()))
    }
}

/// The environment for libpulse of a helper that inherits the endpoint's dir as `dir`.
pub(super) fn env(dir: RawFd, cookie: &Path) -> [(&'static str, OsString); 3] {
    [
        (
            "PULSE_SERVER",
            format!("unix:/proc/self/fd/{dir}/pulse").into(),
        ),
        ("PULSE_COOKIE", cookie.into()),
        // No host client.conf (it could name another server or other settings).
        ("PULSE_CLIENTCONFIG", "/dev/null".into()),
    ]
}

/// Listens at `<data_dir>/pulse` (replacing a previous process's socket) and serves each
/// connection on a thread of its own; `microphone` decides what record streams capture.
pub(super) fn start(data_dir: &Path, microphone: fn() -> Microphone) -> io::Result<Endpoint> {
    let dir: OwnedFd = rustix::fs::open(
        data_dir,
        rustix::fs::OFlags::PATH | rustix::fs::OFlags::DIRECTORY | rustix::fs::OFlags::CLOEXEC,
        rustix::fs::Mode::empty(),
    )?;
    let mut cookie = [0; COOKIE];
    fs::File::open("/dev/urandom")?.read_exact(&mut cookie)?;
    let cookie_path = data_dir.join("pulse-cookie");
    _ = fs::remove_file(&cookie_path);
    fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(0o600)
        .open(&cookie_path)?
        .write_all(&cookie)?;
    let socket = format!("/proc/self/fd/{}/pulse", dir.as_raw_fd());
    match fs::remove_file(&socket) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
        _ => {}
    }
    let listener = UnixListener::bind(&socket)?;
    let cookie = Arc::new(cookie);
    thread::Builder::new()
        .name("webview-pulse".into())
        .spawn(move || {
            for conn in listener.incoming() {
                let Ok(conn) = conn else { continue };
                let cookie = cookie.clone();
                let spawned = thread::Builder::new()
                    .name("webview-pulse-client".into())
                    .spawn(move || serve(conn, cookie, microphone));
                if let Err(e) = spawned {
                    eprintln!("webview: page audio: {e}");
                }
            }
        })?;
    Ok(Endpoint {
        dir,
        cookie: cookie_path,
    })
}

/// The sending half of a connection: whole packets, one at a time.
struct Out(Mutex<UnixStream>);

impl Out {
    /// False once the helper is gone (or stopped reading for [`WRITE_TIMEOUT`]).
    fn send(&self, packet: &[u8]) -> bool {
        lock(&self.0).write_all(packet).is_ok()
    }
}

fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

/// Serves one connection until it closes or breaks the protocol.
fn serve(socket: UnixStream, cookie: Arc<[u8; COOKIE]>, microphone: fn() -> Microphone) {
    let Ok(mut reader) = socket.try_clone() else {
        return;
    };
    _ = socket.set_write_timeout(Some(WRITE_TIMEOUT));
    let mut conn = Connection {
        out: Arc::new(Out(Mutex::new(socket))),
        cookie,
        microphone,
        version: 0,
        streams: HashMap::new(),
        next_channel: 0,
    };
    let mut head = [0; DESCRIPTOR];
    let mut payload = Vec::new();
    loop {
        if reader.read_exact(&mut head).is_err() {
            break;
        }
        let d = Descriptor::parse(&head);
        if d.length > MAX_PAYLOAD || d.flags & FLAG_SHM_MASK != 0 {
            break;
        }
        payload.resize(d.length as usize, 0);
        if reader.read_exact(&mut payload).is_err() {
            break;
        }
        let ok = if d.channel == COMMAND_CHANNEL {
            conn.command(&payload)
        } else {
            conn.memblock(&d, &payload)
        };
        if !ok {
            break;
        }
    }
    // Dropping the connection ends its streams.
}

/// An error code to answer with.
struct Code(u32);

impl From<Malformed> for Code {
    fn from(_: Malformed) -> Code {
        Code(error::PROTOCOL)
    }
}

type Answer = Result<Vec<u8>, Code>;

struct Connection {
    out: Arc<Out>,
    cookie: Arc<[u8; COOKIE]>,
    microphone: fn() -> Microphone,
    /// The negotiated protocol version; 0 until authenticated.
    version: u32,
    streams: HashMap<u32, Entry>,
    next_channel: u32,
}

enum Entry {
    Playback(Playback),
    Record(Record),
}

impl Connection {
    /// Answers a command packet; false to close the connection.
    fn command(&mut self, payload: &[u8]) -> bool {
        let mut r = Reader::new(payload);
        let (Ok(cmd), Ok(tag)) = (r.u32(), r.u32()) else {
            return false;
        };
        let answer = self.handle(cmd, tag, &mut r);
        // Nothing but AUTH before authentication.
        let authenticated = self.version != 0;
        let packet = answer.unwrap_or_else(|Code(code)| Writer::error(tag, code));
        self.out.send(&packet) && authenticated
    }

    fn handle(&mut self, cmd: u32, tag: u32, r: &mut Reader) -> Answer {
        use command::*;
        let ack = || Ok(Writer::reply(tag).finish());
        if cmd == AUTH {
            return self.auth(tag, r);
        }
        if self.version == 0 {
            return Err(Code(error::ACCESS));
        }
        match cmd {
            SET_CLIENT_NAME => {
                r.proplist()?;
                let mut w = Writer::reply(tag);
                w.u32(0);
                Ok(w.finish())
            }
            GET_SERVER_INFO => Ok(server_info(tag)),
            GET_SINK_INFO | GET_SOURCE_INFO => {
                let sink = cmd == GET_SINK_INFO;
                let (index, name) = (r.u32()?, r.string()?);
                if !Device::matches(sink, index, name) {
                    return Err(Code(error::NOENTITY));
                }
                let mut w = Writer::reply(tag);
                Device::fill(sink, &mut w);
                Ok(w.finish())
            }
            GET_SINK_INFO_LIST | GET_SOURCE_INFO_LIST => {
                let mut w = Writer::reply(tag);
                Device::fill(cmd == GET_SINK_INFO_LIST, &mut w);
                Ok(w.finish())
            }
            LOOKUP_SINK | LOOKUP_SOURCE => {
                if !Device::matches(cmd == LOOKUP_SINK, INVALID, r.string()?) {
                    return Err(Code(error::NOENTITY));
                }
                let mut w = Writer::reply(tag);
                w.u32(0);
                Ok(w.finish())
            }
            // Empty lists: there are no modules, cards or samples, and the helper sees no
            // other clients or streams.
            GET_MODULE_INFO_LIST
            | GET_CLIENT_INFO_LIST
            | GET_SINK_INPUT_INFO_LIST
            | GET_SOURCE_OUTPUT_INFO_LIST
            | GET_SAMPLE_INFO_LIST
            | GET_CARD_INFO_LIST => ack(),
            // Accepted; nothing changes, so no event is ever sent.
            SUBSCRIBE => {
                r.u32()?;
                ack()
            }
            CREATE_PLAYBACK_STREAM => self.create_playback(tag, r),
            CREATE_RECORD_STREAM => self.create_record(tag, r),
            DELETE_PLAYBACK_STREAM | DELETE_RECORD_STREAM => {
                let channel = r.u32()?;
                match self.streams.get(&channel) {
                    Some(Entry::Playback(_)) if cmd == DELETE_PLAYBACK_STREAM => {}
                    Some(Entry::Record(_)) if cmd == DELETE_RECORD_STREAM => {}
                    _ => return Err(Code(error::NOENTITY)),
                }
                self.streams.remove(&channel);
                ack()
            }
            CORK_PLAYBACK_STREAM
            | FLUSH_PLAYBACK_STREAM
            | TRIGGER_PLAYBACK_STREAM
            | PREBUF_PLAYBACK_STREAM
            | DRAIN_PLAYBACK_STREAM => {
                let channel = r.u32()?;
                let corked = if cmd == CORK_PLAYBACK_STREAM {
                    Some(r.bool()?)
                } else {
                    None
                };
                let Some(Entry::Playback(p)) = self.streams.get(&channel) else {
                    return Err(Code(error::NOENTITY));
                };
                match (cmd, corked) {
                    (_, Some(corked)) => p.cork(corked),
                    (FLUSH_PLAYBACK_STREAM, _) => p.flush(),
                    (TRIGGER_PLAYBACK_STREAM, _) => p.trigger(),
                    (DRAIN_PLAYBACK_STREAM, _) => p.drain(),
                    _ => {}
                }
                ack()
            }
            CORK_RECORD_STREAM | FLUSH_RECORD_STREAM => {
                let channel = r.u32()?;
                let corked = if cmd == CORK_RECORD_STREAM {
                    Some(r.bool()?)
                } else {
                    None
                };
                let Some(Entry::Record(rec)) = self.streams.get(&channel) else {
                    return Err(Code(error::NOENTITY));
                };
                // Recorded audio is sent at once: there is nothing to flush.
                if let Some(corked) = corked {
                    rec.cork(corked);
                }
                ack()
            }
            GET_PLAYBACK_LATENCY | GET_RECORD_LATENCY => {
                let (channel, sent) = (r.u32()?, r.timeval()?);
                let mut w = Writer::reply(tag);
                match (cmd, self.streams.get(&channel)) {
                    (GET_PLAYBACK_LATENCY, Some(Entry::Playback(p))) => p.latency(&mut w, sent),
                    (GET_RECORD_LATENCY, Some(Entry::Record(rec))) => rec.latency(&mut w, sent),
                    _ => return Err(Code(error::NOENTITY)),
                }
                Ok(w.finish())
            }
            // Names and properties are the client's own business here.
            SET_PLAYBACK_STREAM_NAME
            | SET_RECORD_STREAM_NAME
            | UPDATE_RECORD_STREAM_PROPLIST
            | UPDATE_PLAYBACK_STREAM_PROPLIST
            | UPDATE_CLIENT_PROPLIST
            | REMOVE_RECORD_STREAM_PROPLIST
            | REMOVE_PLAYBACK_STREAM_PROPLIST
            | REMOVE_CLIENT_PROPLIST => ack(),
            // Volumes, mutes, moves, modules, samples, ...: not the helper's to use.
            _ => Err(Code(error::COMMAND)),
        }
    }

    fn auth(&mut self, tag: u32, r: &mut Reader) -> Answer {
        let (version, cookie) = (r.u32()? & 0xffff, r.arbitrary()?);
        if cookie != &self.cookie[..] {
            return Err(Code(error::ACCESS));
        }
        if version < MIN_VERSION {
            return Err(Code(error::VERSION));
        }
        // No shared memory offered (no flags beside the version).
        self.version = version.min(VERSION);
        let mut w = Writer::reply(tag);
        w.u32(VERSION);
        Ok(w.finish())
    }

    fn channel(&mut self) -> u32 {
        while self.streams.contains_key(&self.next_channel) {
            self.next_channel = self.next_channel.wrapping_add(1) % COMMAND_CHANNEL;
        }
        self.next_channel
    }

    fn create_playback(&mut self, tag: u32, r: &mut Reader) -> Answer {
        let (ss, map) = (r.sample_spec()?, r.channel_map()?);
        let (_sink_index, _sink_name) = (r.u32()?, r.string()?);
        // The queue's size is the server's: twice its target length.
        let _maxlength = r.u32()?;
        let corked = r.bool()?;
        let (tlength, prebuf, minreq) = (r.u32()?, r.u32()?, r.u32()?);
        // The rest (sync id, volume, flags, properties, formats) changes nothing here.
        let format = stream_format(ss, &map)?;
        let attr = PlaybackAttr::new(format, tlength, prebuf, minreq);
        let channel = self.channel();
        let playback =
            Playback::start(format, attr, corked, channel, self.out.clone()).map_err(|e| {
                eprintln!("webview: page audio: {e}");
                Code(error::INVALID)
            })?;
        let mut w = Writer::reply(tag);
        w.u32(channel)
            .u32(channel)
            .u32(attr.tlength)
            .u32(attr.maxlength)
            .u32(attr.tlength)
            .u32(attr.prebuf)
            .u32(attr.minreq)
            .sample_spec(ss)
            .channel_map(&map)
            .u32(0)
            .string(Some(SINK))
            .bool(false)
            .usec(bytes_to_usec(u64::from(attr.tlength), format))
            .format_info_pcm();
        self.streams.insert(channel, Entry::Playback(playback));
        Ok(w.finish())
    }

    fn create_record(&mut self, tag: u32, r: &mut Reader) -> Answer {
        let (ss, map) = (r.sample_spec()?, r.channel_map()?);
        let (_source_index, _source_name) = (r.u32()?, r.string()?);
        let _maxlength = r.u32()?;
        let corked = r.bool()?;
        let fragsize = r.u32()?;
        // The rest (flags, properties, formats) changes nothing here.
        let format = stream_format(ss, &map)?;
        let live = match (self.microphone)() {
            Microphone::Denied => return Err(Code(error::ACCESS)),
            Microphone::Silence => false,
            Microphone::Live => true,
        };
        let fb = format.frame_bytes();
        let ms = |n: u32| (format.rate * n / 1000).max(1) as usize * fb;
        let fragsize = match fragsize {
            0 | INVALID => ms(20),
            n => (n as usize / fb * fb).clamp(ms(5), ms(200)),
        };
        let maxlength = (fragsize * 4).max(ms(200));
        let channel = self.channel();
        let record = Record::start(
            format,
            fragsize,
            maxlength,
            live,
            corked,
            channel,
            self.out.clone(),
        )
        .map_err(|e| {
            eprintln!("webview: page audio: {e}");
            Code(error::INVALID)
        })?;
        eprintln!(
            "webview: page microphone opened ({})",
            if live {
                "microphone answer Allow"
            } else {
                "silence"
            }
        );
        let mut w = Writer::reply(tag);
        w.u32(channel)
            .u32(channel)
            .u32(maxlength as u32)
            .u32(fragsize as u32)
            .sample_spec(ss)
            .channel_map(&map)
            .u32(0)
            .string(Some(SOURCE))
            .bool(false)
            .usec(bytes_to_usec(fragsize as u64, format))
            .format_info_pcm();
        self.streams.insert(channel, Entry::Record(record));
        Ok(w.finish())
    }

    /// Audio for a playback stream; false to close the connection.
    fn memblock(&mut self, d: &Descriptor, data: &[u8]) -> bool {
        match self.streams.get(&d.channel) {
            Some(Entry::Playback(p)) => {
                // libpulse writes appending (relative, offset 0); other seeks are taken as that.
                p.write(data);
                true
            }
            // A block for a stream deleted meanwhile; anything else is a broken client.
            None => true,
            Some(Entry::Record(_)) => false,
        }
    }
}

/// The stream format of `ss` and `map`: S16 or F32, 1 to 8 channels.
fn stream_format(ss: SampleSpec, map: &ChannelMap) -> Result<Format, Code> {
    let encoding = match ss.format {
        format::S16LE => Encoding::S16,
        format::FLOAT32LE => Encoding::F32,
        _ => return Err(Code(error::NOTSUPPORTED)),
    };
    if !(1..=8).contains(&ss.channels) || map.len() != ss.channels || ss.rate == 0 {
        return Err(Code(error::NOTSUPPORTED));
    }
    Ok(Format {
        encoding,
        channels: u32::from(ss.channels),
        rate: ss.rate,
    })
}

fn bytes_to_usec(bytes: u64, format: Format) -> u64 {
    bytes / format.frame_bytes() as u64 * 1_000_000 / u64::from(format.rate)
}

/// `gettimeofday`, as libpulse stamps latency requests.
fn now_timeval() -> (u32, u32) {
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default();
    (now.as_secs() as u32, now.subsec_micros())
}

/// The sink and the source.
struct Device;

impl Device {
    fn name(sink: bool) -> &'static str {
        if sink { SINK } else { SOURCE }
    }

    /// Whether index `index` or name `name` (one of them set) is the sink (or source); the
    /// default's alias too.
    fn matches(sink: bool, index: u32, name: Option<&str>) -> bool {
        match name {
            Some(name) => {
                name == Self::name(sink)
                    || name
                        == if sink {
                            "@DEFAULT_SINK@"
                        } else {
                            "@DEFAULT_SOURCE@"
                        }
            }
            None => index == 0,
        }
    }

    /// The device's `pa_sink_info` (or `pa_source_info`).
    fn fill(sink: bool, w: &mut Writer) {
        let (spec, map) = if sink {
            (SPEC, ChannelMap::new(&STEREO))
        } else {
            (MIC_SPEC, ChannelMap::new(&[position::MONO]))
        };
        let description = if sink { "Speaker" } else { "Microphone" };
        // Latency, dynamic latency.
        let flags = if sink { 0x2 | 0x80 } else { 0x2 | 0x40 };
        w.u32(0)
            .string(Some(Self::name(sink)))
            .string(Some(description))
            .sample_spec(spec)
            .channel_map(&map)
            .u32(INVALID) // owner module
            .cvolume(spec.channels, VOLUME_NORM)
            .bool(false) // muted
            .u32(INVALID) // monitor source, or the sink monitored
            .string(None)
            .usec(0) // latency
            .string(Some("droiduin")) // driver
            .u32(flags)
            .proplist(&[("device.description", description)])
            .usec(0) // configured latency
            .volume(VOLUME_NORM) // base volume
            .u32(0) // state: running
            .u32(VOLUME_NORM + 1) // volume steps
            .u32(INVALID) // card
            .u32(0) // ports
            .string(None) // active port
            .u8(1)
            .format_info_pcm();
    }
}

const STEREO: [u8; 2] = [position::FRONT_LEFT, position::FRONT_RIGHT];
/// The sink's (and the server's default) sample spec.
const SPEC: SampleSpec = SampleSpec {
    format: format::FLOAT32LE,
    channels: 2,
    rate: 48_000,
};
const MIC_SPEC: SampleSpec = SampleSpec {
    format: format::FLOAT32LE,
    channels: 1,
    rate: 48_000,
};

fn server_info(tag: u32) -> Vec<u8> {
    let mut w = Writer::reply(tag);
    w.string(Some("Droiduin"))
        .string(Some("15.0.0"))
        .string(Some("droiduin")) // user
        .string(Some("localhost")) // host
        .sample_spec(SPEC)
        .string(Some(SINK))
        .string(Some(SOURCE))
        .u32(0) // cookie
        .channel_map(&ChannelMap::new(&STEREO));
    w.finish()
}

#[cfg(test)]
mod tests;
