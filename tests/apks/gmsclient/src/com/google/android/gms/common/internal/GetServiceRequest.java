package com.google.android.gms.common.internal;

import android.os.Parcel;
import android.os.Parcelable;

/**
 * The request of {@code IGmsServiceBroker.getService}, written as a SafeParcelable as Google's
 * client library writes it (fields as microG's GetServiceRequest declares them, Apache-2.0):
 * an object header (0x4f45, then the length), then each field as a header (size << 16 | id,
 * or 0xffff0000 | id and a size for variable data) and its value. Only the fields this test
 * needs: 1 versionCode, 2 serviceId, 3 gmsVersion, 4 packageName.
 */
public final class GetServiceRequest implements Parcelable {
    private static final int OBJECT_HEADER = 0x4f45;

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
        int object = begin(dest, OBJECT_HEADER);
        writeInt(dest, 1, 6);
        writeInt(dest, 2, mServiceId);
        writeInt(dest, 3, mGmsVersion);
        int name = begin(dest, 4);
        dest.writeString(mPackageName);
        end(dest, name);
        end(dest, object);
    }

    private static void writeInt(Parcel dest, int id, int value) {
        dest.writeInt(4 << 16 | id);
        dest.writeInt(value);
    }

    /** A variable-size header; returns where its data starts, for {@link #end}. */
    private static int begin(Parcel dest, int id) {
        dest.writeInt(0xffff0000 | id);
        dest.writeInt(0);
        return dest.dataPosition();
    }

    private static void end(Parcel dest, int start) {
        int end = dest.dataPosition();
        dest.setDataPosition(start - 4);
        dest.writeInt(end - start);
        dest.setDataPosition(end);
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
