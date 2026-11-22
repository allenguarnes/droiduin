//! The helpers' frame buffers, mapped read-only here: per view, a `width` x `height` BGRA
//! premultiplied memfd and the rectangle changed since the app last copied. The main thread
//! copies that rectangle into the WebView's bitmap ([`copy_into`]) and then acknowledges the
//! frame, which lets the helper write the buffer again.

use std::{collections::HashMap, os::fd::OwnedFd, ptr::NonNull, sync::Mutex};

use ::webview::protocol::Request;
use rustix::mm::{MapFlags, ProtFlags, mmap, munmap};

struct Buffer {
    ptr: NonNull<u8>,
    len: usize,
    width: u32,
    height: u32,
    /// Changed since the last copy: `x, y, w, h`.
    dirty: Option<(u32, u32, u32, u32)>,
}

// SAFETY: a read-only mapping owned by this value, used under the map's lock.
unsafe impl Send for Buffer {}

impl Drop for Buffer {
    fn drop(&mut self) {
        // SAFETY: unmaps the mapping made in `set_buffer`.
        unsafe { _ = munmap(self.ptr.as_ptr().cast(), self.len) };
    }
}

static BUFFERS: Mutex<Option<HashMap<u32, Buffer>>> = Mutex::new(None);

fn with<R>(f: impl FnOnce(&mut HashMap<u32, Buffer>) -> R) -> R {
    let mut guard = BUFFERS.lock().unwrap_or_else(|e| e.into_inner());
    f(guard.get_or_insert_with(HashMap::new))
}

/// Maps view `view`'s new buffer (reader thread).
pub fn set_buffer(view: u32, fd: OwnedFd, width: u32, height: u32) {
    let len = width as usize * height as usize * 4;
    if len == 0 {
        return;
    }
    // SAFETY: a fresh read-only shared mapping of the helper's memfd, `len` bytes long.
    let mapped = unsafe {
        mmap(
            std::ptr::null_mut(),
            len,
            ProtFlags::READ,
            MapFlags::SHARED,
            &fd,
            0,
        )
    };
    match mapped {
        Ok(ptr) => with(|m| {
            m.insert(
                view,
                Buffer {
                    ptr: NonNull::new(ptr.cast()).expect("mmap returns non-null"),
                    len,
                    width,
                    height,
                    dirty: None,
                },
            );
        }),
        Err(e) => eprintln!("webview: mapping the frame buffer failed: {e}"),
    }
}

/// Records a frame's changed rectangle (reader thread).
pub fn damage(view: u32, x: u32, y: u32, w: u32, h: u32) {
    with(|m| {
        if let Some(b) = m.get_mut(&view) {
            b.dirty = Some(match b.dirty {
                None => (x, y, w, h),
                Some((dx, dy, dw, dh)) => {
                    let (l, t) = (dx.min(x), dy.min(y));
                    let (r, bt) = ((dx + dw).max(x + w), (dy + dh).max(y + h));
                    (l, t, r - l, bt - t)
                }
            });
        }
    });
}

/// The view's buffer size, if it has one.
pub fn size(view: u32) -> Option<(u32, u32)> {
    with(|m| m.get(&view).map(|b| (b.width, b.height)))
}

/// Hands the changed pixels to `write` (rows starting at the rectangle's top-left corner, the
/// row stride, and the rectangle), then acknowledges the frame. False if nothing changed or
/// `write` failed.
pub fn copy_into(
    view: u32,
    write: impl FnOnce(&[u8], usize, (u32, u32, u32, u32)) -> bool,
) -> bool {
    let copied = with(|m| {
        let Some(b) = m.get_mut(&view) else {
            return false;
        };
        let Some((x, y, w, h)) = b.dirty.take() else {
            return false;
        };
        let (x, y) = (x.min(b.width), y.min(b.height));
        let (w, h) = (w.min(b.width - x), h.min(b.height - y));
        if w == 0 || h == 0 {
            return false;
        }
        let stride = b.width as usize * 4;
        let start = y as usize * stride + x as usize * 4;
        let end = (y + h - 1) as usize * stride + (x + w) as usize * 4;
        // SAFETY: within the `len` mapped bytes; the helper does not write the buffer until
        // the acknowledgement below.
        let pixels = unsafe { std::slice::from_raw_parts(b.ptr.as_ptr().add(start), end - start) };
        write(pixels, stride, (x, y, w, h))
    });
    super::send(&Request::FrameAck { view });
    copied
}

/// Forgets view `view`'s buffer.
pub fn remove(view: u32) {
    with(|m| m.remove(&view));
}
