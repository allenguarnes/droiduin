//! The endpoint against a client speaking the protocol as libpulse does, over a socket pair.
//! Nothing here starts the app's audio backend: playback stays corked, and recordings are
//! silent ones (which never open PipeWire).

use std::{
    collections::VecDeque,
    io::{Read, Write},
    os::unix::net::UnixStream,
    sync::Arc,
    thread,
    time::{Duration, Instant},
};

use super::{
    COOKIE, Microphone, PlaybackAttr, serve,
    wire::{
        ChannelMap, DESCRIPTOR, Descriptor, INVALID, Reader, SampleSpec, Writer, command, error,
        format, position,
    },
};
use crate::audio::stream::{Encoding, Format};

const KEY: [u8; COOKIE] = [7; COOKIE];

struct Client {
    socket: UnixStream,
    tag: u32,
    /// Packets passed over while waiting for a reply.
    skipped: VecDeque<Packet>,
}

/// A packet from the server.
enum Packet {
    /// A reply's or error's tag and the rest of its payload.
    Reply(u32, Result<Vec<u8>, u32>),
    /// A command the server sends of itself (`REQUEST`), its payload after the tag.
    Command(u32, Vec<u8>),
    /// Audio of a stream.
    Audio(u32, Vec<u8>),
}

impl Client {
    fn new(microphone: fn() -> Microphone) -> Client {
        let (ours, theirs) = UnixStream::pair().unwrap();
        thread::spawn(move || serve(theirs, Arc::new(KEY), microphone));
        ours.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
        Client {
            socket: ours,
            tag: 0,
            skipped: VecDeque::new(),
        }
    }

    /// An authenticated client.
    fn authenticated(microphone: fn() -> Microphone) -> Client {
        let mut c = Client::new(microphone);
        let tag = c.send(command::AUTH, |w| {
            w.u32(35 | 0x8000_0000);
            w.arbitrary(&KEY);
        });
        assert_eq!(c.reply(tag).unwrap(), wire_u32(35));
        c
    }

    fn send(&mut self, cmd: u32, args: impl FnOnce(&mut Writer)) -> u32 {
        self.tag += 1;
        let mut w = Writer::command(cmd, self.tag);
        args(&mut w);
        self.socket.write_all(&w.finish()).unwrap();
        self.tag
    }

    fn packet(&mut self) -> Packet {
        if let Some(p) = self.skipped.pop_front() {
            return p;
        }
        self.read_packet()
    }

    fn read_packet(&mut self) -> Packet {
        let mut head = [0; DESCRIPTOR];
        self.socket.read_exact(&mut head).unwrap();
        let d = Descriptor::parse(&head);
        let mut payload = vec![0; d.length as usize];
        self.socket.read_exact(&mut payload).unwrap();
        if d.channel != u32::MAX {
            return Packet::Audio(d.channel, payload);
        }
        let mut r = Reader::new(&payload);
        let (cmd, tag) = (r.u32().unwrap(), r.u32().unwrap());
        let rest = payload[10..].to_vec();
        match cmd {
            command::REPLY => Packet::Reply(tag, Ok(rest)),
            command::ERROR => Packet::Reply(tag, Err(Reader::new(&rest).u32().unwrap())),
            _ => Packet::Command(cmd, rest),
        }
    }

    /// The answer to `tag`, past what the server sends of itself meanwhile.
    fn reply(&mut self, tag: u32) -> Result<Vec<u8>, u32> {
        loop {
            match self.read_packet() {
                Packet::Reply(t, answer) => {
                    assert_eq!(t, tag);
                    return answer;
                }
                other => self.skipped.push_back(other),
            }
        }
    }

    fn closed(&mut self) -> bool {
        matches!(self.socket.read(&mut [0; 1]), Ok(0))
    }
}

fn wire_u32(v: u32) -> Vec<u8> {
    let mut out = vec![b'L'];
    out.extend_from_slice(&v.to_be_bytes());
    out
}

