package android.content.res;

import android.util.TypedValue;

import java.io.IOException;

/**
 * Droiduin's AssetManager: the loaded APKs (framework-res first) and their
 * resource tables, held in Rust ({@code crates/droiduin/src/natives/resources}).
 * Cookies are APK index + 1, as in AOSP (0 searches every APK, app first). Files open as
 * whole-content streams; uncompressed entries also as descriptors over the APK file. Theme and
 * attribute resolution run natively and fill {@link TypedArray}'s data layout directly.
 */
public final class AssetManager implements java.lang.AutoCloseable {
    public static final int ACCESS_BUFFER = 3;
    public static final int ACCESS_RANDOM = 1;
    public static final int ACCESS_STREAMING = 2;
    public static final int ACCESS_UNKNOWN = 0;

    /** Hidden in Android: {@code Configuration.KEYBOARDHIDDEN_SOFT}. */
    private static final int KEYBOARDHIDDEN_SOFT = 3;

    /** The platform version resources are matched against (Android 15). */
    private static final int SDK_VERSION = 35;

    /** Values from native lookups: type, data, cookie, resid, native config flags, density. */
    private static final int VALUE_ENTRIES = 6;

    private final Object mLock = new Object();
    private long mObject;
    /**
     * Native config flags that any value looked up so far varies by: tells a configuration
     * change whether resources already in use would resolve differently.
     */
    private int mSeenNativeConfigs;
    /** The ResourcesLoaders whose tables take precedence over the APKs ({@link #setLoaders}). */
    private java.util.List<android.content.res.loader.ResourcesLoader> mLoaders =
            java.util.List.of();
    /**
     * Decoded (and styled) global-pool strings, per cookie, filled on demand. Sparse, as
     * AOSP's {@code StringBlock.mSparseStrings} for an APK's global pool: an app uses a few
     * hundred to a few thousand of a pool's strings (one locale's, of up to hundreds of
     * thousands), and an array up to the highest index used cost 0.5 MB per AssetManager and
     * APK in such apps.
     */
    private final android.util.SparseArray<CharSequence>[] mStrings;
    /** The loaded APKs: cookie {@code i + 1} is {@code mApkPaths[i]}. */
    private final String[] mApkPaths;

    AssetManager() {
        throw new UnsupportedOperationException("use AssetManager.openApks");
    }

    private AssetManager(long object, String[] apkPaths) {
        mObject = object;
        mApkPaths = apkPaths.clone();
        @SuppressWarnings("unchecked")
        android.util.SparseArray<CharSequence>[] strings =
                new android.util.SparseArray[apkPaths.length + 1];
        mStrings = strings;
    }

    /**
     * Loads the given APKs, framework-res first; cookie {@code i + 1} is
     * {@code apkPaths[i]}.
     *
     * @hide Droiduin loader entry point.
     */
    public static AssetManager openApks(String... apkPaths) throws IOException {
        return new AssetManager(nativeCreate(apkPaths), apkPaths);
    }

    /**
     * The loaded APKs, framework-res first: cookie {@code i + 1} is element {@code i} (AOSP's
     * hidden {@code getApkPaths}).
     */
    @droiduin.Internal
    public String[] getApkPaths() {
        return mApkPaths.clone();
    }

    private long handle() {
        long h = mObject;
        if (h == 0) {
            throw new IllegalStateException("AssetManager has been closed");
        }
        return h;
    }

    public void close() {
        synchronized (mLock) {
            if (mObject != 0) {
                nativeDestroy(mObject);
                mObject = 0;
            }
        }
    }

    /**
     * Selects the device configuration resources are matched against, with {@code locale}
     * (a BCP-47 tag in Android's legacy language codes, as AOSP ResourcesImpl passes) as the
     * locale.
     *
     * @hide
     */
    void setConfiguration(Configuration config, android.util.DisplayMetrics metrics,
            String locale) {
        // As AOSP ResourcesImpl.updateConfiguration: a soft keyboard counts while the hardware
        // one is hidden.
        final int keyboardHidden;
        if (config.keyboardHidden == Configuration.KEYBOARDHIDDEN_NO
                && config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_YES) {
            keyboardHidden = KEYBOARDHIDDEN_SOFT;
        } else {
            keyboardHidden = config.keyboardHidden;
        }
        int inputFlags = (keyboardHidden & 0x3) | ((config.navigationHidden & 0x3) << 2);
        int width = Math.max(metrics.widthPixels, metrics.heightPixels);
        int height = Math.min(metrics.widthPixels, metrics.heightPixels);
        nativeSetConfiguration(handle(), config.mcc, config.mnc, locale,
                config.orientation, config.touchscreen, config.densityDpi, config.keyboard,
                inputFlags, config.navigation, width, height, config.smallestScreenWidthDp,
                config.screenWidthDp, config.screenHeightDp, config.screenLayout, config.uiMode,
                config.colorMode, config.getGrammaticalGender(), SDK_VERSION);
    }

