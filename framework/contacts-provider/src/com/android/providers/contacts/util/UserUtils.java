/*
 * Copyright (C) 2014 The Android Open Source Project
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
 * limitations under the License
 */

// Derived from AOSP packages/providers/ContactsProvider/src/com/android/providers/contacts/util/UserUtils.java @ android-15.0.0_r36
package com.android.providers.contacts.util;

import com.android.providers.contacts.ContactsProvider2;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.UserHandle;
import android.os.UserManager;
import android.util.Log;

/**
 * Droiduin: one user, as a phone with no work or clone profile. AOSP asks the user manager for
 * the current user, its managed (corp) profile and its parent profile; Droiduin has none of
 * them, so the corp user is never there ({@code -1}), nobody uses a parent's contacts and there
 * is no parent profile.
 */
public final class UserUtils {
    public static final String TAG = ContactsProvider2.TAG;

    public static final boolean VERBOSE_LOGGING = Log.isLoggable(TAG, Log.VERBOSE);

    private UserUtils() {
    }

    public static UserManager getUserManager(Context context) {
        return (UserManager) context.getSystemService(Context.USER_SERVICE);
    }

    public static int getCurrentUserHandle(Context context) {
        return android.os.Process.myUserHandle().getIdentifier();
    }

    /**
     * @return the user ID of the corp user that is linked to the current user,
     *         if any. If there's no such user returns -1.
     */
    public static int getCorpUserId(Context context) {
        return -1;
    }

    public static boolean shouldUseParentsContacts(Context context) {
        return false;
    }

    public static boolean shouldUseParentsContacts(Context context, UserHandle userHandle) {
        return false;
    }

    /**
     * Checks if the input profile user is the parent of the other user
     * @return True if user1 is the parent profile of user2, false otherwise
     */
    public static boolean isParentUser(Context context, UserHandle user1, UserHandle user2) {
        return false;
    }

    /** The parent profile of this user: none. */
    public static UserHandle getProfileParentUser(Context context) {
        return null;
    }

    /**
     * AOSP's hidden {@code ContentProvider.maybeAddUserId}: {@code uri} addressed to the provider
     * of user {@code userId} ({@code userId@authority}).
     */
    public static Uri maybeAddUserId(Uri uri, int userId) {
        if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            return uri;
        }
        String authority = uri.getEncodedAuthority();
        if (authority == null || authority.contains("@")) {
            return uri;
        }
        return uri.buildUpon().encodedAuthority(userId + "@" + authority).build();
    }
}
