//! A view's frames on their way to the app: CEF's `OnPaint` pixels go into a private mirror,
//! and changed rectangles are copied from it into the shared memfd the app reads, one frame
//! at a time (the next only after the app acknowledged the last; see `protocol`).
//!
//! A popup widget (a `<select>` list) is painted by Chromium separately from the view. Its
//! pixels are kept beside the mirror and drawn over it on the way into the shared buffer, so
//! the app sees one picture; hiding it repaints its rectangle from the mirror. Input needs no
//! help: CEF sends view-coordinate mouse events inside the popup to the popup.

use std::{
    os::fd::{AsFd, BorrowedFd, OwnedFd},
    ptr::NonNull,
};

use rustix::{
    fs::{MemfdFlags, ftruncate, memfd_create},
    mm::{MapFlags, ProtFlags, mmap, munmap},
};

/// A rectangle in pixels.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Rect {
    pub x: u32,
    pub y: u32,
    pub w: u32,
    pub h: u32,
}

impl Rect {
    fn union(self, o: Rect) -> Rect {
        let x = self.x.min(o.x);
        let y = self.y.min(o.y);
        let right = (self.x + self.w).max(o.x + o.w);
        let bottom = (self.y + self.h).max(o.y + o.h);
        Rect {
            x,
            y,
            w: right - x,
            h: bottom - y,
        }
    }

    fn intersect(self, o: Rect) -> Rect {
        let x = self.x.max(o.x);
        let y = self.y.max(o.y);
        let right = (self.x + self.w).min(o.x + o.w);
        let bottom = (self.y + self.h).min(o.y + o.h);
        Rect {
            x,
            y,
            w: right.saturating_sub(x),
            h: bottom.saturating_sub(y),
        }
    }

    /// This rectangle within a `w` x `h` image (possibly empty).
    fn clip(self, w: u32, h: u32) -> Rect {
        let x = self.x.min(w);
        let y = self.y.min(h);
        Rect {
            x,
            y,
            w: self.w.min(w - x),
            h: self.h.min(h - y),
        }
    }
}

/// A shared, mapped memfd of BGRA pixels.
pub struct Shm {
    fd: OwnedFd,
    ptr: NonNull<u8>,
    len: usize,
}

// SAFETY: the mapping is plain memory owned by this value; access goes through `&mut self`.
unsafe impl Send for Shm {}

impl Shm {
    fn new(len: usize) -> rustix::io::Result<Shm> {
        let fd = memfd_create("droiduin-webview-frame", MemfdFlags::CLOEXEC)?;
        ftruncate(&fd, len as u64)?;
        // SAFETY: a fresh shared mapping of the whole memfd.
        let ptr = unsafe {
            mmap(
                std::ptr::null_mut(),
                len,
                ProtFlags::READ | ProtFlags::WRITE,
                MapFlags::SHARED,
                &fd,
                0,
            )?
        };
        Ok(Shm {
            fd,
            ptr: NonNull::new(ptr.cast()).expect("mmap returns non-null"),
            len,
        })
    }

    fn bytes(&mut self) -> &mut [u8] {
        // SAFETY: `len` mapped bytes, borrowed mutably through `self`.
        unsafe { std::slice::from_raw_parts_mut(self.ptr.as_ptr(), self.len) }
    }

    pub fn fd(&self) -> BorrowedFd<'_> {
        self.fd.as_fd()
    }
}

impl Drop for Shm {
    fn drop(&mut self) {
        // SAFETY: unmaps the mapping made in `new`.
        unsafe { _ = munmap(self.ptr.as_ptr().cast(), self.len) };
    }
}

/// What [`Frames::flush`] produced for the app.
pub enum Output<'a> {
    /// A new buffer (send its fd first), then the frame.
    Buffer(&'a Shm, u32, u32, Rect, u64),
    Frame(Rect, u64),
}

/// A shown popup: where it sits in the view, and its pixels once painted.
#[derive(Default)]
struct Popup {
    at: (u32, u32),
    width: u32,
    height: u32,
    pixels: Vec<u8>,
}

impl Popup {
    fn rect(&self) -> Rect {
        Rect {
            x: self.at.0,
            y: self.at.1,
            w: self.width,
            h: self.height,
        }
    }
}

