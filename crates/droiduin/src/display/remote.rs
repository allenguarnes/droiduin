//! A Surface whose consumer is another process: an app parcels the `Surface` of a
//! SurfaceView in its window process to a process that draws (a browser's GPU process), as
//! Android hands over the buffer producer.
//!
//! The producing process has no buffer queue to reach, so its `Surface` is a headless
//! [`Subsurface`] with a [`Remote`]: every frame goes to the consumer in a call
//! ([`Request`], a Binder transaction made by the natives) and the answer ([`State`]) says
//! what became of it and what the consumer's surface is like now, which the producer's
//! surface follows (its size; destroyed once the consumer's is, or the consumer is gone).
//!
//! Frames:
//! - pixels (canvases, `ANativeWindow_lock`, EGL where buffers can't be shared) are drawn
//!   straight into one sealed memfd ([`Mapping`]) both processes map; the consumer copies it
//!   into its own buffer during the call, so the producer reuses it for the next frame;
//! - GPU frames are dmabufs of a small ring of slots ([`RING`]) the producer's EGL fills
//!   (`natives/egl/remote.rs`): the descriptors go over once per slot, and the consumer
//!   attaches them as they are ([`Subsurface::post_dmabuf_paced`]). A slot stays busy
//!   ([`State::busy`]) until the compositor lets go of it.
//!
//! Layers an app's native code puts under the Surface (`ASurfaceControl`) are the consumer's
//! too: the calls that change them cross as they are ([`LayerCall`], `layers.rs`).
//!
//! Pacing is the consumer's: a paced post waits there for the previous frame's callback, so
//! the producer's swap returns at the display's rate, as `dequeueBuffer` blocks on Android.
//!
//! [`Subsurface`]: super::Subsurface
//! [`Subsurface::post_dmabuf_paced`]: super::Subsurface::post_dmabuf_paced

use std::{
    ffi::CStr,
    io,
    os::fd::{AsFd, AsRawFd, BorrowedFd, FromRawFd, OwnedFd},
    ptr::NonNull,
    sync::Mutex,
};

use super::dmabuf::Picture;

/// Dmabuf slots of one producer: the frame shown, one committed but not yet taken, and one
/// to draw into.
pub const RING: usize = 3;
/// The largest frame side taken from another process, px.
pub const MAX_SIDE: i32 = 16384;

/// A shared mapping of a sealed memfd, unmapped when dropped.
pub struct Mapping {
    ptr: NonNull<u8>,
    len: usize,
}

// SAFETY: the mapping is plain memory, valid from any thread; `bytes_mut` takes `&mut`.
unsafe impl Send for Mapping {}
// SAFETY: as above: shared access only reads.
unsafe impl Sync for Mapping {}

impl Mapping {
    /// A new memfd of `len` bytes (zeroed) that can no longer change size, mapped writable.
    pub fn create(name: &CStr, len: usize) -> io::Result<(OwnedFd, Mapping)> {
        let flags = libc::MFD_CLOEXEC | libc::MFD_ALLOW_SEALING;
        // SAFETY: plain syscalls on a descriptor owned here.
        let fd = unsafe {
            let raw = libc::memfd_create(name.as_ptr(), flags);
            if raw < 0 {
                return Err(io::Error::last_os_error());
            }
            let fd = OwnedFd::from_raw_fd(raw);
            if libc::ftruncate(raw, len as libc::off_t) < 0
                || libc::fcntl(
                    raw,
                    libc::F_ADD_SEALS,
                    libc::F_SEAL_SHRINK | libc::F_SEAL_GROW,
                ) < 0
            {
                return Err(io::Error::last_os_error());
            }
            fd
        };
        let map = Mapping::map(fd.as_fd(), len, libc::PROT_READ | libc::PROT_WRITE)?;
        Ok((fd, map))
    }

    /// Maps `len` bytes of another process's memfd for reading. Refused unless the file is
    /// that long and sealed against shrinking: reading past a file its owner cut would kill
    /// this process.
    pub fn of(fd: BorrowedFd, len: usize) -> io::Result<Mapping> {
        Mapping::sealed(fd, len, libc::PROT_READ)
    }

    /// As [`Mapping::of`], writable too: memory both processes draw into.
    pub fn shared(fd: BorrowedFd, len: usize) -> io::Result<Mapping> {
        Mapping::sealed(fd, len, libc::PROT_READ | libc::PROT_WRITE)
    }

    fn sealed(fd: BorrowedFd, len: usize, prot: i32) -> io::Result<Mapping> {
        // SAFETY: `fstat` writes one `stat`; both calls fail on a bad descriptor.
        let (seals, size) = unsafe {
            let mut st: libc::stat = std::mem::zeroed();
            if libc::fstat(fd.as_raw_fd(), &mut st) != 0 {
                return Err(io::Error::last_os_error());
            }
            (libc::fcntl(fd.as_raw_fd(), libc::F_GET_SEALS), st.st_size)
        };
        if seals < 0 || seals & libc::F_SEAL_SHRINK == 0 || len == 0 || (size as u64) < len as u64 {
            return Err(io::Error::other("not a sealed memfd of the frame's size"));
        }
        Mapping::map(fd, len, prot)
    }

