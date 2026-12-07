//! A decoder's pictures on their way to the window renderer: what a SurfaceTexture holds as
//! its latest frame ([`Frame`]), and the render thread's images of them.
//!
//! A decoder decodes into a small pool of picture buffers, and each exports as the same
//! dmabufs every time. The render thread imports a buffer the first time one of its pictures
//! comes ([`prepare`], called by the decoding thread with the dmabufs open) and keeps the
//! image; every later picture in that buffer is drawn through the same image, so a frame
//! costs no import, no allocation on the GPU and no copy. A view takes the image of the frame
//! it shows with [`image`].
//!
//! A picture buffer must not be decoded into while a frame of it can still be drawn. The
//! image's reference count says when: the registry holds one reference, the view's bitmap
//! and the recorded frames that draw it hold the others, and the decoder's frame is held
//! with the image until the registry's reference is the last again.
//!
//! Ganesh images are released on the render thread: the registry's reference is the last one
//! to go ([`serve`], [`detach`]), as for HARDWARE bitmaps (`natives/graphics/hardware.rs`).
//! When the GPU context goes while frames still draw an image, the context is abandoned (and
//! kept from being destroyed later, on another thread: [`detach`]); the views that showed a
//! picture are told to show it again, converted ([`Frame::read`]).

use std::ffi::c_void;
use std::os::fd::{AsRawFd, BorrowedFd, OwnedFd};
use std::sync::mpsc::{SyncSender, sync_channel};
use std::sync::{Arc, Mutex, MutexGuard, Weak};
use std::time::Duration;

use skia_safe::{ConditionallySend, Image, YUVColorSpace, gpu::DirectContext};

use super::{Importer, Planes, egl::Shared, yuv_space};
use crate::display::Subsurface;
use crate::display::dmabuf::{Hold, Key, Picture, Plane};
use crate::ffmpeg::hwdec::Renderer;

/// How long the decoding thread waits for the render thread to import a picture buffer; the
/// frame is converted when it takes longer.
const IMPORT_WAIT: Duration = Duration::from_secs(2);

/// Imported picture buffers kept at most; the ones used longest ago go first.
const MAX_ENTRIES: usize = 128;

/// Writes the picture `owner` holds as BGRA rows of its size into `dst`, converted with
/// MediaFormat `standard` and `range`; false if it could not be read.
///
/// # Safety
/// `owner` is the frame's live owner.
pub(crate) type Read =
    unsafe fn(owner: *mut c_void, standard: i32, range: i32, dst: &mut [u8]) -> bool;

/// A decoded picture in GPU memory whose buffer the render thread has imported, or an app's
/// EGL display has ([`Frame::sampled_as`]).
pub(crate) struct Frame {
    key: Key,
    size: (u32, u32),
    standard: i32,
    range: i32,
    /// The decoder's frame: its picture buffer is not decoded into while this lives.
    owner: Hold,
    read: Read,
    /// The picture's buffer as an image an app's GLES samples as RGB.
    external: Option<Arc<Shared>>,
}

// SAFETY: the owner is only freed (from any thread, per `Hold`) or read ([`Frame::read`],
// one thread at a time per its contract).
unsafe impl Sync for Frame {}

impl Frame {
    /// The picture of `size` in the buffer [`prepare`] answered `key` for, with MediaFormat
    /// `standard` and `range`.
    ///
    /// # Safety
    /// `read` reads `owner`'s picture, from any one thread at a time.
    pub(crate) unsafe fn new(
        key: Key,
        size: (u32, u32),
        (standard, range): (i32, i32),
        owner: Hold,
        read: Read,
    ) -> Frame {
        Frame {
            key,
            size,
            standard,
            range,
            owner,
            read,
            external: None,
        }
    }

    /// This frame, for an app's GLES to sample as `image` (its buffer whole, converting to
    /// RGB as the frame's standard and range say) instead of the window renderer.
    pub(crate) fn sampled_as(mut self, image: Arc<Shared>) -> Frame {
        self.external = Some(image);
        self
    }

