package com.example.ndk;

import android.app.NativeActivity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;

/**
 * The Vulkan variant of the native activity (libnativevulkan.so, jni/vulkan_app.c),
 * started by MainActivity under -Dndk.vulkan=1. A subclass, as games often declare one.
 * First it logs the Vulkan features the device reports (tag VulkanFeatures), as engines read
 * them to pick their renderer (Godot).
 */
public class VulkanActivity extends NativeActivity {
    @Override
    protected void onCreate(Bundle state) {
        int level = -1, version = -1, compute = -1;
        for (android.content.pm.FeatureInfo f : getPackageManager().getSystemAvailableFeatures()) {
            if (PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL.equals(f.name)) level = f.version;
            if (PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(f.name)) version = f.version;
            if (PackageManager.FEATURE_VULKAN_HARDWARE_COMPUTE.equals(f.name)) compute = f.version;
        }
        Log.i("VulkanFeatures", "level=" + level + " version=0x" + Integer.toHexString(version)
                + " compute=" + compute + " has=" + getPackageManager().hasSystemFeature(
                        PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x400003)
                + "," + getPackageManager().hasSystemFeature(
                        PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL, level + 1));
        super.onCreate(state);
    }
}
