/*
 * Copyright (C) 2010 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy of
 * the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations under
 * the License
 */

// Derived from AOSP packages/providers/ContactsProvider/src/com/android/providers/contacts/CountryMonitor.java @ android-15.0.0_r36

package com.android.providers.contacts;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.content.Context;

import java.util.Locale;

/**
 * This class monitors the change of country.
 * <p>
 * {@link #getCountryIso()} is used to get the ISO 3166-1 two letters country
 * code of current country.
 */
public class CountryMonitor {
    @NonNull
    private final Context mContext;

    @Nullable
    private final Runnable mUpdateCallback;

    public CountryMonitor(@NonNull Context context) {
        this(context, null);
    }

    public CountryMonitor(@NonNull Context context, @Nullable Runnable updateCallback) {
        mContext = context;
        mUpdateCallback = updateCallback;
    }

    /**
     * Get the current country code
     *
     * @return the ISO 3166-1 two letters country code of current country.
     */
    public synchronized String getCountryIso() {
        // Droiduin: no CountryDetector (it reads the phone network's country, and a computer has
        // none), so the locale's country, AOSP's own fallback.
        return Locale.getDefault().getCountry();
    }
}