    fn map(fd: BorrowedFd, len: usize, prot: i32) -> io::Result<Mapping> {
        // SAFETY: a new shared mapping of an open descriptor, checked before use.
        let ptr = unsafe {
            libc::mmap(
                std::ptr::null_mut(),
                len,
                prot,
                libc::MAP_SHARED,
                fd.as_raw_fd(),
                0,
            )
        };
        match NonNull::new(ptr.cast::<u8>()) {
            Some(ptr) if ptr.as_ptr().cast() != libc::MAP_FAILED => Ok(Mapping { ptr, len }),
            _ => Err(io::Error::last_os_error()),
        }
    }

    pub fn len(&self) -> usize {
        self.len
    }

    pub fn as_ptr(&self) -> *mut u8 {
        self.ptr.as_ptr()
    }

    pub fn bytes(&self) -> &[u8] {
        // SAFETY: `len` mapped bytes, readable while the mapping lives.
        unsafe { std::slice::from_raw_parts(self.ptr.as_ptr(), self.len) }
    }

    /// The bytes of a mapping made writable ([`Mapping::create`], [`Mapping::shared`]).
    pub fn bytes_mut(&mut self) -> &mut [u8] {
        // SAFETY: `len` mapped bytes; `&mut self` makes this the only reference here.
        unsafe { std::slice::from_raw_parts_mut(self.ptr.as_ptr(), self.len) }
    }
}

impl Drop for Mapping {
    fn drop(&mut self) {
        // SAFETY: the live mapping of `len` bytes made in `map`.
        unsafe { libc::munmap(self.ptr.as_ptr().cast(), self.len) };
    }
}

/// What became of a posted frame.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Status {
    /// Committed (or, for a query, nothing was posted).
    Shown,
    /// Not shown: the surface is gone or hidden, or the frame was malformed.
    Dropped,
    /// The consumer can't show this dmabuf as it is: the producer sends pixels instead.
    Unsupported,
}

/// The consumer's answer to every call: its surface now, and the frame's fate.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct State {
    /// The buffer size producers draw at, px.
    pub size: (u32, u32),
    /// The consumer's surface exists and was not destroyed.
    pub alive: bool,
    /// The consumer's compositor takes RGB dmabufs on this surface.
    pub dmabuf: bool,
    /// The ring slots the compositor holds (bit per slot).
    pub busy: u8,
    pub status: Status,
}

impl State {
    const SIDE: i64 = 0xff_ffff;

    /// The state as the one `long` a reply carries (never negative).
    pub fn pack(&self) -> i64 {
        let status = match self.status {
            Status::Shown => 0,
            Status::Dropped => 1,
            Status::Unsupported => 2,
        };
        (self.size.0 as i64 & Self::SIDE)
            | (self.size.1 as i64 & Self::SIDE) << 24
            | (self.busy as i64) << 48
            | (self.alive as i64) << 56
            | (self.dmabuf as i64) << 57
            | status << 58
    }

    /// The state in a reply; `None` for a failed call (negative).
    pub fn unpack(v: i64) -> Option<State> {
        if v < 0 {
            return None;
        }
        Some(State {
            size: ((v & Self::SIDE) as u32, (v >> 24 & Self::SIDE) as u32),
            alive: v >> 56 & 1 != 0,
            dmabuf: v >> 57 & 1 != 0,
            busy: (v >> 48) as u8,
            status: match v >> 58 & 3 {
                0 => Status::Shown,
                1 => Status::Dropped,
                _ => Status::Unsupported,
            },
        })
    }
}

/// A call to the consumer.
pub enum Request<'a> {
    /// Asks for the state; with `wait`, once a ring slot is free or a frame time has passed.
    Query { wait: bool },
    /// The frame in the shared memory: `size` px of BGRA premultiplied rows, top first.
    /// `fd` is the memory, sent when it is new.
    Pixels {
        fd: Option<BorrowedFd<'a>>,
        size: (i32, i32),
        paced: bool,
    },
    /// The frame in ring slot `slot`; `fds` says whether the consumer has yet to get the
    /// picture's descriptors for that slot.
    Dmabuf {
        slot: usize,
        fds: bool,
        picture: &'a Picture<'a>,
        paced: bool,
    },
    /// The producer is done: the consumer drops what it kept for it.
    Detach,
}

/// Makes a call and returns the consumer's answer, `None` when it can't be reached (its
/// process is gone).
pub type Call = Box<dyn Fn(&Request) -> Option<State> + Send + Sync>;

/// Makes a call on the layers of the consumer's surface (`layers.rs`) for a client process:
/// its words and descriptors; negative when it failed.
pub type LayerCall = Box<dyn Fn(u64, &[i32], &[BorrowedFd]) -> i64 + Send + Sync>;