    /// The image an app's GLES samples the picture as.
    pub(crate) fn external(&self) -> Option<&Shared> {
        self.external.as_deref()
    }

    pub(crate) fn size(&self) -> (u32, u32) {
        self.size
    }

    /// Copies the picture into `dst` (BGRA rows of its size) through system memory, for a
    /// consumer that reads pixels. One caller at a time (the surface's lock).
    pub(crate) fn read(&self, dst: &mut [u8]) -> bool {
        // SAFETY: the owner lives as long as the frame; one caller at a time per the contract.
        unsafe { (self.read)(self.owner.ptr(), self.standard, self.range, dst) }
    }
}

/// An imported picture buffer.
struct Entry {
    key: Key,
    space: YUVColorSpace,
    /// The decoder it belongs to ([`forget`]).
    stream: u64,
    /// When a picture last came in it ([`Registry::tick`]).
    used: u64,
    /// Destroyed once nothing draws it.
    dead: bool,
    planes: Planes,
    image: Image,
    /// The frame whose picture the image shows, while anything but the registry may draw
    /// the image.
    frame: Option<Arc<Frame>>,
    /// The surface whose view shows it.
    shown_on: Weak<Subsurface>,
}

/// A picture buffer the render thread is asked to import.
struct Request {
    key: Key,
    format: u32,
    modifier: u64,
    chroma: u32,
    size: (i32, i32),
    planes: [(OwnedFd, u32, u32); 2],
    space: YUVColorSpace,
    stream: u64,
    reply: SyncSender<Result<(), String>>,
}

/// A decoder whose pictures are proven to import into a renderer.
struct Stream {
    id: u64,
    /// What the log calls it (`h264: vaapi`).
    name: &'static str,
    accel: &'static str,
    renderer: Renderer,
    /// Its first import was logged.
    said: bool,
}

#[derive(Default)]
struct Registry {
    /// What the render thread draws with, or will once its GPU context is made; `None`
    /// when it draws on the CPU or cannot import.
    renderer: Option<Renderer>,
    /// Wakes the render thread to [`serve`]; set while it imports.
    wake: Option<Box<dyn Fn() + Send>>,
    /// Decoders that may give their pictures to the renderer.
    streams: Vec<Stream>,
    requests: Vec<Request>,
    entries: Vec<Entry>,
    tick: u64,
    /// Tells a surface's consumer to take its frame again ([`on_lost`]).
    lost: Option<Box<dyn Fn(Arc<Subsurface>) + Send>>,
}

// SAFETY: the images and planes in it are only made, drawn and dropped by the render thread
// (other threads only clone an image out under the lock: never the last reference); the
// rest is `Send`.
unsafe impl Send for Registry {}

static REGISTRY: Mutex<Option<Registry>> = Mutex::new(None);

fn registry() -> MutexGuard<'static, Option<Registry>> {
    REGISTRY.lock().unwrap_or_else(|e| e.into_inner())
}

fn with<R>(f: impl FnOnce(&mut Registry) -> R) -> R {
    f(registry().get_or_insert_with(Registry::default))
}

impl Registry {
    /// Lets go of the frames whose image nothing but the registry references any more:
    /// their picture buffers are the decoder's again. `can_send` is true only for the last
    /// reference, and no other thread can make a new one from nothing.
    fn release_idle(&mut self) {
        for e in &mut self.entries {
            if e.frame.is_some() && e.image.can_send() {
                e.frame = None;
            }
        }
    }

    fn wake(&self) {
        if let Some(wake) = &self.wake {
            wake();
        }
    }
}

/// What the render thread draws with or will, if it imports pictures: what a decoder's
/// pictures must be proven for to go to a view as they are.
pub(crate) fn renderer() -> Option<Renderer> {
    with(|r| r.renderer)
}

/// Render thread: it will draw with `renderer` (`None`: on the CPU) once its GPU context is
/// made.
pub(crate) fn expect(renderer: Option<Renderer>) {
    with(|r| r.renderer = renderer);
}

