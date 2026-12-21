//! GPU pictures on a subsurface without a copy: a decoded video frame's dmabufs become a
//! `wl_buffer` (`zwp_linux_dmabuf_v1`) that [`Subsurface::post_dmabuf`] attaches, and the
//! compositor converts and scales the Y'CbCr picture itself.
//!
//! - What the compositor takes is asked once per process ([`globals`]): the format and
//!   modifier pairs of `zwp_linux_dmabuf_v1` (bound at version 3, the last that lists them
//!   in events), and the Y'CbCr matrices of `wp_color_representation_manager_v1` where it
//!   has one. Nothing is bound before the first picture is posted.
//! - Colour ([`Globals::tag`]): the picture's matrix and range are set on the surface
//!   through `wp_color_representation_surface_v1`. Without that protocol a compositor
//!   converts with what its GPU API defaults to, by convention BT.601 limited range, so only
//!   such pictures are posted there; any other goes the caller's converting path, which is
//!   exact.
//! - Buffers ([`Buffers`]): a decoder reuses a pool of pictures, so the `wl_buffer` made for
//!   one is kept and found again by the dmabuf's inode (a dmabuf has one of its own, and
//!   the compositor's import keeps it alive, so it is never another's while cached). A new
//!   layout is first made with the `create` request, whose refusal is an event, not the
//!   protocol error `create_immed` may bring.
//! - A picture stays with its owner ([`Hold`]) until the compositor releases its buffer:
//!   the decoder must not decode into memory that is on screen.
//!
//! - RGB frames ([`is_rgb`]) go the same way, with no matrix to tell: those a producer in
//!   another process renders into a ring of dmabufs (`remote.rs`).
//!
//! Spec: linux-dmabuf-v1.xml, color-representation-v1.xml.
//!
//! [`Subsurface::post_dmabuf`]: super::Subsurface::post_dmabuf

use std::{
    ffi::c_void,
    os::fd::{BorrowedFd, OwnedFd, RawFd},
    sync::OnceLock,
};

use smithay_client_toolkit::reexports::protocols::wp::{
    color_representation::v1::client::{
        wp_color_representation_manager_v1::{self, WpColorRepresentationManagerV1},
        wp_color_representation_surface_v1::{Coefficients, Range, WpColorRepresentationSurfaceV1},
    },
    linux_dmabuf::zv1::client::{
        zwp_linux_buffer_params_v1::{Flags, ZwpLinuxBufferParamsV1},
        zwp_linux_dmabuf_v1::{self, ZwpLinuxDmabufV1},
    },
};
use wayland_client::{
    Connection, Dispatch, Proxy, QueueHandle, WEnum,
    globals::{GlobalListContents, registry_queue_init},
    protocol::{wl_buffer::WlBuffer, wl_registry::WlRegistry, wl_surface::WlSurface},
};

use super::reader;

/// The `zwp_linux_dmabuf_v1` version bound: the last whose `modifier` events list what the
/// compositor takes (later ones describe it in a shared-memory table instead).
const DMABUF_VERSION: u32 = 3;
/// `wl_buffer`s kept per surface: a decoder's pool (its reference pictures, those in the
/// app's hands and those on screen) is smaller.
const CACHE: usize = 32;
/// The most planes a picture has here (NV12 and P010 have two; an RGB frame one, or more
/// with a modifier that adds planes).
pub const PLANES: usize = 4;
/// DRM formats of 8-bit RGB frames (`drm_fourcc.h`): R, G, B, A bytes in memory, and the
/// same without alpha.
pub const ABGR8888: u32 = u32::from_le_bytes(*b"AB24");
pub const XBGR8888: u32 = u32::from_le_bytes(*b"XB24");

/// Whether DRM `format` is one of the RGB formats posted here.
pub fn is_rgb(format: u32) -> bool {
    matches!(format, ABGR8888 | XBGR8888)
}

