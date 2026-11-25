//! The black backdrop under an opaque window: a `wl_subsurface` stacked below every other
//! surface of a toplevel, black over the content area while the window is opaque.
//!
//! Android composites an opaque window (format without alpha) ignoring the alpha in its
//! pixels: wherever the app left alpha below 1 in the window's buffer (a view erasing with
//! CLEAR, a fade with DST_OUT drawn straight into the window, a SurfaceView's hole), the
//! window shows its color over black, or the SurfaceView placed below it (itself over the black
//! layer SurfaceFlinger puts behind an opaque SurfaceView). A Wayland compositor blends a
//! buffer by its alpha instead, and the opaque region is only a hint, so those pixels showed
//! the desktop behind the window. With the backdrop below them, the window's surfaces
//! composite as SurfaceFlinger would: the window over its SurfaceViews over black, on every
//! renderer and compositor, with no per-frame work. Under a window without holes the
//! compositor culls it (the window's opaque region covers it).
//!
//! The black comes from `wp_single_pixel_buffer_manager_v1` scaled with `wp_viewporter` when
//! the compositor offers both (one buffer for the connection, which needs no sampling), else
//! from an `XRGB8888` `wl_shm` buffer of the area's size (reallocated on resize). Never a
//! scaled 1×1 shm buffer: Weston's pixman renderer sampled past its edge and crashed.
//!
//! Stacking: the backdrop is placed below its window's surface when the window is created,
//! before any SurfaceView can exist; a SurfaceView later placed below the window goes right
//! below the window's surface, so above the backdrop. Dialogs stack above the window.
//! The backdrop is synchronized: its position, size and buffer land with the window's next
//! commit, as the window's opaque region does.
//!
//! Spec: wayland.xml (`wl_subsurface`, `wl_shm`), viewporter.xml,
//! single-pixel-buffer-v1.xml.

use std::{io, os::fd::AsFd};

use smithay_client_toolkit::{
    compositor::Region,
    reexports::protocols::wp::{
        single_pixel_buffer::v1::client::wp_single_pixel_buffer_manager_v1::WpSinglePixelBufferManagerV1,
        viewporter::client::wp_viewport::WpViewport,
    },
};
use wayland_client::{
    QueueHandle,
    globals::GlobalList,
    protocol::{
        wl_buffer::WlBuffer,
        wl_shm::{self, WlShm},
        wl_subsurface::WlSubsurface,
        wl_surface::WlSurface,
    },
};

use super::{NoEvents, State};

/// One window's backdrop surface.
pub(super) struct Backdrop {
    surface: WlSurface,
    role: WlSubsurface,
    fill: Fill,
}

/// Where a backdrop's black comes from.
enum Fill {
    /// The connection's single black pixel ([`black_pixel`]), scaled to the area.
    Pixel {
        black: WlBuffer,
        viewport: WpViewport,
    },
    /// A black shm buffer of the area's size, made on demand. The one it replaced stays alive
    /// until the next replacement: by then the window has committed the newer one.
    Shm {
        shm: WlShm,
        qh: QueueHandle<State>,
        current: Option<(WlBuffer, (i32, i32))>,
        previous: Option<WlBuffer>,
    },
}

impl Backdrop {
    /// A backdrop under `parent`, unmapped until [`Self::show`]. `None` without
    /// `wl_subcompositor` (the window then keeps its alpha).
    pub(super) fn new(
        state: &State,
        parent: &WlSurface,
        qh: &QueueHandle<State>,
    ) -> Option<Backdrop> {
        let sub = state.subcompositor.as_ref()?;
        let surface = state.compositor.create_surface(qh);
        let role = sub.get_subsurface(&surface, parent, qh, NoEvents);
        role.place_below(parent);
        // No input: the pointer goes to the window's own surface (or through, where it has
        // none), as without a backdrop.
        if let Ok(region) = Region::new(&state.compositor) {
            surface.set_input_region(Some(region.wl_region()));
        }
        let fill = match (&state.black, &state.viewporter) {
            (Some(black), Some(viewporter)) => Fill::Pixel {
                black: black.clone(),
                viewport: viewporter.get_viewport(&surface, qh, NoEvents),
            },
            _ => Fill::Shm {
                shm: state.shm.wl_shm().clone(),
                qh: qh.clone(),
                current: None,
                previous: None,
            },
        };
        Some(Backdrop {
            surface,
            role,
            fill,
        })
    }

