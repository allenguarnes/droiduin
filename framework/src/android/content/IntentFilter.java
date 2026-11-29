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

// Derived from AOSP frameworks/base/core/java/android/content/IntentFilter.java @ android-15.0.0_r36

package android.content;

public class IntentFilter implements android.os.Parcelable {
    // Droiduin: actions, categories, schemes, scheme-specific parts, authorities, paths, MIME
    // types and priority, with AOSP's matching rules, parcel layout and XML form. Relative
    // filter groups, MIME groups, extras and autoVerify are not implemented (their members
    // throw droiduin.NotImplemented; their XML tags are skipped), so a filter never has them.
    private int mPriority;
    private final java.util.ArrayList<String> mActions;
    private java.util.ArrayList<String> mCategories;
    private java.util.ArrayList<String> mDataSchemes;
    private java.util.ArrayList<String> mDataTypes;
    private java.util.ArrayList<AuthorityEntry> mDataAuthorities;
    private java.util.ArrayList<android.os.PatternMatcher> mDataPaths;
    private java.util.ArrayList<android.os.PatternMatcher> mDataSchemeSpecificParts;
    private boolean mHasPartialTypes;

    public static final android.os.Parcelable.Creator<android.content.IntentFilter> CREATOR =
            new android.os.Parcelable.Creator<android.content.IntentFilter>() {
                @Override
                public IntentFilter createFromParcel(android.os.Parcel source) {
                    return new IntentFilter(source);
                }

                @Override
                public IntentFilter[] newArray(int size) {
                    return new IntentFilter[size];
                }
            };
    public static final int MATCH_ADJUSTMENT_MASK = 65535;
    public static final int MATCH_ADJUSTMENT_NORMAL = 32768;
    public static final int MATCH_CATEGORY_EMPTY = 1048576;
    public static final int MATCH_CATEGORY_HOST = 3145728;
    public static final int MATCH_CATEGORY_MASK = 268369920;
    public static final int MATCH_CATEGORY_PATH = 5242880;
    public static final int MATCH_CATEGORY_PORT = 4194304;
    public static final int MATCH_CATEGORY_SCHEME = 2097152;
    public static final int MATCH_CATEGORY_SCHEME_SPECIFIC_PART = 5767168;
    public static final int MATCH_CATEGORY_TYPE = 6291456;
    public static final int NO_MATCH_ACTION = -3;
    public static final int NO_MATCH_CATEGORY = -4;
    public static final int NO_MATCH_DATA = -2;
    public static final int NO_MATCH_TYPE = -1;
    public static final int SYSTEM_HIGH_PRIORITY = 1000;
    public static final int SYSTEM_LOW_PRIORITY = -1000;
    public IntentFilter() {
        mActions = new java.util.ArrayList<>();
    }
    public IntentFilter(String p0) {
        mActions = new java.util.ArrayList<>();
        addAction(p0);
    }
    public IntentFilter(String p0, String p1) throws android.content.IntentFilter.MalformedMimeTypeException {
        mActions = new java.util.ArrayList<>();
        addAction(p0);
        addDataType(p1);
    }
    public IntentFilter(android.content.IntentFilter p0) {
        mPriority = p0.mPriority;
        mActions = new java.util.ArrayList<>(p0.mActions);
        mCategories = copy(p0.mCategories);
        mDataSchemes = copy(p0.mDataSchemes);
        mDataTypes = copy(p0.mDataTypes);
        mDataAuthorities = copy(p0.mDataAuthorities);
        mDataPaths = copy(p0.mDataPaths);
        mDataSchemeSpecificParts = copy(p0.mDataSchemeSpecificParts);
        mHasPartialTypes = p0.mHasPartialTypes;
    }
    public final java.util.Iterator<java.lang.String> actionsIterator() {
        return mActions.iterator();
    }
    public final void addAction(String p0) {
        if (!mActions.contains(p0)) {
            mActions.add(p0.intern());
        }
    }
    public final void addCategory(String p0) {
        if (mCategories == null) {
            mCategories = new java.util.ArrayList<>();
        }
        if (!mCategories.contains(p0)) {
            mCategories.add(p0.intern());
        }
    }
    public final void addDataAuthority(String p0, String p1) {
        if (mDataAuthorities == null) {
            mDataAuthorities = new java.util.ArrayList<>();
        }
        mDataAuthorities.add(new AuthorityEntry(p0.intern(), p1 != null ? p1.intern() : null));
    }
    public final void addDataPath(String p0, int p1) {
        if (mDataPaths == null) {
            mDataPaths = new java.util.ArrayList<>();
        }
        mDataPaths.add(new android.os.PatternMatcher(p0.intern(), p1));
    }
    public final void addDataScheme(String p0) {
        if (mDataSchemes == null) {
            mDataSchemes = new java.util.ArrayList<>();
        }
        if (!mDataSchemes.contains(p0)) {
            mDataSchemes.add(p0.intern());
        }
    }
    public final void addDataSchemeSpecificPart(String p0, int p1) {
        if (mDataSchemeSpecificParts == null) {
            mDataSchemeSpecificParts = new java.util.ArrayList<>();
        }
        mDataSchemeSpecificParts.add(new android.os.PatternMatcher(p0, p1));
    }
    public final void addDataType(String p0) throws android.content.IntentFilter.MalformedMimeTypeException {
        final int slashpos = p0.indexOf('/');
        final int typelen = p0.length();
        if (slashpos <= 0 || typelen < slashpos + 2) {
            throw new MalformedMimeTypeException(p0);
        }
        String internalType = p0;
        if (typelen == slashpos + 2 && p0.charAt(slashpos + 1) == '*') {
            internalType = p0.substring(0, slashpos);
            mHasPartialTypes = true;
        }
        if (mDataTypes == null) {
            mDataTypes = new java.util.ArrayList<>();
        }
        if (!mDataTypes.contains(internalType)) {
            mDataTypes.add(internalType.intern());
        }
    }
    public final void addUriRelativeFilterGroup(android.content.UriRelativeFilterGroup p0) {
        throw new droiduin.NotImplemented("android.content.IntentFilter#addUriRelativeFilterGroup(android.content.UriRelativeFilterGroup)");
    }
    public java.util.function.Predicate<android.content.Intent> asPredicate() {
        throw new droiduin.NotImplemented("android.content.IntentFilter#asPredicate()");
    }
    public java.util.function.Predicate<android.content.Intent> asPredicateWithTypeResolution(android.content.ContentResolver p0) {
        throw new droiduin.NotImplemented("android.content.IntentFilter#asPredicateWithTypeResolution(android.content.ContentResolver)");
    }
    public final java.util.Iterator<android.content.IntentFilter.AuthorityEntry> authoritiesIterator() {
        return mDataAuthorities != null ? mDataAuthorities.iterator() : null;
    }
    public final java.util.Iterator<java.lang.String> categoriesIterator() {
        return mCategories != null ? mCategories.iterator() : null;
    }
    public final void clearUriRelativeFilterGroups() {
        throw new droiduin.NotImplemented("android.content.IntentFilter#clearUriRelativeFilterGroups()");
    }
    public final int countActions() {
        return mActions.size();
    }
    public final int countCategories() {
        return mCategories != null ? mCategories.size() : 0;
    }
    public final int countDataAuthorities() {
        return mDataAuthorities != null ? mDataAuthorities.size() : 0;
    }
    public final int countDataPaths() {
        return mDataPaths != null ? mDataPaths.size() : 0;
    }
    public final int countDataSchemeSpecificParts() {
        return mDataSchemeSpecificParts != null ? mDataSchemeSpecificParts.size() : 0;
    }
    public final int countDataSchemes() {
        return mDataSchemes != null ? mDataSchemes.size() : 0;
    }
    public final int countDataTypes() {
        return mDataTypes != null ? mDataTypes.size() : 0;
    }
    public final int countUriRelativeFilterGroups() {
        return 0;
    }
    public static android.content.IntentFilter create(String p0, String p1) {
        try {
            return new IntentFilter(p0, p1);
        } catch (MalformedMimeTypeException e) {
            throw new RuntimeException("Bad MIME type", e);
        }
    }
    public final int describeContents() {
        return 0;
    }
    public void dump(android.util.Printer p0, String p1) {
        throw new droiduin.NotImplemented("android.content.IntentFilter#dump(android.util.Printer,java.lang.String)");
    }
    public final String getAction(int p0) {
        return mActions.get(p0);
    }
    public final String getCategory(int p0) {
        return mCategories.get(p0);
    }
    public final android.content.IntentFilter.AuthorityEntry getDataAuthority(int p0) {
        return mDataAuthorities.get(p0);
    }
    public final android.os.PatternMatcher getDataPath(int p0) {
        return mDataPaths.get(p0);
    }
    public final String getDataScheme(int p0) {
        return mDataSchemes.get(p0);
    }
    public final android.os.PatternMatcher getDataSchemeSpecificPart(int p0) {
        return mDataSchemeSpecificParts.get(p0);
    }
    public final String getDataType(int p0) {
        final String type = mDataTypes.get(p0);
        return type.indexOf('/') < 0 ? type + "/*" : type;
    }
    public final int getPriority() {
        return mPriority;
    }
    public final android.content.UriRelativeFilterGroup getUriRelativeFilterGroup(int p0) {
        throw new droiduin.NotImplemented("android.content.IntentFilter#getUriRelativeFilterGroup(int)");
    }
    public final boolean hasAction(String p0) {
        return p0 != null && mActions.contains(p0);
    }
    public final boolean hasCategory(String p0) {
        return mCategories != null && mCategories.contains(p0);
    }
    public final boolean hasDataAuthority(android.net.Uri p0) {
        return matchDataAuthority(p0) >= 0;
    }
    public final boolean hasDataPath(String p0) {
        if (mDataPaths == null) {
            return false;
        }
        for (int i = 0; i < mDataPaths.size(); i++) {
            if (mDataPaths.get(i).match(p0)) {
                return true;
            }
        }
        return false;
    }
    public final boolean hasDataScheme(String p0) {
        return mDataSchemes != null && mDataSchemes.contains(p0);
    }
    public final boolean hasDataSchemeSpecificPart(String p0) {
        if (mDataSchemeSpecificParts == null) {
            return false;
        }
        for (int i = 0; i < mDataSchemeSpecificParts.size(); i++) {
            if (mDataSchemeSpecificParts.get(i).match(p0)) {
                return true;
            }
        }
        return false;
    }
    public final boolean hasDataType(String p0) {
        return mDataTypes != null && findMimeType(p0);
    }
    public final int match(android.content.ContentResolver p0, android.content.Intent p1, boolean p2, String p3) {
        final String type = p2 ? p1.resolveType(p0) : p1.getType();
        return match(p1.getAction(), type, p1.getScheme(), p1.getData(), p1.getCategories(), p3);
    }
    public final int match(String p0, String p1, String p2, android.net.Uri p3, java.util.Set<java.lang.String> p4, String p5) {
        if (p0 != null && !matchAction(p0)) {
            return NO_MATCH_ACTION;
        }
        final int dataMatch = matchData(p1, p2, p3);
        if (dataMatch < 0) {
            return dataMatch;
        }
        if (matchCategories(p4) != null) {
            return NO_MATCH_CATEGORY;
        }
        return dataMatch;
    }
    public final boolean matchAction(String p0) {
        return hasAction(p0);
    }
    public final String matchCategories(java.util.Set<java.lang.String> p0) {
        if (p0 == null) {
            return null;
        }
        java.util.Iterator<String> it = p0.iterator();
        if (mCategories == null) {
            return it.hasNext() ? it.next() : null;
        }
        while (it.hasNext()) {
            final String category = it.next();
            if (!mCategories.contains(category)) {
                return category;
            }
        }
        return null;
    }
    public final int matchData(String p0, String p1, android.net.Uri p2) {
        final java.util.List<String> types = mDataTypes;
        final java.util.ArrayList<String> schemes = mDataSchemes;
        int match = MATCH_CATEGORY_EMPTY;
        if (types == null && schemes == null) {
            return ((p0 == null && p2 == null)
                ? (MATCH_CATEGORY_EMPTY + MATCH_ADJUSTMENT_NORMAL) : NO_MATCH_DATA);
        }
        if (schemes != null) {
            if (schemes.contains(p1 != null ? p1 : "")) {
                match = MATCH_CATEGORY_SCHEME;
            } else {
                return NO_MATCH_DATA;
            }
            if (mDataSchemeSpecificParts != null && p2 != null) {
                match = hasDataSchemeSpecificPart(p2.getSchemeSpecificPart())
                        ? MATCH_CATEGORY_SCHEME_SPECIFIC_PART : NO_MATCH_DATA;
            }
            // Without a matching scheme-specific part, the authority (and path) must match.
            if (match != MATCH_CATEGORY_SCHEME_SPECIFIC_PART) {
                if (mDataAuthorities != null) {
                    final int authMatch = matchDataAuthority(p2);
                    if (authMatch < 0) {
                        return NO_MATCH_DATA;
                    }
                    if (mDataPaths == null) {
                        match = authMatch;
                    } else if (hasDataPath(p2.getPath())) {
                        match = MATCH_CATEGORY_PATH;
                    } else {
                        return NO_MATCH_DATA;
                    }
                }
            }
            if (match == NO_MATCH_DATA) {
                return NO_MATCH_DATA;
            }
        } else {
            // Special case: match either an Intent with no data URI,
            // or with a scheme: URI.
            if (p1 != null && !"".equals(p1)
                    && !"content".equals(p1)
                    && !"file".equals(p1)) {
                return NO_MATCH_DATA;
            }
        }
        if (types != null) {
            if (findMimeType(p0)) {
                match = MATCH_CATEGORY_TYPE;
            } else {
                return NO_MATCH_TYPE;
            }
        } else {
            // If no MIME types are specified, then we will only match against
            // an Intent that does not have a MIME type.
            if (p0 != null) {
                return NO_MATCH_TYPE;
            }
        }
        return match + MATCH_ADJUSTMENT_NORMAL;
    }
    public final int matchDataAuthority(android.net.Uri p0) {
        if (p0 == null || mDataAuthorities == null) {
            return NO_MATCH_DATA;
        }
        for (int i = 0; i < mDataAuthorities.size(); i++) {
            final int match = mDataAuthorities.get(i).match(p0);
            if (match >= 0) {
                return match;
            }
        }
        return NO_MATCH_DATA;
    }
    public final java.util.Iterator<android.os.PatternMatcher> pathsIterator() {
        return mDataPaths != null ? mDataPaths.iterator() : null;
    }
    /** Adds what the XML form ({@link #writeToXml}) at {@code parser}'s tag holds, as AOSP. */
    public void readFromXml(org.xmlpull.v1.XmlPullParser parser) throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        int outerDepth = parser.getDepth();
        int type;
        while ((type = parser.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT
                && (type != org.xmlpull.v1.XmlPullParser.END_TAG
                        || parser.getDepth() > outerDepth)) {
            if (type == org.xmlpull.v1.XmlPullParser.END_TAG
                    || type == org.xmlpull.v1.XmlPullParser.TEXT) {
                continue;
            }
            String tagName = parser.getName();
            String name = parser.getAttributeValue(null, XML_NAME);
            if (tagName.equals(XML_ACTION)) {
                if (name != null) {
                    addAction(name);
                }
            } else if (tagName.equals(XML_CATEGORY)) {
                if (name != null) {
                    addCategory(name);
                }
            } else if (tagName.equals(XML_STATIC_TYPE) || tagName.equals(XML_TYPE)) {
                // Droiduin has no dynamic types: both kinds are the filter's types.
                if (name != null) {
                    try {
                        addDataType(name);
                    } catch (MalformedMimeTypeException e) {
                    }
                }
            } else if (tagName.equals(XML_SCHEME)) {
                if (name != null) {
                    addDataScheme(name);
                }
            } else if (tagName.equals(XML_SSP)) {
                android.os.PatternMatcher m = readPattern(parser);
                if (m != null) {
                    addDataSchemeSpecificPart(m.getPath(), m.getType());
                }
            } else if (tagName.equals(XML_AUTHORITY)) {
                String host = parser.getAttributeValue(null, XML_HOST);
                String port = parser.getAttributeValue(null, XML_PORT);
                if (host != null) {
                    addDataAuthority(host, port);
                }
            } else if (tagName.equals(XML_PATH)) {
                android.os.PatternMatcher m = readPattern(parser);
                if (m != null) {
                    addDataPath(m.getPath(), m.getType());
                }
            } else {
                android.util.Log.w("IntentFilter", "Unknown tag parsing IntentFilter: " + tagName);
            }
            com.android.internal.util.XmlUtils.skipCurrentTag(parser);
        }
    }

