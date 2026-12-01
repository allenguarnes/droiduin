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
// Derived from AOSP frameworks/base/core/java/android/content/res/XmlBlock.java @ android-15.0.0_r36

package android.content.res;

import android.util.TypedValue;

import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;

/**
 * Compiled (binary) XML from an APK, or from bytes an app hands over. Droiduin keeps the document and the pull
 * parser in Rust ({@code natives/resources/xml.rs}); a {@link Parser} holds
 * its native parse state. Pool strings are decoded once per document into an array its parsers
 * share, as AOSP's {@code StringBlock} cache: the block's, or {@link AssetManager}'s for the XML
 * files it opens. Writes to that array race benignly (each slot only ever gets equal strings).
 */
final class XmlBlock {
    /** The compiled XML of {@link #XmlBlock(byte[])}; null for the parser namespace use. */
    private final byte[] mData;
    /** Decoded pool strings, shared by this block's parsers. */
    private final String[] mStrings;
    private boolean mOpen = true;

    private XmlBlock() {
        mData = null;
        mStrings = null;
    }

    /**
     * A block over compiled XML bytes (AOSP's hidden constructor, which apps such as
     * Instagram call by reflection to inflate layouts they ship themselves).
     */
    XmlBlock(byte[] data) {
        mData = data.clone();
        long state = nativeCreateParseState(mData); // rejects what isn't AXML
        mStrings = new String[nativeGetStringCount(state)];
        nativeDestroyParseState(state);
    }

    /** A new parser over this block's document. */
    public XmlResourceParser newParser() {
        synchronized (this) {
            if (!mOpen) {
                throw new IllegalStateException("XmlBlock is closed");
            }
            return new Parser(nativeCreateParseState(mData), mStrings);
        }
    }

    /** Closes the block; parsers already made stay usable (they hold their own copy). */
    public void close() {
        synchronized (this) {
            mOpen = false;
        }
    }

    private static final String[] TYPES = {
        "START_DOCUMENT", "END_DOCUMENT", "START_TAG", "END_TAG", "TEXT",
    };

    /** Reference Error.h BAD_VALUE = -EINVAL. */
    private static final int ERROR_BAD_DOCUMENT = -22;

    /** Frees parse states of parsers dropped without {@link Parser#close}. */
    private static java.lang.ref.Cleaner sCleaner;

    private static synchronized java.lang.ref.Cleaner cleaner() {
        if (sCleaner == null) {
            sCleaner = java.lang.ref.Cleaner.create();
        }
        return sCleaner;
    }

    static final class Parser implements XmlResourceParser {
        /** Native parse state; 0 once closed. */
        long mParseState;
        /** Frees the parse state: run by {@link #close}, else by the cleaner once unreachable. */
        private final java.lang.ref.Cleaner.Cleanable mCleanable;
        /** The document's decoded pool strings, shared with its other parsers. */
        private final String[] mStrings;
        private boolean mStarted = false;
        private boolean mDecNextDepth = false;
        private int mDepth = 0;
        private int mEventType = START_DOCUMENT;

        /** A parser over native parse state {@code parseState}, decoding into {@code strings}
         * (sized {@link #stringCount}). */
        Parser(long parseState, String[] strings) {
            mParseState = parseState;
            mStrings = strings;
            mCleanable = cleaner().register(this, () -> nativeDestroyParseState(parseState));
        }

        /** The number of strings in the pool of the document of {@code parseState}. */
        static int stringCount(long parseState) {
            return nativeGetStringCount(parseState);
        }

        public int getSourceResId() {
            return nativeGetSourceResId(mParseState);
        }

