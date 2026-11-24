/*
 * Copyright (C) 2014 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP packages/modules/Bluetooth/framework/java/android/bluetooth/le/BluetoothLeUtils.java @ android-15.0.0_r36

package android.bluetooth.le;

import android.util.SparseArray;

import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Helper class for Bluetooth LE utils.
 *
 * @hide
 */
class BluetoothLeUtils {
    // From AOSP android.bluetooth.BluetoothUuid (system API), for ScanRecord.
    static final int UUID_BYTES_16_BIT = 2;
    static final int UUID_BYTES_32_BIT = 4;
    static final int UUID_BYTES_128_BIT = 16;
    private static final java.util.UUID BASE_UUID =
            java.util.UUID.fromString("00000000-0000-1000-8000-00805F9B34FB");

    /** AOSP BluetoothUuid.parseUuidFrom: a 16, 32 or 128 bit little-endian UUID. */
    static android.os.ParcelUuid parseUuidFrom(byte[] uuidBytes) {
        if (uuidBytes == null) {
            throw new IllegalArgumentException("uuidBytes cannot be null");
        }
        int length = uuidBytes.length;
        if (length != UUID_BYTES_16_BIT && length != UUID_BYTES_32_BIT
                && length != UUID_BYTES_128_BIT) {
            throw new IllegalArgumentException("uuidBytes length invalid - " + length);
        }
        if (length == UUID_BYTES_128_BIT) {
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(uuidBytes)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            return new android.os.ParcelUuid(new java.util.UUID(buf.getLong(8), buf.getLong(0)));
        }
        // 128_bit_value = uuid * 2^96 + BASE_UUID
        long shortUuid = (uuidBytes[0] & 0xFF) + ((uuidBytes[1] & 0xFF) << 8);
        if (length == UUID_BYTES_32_BIT) {
            shortUuid += ((uuidBytes[2] & 0xFF) << 16) + ((long) (uuidBytes[3] & 0xFF) << 24);
        }
        return new android.os.ParcelUuid(new java.util.UUID(
                BASE_UUID.getMostSignificantBits() + (shortUuid << 32),
                BASE_UUID.getLeastSignificantBits()));
    }

    /** Returns a string composed from a byte array. */
    static String toString(byte[] data) {
        if (data == null) {
            return "null";
        }
        if (data.length == 0) {
            return "{}";
        }
        StringBuilder buffer = new StringBuilder();
        buffer.append('{');
        for (int i = 0; i < data.length; i++) {
            buffer.append(data[i]);
            if ((i + 1) < data.length) {
                buffer.append(", ");
            }
        }
        buffer.append('}');
        return buffer.toString();
    }

    /** Returns a string composed from a {@link SparseArray}. */
    static String toString(SparseArray<byte[]> array) {
        if (array == null) {
            return "null";
        }
        if (array.size() == 0) {
            return "{}";
        }
        StringBuilder buffer = new StringBuilder();
        buffer.append('{');
        for (int i = 0; i < array.size(); ++i) {
            buffer.append(array.keyAt(i)).append("=").append(Arrays.toString(array.valueAt(i)));
        }
        buffer.append('}');
        return buffer.toString();
    }

    /** Returns a string composed from a {@link Map}. */
    static <T> String toString(Map<T, byte[]> map) {
        if (map == null) {
            return "null";
        }
        if (map.isEmpty()) {
            return "{}";
        }
        StringBuilder buffer = new StringBuilder();
        buffer.append('{');
        Iterator<Map.Entry<T, byte[]>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<T, byte[]> entry = it.next();
            Object key = entry.getKey();
            buffer.append(key).append("=").append(Arrays.toString(map.get(key)));
            if (it.hasNext()) {
                buffer.append(", ");
            }
        }
        buffer.append('}');
        return buffer.toString();
    }

    /** Check whether two {@link SparseArray} equal. */
    static boolean equals(SparseArray<byte[]> array, SparseArray<byte[]> otherArray) {
        if (array == otherArray) {
            return true;
        }
        if (array == null || otherArray == null) {
            return false;
        }
        if (array.size() != otherArray.size()) {
            return false;
        }

        // Keys are guaranteed in ascending order when indices are in ascending order.
        for (int i = 0; i < array.size(); ++i) {
            if (array.keyAt(i) != otherArray.keyAt(i)
                    || !Arrays.equals(array.valueAt(i), otherArray.valueAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Check whether two {@link Map} equal. */
    static <T> boolean equals(Map<T, byte[]> map, Map<T, byte[]> otherMap) {
        if (map == otherMap) {
            return true;
        }
        if (map == null || otherMap == null) {
            return false;
        }
        if (map.size() != otherMap.size()) {
            return false;
        }
        Set<T> keys = map.keySet();
        if (!keys.equals(otherMap.keySet())) {
            return false;
        }
        for (T key : keys) {
            if (!Objects.deepEquals(map.get(key), otherMap.get(key))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Compares two UUIDs with a UUID mask.
     *
     * @param data first {@link #UUID} to compare.
     * @param uuid second {@link #UUID} to compare.
     * @param mask mask {@link #UUID}.
     * @return true if both UUIDs are equals when masked, false otherwise.
     */
    static boolean maskedEquals(UUID data, UUID uuid, UUID mask) {
        if (mask == null) {
            return Objects.equals(data, uuid);
        }
        return (data.getLeastSignificantBits() & mask.getLeastSignificantBits())
                        == (uuid.getLeastSignificantBits() & mask.getLeastSignificantBits())
                && (data.getMostSignificantBits() & mask.getMostSignificantBits())
                        == (uuid.getMostSignificantBits() & mask.getMostSignificantBits());
    }
}
