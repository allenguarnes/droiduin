// Reproduced from microG GmsCore v0.3.18.252432 (microG Project Team, Apache-2.0),
// play-services-location/src/main/aidl/com/google/android/gms/location/ILocationListener.aidl.

package com.google.android.gms.location;

import android.location.Location;

interface ILocationListener {
    oneway void onLocationChanged(in Location location) = 0;
    oneway void cancel() = 1;
}