    /** Fills {@code outValue} with resource {@code resId}; false if it does not exist. */
    boolean getResourceValue(int resId, TypedValue outValue, boolean resolveRefs) {
        return getResourceValue(resId, 0, outValue, resolveRefs);
    }

    /**
     * As {@link #getResourceValue(int, TypedValue, boolean)}, the variant picked for a screen
     * of {@code densityDpi} (0: the configured density), as AOSP's density override.
     */
    boolean getResourceValue(int resId, int densityDpi, TypedValue outValue,
            boolean resolveRefs) {
        int[] v = new int[VALUE_ENTRIES];
        if (!nativeGetResourceValue(handle(), resId, densityDpi, resolveRefs, v)) {
            return false;
        }
        fillValue(v, outValue);
        return true;
    }

    /** Fills {@code outValue} with theme attribute {@code resId}; false if the theme lacks it. */
    boolean getThemeValue(long theme, int resId, TypedValue outValue, boolean resolveRefs) {
        int[] v = new int[VALUE_ENTRIES];
        if (!nativeThemeGetAttributeValue(theme, resId, resolveRefs, v)) {
            return false;
        }
        fillValue(v, outValue);
        return true;
    }

    /**
     * AOSP {@code resolveAttrs} for a theme and no XML or style: each {@code values[i]} that
     * is an attribute id resolves through {@code theme} into {@code attrs[i]}'s
     * {@link TypedArray} slot ({@code outData}, {@code outIndices} as TypedArray lays them out).
     */
    void resolveThemeAttrs(long theme, int[] values, int[] attrs, int[] outData,
            int[] outIndices) {
        final int[] v = new int[VALUE_ENTRIES];
        int count = 0;
        for (int i = 0; i < attrs.length; i++) {
            final int base = i * TypedArray.STYLE_NUM_ENTRIES;
            java.util.Arrays.fill(outData, base, base + TypedArray.STYLE_NUM_ENTRIES, 0);
            if (values[i] == 0 || !nativeThemeGetAttributeValue(theme, values[i], true, v)
                    || v[0] == TypedValue.TYPE_NULL) {
                continue;
            }
            mSeenNativeConfigs |= v[4];
            outData[base + TypedArray.STYLE_TYPE] = v[0];
            outData[base + TypedArray.STYLE_DATA] = v[1];
            outData[base + TypedArray.STYLE_ASSET_COOKIE] = v[2];
            outData[base + TypedArray.STYLE_RESOURCE_ID] = v[3];
            outData[base + TypedArray.STYLE_CHANGING_CONFIGURATIONS] = v[4];
            outData[base + TypedArray.STYLE_DENSITY] = v[5];
            outIndices[++count] = i;
        }
        outIndices[0] = count;
    }

    private void fillValue(int[] v, TypedValue outValue) {
        outValue.type = v[0];
        outValue.data = v[1];
        outValue.assetCookie = v[2];
        outValue.resourceId = v[3];
        mSeenNativeConfigs |= v[4];
        outValue.changingConfigurations = configNativeToJava(v[4]);
        outValue.density = v[5];
        outValue.sourceResourceId = 0;
        outValue.string = outValue.type == TypedValue.TYPE_STRING
                ? getPooledStringForCookie(v[2], v[1]) : null;
    }