/// MediaFormat's `COLOR_STANDARD_*` and `COLOR_RANGE_*` values this module tells apart.
const STANDARD_BT709: i32 = 1;
const STANDARD_BT601_625_UNADJUSTED: i32 = 3;
const STANDARD_BT2020: i32 = 6;
const STANDARD_BT2020_CONSTANT: i32 = 7;
const STANDARD_FILM: i32 = 9;
const RANGE_FULL: i32 = 1;

/// One plane of a [`Picture`]: where its rows are in which dmabuf.
#[derive(Clone, Copy, Debug)]
pub struct Plane {
    pub fd: RawFd,
    pub offset: u32,
    pub stride: u32,
}

/// A picture in dmabufs: DRM format and modifier, size, planes in order. The file
/// descriptors are the caller's, open for the call.
#[derive(Clone, Copy, Debug)]
pub struct Picture<'a> {
    pub format: u32,
    pub modifier: u64,
    pub size: (i32, i32),
    pub planes: &'a [Plane],
    /// MediaFormat `color-standard` and `color-range` of the picture (0: unspecified, which
    /// is BT.601 limited range as for the converting path).
    pub standard: i32,
    pub range: i32,
}

/// Owns what a posted picture's memory belongs to (a decoder's frame), until the compositor
/// lets go of it.
pub struct Hold {
    ptr: *mut c_void,
    free: unsafe fn(*mut c_void),
}

// SAFETY: per `Hold::new`, the owner may be freed from any thread.
unsafe impl Send for Hold {}

impl Hold {
    /// # Safety
    /// `free(ptr)` releases the owner, exactly once, from any thread.
    pub unsafe fn new(ptr: *mut c_void, free: unsafe fn(*mut c_void)) -> Hold {
        Hold { ptr, free }
    }

    /// Owns nothing: the picture's descriptors keep its memory.
    pub fn none() -> Hold {
        unsafe fn nothing(_: *mut c_void) {}
        // SAFETY: there is nothing to free.
        unsafe { Hold::new(std::ptr::null_mut(), nothing) }
    }

    /// The owner, still held.
    pub fn ptr(&self) -> *mut c_void {
        self.ptr
    }

    /// Gives the owner back unreleased.
    pub fn into_raw(self) -> *mut c_void {
        let ptr = self.ptr;
        std::mem::forget(self);
        ptr
    }
}

impl Drop for Hold {
    fn drop(&mut self) {
        // SAFETY: the contract of `Hold::new`; this is the one release.
        unsafe { (self.free)(self.ptr) };
    }
}

/// What became of a posted picture.
pub enum Posted {
    /// Committed; the hold is released when the compositor releases the buffer.
    Shown,
    /// The surface is gone; the picture was dropped.
    Dropped,
    /// This surface can't show the picture as it is, and why: the caller converts it.
    Unsupported(Hold, &'static str),
}

/// How a picture's colour reaches the compositor.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(super) enum Tag {
    /// Set on the surface.
    Set(Coefficients, Range),
    /// Nothing to set it with: the picture is what compositors assume.
    Assumed,
}

/// The Y'CbCr matrix and range of MediaFormat `standard` and `range`, as the converting path
/// picks them (`ffmpeg::to_bgra::Matrix::for_color`).
fn matrix(standard: i32, range: i32) -> (Coefficients, Range) {
    let coefficients = match standard {
        STANDARD_BT709 | STANDARD_BT601_625_UNADJUSTED => Coefficients::Bt709,
        STANDARD_BT2020 | STANDARD_BT2020_CONSTANT | STANDARD_FILM => Coefficients::Bt2020,
        _ => Coefficients::Bt601,
    };
    let range = if range == RANGE_FULL {
        Range::Full
    } else {
        Range::Limited
    };
    (coefficients, range)
}

/// What the compositor takes, asked once.
pub(super) struct Globals {
    dmabuf: ZwpLinuxDmabufV1,
    /// (DRM format, modifier) pairs.
    formats: Vec<(u32, u64)>,
    color: Option<WpColorRepresentationManagerV1>,
    /// (coefficients, range) pairs the compositor converts.
    matrices: Vec<(u32, u32)>,
}

