package com.google.android.gms.location;

import android.os.Parcel;
import android.os.Parcelable;

import com.example.gmsclient.SafeParcel;

/**
 * A fused location request, written as a SafeParcelable as Google's client library writes it
 * ({@link SafeParcel}; fields as microG's LocationRequest declares them, Apache-2.0; the
 * others keep their defaults). Only the fields this test needs: 1 priority, 2 intervalMillis,
 * 3 minUpdateIntervalMillis.
 */
public final class LocationRequest implements Parcelable {
    /** Priority.PRIORITY_HIGH_ACCURACY. */
    public static final int PRIORITY_HIGH_ACCURACY = 100;

    private final int mPriority;
    private final long mIntervalMillis;

    public LocationRequest(int priority, long intervalMillis) {
        mPriority = priority;
        mIntervalMillis = intervalMillis;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        int object = SafeParcel.beginObject(dest);
        SafeParcel.writeInt(dest, 1, mPriority);
        SafeParcel.writeLong(dest, 2, mIntervalMillis);
        SafeParcel.writeLong(dest, 3, mIntervalMillis);
        SafeParcel.end(dest, object);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<LocationRequest> CREATOR = new Creator<LocationRequest>() {
        @Override
        public LocationRequest createFromParcel(Parcel in) {
            throw new UnsupportedOperationException("the client only writes requests");
        }

        @Override
        public LocationRequest[] newArray(int size) {
            return new LocationRequest[size];
        }
    };
}