fn signature(payload: &[u8]) -> String {
    Reader::new(payload).signature().unwrap()
}

const S16_MONO: SampleSpec = SampleSpec {
    format: format::S16LE,
    channels: 1,
    rate: 48_000,
};
const F32_STEREO: SampleSpec = SampleSpec {
    format: format::FLOAT32LE,
    channels: 2,
    rate: 48_000,
};

#[test]
fn a_wrong_cookie_is_refused_and_closes() {
    let mut c = Client::new(|| Microphone::Live);
    let tag = c.send(command::AUTH, |w| {
        w.u32(35);
        w.arbitrary(&[0; COOKIE]);
    });
    assert_eq!(c.reply(tag), Err(error::ACCESS));
    assert!(c.closed());
}

#[test]
fn nothing_before_auth() {
    let mut c = Client::new(|| Microphone::Live);
    let tag = c.send(command::GET_SERVER_INFO, |_| {});
    assert_eq!(c.reply(tag), Err(error::ACCESS));
    assert!(c.closed());
}

#[test]
fn an_old_client_is_refused() {
    let mut c = Client::new(|| Microphone::Live);
    let tag = c.send(command::AUTH, |w| {
        w.u32(21);
        w.arbitrary(&KEY);
    });
    assert_eq!(c.reply(tag), Err(error::VERSION));
}

#[test]
fn info_replies_have_libpulse_layouts() {
    let mut c = Client::authenticated(|| Microphone::Live);
    let tag = c.send(command::SET_CLIENT_NAME, |w| {
        w.proplist(&[("application.name", "Chromium")]);
    });
    assert_eq!(c.reply(tag).unwrap(), wire_u32(0));
    let tag = c.send(command::GET_SERVER_INFO, |_| {});
    let info = c.reply(tag).unwrap();
    assert_eq!(signature(&info), "ttttattLm");
    let mut r = Reader::new(&info);
    for _ in 0..4 {
        r.string().unwrap();
    }
    assert_eq!(r.sample_spec().unwrap(), F32_STEREO);
    assert_eq!(r.string().unwrap(), Some("droiduin-output"));
    assert_eq!(r.string().unwrap(), Some("droiduin-input"));

    // pa_sink_info / pa_source_info: index, name, description, spec, map, module, volume,
    // mute, monitor (index, name), latency, driver, flags, properties, configured latency,
    // base volume, state, volume steps, card, ports, active port, formats.
    let device = "LttamLv0LNUtLPUVLLLLNBf";
    let tag = c.send(command::GET_SINK_INFO_LIST, |_| {});
    assert_eq!(signature(&c.reply(tag).unwrap()), device);
    let tag = c.send(command::GET_SOURCE_INFO_LIST, |_| {});
    assert_eq!(signature(&c.reply(tag).unwrap()), device);
    let tag = c.send(command::GET_SOURCE_INFO, |w| {
        w.u32(INVALID).string(Some("@DEFAULT_SOURCE@"));
    });
    assert_eq!(signature(&c.reply(tag).unwrap()), device);
    let tag = c.send(command::GET_SINK_INFO, |w| {
        w.u32(INVALID).string(Some("alsa_output.pci"));
    });
    assert_eq!(c.reply(tag), Err(error::NOENTITY));
    let tag = c.send(command::GET_SINK_INPUT_INFO_LIST, |_| {});
    assert_eq!(c.reply(tag).unwrap(), b"");
    // Not the helper's to change.
    let tag = c.send(36, |w| {
        w.u32(0).string(None);
    });
    assert_eq!(c.reply(tag), Err(error::COMMAND));
}