    /// Shows the backdrop at `rect` (x, y, width, height in the parent surface, logical), or
    /// hides it (`None`). Lands with the parent's next commit.
    pub(super) fn show(&mut self, rect: Option<[i32; 4]>) {
        match rect {
            Some([x, y, w, h]) => {
                let (w, h) = (w.max(1), h.max(1));
                self.role.set_position(x, y);
                match &mut self.fill {
                    Fill::Pixel { black, viewport } => {
                        viewport.set_destination(w, h);
                        self.surface.attach(Some(black), 0, 0);
                        self.surface.damage_buffer(0, 0, 1, 1);
                    }
                    Fill::Shm {
                        shm,
                        qh,
                        current,
                        previous,
                    } => {
                        if current.as_ref().is_none_or(|(_, size)| *size != (w, h)) {
                            match black_shm(shm, qh, w, h) {
                                Ok(b) => {
                                    if let Some(old) = previous.take() {
                                        old.destroy();
                                    }
                                    *previous = current.replace((b, (w, h))).map(|(b, _)| b);
                                }
                                Err(e) => {
                                    eprintln!("W/droiduin: no {w}x{h} backdrop buffer: {e}")
                                }
                            }
                        }
                        match current {
                            Some((b, (bw, bh))) => {
                                self.surface.attach(Some(b), 0, 0);
                                self.surface.damage_buffer(0, 0, *bw, *bh);
                            }
                            None => self.surface.attach(None, 0, 0),
                        }
                    }
                }
            }
            None => self.surface.attach(None, 0, 0),
        }
        self.surface.commit();
    }
}

impl Drop for Backdrop {
    fn drop(&mut self) {
        match &mut self.fill {
            Fill::Pixel { viewport, .. } => viewport.destroy(),
            Fill::Shm {
                current, previous, ..
            } => {
                for b in current
                    .take()
                    .map(|(b, _)| b)
                    .into_iter()
                    .chain(previous.take())
                {
                    b.destroy();
                }
            }
        }
        self.role.destroy();
        self.surface.destroy();
    }
}

/// One opaque black pixel from `wp_single_pixel_buffer_manager_v1`, shared by every backdrop
/// of the connection (it never changes, so none waits for its release); `None` when the
/// compositor lacks the protocol.
pub(super) fn black_pixel(globals: &GlobalList, qh: &QueueHandle<State>) -> Option<WlBuffer> {
    let manager: WpSinglePixelBufferManagerV1 = globals.bind(qh, 1..=1, NoEvents).ok()?;
    let buffer = manager.create_u32_rgba_buffer(0, 0, 0, u32::MAX, qh, NoEvents);
    // Buffers outlive their manager.
    manager.destroy();
    Some(buffer)
}

/// A black `XRGB8888` shm buffer of `w`×`h`: a new memfd reads as zeros, which is black.
fn black_shm(shm: &WlShm, qh: &QueueHandle<State>, w: i32, h: i32) -> io::Result<WlBuffer> {
    let stride = w.checked_mul(4).ok_or(io::ErrorKind::InvalidInput)?;
    let len = stride.checked_mul(h).ok_or(io::ErrorKind::InvalidInput)?;
    let fd = rustix::fs::memfd_create(c"droiduin-backdrop", rustix::fs::MemfdFlags::CLOEXEC)?;
    rustix::fs::ftruncate(&fd, len as u64)?;
    let pool = shm.create_pool(fd.as_fd(), len, qh, NoEvents);
    let buffer = pool.create_buffer(0, w, h, stride, wl_shm::Format::Xrgb8888, qh, NoEvents);
    pool.destroy();
    Ok(buffer)
}
