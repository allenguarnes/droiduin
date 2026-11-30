package droiduin.app;

import android.content.pm.PackageManager;

/**
 * The Vulkan features the device reports ({@code android.hardware.vulkan.level},
 * {@code .version}, {@code .compute}), with their versions: those of the host's GPU that
 * presents to the app's display, derived as Android's CTS derives them (the natives:
 * {@code crate::natives::vulkan_features}). None in headless runs or without such a GPU.
 * Probed once per process, when first asked.
 */
final class VulkanFeatures {
    static {
        droiduin.Native.bind(VulkanFeatures.class);
    }

    private VulkanFeatures() {}

    /** {level, version, compute (-1: none)}, or null; probed on first use. */
    private static final class Probe {
        static final int[] VALUES = "1".equals(System.getProperty("droiduin.headless"))
                ? null : nProbe();
    }

    /** The feature's version, or -1 when it isn't reported (or isn't a Vulkan feature). */
    static int version(String name) {
        int i = switch (name) {
            case PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL -> 0;
            case PackageManager.FEATURE_VULKAN_HARDWARE_VERSION -> 1;
            case PackageManager.FEATURE_VULKAN_HARDWARE_COMPUTE -> 2;
            default -> -1;
        };
        int[] values = i < 0 ? null : Probe.VALUES;
        return values == null ? -1 : values[i];
    }

    /** The reported features' names, in the order of {@link #version}. */
    static final String[] NAMES = {
        PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL,
        PackageManager.FEATURE_VULKAN_HARDWARE_VERSION,
        PackageManager.FEATURE_VULKAN_HARDWARE_COMPUTE,
    };

    private static native int[] nProbe();
}
