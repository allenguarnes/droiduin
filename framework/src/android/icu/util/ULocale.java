package android.icu.util;

/**
 * ICU locale over {@link java.util.Locale}: ICU ids ({@code de_DE@collation=phonebook}) and
 * BCP 47 tags, subtags, Unicode keywords (legacy keyword names mapped to their BCP 47 keys),
 * display names from the JDK, and {@link #addLikelySubtags} from a table of common languages
 * (script and region; other languages are returned unchanged), {@link #acceptLanguage} over
 * likely subtags. Ill-formed builder input throws {@link java.util.IllformedLocaleException}.
 */
public final class ULocale implements java.lang.Comparable<android.icu.util.ULocale>, java.io.Serializable {
    public static final android.icu.util.ULocale CANADA = new ULocale(java.util.Locale.CANADA);
    public static final android.icu.util.ULocale CANADA_FRENCH = new ULocale(java.util.Locale.CANADA_FRENCH);
    public static final android.icu.util.ULocale CHINA = new ULocale("zh_Hans_CN");
    public static final android.icu.util.ULocale CHINESE = new ULocale(java.util.Locale.CHINESE);
    public static final android.icu.util.ULocale ENGLISH = new ULocale(java.util.Locale.ENGLISH);
    public static final android.icu.util.ULocale FRANCE = new ULocale(java.util.Locale.FRANCE);
    public static final android.icu.util.ULocale FRENCH = new ULocale(java.util.Locale.FRENCH);
    public static final android.icu.util.ULocale GERMAN = new ULocale(java.util.Locale.GERMAN);
    public static final android.icu.util.ULocale GERMANY = new ULocale(java.util.Locale.GERMANY);
    public static final android.icu.util.ULocale ITALIAN = new ULocale(java.util.Locale.ITALIAN);
    public static final android.icu.util.ULocale ITALY = new ULocale(java.util.Locale.ITALY);
    public static final android.icu.util.ULocale JAPAN = new ULocale(java.util.Locale.JAPAN);
    public static final android.icu.util.ULocale JAPANESE = new ULocale(java.util.Locale.JAPANESE);
    public static final android.icu.util.ULocale KOREA = new ULocale(java.util.Locale.KOREA);
    public static final android.icu.util.ULocale KOREAN = new ULocale(java.util.Locale.KOREAN);
    public static final android.icu.util.ULocale PRC = CHINA;
    public static final char PRIVATE_USE_EXTENSION = 120;
    public static final android.icu.util.ULocale ROOT = new ULocale(java.util.Locale.ROOT);
    public static final android.icu.util.ULocale SIMPLIFIED_CHINESE = new ULocale("zh_Hans");
    public static final android.icu.util.ULocale TAIWAN = new ULocale("zh_Hant_TW");
    public static final android.icu.util.ULocale TRADITIONAL_CHINESE = new ULocale("zh_Hant");
    public static final android.icu.util.ULocale UK = new ULocale(java.util.Locale.UK);
    public static final char UNICODE_LOCALE_EXTENSION = 117;
    public static final android.icu.util.ULocale US = new ULocale(java.util.Locale.US);
    public ULocale(String p0) {
        this(fromId(p0));
    }
    public ULocale(String p0, String p1) {
        this(p0, p1, null);
    }
    public ULocale(String p0, String p1, String p2) {
        this(fromId(join(p0, p1, p2)));
    }
    public static android.icu.util.ULocale acceptLanguage(String p0, android.icu.util.ULocale[] p1, boolean[] p2) {
        java.util.List<ULocale> desired;
        try {
            desired = p0 == null ? null : parseAcceptLanguage(p0);
        } catch (IllegalArgumentException e) {
            desired = null;
        }
        return bestMatch(desired, p1, p2);
    }
    public static android.icu.util.ULocale acceptLanguage(android.icu.util.ULocale[] p0, android.icu.util.ULocale[] p1, boolean[] p2) {
        return bestMatch(p0 == null ? null : java.util.Arrays.asList(p0), p1, p2);
    }
    public static android.icu.util.ULocale acceptLanguage(String p0, boolean[] p1) {
        return acceptLanguage(p0, getAvailableLocales(), p1);
    }
    public static android.icu.util.ULocale acceptLanguage(android.icu.util.ULocale[] p0, boolean[] p1) {
        return acceptLanguage(p0, getAvailableLocales(), p1);
    }
    public static android.icu.util.ULocale addLikelySubtags(android.icu.util.ULocale p0) {
        java.util.Locale l = p0.mLocale;
        String language = l.getLanguage().isEmpty() ? "en" : l.getLanguage();
        String likely = LIKELY.get(language);
        if (likely == null) {
            return p0;
        }
        String script = l.getScript();
        String region = l.getCountry();
        if (language.equals("zh") && script.isEmpty()
                && (region.equals("TW") || region.equals("HK") || region.equals("MO"))) {
            script = "Hant";
        }
        if (script.isEmpty()) {
            script = likely.substring(0, 4);
        }
        if (region.isEmpty()) {
            region = language.equals("zh") && script.equals("Hant") ? "TW"
                    : likely.substring(5);
        }
        try {
            return new ULocale(new java.util.Locale.Builder().setLocale(l).setLanguage(language)
                    .setScript(script).setRegion(region).build());
        } catch (java.util.IllformedLocaleException e) {
            return p0;
        }
    }
    public static String canonicalize(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#canonicalize(java.lang.String)");
    }
    public Object clone() {
        return this;
    }
    public int compareTo(android.icu.util.ULocale p0) {
        return getName().compareTo(p0.getName());
    }
    public static android.icu.util.ULocale createCanonical(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#createCanonical(java.lang.String)");
    }
    public static android.icu.util.ULocale createCanonical(android.icu.util.ULocale p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#createCanonical(android.icu.util.ULocale)");
    }
    public static android.icu.util.ULocale forLanguageTag(String p0) {
        return new ULocale(java.util.Locale.forLanguageTag(p0));
    }
    public static android.icu.util.ULocale forLocale(java.util.Locale p0) {
        return p0 == null ? null : new ULocale(p0);
    }
    public static android.icu.util.ULocale[] getAvailableLocales() {
        java.util.Locale[] all = java.util.Locale.getAvailableLocales();
        ULocale[] out = new ULocale[all.length];
        for (int i = 0; i < all.length; i++) {
            out[i] = new ULocale(all[i]);
        }
        return out;
    }
    public static java.util.Collection<android.icu.util.ULocale> getAvailableLocalesByType(android.icu.util.ULocale.AvailableType p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getAvailableLocalesByType(android.icu.util.ULocale.AvailableType)");
    }
    public String getBaseName() {
        return name(false);
    }
    public static String getBaseName(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getBaseName(java.lang.String)");
    }
    public String getCharacterOrientation() {
        return isRightToLeft() ? "right-to-left" : "left-to-right";
    }
    public String getCountry() {
        return mLocale.getCountry();
    }
    public static String getCountry(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getCountry(java.lang.String)");
    }
    public static android.icu.util.ULocale getDefault() {
        return new ULocale(java.util.Locale.getDefault());
    }
    public static android.icu.util.ULocale getDefault(android.icu.util.ULocale.Category p0) {
        return new ULocale(java.util.Locale.getDefault(p0 == Category.DISPLAY
                ? java.util.Locale.Category.DISPLAY : java.util.Locale.Category.FORMAT));
    }
    public String getDisplayCountry() {
        return mLocale.getDisplayCountry();
    }
    public String getDisplayCountry(android.icu.util.ULocale p0) {
        return mLocale.getDisplayCountry(p0.mLocale);
    }
    public static String getDisplayCountry(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayCountry(java.lang.String,java.lang.String)");
    }
    public static String getDisplayCountry(String p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayCountry(java.lang.String,android.icu.util.ULocale)");
    }
    public static String getDisplayKeyword(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayKeyword(java.lang.String)");
    }
    public static String getDisplayKeyword(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayKeyword(java.lang.String,java.lang.String)");
    }
    public static String getDisplayKeyword(String p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayKeyword(java.lang.String,android.icu.util.ULocale)");
    }
    public String getDisplayKeywordValue(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayKeywordValue(java.lang.String)");
    }
    public String getDisplayKeywordValue(String p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayKeywordValue(java.lang.String,android.icu.util.ULocale)");
    }
    public static String getDisplayKeywordValue(String p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayKeywordValue(java.lang.String,java.lang.String,java.lang.String)");
    }
    public static String getDisplayKeywordValue(String p0, String p1, android.icu.util.ULocale p2) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayKeywordValue(java.lang.String,java.lang.String,android.icu.util.ULocale)");
    }
    public String getDisplayLanguage() {
        return mLocale.getDisplayLanguage();
    }
    public String getDisplayLanguage(android.icu.util.ULocale p0) {
        return mLocale.getDisplayLanguage(p0.mLocale);
    }
    public static String getDisplayLanguage(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayLanguage(java.lang.String,java.lang.String)");
    }
    public static String getDisplayLanguage(String p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayLanguage(java.lang.String,android.icu.util.ULocale)");
    }
    public String getDisplayLanguageWithDialect() {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayLanguageWithDialect()");
    }
    public String getDisplayLanguageWithDialect(android.icu.util.ULocale p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayLanguageWithDialect(android.icu.util.ULocale)");
    }
    public static String getDisplayLanguageWithDialect(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayLanguageWithDialect(java.lang.String,java.lang.String)");
    }
    public static String getDisplayLanguageWithDialect(String p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayLanguageWithDialect(java.lang.String,android.icu.util.ULocale)");
    }
    public String getDisplayName() {
        return mLocale.getDisplayName();
    }
    public String getDisplayName(android.icu.util.ULocale p0) {
        return mLocale.getDisplayName(p0.mLocale);
    }
    public static String getDisplayName(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayName(java.lang.String,java.lang.String)");
    }
    public static String getDisplayName(String p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayName(java.lang.String,android.icu.util.ULocale)");
    }
    public String getDisplayNameWithDialect() {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayNameWithDialect()");
    }
    public String getDisplayNameWithDialect(android.icu.util.ULocale p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayNameWithDialect(android.icu.util.ULocale)");
    }
    public static String getDisplayNameWithDialect(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayNameWithDialect(java.lang.String,java.lang.String)");
    }
    public static String getDisplayNameWithDialect(String p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayNameWithDialect(java.lang.String,android.icu.util.ULocale)");
    }
    public String getDisplayScript() {
        return mLocale.getDisplayScript();
    }
    public String getDisplayScript(android.icu.util.ULocale p0) {
        return mLocale.getDisplayScript(p0.mLocale);
    }
    public static String getDisplayScript(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayScript(java.lang.String,java.lang.String)");
    }
    public static String getDisplayScript(String p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayScript(java.lang.String,android.icu.util.ULocale)");
    }
    public String getDisplayVariant() {
        return mLocale.getDisplayVariant();
    }
    public String getDisplayVariant(android.icu.util.ULocale p0) {
        return mLocale.getDisplayVariant(p0.mLocale);
    }
    public static String getDisplayVariant(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayVariant(java.lang.String,java.lang.String)");
    }
    public static String getDisplayVariant(String p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getDisplayVariant(java.lang.String,android.icu.util.ULocale)");
    }
    public String getExtension(char p0) {
        return mLocale.getExtension(p0);
    }
    public java.util.Set<java.lang.Character> getExtensionKeys() {
        return mLocale.getExtensionKeys();
    }
    public static String getFallback(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getFallback(java.lang.String)");
    }
    public android.icu.util.ULocale getFallback() {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getFallback()");
    }
    public String getISO3Country() {
        return mLocale.getISO3Country();
    }
    public static String getISO3Country(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getISO3Country(java.lang.String)");
    }
    public String getISO3Language() {
        return mLocale.getISO3Language();
    }
    public static String getISO3Language(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getISO3Language(java.lang.String)");
    }
    public static String[] getISOCountries() {
        return java.util.Locale.getISOCountries();
    }
    public static String[] getISOLanguages() {
        return java.util.Locale.getISOLanguages();
    }
    public String getKeywordValue(String p0) {
        return toLegacyType(mLocale.getUnicodeLocaleType(toUnicodeKey(p0)));
    }
    public static String getKeywordValue(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getKeywordValue(java.lang.String,java.lang.String)");
    }
    public java.util.Iterator<java.lang.String> getKeywords() {
        java.util.ArrayList<String> keys = new java.util.ArrayList<>();
        for (String key : mLocale.getUnicodeLocaleKeys()) {
            keys.add(toLegacy(key));
        }
        java.util.Collections.sort(keys);
        return keys.isEmpty() ? null : keys.iterator();
    }
    public static java.util.Iterator<java.lang.String> getKeywords(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getKeywords(java.lang.String)");
    }
    public String getLanguage() {
        return mLocale.getLanguage();
    }
    public static String getLanguage(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getLanguage(java.lang.String)");
    }
    public String getLineOrientation() {
        return "top-to-bottom";
    }
    public String getName() {
        return name(true);
    }
    public static String getName(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getName(java.lang.String)");
    }
    public String getScript() {
        return mLocale.getScript();
    }
    public static String getScript(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getScript(java.lang.String)");
    }
    public java.util.Set<java.lang.String> getUnicodeLocaleAttributes() {
        return mLocale.getUnicodeLocaleAttributes();
    }
    public java.util.Set<java.lang.String> getUnicodeLocaleKeys() {
        return mLocale.getUnicodeLocaleKeys();
    }
    public String getUnicodeLocaleType(String p0) {
        return mLocale.getUnicodeLocaleType(p0);
    }
    public String getVariant() {
        return mLocale.getVariant();
    }
    public static String getVariant(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#getVariant(java.lang.String)");
    }
    public boolean isRightToLeft() {
        String script = getScript().isEmpty() ? addLikelySubtags(this).getScript() : getScript();
        return RTL_SCRIPTS.contains(script);
    }
    public static android.icu.util.ULocale minimizeSubtags(android.icu.util.ULocale p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#minimizeSubtags(android.icu.util.ULocale)");
    }
    public android.icu.util.ULocale setKeywordValue(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#setKeywordValue(java.lang.String,java.lang.String)");
    }
    public static String setKeywordValue(String p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#setKeywordValue(java.lang.String,java.lang.String,java.lang.String)");
    }
    public String toLanguageTag() {
        return mLocale.toLanguageTag();
    }
    public static String toLegacyKey(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#toLegacyKey(java.lang.String)");
    }
    public static String toLegacyType(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#toLegacyType(java.lang.String,java.lang.String)");
    }
    public java.util.Locale toLocale() {
        return mLocale;
    }
    public static String toUnicodeLocaleKey(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#toUnicodeLocaleKey(java.lang.String)");
    }
    public static String toUnicodeLocaleType(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.ULocale#toUnicodeLocaleType(java.lang.String,java.lang.String)");
    }
    public enum AvailableType {
        DEFAULT, ONLY_LEGACY_ALIASES, WITH_LEGACY_ALIASES;
    }
    public static final class Builder {
        private final java.util.Locale.Builder mBuilder;

        public Builder() {
            mBuilder = new java.util.Locale.Builder();
        }
        public android.icu.util.ULocale.Builder addUnicodeLocaleAttribute(String p0) {
            mBuilder.addUnicodeLocaleAttribute(p0);
            return this;
        }
        public android.icu.util.ULocale build() {
            return new ULocale(mBuilder.build());
        }
        public android.icu.util.ULocale.Builder clear() {
            mBuilder.clear();
            return this;
        }
        public android.icu.util.ULocale.Builder clearExtensions() {
            mBuilder.clearExtensions();
            return this;
        }
        public android.icu.util.ULocale.Builder removeUnicodeLocaleAttribute(String p0) {
            mBuilder.removeUnicodeLocaleAttribute(p0);
            return this;
        }
        public android.icu.util.ULocale.Builder setExtension(char p0, String p1) {
            mBuilder.setExtension(p0, p1);
            return this;
        }
        public android.icu.util.ULocale.Builder setLanguage(String p0) {
            mBuilder.setLanguage(p0);
            return this;
        }
        public android.icu.util.ULocale.Builder setLanguageTag(String p0) {
            mBuilder.setLanguageTag(p0);
            return this;
        }
        public android.icu.util.ULocale.Builder setLocale(android.icu.util.ULocale p0) {
            mBuilder.setLocale(p0 == null ? java.util.Locale.ROOT : p0.mLocale);
            return this;
        }
        public android.icu.util.ULocale.Builder setRegion(String p0) {
            mBuilder.setRegion(p0);
            return this;
        }
        public android.icu.util.ULocale.Builder setScript(String p0) {
            mBuilder.setScript(p0);
            return this;
        }
        public android.icu.util.ULocale.Builder setUnicodeLocaleKeyword(String p0, String p1) {
            mBuilder.setUnicodeLocaleKeyword(p0, p1);
            return this;
        }
        public android.icu.util.ULocale.Builder setVariant(String p0) {
            mBuilder.setVariant(p0);
            return this;
        }
    }
    public enum Category {
        DISPLAY, FORMAT;
    }

    private final java.util.Locale mLocale;

    private ULocale(java.util.Locale locale) {
        mLocale = locale;
    }

    private static final java.util.regex.Pattern ACCEPT_ITEM =
            java.util.regex.Pattern.compile("\\s*(\\S*)\\s*;\\s*q\\s*=\\s*(\\S*)");

    /**
     * An HTTP Accept-Language list as ICU's LocalePriorityList reads it: by descending q,
     * ties in list order, q=0 dropped, a repeated locale keeping its last position. Throws
     * IllegalArgumentException on a q outside 0..1 or not a number.
     */
    private static java.util.List<ULocale> parseAcceptLanguage(String list) {
        java.util.Map<ULocale, Double> weights = new java.util.LinkedHashMap<>();
        java.util.regex.Matcher m = ACCEPT_ITEM.matcher("");
        for (String item : list.trim().split("\\s*,\\s*")) {
            String tag = item;
            double weight = 1.0;
            if (m.reset(item).matches()) {
                tag = m.group(1);
                weight = Double.parseDouble(m.group(2));
                if (!(0.0 <= weight && weight <= 1.0)) {
                    throw new IllegalArgumentException("Illegal weight, must be 0..1: " + weight);
                }
            } else if (item.isEmpty()) {
                continue;
            }
            ULocale locale;
            try {
                locale = new ULocale(tag);
            } catch (java.util.IllformedLocaleException e) {
                continue; // "*" and other tags no locale can match
            }
            weights.remove(locale);
            if (weight > 0.0) {
                weights.put(locale, weight);
            }
        }
        java.util.List<java.util.Map.Entry<ULocale, Double>> sorted =
                new java.util.ArrayList<>(weights.entrySet());
        sorted.sort(java.util.Map.Entry.comparingByValue(java.util.Comparator.reverseOrder()));
        java.util.List<ULocale> out = new java.util.ArrayList<>(sorted.size());
        for (java.util.Map.Entry<ULocale, Double> e : sorted) {
            out.add(e.getKey());
        }
        return out;
    }

    /**
     * ICU's acceptLanguage over a simplified LocaleMatcher: the first desired locale with a
     * match wins; per desired locale an equal supported locale beats one with the same
     * likely language, script and region, which beats one with the same likely language and
     * script. {@code fallback[0]} is false only for an equal match (ICU leaves it true when
     * nothing matches). Null lists match nothing.
     * shortcut: no CLDR language distances (no match across languages, e.g. nb for no, and
     * no closest-region pick); port LocaleMatcher if apps need them.
     */
    private static ULocale bestMatch(java.util.List<ULocale> desired, ULocale[] supported,
            boolean[] fallback) {
        if (fallback != null && fallback.length > 0) {
            fallback[0] = true;
        }
        if (desired == null || supported == null) {
            return null;
        }
        java.util.Locale[] likely = new java.util.Locale[supported.length];
        for (int i = 0; i < supported.length; i++) {
            likely[i] = supported[i] == null ? null : addLikelySubtags(supported[i]).mLocale;
        }
        for (ULocale want : desired) {
            if (want == null) {
                continue;
            }
            java.util.Locale wantLikely = addLikelySubtags(want).mLocale;
            int best = -1;
            int bestScore = 0;
            for (int i = 0; i < supported.length && bestScore < 3; i++) {
                if (likely[i] == null) {
                    continue;
                }
                int score = want.equals(supported[i]) ? 3
                        : !wantLikely.getLanguage().equals(likely[i].getLanguage())
                                || !wantLikely.getScript().equals(likely[i].getScript()) ? 0
                        : wantLikely.getCountry().equals(likely[i].getCountry()) ? 2 : 1;
                if (score > bestScore) {
                    best = i;
                    bestScore = score;
                }
            }
            if (best >= 0) {
                if (bestScore == 3 && fallback != null && fallback.length > 0) {
                    fallback[0] = false;
                }
                return supported[best];
            }
        }
        return null;
    }

    /** ICU keyword names and their BCP 47 Unicode extension keys. */
    private static final String[][] KEYWORDS = {
        {"calendar", "ca"}, {"collation", "co"}, {"currency", "cu"}, {"numbers", "nu"},
        {"hours", "hc"}, {"measure", "ms"}, {"timezone", "tz"}, {"colstrength", "ks"},
        {"lb", "lb"}, {"rg", "rg"}, {"sd", "sd"}, {"em", "em"}, {"fw", "fw"},
    };

    private static String toUnicodeKey(String keyword) {
        String lower = keyword.toLowerCase(java.util.Locale.ROOT);
        for (String[] k : KEYWORDS) {
            if (k[0].equals(lower)) {
                return k[1];
            }
        }
        return lower;
    }

    private static String toLegacy(String key) {
        for (String[] k : KEYWORDS) {
            if (k[1].equals(key)) {
                return k[0];
            }
        }
        return key;
    }

    /** ICU legacy keyword types longer or other than their BCP 47 types. */
    private static final String[][] TYPES = {
        {"phonebook", "phonebk"}, {"traditional", "trad"}, {"dictionary", "dict"},
        {"gregorian", "gregory"}, {"ethiopic-amete-alem", "ethioaa"}, {"gb2312han", "gb2312"},
    };

    private static String toUnicodeType(String type) {
        for (String[] t : TYPES) {
            if (t[0].equals(type)) {
                return t[1];
            }
        }
        return type;
    }

    private static String toLegacyType(String type) {
        if (type == null) {
            return null;
        }
        for (String[] t : TYPES) {
            if (t[1].equals(type)) {
                return t[0];
            }
        }
        return type;
    }

    private static String join(String language, String country, String variant) {
        StringBuilder sb = new StringBuilder(language == null ? "" : language);
        if (country != null && !country.isEmpty() || variant != null && !variant.isEmpty()) {
            sb.append('_').append(country == null ? "" : country);
        }
        if (variant != null && !variant.isEmpty()) {
            sb.append('_').append(variant);
        }
        return sb.toString();
    }

    /**
     * An ICU locale id ({@code language[_Script][_REGION][_VARIANT][@key=value;...]}, '-'
     * separators accepted) as a JDK locale.
     */
    private static java.util.Locale fromId(String id) {
        if (id == null) {
            id = "";
        }
        int at = id.indexOf('@');
        String base = at < 0 ? id : id.substring(0, at);
        String[] parts = base.split("[_-]", -1);
        String language = parts[0];
        String script = "";
        String region = "";
        StringBuilder variant = new StringBuilder();
        int i = 1;
        if (i < parts.length && parts[i].length() == 4 && isAlpha(parts[i])) {
            script = parts[i++];
        }
        if (i < parts.length && (parts[i].length() == 2 && isAlpha(parts[i])
                || parts[i].length() == 3 && parts[i].chars().allMatch(Character::isDigit)
                || parts[i].isEmpty())) {
            region = parts[i++];
        }
        for (; i < parts.length; i++) {
            if (!parts[i].isEmpty()) {
                variant.append(variant.length() == 0 ? "" : "_").append(parts[i]);
            }
        }
        java.util.Locale.Builder b = new java.util.Locale.Builder();
        java.util.Locale locale;
        try {
            b.setLanguage(language).setScript(script).setRegion(region)
                    .setVariant(variant.toString());
            locale = b.build();
        } catch (java.util.IllformedLocaleException e) {
            locale = new java.util.Locale(language, region, variant.toString());
            b.setLocale(locale);
        }
        if (at >= 0) {
            for (String kv : id.substring(at + 1).split(";")) {
                int eq = kv.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                try {
                    b.setUnicodeLocaleKeyword(toUnicodeKey(kv.substring(0, eq).trim()),
                            toUnicodeType(kv.substring(eq + 1).trim()
                                    .toLowerCase(java.util.Locale.ROOT)));
                    locale = b.build();
                } catch (java.util.IllformedLocaleException e) {
                    // Not expressible as a BCP 47 keyword: dropped.
                }
            }
        }
        return locale;
    }

    private static boolean isAlpha(String s) {
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c >= 128 || !Character.isLetter(c)) {
                return false;
            }
        }
        return true;
    }

    /** The ICU id: {@code language[_Script][_REGION][_VARIANT]}, then the keywords. */
    private String name(boolean keywords) {
        StringBuilder sb = new StringBuilder(mLocale.getLanguage());
        if (!mLocale.getScript().isEmpty()) {
            sb.append('_').append(mLocale.getScript());
        }
        if (!mLocale.getCountry().isEmpty() || !mLocale.getVariant().isEmpty()) {
            sb.append('_').append(mLocale.getCountry());
        }
        if (!mLocale.getVariant().isEmpty()) {
            sb.append('_').append(mLocale.getVariant());
        }
        if (keywords && !mLocale.getUnicodeLocaleKeys().isEmpty()) {
            java.util.TreeMap<String, String> sorted = new java.util.TreeMap<>();
            for (String key : mLocale.getUnicodeLocaleKeys()) {
                sorted.put(toLegacy(key), toLegacyType(mLocale.getUnicodeLocaleType(key)));
            }
            char sep = '@';
            for (java.util.Map.Entry<String, String> e : sorted.entrySet()) {
                sb.append(sep).append(e.getKey()).append('=').append(e.getValue());
                sep = ';';
            }
        }
        return sb.toString();
    }

    private static final java.util.Set<String> RTL_SCRIPTS = java.util.Set.of(
            "Arab", "Hebr", "Thaa", "Syrc", "Nkoo", "Adlm", "Rohg", "Mand", "Samr", "Mend");

    /** Likely "Script_REGION" by language (CLDR likelySubtags, common languages only). */
    private static final java.util.Map<String, String> LIKELY = new java.util.HashMap<>();

    static {
        String[] table = {
            "af Latn_ZA", "am Ethi_ET", "ar Arab_EG", "az Latn_AZ", "be Cyrl_BY", "bg Cyrl_BG",
            "bn Beng_BD", "bs Latn_BA", "ca Latn_ES", "ckb Arab_IQ", "cs Latn_CZ", "cy Latn_GB",
            "da Latn_DK", "de Latn_DE", "dv Thaa_MV", "el Grek_GR", "en Latn_US", "eo Latn_001",
            "es Latn_ES", "et Latn_EE", "eu Latn_ES", "fa Arab_IR", "fi Latn_FI", "fil Latn_PH",
            "fr Latn_FR", "ga Latn_IE", "gl Latn_ES", "gu Gujr_IN", "he Hebr_IL", "hi Deva_IN",
            "hr Latn_HR", "hu Latn_HU", "hy Armn_AM", "id Latn_ID", "in Latn_ID", "is Latn_IS",
            "it Latn_IT", "iw Hebr_IL", "ja Jpan_JP", "ka Geor_GE", "kk Cyrl_KZ", "km Khmr_KH",
            "kn Knda_IN", "ko Kore_KR", "ky Cyrl_KG", "lo Laoo_LA", "lt Latn_LT", "lv Latn_LV",
            "mk Cyrl_MK", "ml Mlym_IN", "mn Cyrl_MN", "mr Deva_IN", "ms Latn_MY", "mt Latn_MT",
            "my Mymr_MM", "nb Latn_NO", "ne Deva_NP", "nl Latn_NL", "nn Latn_NO", "no Latn_NO",
            "pa Guru_IN", "pl Latn_PL", "ps Arab_AF", "pt Latn_BR", "ro Latn_RO", "ru Cyrl_RU",
            "sd Arab_PK", "si Sinh_LK", "sk Latn_SK", "sl Latn_SI", "sq Latn_AL", "sr Cyrl_RS",
            "sv Latn_SE", "sw Latn_TZ", "ta Taml_IN", "te Telu_IN", "tg Cyrl_TJ", "th Thai_TH",
            "tl Latn_PH", "tr Latn_TR", "ug Arab_CN", "uk Cyrl_UA", "ur Arab_PK", "uz Latn_UZ",
            "vi Latn_VN", "yi Hebr_UA", "zh Hans_CN", "zu Latn_ZA",
        };
        for (String entry : table) {
            int space = entry.indexOf(' ');
            LIKELY.put(entry.substring(0, space), entry.substring(space + 1));
        }
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof ULocale other && mLocale.equals(other.mLocale);
    }

    @Override
    public int hashCode() {
        return mLocale.hashCode();
    }

    @Override
    public String toString() {
        return getName();
    }
}
