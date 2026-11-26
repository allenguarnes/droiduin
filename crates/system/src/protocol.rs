//! The wire protocol between apps and the `droiduin-system` broker: one frame per
//! `SOCK_SEQPACKET` message, file descriptors beside it as `SCM_RIGHTS`.
//!
//! A frame is a fixed [`Header`], `objects` 16-byte [`Object`] entries, then the parcel
//! bytes (`data_len` of them). Data that would make the message larger than [`INLINE_MAX`]
//! travels in a sealed memfd instead ([`FLAG_DATA_IN_FD`]), as the last descriptor of the
//! message, so a 1 MB parcel needs no socket buffer that size; the broker forwards that
//! descriptor without reading it. All integers are little-endian.
//!
//! The parcel bytes are the framework's `android.os.Parcel` layout. Binders and descriptors
//! in it are written as an index into the frame's object entries (the framework's side
//! table), so the broker never parses parcel data: it rewrites the object entries only.
//!
//! Frames from an app (the header fields each kind uses; others are zero):
//! - [`HELLO`] `uid`, data = package name, then the opener's display environment as
//!   `\0NAME=value` entries ([`DISPLAY_ENV`] names only): only from the trusted side that
//!   opened the connection, as its first frame; answered by [`WELCOME`] (`pid` = the virtual
//!   pid). The broker starts apps for this connection's activity starts with that
//!   environment, so their windows open on the caller's display.
//! - [`TRANSACT`] `handle` (0: the broker's activity manager, whose calls it reads itself),
//!   `code`, `flags`, `thread` (the sending thread), `txn` (its own
//!   id, echoed in the reply), `aux` (the broker id of the transaction this thread is
//!   handling, 0 for none: nested calls back into a waiting caller run on its thread).
//! - [`REPLY`] `txn` (the broker id of the transaction answered), `status`, data, objects.
//! - [`RELEASE`] `handle`, `code` = how many references the app drops.
//! - [`LINK_DEATH`] / [`UNLINK_DEATH`] `handle`.
//! - [`ADD_SERVICE`] `txn`, data = name, one [`BINDER`] object; [`GET_SERVICE`] `txn`, data
//!   = full name (`<package>/<name>`); [`STATS`] `txn`. Answered by [`REPLIED`].
//!
//! Frames from the broker:
//! - [`WELCOME`] `uid`, `pid` (the virtual pid the broker stamps the process's calls with:
//!   unique per broker, so `Binder.getCallingPid()` tells processes apart. It is not
//!   `Process.myPid()`, which stays the kernel's pid in the app's sandbox, as `killProcess`,
//!   `/proc/self` and native code need, and which another app's sandbox may repeat (every
//!   sandboxed app's main process is pid 2); so the framework decides permissions by uid
//!   only, and a process's calls to its own binders never cross the broker. Virtual pids
//!   start at [`FIRST_VIRTUAL_PID`], above every pid the kernel gives, so a caller's pid
//!   never equals the receiver's own `myPid()`: an app that looks its caller up among its
//!   own processes by pid (microG's package check, through `getRunningAppProcesses`) would
//!   take the other app for itself.)
//! - [`TRANSACTION`] `aux` (the target binder's cookie), `code`, `flags`, `uid`/`pid` (the
//!   caller, stamped by the broker), `thread` (the thread to run it on, 0 for any), `txn`
//!   (the broker id to reply with; 0 for one-way calls).
//! - [`REPLIED`] `txn` (the app's own id), `thread`, `status`, data, objects.
//! - [`DEAD_BINDER`] `handle`: a node the app linked to died.
//! - [`NODE_RELEASED`] `aux` (cookie), `code` (how many times the app sent it since the node
//!   was made): no other app holds the binder any more.

use std::fmt;

/// Size of [`Header`] on the wire.
pub const HEADER_LEN: usize = 56;
/// Size of one [`Object`] on the wire.
pub const OBJECT_LEN: usize = 16;
/// Largest parcel (Android's binder buffer is 1 MB per process).
pub const MAX_DATA: usize = 1 << 20;
/// Most object entries in one frame.
pub const MAX_OBJECTS: usize = 1024;
/// Most file descriptors one frame carries (`SCM_MAX_FD` is 253, one is left for the data).
pub const MAX_FDS: usize = 250;
/// Largest message sent inline; larger data goes in a memfd. Far below the default
/// `AF_UNIX` send buffer (~208 KiB), which bounds a `SOCK_SEQPACKET` message.
pub const INLINE_MAX: usize = 64 * 1024;
/// Largest message a receiver must accept.
pub const MESSAGE_MAX: usize = HEADER_LEN + MAX_OBJECTS * OBJECT_LEN + INLINE_MAX;