/// CREATE_PLAYBACK_STREAM as libpulse sends it (version 35), corked, with `attr`.
fn create_playback(c: &mut Client, ss: SampleSpec, attr: [u32; 4]) -> u32 {
    let [maxlength, tlength, prebuf, minreq] = attr;
    c.send(command::CREATE_PLAYBACK_STREAM, |w| {
        w.sample_spec(ss)
            .channel_map(&ChannelMap::new(&[
                position::FRONT_LEFT,
                position::FRONT_RIGHT,
            ]))
            .u32(INVALID)
            .string(None)
            .u32(maxlength)
            .bool(true)
            .u32(tlength)
            .u32(prebuf)
            .u32(minreq)
            .u32(0)
            .cvolume(2, 0x1_0000);
        for _ in 0..7 {
            w.bool(false);
        }
        w.bool(false)
            .bool(true)
            .proplist(&[("media.name", "Playback")]);
        for _ in 0..7 {
            w.bool(false);
        }
        w.u8(0);
    })
}

#[test]
fn playback_asks_for_a_full_queue_and_counts_what_came() {
    let mut c = Client::authenticated(|| Microphone::Live);
    // Chromium's 10 ms buffers: tlength 3, minreq 1/2 of one (30 ms is raised to 40 ms).
    let buffer = 480 * 8;
    let tag = create_playback(
        &mut c,
        F32_STEREO,
        [INVALID, buffer * 3, INVALID, buffer / 2],
    );
    let reply = c.reply(tag).unwrap();
    assert_eq!(signature(&reply), "LLLLLLLamLt0Uf");
    let mut r = Reader::new(&reply);
    let channel = r.u32().unwrap();
    r.u32().unwrap();
    let missing = r.u32().unwrap();
    let attr: Vec<u32> = (0..4).map(|_| r.u32().unwrap()).collect();
    let tlength = 1920 * 8;
    assert_eq!(
        attr,
        [tlength * 2, tlength, tlength - buffer / 2, buffer / 2]
    );
    assert_eq!(missing, tlength);
    assert_eq!(r.sample_spec().unwrap(), F32_STEREO);

    // What was asked for, queued while corked: nothing plays, nothing more is asked for.
    c.socket
        .write_all(&Writer::memblock(channel, &vec![0; tlength as usize]))
        .unwrap();
    let latency = |c: &mut Client| {
        let tag = c.send(command::GET_PLAYBACK_LATENCY, |w| {
            w.u32(channel).timeval((1, 2));
        });
        let reply = c.reply(tag).unwrap();
        assert_eq!(signature(&reply), "UU0TTrrRR");
        reply
    };
    let reply = latency(&mut c);
    // Write index tlength, read index 0.
    assert_eq!(
        &reply[37..46],
        [&b"r"[..], &(tlength as u64).to_be_bytes()].concat()
    );
    assert_eq!(&reply[46..55], b"r\0\0\0\0\0\0\0\0");
    // A flush drops it: the write index goes back to the read index.
    let tag = c.send(command::FLUSH_PLAYBACK_STREAM, |w| {
        w.u32(channel);
    });
    c.reply(tag).unwrap();
    let reply = latency(&mut c);
    assert_eq!(&reply[37..46], b"r\0\0\0\0\0\0\0\0");
    // ... and the room is asked for again.
    loop {
        if let Packet::Command(cmd, rest) = c.packet() {
            assert_eq!(cmd, command::REQUEST);
            let mut r = Reader::new(&rest);
            assert_eq!(r.u32().unwrap(), channel);
            assert_eq!(r.u32().unwrap(), tlength);
            break;
        }
    }
    let tag = c.send(command::DELETE_RECORD_STREAM, |w| {
        w.u32(channel);
    });
    assert_eq!(c.reply(tag), Err(error::NOENTITY));
    let tag = c.send(command::DELETE_PLAYBACK_STREAM, |w| {
        w.u32(channel);
    });
    c.reply(tag).unwrap();
}

#[test]
fn unsupported_formats_are_refused() {
    let mut c = Client::authenticated(|| Microphone::Live);
    let ulaw = SampleSpec {
        format: 2,
        ..F32_STEREO
    };
    let tag = create_playback(&mut c, ulaw, [INVALID; 4]);
    assert_eq!(c.reply(tag), Err(error::NOTSUPPORTED));
}