impl Globals {
    pub(super) fn takes(&self, format: u32, modifier: u64) -> bool {
        self.formats.contains(&(format, modifier))
    }

    /// Whether `format` is taken with any modifier.
    pub(super) fn takes_format(&self, format: u32) -> bool {
        self.formats.iter().any(|&(f, _)| f == format)
    }

    /// How to tell the compositor the colour of a picture of MediaFormat `standard` and
    /// `range`; `None` when it would show other colours.
    pub(super) fn tag(&self, standard: i32, range: i32) -> Option<Tag> {
        tag(self.color.is_some(), &self.matrices, standard, range)
    }

    pub(super) fn params<D>(&self, qh: &QueueHandle<D>) -> ZwpLinuxBufferParamsV1
    where
        D: Dispatch<ZwpLinuxBufferParamsV1, ()> + 'static,
    {
        self.dmabuf.create_params(qh, ())
    }
}

fn tag(protocol: bool, matrices: &[(u32, u32)], standard: i32, range: i32) -> Option<Tag> {
    let (c, r) = matrix(standard, range);
    if protocol {
        return matrices
            .contains(&(c as u32, r as u32))
            .then_some(Tag::Set(c, r));
    }
    ((c, r) == (Coefficients::Bt601, Range::Limited)).then_some(Tag::Assumed)
}

/// Collects the globals' answers on a queue of its own.
#[derive(Default)]
struct Asked {
    formats: Vec<(u32, u64)>,
    matrices: Vec<(u32, u32)>,
}

impl Dispatch<WlRegistry, GlobalListContents> for Asked {
    fn event(
        _: &mut Asked,
        _: &WlRegistry,
        _: <WlRegistry as Proxy>::Event,
        _: &GlobalListContents,
        _: &Connection,
        _: &QueueHandle<Asked>,
    ) {
    }
}

impl Dispatch<ZwpLinuxDmabufV1, ()> for Asked {
    fn event(
        state: &mut Asked,
        _: &ZwpLinuxDmabufV1,
        event: zwp_linux_dmabuf_v1::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Asked>,
    ) {
        if let zwp_linux_dmabuf_v1::Event::Modifier {
            format,
            modifier_hi,
            modifier_lo,
        } = event
        {
            state.formats.push((
                format,
                u64::from(modifier_hi) << 32 | u64::from(modifier_lo),
            ));
        }
    }
}

impl Dispatch<WpColorRepresentationManagerV1, ()> for Asked {
    fn event(
        state: &mut Asked,
        _: &WpColorRepresentationManagerV1,
        event: wp_color_representation_manager_v1::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Asked>,
    ) {
        if let wp_color_representation_manager_v1::Event::SupportedCoefficientsAndRanges {
            coefficients: WEnum::Value(c),
            range: WEnum::Value(r),
        } = event
        {
            state.matrices.push((c as u32, r as u32));
        }
    }
}

/// What the compositor of `conn` (the process's one display connection) takes; `None` when
/// it has no `zwp_linux_dmabuf_v1` that lists formats. The first call asks, with two round
/// trips from the calling thread; `wake` is the display's wake fd (the reads here may queue
/// events for the main thread).
pub(super) fn globals(conn: &Connection, wake: &OwnedFd) -> Option<&'static Globals> {
    static GLOBALS: OnceLock<Option<Globals>> = OnceLock::new();
    GLOBALS
        .get_or_init(|| {
            let found = ask(conn);
            reader::signal(wake);
            found
        })
        .as_ref()
}

fn ask(conn: &Connection) -> Option<Globals> {
    let (list, mut queue) = registry_queue_init::<Asked>(conn).ok()?;
    let qh = queue.handle();
    let dmabuf: ZwpLinuxDmabufV1 = list.bind(&qh, DMABUF_VERSION..=DMABUF_VERSION, ()).ok()?;
    let color: Option<WpColorRepresentationManagerV1> = list.bind(&qh, 1..=1, ()).ok();
    let mut asked = Asked::default();
    queue.roundtrip(&mut asked).ok()?;
    Some(Globals {
        dmabuf,
        formats: asked.formats,
        color,
        matrices: asked.matrices,
    })
}