    /**
     * String {@code id} of the global pool of the APK with {@code cookie}: a
     * {@link android.text.SpannedString} when the pool styles it (AOSP
     * {@code StringBlock.getSequence}, {@link StringBlock#applyStyles}), else a String.
     */
    CharSequence getPooledStringForCookie(int cookie, int id) {
        if (cookie <= 0 || cookie >= mStrings.length || id < 0) {
            return null;
        }
        synchronized (mLock) {
            android.util.SparseArray<CharSequence> cache = mStrings[cookie];
            CharSequence cached = cache == null ? null : cache.get(id);
            if (cached != null) {
                return cached;
            }
            final String str = nativeGetPooledString(handle(), cookie, id);
            if (str == null) {
                return null;
            }
            CharSequence res = str;
            final int[] style = nativeGetPooledStringStyle(handle(), cookie, id);
            if (style != null) {
                // Tags are strings of the same pool, never styled themselves.
                res = StringBlock.applyStyles(str, style,
                        tag -> nativeGetPooledString(handle(), cookie, tag));
                if (res == null) {
                    return null;
                }
            }
            // Styling may have read tags through this method's natives, never its cache.
            if (cache == null) {
                cache = mStrings[cookie] = new android.util.SparseArray<>();
            }
            cache.put(id, res);
            return res;
        }
    }

    /** {@code package:type/entry} (part 0), package (1), type (2) or entry (3) of {@code resId}. */
    String getResourceName(int resId, int part) {
        return nativeGetResourceName(handle(), resId, part);
    }

    /** Id of {@code package:type/entry}, or 0. */
    int getResourceIdentifier(String fullName) {
        return nativeGetIdentifier(handle(), fullName);
    }

    /** Opens compiled XML {@code fileName} from the APK with {@code cookie}. */
    XmlBlock.Parser openXml(int cookie, String fileName, int sourceResId) throws IOException {
        long state = nativeOpenXml(handle(), cookie, fileName, sourceResId);
        XmlKey key = new XmlKey(cookie, fileName);
        String[] strings;
        synchronized (mXmlStrings) {
            strings = mXmlStrings.get(key);
        }
        if (strings == null) {
            strings = new String[XmlBlock.Parser.stringCount(state)];
            synchronized (mXmlStrings) {
                String[] raced = mXmlStrings.putIfAbsent(key, strings);
                if (raced != null) {
                    strings = raced;
                }
            }
        }
        return new XmlBlock.Parser(state, strings);
    }

    private record XmlKey(int cookie, String fileName) {}

    /** How many XML files {@link #mXmlStrings} keeps the strings of. */
    private static final int XML_STRINGS_CACHE_SIZE = 32;

