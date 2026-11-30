/*
 * Copyright (C) 2008 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/util/TimeUtils.java @ android-15.0.0_r36
// (isTimeBetween).

package android.util;

/**
 * Time zone helpers. The time zone database is the host JDK's ({@code java.time}'s rules), so
 * its version is the JDK's tzdata release ({@code 2025b}...), the same kind of name Android's
 * ICU data reports.
 */
public class TimeUtils {
    TimeUtils() {
    }
    public static java.util.TimeZone getTimeZone(int p0, boolean p1, long p2, String p3) {
        throw new droiduin.NotImplemented("android.util.TimeUtils#getTimeZone(int,boolean,long,java.lang.String)");
    }
    public static String getTimeZoneDatabaseVersion() {
        return java.time.zone.ZoneRulesProvider.getVersions("UTC").lastKey();
    }
    public static java.util.List<java.lang.String> getTimeZoneIdsForCountryCode(String p0) {
        throw new droiduin.NotImplemented("android.util.TimeUtils#getTimeZoneIdsForCountryCode(java.lang.String)");
    }
    public static boolean isTimeBetween(java.time.LocalTime reference,
            java.time.LocalTime start, java.time.LocalTime end) {
        //    ////////E----+-----S////////
        if ((reference.isBefore(start) && reference.isAfter(end)
                //    -----+----S//////////E------
                || (reference.isBefore(end) && reference.isBefore(start) && start.isBefore(end))
                //    ---------S//////////E---+---
                || (reference.isAfter(end) && reference.isAfter(start)) && start.isBefore(end))) {
            return false;
        } else {
            return true;
        }
    }
}
