//! The `/proc/cpuinfo` of an app whose native code all runs through the bridge: the CPU its
//! code runs on is the bridge's arm64 guest, not the host's x86_64 one, and the file says
//! what that guest is, as the other ways to ask do. On Android, ART's native bridge binds the
//! bridge's own text over `/proc/cpuinfo` in such an app's mount namespace
//! (`MountCpuinfo` in `art/libnativebridge/native_bridge.cc`); Berberis serves it to guest
//! code itself only on an Android host (`TryTranslateProcCpuinfoPath` in
//! `kernel_api/open_emulation.cc`), so here the sandbox binds this text
//! (`crate::sandbox`), and the app's Java code and its guest code read the same file.
//!
//! What it lists is what the guest really executes, as the guest's other readers say it:
//! `Features` is the guest's `AT_HWCAP` (`guest_loader/arm64/guest_loader_arch.cc`, with
//! `bridge/patches/0027-mrs-id-registers.patch`; no `AT_HWCAP2` bit is set), and the
//! implementer, variant, part and revision are its `MIDR_EL1` (Cortex-A53 r0p4,
//! `cpu_emulation/interpreter/arm64/interpreter.h`). BogoMIPS is the 19.2 MHz counter
//! `CNTVCT_EL0` reads (`CNTFRQ_EL0`), as the arm64 kernel prints it. One block per online
//! host CPU, in the arm64 kernel's layout (`arch/arm64/kernel/cpuinfo.c` `c_show`).

use std::fmt::Write as _;

/// The guest's features, in the kernel's `hwcap_str` order: the bits of its `AT_HWCAP`
/// (fp, asimd, aes, pmull, sha1, sha2, crc32, atomics, cpuid).
const FEATURES: &str = "fp asimd aes pmull sha1 sha2 crc32 atomics cpuid";

/// The guest's `MIDR_EL1`: implementer `A` (Arm), variant 0, part 0xd03 (Cortex-A53),
/// revision 4.
const MIDR: u32 = 0x410F_D034;

/// The text for this host's online CPUs.
pub(crate) fn text() -> String {
    // SAFETY: sysconf(3) takes no pointers.
    let online = unsafe { libc::sysconf(libc::_SC_NPROCESSORS_ONLN) };
    text_for(usize::try_from(online).unwrap_or(1).max(1))
}

fn text_for(cpus: usize) -> String {
    let mut out = String::with_capacity(cpus * 200);
    for cpu in 0..cpus {
        let _ = write!(
            out,
            "processor\t: {cpu}\nBogoMIPS\t: 38.40\nFeatures\t: {FEATURES}\n\
             CPU implementer\t: {:#04x}\nCPU architecture: 8\nCPU variant\t: {:#x}\n\
             CPU part\t: {:#05x}\nCPU revision\t: {}\n\n",
            MIDR >> 24,
            (MIDR >> 20) & 0xf,
            (MIDR >> 4) & 0xfff,
            MIDR & 0xf,
        );
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn one_block_per_cpu_in_the_kernel_layout() {
        let text = text_for(2);
        let block = "\
processor\t: 1
BogoMIPS\t: 38.40
Features\t: fp asimd aes pmull sha1 sha2 crc32 atomics cpuid
CPU implementer\t: 0x41
CPU architecture: 8
CPU variant\t: 0x0
CPU part\t: 0xd03
CPU revision\t: 4

";
        assert!(text.starts_with("processor\t: 0\n"));
        assert!(text.ends_with(block), "{text}");
        assert_eq!(text.len(), 2 * block.len());
    }
}
