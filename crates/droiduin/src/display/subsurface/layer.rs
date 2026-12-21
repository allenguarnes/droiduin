//! The Wayland side of a native layer (`layers.rs`): a [`Subsurface`] whose role is a
//! subsurface of another one's surface, its host (a SurfaceView's), not of the window's.
//!
//! A layer's surface stays synchronized: what is set and attached here is cached by the
//! compositor until the host's surface is committed ([`Subsurface::commit_layers`]), so a
//! transaction over many layers lands at once, from any thread and without the window
//! drawing a frame. The host needs a buffer for its layers to show: one the app never drew
//! into gets a single pixel ([`Subsurface::ensure_base`]), black under an opaque
//! SurfaceView (as Android's background layer is) and transparent under others.
//!
//! Spec: wayland.xml (`wl_subsurface`, `wl_surface.set_buffer_transform`), viewporter.xml.

use std::{
    os::fd::AsRawFd,
    sync::{Arc, atomic::Ordering},
    time::{Duration, Instant},
};

use wayland_client::{
    Connection, Dispatch, QueueHandle, delegate_noop,
    protocol::{
        wl_callback::{self, WlCallback},
        wl_output::Transform,
        wl_subsurface::WlSubsurface,
    },
};

use super::{
    Events, Pacing, SubPlacement, Subsurface, Wl, WlRegion, WlSurface, dmabuf, flush, reader, wait,
};
use crate::display::layers::{Content, Pixels};

/// Longest wait for the compositor to let go of the buffer a newer one replaced.
const RELEASE_TIMEOUT: Duration = Duration::from_secs(1);

/// Where a host was last placed in its window, for its layers.
#[derive(Clone, Copy)]
pub(in crate::display) struct Live {
    pub place: SubPlacement,
    /// The window px its surface starts at (its visible part's corner, or its rect's).
    pub origin: (i32, i32),
    /// Logical units per px, in 120ths.
    pub scale: u32,
    /// The window's size, px.
    pub window: (i32, i32),
}

/// How a layer shows on its host's surface.
#[derive(Clone, Copy, PartialEq, Debug)]
pub(in crate::display) struct LayerPlace {
    /// Position on the host's surface and size, logical units.
    pub at: (i32, i32),
    pub size: (i32, i32),
    /// The shown part of the layer's rect, relative to it, and the rect's size, px.
    pub part: ([i32; 4], (i32, i32)),
    /// The part of the (transformed) buffer the rect shows: x, y, width, height.
    pub region: Option<[i32; 4]>,
    pub transform: Transform,
    pub opaque: bool,
    pub alpha: f32,
}

/// What a posted layer frame waits for before its transaction is complete.
pub(in crate::display) struct Settle {
    sub: Arc<Subsurface>,
    frame: u64,
    tick: u64,
}

/// User data of a layer frame's callback: the frame's number.
struct LayerFrame(u64);

impl Dispatch<WlCallback, LayerFrame> for Events {
    fn event(
        state: &mut Events,
        _: &WlCallback,
        event: wl_callback::Event,
        frame: &LayerFrame,
        _: &Connection,
        _: &QueueHandle<Events>,
    ) {
        if let wl_callback::Event::Done { .. } = event {
            state.layer_shown = state.layer_shown.max(frame.0);
        }
    }
}

delegate_noop!(Events: WlSubsurface);

impl Subsurface {
    /// Whether layers can be shown on this surface: it is on a compositor with the
    /// protocols they need, or headless (where nothing shows, layers included).
    pub(in crate::display) fn can_host(&self) -> bool {
        !self.texture
            && !self.is_destroyed()
            && self
                .wl
                .as_ref()
                .is_none_or(|wl| wl.viewport.is_some() && wl.factory.subcompositor.is_some())
    }

    /// Where the surface is in its window; `None` before its first placement, or headless.
    pub(in crate::display) fn live(&self) -> Option<Live> {
        *self.live.lock().unwrap_or_else(|e| e.into_inner())
    }

    pub(super) fn set_live(&self, live: Live) {
        *self.live.lock().unwrap_or_else(|e| e.into_inner()) = Some(live);
    }

    /// Whether it has, or had, layers ([`Display::place_subsurface`] tells them it moved).
    ///
    /// [`Display::place_subsurface`]: super::Display::place_subsurface
    pub(in crate::display) fn is_host(&self) -> bool {
        self.host.load(Ordering::Acquire)
    }

    pub(in crate::display) fn set_host(&self) {
        self.host.store(true, Ordering::Release);
    }

    /// A surface for a layer of this host, with no role yet; `None` when headless.
    pub(in crate::display) fn new_layer(&self) -> Option<Arc<Subsurface>> {
        Some(self.wl.as_ref()?.factory.create(1, 1))
    }

