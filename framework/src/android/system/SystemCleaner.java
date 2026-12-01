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
// Derived from AOSP libcore/luni/src/main/java/android/system/SystemCleaner.java @ android-15.0.0_r36

package android.system;

import java.lang.ref.Cleaner;

/**
 * The process-wide {@link Cleaner}: one shared instance, so the framework and libraries (e.g.
 * uniffi bindings) don't each start a cleaner thread. Cleaning actions must be quick and must
 * not block. It is the JDK's own common cleaner (its "Common-Cleaner" thread runs in every
 * process anyway) where the launcher exported {@code jdk.internal.ref} to the framework, as
 * AOSP's runs on the runtime's existing daemon; else a cleaner of its own.
 */
public final class SystemCleaner {
    private static final Cleaner CLEANER = create();

    private static Cleaner create() {
        try {
            return (Cleaner) Class.forName("jdk.internal.ref.CleanerFactory")
                    .getMethod("cleaner").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return Cleaner.create();
        }
    }

    SystemCleaner() {
    }

    /** Returns the shared cleaner; its thread is a daemon. */
    public static Cleaner cleaner() {
        return CLEANER;
    }
}
