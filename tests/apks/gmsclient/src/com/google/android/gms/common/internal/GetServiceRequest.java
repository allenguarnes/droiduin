package com.google.android.gms.common.internal;

import android.os.Parcel;
import android.os.Parcelable;

import com.example.gmsclient.SafeParcel;

/**
 * The request of {@code IGmsServiceBroker.getService}, written as a SafeParcelable as Google's
 * client library writes it ({@link SafeParcel}; fields as microG's GetServiceRequest declares
 * them, Apache-2.0). Only the fields this test needs: 1 versionCode, 2 serviceId,
 * 3 gmsVersion, 4 packageName.
 */
public final class GetServiceRequest implements Parcelable {
    private final int mServiceId;
    private final int mGmsVersion;
    private final String mPackageName;

    public GetServiceRequest(int serviceId, int gmsVersion, String packageName) {
        mServiceId = serviceId;
        mGmsVersion = gmsVersion;
        mPackageName = packageName;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        int object = SafeParcel.beginObject(dest);
        SafeParcel.writeInt(dest, 1, 6);
        SafeParcel.writeInt(dest, 2, mServiceId);
        SafeParcel.writeInt(dest, 3, mGmsVersion);
        int name = SafeParcel.begin(dest, 4);
        dest.writeString(mPackageName);
        SafeParcel.end(dest, name);
        SafeParcel.end(dest, object);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<GetServiceRequest> CREATOR = new Creator<GetServiceRequest>() {
        @Override
        public GetServiceRequest createFromParcel(Parcel in) {
            throw new UnsupportedOperationException("the client only writes requests");
        }

        @Override
        public GetServiceRequest[] newArray(int size) {
            return new GetServiceRequest[size];
        }
    };
}