        public void setFeature(String name, boolean state) throws XmlPullParserException {
            if (FEATURE_PROCESS_NAMESPACES.equals(name) && state) {
                return;
            }
            if (FEATURE_REPORT_NAMESPACE_ATTRIBUTES.equals(name) && state) {
                return;
            }
            throw new XmlPullParserException("Unsupported feature: " + name);
        }
        public boolean getFeature(String name) {
            if (FEATURE_PROCESS_NAMESPACES.equals(name)) {
                return true;
            }
            if (FEATURE_REPORT_NAMESPACE_ATTRIBUTES.equals(name)) {
                return true;
            }
            return false;
        }
        public void setProperty(String name, Object value) throws XmlPullParserException {
            throw new XmlPullParserException("setProperty() not supported");
        }
        public Object getProperty(String name) {
            return null;
        }
        public void setInput(Reader in) throws XmlPullParserException {
            throw new XmlPullParserException("setInput() not supported");
        }
        public void setInput(InputStream inputStream, String inputEncoding) throws XmlPullParserException {
            throw new XmlPullParserException("setInput() not supported");
        }
        public void defineEntityReplacementText(String entityName, String replacementText) throws XmlPullParserException {
            throw new XmlPullParserException("defineEntityReplacementText() not supported");
        }
        public String getNamespacePrefix(int pos) throws XmlPullParserException {
            throw new XmlPullParserException("getNamespacePrefix() not supported");
        }
        public String getInputEncoding() {
            return null;
        }
        public String getNamespace(String prefix) {
            throw new RuntimeException("getNamespace() not supported");
        }
        public int getNamespaceCount(int depth) throws XmlPullParserException {
            throw new XmlPullParserException("getNamespaceCount() not supported");
        }
        public String getPositionDescription() {
            return "Binary XML file line #" + getLineNumber();
        }
        public String getNamespaceUri(int pos) throws XmlPullParserException {
            throw new XmlPullParserException("getNamespaceUri() not supported");
        }
        public int getColumnNumber() {
            return -1;
        }
        public int getDepth() {
            return mDepth;
        }
        public String getText() {
            int id = nativeGetText(mParseState);
            return id >= 0 ? getPooledString(id) : null;
        }
        public int getLineNumber() {
            return nativeGetLineNumber(mParseState);
        }
        public int getEventType() throws XmlPullParserException {
            return mEventType;
        }
        public boolean isWhitespace() throws XmlPullParserException {
            // whitespace was stripped by aapt.
            return false;
        }
        public String getPrefix() {
            throw new RuntimeException("getPrefix not supported");
        }
        public char[] getTextCharacters(int[] holderForStartAndLength) {
            String txt = getText();
            char[] chars = null;
            if (txt != null) {
                holderForStartAndLength[0] = 0;
                holderForStartAndLength[1] = txt.length();
                chars = new char[txt.length()];
                txt.getChars(0, txt.length(), chars, 0);
            }
            return chars;
        }
        public String getNamespace() {
            int id = nativeGetNamespace(mParseState);
            return id >= 0 ? getPooledString(id) : "";
        }
        public String getName() {
            int id = nativeGetName(mParseState);
            return id >= 0 ? getPooledString(id) : null;
        }
        public String getAttributeNamespace(int index) {
            final int id = nativeGetAttributeNamespace(mParseState, index);
            if (id >= 0) return getPooledString(id);
            else if (id == -1) return "";
            throw new IndexOutOfBoundsException(String.valueOf(index));
        }
        public String getAttributeName(int index) {
            final int id = nativeGetAttributeName(mParseState, index);
            if (id >= 0) return getPooledString(id);
            throw new IndexOutOfBoundsException(String.valueOf(index));
        }
        public String getAttributePrefix(int index) {
            throw new RuntimeException("getAttributePrefix not supported");
        }
        public boolean isEmptyElementTag() throws XmlPullParserException {
            // XXX Need to detect this.
            return false;
        }
        public int getAttributeCount() {
            if (mEventType == START_TAG) {
                return nativeGetAttributeCount(mParseState);
            } else {
                return -1;
            }
        }
        public String getAttributeValue(int index) {
            final int id = nativeGetAttributeStringValue(mParseState, index);
            if (id >= 0) return getPooledString(id);

            // May be some other type...  check and try to convert if so.
            final int t = nativeGetAttributeDataType(mParseState, index);
            if (t == TypedValue.TYPE_NULL) {
                throw new IndexOutOfBoundsException(String.valueOf(index));
            }

            final int v = nativeGetAttributeData(mParseState, index);
            return TypedValue.coerceToString(t, v);
        }
        public String getAttributeType(int index) {
            return "CDATA";
        }
        public boolean isAttributeDefault(int index) {
            return false;
        }
        public int nextToken() throws XmlPullParserException,IOException {
            return next();
        }
        public String getAttributeValue(String namespace, String name) {
            int idx = nativeGetAttributeIndex(mParseState, namespace, name);
            if (idx >= 0) {
                return getAttributeValue(idx);
            }
            return null;
        }
        public int next() throws XmlPullParserException,IOException {
            if (!mStarted) {
                mStarted = true;
                return START_DOCUMENT;
            }
            if (mParseState == 0) {
                return END_DOCUMENT;
            }
            int ev = nativeNext(mParseState);
            if (ev == ERROR_BAD_DOCUMENT) {
                throw new XmlPullParserException("Corrupt XML binary file");
            }
            if (mDecNextDepth) {
                mDepth--;
                mDecNextDepth = false;
            }
            switch (ev) {
            case START_TAG:
                mDepth++;
                break;
            case END_TAG:
                mDecNextDepth = true;
                break;
            }
            mEventType = ev;
            if (ev == END_DOCUMENT) {
                // Automatically close the parse when we reach the end of
                // a document, since the standard XmlPullParser interface
                // doesn't have such an API so most clients will leave us
                // dangling.
                close();
            }
            return ev;
        }
        public void require(int type, String namespace, String name) throws XmlPullParserException,IOException {
            if (type != getEventType()
                || (namespace != null && !namespace.equals( getNamespace () ) )
                || (name != null && !name.equals( getName() ) ) )
                throw new XmlPullParserException( "expected "+ TYPES[ type ]+getPositionDescription());
        }
        public String nextText() throws XmlPullParserException,IOException {
            if(getEventType() != START_TAG) {
               throw new XmlPullParserException(
                 getPositionDescription()
                 + ": parser must be on START_TAG to read next text", this, null);
            }
            int eventType = next();
            if(eventType == TEXT) {
               String result = getText();
               eventType = next();
               if(eventType != END_TAG) {
                 throw new XmlPullParserException(
                    getPositionDescription()
                    + ": event TEXT it must be immediately followed by END_TAG", this, null);
                }
                return result;
            } else if(eventType == END_TAG) {
               return "";
            } else {
               throw new XmlPullParserException(
                 getPositionDescription()
                 + ": parser must be on START_TAG or TEXT to read text", this, null);
            }
        }
        public int nextTag() throws XmlPullParserException,IOException {
            int eventType = next();
            if(eventType == TEXT && isWhitespace()) {   // skip whitespace
               eventType = next();
            }
            if (eventType != START_TAG && eventType != END_TAG) {
               throw new XmlPullParserException(
                   getPositionDescription()
                   + ": expected start or end tag", this, null);
            }
            return eventType;
        }