    /// The host's surface shows nothing the app drew: no buffer, or the one of
    /// [`Subsurface::ensure_base`].
    pub(in crate::display) fn is_bare(&self) -> bool {
        matches!(self.lock().crop.buffer, None | Some((1, 1)))
    }

    /// Gives a host with no buffer one pixel, without which its layers would not show.
    pub(in crate::display) fn ensure_base(&self) {
        if self.lock().crop.buffer.is_none()
            && let Err(e) = self.post_pixels(Some((1, 1)), |px, _| px.fill(0))
        {
            eprintln!("E/droiduin: layer host: {e}");
        }
    }

    /// Makes this layer's surface a synchronized subsurface of `host`'s (leaving another).
    pub(in crate::display) fn mount(&self, host: &Subsurface) {
        let (Some(wl), Some(parent)) = (&self.wl, &host.wl) else {
            return;
        };
        let Some(subcompositor) = &parent.factory.subcompositor else {
            return;
        };
        let mut role = wl.role.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(old) = role.take() {
            old.destroy();
        }
        // Synchronized, as a new subsurface is.
        *role = Some(subcompositor.get_subsurface(&wl.surface, &parent.surface, &wl.qh, ()));
    }

    /// Takes this layer's surface off its host.
    pub(in crate::display) fn unmount(&self) {
        if let Some(wl) = &self.wl
            && let Some(role) = wl.role.lock().unwrap_or_else(|e| e.into_inner()).take()
        {
            role.destroy();
        }
    }

    /// Sets how the layer shows; lands with its next commit and then the host's.
    pub(in crate::display) fn place_layer(&self, place: &LayerPlace) {
        let Some(wl) = &self.wl else {
            return;
        };
        let mut io = self.lock();
        if let Some(role) = &*wl.role.lock().unwrap_or_else(|e| e.into_inner()) {
            role.set_position(place.at.0, place.at.1);
        }
        self.opaque.store(place.opaque, Ordering::Release);
        let region: Option<WlRegion> = (place.opaque && place.alpha >= 1.0).then(|| {
            let region = wl.factory.compositor.create_region(&wl.qh, ());
            region.add(0, 0, place.size.0, place.size.1);
            region
        });
        wl.surface.set_opaque_region(region.as_ref());
        if let Some(region) = region {
            region.destroy();
        }
        wl.set_alpha(&mut io.alpha, place.alpha);
        wl.surface.set_buffer_transform(place.transform);
        if let Some(v) = &wl.viewport {
            v.set_destination(place.size.0, place.size.1);
        }
        io.crop.turned = is_turned(place.transform);
        io.crop.region = place.region;
        let (part, rect) = place.part;
        io.crop.part = (part != [0, 0, rect.0, rect.1]).then_some(place.part);
    }

    /// Commits what [`Subsurface::place_layer`] set, with the buffer the layer shows.
    pub(in crate::display) fn commit_layer(&self) {
        let Some(wl) = &self.wl else {
            return;
        };
        let mut io = self.lock();
        if let Some(size) = io.crop.buffer {
            io.crop.apply(wl.viewport.as_ref(), size);
        }
        wl.surface.commit();
    }

    /// Attaches and commits `content` as the layer's next frame, with `damage` (buffer px:
    /// left, top, right, bottom; empty: all of it). `None` if it can't be shown.
    pub(in crate::display) fn post_layer(
        self: &Arc<Self>,
        content: &Content,
        damage: &[[i32; 4]],
    ) -> Option<Settle> {
        let wl = self.wl.as_ref()?;
        let frame = {
            let mut io = self.lock();
            io.events.layer_posted += 1;
            // Pending state: it goes with the frame's commit below.
            wl.surface.frame(&wl.qh, LayerFrame(io.events.layer_posted));
            io.events.layer_posted
        };
        let size = content.size;
        let shown = match &content.pixels {
            Pixels::Shared(map) => {
                let post = || self.post_shared(map.bytes(), size, false);
                // Every buffer is held: a layer's frame is never dropped, as the app may not
                // post another. Each try waits a frame time.
                let mut shown = post();
                for _ in 0..10 {
                    if !matches!(shown, Ok(false)) || self.is_destroyed() {
                        break;
                    }
                    shown = post();
                }
                shown.unwrap_or_else(|e| {
                    eprintln!("E/droiduin: layer post: {e}");
                    false
                })
            }
            Pixels::Dmabuf {
                modifier, planes, ..
            } => {
                let planes: Vec<dmabuf::Plane> = planes
                    .iter()
                    .map(|(fd, offset, stride)| dmabuf::Plane {
                        fd: fd.as_raw_fd(),
                        offset: *offset,
                        stride: *stride,
                    })
                    .collect();
                // Without alpha in the format where the compositor has it so.
                let opaque = self.is_opaque() && self.takes_layout(dmabuf::XBGR8888, *modifier);
                let picture = dmabuf::Picture {
                    format: if opaque {
                        dmabuf::XBGR8888
                    } else {
                        dmabuf::ABGR8888
                    },
                    modifier: *modifier,
                    size,
                    planes: &planes,
                    standard: 0,
                    range: 0,
                };
                match self.commit_dmabuf(&picture, dmabuf::Hold::none(), Pacing::Mailbox, damage) {
                    dmabuf::Posted::Shown => true,
                    dmabuf::Posted::Dropped => false,
                    dmabuf::Posted::Unsupported(_, why) => {
                        eprintln!("W/droiduin: a layer's buffer can't be shown: {why}");
                        false
                    }
                }
            }
        };
        shown.then(|| Settle {
            sub: self.clone(),
            frame,
            tick: self.lock().events.dma.tick(),
        })
    }