/// The pictures of decoder `stream` (codec `name` on hardware decoder `accel`) are proven to
/// import into `renderer`.
pub(crate) fn allow(stream: u64, name: &'static str, accel: &'static str, renderer: Renderer) {
    with(|r| {
        r.streams.push(Stream {
            id: stream,
            name,
            accel,
            renderer,
            said: false,
        })
    });
}

/// Decoder `stream` is gone: its picture buffers are freed once nothing draws them.
pub(crate) fn forget(stream: u64) {
    with(|r| {
        r.streams.retain(|s| s.id != stream);
        let mut any = false;
        for e in r.entries.iter_mut().filter(|e| e.stream == stream) {
            e.dead = true;
            any = true;
        }
        if any {
            r.wake();
        }
    });
}

/// What [`prepare`] found.
pub(crate) enum Prepared {
    /// The buffer is imported: a [`Frame`] of it can be shown.
    Ready(Key),
    /// Not now (the renderer's GPU context is not made yet, or is busy): this frame is
    /// converted, later ones are asked about again.
    Later,
    /// The renderer does not draw this decoder's pictures, and why.
    Refused(&'static str),
}

/// Has the render thread import the buffer of `picture` (of decoder `stream`; its chroma
/// plane alone is DRM format `chroma`) unless it already has. The decoding thread, with the
/// dmabufs open; waits for a first import.
pub(crate) fn prepare(picture: &Picture, chroma: u32, stream: u64) -> Prepared {
    let Some(key) = Key::of(picture) else {
        return Prepared::Refused("its pictures are not two dmabuf planes");
    };
    let &[luma, chroma_plane] = picture.planes else {
        return Prepared::Refused("its pictures are not two dmabuf planes");
    };
    let space = yuv_space(picture.standard, picture.range);
    let asked = with(|r| {
        r.release_idle();
        r.tick += 1;
        let tick = r.tick;
        let mut stale = false;
        for e in r.entries.iter_mut().filter(|e| e.key == key && !e.dead) {
            if e.space == space {
                e.used = tick;
                e.stream = stream;
                return Err(Prepared::Ready(key));
            }
            // The stream's colours changed: imported again for them.
            e.dead = true;
            stale = true;
        }
        let Some(renderer) = r.renderer else {
            return Err(Prepared::Refused(
                "the window renderer does not import them",
            ));
        };
        if !r
            .streams
            .iter()
            .any(|s| s.id == stream && s.renderer == renderer)
        {
            return Err(Prepared::Refused(
                "its decoder was not made for the renderer in use (it had another output, \
                 or another renderer)",
            ));
        }
        if r.wake.is_none() || stale {
            if stale {
                r.wake();
            }
            return Err(Prepared::Later);
        }
        // The descriptors are the caller's for this call only; the request keeps its own.
        let dup = |p: Plane| {
            // SAFETY: an open descriptor for the call, per `Picture`.
            let fd = unsafe { BorrowedFd::borrow_raw(p.fd) };
            fd.try_clone_to_owned().map(|fd| (fd, p.offset, p.stride))
        };
        let (Ok(y), Ok(c)) = (dup(luma), dup(chroma_plane)) else {
            return Err(Prepared::Later);
        };
        let (reply, answer) = sync_channel(1);
        r.requests.push(Request {
            key,
            format: picture.format,
            modifier: picture.modifier,
            chroma,
            size: picture.size,
            planes: [y, c],
            space,
            stream,
            reply,
        });
        r.wake();
        Ok(answer)
    });
    let answer = match asked {
        Ok(answer) => answer,
        Err(found) => return found,
    };
    match answer.recv_timeout(IMPORT_WAIT) {
        Ok(Ok(())) => {
            with(|r| {
                if let Some(s) = r.streams.iter_mut().find(|s| s.id == stream && !s.said) {
                    s.said = true;
                    eprintln!(
                        "I/droiduin: MediaCodec: {}: {} frames are drawn by the {:?} renderer \
                         from the decoder's memory",
                        s.name, s.accel, s.renderer
                    );
                }
            });
            Prepared::Ready(key)
        }
        Ok(Err(why)) => {
            eprintln!("W/droiduin: the renderer could not import a decoder's picture: {why}");
            Prepared::Refused("the renderer's GPU did not import one")
        }
        Err(_) => Prepared::Later,
    }
}

/// The image that draws `frame`, the latest of `sub`, for a view to show until its next
/// frame; `None` when the renderer has none (any more): the frame is then read as pixels.
pub(crate) fn image(frame: &Arc<Frame>, sub: &Arc<Subsurface>) -> Option<Image> {
    with(|r| {
        r.release_idle();
        let e = r
            .entries
            .iter_mut()
            .find(|e| e.key == frame.key && !e.dead)?;
        match &e.frame {
            Some(shown) if !Arc::ptr_eq(shown, frame) => return None,
            Some(_) => {}
            None if e.space != yuv_space(frame.standard, frame.range) => return None,
            None => e.frame = Some(frame.clone()),
        }
        e.shown_on = Arc::downgrade(sub);
        Some(e.image.clone())
    })
}

/// Render thread: it imports pictures with `renderer` from now on; `wake` makes it call
/// [`serve`] soon.
pub(crate) fn attach(renderer: Renderer, wake: Box<dyn Fn() + Send>) {
    with(|r| {
        r.renderer = Some(renderer);
        r.wake = Some(wake);
    });
}

/// Render thread, with its GPU context current: imports the buffers asked for and frees
/// those of decoders that are gone.
pub(crate) fn serve(ctx: &mut DirectContext, importer: &Importer) {
    let requests = with(|r| std::mem::take(&mut r.requests));
    for request in requests {
        let Request {
            key,
            format,
            modifier,
            chroma,
            size,
            planes,
            space,
            stream,
            reply,
        } = request;
        let planes = planes.map(|(fd, offset, stride)| (fd, offset, stride));
        let described: [Plane; 2] = std::array::from_fn(|i| Plane {
            fd: planes[i].0.as_raw_fd(),
            offset: planes[i].1,
            stride: planes[i].2,
        });
        let picture = Picture {
            format,
            modifier,
            size,
            planes: &described,
            standard: 0,
            range: 0,
        };
        let made = import(ctx, importer, &picture, chroma, space);
        let _ = reply.send(made.map(|(planes, image)| {
            with(|r| {
                let used = r.tick;
                r.entries.push(Entry {
                    key,
                    space,
                    stream,
                    used,
                    dead: false,
                    planes,
                    image,
                    frame: None,
                    shown_on: Weak::new(),
                });
            });
        }));
    }
    let gone: Vec<Entry> = with(|r| {
        r.release_idle();
        // Over the limit: the buffers that have gone longest without a picture.
        let live = r.entries.iter().filter(|e| !e.dead).count();
        for _ in MAX_ENTRIES..live {
            if let Some(e) = r
                .entries
                .iter_mut()
                .filter(|e| !e.dead)
                .min_by_key(|e| e.used)
            {
                e.dead = true;
            }
        }
        r.entries
            .extract_if(.., |e| e.dead && e.frame.is_none() && e.image.can_send())
            .collect()
    });
    destroy(ctx, importer, gone);
}

/// The planes of `picture` and the image that draws them converted with `space`.
fn import(
    ctx: &mut DirectContext,
    importer: &Importer,
    picture: &Picture,
    chroma: u32,
    space: YUVColorSpace,
) -> Result<(Planes, Image), String> {
    // SAFETY: the render thread, whose context is current.
    let planes = unsafe { importer.planes(picture, chroma) }?;
    if matches!(importer, Importer::Egl(..)) {
        // The import bound textures behind Skia's back.
        ctx.reset(None);
    }
    let size = (picture.size.0 as u32, picture.size.1 as u32);
    match super::image(ctx, &planes.textures(), size, space) {
        Some(image) => Ok((planes, image)),
        None => {
            // SAFETY: as above; nothing draws the planes.
            unsafe { importer.destroy(planes) };
            Err("Skia took no image of the planes".into())
        }
    }
}

/// Frees `entries`, whose images nothing else references.
fn destroy(ctx: &mut DirectContext, importer: &Importer, entries: Vec<Entry>) {
    if entries.is_empty() {
        return;
    }
    let planes: Vec<Planes> = entries
        .into_iter()
        .map(|e| {
            let Entry { planes, image, .. } = e;
            drop(image);
            planes
        })
        .collect();
    // What was drawn with them has left the GPU before they go.
    let _ = ctx.flush_submit_and_sync_cpu();
    importer.settle();
    for p in planes {
        // SAFETY: the render thread; the images are gone and the GPU is idle.
        unsafe { importer.destroy(p) };
    }
}

/// Sets what tells the consumer of a surface that its frame must be taken again, once: when
/// the renderer's GPU context goes, a view that shows a picture through it shows nothing
/// until it does, and then gets the picture converted (a paused video stays on screen).
pub(crate) fn on_lost(make: impl FnOnce() -> Option<Box<dyn Fn(Arc<Subsurface>) + Send>>) {
    with(|r| {
        if r.lost.is_none() {
            r.lost = make();
        }
    });
}

/// Render thread, before its GPU context goes (after `hardware::detach`): every imported
/// buffer is freed. If a frame somewhere still draws one, `ctx` is abandoned, so that draw
/// shows nothing and touches no freed memory, and unless the renderer is `quitting` the
/// surfaces whose views drew one are told to take their frame again.
pub(crate) fn detach(ctx: &mut DirectContext, importer: &Importer, quitting: bool) {
    let (entries, requests) = with(|r| {
        r.wake = None;
        r.renderer = None;
        (
            std::mem::take(&mut r.entries),
            std::mem::take(&mut r.requests),
        )
    });
    // Their senders go: the decoders waiting convert their frame.
    drop(requests);
    if let Some(e) = entries.iter().find(|e| !e.image.can_send()) {
        // One reference is never released: an image holds its context, and a Vulkan
        // context frees its allocator's memory when it goes (`GrVkGpu::~GrVkGpu`, abandoned
        // or not), which must not happen on another thread after the device is gone. One
        // small object per context that goes with frames still drawn, not per decoder.
        std::mem::forget(e.image.clone());
        ctx.abandon();
    }
    let shown: Vec<Arc<Subsurface>> = entries
        .iter()
        .filter(|e| !quitting && e.frame.is_some())
        .filter_map(|e| e.shown_on.upgrade())
        .collect();
    destroy(ctx, importer, entries);
    if !shown.is_empty() {
        // The hook calls into the app: not under the lock.
        let lost = with(|r| r.lost.take());
        if let Some(lost) = lost {
            shown.into_iter().for_each(&lost);
            with(|r| r.lost = Some(lost));
        }
    }
}

#[cfg(test)]
mod tests {
    use std::os::fd::AsRawFd;
    use std::sync::atomic::{AtomicUsize, Ordering};

