/*
 * Copyright (C) 2010 The Android Open Source Project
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
// Derived from AOSP frameworks/base/location/lib/java/android/location/GeocoderParams.java @ android-15.0.0_r36

package android.location;

import android.content.Context;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.Process;

import java.util.Locale;
import java.util.Objects;

/**
 * This class was originally shipped out-of-band from the normal API processes as a separate drop
 * before SystemApi existed. Now that SystemApi does exist, this class has been retroactively
 * published through SystemApi.
 *
 * @deprecated Do not use.
 * @hide
 */
@Deprecated
public class GeocoderParams implements Parcelable {

    private final int mUid;
    private final String mPackageName;
    private final String mAttributionTag;
    private final Locale mLocale;

    public GeocoderParams(Context context) {
        this(context, Locale.getDefault());
    }

    public GeocoderParams(Context context, Locale locale) {
        this(Process.myUid(), context.getPackageName(), context.getAttributionTag(), locale);
    }

    public GeocoderParams(
            int uid, String packageName, String attributionTag, Locale locale) {
        mUid = uid;
        mPackageName = Objects.requireNonNull(packageName);
        mAttributionTag = attributionTag;
        mLocale = Objects.requireNonNull(locale);
    }

    /**
     * Returns the client UID.
     */
    public int getClientUid() {
        return mUid;
    }

    /**
     * Returns the client package name.
     */
    public String getClientPackage() {
        return mPackageName;
    }

    /**
     * Returns the client attribution tag.
     */
    public String getClientAttributionTag() {
        return mAttributionTag;
    }

    /**
     * Returns the locale.
     */
    public Locale getLocale() {
        return mLocale;
    }

    public static final Parcelable.Creator<GeocoderParams> CREATOR =
            new Parcelable.Creator<>() {
                public GeocoderParams createFromParcel(Parcel in) {
                    int uid = in.readInt();
                    String packageName = in.readString();
                    String attributionTag = in.readString();
                    String language = in.readString();
                    String country = in.readString();
                    String variant = in.readString();

                    return new GeocoderParams(
                            uid,
                            packageName,
                            attributionTag,
                            new Locale(language, country, variant));
                }

                public GeocoderParams[] newArray(int size) {
                    return new GeocoderParams[size];
                }
            };

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeInt(mUid);
        parcel.writeString(mPackageName);
        parcel.writeString(mAttributionTag);
        parcel.writeString(mLocale.getLanguage());
        parcel.writeString(mLocale.getCountry());
        parcel.writeString(mLocale.getVariant());
    }
}