/// The producer's end of a Surface in another process.
pub struct Remote {
    call: Call,
    pub(super) layers: LayerCall,
    pixels: Mutex<Option<Pixels>>,
}

/// The shared memory of pixel frames.
struct Pixels {
    fd: OwnedFd,
    map: Mapping,
    size: (i32, i32),
    /// The consumer has the descriptor.
    sent: bool,
}

impl Remote {
    pub fn new(call: Call, layers: LayerCall) -> Remote {
        Remote {
            call,
            layers,
            pixels: Mutex::new(None),
        }
    }

    pub(super) fn query(&self, wait: bool) -> Option<State> {
        (self.call)(&Request::Query { wait })
    }

    /// Posts a frame of `size`: `paint` draws it into the shared memory (BGRA premultiplied
    /// rows, top first, holding the last frame of that size). `Ok(None)`: the consumer is
    /// gone.
    pub(super) fn post_pixels(
        &self,
        size: (i32, i32),
        paced: bool,
        paint: impl FnOnce(&mut [u8]),
    ) -> io::Result<Option<State>> {
        if size.0 <= 0 || size.1 <= 0 || size.0 > MAX_SIDE || size.1 > MAX_SIDE {
            return Err(io::Error::other("no frame of this size"));
        }
        let mut pixels = self.pixels.lock().unwrap_or_else(|e| e.into_inner());
        if pixels.as_ref().is_none_or(|p| p.size != size) {
            // The old memory goes first: the consumer drops its mapping with the new one.
            *pixels = None;
            let len = size.0 as usize * size.1 as usize * 4;
            let (fd, map) = Mapping::create(c"droiduin-remote-surface", len)?;
            *pixels = Some(Pixels {
                fd,
                map,
                size,
                sent: false,
            });
        }
        let p = pixels.as_mut().expect("the memory was just made");
        paint(p.map.bytes_mut());
        let state = (self.call)(&Request::Pixels {
            fd: (!p.sent).then(|| p.fd.as_fd()),
            size,
            paced,
        });
        p.sent |= state.is_some();
        Ok(state)
    }

    pub(super) fn post_dmabuf(
        &self,
        slot: usize,
        fds: bool,
        picture: &Picture,
        paced: bool,
    ) -> Option<State> {
        (self.call)(&Request::Dmabuf {
            slot,
            fds,
            picture,
            paced,
        })
    }
}

impl Drop for Remote {
    fn drop(&mut self) {
        (self.call)(&Request::Detach);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn state_survives_its_long() {
        for status in [Status::Shown, Status::Dropped, Status::Unsupported] {
            let s = State {
                size: (1920, 1080),
                alive: true,
                dmabuf: status != Status::Unsupported,
                busy: 0b101,
                status,
            };
            assert!(s.pack() >= 0);
            assert_eq!(State::unpack(s.pack()), Some(s));
        }
        assert_eq!(State::unpack(-1), None);
    }

    #[test]
    fn a_mapping_is_shared_and_sealed() {
        let (fd, mut map) = Mapping::create(c"droiduin-test", 64).unwrap();
        map.bytes_mut()[5] = 7;
        let other = Mapping::of(fd.as_fd(), 64).unwrap();
        assert_eq!(other.bytes()[5], 7);
        let mut writer = Mapping::shared(fd.as_fd(), 64).unwrap();
        writer.bytes_mut()[6] = 8;
        assert_eq!(other.bytes()[6], 8);
        // Longer than the file: refused, as is a file that could shrink.
        assert!(Mapping::of(fd.as_fd(), 65).is_err());
        let exe = std::fs::File::open("/proc/self/exe").unwrap();
        assert!(Mapping::of(exe.as_fd(), 16).is_err());
    }

    #[test]
    fn pixels_reuse_their_memory_until_the_size_changes() {
        let sent = std::sync::Arc::new(Mutex::new(Vec::new()));
        let log = sent.clone();
        let frames: Call = Box::new(move |r| {
            if let Request::Pixels { fd, size, .. } = r {
                log.lock().unwrap().push((fd.is_some(), *size));
            }
            Some(State {
                size: (4, 4),
                alive: true,
                dmabuf: false,
                busy: 0,
                status: Status::Shown,
            })
        });
        let remote = Remote::new(frames, Box::new(|_, _, _| -1));
        for size in [(4, 4), (4, 4), (8, 2)] {
            let state = remote.post_pixels(size, false, |px| {
                assert_eq!(px.len(), (size.0 * size.1 * 4) as usize);
            });
            assert!(state.unwrap().is_some());
        }
        assert!(remote.post_pixels((0, 4), false, |_| ()).is_err());
        let sent = sent.lock().unwrap();
        assert_eq!(*sent, [(true, (4, 4)), (false, (4, 4)), (true, (8, 2))]);
    }
}