    use super::*;
    use crate::ffmpeg::hwdec::frames::NV12;

    /// A picture of two planes in `file` (any open file: only its identity is looked at).
    fn planes(file: &std::fs::File) -> [Plane; 2] {
        let plane = |offset| Plane {
            fd: file.as_raw_fd(),
            offset,
            stride: 16,
        };
        [plane(0), plane(256)]
    }

    fn picture(planes: &[Plane]) -> Picture<'_> {
        Picture {
            format: NV12,
            modifier: 0,
            size: (16, 16),
            planes,
            standard: 0,
            range: 0,
        }
    }

    #[test]
    fn pictures_go_only_to_a_renderer_proven_for_their_decoder() {
        let file = std::fs::File::open("/dev/null").unwrap();
        let planes = planes(&file);
        // Not two planes: refused before any renderer is asked.
        assert!(matches!(
            prepare(&picture(&planes[..1]), 0, 7),
            Prepared::Refused(_)
        ));
        // A renderer on the CPU.
        expect(None);
        assert_eq!(renderer(), None);
        assert!(matches!(
            prepare(&picture(&planes), 0, 7),
            Prepared::Refused(_)
        ));
        // A GPU renderer the decoder is not proven for.
        expect(Some(Renderer::Gl));
        assert!(matches!(
            prepare(&picture(&planes), 0, 7),
            Prepared::Refused(_)
        ));
        allow(7, "h264", "vaapi", Renderer::Vulkan);
        assert!(matches!(
            prepare(&picture(&planes), 0, 7),
            Prepared::Refused(_)
        ));
        // Proven, but the renderer's GPU context is not made yet: this frame is converted.
        expect(Some(Renderer::Vulkan));
        assert!(matches!(prepare(&picture(&planes), 0, 7), Prepared::Later));
        // Its decoder gone, it is refused again.
        forget(7);
        assert!(matches!(
            prepare(&picture(&planes), 0, 7),
            Prepared::Refused(_)
        ));
        expect(None);
    }

