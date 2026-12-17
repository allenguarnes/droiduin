//! What the GPU backends keep in Skia's resource cache, as Android's HWUI decides it (AOSP
//! `libs/hwui/renderthread/CacheManager.cpp` and `MemoryPolicy.h`): a budget sized from the
//! largest window ([`budget`]), resources no frame used for [`RETAIN`] freed while frames keep
//! coming ([`GpuCache::frame`]), and everything unlocked freed once rendering goes idle
//! ([`purge`]).
//!
//! The cache holds the textures of drawn bitmaps (until the bitmap is freed, then as scratch
//! for reuse), kept hardware layers, offscreen layers and glyph atlases. Skia's own default
//! budget is 256 MB: with frames always coming (a playing video), scrolled-away images used to
//! stay until that budget was reached. On an integrated GPU the cache is system memory.

use std::time::{Duration, Instant};

use skia_safe::gpu::PurgeResourceOptions;

use super::Backend;

/// How long rendering stays idle before the GPU cache is purged ([`purge`]).
pub(super) const PURGE_AFTER: Duration = Duration::from_secs(5);

/// Bytes of budget per pixel of the largest window: 12 screens of 4-byte pixels, HWUI's
/// `surfaceSizeMultiplier`. HWUI multiplies the display's area; a desktop window is smaller
/// than the display, so the floor matters more here.
const BYTES_PER_PX: u64 = 12 * 4;

/// [`BYTES_PER_PX`] on a machine with little RAM ([`crate::mem_trim::low_ram`]): 5 screens, as
/// HWUI's policy for the smallest devices (`sExtremeLowRam`). Still above the about four
/// screens under which a feed uploads again what it scrolls back to (see [`FLOOR`]).
const LOW_RAM_BYTES_PER_PX: u64 = 5 * 4;

/// The least budget: about four screens of a 1080p window. Below it a feed of full-width
/// images uploads again what it scrolls back to (measured on a Radeon 890M: 16 and 32 MB
/// re-uploaded on every return, 64 MB not).
const FLOOR: usize = 64 << 20;

/// The most: Skia's own default.
const CEILING: usize = 256 << 20;

/// Resources no frame used for this long are freed while drawing goes on (HWUI's
/// `minimumResourceRetention`). Drawing them again later uploads them again, as after an idle
/// [`purge`].
const RETAIN: Duration = Duration::from_secs(10);

/// How often [`GpuCache::frame`] looks for resources older than [`RETAIN`].
const CLEANUP_EVERY: Duration = Duration::from_secs(1);

/// The cache budget for a largest window of `px` buffer pixels, on a machine with little RAM
/// or not.
fn budget(px: u64, low_ram: bool) -> usize {
    let per_px = match low_ram {
        true => LOW_RAM_BYTES_PER_PX,
        false => BYTES_PER_PX,
    };
    usize::try_from(px.saturating_mul(per_px))
        .unwrap_or(usize::MAX)
        .clamp(FLOOR, CEILING)
}

/// The render thread's cache bookkeeping: window sizes for the budget, and when old resources
/// were last looked for.
pub(super) struct GpuCache {
    /// Buffer pixels of each window by id (0: removed, or no frame yet).
    areas: Vec<u64>,
    cleaned: Instant,
}

impl GpuCache {
    pub(super) fn new() -> GpuCache {
        GpuCache {
            areas: Vec::new(),
            cleaned: Instant::now(),
        }
    }

    /// After a frame of `width × height` px on `window`: keeps the budget at the largest
    /// window's, frees what no frame used for [`RETAIN`] (at most every [`CLEANUP_EVERY`]),
    /// and publishes the cache's size.
    pub(super) fn frame(
        &mut self,
        backend: &mut dyn Backend,
        window: usize,
        width: u32,
        height: u32,
    ) {
        if self.areas.len() <= window {
            self.areas.resize(window + 1, 0);
        }
        self.areas[window] = u64::from(width) * u64::from(height);
        if let Some(context) = backend.gpu() {
            let largest = self.areas.iter().copied().max().unwrap_or(0);
            let wanted = budget(largest, crate::mem_trim::low_ram());
            // Read back from the context, so a backend switched since gets it too.
            if context.resource_cache_limit() != wanted {
                context.set_resource_cache_limit(wanted);
            }
            if self.cleaned.elapsed() >= CLEANUP_EVERY {
                self.cleaned = Instant::now();
                context.perform_deferred_cleanup(RETAIN, PurgeResourceOptions::AllResources);
                crate::natives::graphics::hardware::sweep();
            }
        }
        publish(backend);
    }

    /// Forgets a removed window's size; the budget follows at the next frame.
    pub(super) fn remove(&mut self, window: usize) {
        if let Some(area) = self.areas.get_mut(window) {
            *area = 0;
        }
    }
}

/// Frees the GPU resources Skia keeps cached for reuse but no frame holds: textures, buffers
/// and scratch render targets. Atlases and pipelines stay, so the next frame costs about the
/// same (measured within run-to-run noise). The context is current: the GL backend leaves it
/// so after every frame and window removal.
pub(super) fn purge(backend: &mut dyn Backend) {
    if let Some(context) = backend.gpu() {
        crate::natives::graphics::hardware::sweep();
        context.purge_unlocked_resources(PurgeResourceOptions::AllResources);
        // Completes the frees the GPU still had to sign off.
        context.flush_submit_and_sync_cpu().ok();
    }
    publish(backend);
}

/// Hands the GPU cache's size to the native memory statistics, when they are on.
fn publish(backend: &mut dyn Backend) {
    if crate::natives::native_stats::on()
        && let Some(context) = backend.gpu()
    {
        crate::natives::native_stats::publish_gpu_cache(
            context.resource_cache_usage().resource_bytes,
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn budget_is_twelve_screens_of_the_largest_window() {
        // A 1920×1200 window: 12 × 4 bytes × 2.3 Mpx.
        assert_eq!(budget(1920 * 1200, false), 1920 * 1200 * 48);
    }

    #[test]
    fn small_windows_get_the_floor() {
        assert_eq!(budget(0, false), FLOOR);
        assert_eq!(budget(420 * 900, false), FLOOR);
    }

    #[test]
    fn large_windows_stop_at_skias_default() {
        assert_eq!(budget(3840 * 2160, false), CEILING);
        assert_eq!(budget(u64::MAX, false), CEILING);
    }

    #[test]
    fn little_ram_means_five_screens_with_the_same_floor() {
        assert_eq!(budget(3840 * 2160, true), 3840 * 2160 * 20);
        assert_eq!(budget(1920 * 1080, true), FLOOR);
    }
}
