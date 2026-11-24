/*
 * Copyright (C) 2019 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/core/java/android/content/res/loader/ResourcesProvider.java @ android-15.0.0_r36
package android.content.res.loader;

/**
 * Resources a {@link ResourcesLoader} adds. Only {@code resources.arsc} tables are supported
 * ({@link #loadFromTable}, without an {@link AssetsProvider}): their simple values (colors,
 * dimensions, integers, booleans, references; not strings or bags) take precedence over the
 * APKs'. APKs, directories, splits, overlays and assets providers are not implemented.
 */
public class ResourcesProvider implements java.lang.AutoCloseable, java.io.Closeable {
    private final Object mLock = new Object();
    private final byte[] mTable;
    private boolean mOpen = true;
    private int mOpenCount;

    ResourcesProvider() {
        mTable = null;
    }

    private ResourcesProvider(byte[] table) {
        mTable = table;
    }

    /** The whole {@code resources.arsc} this provider loaded. */
    @droiduin.Internal
    public byte[] getTable() {
        return mTable;
    }
    public void close() {
        synchronized (mLock) {
            if (!mOpen) {
                return;
            }
            if (mOpenCount != 0) {
                throw new IllegalStateException("Failed to close provider used by " + mOpenCount
                        + " ResourcesLoader instances");
            }
            mOpen = false;
        }
    }
    public static android.content.res.loader.ResourcesProvider empty(android.content.res.loader.AssetsProvider p0) {
        throw new droiduin.NotImplemented("android.content.res.loader.ResourcesProvider#empty(android.content.res.loader.AssetsProvider)");
    }
    public static android.content.res.loader.ResourcesProvider loadFromApk(android.os.ParcelFileDescriptor p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.loader.ResourcesProvider#loadFromApk(android.os.ParcelFileDescriptor)");
    }
    public static android.content.res.loader.ResourcesProvider loadFromApk(android.os.ParcelFileDescriptor p0, android.content.res.loader.AssetsProvider p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.loader.ResourcesProvider#loadFromApk(android.os.ParcelFileDescriptor,android.content.res.loader.AssetsProvider)");
    }
    public static android.content.res.loader.ResourcesProvider loadFromDirectory(String p0, android.content.res.loader.AssetsProvider p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.loader.ResourcesProvider#loadFromDirectory(java.lang.String,android.content.res.loader.AssetsProvider)");
    }
    public static android.content.res.loader.ResourcesProvider loadFromSplit(android.content.Context p0, String p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.loader.ResourcesProvider#loadFromSplit(android.content.Context,java.lang.String)");
    }
    public static android.content.res.loader.ResourcesProvider loadFromTable(android.os.ParcelFileDescriptor p0, android.content.res.loader.AssetsProvider p1) throws java.io.IOException {
        if (p1 != null) {
            throw new droiduin.NotImplemented("android.content.res.loader.ResourcesProvider#loadFromTable: an AssetsProvider");
        }
        // As AOSP: the whole file from its start, wherever the descriptor's offset is.
        java.nio.channels.FileChannel ch =
                new java.io.FileInputStream(p0.getFileDescriptor()).getChannel();
        long size = ch.size();
        if (size > Integer.MAX_VALUE) {
            throw new java.io.IOException("Table too large: " + size);
        }
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate((int) size);
        while (buf.hasRemaining()) {
            if (ch.read(buf, buf.position()) < 0) {
                throw new java.io.IOException("Table truncated");
            }
        }
        return new ResourcesProvider(buf.array());
    }
    public static android.content.res.loader.ResourcesProvider loadOverlay(android.content.om.OverlayInfo p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.loader.ResourcesProvider#loadOverlay(android.content.om.OverlayInfo)");
    }

    @droiduin.Internal
    public void incrementRefCount() {
        synchronized (mLock) {
            if (!mOpen) {
                throw new IllegalStateException("Operation failed: resources provider is closed");
            }
            mOpenCount++;
        }
    }

    @droiduin.Internal
    public void decrementRefCount() {
        synchronized (mLock) {
            mOpenCount--;
        }
    }
}
