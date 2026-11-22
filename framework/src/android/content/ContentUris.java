/*
 * Copyright (C) 2007 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/content/ContentUris.java @ android-15.0.0_r36

package android.content;

import android.net.Uri;

import java.util.List;

/** Helpers for {@code content:} URIs that end in a row id. */
public class ContentUris {
    public ContentUris() {
    }

    public static Uri.Builder appendId(Uri.Builder p0, long p1) {
        return p0.appendEncodedPath(String.valueOf(p1));
    }

    public static long parseId(Uri p0) {
        String last = p0.getLastPathSegment();
        return last == null ? -1 : Long.parseLong(last);
    }

    public static Uri removeId(Uri p0) {
        // Verify that there is an id to remove.
        String last = p0.getLastPathSegment();
        if (last == null) {
            throw new IllegalArgumentException("No path segments to remove");
        }
        Long.parseLong(last);
        List<String> segments = p0.getPathSegments();
        Uri.Builder builder = p0.buildUpon();
        builder.path(null);
        for (int i = 0; i < segments.size() - 1; i++) {
            builder.appendPath(segments.get(i));
        }
        return builder.build();
    }

    public static Uri withAppendedId(Uri p0, long p1) {
        return appendId(p0.buildUpon(), p1).build();
    }
}