/// Which memory a `wl_buffer` was made for: the planes' dmabufs by inode, and their layout.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) struct Key {
    format: u32,
    modifier: u64,
    size: (i32, i32),
    planes: [(u64, u32, u32); PLANES],
}

impl Key {
    /// `None` for a picture this module doesn't post (no plane or more than [`PLANES`], a
    /// closed descriptor).
    pub(crate) fn of(picture: &Picture) -> Option<Key> {
        let count = picture.planes.len();
        if count == 0 || count > PLANES || picture.size.0 <= 0 || picture.size.1 <= 0 {
            return None;
        }
        let mut planes = [(0, 0, 0); PLANES];
        for (slot, p) in planes.iter_mut().zip(picture.planes) {
            // SAFETY: `fstat` writes one `stat`, zeroed here, and fails on a bad descriptor.
            let inode = unsafe {
                let mut st: libc::stat = std::mem::zeroed();
                if libc::fstat(p.fd, &mut st) != 0 {
                    return None;
                }
                st.st_ino
            };
            *slot = (inode, p.offset, p.stride);
        }
        Some(Key {
            format: picture.format,
            modifier: picture.modifier,
            size: picture.size,
            planes,
        })
    }
}

/// User data of the `wl_buffer`s made here.
pub(super) struct Dma;

/// The reply to a `create` request.
#[derive(Default)]
pub(super) enum Making {
    #[default]
    Idle,
    Waiting,
    Made(WlBuffer),
    Failed,
}

struct Entry {
    key: Key,
    buffer: WlBuffer,
    /// The compositor holds it.
    busy: bool,
    /// The owner of the picture last posted with it, until released.
    hold: Option<Hold>,
    /// When it was last posted ([`Buffers::tick`]).
    used: u64,
    /// Of an older picture size: destroyed once released.
    stale: bool,
}

/// A subsurface's dmabuf state, under its lock.
#[derive(Default)]
pub(super) struct Buffers {
    entries: Vec<Entry>,
    pub(super) making: Making,
    tick: u64,
    /// The compositor refused a buffer it had advertised: not asked again for this surface.
    pub(super) refused: bool,
    /// The surface's colour object and what was last set on it.
    color: Option<(WpColorRepresentationSurfaceV1, Option<Tag>)>,
}

impl Buffers {
    pub(super) fn is_waiting(&self) -> bool {
        matches!(self.making, Making::Waiting)
    }

    /// The reply to the pending `create`; a buffer nobody waits for any more is destroyed.
    pub(super) fn made(&mut self, buffer: Option<WlBuffer>) {
        match (self.is_waiting(), buffer) {
            (true, Some(b)) => self.making = Making::Made(b),
            (true, None) => self.making = Making::Failed,
            (false, Some(b)) => b.destroy(),
            (false, None) => {}
        }
    }

    /// The compositor let go of `buffer`: its picture's owner gets it back.
    pub(super) fn released(&mut self, buffer: &WlBuffer) {
        let Some(i) = self.entries.iter().position(|e| e.buffer == *buffer) else {
            return;
        };
        let e = &mut self.entries[i];
        e.busy = false;
        e.hold = None;
        if e.stale {
            self.entries.swap_remove(i).buffer.destroy();
        }
    }

    /// The buffer made for `key`, if kept.
    pub(super) fn find(&self, key: &Key) -> Option<usize> {
        self.entries.iter().position(|e| !e.stale && e.key == *key)
    }

