/*
 * Copyright (C) 2011 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/database/sqlite/SQLiteGlobal.java @ android-15.0.0_r36

package android.database.sqlite;

/**
 * Provides access to SQLite functions that affect all database connection,
 * such as memory management.
 *
 * The native code associated with SQLiteGlobal also sets global configuration options
 * using sqlite3_config() then calls sqlite3_initialize() when the natives register, before
 * any framework or application code runs.
 *
 * The defaults are AOSP's {@code core/res/res/values/config.xml} values; there are no
 * {@code debug.sqlite.*} system property overrides.
 */
final class SQLiteGlobal {
    static {
        droiduin.Native.bind(SQLiteGlobal.class);
    }

    static final String SYNC_MODE_FULL = "FULL";

    static final String WIPE_CHECK_FILE_SUFFIX = "-wipecheck";

    private static native int nativeReleaseMemory();

    /** Overrides the default and WAL sync modes when set. */
    static volatile String sDefaultSyncMode;

    private SQLiteGlobal() {
    }

    /**
     * Attempts to release memory by pruning the SQLite page cache and other
     * internal data structures.
     *
     * @return The number of bytes that were freed.
     */
    static int releaseMemory() {
        return nativeReleaseMemory();
    }

    /** Gets the default page size to use when creating a database. */
    static int getDefaultPageSize() {
        return 4096;
    }

    /** Gets the default journal mode when WAL is not in use. */
    static String getDefaultJournalMode() {
        return "TRUNCATE";
    }

    /** Gets the journal size limit in bytes. */
    static int getJournalSizeLimit() {
        return 524288;
    }

    /** Gets the default database synchronization mode when WAL is not in use. */
    static String getDefaultSyncMode() {
        String defaultMode = sDefaultSyncMode;
        return defaultMode != null ? defaultMode : "FULL";
    }

    /** Gets the database synchronization mode when in WAL mode. */
    static String getWALSyncMode() {
        String defaultMode = sDefaultSyncMode;
        return defaultMode != null ? defaultMode : "NORMAL";
    }

    /** Gets the WAL auto-checkpoint integer in database pages. */
    static int getWALAutoCheckpoint() {
        return 100;
    }

    /** Gets the connection pool size when in WAL mode. */
    static int getWALConnectionPoolSize() {
        return 4;
    }

    /** The default number of milliseconds that SQLite connection is allowed to be idle. */
    static int getIdleConnectionTimeout() {
        return 30000;
    }

    /** When opening a database, if the WAL file is larger than this size, we'll truncate it. */
    static long getWALTruncateSize() {
        final long setting = SQLiteCompatibilityWalFlags.getTruncateSize();
        return setting >= 0 ? setting : 1048576;
    }

    static boolean checkDbWipe() {
        return false;
    }
}