#[derive(Default)]
pub struct Frames {
    width: u32,
    height: u32,
    mirror: Vec<u8>,
    shm: Option<Shm>,
    /// The shared buffer is new and the app has not been told yet.
    new_buffer: bool,
    dirty: Option<Rect>,
    /// A frame was sent and not yet acknowledged.
    in_flight: bool,
    seq: u64,
    popup: Option<Popup>,
}

impl Frames {
    /// Takes a painted frame: `buffer` is `width` x `height` BGRA, `rects` changed.
    pub fn paint(&mut self, buffer: &[u8], width: u32, height: u32, rects: &[Rect]) {
        let stride = width as usize * 4;
        if buffer.len() < stride * height as usize {
            return;
        }
        if (width, height) != (self.width, self.height) {
            self.width = width;
            self.height = height;
            self.mirror = vec![0; stride * height as usize];
            self.shm = None;
            self.dirty = None;
            let all = Rect {
                x: 0,
                y: 0,
                w: width,
                h: height,
            };
            copy(buffer, &mut self.mirror, stride, all);
            self.mark(all);
            return;
        }
        for r in rects {
            let r = r.clip(width, height);
            copy(buffer, &mut self.mirror, stride, r);
            self.mark(r);
        }
    }

    /// Shows the popup at `x, y` (px in the view), or hides it (`None`).
    pub fn place_popup(&mut self, at: Option<(u32, u32)>) {
        if let Some(old) = self.popup.take() {
            self.mark(old.rect().clip(self.width, self.height));
            if let Some(at) = at {
                self.popup = Some(Popup { at, ..old });
                self.mark_popup();
            }
        } else if let Some(at) = at {
            self.popup = Some(Popup {
                at,
                ..Default::default()
            });
        }
    }

    /// Takes the popup's pixels: `buffer` is `width` x `height` BGRA.
    pub fn paint_popup(&mut self, buffer: &[u8], width: u32, height: u32) {
        let Some(popup) = self.popup.as_mut() else {
            return;
        };
        let len = width as usize * height as usize * 4;
        if buffer.len() < len {
            return;
        }
        let old = popup.rect();
        popup.width = width;
        popup.height = height;
        popup.pixels.clear();
        popup.pixels.extend_from_slice(&buffer[..len]);
        self.mark(old.clip(self.width, self.height));
        self.mark_popup();
    }

    fn mark_popup(&mut self) {
        if let Some(r) = self.popup.as_ref().map(Popup::rect) {
            self.mark(r.clip(self.width, self.height));
        }
    }

    fn mark(&mut self, r: Rect) {
        if r.w == 0 || r.h == 0 {
            return;
        }
        self.dirty = Some(self.dirty.map_or(r, |d| d.union(r)));
    }

    /// The app finished copying the last frame.
    pub fn ack(&mut self) {
        self.in_flight = false;
    }

    /// Copies the changed pixels into the shared buffer if the app is not reading it, and
    /// says what to send. `None` when there is nothing to send now.
    pub fn flush(&mut self) -> rustix::io::Result<Option<Output<'_>>> {
        if self.in_flight {
            return Ok(None);
        }
        let Some(dirty) = self.dirty.take() else {
            return Ok(None);
        };
        if self.shm.is_none() {
            self.shm = Some(Shm::new(self.mirror.len().max(1))?);
            self.new_buffer = true;
        }
        let stride = self.width as usize * 4;
        let shm = self.shm.as_mut().expect("allocated above");
        copy(&self.mirror, shm.bytes(), stride, dirty);
        if let Some(popup) = &self.popup {
            overlay(popup, shm.bytes(), stride, dirty);
        }
        self.in_flight = true;
        self.seq += 1;
        Ok(Some(if std::mem::take(&mut self.new_buffer) {
            Output::Buffer(
                self.shm.as_ref().expect("allocated above"),
                self.width,
                self.height,
                dirty,
                self.seq,
            )
        } else {
            Output::Frame(dirty, self.seq)
        }))
    }
}

/// Copies rectangle `r` between two images with the same `stride`.
fn copy(src: &[u8], dst: &mut [u8], stride: usize, r: Rect) {
    let (x0, x1) = (r.x as usize * 4, (r.x + r.w) as usize * 4);
    for y in r.y as usize..(r.y + r.h) as usize {
        let row = y * stride;
        dst[row + x0..row + x1].copy_from_slice(&src[row + x0..row + x1]);
    }
}