        public int getAttributeNameResource(int index) {
            return nativeGetAttributeResource(mParseState, index);
        }

        public int getAttributeListValue(String namespace, String attribute,
                String[] options, int defaultValue) {
            int idx = nativeGetAttributeIndex(mParseState, namespace, attribute);
            if (idx >= 0) {
                return getAttributeListValue(idx, options, defaultValue);
            }
            return defaultValue;
        }
        public boolean getAttributeBooleanValue(String namespace, String attribute,
                boolean defaultValue) {
            int idx = nativeGetAttributeIndex(mParseState, namespace, attribute);
            if (idx >= 0) {
                return getAttributeBooleanValue(idx, defaultValue);
            }
            return defaultValue;
        }
        public int getAttributeResourceValue(String namespace, String attribute,
                int defaultValue) {
            int idx = nativeGetAttributeIndex(mParseState, namespace, attribute);
            if (idx >= 0) {
                return getAttributeResourceValue(idx, defaultValue);
            }
            return defaultValue;
        }
        public int getAttributeIntValue(String namespace, String attribute,
                int defaultValue) {
            int idx = nativeGetAttributeIndex(mParseState, namespace, attribute);
            if (idx >= 0) {
                return getAttributeIntValue(idx, defaultValue);
            }
            return defaultValue;
        }
        public int getAttributeUnsignedIntValue(String namespace, String attribute,
                                                int defaultValue)
        {
            int idx = nativeGetAttributeIndex(mParseState, namespace, attribute);
            if (idx >= 0) {
                return getAttributeUnsignedIntValue(idx, defaultValue);
            }
            return defaultValue;
        }
        public float getAttributeFloatValue(String namespace, String attribute,
                float defaultValue) {
            int idx = nativeGetAttributeIndex(mParseState, namespace, attribute);
            if (idx >= 0) {
                return getAttributeFloatValue(idx, defaultValue);
            }
            return defaultValue;
        }

