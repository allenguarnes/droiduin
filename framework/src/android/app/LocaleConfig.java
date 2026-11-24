/*
 * Copyright (C) 2021 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/app/LocaleConfig.java @ android-15.0.0_r36

package android.app;

import android.content.Context;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.os.LocaleList;
import android.util.AttributeSet;
import android.util.Log;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The languages an app supports: the {@code <locale-config>} XML resource its manifest names
 * with {@code <application android:localeConfig>}, or the override it set with
 * {@link LocaleManager#setOverrideLocaleConfig}. The {@code defaultLocale} attribute is read
 * (Android 15's {@code FLAG_DEFAULT_LOCALE} is on).
 */
public class LocaleConfig implements android.os.Parcelable {
    private static final String TAG = "LocaleConfig";
    public static final String TAG_LOCALE_CONFIG = "locale-config";
    public static final String TAG_LOCALE = "locale";
    public static final int STATUS_SUCCESS = 0;
    public static final int STATUS_NOT_SPECIFIED = 1;
    public static final int STATUS_PARSING_FAILED = 2;

    private LocaleList mLocales;
    private Locale mDefaultLocale;
    private int mStatus = STATUS_NOT_SPECIFIED;

    /** The override LocaleConfig if the app set one, else the one from its resources. */
    public LocaleConfig(Context context) {
        this(context, true);
    }

    /** The LocaleConfig from the app's resources, whether or not it set an override. */
    public static LocaleConfig fromContextIgnoringOverride(Context context) {
        return new LocaleConfig(context, false);
    }

    private LocaleConfig(Context context, boolean allowOverride) {
        if (allowOverride) {
            LocaleManager localeManager = context.getSystemService(LocaleManager.class);
            if (localeManager == null) {
                Log.w(TAG, "LocaleManager is null, cannot get the override LocaleConfig");
                mStatus = STATUS_NOT_SPECIFIED;
                return;
            }
            LocaleConfig localeConfig = localeManager.getOverrideLocaleConfig();
            if (localeConfig != null) {
                Log.d(TAG, "Has the override LocaleConfig");
                mStatus = localeConfig.getStatus();
                mLocales = localeConfig.getSupportedLocales();
                return;
            }
        }
        Resources res = context.getResources();
        int resId = context.getApplicationInfo().getLocaleConfigRes();
        if (resId == 0) {
            mStatus = STATUS_NOT_SPECIFIED;
            return;
        }
        try {
            XmlResourceParser parser = res.getXml(resId);
            parseLocaleConfig(parser, res);
        } catch (Resources.NotFoundException e) {
            Log.w(TAG, "The resource file pointed to by the given resource ID isn't found.");
            mStatus = STATUS_NOT_SPECIFIED;
        } catch (XmlPullParserException | IOException e) {
            Log.w(TAG, "Failed to parse XML configuration from "
                    + res.getResourceEntryName(resId), e);
            mStatus = STATUS_PARSING_FAILED;
        }
    }

    /** A LocaleConfig of {@code locales}, as an app makes one to pass as its override. */
    public LocaleConfig(LocaleList locales) {
        mStatus = STATUS_SUCCESS;
        mLocales = locales;
    }

    private LocaleConfig(android.os.Parcel in) {
        mStatus = in.readInt();
        mLocales = in.readTypedObject(LocaleList.CREATOR);
    }

    /** The {@code <locale>} names of a {@code <locale-config>} document. */
    private void parseLocaleConfig(XmlResourceParser parser, Resources res)
            throws IOException, XmlPullParserException {
        int type;
        while ((type = parser.next()) != XmlPullParser.START_TAG
                && type != XmlPullParser.END_DOCUMENT) {
        }
        if (type != XmlPullParser.START_TAG) {
            throw new XmlPullParserException("No start tag found");
        }
        if (!TAG_LOCALE_CONFIG.equals(parser.getName())) {
            throw new XmlPullParserException("Unexpected start tag: found " + parser.getName()
                    + ", expected " + TAG_LOCALE_CONFIG);
        }
        int outerDepth = parser.getDepth();
        AttributeSet attrs = parser;

        TypedArray att = res.obtainAttributes(attrs,
                new int[] {android.R.attr.defaultLocale});
        String defaultLocale = att.getString(0);
        att.recycle();

        Set<String> localeNames = new LinkedHashSet<>();
        while ((type = parser.next()) != XmlPullParser.END_DOCUMENT
                && (type != XmlPullParser.END_TAG || parser.getDepth() > outerDepth)) {
            if (type != XmlPullParser.START_TAG || parser.getDepth() != outerDepth + 1) {
                continue;
            }
            if (TAG_LOCALE.equals(parser.getName())) {
                TypedArray attributes = res.obtainAttributes(attrs,
                        new int[] {android.R.attr.name});
                String nameAttr = attributes.getString(0);
                if (nameAttr != null) {
                    localeNames.add(nameAttr);
                }
                attributes.recycle();
            } else {
                com.android.internal.util.XmlUtils.skipCurrentTag(parser);
            }
        }
        mStatus = STATUS_SUCCESS;
        mLocales = LocaleList.forLanguageTags(String.join(",", localeNames));
        if (defaultLocale != null) {
            if (localeNames.contains(defaultLocale)) {
                mDefaultLocale = Locale.forLanguageTag(defaultLocale);
            } else {
                Log.w(TAG, "Default locale specified that is not contained in the list: "
                        + defaultLocale);
                mStatus = STATUS_PARSING_FAILED;
            }
        }
    }

    /** The languages the app supports; null when none are specified or parsing failed. */
    public LocaleList getSupportedLocales() {
        return mLocales;
    }

    /** The language of the app's unqualified resources, if its locale-config names it. */
    public Locale getDefaultLocale() {
        return mDefaultLocale;
    }

    public int getStatus() {
        return mStatus;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(android.os.Parcel dest, int flags) {
        dest.writeInt(mStatus);
        dest.writeTypedObject(mLocales, flags);
    }

    public static final android.os.Parcelable.Creator<LocaleConfig> CREATOR =
            new android.os.Parcelable.Creator<LocaleConfig>() {
                @Override
                public LocaleConfig createFromParcel(android.os.Parcel source) {
                    return new LocaleConfig(source);
                }

                @Override
                public LocaleConfig[] newArray(int size) {
                    return new LocaleConfig[size];
                }
            };
}
