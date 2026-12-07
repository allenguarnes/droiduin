package com.google.android.gms.location;

import android.os.Parcel;
import android.os.Parcelable;
import com.example.gmsclient.SafeParcel;
import java.util.List;

/**
 * A location settings check, written as a SafeParcelable as Google's client library writes it
 * ({@link SafeParcel}; fields as microG's LocationSettingsRequest declares them, Apache-2.0):
 * the location requests the app is about to make (a typed list) and whether the dialog must
 * be shown ({@code alwaysShow}). Write-only: the client never reads one.
 */
public final class LocationSettingsRequest implements Parcelable {
    private final List<LocationRequest> mRequests;
    private final boolean mAlwaysShow;

    public LocationSettingsRequest(List<LocationRequest> requests, boolean alwaysShow) {
        mRequests = requests;
        mAlwaysShow = alwaysShow;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        int object = SafeParcel.beginObject(dest);
        int list = SafeParcel.begin(dest, 1);
        dest.writeTypedList(mRequests);
        SafeParcel.end(dest, list);
        SafeParcel.writeInt(dest, 2, mAlwaysShow ? 1 : 0);
        SafeParcel.writeInt(dest, 1000, 2);
        SafeParcel.end(dest, object);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<LocationSettingsRequest> CREATOR =
            new Creator<LocationSettingsRequest>() {
                @Override
                public LocationSettingsRequest createFromParcel(Parcel in) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public LocationSettingsRequest[] newArray(int size) {
                    return new LocationSettingsRequest[size];
                }
            };
}