    static FREED: AtomicUsize = AtomicUsize::new(0);
    static READ: AtomicUsize = AtomicUsize::new(0);

    unsafe fn free(_: *mut c_void) {
        FREED.fetch_add(1, Ordering::Relaxed);
    }

    unsafe fn read(_: *mut c_void, _: i32, _: i32, dst: &mut [u8]) -> bool {
        READ.fetch_add(1, Ordering::Relaxed);
        dst.fill(0x5a);
        true
    }

    fn frame(file: &std::fs::File) -> Arc<Frame> {
        let key = Key::of(&picture(&planes(file))).unwrap();
        // SAFETY: the owner is a null pointer that `free` and `read` never look at.
        Arc::new(unsafe {
            let hold = Hold::new(std::ptr::null_mut(), free);
            Frame::new(key, (16, 16), (0, 0), hold, read)
        })
    }

    #[test]
    fn a_surface_holds_its_latest_picture_until_the_next_frame() {
        let file = std::fs::File::open("/dev/null").unwrap();
        let sub = Subsurface::texture(4, 4);
        assert_eq!(sub.frame_size(), None);
        assert!(sub.post_frame(frame(&file)));
        assert_eq!(sub.frame_size(), Some((16, 16)));
        assert_eq!(sub.gpu_frame().map(|(_, n)| n), Some(1));
        // Nothing reads pixels: nothing is copied, and no renderer has it either.
        assert_eq!(READ.load(Ordering::Relaxed), 0);
        assert!(image(&sub.gpu_frame().unwrap().0, &sub).is_none());
        // A reader gets the picture copied once, however often it reads.
        for _ in 0..2 {
            let seen = sub.read_frame(|data, size, n| (data[0], data.len(), size, n));
            assert_eq!(seen, Some((0x5a, 16 * 16 * 4, (16, 16), 1)));
        }
        assert_eq!(READ.load(Ordering::Relaxed), 1);
        assert_eq!(FREED.load(Ordering::Relaxed), 0);
        // The next picture frees the one before it.
        assert!(sub.post_frame(frame(&file)));
        assert_eq!(FREED.load(Ordering::Relaxed), 1);
        assert_eq!(sub.gpu_frame().map(|(_, n)| n), Some(2));
        // So does a frame of pixels, which is then the latest.
        sub.store_frame(2, 2, |dst| {
            dst.fill(1);
            true
        });
        assert_eq!(FREED.load(Ordering::Relaxed), 2);
        assert!(sub.gpu_frame().is_none());
        assert_eq!(sub.frame_size(), Some((2, 2)));
        assert_eq!(sub.read_frame(|data, _, n| (data[0], n)), Some((1, 3)));
        // releaseTexImage: the picture goes back, and there is no frame to read.
        assert!(sub.post_frame(frame(&file)));
        sub.release_frame();
        assert_eq!(FREED.load(Ordering::Relaxed), 3);
        assert_eq!(sub.frame_size(), None);
        assert!(sub.read_frame(|_, _, _| ()).is_none());
    }
}