    private static final String XML_NAME = "name";
    private static final String XML_ACTION = "action";
    private static final String XML_CATEGORY = "cat";
    private static final String XML_STATIC_TYPE = "staticType";
    private static final String XML_TYPE = "type";
    private static final String XML_SCHEME = "scheme";
    private static final String XML_SSP = "ssp";
    private static final String XML_AUTHORITY = "auth";
    private static final String XML_HOST = "host";
    private static final String XML_PORT = "port";
    private static final String XML_PATH = "path";
    /** The pattern attribute of each {@code PatternMatcher} type, indexed by type. */
    private static final String[] XML_PATTERNS = {"literal", "prefix", "sglob", "aglob", "suffix"};

    /** An {@code ssp} or {@code path} tag's pattern, or null without one. */
    private static android.os.PatternMatcher readPattern(org.xmlpull.v1.XmlPullParser parser) {
        for (int type = 0; type < XML_PATTERNS.length; type++) {
            String value = parser.getAttributeValue(null, XML_PATTERNS[type]);
            if (value != null) {
                return new android.os.PatternMatcher(value, type);
            }
        }
        return null;
    }

    private static void writePattern(org.xmlpull.v1.XmlSerializer serializer, String tag,
            android.os.PatternMatcher m) throws java.io.IOException {
        serializer.startTag(null, tag);
        int type = m.getType();
        if (type >= 0 && type < XML_PATTERNS.length) {
            serializer.attribute(null, XML_PATTERNS[type], m.getPath());
        }
        serializer.endTag(null, tag);
    }