    /// Keeps `buffer` for `key`, making room first: buffers of another picture size go (a
    /// new stream, or a resolution change), then the one unused longest. `None` (the buffer
    /// destroyed) when all are on screen.
    pub(super) fn keep(&mut self, key: Key, buffer: WlBuffer) -> Option<usize> {
        if self.entries.capacity() == 0 {
            self.entries.reserve_exact(CACHE);
        }
        let mut i = 0;
        while i < self.entries.len() {
            let e = &mut self.entries[i];
            if e.key.size == key.size || e.stale {
                i += 1;
            } else if e.busy {
                e.stale = true;
                i += 1;
            } else {
                self.entries.swap_remove(i).buffer.destroy();
            }
        }
        if self.entries.len() >= CACHE {
            let oldest = (0..self.entries.len())
                .filter(|&i| !self.entries[i].busy)
                .min_by_key(|&i| self.entries[i].used);
            let Some(oldest) = oldest else {
                buffer.destroy();
                return None;
            };
            self.entries.swap_remove(oldest).buffer.destroy();
        }
        self.entries.push(Entry {
            key,
            buffer,
            busy: false,
            hold: None,
            used: 0,
            stale: false,
        });
        Some(self.entries.len() - 1)
    }

    pub(super) fn buffer(&self, i: usize) -> &WlBuffer {
        &self.entries[i].buffer
    }

    /// Entry `i` was committed with the picture `hold` owns.
    pub(super) fn posted(&mut self, i: usize, hold: Hold) {
        self.tick += 1;
        let e = &mut self.entries[i];
        e.busy = true;
        e.hold = Some(hold);
        e.used = self.tick;
    }

    /// Sets `tag` on `surface` for its next commit, if it changed.
    pub(super) fn set_color<D>(
        &mut self,
        globals: &Globals,
        surface: &WlSurface,
        qh: &QueueHandle<D>,
        tag: Tag,
    ) where
        D: Dispatch<WpColorRepresentationSurfaceV1, ()> + 'static,
    {
        let (Tag::Set(c, r), Some(manager)) = (tag, &globals.color) else {
            self.unset_color();
            return;
        };
        let (object, sent) = self
            .color
            .get_or_insert_with(|| (manager.get_surface(surface, qh, ()), None));
        if *sent != Some(tag) {
            object.set_coefficients_and_range(c, r);
            *sent = Some(tag);
        }
    }

    fn unset_color(&mut self) {
        if let Some((object, _)) = self.color.take() {
            object.destroy();
        }
    }

    /// Whether a buffer is free to post again (or none was made yet).
    pub(super) fn has_idle(&self) -> bool {
        self.entries.is_empty() || self.entries.iter().any(|e| !e.busy)
    }

    /// The number of the last post.
    pub(super) fn tick(&self) -> u64 {
        self.tick
    }

    /// Whether the compositor let go of every buffer last posted before post `tick`.
    pub(super) fn released_before(&self, tick: u64) -> bool {
        self.entries.iter().all(|e| !e.busy || e.used >= tick)
    }

    /// Whether anything of a dmabuf picture is left on the surface's state.
    pub(super) fn is_empty(&self) -> bool {
        self.entries.is_empty() && self.color.is_none()
    }

    /// The surface shows something else from now on (RGB pixels, on which a Y'CbCr matrix is
    /// a protocol error), or goes: the buffers go, and the pictures back to their owners.
    pub(super) fn leave(&mut self) {
        for e in self.entries.drain(..) {
            e.buffer.destroy();
        }
        self.making = Making::Idle;
        self.unset_color();
    }
}

/// Sends `picture`'s planes on `params` and asks for its buffer; the reply comes as an
/// event ([`Buffers::made`]).
pub(super) fn request(params: &ZwpLinuxBufferParamsV1, picture: &Picture) {
    for (i, p) in picture.planes.iter().enumerate() {
        // SAFETY: the caller's descriptor, open for this call; the request duplicates it.
        let fd = unsafe { BorrowedFd::borrow_raw(p.fd) };
        params.add(
            fd,
            i as u32,
            p.offset,
            p.stride,
            (picture.modifier >> 32) as u32,
            picture.modifier as u32,
        );
    }
    params.create(
        picture.size.0,
        picture.size.1,
        picture.format,
        Flags::empty(),
    );
}

