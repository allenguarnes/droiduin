//! The helpers' frame buffers, mapped read-only here, and their frames as Skia images drawn
//! straight from the mapping (no copy). Per view: the buffer (`slots` frames of `width` x
//! `height` BGRA premultiplied pixels, `webview::protocol`) and the latest frame not yet
//! taken. The main thread takes it as an image ([`take`]). A frame's slot goes back to the
//! helper ([`Releases`]) when the image's last reference drops, on whichever thread that is
//! (the WebView's bitmap on the main thread, a recorded picture on the render thread), or at
//! once if a newer frame arrived before it was taken.

use std::{
    collections::HashMap,
    os::{fd::OwnedFd, unix::net::UnixDatagram},
    ptr::NonNull,
    sync::{Arc, Mutex},
};

use ::webview::protocol::release;
use rustix::mm::{MapFlags, ProtFlags, mmap, munmap};
use skia_safe::{AlphaType, ColorType, Data, Image, ImageInfo, images};

/// The app's end of the helper's frame release socket (datagrams: no partial messages, and
/// no `SIGPIPE` once the helper is gone).
pub struct Releases(UnixDatagram);

impl Releases {
    pub fn new(socket: UnixDatagram) -> std::io::Result<Releases> {
        socket.set_nonblocking(true)?;
        Ok(Releases(socket))
    }

    /// Hands a slot back: one non-blocking send, safe from any thread. Lost only if the
    /// helper is gone (then nothing waits for it).
    fn send(&self, view: u32, generation: u32, slot: u32) {
        _ = self.0.send(&release::encode(view, generation, slot));
    }
}

/// One mapped buffer; images of its frames keep it mapped.
struct Mapping {
    ptr: NonNull<u8>,
    len: usize,
    slots: u32,
    width: u32,
    height: u32,
    view: u32,
    generation: u32,
    releases: Arc<Releases>,
}

// SAFETY: a read-only mapping owned by this value; the helper writes only slots the app has
// released, so reading a lent slot from any thread is sound.
unsafe impl Send for Mapping {}
// SAFETY: as above; the value is never mutated after creation.
unsafe impl Sync for Mapping {}

impl Drop for Mapping {
    fn drop(&mut self) {
        // SAFETY: unmaps the mapping made in `set_buffer`; no slot of it is borrowed any more
        // (each `Slot` holds the `Arc`).
        unsafe { _ = munmap(self.ptr.as_ptr().cast(), self.len) };
    }
}

/// A frame slot the helper lent the app, released when dropped.
struct Slot {
    mapping: Arc<Mapping>,
    index: u32,
}

impl AsRef<[u8]> for Slot {
    fn as_ref(&self) -> &[u8] {
        let m = &self.mapping;
        let len = m.len / m.slots as usize;
        // SAFETY: slot `index` (< `slots`) of the live mapping, which the helper leaves alone
        // until this slot is released.
        unsafe { std::slice::from_raw_parts(m.ptr.as_ptr().add(self.index as usize * len), len) }
    }
}

impl Drop for Slot {
    fn drop(&mut self) {
        let m = &self.mapping;
        m.releases.send(m.view, m.generation, self.index);
    }
}

struct ViewFrames {
    mapping: Arc<Mapping>,
    /// The latest frame, until taken.
    latest: Option<Slot>,
}

static VIEWS: Mutex<Option<HashMap<u32, ViewFrames>>> = Mutex::new(None);

fn with<R>(f: impl FnOnce(&mut HashMap<u32, ViewFrames>) -> R) -> R {
    let mut guard = VIEWS.lock().unwrap_or_else(|e| e.into_inner());
    f(guard.get_or_insert_with(HashMap::new))
}

/// Maps view `view`'s new buffer (reader thread). The previous one stays mapped while
/// images of its frames live.
pub fn set_buffer(
    view: u32,
    fd: OwnedFd,
    generation: u32,
    (width, height, slots): (u32, u32, u32),
    releases: &Arc<Releases>,
) {
    let len = (width as usize)
        .checked_mul(height as usize)
        .and_then(|n| n.checked_mul(4 * slots as usize))
        .unwrap_or(0);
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
        Ok(ptr) => {
            let mapping = Arc::new(Mapping {
                ptr: NonNull::new(ptr.cast()).expect("mmap returns non-null"),
                len,
                slots,
                width,
                height,
                view,
                generation,
                releases: releases.clone(),
            });
            let old = with(|m| {
                m.insert(
                    view,
                    ViewFrames {
                        mapping,
                        latest: None,
                    },
                )
            });
            drop(old);
        }
        Err(e) => eprintln!("webview: mapping the frame buffer failed: {e}"),
    }
}

/// Bytes of the views' current frame buffers (older ones that images still hold are left out),
/// for the native memory statistics.
pub fn mapped_bytes() -> usize {
    with(|m| m.values().map(|v| v.mapping.len).sum())
}

