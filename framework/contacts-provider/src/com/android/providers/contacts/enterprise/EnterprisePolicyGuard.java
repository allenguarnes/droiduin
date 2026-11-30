/*
 * Copyright (C) 2016 The Android Open Source Project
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

// Derived from AOSP packages/providers/ContactsProvider/src/com/android/providers/contacts/enterprise/EnterprisePolicyGuard.java @ android-15.0.0_r36

package com.android.providers.contacts.enterprise;

import android.annotation.NonNull;
import android.content.Context;
import android.net.Uri;

import com.android.providers.contacts.ContactsProvider2;
import com.android.providers.contacts.ProfileAwareUriMatcher;

import com.google.common.annotations.VisibleForTesting;


/**
 * Digest contacts policy from DevcicePolicyManager and guard enterprise uri
 */
public class EnterprisePolicyGuard {
    private static final boolean VERBOSE_LOGGING = ContactsProvider2.VERBOSE_LOGGING;
    private static final String TAG = ContactsProvider2.TAG;

    private static final ProfileAwareUriMatcher sUriMatcher = ContactsProvider2.sUriMatcher;

    final private Context mContext;

    public EnterprisePolicyGuard(Context context) {
        mContext = context;
    }

    /**
     * Check if cross profile query is allowed for the given uri
     *
     * @param uri Uri that we want to check.
     * @param callingPackage Name of the client package that called CP2 in the other profile
     * @return True if cross profile query is allowed for this uri
     */
    public boolean isCrossProfileAllowed(@NonNull Uri uri, @NonNull String callingPackage) {
        // Droiduin: no managed profile, so no other profile's Contacts Storage asks.
        return false;
    }

    /**
     * Check if uri is a cross profile query with directory param supported.
     *
     * @param uri Uri that we want to check.
     * @return True if it is an enterprise uri.
     */
    @VisibleForTesting
    protected boolean isCrossProfileDirectorySupported(@NonNull Uri uri) {
        final int uriCode = sUriMatcher.match(uri);
        return isDirectorySupported(uriCode);
    }

    public boolean isValidEnterpriseUri(@NonNull Uri uri) {
        final int uriCode = sUriMatcher.match(uri);
        return isValidEnterpriseUri(uriCode);
    }

    private static boolean isDirectorySupported(int uriCode) {
        switch(uriCode) {
            case ContactsProvider2.PHONE_LOOKUP:
            case ContactsProvider2.EMAILS_LOOKUP:
            case ContactsProvider2.CONTACTS_FILTER:
            case ContactsProvider2.PHONES_FILTER:
            case ContactsProvider2.CALLABLES_FILTER:
            case ContactsProvider2.EMAILS_FILTER:
            case ContactsProvider2.DIRECTORY_FILE_ENTERPRISE:
                return true;
            default:
                return false;
        }
    }

    private static boolean isValidEnterpriseUri(int uriCode) {
        switch (uriCode) {
            case ContactsProvider2.PHONE_LOOKUP_ENTERPRISE:
            case ContactsProvider2.EMAILS_LOOKUP_ENTERPRISE:
            case ContactsProvider2.CONTACTS_ENTERPRISE:
            case ContactsProvider2.CONTACTS_FILTER_ENTERPRISE:
            case ContactsProvider2.PHONES_ENTERPRISE:
            case ContactsProvider2.PHONES_FILTER_ENTERPRISE:
            case ContactsProvider2.CALLABLES_FILTER_ENTERPRISE:
            case ContactsProvider2.EMAILS_FILTER_ENTERPRISE:
            case ContactsProvider2.DIRECTORIES_ENTERPRISE:
            case ContactsProvider2.DIRECTORIES_ID_ENTERPRISE:
            case ContactsProvider2.DIRECTORY_FILE_ENTERPRISE:
                return true;
            default:
                return false;
        }
    }

    protected boolean isContactRemoteSearchUserSettingEnabled() {
        // Droiduin: no managed profile to search.
        return false;
    }

}