    /**
     * Decoded pool strings of the XML files opened last, shared by their parsers (AOSP keeps
     * the last XmlBlocks, and so their strings, in {@code ResourcesImpl}).
     */
    private final java.util.LinkedHashMap<XmlKey, String[]> mXmlStrings =
            new java.util.LinkedHashMap<>(XML_STRINGS_CACHE_SIZE * 2, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<XmlKey, String[]> e) {
                    return size() > XML_STRINGS_CACHE_SIZE;
                }
            };

    /**
     * Decodes image file {@code fileName} of the APK with {@code cookie} through the
     * process-wide decoded image cache, scaled by {@code targetDensity / inDensity} (no scaling
     * if either is 0). Returns a native bitmap handle, 0 if the file is not a decodable image;
     * {@code outInfo} gets {@code [width, height, opaque, nine-patch chunk length]}.
     */
    long decodeImage(int cookie, String fileName, int inDensity, int targetDensity,
            int[] outInfo) throws IOException {
        return nativeDecodeImage(handle(), cookie, fileName, inDensity, targetDensity, outInfo);
    }

    /** Array resource {@code resId} as {@link TypedArray} rows; null if it is not a bag. */
    int[] getResourceArray(int resId) {
        return nativeGetResourceArray(handle(), resId);
    }

    /**
     * Fills {@code outValue} with item {@code key} of bag {@code resId} (a plurals quantity,
     * references resolved); false if there is no such item.
     */
    boolean getResourceBagValue(int resId, int key, TypedValue outValue) {
        int[] v = new int[VALUE_ENTRIES];
        if (!nativeGetResourceBagValue(handle(), resId, key, v)) {
            return false;
        }
        fillValue(v, outValue);
        return true;
    }

    long newTheme() {
        return nativeThemeCreate(handle());
    }

    void applyStyle(long theme, int defStyleAttr, int defStyleRes, XmlBlock.Parser parser,
            int[] attrs, int[] outValues, int[] outIndices) {
        long xml = parser != null ? parser.mParseState : 0;
        nativeApplyStyle(theme, xml, defStyleAttr, defStyleRes, attrs, outValues, outIndices);
        noteStyleConfigs(outValues);
    }

    private void noteStyleConfigs(int[] values) {
        int seen = mSeenNativeConfigs;
        for (int i = TypedArray.STYLE_CHANGING_CONFIGURATIONS; i < values.length;
                i += TypedArray.STYLE_NUM_ENTRIES) {
            seen |= values[i];
        }
        mSeenNativeConfigs = seen;
    }

    /**
     * The {@code ActivityInfo.CONFIG_*} bits that resources looked up so far have
     * alternatives for (each value's {@code changingConfigurations}, accumulated).
     */
    @droiduin.Internal
    public int getUsedChangingConfigurations() {
        return configNativeToJava(mSeenNativeConfigs);
    }

    void retrieveAttributes(XmlBlock.Parser parser, int[] attrs, int[] outValues,
            int[] outIndices) {
        nativeRetrieveAttributes(handle(), parser.mParseState, attrs, outValues, outIndices);
        noteStyleConfigs(outValues);
    }

    // Copied from AOSP Configuration.NATIVE_CONFIG_* via ActivityInfo.CONFIG_NATIVE_BITS.
    private static final int[] CONFIG_NATIVE_BITS = {
        0x0002, 0x0001, 0x0004, 0x0008, 0x0010, 0x0020, 0x0040, 0x0080,
        0x0800, 0x1000, 0x0200, 0x2000, 0x0100, 0x4000, 0x10000, 0x20000,
    };

    /** AOSP {@code ActivityInfo.activityInfoConfigNativeToJava}. */
    static int configNativeToJava(int input) {
        int output = 0;
        for (int i = 0; i < CONFIG_NATIVE_BITS.length; i++) {
            if ((input & CONFIG_NATIVE_BITS[i]) != 0) {
                output |= (1 << i);
            }
        }
        return output;
    }

    /**
     * The app's size qualifiers (AOSP {@code getSizeConfigurations}): one Configuration per
     * distinct app resource configuration that sets a screen width, height or smallest width
     * in dp, or a screen layout size or long qualifier, with only those fields set.
     */
    @droiduin.Internal
    public Configuration[] getSizeConfigurations() {
        int[] rows = nativeGetSizeConfigurations(handle());
        Configuration[] configs = new Configuration[rows.length / 4];
        for (int i = 0; i < configs.length; i++) {
            Configuration c = new Configuration();
            c.screenWidthDp = rows[i * 4];
            c.screenHeightDp = rows[i * 4 + 1];
            c.smallestScreenWidthDp = rows[i * 4 + 2];
            c.screenLayout = rows[i * 4 + 3];
            configs[i] = c;
        }
        return configs;
    }

    /** The BCP-47 tags of every locale the loaded APKs have resources for, sorted. */
    public String[] getLocales() {
        return nativeGetLocales(handle(), false /*excludeSystem*/);
    }

    /**
     * As {@link #getLocales}, without the locales only framework-res provides (AOSP's hidden
     * method).
     */
    @droiduin.Internal
    public String[] getNonSystemLocales() {
        return nativeGetLocales(handle(), true /*excludeSystem*/);
    }
    /** The files and directories in {@code assets/<path>} of every APK; empty if none. */
    public String[] list(String p0) throws java.io.IOException {
        java.util.Objects.requireNonNull(p0, "path");
        return nativeList(handle(), p0);
    }
    public java.io.InputStream open(String p0) throws java.io.IOException {
        return open(p0, ACCESS_STREAMING);
    }
    /** Opens {@code assets/<p0>}, from the app APK first. The access mode is a hint only. */
    public java.io.InputStream open(String p0, int p1) throws java.io.IOException {
        java.util.Objects.requireNonNull(p0, "fileName");
        return new AssetInputStream(nativeOpenAsset(handle(), 0, "assets/" + p0));
    }
    public android.content.res.AssetFileDescriptor openFd(String p0) throws java.io.IOException {
        java.util.Objects.requireNonNull(p0, "fileName");
        return openFd(0, "assets/" + p0);
    }
    public android.content.res.AssetFileDescriptor openNonAssetFd(String p0) throws java.io.IOException {
        return openNonAssetFd(0, p0);
    }
    public android.content.res.AssetFileDescriptor openNonAssetFd(int p0, String p1) throws java.io.IOException {
        java.util.Objects.requireNonNull(p1, "fileName");
        return openFd(p0, p1);
    }

    /**
     * Opens APK file {@code fileName} of the APK with {@code cookie}, or with cookie 0 of the
     * first APK that has it, app first (AOSP's hidden {@code openNonAsset}).
     */
    java.io.InputStream openNonAsset(int cookie, String fileName) throws java.io.IOException {
        java.util.Objects.requireNonNull(fileName, "fileName");
        return new AssetInputStream(nativeOpenAsset(handle(), cookie, fileName));
    }

    /** A descriptor over the APK file at the data of uncompressed entry {@code path}. */
    private AssetFileDescriptor openFd(int cookie, String path) throws java.io.IOException {
        long[] range = new long[2];
        String apk = nativeOpenFd(handle(), cookie, path, range);
        android.os.ParcelFileDescriptor pfd = android.os.ParcelFileDescriptor.open(
                new java.io.File(apk), android.os.ParcelFileDescriptor.MODE_READ_ONLY);
        return new AssetFileDescriptor(pfd, range[0], range[1]);
    }

    /**
     * Opens compiled XML {@code fileName} from the app APK: the second one loaded (after
     * framework-res; its splits follow, whose own manifests must not shadow the base's), or
     * the only one.
     */
    public android.content.res.XmlResourceParser openXmlResourceParser(String fileName) throws java.io.IOException {
        return openXmlResourceParser(Math.min(2, mStrings.length - 1), fileName);
    }
    public android.content.res.XmlResourceParser openXmlResourceParser(int cookie, String fileName) throws java.io.IOException {
        return openXml(cookie, fileName, 0);
    }

    /**
     * An opened asset, read straight from its entry in the APK (as AOSP: native, so no copy of
     * the whole asset). Calls on one stream are serialized; after {@link #close} they throw
     * {@link IllegalStateException}, as AOSP's.
     */
    public final class AssetInputStream extends java.io.InputStream {
        private long mAssetNativePtr;
        private final long mLength;
        private long mMarkPos;
        private final java.lang.ref.Cleaner.Cleanable mCleanable;

        /** Frees a stream dropped without {@link #close}; captures only the handle. */
        private record Destroy(long ptr) implements Runnable {
            @Override
            public void run() {
                nativeAssetDestroy(ptr);
            }
        }

        AssetInputStream(long assetNativePtr) {
            mAssetNativePtr = assetNativePtr;
            mLength = nativeAssetGetLength(assetNativePtr);
            mCleanable = android.system.SystemCleaner.cleaner()
                    .register(this, new Destroy(assetNativePtr));
        }

        /** AOSP's hidden accessor; unsupported there too. */
        @droiduin.Internal
        public int getAssetInt() {
            throw new UnsupportedOperationException();
        }

        /** The native asset handle (AOSP's hidden accessor); 0 once closed. */
        @droiduin.Internal
        public synchronized long getNativeAsset() {
            return mAssetNativePtr;
        }

        @Override
        public synchronized int read() throws java.io.IOException {
            ensureOpen();
            return nativeAssetReadChar(mAssetNativePtr);
        }
        @Override
        public synchronized int read(byte[] b) throws java.io.IOException {
            ensureOpen();
            java.util.Objects.requireNonNull(b, "b");
            return nativeAssetRead(mAssetNativePtr, b, 0, b.length);
        }
        @Override
        public synchronized int read(byte[] b, int off, int len) throws java.io.IOException {
            ensureOpen();
            java.util.Objects.requireNonNull(b, "b");
            return nativeAssetRead(mAssetNativePtr, b, off, len);
        }
        @Override
        public synchronized long skip(long n) throws java.io.IOException {
            ensureOpen();
            long pos = nativeAssetSeek(mAssetNativePtr, 0, 0);
            if ((pos + n) > mLength) {
                n = mLength - pos;
            }
            if (n > 0) {
                nativeAssetSeek(mAssetNativePtr, n, 0);
            }
            return n;
        }
        @Override
        public synchronized int available() throws java.io.IOException {
            ensureOpen();
            long len = nativeAssetGetRemainingLength(mAssetNativePtr);
            return len > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) len;
        }
        @Override
        public boolean markSupported() {
            return true;
        }
        @Override
        public synchronized void mark(int readlimit) {
            ensureOpen();
            mMarkPos = nativeAssetSeek(mAssetNativePtr, 0, 0);
        }
        @Override
        public synchronized void reset() throws java.io.IOException {
            ensureOpen();
            nativeAssetSeek(mAssetNativePtr, mMarkPos, -1);
        }
        @Override
        public synchronized void close() throws java.io.IOException {
            if (mAssetNativePtr != 0) {
                mAssetNativePtr = 0;
                mCleanable.clean();
            }
        }

        private void ensureOpen() {
            if (mAssetNativePtr == 0) {
                throw new IllegalStateException("AssetInputStream is closed");
            }
        }
    }

    /** The loaders whose tables override the APKs' values (AOSP's hidden getLoaders). */
    java.util.List<android.content.res.loader.ResourcesLoader> getLoaders() {
        synchronized (mLock) {
            return mLoaders;
        }
    }

    /**
     * Makes {@code loaders}' current provider tables override the APKs' values, later loaders
     * and providers first; also called again when a loader's providers change.
     */
    void setLoaders(java.util.List<android.content.res.loader.ResourcesLoader> loaders) {
        java.util.ArrayList<byte[]> tables = new java.util.ArrayList<>();
        for (android.content.res.loader.ResourcesLoader loader : loaders) {
            for (android.content.res.loader.ResourcesProvider p : loader.getProviders()) {
                if (p.getTable() != null) {
                    tables.add(p.getTable());
                }
            }
        }
        synchronized (mLock) {
            nativeSetLoaderTables(handle(), tables.toArray(new byte[0][]));
            mLoaders = java.util.List.copyOf(loaders);
        }
    }

    private static native void nativeSetLoaderTables(long ptr, byte[][] tables);
    private static native long nativeOpenAsset(long ptr, int cookie, String path)
            throws IOException;
    private static native void nativeAssetDestroy(long asset);
    private static native int nativeAssetReadChar(long asset) throws IOException;
    private static native int nativeAssetRead(long asset, byte[] b, int off, int len)
            throws IOException;
    /** Throws IOException (undeclared, as AOSP) only when inflating forward fails. */
    private static native long nativeAssetSeek(long asset, long offset, int whence);
    private static native long nativeAssetGetLength(long asset);
    private static native long nativeAssetGetRemainingLength(long asset);
    private static native String nativeOpenFd(long ptr, int cookie, String path, long[] outRange)
            throws IOException;
    private static native String[] nativeList(long ptr, String dir);
    private static native String[] nativeGetLocales(long ptr, boolean excludeSystem);
    private static native int[] nativeGetSizeConfigurations(long ptr);
    private static native long nativeCreate(String[] apkPaths) throws IOException;
    private static native void nativeDestroy(long ptr);
    private static native void nativeSetConfiguration(long ptr, int mcc, int mnc, String locale,
            int orientation, int touchscreen, int density, int keyboard, int inputFlags,
            int navigation, int screenWidth, int screenHeight, int smallestScreenWidthDp,
            int screenWidthDp, int screenHeightDp, int screenLayout, int uiMode, int colorMode,
            int grammaticalGender, int majorVersion);
    private static native boolean nativeGetResourceValue(long ptr, int resId, int density,
            boolean resolve,
            int[] outValue);
    private static native String nativeGetPooledString(long ptr, int cookie, int index);
    private static native int[] nativeGetPooledStringStyle(long ptr, int cookie, int index);
    private static native String nativeGetResourceName(long ptr, int resId, int part);
    private static native int nativeGetIdentifier(long ptr, String fullName);
    private static native int[] nativeGetResourceArray(long ptr, int resId);
    private static native boolean nativeGetResourceBagValue(long ptr, int resId, int key,
            int[] outValue);
    private static native long nativeOpenXml(long ptr, int cookie, String fileName,
            int sourceResId) throws IOException;
    private static native long nativeDecodeImage(long ptr, int cookie, String fileName,
            int inDensity, int targetDensity, int[] outInfo) throws IOException;
    private static native long nativeThemeCreate(long ptr);
    static native void nativeThemeDestroy(long theme);
    static native boolean nativeThemeApplyStyle(long theme, int resId, boolean force);
    static native void nativeThemeCopy(long dst, long src);
    private static native boolean nativeThemeGetAttributeValue(long theme, int resId,
            boolean resolve, int[] outValue);
    static native int nativeThemeGetChangingConfigurations(long theme);
    private static native void nativeApplyStyle(long theme, long xml, int defStyleAttr,
            int defStyleRes, int[] attrs, int[] outValues, int[] outIndices);
    private static native void nativeRetrieveAttributes(long ptr, long xml, int[] attrs,
            int[] outValues, int[] outIndices);
}
