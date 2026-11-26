//! Read-only private mappings of whole files (APKs, jars of translated classes), shared
//! between readers through `Arc`, so zip readers and table parsers borrow bytes instead of
//! copying them.
//!
//! Most of a mapping is read once: a class's bytes while the VM defines it, an asset while
//! it is copied out, the central directory while the zip index is built. Its pages would
//! stay in the process's RSS for its whole life (with the kernel's fault-around, up to 16
//! pages per read, most never read), so [`Mapping::read_once`] drops them from the process
//! once [`RELEASE_AFTER`] bytes were read (`madvise(MADV_DONTNEED)`). That only unmaps them
//! here: the file's pages stay in the page cache, and a later read maps them again, unchanged.

use std::fs::File;
use std::ops::Range;
use std::os::fd::AsRawFd;
use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};

/// Bytes read from a [`Mapping`] between releases of its pages, each read counting at least
/// [`READ_MIN`]: one `madvise` (a page-table walk and a TLB flush) per 64 class reads, and
/// at once after a large asset.
const RELEASE_AFTER: usize = 1 << 20;

/// What a small read counts toward [`RELEASE_AFTER`]: its pages plus those fault-around maps.
const READ_MIN: usize = 16 << 10;

/// A read-only private mapping of a whole file (an APK, or a jar of classes).
pub(crate) struct Mapping {
    base: *mut libc::c_void,
    len: usize,
    /// Bytes counted by [`Mapping::read_once`] since the last release.
    pending: AtomicUsize,
}

// SAFETY: the mapping is read-only and owned by this value alone until `drop`
// unmaps it; reading it from any thread is safe.
unsafe impl Send for Mapping {}
// SAFETY: as for `Send`; `&Mapping` only reads.
unsafe impl Sync for Mapping {}

impl Mapping {
    /// Maps all of `file`; the mapping outlives the descriptor.
    pub(crate) fn new(file: &File) -> std::io::Result<Mapping> {
        let len = usize::try_from(file.metadata()?.len()).map_err(std::io::Error::other)?;
        if len == 0 {
            return Err(std::io::Error::other("empty file"));
        }
        // SAFETY: a fresh private read-only mapping at an address the kernel
        // picks; nothing else refers to it. APKs and translated jars are replaced
        // by rename, never rewritten in place, so the bytes don't change
        // under the mapping (the old inode stays alive while mapped).
        let base = unsafe {
            libc::mmap(
                std::ptr::null_mut(),
                len,
                libc::PROT_READ,
                libc::MAP_PRIVATE,
                file.as_raw_fd(),
                0,
            )
        };
        if base == libc::MAP_FAILED {
            return Err(std::io::Error::last_os_error());
        }
        Ok(Mapping {
            base,
            len,
            pending: AtomicUsize::new(0),
        })
    }

    /// Notes a read of `len` bytes nobody needs mapped afterwards; once [`RELEASE_AFTER`]
    /// bytes were read, [releases](Self::release) the whole mapping except `keep` (bytes read
    /// often, such as `resources.arsc`). Reads still in progress just fault their pages in
    /// again.
    pub(crate) fn read_once(&self, len: usize, keep: Range<usize>) {
        if self.due(len) {
            self.release_except(keep);
        }
    }

    /// Counts a read of `len` bytes; true for the one that makes the count reach
    /// [`RELEASE_AFTER`], which restarts it.
    fn due(&self, len: usize) -> bool {
        let cost = len.clamp(READ_MIN, RELEASE_AFTER);
        let before = self.pending.fetch_add(cost, Ordering::Relaxed);
        let due = before < RELEASE_AFTER && before.saturating_add(cost) >= RELEASE_AFTER;
        if due {
            self.pending.store(0, Ordering::Relaxed);
        }
        due
    }

    /// Releases the whole mapping except the pages of `keep`.
    pub(crate) fn release_except(&self, keep: Range<usize>) {
        for r in outside(keep, self.len, page_size()) {
            self.release(r);
        }
    }