/// Draws the part of `popup` inside `dirty` over `dst` (stride `stride`).
fn overlay(popup: &Popup, dst: &mut [u8], stride: usize, dirty: Rect) {
    let r = popup.rect().intersect(dirty);
    if r.w == 0 || r.h == 0 || popup.pixels.is_empty() {
        return;
    }
    let src_stride = popup.width as usize * 4;
    let (sx, sy) = ((r.x - popup.at.0) as usize, (r.y - popup.at.1) as usize);
    for row in 0..r.h as usize {
        let src = (sy + row) * src_stride + sx * 4;
        let out = (r.y as usize + row) * stride + r.x as usize * 4;
        let n = r.w as usize * 4;
        dst[out..out + n].copy_from_slice(&popup.pixels[src..src + n]);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rect(x: u32, y: u32, w: u32, h: u32) -> Rect {
        Rect { x, y, w, h }
    }

    #[test]
    fn waits_for_ack_and_coalesces_dirty_rects() {
        let mut f = Frames::default();
        let mut px = vec![1u8; 4 * 4 * 4];
        f.paint(&px, 4, 4, &[rect(0, 0, 1, 1)]);
        match f.flush().unwrap() {
            Some(Output::Buffer(shm, 4, 4, r, 1)) => {
                assert_eq!(r, rect(0, 0, 4, 4));
                assert_eq!(rustix::fs::fstat(shm.fd()).unwrap().st_size, 64);
            }
            _ => panic!("expected the first buffer"),
        }
        px[0] = 9;
        f.paint(&px, 4, 4, &[rect(0, 0, 1, 1)]);
        px[4 * 4 * 3 + 12] = 7;
        f.paint(&px, 4, 4, &[rect(3, 3, 5, 5)]);
        assert!(f.flush().unwrap().is_none(), "not acked yet");
        f.ack();
        match f.flush().unwrap() {
            Some(Output::Frame(r, 2)) => assert_eq!(r, rect(0, 0, 4, 4)),
            _ => panic!("expected one coalesced frame"),
        }
        let shm = f.shm.as_mut().unwrap().bytes();
        assert_eq!((shm[0], shm[60], shm[1]), (9, 7, 1));
        f.ack();
        assert!(f.flush().unwrap().is_none(), "nothing changed");
    }

    #[test]
    fn the_popup_is_drawn_over_the_view_until_hidden() {
        let mut f = Frames::default();
        f.paint(&[1; 4 * 4 * 4], 4, 4, &[]);
        f.flush().unwrap();
        f.ack();
        // At (2, 1), 3x2 px: the right column falls outside the view.
        f.place_popup(Some((2, 1)));
        assert!(
            f.flush().unwrap().is_none(),
            "nothing to show before its first paint"
        );
        f.paint_popup(&[9; 3 * 2 * 4], 3, 2);
        match f.flush().unwrap() {
            Some(Output::Frame(r, _)) => assert_eq!(r, rect(2, 1, 2, 2)),
            _ => panic!("expected the popup's frame"),
        }
        let px =
            |f: &mut Frames, x: usize, y: usize| f.shm.as_mut().unwrap().bytes()[(y * 4 + x) * 4];
        assert_eq!(
            (px(&mut f, 2, 1), px(&mut f, 3, 2), px(&mut f, 1, 1)),
            (9, 9, 1)
        );
        f.ack();
        // The view repaints under the popup: the popup stays on top.
        f.paint(&[2; 4 * 4 * 4], 4, 4, &[rect(0, 0, 4, 4)]);
        f.flush().unwrap();
        assert_eq!((px(&mut f, 0, 0), px(&mut f, 2, 1)), (2, 9));
        f.ack();
        f.place_popup(None);
        match f.flush().unwrap() {
            Some(Output::Frame(r, _)) => assert_eq!(r, rect(2, 1, 2, 2)),
            _ => panic!("expected the uncovered rectangle"),
        }
        assert_eq!(px(&mut f, 2, 1), 2);
    }

    #[test]
    fn a_new_size_reallocates_the_buffer() {
        let mut f = Frames::default();
        f.paint(&[0; 16], 2, 2, &[]);
        assert!(matches!(f.flush().unwrap(), Some(Output::Buffer(..))));
        f.ack();
        f.paint(&[0; 24], 3, 2, &[]);
        assert!(matches!(
            f.flush().unwrap(),
            Some(Output::Buffer(_, 3, 2, Rect { w: 3, h: 2, .. }, 2))
        ));
    }
}
