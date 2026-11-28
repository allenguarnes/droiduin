//! Raster backend: a per-window `wl_shm` swapchain with a Skia raster surface over each buffer.
//!
//! Buffers live in one `SlotPool` (a memfd shared with the compositor). A buffer is reused as
//! soon as the compositor sends `wl_buffer.release`; a third buffer is added only when both are
//! still held. A pool is never grown while the compositor holds one of its buffers
//! ([`reserve`]). Each buffer keeps a Skia `Surface` wrapping its mapped pixels, so steady-state
//! frames allocate nothing. Format: `ARGB8888` (little-endian BGRA bytes, premultiplied);
//! every frame starts from the window's clear color, as on the GPU backends: transparent, so
//! windows that do not cover their surface (rounded popups) show what is behind them, or
//! opaque black for opaque windows (which also set an opaque region, so the format's alpha
//! costs the compositor nothing).

use std::io;

use skia_safe::{AlphaType, Canvas, Color, ColorType, ISize, ImageInfo, Surface, surfaces};
use smithay_client_toolkit::shm::{
    Shm,
    slot::{Buffer, SlotPool},
};
use wayland_client::protocol::{wl_shm, wl_surface::WlSurface};

use super::Backend;
use crate::natives::graphics::surface_props;

/// The raster [`Backend`]: one [`Swapchain`] per window.
pub(super) struct Raster {
    shm: Shm,
    windows: Vec<Option<Swapchain>>,
}

impl Raster {
    pub(super) fn new(shm: Shm) -> Raster {
        Raster {
            shm,
            windows: Vec::new(),
        }
    }
}

impl Backend for Raster {
    fn canvas(
        &mut self,
        window: usize,
        _: &WlSurface,
        width: i32,
        height: i32,
        clear: Color,
    ) -> io::Result<Option<&Canvas>> {
        if self.windows.len() <= window {
            self.windows.resize_with(window + 1, || None);
        }
        let chain = match &mut self.windows[window] {
            Some(chain) => chain,
            slot => slot.insert(Swapchain::new(&self.shm)?),
        };
        chain.acquire(&self.shm, width, height, clear)
    }

    fn present(
        &mut self,
        window: usize,
        surface: &WlSurface,
        damage: &[[i32; 4]],
    ) -> io::Result<bool> {
        let chain = self.windows[window]
            .as_mut()
            .ok_or_else(|| io::Error::other("present without canvas"))?;
        chain.attach(surface, damage)?;
        surface.commit();
        Ok(true)
    }

    fn remove(&mut self, window: usize) {
        if let Some(slot) = self.windows.get_mut(window) {
            *slot = None;
        }
    }
}

/// Upper bound on buffers per window. Two suffice when the compositor releases promptly.
const MAX_BUFFERS: usize = 3;

struct Swapchain {
    /// Declared before `pool` so the surfaces drop before the mapping goes away.
    slots: Vec<Slot>,
    pool: SlotPool,
    size: ISize,
    /// `pool.len()` when the slot surfaces were built; a change means the pool was remapped.
    mapped_len: usize,
    /// Slot handed out by `acquire` and not yet presented.
    current: Option<usize>,
}

struct Slot {
    buffer: Buffer,
    /// Wraps this buffer's bytes in the pool mapping; rebuilt whenever the mapping moves.
    surface: Surface,
}

/// What `acquire` should do, given which slots the compositor still holds.
#[derive(Debug, PartialEq)]
enum Choice {
    Reuse(usize),
    Grow,
    /// Every buffer is held; skip this frame until a release arrives.
    Exhausted,
}

fn choose(busy: impl Iterator<Item = bool>, max: usize) -> Choice {
    let mut len = 0;
    for (i, b) in busy.enumerate() {
        if !b {
            return Choice::Reuse(i);
        }
        len = i + 1;
    }
    if len < max {
        Choice::Grow
    } else {
        Choice::Exhausted
    }
}

impl Swapchain {
    fn new(shm: &Shm) -> io::Result<Self> {
        let pool = SlotPool::new(4096, shm).map_err(io::Error::other)?;
        Ok(Swapchain {
            mapped_len: pool.len(),
            pool,
            slots: Vec::with_capacity(MAX_BUFFERS),
            size: ISize::new_empty(),
            current: None,
        })
    }

