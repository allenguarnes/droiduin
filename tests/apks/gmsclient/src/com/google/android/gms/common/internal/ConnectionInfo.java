package com.google.android.gms.common.internal;

import android.os.Parcel;
import android.os.Parcelable;

/**
 * The connection info microG sends with an API's binder (the features it offers), a
 * SafeParcelable this test skips by its length: only the binder matters here.
 */
public final class ConnectionInfo implements Parcelable {
    @Override
    public void writeToParcel(Parcel dest, int flags) {
        throw new UnsupportedOperationException("the client only reads it");
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<ConnectionInfo> CREATOR = new Creator<ConnectionInfo>() {
        @Override
        public ConnectionInfo createFromParcel(Parcel in) {
            int header = in.readInt();
            int size = (header & 0xffff0000) == 0xffff0000 ? in.readInt() : header >>> 16;
            in.setDataPosition(in.dataPosition() + size);
            return new ConnectionInfo();
        }

        @Override
        public ConnectionInfo[] newArray(int size) {
            return new ConnectionInfo[size];
        }
    };
}
