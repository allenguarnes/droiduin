//! The PulseAudio native protocol's wire format, as far as the WebView's endpoint (`super`)
//! speaks it: packets and tag structs.
//!
//! A packet is a 20-byte descriptor (big-endian `u32`s: payload length, channel, seek offset
//! high and low halves, flags) and its payload. On channel [`COMMAND_CHANNEL`] the payload is
//! a tag struct whose first two values are the command and its tag (the client's sequence
//! number, echoed in the reply); on any other channel it is audio of that stream (a
//! memblock), the low byte of the flags its seek mode. A tag struct is a sequence of values,
//! each a one-byte type tag followed by its big-endian data.
//!
//! Reference: PipeWire's `module-protocol-pulse` (`message.c`, `defs.h`, `commands.h`), an
//! independent server of the same protocol.

/// Bytes in a packet descriptor.
pub(super) const DESCRIPTOR: usize = 20;
/// The channel of command packets.
pub(super) const COMMAND_CHANNEL: u32 = u32::MAX;
/// The largest payload accepted; libpulse sends audio in blocks of at most 64 KiB.
pub(super) const MAX_PAYLOAD: u32 = 1 << 22;
/// Descriptor flags of memblocks in shared memory (never offered, so never accepted).
pub(super) const FLAG_SHM_MASK: u32 = 0xff00_0000;
/// The "no index" value of indices and the "server's choice" value of buffer attributes.
pub(super) const INVALID: u32 = u32::MAX;
/// `pa_volume_t` of full volume.
pub(super) const VOLUME_NORM: u32 = 0x1_0000;

/// Commands (`pa_command_t`).
pub(super) mod command {
    pub(in super::super) const ERROR: u32 = 0;
    pub(in super::super) const REPLY: u32 = 2;
    pub(in super::super) const CREATE_PLAYBACK_STREAM: u32 = 3;
    pub(in super::super) const DELETE_PLAYBACK_STREAM: u32 = 4;
    pub(in super::super) const CREATE_RECORD_STREAM: u32 = 5;
    pub(in super::super) const DELETE_RECORD_STREAM: u32 = 6;
    pub(in super::super) const AUTH: u32 = 8;
    pub(in super::super) const SET_CLIENT_NAME: u32 = 9;
    pub(in super::super) const LOOKUP_SINK: u32 = 10;
    pub(in super::super) const LOOKUP_SOURCE: u32 = 11;
    pub(in super::super) const DRAIN_PLAYBACK_STREAM: u32 = 12;
    pub(in super::super) const GET_PLAYBACK_LATENCY: u32 = 14;
    pub(in super::super) const GET_SERVER_INFO: u32 = 20;
    pub(in super::super) const GET_SINK_INFO: u32 = 21;
    pub(in super::super) const GET_SINK_INFO_LIST: u32 = 22;
    pub(in super::super) const GET_SOURCE_INFO: u32 = 23;
    pub(in super::super) const GET_SOURCE_INFO_LIST: u32 = 24;
    pub(in super::super) const GET_MODULE_INFO_LIST: u32 = 26;
    pub(in super::super) const GET_CLIENT_INFO_LIST: u32 = 28;
    pub(in super::super) const GET_SINK_INPUT_INFO_LIST: u32 = 30;
    pub(in super::super) const GET_SOURCE_OUTPUT_INFO_LIST: u32 = 32;
    pub(in super::super) const GET_SAMPLE_INFO_LIST: u32 = 34;
    pub(in super::super) const SUBSCRIBE: u32 = 35;
    pub(in super::super) const CORK_PLAYBACK_STREAM: u32 = 41;
    pub(in super::super) const FLUSH_PLAYBACK_STREAM: u32 = 42;
    pub(in super::super) const TRIGGER_PLAYBACK_STREAM: u32 = 43;
    pub(in super::super) const SET_PLAYBACK_STREAM_NAME: u32 = 46;
    pub(in super::super) const SET_RECORD_STREAM_NAME: u32 = 47;
    pub(in super::super) const GET_RECORD_LATENCY: u32 = 57;
    pub(in super::super) const CORK_RECORD_STREAM: u32 = 58;
    pub(in super::super) const FLUSH_RECORD_STREAM: u32 = 59;
    pub(in super::super) const PREBUF_PLAYBACK_STREAM: u32 = 60;
    pub(in super::super) const REQUEST: u32 = 61;
    pub(in super::super) const UPDATE_RECORD_STREAM_PROPLIST: u32 = 80;
    pub(in super::super) const UPDATE_PLAYBACK_STREAM_PROPLIST: u32 = 81;
    pub(in super::super) const UPDATE_CLIENT_PROPLIST: u32 = 82;
    pub(in super::super) const REMOVE_RECORD_STREAM_PROPLIST: u32 = 83;
    pub(in super::super) const REMOVE_PLAYBACK_STREAM_PROPLIST: u32 = 84;
    pub(in super::super) const REMOVE_CLIENT_PROPLIST: u32 = 85;
    pub(in super::super) const GET_CARD_INFO_LIST: u32 = 89;
}

