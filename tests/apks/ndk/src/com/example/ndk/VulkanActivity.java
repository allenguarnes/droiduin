package com.example.ndk;

import android.app.NativeActivity;

/**
 * The Vulkan variant of the native activity (libnativevulkan.so, jni/vulkan_app.c),
 * started by MainActivity under -Dndk.vulkan=1. A subclass, as games often declare one.
 */
public class VulkanActivity extends NativeActivity {
}