/// The environment a [`HELLO`] may carry: what an app started for the connection's
/// activity starts needs to reach the caller's display and session.
pub const DISPLAY_ENV: &[&str] = &[
    "WAYLAND_DISPLAY",
    "DISPLAY",
    "XAUTHORITY",
    "XDG_RUNTIME_DIR",
    "XDG_SESSION_TYPE",
    "XDG_CURRENT_DESKTOP",
    "DBUS_SESSION_BUS_ADDRESS",
];
/// Longest value of a [`DISPLAY_ENV`] entry.
pub const ENV_VALUE_MAX: usize = 4096;
/// The first virtual pid ([`WELCOME`]): one above the highest pid Linux can give
/// (`PID_MAX_LIMIT`, 2^22), whatever `kernel.pid_max` is.
pub const FIRST_VIRTUAL_PID: u32 = (1 << 22) + 1;

// Kinds, app to broker.
pub const HELLO: u16 = 1;
pub const TRANSACT: u16 = 2;
pub const REPLY: u16 = 3;
pub const RELEASE: u16 = 4;
pub const LINK_DEATH: u16 = 5;
pub const UNLINK_DEATH: u16 = 6;
pub const ADD_SERVICE: u16 = 7;
pub const GET_SERVICE: u16 = 8;
pub const STATS: u16 = 9;
// Kinds, broker to app.
pub const WELCOME: u16 = 0x81;
pub const TRANSACTION: u16 = 0x82;
pub const REPLIED: u16 = 0x83;
pub const DEAD_BINDER: u16 = 0x84;
pub const NODE_RELEASED: u16 = 0x85;

/// `IBinder.FLAG_ONEWAY`: no reply.
pub const FLAG_ONEWAY: u16 = 1;
/// The data is in the message's last descriptor (a memfd), not inline.
pub const FLAG_DATA_IN_FD: u16 = 0x100;

// Statuses (negative errno values, as Android's status_t).
pub const OK: i32 = 0;
pub const PERMISSION_DENIED: i32 = -1;
pub const NOT_FOUND: i32 = -2;
pub const TOO_LARGE: i32 = -7;
pub const BAD_HANDLE: i32 = -9;
/// A connection's cap on binders or handles is reached.
pub const NO_MEMORY: i32 = -12;
pub const ALREADY_EXISTS: i32 = -17;
pub const BAD_FRAME: i32 = -22;
pub const DEAD_OBJECT: i32 = -32;
pub const UNKNOWN_TRANSACTION: i32 = -74;

// Object kinds.
/// A binder of the sender's own; `value` is its cookie (the sender's id for it).
pub const BINDER: u32 = 1;
/// A handle in the sender's (or receiver's) handle table.
pub const HANDLE: u32 = 2;
/// A file descriptor; `value` is its index among the message's descriptors.
pub const FD: u32 = 3;

/// The fixed part of a frame. Which fields a kind uses: see the module doc.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Header {
    pub kind: u16,
    pub flags: u16,
    pub data_len: u32,
    pub objects: u16,
    pub fds: u16,
    pub code: u32,
    pub handle: u32,
    pub uid: u32,
    pub pid: u32,
    pub thread: u32,
    pub status: i32,
    pub txn: u64,
    pub aux: u64,
}

/// One object entry.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Object {
    pub kind: u32,
    pub value: u64,
}

/// Why a message is not a frame.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FrameError {
    Short,
    Length,
    TooLarge,
    Objects,
    Fds,
}

impl fmt::Display for FrameError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(match self {
            FrameError::Short => "shorter than a header",
            FrameError::Length => "length does not match the header",
            FrameError::TooLarge => "data over 1 MB",
            FrameError::Objects => "bad object entry",
            FrameError::Fds => "descriptors do not match the header",
        })
    }
}

impl std::error::Error for FrameError {}

fn u16_at(b: &[u8], at: usize) -> u16 {
    u16::from_le_bytes([b[at], b[at + 1]])
}

