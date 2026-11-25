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
// Derived from AOSP frameworks/base/location/lib/java/com/android/location/provider/ProviderRequestUnbundled.java @ android-15.0.0_r36

package com.android.location.provider;

import android.location.LocationRequest;
import android.os.WorkSource;

import java.util.Collections;
import java.util.List;

/**
 * Represents a provider request for unbundled applications.
 *
 * <p>IMPORTANT: This class is effectively a public API for unbundled applications, and must remain
 * API stable.
 */
public final class ProviderRequestUnbundled {

    /**
     * Represents a disabled request.
     */
    public static final long INTERVAL_DISABLED = Long.MAX_VALUE;

    // Droiduin: the fields of AOSP's ProviderRequest (a system API Droiduin doesn't have),
    // which no system service sends here (see LocationProviderBase).
    private final long mIntervalMillis;
    private final int mQuality;
    private final long mMaxUpdateDelayMillis;
    private final boolean mLowPower;
    private final boolean mLocationSettingsIgnored;
    private final WorkSource mWorkSource;

    ProviderRequestUnbundled(long intervalMillis, int quality, long maxUpdateDelayMillis,
            boolean lowPower, boolean locationSettingsIgnored, WorkSource workSource) {
        mIntervalMillis = intervalMillis;
        mQuality = quality;
        mMaxUpdateDelayMillis = maxUpdateDelayMillis;
        mLowPower = lowPower;
        mLocationSettingsIgnored = locationSettingsIgnored;
        mWorkSource = workSource;
    }

    /**
     * True if this is an active request with a valid location reporting interval, false if this
     * request is inactive and does not require any locations to be reported.
     */
    public boolean getReportLocation() {
        return mIntervalMillis != INTERVAL_DISABLED;
    }

    /**
     * The interval at which a provider should report location. Will return
     * {@link #INTERVAL_DISABLED} for an inactive request.
     */
    public long getInterval() {
        return mIntervalMillis;
    }

    /**
     * The quality hint for this location request. The quality hint informs the provider how it
     * should attempt to manage any accuracy vs power tradeoffs while attempting to satisfy this
     * provider request.
     */
    public int getQuality() {
        return mQuality;
    }

    /**
     * The maximum time any location update may be delayed, and thus grouped with following updates
     * to enable location batching. If the maximum update delay is equal to or greater than
     * twice the interval, then the provider may provide batched results if possible. The maximum
     * batch size a provider is allowed to return is the maximum update delay divided by the
     * interval.
     */
    public long getMaxUpdateDelayMillis() {
        return mMaxUpdateDelayMillis;
    }

    /**
     * Whether any applicable hardware low power modes should be used to satisfy this request.
     */
    public boolean isLowPower() {
        return mLowPower;
    }

    /**
     * Whether the provider should ignore all location settings, user consents, power restrictions
     * or any other restricting factors and always satisfy this request to the best of their
     * ability. This should only be used in case of a user initiated emergency.
     */
    public boolean isLocationSettingsIgnored() {
        return mLocationSettingsIgnored;
    }

    /**
     * The full list of location requests contributing to this provider request.
     *
     * @deprecated Do not use.
     */
    @Deprecated
    public List<LocationRequestUnbundled> getLocationRequests() {
        if (mIntervalMillis == INTERVAL_DISABLED) {
            return Collections.emptyList();
        }

        return Collections.singletonList(new LocationRequestUnbundled(
                new LocationRequest.Builder(mIntervalMillis).setQuality(mQuality).build(),
                mLocationSettingsIgnored));
    }

    /**
     * The power blame for this provider request.
     */
    public WorkSource getWorkSource() {
        return mWorkSource;
    }

    @Override
    public String toString() {
        return mIntervalMillis == INTERVAL_DISABLED ? "ProviderRequest[OFF]"
                : "ProviderRequest[@" + mIntervalMillis + "ms, quality=" + mQuality + "]";
    }
}
