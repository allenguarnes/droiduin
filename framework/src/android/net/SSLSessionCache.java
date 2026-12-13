/*
 * Copyright (C) 2009 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/net/SSLSessionCache.java @ android-15.0.0_r36

package android.net;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;

/**
 * A persistent TLS client session cache directory. AOSP hands it to Conscrypt's file-backed
 * session cache; our sockets are SunJSSE's, which keeps its own in-memory client session cache,
 * so this only prepares and checks the directory the way Conscrypt's
 * {@code FileClientSessionCache.usingDirectory} does, and {@link SSLCertificateSocketFactory}
 * ignores it.
 */
public final class SSLSessionCache {
    private static final String TAG = "SSLSessionCache";

    /** The cache directory, or null when the Context constructor could not create it. */
    final File mDirectory;

    /**
     * A cache in {@code dir}, created if missing.
     *
     * @throws IOException if {@code dir} is not a writable directory and can't be created
     */
    public SSLSessionCache(File dir) throws IOException {
        mDirectory = usingDirectory(dir);
    }

    /** A cache in the app's private {@code sslcache} directory; failures are only logged. */
    public SSLSessionCache(Context context) {
        File dir = context.getDir("sslcache", Context.MODE_PRIVATE);
        File cache = null;
        try {
            cache = usingDirectory(dir);
        } catch (IOException e) {
            Log.w(TAG, "Unable to create SSL session cache in " + dir, e);
        }
        mDirectory = cache;
    }

    private static File usingDirectory(File directory) throws IOException {
        boolean exists = directory.exists();
        if (exists && !directory.isDirectory()) {
            throw new IOException(directory + " exists but is not a directory.");
        }
        if (exists) {
            if (!directory.canWrite()) {
                throw new IOException(directory + " exists but cannot write.");
            }
        } else if (!directory.mkdirs()) {
            throw new IOException("Creation of " + directory + " directory failed.");
        }
        return directory;
    }
}