/// Error codes (`pa_error_code_t`).
pub(super) mod error {
    pub(in super::super) const ACCESS: u32 = 1;
    pub(in super::super) const COMMAND: u32 = 2;
    pub(in super::super) const INVALID: u32 = 3;
    pub(in super::super) const NOENTITY: u32 = 5;
    pub(in super::super) const PROTOCOL: u32 = 7;
    pub(in super::super) const VERSION: u32 = 17;
    pub(in super::super) const NOTSUPPORTED: u32 = 19;
}

/// Sample formats (`pa_sample_format_t`) the endpoint takes.
pub(super) mod format {
    pub(in super::super) const S16LE: u8 = 3;
    pub(in super::super) const FLOAT32LE: u8 = 5;
}

/// Channel positions (`pa_channel_position_t`).
pub(super) mod position {
    pub(in super::super) const MONO: u8 = 0;
    pub(in super::super) const FRONT_LEFT: u8 = 1;
    pub(in super::super) const FRONT_RIGHT: u8 = 2;
}

/// Type tags.
mod tag {
    pub(super) const STRING: u8 = b't';
    pub(super) const STRING_NULL: u8 = b'N';
    pub(super) const U32: u8 = b'L';
    pub(super) const U8: u8 = b'B';
    pub(super) const U64: u8 = b'R';
    pub(super) const S64: u8 = b'r';
    pub(super) const SAMPLE_SPEC: u8 = b'a';
    pub(super) const ARBITRARY: u8 = b'x';
    pub(super) const TRUE: u8 = b'1';
    pub(super) const FALSE: u8 = b'0';
    pub(super) const TIMEVAL: u8 = b'T';
    pub(super) const USEC: u8 = b'U';
    pub(super) const CHANNEL_MAP: u8 = b'm';
    pub(super) const CVOLUME: u8 = b'v';
    pub(super) const PROPLIST: u8 = b'P';
    pub(super) const VOLUME: u8 = b'V';
    pub(super) const FORMAT_INFO: u8 = b'f';
}

/// `pa_encoding_t` of PCM.
const ENCODING_PCM: u8 = 1;
/// Most channels a sample spec or channel map has.
const CHANNELS_MAX: usize = 32;

/// A packet descriptor.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Descriptor {
    pub(super) length: u32,
    pub(super) channel: u32,
    pub(super) offset: i64,
    pub(super) flags: u32,
}

impl Descriptor {
    pub(super) fn parse(bytes: &[u8; DESCRIPTOR]) -> Descriptor {
        let word = |i: usize| u32::from_be_bytes(bytes[i * 4..i * 4 + 4].try_into().unwrap());
        Descriptor {
            length: word(0),
            channel: word(1),
            offset: ((u64::from(word(2)) << 32) | u64::from(word(3))) as i64,
            flags: word(4),
        }
    }
}

/// A sample spec (`pa_sample_spec`).
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct SampleSpec {
    pub(super) format: u8,
    pub(super) channels: u8,
    pub(super) rate: u32,
}

/// A channel map (`pa_channel_map`): its positions.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct ChannelMap {
    len: u8,
    positions: [u8; CHANNELS_MAX],
}

impl ChannelMap {
    pub(super) fn new(positions: &[u8]) -> ChannelMap {
        let mut map = ChannelMap {
            len: positions.len().min(CHANNELS_MAX) as u8,
            positions: [0; CHANNELS_MAX],
        };
        map.positions[..map.len as usize].copy_from_slice(&positions[..map.len as usize]);
        map
    }

    pub(super) fn len(&self) -> u8 {
        self.len
    }

    fn positions(&self) -> &[u8] {
        &self.positions[..self.len as usize]
    }
}

/// The payload ended early or held a value of another type than expected.
#[derive(Debug, PartialEq)]
pub(super) struct Malformed;

/// Reads a tag struct.
pub(super) struct Reader<'a> {
    data: &'a [u8],
    at: usize,
}

impl<'a> Reader<'a> {
    pub(super) fn new(data: &'a [u8]) -> Reader<'a> {
        Reader { data, at: 0 }
    }

    fn take(&mut self, n: usize) -> Result<&'a [u8], Malformed> {
        let end = self.at.checked_add(n).ok_or(Malformed)?;
        let bytes = self.data.get(self.at..end).ok_or(Malformed)?;
        self.at = end;
        Ok(bytes)
    }

