package android.content.res;

import android.util.TypedValue;

import java.io.IOException;
import java.util.Locale;

/**
 * Droiduin's AssetManager: the loaded APKs (framework-res first) and their
 * resource tables, held in Rust ({@code crates/droiduin/src/natives/resources}).
 * Cookies are APK index + 1, as in AOSP. Theme and attribute resolution run
 * natively and fill {@link TypedArray}'s data layout directly.
 */
public final class AssetManager implements java.lang.AutoCloseable {
    public static final int ACCESS_BUFFER = 3;
    public static final int ACCESS_RANDOM = 1;
    public static final int ACCESS_STREAMING = 2;
    public static final int ACCESS_UNKNOWN = 0;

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
    /** Decoded global-pool strings, per cookie, filled on demand. */
    private final String[][] mStrings;

    AssetManager() {
        throw new UnsupportedOperationException("use AssetManager.openApks");
    }

    private AssetManager(long object, int apkCount) {
        mObject = object;
        mStrings = new String[apkCount + 1][];
    }

    /**
     * Loads the given APKs, framework-res first; cookie {@code i + 1} is
     * {@code apkPaths[i]}.
     *
     * @hide Droiduin loader entry point.
     */
    public static AssetManager openApks(String... apkPaths) throws IOException {
        return new AssetManager(nativeCreate(apkPaths), apkPaths.length);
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
     * Selects the device configuration resources are matched against.
     *
     * @hide
     */
    public void setConfiguration(Configuration config, android.util.DisplayMetrics metrics) {
        Locale locale = config.locale != null ? config.locale : Locale.getDefault();
        int inputFlags = (config.keyboardHidden & 0x3) | ((config.navigationHidden & 0x3) << 2);
        int width = Math.max(metrics.widthPixels, metrics.heightPixels);
        int height = Math.min(metrics.widthPixels, metrics.heightPixels);
        nativeSetConfiguration(handle(), config.mcc, config.mnc, locale.toLanguageTag(),
                config.orientation, config.touchscreen, config.densityDpi, config.keyboard,
                inputFlags, config.navigation, width, height, config.smallestScreenWidthDp,
                config.screenWidthDp, config.screenHeightDp, config.screenLayout, config.uiMode,
                config.colorMode, config.getGrammaticalGender(), SDK_VERSION);
    }

    /** Fills {@code outValue} with resource {@code resId}; false if it does not exist. */
    boolean getResourceValue(int resId, TypedValue outValue, boolean resolveRefs) {
        int[] v = new int[VALUE_ENTRIES];
        if (!nativeGetResourceValue(handle(), resId, resolveRefs, v)) {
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

    /** String {@code id} of the global pool of the APK with {@code cookie}. */
    CharSequence getPooledStringForCookie(int cookie, int id) {
        if (cookie <= 0 || cookie >= mStrings.length || id < 0) {
            return null;
        }
        synchronized (mLock) {
            String[] cache = mStrings[cookie];
            if (cache == null) {
                cache = mStrings[cookie] = new String[256];
            }
            if (id >= cache.length) {
                int n = cache.length;
                while (n <= id) {
                    n *= 2;
                }
                cache = mStrings[cookie] = java.util.Arrays.copyOf(cache, n);
            }
            String s = cache[id];
            if (s == null) {
                s = cache[id] = nativeGetPooledString(handle(), cookie, id);
            }
            return s;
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
        return new XmlBlock.Parser(nativeOpenXml(handle(), cookie, fileName, sourceResId));
    }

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

    public String[] getLocales() {
        throw new droiduin.NotImplemented("android.content.res.AssetManager#getLocales()");
    }
    public String[] list(String p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.AssetManager#list(java.lang.String)");
    }
    public java.io.InputStream open(String p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.AssetManager#open(java.lang.String)");
    }
    public java.io.InputStream open(String p0, int p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.AssetManager#open(java.lang.String,int)");
    }
    public android.content.res.AssetFileDescriptor openFd(String p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.AssetManager#openFd(java.lang.String)");
    }
    public android.content.res.AssetFileDescriptor openNonAssetFd(String p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.AssetManager#openNonAssetFd(java.lang.String)");
    }
    public android.content.res.AssetFileDescriptor openNonAssetFd(int p0, String p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.res.AssetManager#openNonAssetFd(int,java.lang.String)");
    }
    /** Opens compiled XML {@code fileName} from the app APK (the last one loaded). */
    public android.content.res.XmlResourceParser openXmlResourceParser(String fileName) throws java.io.IOException {
        return openXmlResourceParser(mStrings.length - 1, fileName);
    }
    public android.content.res.XmlResourceParser openXmlResourceParser(int cookie, String fileName) throws java.io.IOException {
        return openXml(cookie, fileName, 0);
    }

    public final class AssetInputStream extends java.io.InputStream {
        AssetInputStream() {
            throw new droiduin.NotImplemented("android.content.res.AssetManager.AssetInputStream#<init>()");
        }
        public int read() throws java.io.IOException {
            throw new droiduin.NotImplemented("android.content.res.AssetManager.AssetInputStream#read()");
        }
    }

    private static native long nativeCreate(String[] apkPaths) throws IOException;
    private static native void nativeDestroy(long ptr);
    private static native void nativeSetConfiguration(long ptr, int mcc, int mnc, String locale,
            int orientation, int touchscreen, int density, int keyboard, int inputFlags,
            int navigation, int screenWidth, int screenHeight, int smallestScreenWidthDp,
            int screenWidthDp, int screenHeightDp, int screenLayout, int uiMode, int colorMode,
            int grammaticalGender, int majorVersion);
    private static native boolean nativeGetResourceValue(long ptr, int resId, boolean resolve,
            int[] outValue);
    private static native String nativeGetPooledString(long ptr, int cookie, int index);
    private static native String nativeGetResourceName(long ptr, int resId, int part);
    private static native int nativeGetIdentifier(long ptr, String fullName);
    private static native int[] nativeGetResourceArray(long ptr, int resId);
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
