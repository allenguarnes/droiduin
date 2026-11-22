//! Lock-free single-producer/single-consumer rings between Java threads and the audio thread.
//!
//! [`ByteRing`] carries PCM: the producer copies straight from Java arrays into its free space
//! and the consumer copies out into the output buffer, so samples move once each way. Its
//! storage is zeroed and 16-byte aligned, so `i16`/`f32` views at frame-aligned positions are
//! valid. [`Queue`] carries small messages (mixer commands, retired samples) by value.
//!
//! Positions are monotonic `u64` counters (they never wrap in practice); the producer owns
//! `write`, the consumer owns `read`, and each publishes with `Release` and reads the other's
//! with `Acquire`. Callers guarantee one producer and one consumer at a time.

use std::{
    alloc::{self, Layout},
    cell::UnsafeCell,
    mem::MaybeUninit,
    ptr::NonNull,
    sync::atomic::{AtomicU64, AtomicUsize, Ordering},
};

/// Zeroed, 16-byte aligned bytes, so frame-aligned `i16`/`f32` views of them are valid.
pub(crate) struct AlignedBuf {
    ptr: NonNull<u8>,
    len: usize,
}

// SAFETY: plain owned memory; access is synchronized by its users.
unsafe impl Send for AlignedBuf {}
// SAFETY: as above.
unsafe impl Sync for AlignedBuf {}

const ALIGN: usize = 16;

impl AlignedBuf {
    pub(crate) fn zeroed(len: usize) -> Self {
        let len = len.max(1);
        let layout = Layout::from_size_align(len, ALIGN).expect("buffer size");
        // SAFETY: the layout has a non-zero size.
        let ptr = unsafe { alloc::alloc_zeroed(layout) };
        let ptr = NonNull::new(ptr).unwrap_or_else(|| alloc::handle_alloc_error(layout));
        Self { ptr, len }
    }

    pub(crate) fn len(&self) -> usize {
        self.len
    }

    pub(crate) fn as_ptr(&self) -> *mut u8 {
        self.ptr.as_ptr()
    }
}

impl Drop for AlignedBuf {
    fn drop(&mut self) {
        // SAFETY: allocated in `zeroed` with this layout.
        unsafe {
            alloc::dealloc(
                self.ptr.as_ptr(),
                Layout::from_size_align_unchecked(self.len, ALIGN),
            );
        }
    }
}

/// Byte ring for PCM frames. Capacity is fixed at creation.
pub(crate) struct ByteRing {
    buf: AlignedBuf,
    cap: usize,
    read: AtomicU64,
    write: AtomicU64,
}

impl ByteRing {
    pub(crate) fn new(cap: usize) -> Self {
        let buf = AlignedBuf::zeroed(cap);
        Self {
            cap: buf.len(),
            buf,
            read: AtomicU64::new(0),
            write: AtomicU64::new(0),
        }
    }

    pub(crate) fn capacity(&self) -> usize {
        self.cap
    }

    /// Bytes the consumer can read.
    pub(crate) fn available(&self) -> usize {
        let w = self.write.load(Ordering::Acquire);
        let r = self.read.load(Ordering::Acquire);
        (w - r) as usize
    }

    /// Bytes the producer can write.
    #[cfg(test)]
    pub(crate) fn free(&self) -> usize {
        self.cap - self.available()
    }

    /// Producer: up to `n` bytes of free space as two contiguous runs (the second after the
    /// wrap), then [`commit_write`](Self::commit_write) the bytes filled.
    ///
    /// # Safety
    /// Only the single producer may call this, and it must not keep the slices past the commit.
    #[allow(clippy::mut_from_ref)]
    pub(crate) unsafe fn write_slices(&self, n: usize) -> (&mut [u8], &mut [u8]) {
        let w = self.write.load(Ordering::Relaxed);
        let r = self.read.load(Ordering::Acquire);
        let n = n.min(self.cap - (w - r) as usize);
        let start = (w % self.cap as u64) as usize;
        let first = n.min(self.cap - start);
        // SAFETY: [start, start+first) and [0, n-first) are free space the consumer won't read
        // until `write` moves past them; the producer is unique.
        unsafe {
            (
                std::slice::from_raw_parts_mut(self.buf.as_ptr().add(start), first),
                std::slice::from_raw_parts_mut(self.buf.as_ptr(), n - first),
            )
        }
    }

    pub(crate) fn commit_write(&self, n: usize) {
        self.write.fetch_add(n as u64, Ordering::Release);
    }

    /// Producer: copies as much of `data` as fits; returns the bytes copied.
    pub(crate) fn push(&self, data: &[u8]) -> usize {
        // SAFETY: `push` is a producer operation; callers serialize producers.
        let (a, b) = unsafe { self.write_slices(data.len()) };
        let n = a.len() + b.len();
        a.copy_from_slice(&data[..a.len()]);
        b.copy_from_slice(&data[a.len()..n]);
        self.commit_write(n);
        n
    }

    /// Consumer: up to `n` readable bytes as two runs; then [`commit_read`](Self::commit_read).
    ///
    /// # Safety
    /// Only the single consumer may call this, and it must not keep the slices past the commit.
    pub(crate) unsafe fn read_slices(&self, n: usize) -> (&[u8], &[u8]) {
        let r = self.read.load(Ordering::Relaxed);
        let w = self.write.load(Ordering::Acquire);
        let n = n.min((w - r) as usize);
        let start = (r % self.cap as u64) as usize;
        let first = n.min(self.cap - start);
        // SAFETY: the bytes were published by the producer's Release on `write` and won't be
        // overwritten until `read` moves past them.
        unsafe {
            (
                std::slice::from_raw_parts(self.buf.as_ptr().add(start), first),
                std::slice::from_raw_parts(self.buf.as_ptr(), n - first),
            )
        }
    }

