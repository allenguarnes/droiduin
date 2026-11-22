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
    // Droiduin: actions, categories, schemes, MIME types and priority, with AOSP's matching
    // rules. Authorities, paths, scheme-specific parts, relative filter groups, Parcel and XML
    // are not implemented (their members throw droiduin.NotImplemented), so a filter never has
    // them and matchData only checks schemes and types.
    private int mPriority;
    private final java.util.ArrayList<String> mActions;
    private java.util.ArrayList<String> mCategories;
    private java.util.ArrayList<String> mDataSchemes;
    private java.util.ArrayList<String> mDataTypes;
    private boolean mHasPartialTypes;

    public static final android.os.Parcelable.Creator<android.content.IntentFilter> CREATOR = null;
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
        throw new droiduin.NotImplemented("android.content.IntentFilter#addDataAuthority(java.lang.String,java.lang.String)");
    }
    public final void addDataPath(String p0, int p1) {
        throw new droiduin.NotImplemented("android.content.IntentFilter#addDataPath(java.lang.String,int)");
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
        throw new droiduin.NotImplemented("android.content.IntentFilter#addDataSchemeSpecificPart(java.lang.String,int)");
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
        throw new droiduin.NotImplemented("android.content.IntentFilter#authoritiesIterator()");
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
        return 0;
    }
    public final int countDataPaths() {
        return 0;
    }
    public final int countDataSchemeSpecificParts() {
        return 0;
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
        throw new droiduin.NotImplemented("android.content.IntentFilter#getDataAuthority(int)");
    }
    public final android.os.PatternMatcher getDataPath(int p0) {
        throw new droiduin.NotImplemented("android.content.IntentFilter#getDataPath(int)");
    }
    public final String getDataScheme(int p0) {
        return mDataSchemes.get(p0);
    }
    public final android.os.PatternMatcher getDataSchemeSpecificPart(int p0) {
        throw new droiduin.NotImplemented("android.content.IntentFilter#getDataSchemeSpecificPart(int)");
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
        throw new droiduin.NotImplemented("android.content.IntentFilter#hasDataAuthority(android.net.Uri)");
    }
    public final boolean hasDataPath(String p0) {
        throw new droiduin.NotImplemented("android.content.IntentFilter#hasDataPath(java.lang.String)");
    }
    public final boolean hasDataScheme(String p0) {
        return mDataSchemes != null && mDataSchemes.contains(p0);
    }
    public final boolean hasDataSchemeSpecificPart(String p0) {
        throw new droiduin.NotImplemented("android.content.IntentFilter#hasDataSchemeSpecificPart(java.lang.String)");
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
        throw new droiduin.NotImplemented("android.content.IntentFilter#matchDataAuthority(android.net.Uri)");
    }
    public final java.util.Iterator<android.os.PatternMatcher> pathsIterator() {
        throw new droiduin.NotImplemented("android.content.IntentFilter#pathsIterator()");
    }
    public void readFromXml(org.xmlpull.v1.XmlPullParser p0) throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        throw new droiduin.NotImplemented("android.content.IntentFilter#readFromXml(org.xmlpull.v1.XmlPullParser)");
    }
    public final java.util.Iterator<android.os.PatternMatcher> schemeSpecificPartsIterator() {
        throw new droiduin.NotImplemented("android.content.IntentFilter#schemeSpecificPartsIterator()");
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
    public final void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.IntentFilter#writeToParcel(android.os.Parcel,int)");
    }
    public void writeToXml(org.xmlpull.v1.XmlSerializer p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.IntentFilter#writeToXml(org.xmlpull.v1.XmlSerializer)");
    }
    public static final class AuthorityEntry {
        public AuthorityEntry(String p0, String p1) {
            throw new droiduin.NotImplemented("android.content.IntentFilter.AuthorityEntry#<init>(java.lang.String,java.lang.String)");
        }
        public String getHost() {
            throw new droiduin.NotImplemented("android.content.IntentFilter.AuthorityEntry#getHost()");
        }
        public int getPort() {
            throw new droiduin.NotImplemented("android.content.IntentFilter.AuthorityEntry#getPort()");
        }
        public int match(android.net.Uri p0) {
            throw new droiduin.NotImplemented("android.content.IntentFilter.AuthorityEntry#match(android.net.Uri)");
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

    private static java.util.ArrayList<String> copy(java.util.ArrayList<String> list) {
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