        public int getAttributeListValue(int idx,
                String[] options, int defaultValue) {
            final int t = nativeGetAttributeDataType(mParseState, idx);
            final int v = nativeGetAttributeData(mParseState, idx);
            if (t == TypedValue.TYPE_STRING) {
                // XmlUtils.convertValueToList
                String value = getPooledString(v);
                if (value != null && options != null) {
                    for (int i = 0; i < options.length; i++) {
                        if (value.equals(options[i])) {
                            return i;
                        }
                    }
                }
                return defaultValue;
            }
            return v;
        }
        public boolean getAttributeBooleanValue(int idx,
                boolean defaultValue) {
            final int t = nativeGetAttributeDataType(mParseState, idx);
            // Note: don't attempt to convert any other types, because
            // we want to count on aapt doing the conversion for us.
            if (t >= TypedValue.TYPE_FIRST_INT && t <= TypedValue.TYPE_LAST_INT) {
                return nativeGetAttributeData(mParseState, idx) != 0;
            }
            return defaultValue;
        }
        public int getAttributeResourceValue(int idx, int defaultValue) {
            final int t = nativeGetAttributeDataType(mParseState, idx);
            // Note: don't attempt to convert any other types, because
            // we want to count on aapt doing the conversion for us.
            if (t == TypedValue.TYPE_REFERENCE) {
                return nativeGetAttributeData(mParseState, idx);
            }
            return defaultValue;
        }
        public int getAttributeIntValue(int idx, int defaultValue) {
            final int t = nativeGetAttributeDataType(mParseState, idx);
            // Note: don't attempt to convert any other types, because
            // we want to count on aapt doing the conversion for us.
            if (t >= TypedValue.TYPE_FIRST_INT && t <= TypedValue.TYPE_LAST_INT) {
                return nativeGetAttributeData(mParseState, idx);
            }
            return defaultValue;
        }
        public int getAttributeUnsignedIntValue(int idx, int defaultValue) {
            int t = nativeGetAttributeDataType(mParseState, idx);
            // Note: don't attempt to convert any other types, because
            // we want to count on aapt doing the conversion for us.
            if (t >= TypedValue.TYPE_FIRST_INT && t <= TypedValue.TYPE_LAST_INT) {
                return nativeGetAttributeData(mParseState, idx);
            }
            return defaultValue;
        }
        public float getAttributeFloatValue(int idx, float defaultValue) {
            final int t = nativeGetAttributeDataType(mParseState, idx);
            // Note: don't attempt to convert any other types, because
            // we want to count on aapt doing the conversion for us.
            if (t == TypedValue.TYPE_FLOAT) {
                return Float.intBitsToFloat(nativeGetAttributeData(mParseState, idx));
            }
            throw new RuntimeException("not a float!");
        }
        public String getIdAttribute() {
            final int id = nativeGetIdAttribute(mParseState);
            return id >= 0 ? getPooledString(id) : null;
        }
        public String getClassAttribute() {
            final int id = nativeGetClassAttribute(mParseState);
            return id >= 0 ? getPooledString(id) : null;
        }

        public int getIdAttributeResourceValue(int defaultValue) {
            //todo: create and use native method
            return getAttributeResourceValue(null, "id", defaultValue);
        }

        public int getStyleAttribute() {
            return nativeGetStyleAttribute(mParseState);
        }

        public void close() {
            synchronized (this) {
                if (mParseState != 0) {
                    mParseState = 0;
                    mCleanable.clean();
                }
            }
        }

        /** String {@code id} of the document's pool, decoded once. */
        String getPooledString(int id) {
            if (id < 0) {
                return null;
            }
            String[] cache = mStrings;
            if (id >= cache.length) {
                return nativeGetString(mParseState, id);
            }
            String s = cache[id];
            if (s == null) {
                s = cache[id] = nativeGetString(mParseState, id);
            }
            return s;
        }
    }

    private static native long nativeCreateParseState(byte[] data);
    static native void nativeDestroyParseState(long state);
    static native int nativeNext(long state);
    private static native int nativeGetStringCount(long state);
    private static native int nativeGetNamespace(long state);
    static native int nativeGetName(long state);
    private static native int nativeGetText(long state);
    private static native int nativeGetLineNumber(long state);
    private static native int nativeGetAttributeCount(long state);
    private static native int nativeGetAttributeNamespace(long state, int idx);
    private static native int nativeGetAttributeName(long state, int idx);
    private static native int nativeGetAttributeResource(long state, int idx);
    private static native int nativeGetAttributeDataType(long state, int idx);
    private static native int nativeGetAttributeData(long state, int idx);
    private static native int nativeGetAttributeStringValue(long state, int idx);
    private static native int nativeGetAttributeIndex(long state, String namespace, String name);
    private static native int nativeGetIdAttribute(long state);
    private static native int nativeGetClassAttribute(long state);
    private static native int nativeGetStyleAttribute(long state);
    private static native int nativeGetSourceResId(long state);
    private static native String nativeGetString(long state, int idx);
}