#[cfg(test)]
mod tests {
    use super::*;

    const ALL: [(u32, u32); 2] = [
        (Coefficients::Bt709 as u32, Range::Limited as u32),
        (Coefficients::Bt601 as u32, Range::Limited as u32),
    ];

    #[test]
    fn colour_is_set_where_the_compositor_converts_it() {
        assert_eq!(
            tag(true, &ALL, STANDARD_BT709, 2),
            Some(Tag::Set(Coefficients::Bt709, Range::Limited))
        );
        // Unspecified is BT.601 limited, as the converting path has it.
        assert_eq!(
            tag(true, &ALL, 0, 0),
            Some(Tag::Set(Coefficients::Bt601, Range::Limited))
        );
        // A matrix or range the compositor doesn't list is not posted.
        assert_eq!(tag(true, &ALL, STANDARD_BT709, RANGE_FULL), None);
        assert_eq!(tag(true, &ALL, STANDARD_BT2020, 2), None);
    }

    #[test]
    fn without_the_protocol_only_the_assumed_colour_is_posted() {
        assert_eq!(tag(false, &[], 0, 0), Some(Tag::Assumed));
        assert_eq!(tag(false, &[], 4, 2), Some(Tag::Assumed));
        assert_eq!(tag(false, &[], 4, RANGE_FULL), None);
        assert_eq!(tag(false, &[], STANDARD_BT709, 2), None);
        assert_eq!(tag(false, &[], STANDARD_BT2020, 2), None);
    }

    #[test]
    fn the_matrix_follows_the_converting_path() {
        for (standard, want) in [
            (0, Coefficients::Bt601),
            (1, Coefficients::Bt709),
            (2, Coefficients::Bt601),
            (3, Coefficients::Bt709),
            (4, Coefficients::Bt601),
            (5, Coefficients::Bt601),
            (6, Coefficients::Bt2020),
            (7, Coefficients::Bt2020),
            (8, Coefficients::Bt601),
            (9, Coefficients::Bt2020),
        ] {
            assert_eq!(matrix(standard, 2), (want, Range::Limited), "{standard}");
        }
        assert_eq!(matrix(1, 1).1, Range::Full);
        assert_eq!(matrix(1, 0).1, Range::Limited);
    }

    #[test]
    fn a_picture_is_keyed_by_its_memory_and_layout() {
        let file = std::fs::File::open("/proc/self/exe").unwrap();
        let other = std::fs::File::open("/proc/self/cmdline").unwrap();
        let fd = |f: &std::fs::File| std::os::fd::AsRawFd::as_raw_fd(f);
        let plane = |fd, offset| Plane {
            fd,
            offset,
            stride: 64,
        };
        fn picture(planes: &[Plane]) -> Picture<'_> {
            Picture {
                format: 1,
                modifier: 2,
                size: (64, 32),
                planes,
                standard: 0,
                range: 0,
            }
        }
        let a = [plane(fd(&file), 0), plane(fd(&file), 2048)];
        // The same memory through another descriptor is the same picture.
        let dup = file.try_clone().unwrap();
        let b = [plane(fd(&dup), 0), plane(fd(&dup), 2048)];
        let c = [plane(fd(&file), 0), plane(fd(&other), 2048)];
        let d = [plane(fd(&file), 0), plane(fd(&file), 4096)];
        let key = |p: &[Plane]| Key::of(&picture(p));
        assert!(key(&a).is_some());
        assert_eq!(key(&a), key(&b));
        assert_ne!(key(&a), key(&c));
        assert_ne!(key(&a), key(&d));
        // One plane (an RGB frame) is a picture too; none, or a closed descriptor, is not.
        assert!(key(&a[..1]).is_some());
        assert_ne!(key(&a[..1]), key(&a));
        assert_eq!(key(&[]), None);
        assert_eq!(key(&[plane(-1, 0), plane(-1, 0)]), None);
    }
}
