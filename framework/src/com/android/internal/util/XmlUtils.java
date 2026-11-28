/*
 * Copyright (C) 2006 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/com/android/internal/util/XmlUtils.java @ android-15.0.0_r36
package com.android.internal.util;

import android.text.TextUtils;

/**
 * The value conversions of Android's internal {@code XmlUtils} that attribute sets, typed
 * arrays and {@code Html} use: numbers parse as decimal, octal ({@code 0}) or hex ({@code 0x},
 * {@code #}). Unlike AOSP, {@link #convertValueToInt} parses through {@code long}, so a hex
 * value past {@code Integer.MAX_VALUE} (an ARGB color such as {@code #ff000000}) wraps to its
 * int bits instead of throwing. Also the element walking the network security config parser
 * uses ({@link #beginDocument}, {@link #nextElementWithin}, {@link #skipCurrentTag}).
 */
public final class XmlUtils {
    private XmlUtils() {}

    public static int convertValueToList(CharSequence value, String[] options,
            int defaultValue) {
        if (!TextUtils.isEmpty(value)) {
            for (int i = 0; i < options.length; i++) {
                if (value.equals(options[i])) {
                    return i;
                }
            }
        }
        return defaultValue;
    }

    public static boolean convertValueToBoolean(CharSequence value, boolean defaultValue) {
        if (TextUtils.isEmpty(value)) {
            return defaultValue;
        }
        return value.equals("1") || value.equals("true") || value.equals("TRUE");
    }

    public static int convertValueToInt(CharSequence charSeq, int defaultValue) {
        if (TextUtils.isEmpty(charSeq)) {
            return defaultValue;
        }
        String nm = charSeq.toString();
        int sign = 1;
        int index = 0;
        int len = nm.length();
        int base = 10;
        if ('-' == nm.charAt(0)) {
            sign = -1;
            index++;
        }
        if ('0' == nm.charAt(index)) {
            // Quick check for a zero by itself
            if (index == (len - 1)) {
                return 0;
            }
            char c = nm.charAt(index + 1);
            if ('x' == c || 'X' == c) {
                index += 2;
                base = 16;
            } else {
                index++;
                base = 8;
            }
        } else if ('#' == nm.charAt(index)) {
            index++;
            base = 16;
        }
        return (int) Long.parseLong(nm.substring(index), base) * sign;
    }

    public static int convertValueToUnsignedInt(String value, int defaultValue) {
        if (TextUtils.isEmpty(value)) {
            return defaultValue;
        }
        return parseUnsignedIntAttribute(value);
    }

    public static int parseUnsignedIntAttribute(CharSequence charSeq) {
        String value = charSeq.toString();
        int index = 0;
        int len = value.length();
        int base = 10;
        if ('0' == value.charAt(index)) {
            // Quick check for zero by itself
            if (index == (len - 1)) {
                return 0;
            }
            char c = value.charAt(index + 1);
            if ('x' == c || 'X' == c) { // check for hex
                index += 2;
                base = 16;
            } else { // check for octal
                index++;
                base = 8;
            }
        } else if ('#' == value.charAt(index)) {
            index++;
            base = 16;
        }
        return (int) Long.parseLong(value.substring(index), base);
    }

    /**
     * Moves to the document's first element and checks it is {@code firstElementName}
     * (AOSP {@code beginDocument}).
     */
    public static void beginDocument(org.xmlpull.v1.XmlPullParser parser,
            String firstElementName)
            throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {
        int type;
        while ((type = parser.next()) != org.xmlpull.v1.XmlPullParser.START_TAG
                && type != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
        }
        if (type != org.xmlpull.v1.XmlPullParser.START_TAG) {
            throw new org.xmlpull.v1.XmlPullParserException("No start tag found");
        }
        if (!parser.getName().equals(firstElementName)) {
            throw new org.xmlpull.v1.XmlPullParserException("Unexpected start tag: found "
                    + parser.getName() + ", expected " + firstElementName);
        }
    }

    /**
     * Moves to the next element inside the one at {@code outerDepth}; false at its end (AOSP
     * {@code nextElementWithin}).
     */
    public static boolean nextElementWithin(org.xmlpull.v1.XmlPullParser parser, int outerDepth)
            throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {
        for (;;) {
            int type = parser.next();
            if (type == org.xmlpull.v1.XmlPullParser.END_DOCUMENT
                    || (type == org.xmlpull.v1.XmlPullParser.END_TAG
                            && parser.getDepth() == outerDepth)) {
                return false;
            }
            if (type == org.xmlpull.v1.XmlPullParser.START_TAG
                    && parser.getDepth() == outerDepth + 1) {
                return true;
            }
        }
    }

    /** Skips the rest of the current element, its children included, to its end tag. */
    public static void skipCurrentTag(org.xmlpull.v1.XmlPullParser parser)
            throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {
        int outerDepth = parser.getDepth();
        int type;
        while ((type = parser.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT
                && (type != org.xmlpull.v1.XmlPullParser.END_TAG
                        || parser.getDepth() > outerDepth)) {
        }
    }
}
