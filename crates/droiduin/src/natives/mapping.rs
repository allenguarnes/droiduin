//! Read-only private mappings of whole files (APKs, jars of translated classes), shared
//! between readers through `Arc`, so zip readers and table parsers borrow bytes instead of
//! copying them.

use std::fs::File;
use std::os::fd::AsRawFd;
use std::sync::Arc;

/// A read-only private mapping of a whole file (an APK, or a jar of classes).
pub(crate) struct Mapping {
    base: *mut libc::c_void,
    len: usize,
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
        Ok(Mapping { base, len })
    }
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
