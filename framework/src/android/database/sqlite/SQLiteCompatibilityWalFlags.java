/*
 * Copyright (C) 2017 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/database/sqlite/SQLiteCompatibilityWalFlags.java @ android-15.0.0_r36

package android.database.sqlite;

/**
 * Settings of the legacy "compatibility WAL" mode, in which databases whose app did not choose
 * a journal mode use WAL with one connection. AOSP reads them from the global setting
 * {@code sqlite_compatibility_wal_flags}, which is unset by default; here they are fixed to
 * that default: compatibility WAL off (the platform journal mode unless the app enables WAL),
 * with the platform WAL sync mode and truncate size.
 */
final class SQLiteCompatibilityWalFlags {
    private SQLiteCompatibilityWalFlags() {
    }

    static boolean isLegacyCompatibilityWalEnabled() {
        return false;
    }

    static String getWALSyncMode() {
        return SQLiteGlobal.getWALSyncMode();
    }

    static long getTruncateSize() {
        return -1;
    }
}
