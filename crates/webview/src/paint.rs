//! A view's frames on their way to the app: CEF's `OnPaint` pixels go into a private mirror,
//! and from it into a free slot of the shared memfd the app draws from (see `protocol`: the
//! app owns a slot from its frame until it releases it). Each slot remembers the rectangle it
//! lacks, everything changed since it was last written, so writing a reused slot copies only
//! that. With every slot lent out, changes wait in the mirror until a release.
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
use webview::protocol::FRAME_SLOTS;

const SLOTS: usize = FRAME_SLOTS as usize;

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

    fn area(r: Option<Rect>) -> u64 {
        r.map_or(0, |r| u64::from(r.w) * u64::from(r.h))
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

/// A shared, mapped memfd of [`SLOTS`] BGRA frames.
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

    /// Frame `slot`'s bytes.
    fn slot(&mut self, slot: usize) -> &mut [u8] {
        let len = self.len / SLOTS;
        // SAFETY: `len` bytes within the mapping, borrowed mutably through `self`.
        unsafe { std::slice::from_raw_parts_mut(self.ptr.as_ptr().add(slot * len), len) }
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

/// A frame [`Frames::flush`] wrote: its slot, the rectangle changed since the previous
/// frame, and its number.
#[derive(Debug, PartialEq)]
pub struct Sent {
    pub slot: u32,
    pub rect: Rect,
    pub seq: u64,
}

/// What [`Frames::flush`] produced for the app.
pub enum Output<'a> {
    /// A new buffer (send its fd first): its generation and size, then the frame.
    Buffer(&'a Shm, u32, u32, u32, Sent),
    Frame(Sent),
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
    /// The buffer's generation: releases for older ones are ignored.
    generation: u32,
    /// The shared buffer is new and the app has not been told yet.
    new_buffer: bool,
    /// Changed since the last frame sent.
    dirty: Option<Rect>,
    /// Per slot: where it differs from the mirror (with the popup on top).
    stale: [Option<Rect>; SLOTS],
    /// Per slot: the app owns it.
    lent: [bool; SLOTS],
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
            self.stale = [None; SLOTS];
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
        for d in std::iter::once(&mut self.dirty).chain(&mut self.stale) {
            *d = Some(d.map_or(r, |d| d.union(r)));
        }
    }

    /// The app released slot `slot` of buffer `generation`; true if it was this buffer's.
    pub fn release(&mut self, generation: u32, slot: u32) -> bool {
        let ours = generation == self.generation && (slot as usize) < SLOTS;
        if ours {
            self.lent[slot as usize] = false;
        }
        ours
    }

    /// Brings a free slot up to date and lends it to the app, saying what to send. `None`
    /// when nothing changed or every slot is lent out.
    pub fn flush(&mut self) -> rustix::io::Result<Option<Output<'_>>> {
        let Some(dirty) = self.dirty else {
            return Ok(None);
        };
        if self.shm.is_none() {
            self.shm = Some(Shm::new(self.mirror.len().max(1) * SLOTS)?);
            self.generation = self.generation.wrapping_add(1);
            self.new_buffer = true;
            self.lent = [false; SLOTS];
            let all = Rect {
                x: 0,
                y: 0,
                w: self.width,
                h: self.height,
            };
            self.stale = [Some(all); SLOTS];
        }
        // The free slot cheapest to bring up to date.
        let Some(slot) = (0..SLOTS)
            .filter(|&s| !self.lent[s])
            .min_by_key(|&s| Rect::area(self.stale[s]))
        else {
            return Ok(None);
        };
        self.dirty = None;
        let stride = self.width as usize * 4;
        let frame = self.shm.as_mut().expect("allocated above").slot(slot);
        if let Some(r) = self.stale[slot].take() {
            copy(&self.mirror, frame, stride, r);
            if let Some(popup) = &self.popup {
                overlay(popup, frame, stride, r);
            }
        }
        self.lent[slot] = true;
        self.seq += 1;
        let sent = Sent {
            slot: slot as u32,
            rect: dirty,
            seq: self.seq,
        };
        Ok(Some(if std::mem::take(&mut self.new_buffer) {
            Output::Buffer(
                self.shm.as_ref().expect("allocated above"),
                self.generation,
                self.width,
                self.height,
                sent,
            )
        } else {
            Output::Frame(sent)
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

    /// The frame sent, checking that its slot shows the mirror (with the popup).
    fn sent(f: &mut Frames) -> Option<Sent> {
        let sent = match f.flush().unwrap()? {
            Output::Buffer(.., sent) | Output::Frame(sent) => sent,
        };
        let mut want = f.mirror.clone();
        let stride = f.width as usize * 4;
        if let Some(p) = &f.popup {
            let all = rect(0, 0, f.width, f.height);
            overlay(p, &mut want, stride, all);
        }
        let slot = sent.slot as usize;
        assert_eq!(f.shm.as_mut().unwrap().slot(slot), &want[..], "slot {slot}");
        Some(sent)
    }

    /// A 4x4 frame of `px`, the rectangle `r` changed.
    fn paint(f: &mut Frames, px: u8, r: Rect) {
        let mut buf = f.mirror.clone();
        buf.resize(64, 0);
        for y in r.y..r.y + r.h {
            for x in r.x..r.x + r.w {
                buf[(y * 4 + x) as usize * 4] = px;
            }
        }
        f.paint(&buf, 4, 4, &[r]);
    }

    #[test]
    fn frames_go_to_free_slots_until_released() {
        let mut f = Frames::default();
        f.paint(&[1; 64], 4, 4, &[]);
        let first = match f.flush().unwrap() {
            Some(Output::Buffer(shm, 1, 4, 4, sent)) => {
                assert_eq!(rustix::fs::fstat(shm.fd()).unwrap().st_size, 64 * 3);
                sent
            }
            _ => panic!("expected the first buffer"),
        };
        assert_eq!((first.rect, first.seq), (rect(0, 0, 4, 4), 1));
        assert!(f.flush().unwrap().is_none(), "nothing changed");
        // Two more frames, each in a slot of its own, changing different pixels.
        paint(&mut f, 2, rect(0, 0, 1, 1));
        let second = sent(&mut f).unwrap();
        paint(&mut f, 3, rect(3, 3, 1, 1));
        paint(&mut f, 4, rect(2, 0, 1, 1));
        let third = sent(&mut f).unwrap();
        assert_eq!(third.rect, rect(2, 0, 2, 4));
        let mut slots = [first.slot, second.slot, third.slot];
        slots.sort();
        assert_eq!(slots, [0, 1, 2]);
        // Every slot is lent: the change waits for a release.
        paint(&mut f, 5, rect(1, 1, 1, 1));
        assert!(f.flush().unwrap().is_none());
        assert!(!f.release(0, first.slot), "another generation");
        assert!(f.flush().unwrap().is_none());
        assert!(f.release(1, first.slot));
        // The first slot catches up with everything since it was written (`sent` checks).
        let fourth = sent(&mut f).unwrap();
        assert_eq!(
            (fourth.slot, fourth.rect, fourth.seq),
            (first.slot, rect(1, 1, 1, 1), 4)
        );
    }

    #[test]
    fn the_cheapest_free_slot_is_reused() {
        let mut f = Frames::default();
        f.paint(&[1; 64], 4, 4, &[]);
        let a = sent(&mut f).unwrap();
        paint(&mut f, 2, rect(0, 0, 1, 1));
        let b = sent(&mut f).unwrap();
        f.release(1, a.slot);
        f.release(1, b.slot);
        // Then `b` lacks one pixel, `a` two and the third slot everything.
        paint(&mut f, 3, rect(1, 0, 1, 1));
        assert_eq!(sent(&mut f).unwrap().slot, b.slot);
    }

    #[test]
    fn the_popup_is_drawn_over_the_view_until_hidden() {
        let mut f = Frames::default();
        f.paint(&[1; 4 * 4 * 4], 4, 4, &[]);
        let first = sent(&mut f).unwrap();
        f.release(1, first.slot);
        // At (2, 1), 3x2 px: the right column falls outside the view.
        f.place_popup(Some((2, 1)));
        assert!(
            f.flush().unwrap().is_none(),
            "nothing to show before its first paint"
        );
        f.paint_popup(&[9; 3 * 2 * 4], 3, 2);
        let shown = sent(&mut f).unwrap();
        assert_eq!(shown.rect, rect(2, 1, 2, 2));
        let px = |f: &mut Frames, slot: u32, x: usize, y: usize| {
            f.shm.as_mut().unwrap().slot(slot as usize)[(y * 4 + x) * 4]
        };
        assert_eq!(
            (px(&mut f, shown.slot, 2, 1), px(&mut f, shown.slot, 3, 2)),
            (9, 9)
        );
        f.release(1, shown.slot);
        // The view repaints under the popup: the popup stays on top.
        f.paint(&[2; 4 * 4 * 4], 4, 4, &[rect(0, 0, 4, 4)]);
        let under = sent(&mut f).unwrap();
        assert_eq!(
            (px(&mut f, under.slot, 0, 0), px(&mut f, under.slot, 2, 1)),
            (2, 9)
        );
        f.release(1, under.slot);
        f.place_popup(None);
        let hidden = sent(&mut f).unwrap();
        assert_eq!(hidden.rect, rect(2, 1, 2, 2));
        assert_eq!(px(&mut f, hidden.slot, 2, 1), 2);
    }

    #[test]
    fn a_new_size_reallocates_the_buffer() {
        let mut f = Frames::default();
        f.paint(&[0; 16], 2, 2, &[]);
        let old = match f.flush().unwrap() {
            Some(Output::Buffer(_, 1, 2, 2, sent)) => sent,
            _ => panic!("expected a buffer"),
        };
        f.paint(&[0; 24], 3, 2, &[]);
        assert!(matches!(
            f.flush().unwrap(),
            Some(Output::Buffer(
                _,
                2,
                3,
                2,
                Sent {
                    rect: Rect { w: 3, h: 2, .. },
                    seq: 2,
                    ..
                }
            ))
        ));
        // The old buffer's slots are not ours any more.
        assert!(!f.release(1, old.slot));
    }
}
