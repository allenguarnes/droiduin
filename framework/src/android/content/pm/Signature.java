/*
 * Copyright (C) 2008 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/content/pm/Signature.java @ android-15.0.0_r36

package android.content.pm;

import java.lang.ref.SoftReference;
import java.util.Arrays;

/**
 * Opaque, immutable representation of a signing certificate associated with an application
 * package: the certificate's DER bytes. Equality and hashing compare the bytes only.
 */
public class Signature implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.Signature> CREATOR =
            new android.os.Parcelable.Creator<android.content.pm.Signature>() {
                @Override
                public Signature createFromParcel(android.os.Parcel source) {
                    return new Signature(source.createByteArray());
                }

                @Override
                public Signature[] newArray(int size) {
                    return new Signature[size];
                }
            };

    private final byte[] mSignature;
    private int mHashCode;
    private boolean mHaveHashCode;
    private SoftReference<String> mStringRef;

    /** Create Signature from an existing raw byte array. */
    public Signature(byte[] p0) {
        mSignature = p0.clone();
    }

    private static int parseHexDigit(int nibble) {
        if ('0' <= nibble && nibble <= '9') {
            return nibble - '0';
        } else if ('a' <= nibble && nibble <= 'f') {
            return nibble - 'a' + 10;
        } else if ('A' <= nibble && nibble <= 'F') {
            return nibble - 'A' + 10;
        } else {
            throw new IllegalArgumentException("Invalid character " + nibble + " in hex string");
        }
    }

    /**
     * Create Signature from a text representation previously returned by {@link #toChars} or
     * {@link #toCharsString()}: hex-encoded ASCII.
     */
    public Signature(String p0) {
        final byte[] input = p0.getBytes();
        final int n = input.length;
        if (n % 2 != 0) {
            throw new IllegalArgumentException("text size " + n + " is not even");
        }
        final byte[] sig = new byte[n / 2];
        int sigIndex = 0;
        for (int i = 0; i < n;) {
            final int hi = parseHexDigit(input[i++]);
            final int lo = parseHexDigit(input[i++]);
            sig[sigIndex++] = (byte) ((hi << 4) | lo);
        }
        mSignature = sig;
    }

    public int describeContents() {
        return 0;
    }

    /** The contents of this signature as a byte array. */
    public byte[] toByteArray() {
        return mSignature.clone();
    }

    /** Encode the Signature as ASCII text. */
    public char[] toChars() {
        return toChars(null, null);
    }

    /**
     * Encode the Signature as ASCII text into {@code p0} if it is large enough, else a new
     * array; {@code p1[0]} receives the signature's length in bytes (as AOSP).
     */
    public char[] toChars(char[] p0, int[] p1) {
        byte[] sig = mSignature;
        final int n = sig.length;
        final int n2 = n * 2;
        char[] text = p0 == null || n2 > p0.length ? new char[n2] : p0;
        for (int j = 0; j < n; j++) {
            byte v = sig[j];
            int d = (v >> 4) & 0xf;
            text[j * 2] = (char) (d >= 10 ? ('a' + d - 10) : ('0' + d));
            d = v & 0xf;
            text[j * 2 + 1] = (char) (d >= 10 ? ('a' + d - 10) : ('0' + d));
        }
        if (p1 != null) {
            p1[0] = n;
        }
        return text;
    }

    /** The result of {@link #toChars()} as a String. */
    public String toCharsString() {
        String str = mStringRef == null ? null : mStringRef.get();
        if (str != null) {
            return str;
        }
        str = new String(toChars());
        mStringRef = new SoftReference<String>(str);
        return str;
    }

    /** The certificate's public key (hidden API, used by apps through reflection). */
    @droiduin.Internal
    public java.security.PublicKey getPublicKey() throws java.security.cert.CertificateException {
        return java.security.cert.CertificateFactory.getInstance("X.509")
                .generateCertificate(new java.io.ByteArrayInputStream(mSignature))
                .getPublicKey();
    }

    @Override
    public boolean equals(Object obj) {
        return this == obj
                || obj instanceof Signature other && Arrays.equals(mSignature, other.mSignature);
    }

    @Override
    public int hashCode() {
        if (mHaveHashCode) {
            return mHashCode;
        }
        mHashCode = Arrays.hashCode(mSignature);
        mHaveHashCode = true;
        return mHashCode;
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeByteArray(mSignature);
    }
}