    pub(crate) fn commit_read(&self, n: usize) {
        self.read.fetch_add(n as u64, Ordering::Release);
    }

    /// Drops all readable bytes.
    ///
    /// # Safety
    /// The consumer must be quiescent (not inside a read) for the duration of the call.
    pub(crate) unsafe fn clear(&self) {
        let w = self.write.load(Ordering::Acquire);
        self.read.store(w, Ordering::Release);
    }
}

/// Fixed-capacity SPSC queue of values.
pub(crate) struct Queue<T> {
    slots: Box<[UnsafeCell<MaybeUninit<T>>]>,
    head: AtomicUsize,
    tail: AtomicUsize,
}

// SAFETY: values move from the producer to the consumer through the atomics.
unsafe impl<T: Send> Send for Queue<T> {}
// SAFETY: as above, under the single-producer/single-consumer contract.
unsafe impl<T: Send> Sync for Queue<T> {}

impl<T> Queue<T> {
    pub(crate) fn new(cap: usize) -> Self {
        Self {
            slots: (0..cap.max(1))
                .map(|_| UnsafeCell::new(MaybeUninit::uninit()))
                .collect(),
            head: AtomicUsize::new(0),
            tail: AtomicUsize::new(0),
        }
    }

    /// Producer: enqueues `value`, or hands it back when full.
    pub(crate) fn push(&self, value: T) -> Result<(), T> {
        let t = self.tail.load(Ordering::Relaxed);
        if t.wrapping_sub(self.head.load(Ordering::Acquire)) == self.slots.len() {
            return Err(value);
        }
        // SAFETY: the slot is free (the consumer is past it) and only the producer writes it.
        unsafe { (*self.slots[t % self.slots.len()].get()).write(value) };
        self.tail.store(t.wrapping_add(1), Ordering::Release);
        Ok(())
    }

    /// Whether no value is queued (exact for the consumer, a snapshot for the producer).
    pub(crate) fn is_empty(&self) -> bool {
        self.head.load(Ordering::Acquire) == self.tail.load(Ordering::Acquire)
    }

    /// Consumer: dequeues the oldest value.
    pub(crate) fn pop(&self) -> Option<T> {
        let h = self.head.load(Ordering::Relaxed);
        if h == self.tail.load(Ordering::Acquire) {
            return None;
        }
        // SAFETY: the producer initialized this slot before publishing `tail`.
        let value = unsafe { (*self.slots[h % self.slots.len()].get()).assume_init_read() };
        self.head.store(h.wrapping_add(1), Ordering::Release);
        Some(value)
    }
}

impl<T> Drop for Queue<T> {
    fn drop(&mut self) {
        while self.pop().is_some() {}
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;

    #[test]
    fn byte_ring_wraps_and_preserves_order() {
        let ring = ByteRing::new(16);
        assert_eq!(ring.push(&[1; 10]), 10);
        let mut out = [0u8; 8];
        // SAFETY: single consumer in this test.
        let (a, b) = unsafe { ring.read_slices(8) };
        out[..a.len()].copy_from_slice(a);
        out[a.len()..a.len() + b.len()].copy_from_slice(b);
        ring.commit_read(8);
        let data: Vec<u8> = (0..14).collect();
        assert_eq!(ring.push(&data), 14);
        assert_eq!(ring.free(), 0);
        assert_eq!(ring.push(&[9]), 0);
        // SAFETY: as above.
        let (a, b) = unsafe { ring.read_slices(16) };
        let got: Vec<u8> = a.iter().chain(b).copied().collect();
        assert_eq!(got[..2], [1, 1]);
        assert_eq!(got[2..], data[..]);
        assert!(!b.is_empty(), "second run after the wrap");
        ring.commit_read(16);
        assert_eq!(ring.available(), 0);
    }

    #[test]
    fn byte_ring_clear_drops_readable() {
        let ring = ByteRing::new(32);
        ring.push(&[3; 20]);
        // SAFETY: no consumer is running.
        unsafe { ring.clear() };
        assert_eq!(ring.available(), 0);
        assert_eq!(ring.free(), 32);
    }

    #[test]
    fn byte_ring_threads_keep_every_byte() {
        let ring = Arc::new(ByteRing::new(64));
        let producer = {
            let ring = ring.clone();
            std::thread::spawn(move || {
                let data: Vec<u8> = (0..=255u8).cycle().take(100_000).collect();
                let mut sent = 0;
                while sent < data.len() {
                    sent += ring.push(&data[sent..(sent + 37).min(data.len())]);
                }
            })
        };
        let mut expect = 0u8;
        let mut got = 0;
        while got < 100_000 {
            // SAFETY: this thread is the only consumer.
            let (a, b) = unsafe { ring.read_slices(29) };
            for &byte in a.iter().chain(b) {
                assert_eq!(byte, expect);
                expect = expect.wrapping_add(1);
            }
            let n = a.len() + b.len();
            ring.commit_read(n);
            got += n;
        }
        producer.join().unwrap();
    }

    #[test]
    fn queue_fifo_full_and_drop() {
        let q = Queue::new(2);
        let item = Arc::new(5);
        q.push(item.clone()).unwrap();
        q.push(item.clone()).unwrap();
        assert!(q.push(item.clone()).is_err());
        assert_eq!(q.pop().as_deref(), Some(&5));
        drop(q);
        assert_eq!(Arc::strong_count(&item), 1, "drop releases queued values");
    }
}