fn u32_at(b: &[u8], at: usize) -> u32 {
    u32::from_le_bytes(b[at..at + 4].try_into().unwrap_or_default())
}

fn u64_at(b: &[u8], at: usize) -> u64 {
    u64::from_le_bytes(b[at..at + 8].try_into().unwrap_or_default())
}

impl Header {
    /// Reads a header from the first [`HEADER_LEN`] bytes of `b`.
    pub fn decode(b: &[u8]) -> Result<Header, FrameError> {
        if b.len() < HEADER_LEN {
            return Err(FrameError::Short);
        }
        Ok(Header {
            kind: u16_at(b, 0),
            flags: u16_at(b, 2),
            data_len: u32_at(b, 4),
            objects: u16_at(b, 8),
            fds: u16_at(b, 10),
            code: u32_at(b, 12),
            handle: u32_at(b, 16),
            uid: u32_at(b, 20),
            pid: u32_at(b, 24),
            thread: u32_at(b, 28),
            status: u32_at(b, 32) as i32,
            txn: u64_at(b, 40),
            aux: u64_at(b, 48),
        })
    }

    /// Writes the header to `out`.
    pub fn encode(&self, out: &mut [u8; HEADER_LEN]) {
        out[0..2].copy_from_slice(&self.kind.to_le_bytes());
        out[2..4].copy_from_slice(&self.flags.to_le_bytes());
        out[4..8].copy_from_slice(&self.data_len.to_le_bytes());
        out[8..10].copy_from_slice(&self.objects.to_le_bytes());
        out[10..12].copy_from_slice(&self.fds.to_le_bytes());
        out[12..16].copy_from_slice(&self.code.to_le_bytes());
        out[16..20].copy_from_slice(&self.handle.to_le_bytes());
        out[20..24].copy_from_slice(&self.uid.to_le_bytes());
        out[24..28].copy_from_slice(&self.pid.to_le_bytes());
        out[28..32].copy_from_slice(&self.thread.to_le_bytes());
        out[32..36].copy_from_slice(&self.status.to_le_bytes());
        out[36..40].fill(0);
        out[40..48].copy_from_slice(&self.txn.to_le_bytes());
        out[48..56].copy_from_slice(&self.aux.to_le_bytes());
    }

    /// Descriptors a message with this header carries: its fd objects', and the data's.
    pub fn fds_attached(&self) -> usize {
        self.fds as usize + usize::from(self.flags & FLAG_DATA_IN_FD != 0)
    }
}

impl Object {
    pub fn decode(b: &[u8]) -> Object {
        Object {
            kind: u32_at(b, 0),
            value: u64_at(b, 8),
        }
    }

    pub fn encode(&self, out: &mut [u8]) {
        out[0..4].copy_from_slice(&self.kind.to_le_bytes());
        out[4..8].fill(0);
        out[8..16].copy_from_slice(&self.value.to_le_bytes());
    }
}

/// A received message, checked against its header.
#[derive(Debug)]
pub struct Frame<'a> {
    pub header: Header,
    /// The object entries, [`OBJECT_LEN`] bytes each.
    pub objects: &'a [u8],
    /// Inline data; empty when it is in a descriptor ([`FLAG_DATA_IN_FD`]).
    pub data: &'a [u8],
}