    private static void writeNamed(org.xmlpull.v1.XmlSerializer serializer, String tag,
            String name) throws java.io.IOException {
        serializer.startTag(null, tag);
        serializer.attribute(null, XML_NAME, name);
        serializer.endTag(null, tag);
    }
    public final java.util.Iterator<android.os.PatternMatcher> schemeSpecificPartsIterator() {
        return mDataSchemeSpecificParts != null ? mDataSchemeSpecificParts.iterator() : null;
    }
    public final java.util.Iterator<java.lang.String> schemesIterator() {
        return mDataSchemes != null ? mDataSchemes.iterator() : null;
    }
    public final void setPriority(int p0) {
        mPriority = p0;
    }
    public final java.util.Iterator<java.lang.String> typesIterator() {
        return mDataTypes != null ? mDataTypes.iterator() : null;
    }
    /**
     * AOSP's layout. The filter keeps one list of MIME types (AOSP's static and dynamic types
     * alike: added types are both) and none of the hidden extras (MIME groups, auto-verify,
     * instant app visibility, order, extras), written as AOSP writes them unset.
     */
    public final void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeStringArray(mActions.toArray(new String[mActions.size()]));
        writeOptionalList(p0, mCategories);
        writeOptionalList(p0, mDataSchemes);
        writeOptionalList(p0, mDataTypes); // static types
        writeOptionalList(p0, mDataTypes);
        p0.writeInt(0); // MIME groups
        writeMatchers(p0, mDataSchemeSpecificParts, p1);
        if (mDataAuthorities != null) {
            p0.writeInt(mDataAuthorities.size());
            for (AuthorityEntry e : mDataAuthorities) {
                e.writeToParcel(p0);
            }
        } else {
            p0.writeInt(0);
        }
        writeMatchers(p0, mDataPaths, p1);
        p0.writeInt(mPriority);
        p0.writeInt(mHasPartialTypes ? 1 : 0); // static partial types
        p0.writeInt(0); // dynamic partial types
        p0.writeInt(0); // auto-verify
        p0.writeInt(0); // instant app visibility
        p0.writeInt(0); // order
        p0.writeInt(0); // extras
        p0.writeInt(0); // relative filter groups
    }

    /** AOSP {@code IntentFilter(Parcel)}. */
    private IntentFilter(android.os.Parcel source) {
        mActions = new java.util.ArrayList<>();
        for (String action : source.createStringArray()) {
            if (!mActions.contains(action)) {
                mActions.add(action);
            }
        }
        mCategories = readOptionalList(source);
        mDataSchemes = readOptionalList(source);
        java.util.ArrayList<String> staticTypes = readOptionalList(source);
        mDataTypes = readOptionalList(source);
        if (mDataTypes == null) {
            mDataTypes = staticTypes;
        }
        readOptionalList(source); // MIME groups
        mDataSchemeSpecificParts = readMatchers(source);
        int n = source.readInt();
        if (n > 0) {
            mDataAuthorities = new java.util.ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                mDataAuthorities.add(new AuthorityEntry(source));
            }
        }
        mDataPaths = readMatchers(source);
        mPriority = source.readInt();
        mHasPartialTypes = source.readInt() > 0;
        mHasPartialTypes |= source.readInt() > 0;
        source.readInt(); // auto-verify
        source.readInt(); // instant app visibility
        source.readInt(); // order
        if (source.readInt() != 0) {
            android.os.PersistableBundle.CREATOR.createFromParcel(source); // extras
        }
        n = source.readInt();
        if (n > 0) {
            throw new IllegalArgumentException("IntentFilter: relative filter groups");
        }
    }

    private static void writeOptionalList(android.os.Parcel dest, java.util.List<String> list) {
        if (list != null) {
            dest.writeInt(1);
            dest.writeStringList(list);
        } else {
            dest.writeInt(0);
        }
    }

    private static java.util.ArrayList<String> readOptionalList(android.os.Parcel source) {
        if (source.readInt() == 0) {
            return null;
        }
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        source.readStringList(list);
        return list;
    }

    private static void writeMatchers(android.os.Parcel dest,
            java.util.List<android.os.PatternMatcher> list, int flags) {
        if (list == null) {
            dest.writeInt(0);
            return;
        }
        dest.writeInt(list.size());
        for (android.os.PatternMatcher m : list) {
            m.writeToParcel(dest, flags);
        }
    }

    private static java.util.ArrayList<android.os.PatternMatcher> readMatchers(
            android.os.Parcel source) {
        int n = source.readInt();
        if (n <= 0) {
            return null;
        }
        java.util.ArrayList<android.os.PatternMatcher> list = new java.util.ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            list.add(new android.os.PatternMatcher(source));
        }
        return list;
    }
    /** Writes the filter's contents as tags inside the serializer's current tag, as AOSP. */
    public void writeToXml(org.xmlpull.v1.XmlSerializer serializer) throws java.io.IOException {
        for (int i = 0; i < countActions(); i++) {
            writeNamed(serializer, XML_ACTION, mActions.get(i));
        }
        for (int i = 0; i < countCategories(); i++) {
            writeNamed(serializer, XML_CATEGORY, mCategories.get(i));
        }
        for (int i = 0; i < countDataTypes(); i++) {
            writeNamed(serializer, XML_STATIC_TYPE, getDataType(i));
        }
        for (int i = 0; i < countDataSchemes(); i++) {
            writeNamed(serializer, XML_SCHEME, mDataSchemes.get(i));
        }
        for (int i = 0; i < countDataSchemeSpecificParts(); i++) {
            writePattern(serializer, XML_SSP, mDataSchemeSpecificParts.get(i));
        }
        for (int i = 0; i < countDataAuthorities(); i++) {
            AuthorityEntry ae = mDataAuthorities.get(i);
            serializer.startTag(null, XML_AUTHORITY);
            serializer.attribute(null, XML_HOST, ae.getHost());
            if (ae.getPort() >= 0) {
                serializer.attribute(null, XML_PORT, Integer.toString(ae.getPort()));
            }
            serializer.endTag(null, XML_AUTHORITY);
        }
        for (int i = 0; i < countDataPaths(); i++) {
            writePattern(serializer, XML_PATH, mDataPaths.get(i));
        }
    }
    public static final class AuthorityEntry {
        private final String mOrigHost;
        private final String mHost;
        private final boolean mWild;
        private final int mPort;
        public AuthorityEntry(String p0, String p1) {
            mOrigHost = p0;
            mWild = p0.length() > 0 && p0.charAt(0) == '*';
            mHost = mWild ? p0.substring(1).intern() : p0;
            mPort = p1 != null ? Integer.parseInt(p1) : -1;
        }

        AuthorityEntry(android.os.Parcel src) {
            mOrigHost = src.readString();
            mHost = src.readString();
            mWild = src.readInt() != 0;
            mPort = src.readInt();
        }

        void writeToParcel(android.os.Parcel dest) {
            dest.writeString(mOrigHost);
            dest.writeString(mHost);
            dest.writeInt(mWild ? 1 : 0);
            dest.writeInt(mPort);
        }
        public String getHost() {
            return mOrigHost;
        }
        public int getPort() {
            return mPort;
        }
        public int match(android.net.Uri p0) {
            String host = p0.getHost();
            if (host == null) {
                return NO_MATCH_DATA;
            }
            if (mWild) {
                if (host.length() < mHost.length()) {
                    return NO_MATCH_DATA;
                }
                host = host.substring(host.length() - mHost.length());
            }
            if (host.compareToIgnoreCase(mHost) != 0) {
                return NO_MATCH_DATA;
            }
            if (mPort >= 0) {
                return mPort == p0.getPort() ? MATCH_CATEGORY_PORT : NO_MATCH_DATA;
            }
            return MATCH_CATEGORY_HOST;
        }
        @Override
        public boolean equals(Object obj) {
            return obj instanceof AuthorityEntry other && mWild == other.mWild
                    && mHost.equals(other.mHost) && mPort == other.mPort;
        }
        @Override
        public int hashCode() {
            return java.util.Objects.hash(mWild, mHost, mPort);
        }
    }
    public static class MalformedMimeTypeException extends android.util.AndroidException {
        public MalformedMimeTypeException() {
            super();
        }
        public MalformedMimeTypeException(String p0) {
            super(p0);
        }
    }

    private static <T> java.util.ArrayList<T> copy(java.util.ArrayList<T> list) {
        return list != null ? new java.util.ArrayList<>(list) : null;
    }

    private boolean findMimeType(String type) {
        final java.util.ArrayList<String> t = mDataTypes;
        if (type == null) {
            return false;
        }
        if (t.contains(type)) {
            return true;
        }
        // Deal with an Intent wanting to match every type in the IntentFilter.
        final int typeLength = type.length();
        if (typeLength == 3 && type.equals("*/*")) {
            return !t.isEmpty();
        }
        // Deal with this IntentFilter wanting to match every Intent type.
        if (mHasPartialTypes && t.contains("*")) {
            return true;
        }
        final int slashpos = type.indexOf('/');
        if (slashpos > 0) {
            if (mHasPartialTypes && t.contains(type.substring(0, slashpos))) {
                return true;
            }
            if (typeLength == slashpos + 2 && type.charAt(slashpos + 1) == '*') {
                // Need to look through all types for one that matches our base...
                for (int i = 0; i < t.size(); i++) {
                    if (type.regionMatches(0, t.get(i), 0, slashpos + 1)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
