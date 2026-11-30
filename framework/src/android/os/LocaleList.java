/*
 * Copyright (C) 2015 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/os/LocaleList.java @ android-15.0.0_r36
// (locale matching)

package android.os;

import android.icu.util.ULocale;

import java.util.Arrays;
import java.util.Collection;
import java.util.Locale;

/**
 * An immutable, ordered list of preferred {@link Locale}s without duplicates. Matching
 * ({@link #getFirstMatch}) is AOSP's: language and likely script (from {@link ULocale}'s
 * likely-subtags table). Parceling is by language tags.
 */
public final class LocaleList implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.LocaleList> CREATOR =
            new android.os.Parcelable.Creator<LocaleList>() {
                @Override
                public LocaleList createFromParcel(android.os.Parcel source) {
                    return forLanguageTags(source.readString());
                }

                @Override
                public LocaleList[] newArray(int size) {
                    return new LocaleList[size];
                }
            };
    private static final Locale[] EMPTY = new Locale[0];
    private static final LocaleList EMPTY_LIST = new LocaleList();
    private static LocaleList sDefault;

    private final Locale[] mList;
    /** {@link #toLanguageTags}, once asked. */
    private String mStringRepresentation;

    public LocaleList(java.util.Locale... list) {
        java.util.LinkedHashSet<Locale> seen = new java.util.LinkedHashSet<>();
        for (Locale l : list) {
            if (l == null) {
                throw new NullPointerException("list[" + seen.size() + "] is null");
            }
            if (!seen.add(l)) {
                throw new IllegalArgumentException("list[" + seen.size() + "] is a repetition");
            }
        }
        mList = seen.isEmpty() ? EMPTY : seen.toArray(EMPTY);
    }

    /**
     * {@code topLocale} followed by {@code otherLocales} without it (AOSP's hidden
     * constructor).
     */
    @droiduin.Internal
    public LocaleList(Locale topLocale, LocaleList otherLocales) {
        if (topLocale == null) {
            throw new NullPointerException("topLocale is null");
        }

        final int inputLength = (otherLocales == null) ? 0 : otherLocales.mList.length;
        int topLocaleIndex = -1;
        for (int i = 0; i < inputLength; i++) {
            if (topLocale.equals(otherLocales.mList[i])) {
                topLocaleIndex = i;
                break;
            }
        }

        final int outputLength = inputLength + (topLocaleIndex == -1 ? 1 : 0);
        final Locale[] localeList = new Locale[outputLength];
        localeList[0] = topLocale;
        if (topLocaleIndex == -1) {
            // topLocale was not in otherLocales
            for (int i = 0; i < inputLength; i++) {
                localeList[i + 1] = otherLocales.mList[i];
            }
        } else {
            for (int i = 0; i < topLocaleIndex; i++) {
                localeList[i + 1] = otherLocales.mList[i];
            }
            for (int i = topLocaleIndex + 1; i < inputLength; i++) {
                localeList[i] = otherLocales.mList[i];
            }
        }
        mList = localeList;
    }

    public int describeContents() {
        return 0;
    }

    public static android.os.LocaleList forLanguageTags(String list) {
        if (list == null || list.isEmpty()) {
            return EMPTY_LIST;
        }
        String[] tags = list.split(",");
        Locale[] locales = new Locale[tags.length];
        for (int i = 0; i < tags.length; i++) {
            locales[i] = Locale.forLanguageTag(tags[i]);
        }
        return new LocaleList(locales);
    }

    public java.util.Locale get(int index) {
        return index >= 0 && index < mList.length ? mList[index] : null;
    }

    public static android.os.LocaleList getAdjustedDefault() {
        return getDefault();
    }

    public static synchronized android.os.LocaleList getDefault() {
        Locale d = Locale.getDefault();
        if (sDefault == null || !d.equals(sDefault.get(0))) {
            sDefault = new LocaleList(d);
        }
        return sDefault;
    }

    public static android.os.LocaleList getEmptyLocaleList() {
        return EMPTY_LIST;
    }

    public java.util.Locale getFirstMatch(String[] supportedLocales) {
        return computeFirstMatch(Arrays.asList(supportedLocales),
                false /* assume English is not supported */);
    }

    /** The index {@link #getFirstMatch} would pick; -1 for an empty list. */
    @droiduin.Internal
    public int getFirstMatchIndex(String[] supportedLocales) {
        return computeFirstMatchIndex(Arrays.asList(supportedLocales),
                false /* assume English is not supported */);
    }

    /**
     * As {@link #getFirstMatch}, but English counts as supported (framework-res and most apps'
     * default resources are English): what resources select their locale with.
     */
    @droiduin.Internal
    public Locale getFirstMatchWithEnglishSupported(String[] supportedLocales) {
        return computeFirstMatch(Arrays.asList(supportedLocales),
                true /* assume English is supported */);
    }

    @droiduin.Internal
    public int getFirstMatchIndexWithEnglishSupported(Collection<String> supportedLocales) {
        return computeFirstMatchIndex(supportedLocales, true /* assume English is supported */);
    }

    @droiduin.Internal
    public int getFirstMatchIndexWithEnglishSupported(String[] supportedLocales) {
        return getFirstMatchIndexWithEnglishSupported(Arrays.asList(supportedLocales));
    }

    private int findFirstMatchIndex(Locale supportedLocale) {
        for (int idx = 0; idx < mList.length; idx++) {
            if (matchesLanguageAndScript(supportedLocale, mList[idx])) {
                return idx;
            }
        }
        return Integer.MAX_VALUE;
    }

    private static final Locale EN_LATN = Locale.forLanguageTag("en-Latn");

    private int computeFirstMatchIndex(Collection<String> supportedLocales,
            boolean assumeEnglishIsSupported) {
        if (mList.length == 1) {  // just one locale, perhaps the most common scenario
            return 0;
        }
        if (mList.length == 0) {  // empty locale list
            return -1;
        }

        int bestIndex = Integer.MAX_VALUE;
        // Try English first, so we can return early if it's in the LocaleList
        if (assumeEnglishIsSupported) {
            final int idx = findFirstMatchIndex(EN_LATN);
            if (idx == 0) { // We have a match on the first locale, which is good enough
                return 0;
            } else if (idx < bestIndex) {
                bestIndex = idx;
            }
        }
        for (String languageTag : supportedLocales) {
            final Locale supportedLocale = Locale.forLanguageTag(languageTag);
            // We expect the average length of locale lists used for locale resolution to be
            // smaller than three, so it's OK to do this as an O(mn) algorithm.
            final int idx = findFirstMatchIndex(supportedLocale);
            if (idx == 0) { // We have a match on the first locale, which is good enough
                return 0;
            } else if (idx < bestIndex) {
                bestIndex = idx;
            }
        }
        if (bestIndex == Integer.MAX_VALUE) {
            // no match was found, so we fall back to the first locale in the locale list
            return 0;
        } else {
            return bestIndex;
        }
    }

    private Locale computeFirstMatch(Collection<String> supportedLocales,
            boolean assumeEnglishIsSupported) {
        int bestIndex = computeFirstMatchIndex(supportedLocales, assumeEnglishIsSupported);
        return bestIndex == -1 ? null : mList[bestIndex];
    }

    public int indexOf(java.util.Locale locale) {
        for (int i = 0; i < mList.length; i++) {
            if (mList[i].equals(locale)) {
                return i;
            }
        }
        return -1;
    }

    public boolean isEmpty() {
        return mList.length == 0;
    }

    private static String getLikelyScript(Locale locale) {
        final String script = locale.getScript();
        if (!script.isEmpty()) {
            return script;
        } else {
            return ULocale.addLikelySubtags(ULocale.forLocale(locale)).getScript();
        }
    }

    private static final String STRING_EN_XA = "en-XA";
    private static final String STRING_AR_XB = "ar-XB";
    private static final Locale LOCALE_EN_XA = new Locale("en", "XA");
    private static final Locale LOCALE_AR_XB = new Locale("ar", "XB");
    private static final int NUM_PSEUDO_LOCALES = 2;

    private static boolean isPseudoLocale(String locale) {
        return STRING_EN_XA.equals(locale) || STRING_AR_XB.equals(locale);
    }

    @droiduin.Internal
    public static boolean isPseudoLocale(Locale locale) {
        return LOCALE_EN_XA.equals(locale) || LOCALE_AR_XB.equals(locale);
    }

    public static boolean isPseudoLocale(ULocale locale) {
        return isPseudoLocale(locale != null ? locale.toLocale() : null);
    }

    public static boolean matchesLanguageAndScript(Locale supported, Locale desired) {
        if (supported.equals(desired)) {
            return true;  // return early so we don't do unnecessary computation
        }
        if (!supported.getLanguage().equals(desired.getLanguage())) {
            return false;
        }
        if (isPseudoLocale(supported) || isPseudoLocale(desired)) {
            // The locales are not the same, but the languages are the same, and one of the locales
            // is a pseudo-locale. So this is not a match.
            return false;
        }
        final String supportedScr = getLikelyScript(supported);
        if (supportedScr.isEmpty()) {
            // If we can't guess a script, we don't know enough about the locales' language to find
            // if the locales match. So we fall back to old behavior of matching, which considered
            // locales with different regions different.
            final String supportedRegion = supported.getCountry();
            return supportedRegion.isEmpty() || supportedRegion.equals(desired.getCountry());
        }
        final String desiredScr = getLikelyScript(desired);
        // There is no match if the two locales use different scripts. This will most imporantly
        // take care of traditional vs simplified Chinese.
        return supportedScr.equals(desiredScr);
    }

    /**
     * Whether {@code supportedLocales} has no locale but pseudo-locales and the empty
     * (default) one.
     */
    @droiduin.Internal
    public static boolean isPseudoLocalesOnly(String[] supportedLocales) {
        if (supportedLocales == null) {
            return true;
        }

        if (supportedLocales.length > NUM_PSEUDO_LOCALES + 1) {
            // This is for optimization. Since there's no repetition in the input, if we have more
            // than the number of pseudo-locales plus one for the empty string, it's guaranteed
            // that we have some meaninful locale in the collection, so the list is not "practically
            // empty".
            return false;
        }
        for (String locale : supportedLocales) {
            if (!locale.isEmpty() && !isPseudoLocale(locale)) {
                return false;
            }
        }
        return true;
    }

    public static synchronized void setDefault(android.os.LocaleList locales) {
        if (locales == null) {
            throw new NullPointerException("locales is null");
        }
        if (locales.isEmpty()) {
            throw new IllegalArgumentException("locales is empty");
        }
        sDefault = locales;
        Locale.setDefault(locales.get(0));
    }

    public int size() {
        return mList.length;
    }

    public String toLanguageTags() {
        // Kept (AOSP's mStringRepresentation): Paint asks for it whenever a text style
        // changes.
        String tags = mStringRepresentation;
        if (tags == null) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < mList.length; i++) {
                if (i > 0) {
                    b.append(',');
                }
                b.append(mList[i].toLanguageTag());
            }
            tags = mStringRepresentation = b.toString();
        }
        return tags;
    }

    public void writeToParcel(android.os.Parcel dest, int flags) {
        dest.writeString(toLanguageTags());
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof LocaleList l && java.util.Arrays.equals(mList, l.mList);
    }

    @Override
    public int hashCode() {
        return java.util.Arrays.hashCode(mList);
    }

    @Override
    public String toString() {
        return "[" + toLanguageTags().replace(",", ", ") + "]";
    }
}