/// CREATE_RECORD_STREAM as libpulse sends it (version 35), corked.
fn create_record(c: &mut Client, fragsize: u32) -> u32 {
    c.send(command::CREATE_RECORD_STREAM, |w| {
        w.sample_spec(S16_MONO)
            .channel_map(&ChannelMap::new(&[position::MONO]))
            .u32(INVALID)
            .string(None)
            .u32(INVALID)
            .bool(true)
            .u32(fragsize);
        for _ in 0..7 {
            w.bool(false);
        }
        w.bool(false)
            .bool(true)
            .proplist(&[("media.name", "RecordStream")])
            .u32(INVALID);
        for _ in 0..8 {
            w.bool(false);
        }
        w.u8(0);
    })
}

#[test]
fn a_private_microphone_records_paced_silence() {
    let mut c = Client::authenticated(|| Microphone::Silence);
    let fragsize = 960 * 2;
    let tag = create_record(&mut c, fragsize);
    let reply = c.reply(tag).unwrap();
    assert_eq!(signature(&reply), "LLLLamLt0Uf");
    let mut r = Reader::new(&reply);
    let channel = r.u32().unwrap();
    r.u32().unwrap();
    r.u32().unwrap();
    assert_eq!(r.u32().unwrap(), fragsize);

    let tag = c.send(command::CORK_RECORD_STREAM, |w| {
        w.u32(channel).bool(false);
    });
    c.reply(tag).unwrap();
    let started = Instant::now();
    let mut bytes = 0;
    while bytes < fragsize as usize * 10 {
        if let Packet::Audio(ch, data) = c.packet() {
            assert_eq!(ch, channel);
            assert_eq!(data.len(), fragsize as usize);
            assert!(data.iter().all(|&b| b == 0));
            bytes += data.len();
        }
    }
    // 10 blocks of 20 ms, paced as a microphone.
    assert!(
        started.elapsed() >= Duration::from_millis(170),
        "{:?}",
        started.elapsed()
    );
    let tag = c.send(command::GET_RECORD_LATENCY, |w| {
        w.u32(channel).timeval((1, 2));
    });
    assert_eq!(signature(&c.reply(tag).unwrap()), "UU1TTrr");
    let tag = c.send(command::CORK_RECORD_STREAM, |w| {
        w.u32(channel).bool(true);
    });
    c.reply(tag).unwrap();
    let tag = c.send(command::DELETE_RECORD_STREAM, |w| {
        w.u32(channel);
    });
    c.reply(tag).unwrap();
}

#[test]
fn no_record_audio_no_microphone() {
    let mut c = Client::authenticated(|| Microphone::Denied);
    let tag = create_record(&mut c, INVALID);
    assert_eq!(c.reply(tag), Err(error::ACCESS));
}

#[test]
fn playback_attributes_are_whole_frames_within_bounds() {
    let f = Format {
        encoding: Encoding::S16,
        channels: 2,
        rate: 48_000,
    };
    let ms = |n: u32| 48 * n * 4;
    // Defaults: 200 ms queued, a quarter asked at a time, prebuffered all but that.
    let d = PlaybackAttr::new(f, INVALID, INVALID, INVALID);
    assert_eq!(
        d,
        PlaybackAttr {
            maxlength: ms(400),
            tlength: ms(200),
            prebuf: ms(150),
            minreq: ms(50),
        }
    );
    // Odd byte counts round down to frames; too little or too much is bounded.
    let a = PlaybackAttr::new(f, ms(100) + 3, 7, 9_999_999);
    assert_eq!((a.tlength, a.prebuf, a.minreq), (ms(100), 4, ms(50)));
    assert_eq!(PlaybackAttr::new(f, 4, 0, 1).tlength, ms(40));
    assert_eq!(PlaybackAttr::new(f, u32::MAX - 1, 0, 1).tlength, ms(2000));
}