impl<'a> Frame<'a> {
    /// Checks message `b`, received with `fds` descriptors: lengths, limits, and that every
    /// object entry is a known kind and each fd entry names a descriptor of the message.
    pub fn parse(b: &'a [u8], fds: usize) -> Result<Frame<'a>, FrameError> {
        let header = Header::decode(b)?;
        let data_len = header.data_len as usize;
        let objects = header.objects as usize;
        if data_len > MAX_DATA {
            return Err(FrameError::TooLarge);
        }
        if objects > MAX_OBJECTS {
            return Err(FrameError::Objects);
        }
        if header.fds as usize > MAX_FDS || fds != header.fds_attached() {
            return Err(FrameError::Fds);
        }
        let objects_end = HEADER_LEN + objects * OBJECT_LEN;
        let inline = header.flags & FLAG_DATA_IN_FD == 0;
        let want = objects_end + if inline { data_len } else { 0 };
        if b.len() != want {
            return Err(FrameError::Length);
        }
        let frame = Frame {
            header,
            objects: &b[HEADER_LEN..objects_end],
            data: &b[objects_end..],
        };
        for o in frame.objects() {
            let ok = match o.kind {
                BINDER | HANDLE => true,
                FD => o.value < header.fds as u64,
                _ => false,
            };
            if !ok {
                return Err(FrameError::Objects);
            }
        }
        Ok(frame)
    }

    /// The object entries.
    pub fn objects(&self) -> impl Iterator<Item = Object> + '_ {
        self.objects
            .as_chunks::<OBJECT_LEN>()
            .0
            .iter()
            .map(|o| Object::decode(o))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn message(header: Header, objects: &[Object], data: &[u8]) -> Vec<u8> {
        let mut out = vec![0; HEADER_LEN];
        header.encode((&mut out[..HEADER_LEN]).try_into().unwrap());
        for o in objects {
            let at = out.len();
            out.resize(at + OBJECT_LEN, 0);
            o.encode(&mut out[at..]);
        }
        out.extend_from_slice(data);
        out
    }

    #[test]
    fn round_trips_a_header() {
        let h = Header {
            kind: TRANSACT,
            flags: FLAG_ONEWAY,
            data_len: 3,
            objects: 1,
            fds: 1,
            code: 7,
            handle: 9,
            uid: 10_001,
            pid: 4,
            thread: 2,
            status: DEAD_OBJECT,
            txn: u64::MAX - 1,
            aux: 1 << 40,
        };
        let b = message(h, &[Object { kind: FD, value: 0 }], b"abc");
        let f = Frame::parse(&b, 1).unwrap();
        assert_eq!(f.header, h);
        assert_eq!(f.data, b"abc");
        assert_eq!(
            f.objects().collect::<Vec<_>>(),
            [Object { kind: FD, value: 0 }]
        );
    }

    #[test]
    fn refuses_inconsistent_messages() {
        let h = Header {
            kind: TRANSACT,
            data_len: 4,
            ..Header::default()
        };
        let ok = message(h, &[], b"abcd");
        assert!(Frame::parse(&ok, 0).is_ok());
        assert_eq!(Frame::parse(&ok[..10], 0).unwrap_err(), FrameError::Short);
        assert_eq!(Frame::parse(&ok[..58], 0).unwrap_err(), FrameError::Length);
        assert_eq!(Frame::parse(&ok, 1).unwrap_err(), FrameError::Fds);
        let big = Header {
            data_len: MAX_DATA as u32 + 1,
            flags: FLAG_DATA_IN_FD,
            ..h
        };
        assert_eq!(
            Frame::parse(&message(big, &[], &[]), 1).unwrap_err(),
            FrameError::TooLarge
        );
        // An fd entry past the descriptors, an unknown kind.
        let bad_fd = Header {
            objects: 1,
            fds: 1,
            data_len: 0,
            ..h
        };
        let fd1 = Object { kind: FD, value: 1 };
        assert_eq!(
            Frame::parse(&message(bad_fd, &[fd1], &[]), 1).unwrap_err(),
            FrameError::Objects
        );
        let unknown = Object { kind: 9, value: 0 };
        assert_eq!(
            Frame::parse(&message(bad_fd, &[unknown], &[]), 1).unwrap_err(),
            FrameError::Objects
        );
        // Data in a descriptor: no inline bytes, one more descriptor.
        let in_fd = Header {
            flags: FLAG_DATA_IN_FD,
            data_len: 100_000,
            ..h
        };
        assert!(Frame::parse(&message(in_fd, &[], &[]), 1).is_ok());
        assert!(Frame::parse(&message(in_fd, &[], b"x"), 1).is_err());
    }

    #[test]
    fn garbage_never_panics() {
        // A small xorshift, so the test needs no dependency and runs the same each time.
        let mut x: u64 = 0x9E37_79B9_7F4A_7C15;
        let mut b = vec![0u8; 512];
        for _ in 0..20_000 {
            x ^= x << 13;
            x ^= x >> 7;
            x ^= x << 17;
            let len = (x % 512) as usize;
            for byte in &mut b[..len] {
                x ^= x << 13;
                x ^= x >> 7;
                x ^= x << 17;
                *byte = x as u8;
            }
            let _ = Frame::parse(&b[..len], (x % 4) as usize);
        }
    }
}
