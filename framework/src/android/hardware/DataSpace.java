/*
 * Copyright 2021 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/hardware/DataSpace.java @ android-15.0.0_r36
package android.hardware;

/** Packing and unpacking of color data spaces (standard, transfer, range). */
public final class DataSpace {
    public static final int DATASPACE_ADOBE_RGB = 151715840;
    public static final int DATASPACE_BT2020 = 147193856;
    public static final int DATASPACE_BT2020_HLG = 168165376;
    public static final int DATASPACE_BT2020_PQ = 163971072;
    public static final int DATASPACE_BT601_525 = 281280512;
    public static final int DATASPACE_BT601_625 = 281149440;
    public static final int DATASPACE_BT709 = 281083904;
    public static final int DATASPACE_DCI_P3 = 155844608;
    public static final int DATASPACE_DEPTH = 4096;
    public static final int DATASPACE_DISPLAY_BT2020 = 142999552;
    public static final int DATASPACE_DISPLAY_P3 = 143261696;
    public static final int DATASPACE_DYNAMIC_DEPTH = 4098;
    public static final int DATASPACE_HEIF = 4100;
    public static final int DATASPACE_HEIF_ULTRAHDR = 4102;
    public static final int DATASPACE_JFIF = 146931712;
    public static final int DATASPACE_JPEG_R = 4101;
    public static final int DATASPACE_SCRGB = 411107328;
    public static final int DATASPACE_SCRGB_LINEAR = 406913024;
    public static final int DATASPACE_SRGB = 142671872;
    public static final int DATASPACE_SRGB_LINEAR = 138477568;
    public static final int DATASPACE_UNKNOWN = 0;
    public static final int RANGE_EXTENDED = 402653184;
    public static final int RANGE_FULL = 134217728;
    public static final int RANGE_LIMITED = 268435456;
    public static final int RANGE_UNSPECIFIED = 0;
    public static final int STANDARD_ADOBE_RGB = 720896;
    public static final int STANDARD_BT2020 = 393216;
    public static final int STANDARD_BT2020_CONSTANT_LUMINANCE = 458752;
    public static final int STANDARD_BT470M = 524288;
    public static final int STANDARD_BT601_525 = 262144;
    public static final int STANDARD_BT601_525_UNADJUSTED = 327680;
    public static final int STANDARD_BT601_625 = 131072;
    public static final int STANDARD_BT601_625_UNADJUSTED = 196608;
    public static final int STANDARD_BT709 = 65536;
    public static final int STANDARD_DCI_P3 = 655360;
    public static final int STANDARD_FILM = 589824;
    public static final int STANDARD_UNSPECIFIED = 0;
    public static final int TRANSFER_GAMMA2_2 = 16777216;
    public static final int TRANSFER_GAMMA2_6 = 20971520;
    public static final int TRANSFER_GAMMA2_8 = 25165824;
    public static final int TRANSFER_HLG = 33554432;
    public static final int TRANSFER_LINEAR = 4194304;
    public static final int TRANSFER_SMPTE_170M = 12582912;
    public static final int TRANSFER_SRGB = 8388608;
    public static final int TRANSFER_ST2084 = 29360128;
    public static final int TRANSFER_UNSPECIFIED = 0;
    private static final int STANDARD_MASK = 63 << 16;
    private static final int TRANSFER_MASK = 31 << 22;
    private static final int RANGE_MASK = 7 << 27;
    DataSpace() {
    }
    public static int getRange(int p0) {
        return p0 & RANGE_MASK;
    }
    public static int getStandard(int p0) {
        return p0 & STANDARD_MASK;
    }
    public static int getTransfer(int p0) {
        return p0 & TRANSFER_MASK;
    }
    public static int pack(int p0, int p1, int p2) {
        if ((p0 & STANDARD_MASK) != p0) {
            throw new IllegalArgumentException("Invalid standard " + p0);
        }
        if ((p1 & TRANSFER_MASK) != p1) {
            throw new IllegalArgumentException("Invalid transfer " + p1);
        }
        if ((p2 & RANGE_MASK) != p2) {
            throw new IllegalArgumentException("Invalid range " + p2);
        }
        return p0 | p1 | p2;
    }
}
