// Reproduced from microG GmsCore v0.3.18.252432 (microG Project Team, Apache-2.0),
// play-services-location/src/main/aidl/com/google/android/gms/location/internal/ISettingsCallbacks.aidl.

package com.google.android.gms.location.internal;

import com.google.android.gms.location.LocationSettingsResult;

interface ISettingsCallbacks {
    void onLocationSettingsResult(in LocationSettingsResult result);
}
