/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
// Reproduced from microG GmsCore v0.3.18.252432,
// play-services-location/src/main/aidl/com/google/android/gms/location/internal/IGoogleLocationManagerService.aidl:
// the four calls this test makes, with their transaction ids.

package com.google.android.gms.location.internal;

import android.location.Location;

import com.google.android.gms.location.ILocationListener;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationSettingsRequest;
import com.google.android.gms.location.internal.ISettingsCallbacks;

interface IGoogleLocationManagerService {
    Location getLastLocation() = 6;
    void requestLocationUpdatesWithListener(in LocationRequest request, ILocationListener listener) = 7;
    void removeLocationUpdatesWithListener(ILocationListener listener) = 9;
    void requestLocationSettingsDialog(in LocationSettingsRequest settingsRequest, ISettingsCallbacks callback, String packageName) = 62;
}