/// Slot `slot` of the latest buffer holds the newest frame (reader thread); an older frame
/// not yet taken is released.
pub fn frame(view: u32, slot: u32) {
    let old = with(|m| {
        let v = m.get_mut(&view)?;
        if slot >= v.mapping.slots {
            return None;
        }
        v.latest.replace(Slot {
            mapping: v.mapping.clone(),
            index: slot,
        })
    });
    // Released outside the lock.
    drop(old);
}

/// What [`take`] found.
pub enum Taken {
    /// The newest frame, drawn from the mapping.
    Image(Image),
    /// The newest frame is `width` x `height`, not the size asked for; it stays.
    Size(u32, u32),
    /// No frame since the last one taken.
    Nothing,
}

/// Takes view `view`'s newest frame if it is `width` x `height` (main thread).
pub fn take(view: u32, width: u32, height: u32) -> Taken {
    let slot = with(|m| {
        let v = m.get_mut(&view)?;
        let size = (v.mapping.width, v.mapping.height);
        if v.latest.is_some() && size != (width, height) {
            return Some(Err(size));
        }
        v.latest.take().map(Ok)
    });
    match slot {
        None => Taken::Nothing,
        Some(Err((w, h))) => Taken::Size(w, h),
        Some(Ok(slot)) => {
            let info = ImageInfo::new(
                (width as i32, height as i32),
                ColorType::BGRA8888,
                AlphaType::Premul,
                None,
            );
            // The image owns the slot: its last reference releases it.
            images::raster_from_data(&info, Data::new_with_owner(slot), width as usize * 4)
                .map_or(Taken::Nothing, Taken::Image)
        }
    }
}

/// Forgets view `view`'s buffer (its frames' images keep their slots until dropped).
pub fn remove(view: u32) {
    let old = with(|m| m.remove(&view));
    drop(old);
}

#[cfg(test)]
mod tests {
    use std::{io::Write, os::fd::AsFd};

    use super::*;

    /// The releases sent so far, as `(view, generation, slot)`.
    fn released(helper: &UnixDatagram) -> Vec<(u32, u32, u32)> {
        let mut out = Vec::new();
        let mut buf = [0; release::LEN];
        while let Ok(n) = helper.recv(&mut buf) {
            out.push(release::decode(&buf[..n]).unwrap());
        }
        out
    }

    /// A 2x1-pixel, 3-slot buffer for view `view`; slot `i`'s pixels are all `i + 1`.
    fn buffer(view: u32, generation: u32, releases: &Arc<Releases>) {
        let mut file = std::fs::File::from(
            rustix::fs::memfd_create("t", rustix::fs::MemfdFlags::CLOEXEC).unwrap(),
        );
        file.write_all(&[[1; 8], [2; 8], [3; 8]].concat()).unwrap();
        set_buffer(
            view,
            file.as_fd().try_clone_to_owned().unwrap(),
            generation,
            (2, 1, 3),
            releases,
        );
    }

    #[test]
    fn a_slot_is_released_once_its_last_image_drops() {
        let (app, helper) = UnixDatagram::pair().unwrap();
        helper.set_nonblocking(true).unwrap();
        let releases = Arc::new(Releases::new(app).unwrap());
        let view = 0xff01;
        buffer(view, 7, &releases);
        assert!(matches!(take(view, 2, 1), Taken::Nothing));
        frame(view, 1);
        assert!(
            matches!(take(view, 3, 1), Taken::Size(2, 1)),
            "a size mismatch keeps it"
        );
        let Taken::Image(image) = take(view, 2, 1) else {
            panic!("expected the frame")
        };
        assert!(matches!(take(view, 2, 1), Taken::Nothing), "taken once");
        assert_eq!(image.peek_pixels().unwrap().bytes().unwrap(), [2; 8]);
        // A second reference (a picture on another thread) outlives the first.
        let held = image.clone();
        drop(image);
        assert!(released(&helper).is_empty());
        std::thread::spawn(move || drop(held)).join().unwrap();
        assert_eq!(released(&helper), [(view, 7, 1)]);

        // A frame replaced before it was taken goes straight back; so does the last one
        // when the view goes away, and the image of a replaced buffer keeps it mapped.
        frame(view, 0);
        frame(view, 2);
        assert_eq!(released(&helper), [(view, 7, 0)]);
        let Taken::Image(old) = take(view, 2, 1) else {
            panic!("expected the frame")
        };
        buffer(view, 8, &releases);
        frame(view, 0);
        remove(view);
        assert_eq!(released(&helper), [(view, 8, 0)]);
        assert_eq!(old.peek_pixels().unwrap().bytes().unwrap(), [3; 8]);
        drop(old);
        assert_eq!(released(&helper), [(view, 7, 2)]);
        assert!(matches!(take(view, 2, 1), Taken::Nothing));
    }
}
