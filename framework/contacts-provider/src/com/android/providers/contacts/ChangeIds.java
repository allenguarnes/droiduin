/*
 * Copyright (C) 2024 The Android Open Source Project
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

// Derived from AOSP packages/providers/ContactsProvider/src/com/android/providers/contacts/ChangeIds.java @ android-15.0.0_r36
package com.android.providers.contacts;

import android.compat.annotation.ChangeId;
import android.compat.annotation.EnabledSince;
import android.os.Build;

/** All the {@link ChangeId} used for the Contacts Provider. */
public class ChangeIds {
    /**
     * Restricts contact creation in specific accounts, starting from
     * {@link android.os.Build.VERSION_CODES#BAKLAVA}.
     * <p>When enabled, this feature prevents the creation of contacts under local or SIM accounts
     * if the default account is associated with a cloud provider.
     */
    @ChangeId
    @EnabledSince(targetSdkVersion = Build.VERSION_CODES.BAKLAVA)
    public static final long RESTRICT_CONTACTS_CREATION_IN_ACCOUNTS = 352312780L;

    /**
     * Droiduin: whether {@link #RESTRICT_CONTACTS_CREATION_IN_ACCOUNTS} is enabled for
     * {@code uid}, as AOSP's CompatChanges.isChangeEnabled decides from its
     * {@link EnabledSince}: the calling package targets {@code BAKLAVA} or later.
     */
    static boolean isChangeEnabled(android.content.Context context, long changeId, int uid) {
        final String[] packages = context.getPackageManager().getPackagesForUid(uid);
        if (changeId != RESTRICT_CONTACTS_CREATION_IN_ACCOUNTS || packages == null) {
            return false;
        }
        for (String pkg : packages) {
            try {
                if (context.getPackageManager().getApplicationInfo(pkg, 0).targetSdkVersion
                        < Build.VERSION_CODES.BAKLAVA) {
                    return false;
                }
            } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                return false;
            }
        }
        return packages.length > 0;
    }
}
