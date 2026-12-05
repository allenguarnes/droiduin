package com.example.gmsclient;

import android.os.Parcel;

/**
 * Writes Google Play services' SafeParcelable format as its client library does: an object
 * header (0x4f45, then the length), then each field as a header (size << 16 | id, or
 * 0xffff0000 | id and a size for variable data) and its value.
 */
public final class SafeParcel {
    private static final int OBJECT_HEADER = 0x4f45;

    private SafeParcel() {
    }

    /** Starts an object; returns where its data starts, for {@link #end}. */
    public static int beginObject(Parcel dest) {
        return begin(dest, OBJECT_HEADER);
    }

    public static void writeInt(Parcel dest, int id, int value) {
        dest.writeInt(4 << 16 | id);
        dest.writeInt(value);
    }

    public static void writeLong(Parcel dest, int id, long value) {
        dest.writeInt(8 << 16 | id);
        dest.writeLong(value);
    }

    /** A variable-size header; returns where its data starts, for {@link #end}. */
    public static int begin(Parcel dest, int id) {
        dest.writeInt(0xffff0000 | id);
        dest.writeInt(0);
        return dest.dataPosition();
    }

    public static void end(Parcel dest, int start) {
        int end = dest.dataPosition();
        dest.setDataPosition(start - 4);
        dest.writeInt(end - start);
        dest.setDataPosition(end);
    }
}