    /// Shows nothing on the layer from the host's next commit on.
    pub(in crate::display) fn hide_layer(&self) {
        if let Some(wl) = &self.wl {
            let _io = self.lock();
            wl.surface.attach(None, 0, 0);
            wl.surface.commit();
        }
    }

    /// Stacks layers around this host's surface: `order[..at]` below it, the rest above,
    /// bottom first. Lands with [`Subsurface::commit_layers`].
    pub(in crate::display) fn stack_layers(&self, order: &[Arc<Subsurface>], at: usize) {
        let Some(wl) = &self.wl else {
            return;
        };
        let put = |sub: &Subsurface, sibling: &mut WlSurface, above: bool| {
            let Some(layer) = &sub.wl else { return };
            if let Some(role) = &*layer.role.lock().unwrap_or_else(|e| e.into_inner()) {
                if above {
                    role.place_above(sibling);
                } else {
                    role.place_below(sibling);
                }
                *sibling = layer.surface.clone();
            }
        };
        let (below, above) = order.split_at(at);
        let mut sibling = wl.surface.clone();
        for sub in below.iter().rev() {
            put(sub, &mut sibling, false);
        }
        let mut sibling = wl.surface.clone();
        for sub in above {
            put(sub, &mut sibling, true);
        }
    }

    /// Commits the host's surface: everything set on its layers since shows at once.
    pub(in crate::display) fn commit_layers(&self) {
        if let Some(wl) = &self.wl {
            // Under the lock: never inside an EGL swap of the app on this surface.
            let _io = self.lock();
            wl.surface.commit();
            flush(&wl.conn);
        }
    }

    /// Whether the compositor takes RGB dmabufs of `format` and `modifier` on this surface.
    pub(in crate::display) fn takes_layout(&self, format: u32, modifier: u64) -> bool {
        self.dmabuf_target(format, 0, 0)
            .is_ok_and(|(_, globals, _)| globals.takes(format, modifier))
    }

    /// Dispatches this surface's events until `done` or `deadline`, without its lock while
    /// waiting (its producer goes on posting).
    fn wait_unlocked(&self, wl: &Wl, deadline: Instant, done: impl Fn(&Events) -> bool) {
        loop {
            let guard = {
                let mut io = self.lock();
                let io = &mut *io;
                let queue = io.queue.as_mut().expect("wl subsurface has a queue");
                // Takes in what has arrived.
                if wait(wl, queue, &mut io.events, Duration::ZERO, &done).is_err()
                    || done(&io.events)
                {
                    return;
                }
                queue.prepare_read()
            };
            let left = deadline.saturating_duration_since(Instant::now());
            if left.is_zero() {
                return;
            }
            let Some(guard) = guard else { continue };
            let mut p = libc::pollfd {
                fd: guard.connection_fd().as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            };
            // SAFETY: one valid pollfd over the connection's open socket.
            if unsafe { libc::poll(&mut p, 1, left.as_millis().max(1) as i32) } <= 0 {
                continue;
            }
            let _ = guard.read();
            reader::signal(&*wl.wake);
        }
    }
}

impl Settle {
    /// Waits until the frame reached the display (at most until `shown_by`: a covered layer
    /// gets no frame callback), and the buffers it replaced are the app's again.
    pub(in crate::display) fn wait(&self, shown_by: Instant) {
        let Some(wl) = &self.sub.wl else {
            return;
        };
        self.sub
            .wait_unlocked(wl, shown_by, |e| e.layer_shown >= self.frame);
        self.sub
            .wait_unlocked(wl, Instant::now() + RELEASE_TIMEOUT, |e| {
                e.dma.released_before(self.tick)
            });
    }
}

/// Whether `transform` swaps a buffer's width and height.
fn is_turned(transform: Transform) -> bool {
    matches!(
        transform,
        Transform::_90 | Transform::_270 | Transform::Flipped90 | Transform::Flipped270
    )
}