    fn byte(&mut self) -> Result<u8, Malformed> {
        Ok(self.take(1)?[0])
    }

    fn be32(&mut self) -> Result<u32, Malformed> {
        Ok(u32::from_be_bytes(self.take(4)?.try_into().unwrap()))
    }

    fn expect(&mut self, want: u8) -> Result<(), Malformed> {
        if self.byte()? == want {
            Ok(())
        } else {
            Err(Malformed)
        }
    }

    pub(super) fn u32(&mut self) -> Result<u32, Malformed> {
        self.expect(tag::U32)?;
        self.be32()
    }

    pub(super) fn bool(&mut self) -> Result<bool, Malformed> {
        match self.byte()? {
            tag::TRUE => Ok(true),
            tag::FALSE => Ok(false),
            _ => Err(Malformed),
        }
    }

    /// A string, or `None` for the null string.
    pub(super) fn string(&mut self) -> Result<Option<&'a str>, Malformed> {
        match self.byte()? {
            tag::STRING_NULL => Ok(None),
            tag::STRING => {
                let rest = &self.data[self.at..];
                let len = rest.iter().position(|&b| b == 0).ok_or(Malformed)?;
                let s = std::str::from_utf8(&rest[..len]).map_err(|_| Malformed)?;
                self.at += len + 1;
                Ok(Some(s))
            }
            _ => Err(Malformed),
        }
    }

    pub(super) fn arbitrary(&mut self) -> Result<&'a [u8], Malformed> {
        self.expect(tag::ARBITRARY)?;
        let len = self.be32()? as usize;
        self.take(len)
    }

    pub(super) fn sample_spec(&mut self) -> Result<SampleSpec, Malformed> {
        self.expect(tag::SAMPLE_SPEC)?;
        Ok(SampleSpec {
            format: self.byte()?,
            channels: self.byte()?,
            rate: self.be32()?,
        })
    }

    pub(super) fn channel_map(&mut self) -> Result<ChannelMap, Malformed> {
        self.expect(tag::CHANNEL_MAP)?;
        let len = self.byte()? as usize;
        if len > CHANNELS_MAX {
            return Err(Malformed);
        }
        Ok(ChannelMap::new(self.take(len)?))
    }

    /// Skips a property list.
    pub(super) fn proplist(&mut self) -> Result<(), Malformed> {
        self.expect(tag::PROPLIST)?;
        while self.string()?.is_some() {
            let len = self.u32()?;
            if self.arbitrary()?.len() != len as usize {
                return Err(Malformed);
            }
        }
        Ok(())
    }

    /// A `struct timeval`: seconds and microseconds.
    pub(super) fn timeval(&mut self) -> Result<(u32, u32), Malformed> {
        self.expect(tag::TIMEVAL)?;
        Ok((self.be32()?, self.be32()?))
    }

    /// The type tags of the rest, one character each (a format info's inner values and a
    /// property list's entries folded into its own): the layout a reply must have for
    /// libpulse to parse it.
    #[cfg(test)]
    pub(super) fn signature(&mut self) -> Result<String, Malformed> {
        let mut out = String::new();
        while self.at < self.data.len() {
            let t = self.data[self.at];
            match t {
                tag::STRING | tag::STRING_NULL => drop(self.string()?),
                tag::U32 => drop(self.u32()?),
                tag::VOLUME => drop(self.take(5)?),
                tag::U8 => drop(self.take(2)?),
                tag::U64 | tag::S64 | tag::USEC | tag::TIMEVAL => drop(self.take(9)?),
                tag::SAMPLE_SPEC => drop(self.sample_spec()?),
                tag::ARBITRARY => drop(self.arbitrary()?),
                tag::TRUE | tag::FALSE => drop(self.bool()?),
                tag::CHANNEL_MAP => drop(self.channel_map()?),
                tag::CVOLUME => {
                    self.at += 1;
                    let len = self.byte()? as usize;
                    self.take(len * 4)?;
                }
                tag::PROPLIST => self.proplist()?,
                tag::FORMAT_INFO => {
                    self.at += 1;
                    self.take(2)?;
                    self.proplist()?;
                }
                _ => return Err(Malformed),
            }
            out.push(t as char);
        }
        Ok(out)
    }
}

/// Builds one packet.
pub(super) struct Writer {
    buf: Vec<u8>,
}

