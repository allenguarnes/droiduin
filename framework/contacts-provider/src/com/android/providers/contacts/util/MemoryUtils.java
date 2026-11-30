/*
 * Copyright (C) 2012 The Android Open Source Project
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

// Derived from AOSP packages/providers/ContactsProvider/src/com/android/providers/contacts/util/MemoryUtils.java @ android-15.0.0_r36

package com.android.providers.contacts.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class MemoryUtils {
    private MemoryUtils() {
    }

    private static long sTotalMemorySize = -1;

    /**
     * Returns the amount of RAM available to the Linux kernel, i.e. whatever is left after all the
     * other chips stake their claim, including GPUs, DSPs, cell radios, and any other greedy chips
     * (in other words: this is probably less than the "RAM: 1 GB" that was printed on the
     * box in far too big letters)
     */
    public static long getTotalMemorySize() {
        if (sTotalMemorySize < 0) {
            // Droiduin: the "MemTotal" value from /proc/meminfo, as AOSP's MemInfoReader reads it
            // (hidden).
            sTotalMemorySize = 0;
            try {
                for (String line : Files.readAllLines(Path.of("/proc/meminfo"))) {
                    if (line.startsWith("MemTotal:")) {
                        sTotalMemorySize = 1024 * Long.parseLong(
                                line.substring(9).replace("kB", "").trim());
                        break;
                    }
                }
            } catch (IOException | NumberFormatException e) {
                // Unknown: treated as a small device.
            }
        }
        return sTotalMemorySize;
    }
}
