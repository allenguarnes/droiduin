/*
 * Copyright (C) 2018 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/content/pm/SigningInfo.java @ android-15.0.0_r36

package android.content.pm;

/**
 * Information pertaining to the signing certificates used to sign a package: its current
 * signers and, after a v3 key rotation, the certificates it rotated from.
 */
public final class SigningInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.SigningInfo> CREATOR =
            new android.os.Parcelable.Creator<android.content.pm.SigningInfo>() {
                @Override
                public SigningInfo createFromParcel(android.os.Parcel source) {
                    int scheme = source.readInt();
                    Signature[] signers = source.createTypedArray(Signature.CREATOR);
                    Signature[] past = source.createTypedArray(Signature.CREATOR);
                    return new SigningInfo(scheme, signers, past);
                }

                @Override
                public SigningInfo[] newArray(int size) {
                    return new SigningInfo[size];
                }
            };

    /** 0 (unknown) or the signature scheme: 1 (JAR), 2, 3 or 4. */
    private final int mScheme;
    /** The current signers, null when unknown. */
    private final Signature[] mSignatures;
    /** The rotation lineage, original first, current last; null without one. */
    private final Signature[] mPastSignatures;
    private java.util.Collection<java.security.PublicKey> mPublicKeys;

    public SigningInfo() {
        this(0, null, null);
    }

    public SigningInfo(int p0, java.util.Collection<android.content.pm.Signature> p1, java.util.Collection<java.security.PublicKey> p2, java.util.Collection<android.content.pm.Signature> p3) {
        if (p0 <= 0 || p1 == null) {
            mScheme = 0;
            mSignatures = null;
            mPastSignatures = null;
            return;
        }
        mScheme = p0;
        mSignatures = p1.isEmpty() ? null : p1.toArray(new Signature[0]);
        Signature[] past = p3 == null || p3.isEmpty() ? null : p3.toArray(new Signature[0]);
        mPastSignatures = sameSet(mSignatures, past) ? null : past;
        if (p2 != null && !p2.isEmpty()) {
            mPublicKeys = new java.util.LinkedHashSet<>(p2);
        }
    }

    public SigningInfo(android.content.pm.SigningInfo p0) {
        this(p0.mScheme, p0.mSignatures, p0.mPastSignatures);
        mPublicKeys = p0.mPublicKeys;
    }

    private SigningInfo(int scheme, Signature[] signatures, Signature[] past) {
        mScheme = scheme;
        mSignatures = signatures;
        mPastSignatures = past;
    }

    /** AOSP {@code Signature.areExactArraysMatch}: the same signatures in any order. */
    private static boolean sameSet(Signature[] a, Signature[] b) {
        if (a == null || b == null) {
            return a == b;
        }
        return a.length == b.length && new java.util.HashSet<>(java.util.Arrays.asList(a))
                .equals(new java.util.HashSet<>(java.util.Arrays.asList(b)));
    }

    public int describeContents() {
        return 0;
    }

    public android.content.pm.Signature[] getApkContentsSigners() {
        return mSignatures;
    }

    /** The signers' public keys, from their certificates unless given at construction. */
    public java.util.Collection<java.security.PublicKey> getPublicKeys() {
        if (mPublicKeys == null) {
            java.util.LinkedHashSet<java.security.PublicKey> keys = new java.util.LinkedHashSet<>();
            if (mSignatures != null) {
                for (Signature s : mSignatures) {
                    try {
                        keys.add(s.getPublicKey());
                    } catch (java.security.cert.CertificateException e) {
                        // Not an X.509 certificate: no key, as AOSP skips it.
                    }
                }
            }
            mPublicKeys = keys;
        }
        return mPublicKeys;
    }

    public int getSchemeVersion() {
        return mScheme;
    }

    public android.content.pm.Signature[] getSigningCertificateHistory() {
        if (hasMultipleSigners()) {
            return null;
        } else if (!hasPastSigningCertificates()) {
            return mSignatures;
        } else {
            return mPastSignatures;
        }
    }

    public boolean hasMultipleSigners() {
        return mSignatures != null && mSignatures.length > 1;
    }

    public boolean hasPastSigningCertificates() {
        return mPastSignatures != null && mPastSignatures.length > 0;
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(mScheme);
        p0.writeTypedArray(mSignatures, p1);
        p0.writeTypedArray(mPastSignatures, p1);
    }
}