impl Writer {
    /// A command packet: `command` with `tag`.
    pub(super) fn command(command: u32, tag: u32) -> Writer {
        let mut buf = Vec::with_capacity(128);
        buf.resize(DESCRIPTOR, 0);
        let mut w = Writer { buf };
        w.u32(command).u32(tag);
        w
    }

    /// The reply to the command with `tag`.
    pub(super) fn reply(tag: u32) -> Writer {
        Writer::command(command::REPLY, tag)
    }

    /// The error reply to the command with `tag`.
    pub(super) fn error(tag: u32, code: u32) -> Vec<u8> {
        let mut w = Writer::command(command::ERROR, tag);
        w.u32(code);
        w.finish()
    }

    /// A memblock of audio on stream `channel` (relative seek, offset 0).
    pub(super) fn memblock(channel: u32, data: &[u8]) -> Vec<u8> {
        let mut buf = Vec::with_capacity(DESCRIPTOR + data.len());
        buf.extend_from_slice(&(data.len() as u32).to_be_bytes());
        buf.extend_from_slice(&channel.to_be_bytes());
        buf.extend_from_slice(&[0; 12]);
        buf.extend_from_slice(data);
        buf
    }

    /// The packet, its descriptor filled in.
    pub(super) fn finish(mut self) -> Vec<u8> {
        let length = (self.buf.len() - DESCRIPTOR) as u32;
        self.buf[..4].copy_from_slice(&length.to_be_bytes());
        self.buf[4..8].copy_from_slice(&COMMAND_CHANNEL.to_be_bytes());
        self.buf
    }

    fn be32(&mut self, v: u32) {
        self.buf.extend_from_slice(&v.to_be_bytes());
    }

    pub(super) fn u32(&mut self, v: u32) -> &mut Writer {
        self.buf.push(tag::U32);
        self.be32(v);
        self
    }

    pub(super) fn u8(&mut self, v: u8) -> &mut Writer {
        self.buf.extend_from_slice(&[tag::U8, v]);
        self
    }

    pub(super) fn u64(&mut self, v: u64) -> &mut Writer {
        self.buf.push(tag::U64);
        self.buf.extend_from_slice(&v.to_be_bytes());
        self
    }

    pub(super) fn s64(&mut self, v: i64) -> &mut Writer {
        self.buf.push(tag::S64);
        self.buf.extend_from_slice(&v.to_be_bytes());
        self
    }

    pub(super) fn usec(&mut self, v: u64) -> &mut Writer {
        self.buf.push(tag::USEC);
        self.buf.extend_from_slice(&v.to_be_bytes());
        self
    }

    pub(super) fn bool(&mut self, v: bool) -> &mut Writer {
        self.buf.push(if v { tag::TRUE } else { tag::FALSE });
        self
    }

    pub(super) fn string(&mut self, v: Option<&str>) -> &mut Writer {
        match v {
            Some(s) => {
                self.buf.push(tag::STRING);
                self.buf.extend_from_slice(s.as_bytes());
                self.buf.push(0);
            }
            None => self.buf.push(tag::STRING_NULL),
        }
        self
    }

    pub(super) fn sample_spec(&mut self, ss: SampleSpec) -> &mut Writer {
        self.buf
            .extend_from_slice(&[tag::SAMPLE_SPEC, ss.format, ss.channels]);
        self.be32(ss.rate);
        self
    }

    pub(super) fn channel_map(&mut self, map: &ChannelMap) -> &mut Writer {
        self.buf.extend_from_slice(&[tag::CHANNEL_MAP, map.len]);
        self.buf.extend_from_slice(map.positions());
        self
    }

    /// The same `volume` on each of `channels`.
    pub(super) fn cvolume(&mut self, channels: u8, volume: u32) -> &mut Writer {
        self.buf.extend_from_slice(&[tag::CVOLUME, channels]);
        for _ in 0..channels {
            self.be32(volume);
        }
        self
    }

    pub(super) fn volume(&mut self, v: u32) -> &mut Writer {
        self.buf.push(tag::VOLUME);
        self.be32(v);
        self
    }

    /// A property list of string values.
    pub(super) fn proplist(&mut self, props: &[(&str, &str)]) -> &mut Writer {
        self.buf.push(tag::PROPLIST);
        for (key, value) in props {
            self.string(Some(key));
            // Values are NUL-terminated strings.
            let len = value.len() as u32 + 1;
            self.u32(len);
            self.buf.push(tag::ARBITRARY);
            self.be32(len);
            self.buf.extend_from_slice(value.as_bytes());
            self.buf.push(0);
        }
        self.string(None)
    }

    /// A format info of PCM with no properties.
    pub(super) fn format_info_pcm(&mut self) -> &mut Writer {
        self.buf.push(tag::FORMAT_INFO);
        self.u8(ENCODING_PCM).proplist(&[])
    }

