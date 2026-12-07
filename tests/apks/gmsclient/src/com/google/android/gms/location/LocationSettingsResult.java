package com.google.android.gms.location;

import android.app.PendingIntent;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * microG's answer to a location settings check, read from its SafeParcelable form (fields as
 * microG's LocationSettingsResult and Status declare them, Apache-2.0): the status code
 * ({@code CommonStatusCodes}: 0 success, 6 resolution required; 8502 settings change
 * unavailable) and, when the user must act, the resolution to start for a result.
 */
public final class LocationSettingsResult implements Parcelable {
    public final int statusCode;
    public final PendingIntent resolution;

    private LocationSettingsResult(int statusCode, PendingIntent resolution) {
        this.statusCode = statusCode;
        this.resolution = resolution;
    }

    /** A field header's size: the high half, or the next int when that is 0xffff. */
    private static int size(Parcel in, int header) {
        return (header & 0xffff0000) == 0xffff0000 ? in.readInt() : header >>> 16;
    }

    /** What to do at a field's data: its id and size. */
    private interface Field {
        void read(int id, int size);
    }

    /** Reads one SafeParcelable object; calls {@code field} at each field's data. */
    private static void readObject(Parcel in, Field field) {
        int header = in.readInt();
        int size = size(in, header);
        int end = in.dataPosition() + size;
        while (in.dataPosition() < end) {
            int fieldHeader = in.readInt();
            int fieldSize = size(in, fieldHeader);
            int at = in.dataPosition();
            field.read(fieldHeader & 0xffff, fieldSize);
            in.setDataPosition(at + fieldSize);
        }
        in.setDataPosition(end);
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<LocationSettingsResult> CREATOR =
            new Creator<LocationSettingsResult>() {
                @Override
                public LocationSettingsResult createFromParcel(Parcel in) {
                    int[] code = {-1};
                    PendingIntent[] resolution = {null};
                    readObject(in, (id, size) -> {
                        if (id == 1 && size > 0) {
                            readObject(in, (statusId, statusSize) -> {
                                if (statusId == 1) {
                                    code[0] = in.readInt();
                                } else if (statusId == 3 && statusSize > 0) {
                                    resolution[0] = PendingIntent.CREATOR.createFromParcel(in);
                                }
                            });
                        }
                    });
                    return new LocationSettingsResult(code[0], resolution[0]);
                }

                @Override
                public LocationSettingsResult[] newArray(int size) {
                    return new LocationSettingsResult[size];
                }
            };
}