    /// Hands out a canvas over a free buffer of `width × height` px, cleared to `clear`, or
    /// `None` if the compositor holds every buffer. Resizing drops the old buffers.
    fn acquire(
        &mut self,
        shm: &Shm,
        width: i32,
        height: i32,
        clear: Color,
    ) -> io::Result<Option<&Canvas>> {
        let size = ISize::new(width, height);
        if size != self.size {
            // The on-screen buffer of the old size is still held until the next commit.
            let held = self
                .slots
                .iter()
                .any(|s| s.buffer.slot().has_active_buffers());
            self.slots.clear();
            self.size = size;
            // Room for every buffer of this size, so creating one never grows the pool.
            reserve(
                &mut self.pool,
                shm,
                MAX_BUFFERS,
                width as usize * height as usize * 4,
                held,
            )?;
        }
        let pool = &mut self.pool;
        let i = match choose(
            self.slots.iter().map(|s| s.buffer.canvas(pool).is_none()),
            MAX_BUFFERS,
        ) {
            Choice::Reuse(i) => i,
            Choice::Exhausted => return Ok(None),
            Choice::Grow => {
                let (buffer, _) = self
                    .pool
                    .create_buffer(width, height, width * 4, wl_shm::Format::Argb8888)
                    .map_err(io::Error::other)?;
                let surface = wrap(&mut self.pool, &buffer, size)?;
                self.slots.push(Slot { buffer, surface });
                self.slots.len() - 1
            }
        };
        if self.pool.len() != self.mapped_len {
            self.rewrap()?;
        }
        self.current = Some(i);
        let canvas = self.slots[i].surface.canvas();
        // A reused buffer still holds an older frame: drawing over it would pile up every
        // translucent pixel (a rounded popup's shadowed corners turn black).
        canvas.clear(clear);
        Ok(Some(canvas))
    }

    /// Attaches the acquired buffer and damages `damage` (buffer px, `[x, y, w, h]`; empty means
    /// the whole buffer). The caller commits.
    fn attach(&mut self, surface: &WlSurface, damage: &[[i32; 4]]) -> io::Result<()> {
        let Some(i) = self.current.take() else {
            return Err(io::Error::other("present without acquire"));
        };
        let slot = &self.slots[i];
        slot.buffer.attach_to(surface).map_err(io::Error::other)?;
        if damage.is_empty() {
            surface.damage_buffer(0, 0, self.size.width, self.size.height);
        }
        for &[x, y, w, h] in damage {
            surface.damage_buffer(x, y, w, h);
        }
        Ok(())
    }

    /// The pool was remapped: every cached surface points at the old mapping. [`reserve`]
    /// leaves room for every buffer of a size, so this is only a guard.
    fn rewrap(&mut self) -> io::Result<()> {
        for slot in &mut self.slots {
            slot.surface = wrap(&mut self.pool, &slot.buffer, self.size)?;
        }
        self.mapped_len = self.pool.len();
        Ok(())
    }
}

/// Makes `pool` fit `count` buffers of `len` bytes, after the caller dropped all of its own
/// buffers in it (so its free space is in one piece). Grows it only when `held` is false: a
/// held buffer is one the compositor may still read, and growing remaps the pool. Weston's
/// pixman renderer (15.0) keeps a pointer into the old mapping of the buffer on screen and
/// reads freed memory on its next repaint; libwayland-server's `mremap(MREMAP_MAYMOVE)` moves
/// the mapping only sometimes, so the crash was intermittent. With a buffer held, the buffers
/// go into a new pool instead; the old one stays mapped in the compositor until its last
/// buffer is released.
pub(in crate::display) fn reserve(
    pool: &mut SlotPool,
    shm: &Shm,
    count: usize,
    len: usize,
    held: bool,
) -> io::Result<()> {
    // `SlotPool` rounds every slot up to 64 bytes.
    let need = count * len.next_multiple_of(64);
    if held {
        *pool = SlotPool::new(need, shm).map_err(io::Error::other)?;
    } else if pool.len() < need {
        pool.resize(need)?;
    }
    Ok(())
}

fn wrap(pool: &mut SlotPool, buffer: &Buffer, size: ISize) -> io::Result<Surface> {
    let info = ImageInfo::new(size, ColorType::BGRA8888, AlphaType::Premul, None);
    // Works for held buffers too (needed by `rewrap`); we only draw into free ones.
    let pixels = pool.raw_data_mut(&buffer.slot());
    let borrowed = surfaces::wrap_pixels(&info, pixels, None, Some(&surface_props()))
        .ok_or_else(|| io::Error::other("skia rejected shm buffer"))?;
    // SAFETY: the surface points into the pool's mmap, which stays valid until the pool is
    // resized (`acquire` rewraps on any `len` change) or dropped (slots drop first, see
    // `Swapchain`). Pixels are only written between `acquire` and `attach`, while the
    // compositor does not hold the buffer.
    Ok(unsafe { borrowed.release() })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reuses_first_released_buffer() {
        assert_eq!(choose([true, false].into_iter(), 3), Choice::Reuse(1));
        assert_eq!(choose([false, false].into_iter(), 3), Choice::Reuse(0));
    }

    #[test]
    fn grows_only_while_all_held_and_below_max() {
        assert_eq!(choose(std::iter::empty(), 3), Choice::Grow);
        assert_eq!(choose([true, true].into_iter(), 3), Choice::Grow);
        assert_eq!(choose([true, true, true].into_iter(), 3), Choice::Exhausted);
    }
}