    /// Bytes as they are (only clients send these: AUTH's cookie).
    #[cfg(test)]
    pub(super) fn arbitrary(&mut self, data: &[u8]) -> &mut Writer {
        self.buf.push(tag::ARBITRARY);
        self.be32(data.len() as u32);
        self.buf.extend_from_slice(data);
        self
    }

    pub(super) fn timeval(&mut self, (sec, usec): (u32, u32)) -> &mut Writer {
        self.buf.push(tag::TIMEVAL);
        self.be32(sec);
        self.be32(usec);
        self
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The payload of a packet `w` builds, checking its descriptor.
    fn payload(packet: &[u8]) -> &[u8] {
        let d = Descriptor::parse(packet[..DESCRIPTOR].try_into().unwrap());
        assert_eq!(d.channel, COMMAND_CHANNEL);
        assert_eq!(d.length as usize, packet.len() - DESCRIPTOR);
        &packet[DESCRIPTOR..]
    }

    #[test]
    fn values_read_back_as_written() {
        let map = ChannelMap::new(&[position::FRONT_LEFT, position::FRONT_RIGHT]);
        let ss = SampleSpec {
            format: format::FLOAT32LE,
            channels: 2,
            rate: 48_000,
        };
        let mut w = Writer::reply(7);
        w.string(Some("droiduin"))
            .string(None)
            .sample_spec(ss)
            .channel_map(&map)
            .cvolume(2, VOLUME_NORM)
            .bool(true)
            .bool(false)
            .proplist(&[("media.name", "x"), ("a", "")])
            .timeval((5, 6))
            .u32(42);
        let packet = w.finish();
        let mut r = Reader::new(payload(&packet));
        assert_eq!(r.u32(), Ok(command::REPLY));
        assert_eq!(r.u32(), Ok(7));
        assert_eq!(r.string(), Ok(Some("droiduin")));
        assert_eq!(r.string(), Ok(None));
        assert_eq!(r.sample_spec(), Ok(ss));
        assert_eq!(r.channel_map(), Ok(map));
        assert_eq!(r.take(10), Ok(&b"v\x02\0\x01\0\0\0\x01\0\0"[..]));
        assert_eq!(r.bool(), Ok(true));
        assert_eq!(r.bool(), Ok(false));
        assert_eq!(r.proplist(), Ok(()));
        assert_eq!(r.timeval(), Ok((5, 6)));
        assert_eq!(r.u32(), Ok(42));
        assert_eq!(r.u32(), Err(Malformed));
    }

    #[test]
    fn exact_bytes_of_tags() {
        // What libpulse's tagstruct expects, byte for byte.
        let mut w = Writer::command(command::REQUEST, INVALID);
        w.u32(3)
            .u64(1)
            .s64(-1)
            .usec(2)
            .volume(VOLUME_NORM)
            .format_info_pcm();
        let packet = w.finish();
        assert_eq!(
            payload(&packet),
            [
                &b"L\0\0\0\x3d"[..],
                b"L\xff\xff\xff\xff",
                b"L\0\0\0\x03",
                b"R\0\0\0\0\0\0\0\x01",
                b"r\xff\xff\xff\xff\xff\xff\xff\xff",
                b"U\0\0\0\0\0\0\0\x02",
                b"V\0\x01\0\0",
                b"fB\x01PN",
            ]
            .concat()
        );
        let block = Writer::memblock(4, b"abcd");
        let d = Descriptor::parse(block[..DESCRIPTOR].try_into().unwrap());
        assert_eq!(
            d,
            Descriptor {
                length: 4,
                channel: 4,
                offset: 0,
                flags: 0
            }
        );
        assert_eq!(&block[DESCRIPTOR..], b"abcd");
    }

    #[test]
    fn malformed_payloads_are_errors_not_panics() {
        for bad in [
            &b"t\x61"[..],                       // unterminated string
            b"x\0\0\0\x09abc",                   // arbitrary longer than the payload
            b"m\x40",                            // more channels than a map has
            b"P\x74k\0L\0\0\0\x05x\0\0\0\x02ab", // proplist value length mismatch
            b"L\0\0",                            // short u32
        ] {
            let mut r = Reader::new(bad);
            let got = match bad[0] {
                b't' => r.string().map(drop),
                b'x' => r.arbitrary().map(drop),
                b'm' => r.channel_map().map(drop),
                b'P' => r.proplist(),
                _ => r.u32().map(drop),
            };
            assert_eq!(got, Err(Malformed), "{bad:?}");
        }
    }
}
