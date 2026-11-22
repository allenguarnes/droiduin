package android.os;

import java.util.Locale;

/**
 * An immutable, ordered list of preferred {@link Locale}s without duplicates. Matching
 * ({@link #getFirstMatch}) compares language and script only; Android also uses ICU's likely
 * subtags and region distance. Parceling is not implemented.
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
        if (mList.length == 0) {
            return null;
        }
        if (supportedLocales == null || supportedLocales.length == 0) {
            return mList[0];
        }
        for (Locale l : mList) {
            for (String tag : supportedLocales) {
                if (matchesLanguageAndScript(Locale.forLanguageTag(tag), l)) {
                    return l;
                }
            }
        }
        return mList[0];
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

    public static boolean isPseudoLocale(android.icu.util.ULocale p0) {
        throw new droiduin.NotImplemented("android.os.LocaleList#isPseudoLocale(android.icu.util.ULocale)");
    }

    public static boolean matchesLanguageAndScript(java.util.Locale supported,
            java.util.Locale desired) {
        if (supported.equals(desired)) {
            return true;
        }
        if (!supported.getLanguage().equals(desired.getLanguage())) {
            return false;
        }
        String a = supported.getScript();
        String b = desired.getScript();
        return a.isEmpty() || b.isEmpty() || a.equals(b);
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
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < mList.length; i++) {
            if (i > 0) {
                b.append(',');
            }
            b.append(mList[i].toLanguageTag());
        }
        return b.toString();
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