    /// Drops this process's pages of `range` (page-aligned), so they no longer count in its
    /// RSS. The bytes stay readable: the next read maps the file's page again. A hint:
    /// failure changes nothing.
    fn release(&self, range: Range<usize>) {
        if range.is_empty() {
            return;
        }
        // SAFETY: `range` lies within this read-only private file mapping (`outside`), whose
        // pages are never written, so they are never anonymous copies: MADV_DONTNEED only
        // unmaps them, and a later access maps the unchanged file page again (APKs and jars
        // are replaced by rename, never rewritten in place). No reference to the bytes is
        // invalidated.
        unsafe {
            libc::madvise(
                self.base.cast::<u8>().add(range.start).cast(),
                range.len(),
                libc::MADV_DONTNEED,
            )
        };
    }
}

fn page_size() -> usize {
    // SAFETY: sysconf has no preconditions.
    usize::try_from(unsafe { libc::sysconf(libc::_SC_PAGESIZE) }).unwrap_or(4096)
}

/// The page-aligned ranges of a mapping of `len` bytes (its last page whole) that hold no
/// byte of `keep`: before and after it.
fn outside(keep: Range<usize>, len: usize, page: usize) -> [Range<usize>; 2] {
    let end = len.next_multiple_of(page);
    if keep.is_empty() {
        return [0..end, 0..0];
    }
    let before = keep.start / page * page;
    let after = keep.end.next_multiple_of(page).min(end);
    [0..before, after..end]
}

impl Drop for Mapping {
    fn drop(&mut self) {
        // SAFETY: `base`/`len` are this value's own mapping, unmapped once.
        unsafe { libc::munmap(self.base, self.len) };
    }
}

/// A shared [`Mapping`], as `Cursor` reads it.
#[derive(Clone)]
pub(crate) struct Mapped(pub(crate) Arc<Mapping>);

impl AsRef<[u8]> for Mapped {
    fn as_ref(&self) -> &[u8] {
        // SAFETY: `len` bytes are mapped readable at `base` while the
        // `Mapping` lives, which this `Arc` ensures for the borrow.
        unsafe { std::slice::from_raw_parts(self.0.base.cast::<u8>(), self.0.len) }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn outside_keeps_the_pages_of_keep() {
        assert_eq!(outside(0..0, 10_000, 4096), [0..12_288, 0..0]);
        // Sharing pages with `keep` keeps them whole.
        assert_eq!(outside(5000..9000, 20_000, 4096), [0..4096, 12_288..20_480]);
        assert_eq!(outside(4096..8192, 20_000, 4096), [0..4096, 8192..20_480]);
        assert_eq!(outside(0..20_000, 20_000, 4096), [0..0, 20_480..20_480]);
        assert_eq!(outside(100..200, 300, 4096), [0..0, 4096..4096]);
    }

    #[test]
    fn released_pages_read_back_unchanged() {
        let dir =
            std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/test-mapping");
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("released");
        let bytes: Vec<u8> = (0..100_000u32).map(|i| (i % 251) as u8).collect();
        std::fs::write(&path, &bytes).unwrap();
        let map = Mapped(Arc::new(Mapping::new(&File::open(&path).unwrap()).unwrap()));
        assert_eq!(map.as_ref(), &bytes[..]);
        map.0.read_once(RELEASE_AFTER, 5000..9000);
        assert_eq!(map.as_ref(), &bytes[..]);
        map.0.release_except(0..0);
        assert_eq!(map.as_ref(), &bytes[..]);
    }

    #[test]
    fn releases_after_a_megabyte_of_reads() {
        let dir =
            std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/test-mapping");
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("due");
        std::fs::write(&path, [1u8]).unwrap();
        let map = Mapping::new(&File::open(&path).unwrap()).unwrap();
        // Small reads count READ_MIN each: 64 of them per release.
        for _ in 0..2 {
            assert!((1..64).all(|_| !map.due(100)));
            assert!(map.due(100));
        }
        // A large read releases at once, and restarts the count.
        assert!(!map.due(100));
        assert!(map.due(RELEASE_AFTER));
        assert!(!map.due(100));
    }
}
