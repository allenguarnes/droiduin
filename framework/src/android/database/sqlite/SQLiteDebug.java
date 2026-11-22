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

// Derived from AOSP frameworks/base/core/java/android/database/sqlite/SQLiteDebug.java @ android-15.0.0_r36

package android.database.sqlite;

/**
 * Debugging switches of the SQLite classes. AOSP reads them from {@code log.tag.*} and
 * {@code db.log.*} properties; here they are off. Stats and dumps are not supported.
 */
final class SQLiteDebug {
    private SQLiteDebug() {
    }

    static final class NoPreloadHolder {
        /** Log SQL errors and the SQLite log. */
        static final boolean DEBUG_SQL_LOG = false;

        /** Log every SQL statement. */
        static final boolean DEBUG_SQL_STATEMENTS = false;

        /** Log statement execution times. */
        static final boolean DEBUG_SQL_TIME = false;

        /** Log slow queries. */
        static final boolean DEBUG_LOG_SLOW_QUERIES = false;

        /** Log details of each operation. */
        static final boolean DEBUG_LOG_DETAILED = false;

        /** Reject double-quoted string literals. */
        static final boolean NO_DOUBLE_QUOTED_STRS = false;
    }

    static boolean shouldLogSlowQuery(long elapsedTimeMillis) {
        return false;
    }
}
