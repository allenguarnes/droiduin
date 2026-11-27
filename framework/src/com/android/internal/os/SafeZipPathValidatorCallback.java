/*
 * Copyright (C) 2022 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/com/android/internal/os/SafeZipPathValidatorCallback.java @ android-15.0.0_r36

package com.android.internal.os;

import dalvik.system.ZipPathValidator;

import java.io.File;
import java.util.zip.ZipException;

/**
 * A child implementation of the {@link dalvik.system.ZipPathValidator.Callback} that removes
 * the risk of zip path traversal vulnerabilities: entry names that start with "/" or have a
 * ".." name element throw {@link ZipException}. Set for apps targeting Android 14 or later.
 */
public class SafeZipPathValidatorCallback implements ZipPathValidator.Callback {
    @Override
    public void onZipEntryAccess(String path) throws ZipException {
        if (path.startsWith("/")) {
            throw new ZipException("Invalid zip entry path: " + path);
        }
        if (path.contains("..")) {
            // If the string does contain "..", break it down into its actual name elements to
            // ensure it actually contains ".." as a name, not just a name like "foo..bar" or
            // even "foo..", which should be fine.
            File file = new File(path);
            while (file != null) {
                if (file.getName().equals("..")) {
                    throw new ZipException("Invalid zip entry path: " + path);
                }
                file = file.getParentFile();
            }
        }
    }
}
