package android.content.res;

import android.util.DisplayMetrics;
import android.util.TypedValue;

/**
 * Droiduin's Resources: values, layouts, themes and drawables from the app APK
 * and framework-res, resolved by Rust natives through {@link AssetManager}.
 * Fonts, arrays and plurals are not implemented yet.
 *
 * <p>Drawables are cached as {@code ConstantState}s (weakly, as AOSP) by
 * resource id and density; XML drawables also by theme, since they resolve
 * theme attributes while inflating. Decoded images are additionally shared
 * process-wide by the native decoder.
 */
public class Resources {
    public static final int ID_NULL = 0;

    private final Object mLock = new Object();
    /**
     * AOSP's hidden field: the loader of app drawable classes named in XML ({@link
     * #getClassLoader}). Apps (Instagram) set it by reflection; null until then.
     */
    private ClassLoader mClassLoader;
    private final AssetManager mAssets;
    private final DisplayMetrics mMetrics = new DisplayMetrics();
    private final Configuration mConfiguration = new Configuration();
    private TypedValue mTmpValue = new TypedValue();

    /** Drawable states by theme key ("" for theme-independent) then id << 32 | density. */
    private final java.util.HashMap<String, java.util.HashMap<Long,
            java.lang.ref.WeakReference<android.graphics.drawable.Drawable.ConstantState>>>
            mDrawableCache = new java.util.HashMap<>();

    /** Recycled TypedArrays (AOSP keeps a SynchronizedPool of 5). */
    private final TypedArray[] mTypedArrayPool = new TypedArray[5];
    private int mTypedArrayPoolSize;

    TypedArray acquireTypedArray() {
        synchronized (mTypedArrayPool) {
            if (mTypedArrayPoolSize == 0) {
                return null;
            }
            TypedArray a = mTypedArrayPool[--mTypedArrayPoolSize];
            mTypedArrayPool[mTypedArrayPoolSize] = null;
            return a;
        }
    }

    void releaseTypedArray(TypedArray a) {
        synchronized (mTypedArrayPool) {
            if (mTypedArrayPoolSize < mTypedArrayPool.length) {
                mTypedArrayPool[mTypedArrayPoolSize++] = a;
            }
        }
    }

    private TypedValue obtainTempTypedValue() {
        TypedValue tmpValue = null;
        synchronized (mLock) {
            if (mTmpValue != null) {
                tmpValue = mTmpValue;
                mTmpValue = null;
            }
        }
        if (tmpValue == null) {
            return new TypedValue();
        }
        return tmpValue;
    }

    private void releaseTempTypedValue(TypedValue value) {
        synchronized (mLock) {
            if (mTmpValue == null) {
                mTmpValue = value;
            }
        }
    }

    private static NotFoundException notValid(int id, TypedValue value) {
        return new NotFoundException("Resource ID #0x" + Integer.toHexString(id)
                + " type #0x" + Integer.toHexString(value.type) + " is not valid");
    }

    /** Opens the compiled XML file resource {@code id} names (AOSP ResourcesImpl). */
    XmlResourceParser loadXmlResourceParser(int id, String type) throws NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(id, value, true);
            if (value.type == TypedValue.TYPE_STRING) {
                return loadXmlResourceParser(value.string.toString(), id, value.assetCookie, type);
            }
            throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id)
                    + " type #0x" + Integer.toHexString(value.type) + " is not valid");
        } finally {
            releaseTempTypedValue(value);
        }
    }

    XmlResourceParser loadXmlResourceParser(String file, int id, int assetCookie, String type)
            throws NotFoundException {
        if (id != 0 && file.endsWith(".xml")) {
            try {
                return mAssets.openXml(assetCookie, file, id);
            } catch (Exception e) {
                throw new NotFoundException("File " + file + " from xml type " + type
                        + " resource ID #0x" + Integer.toHexString(id), e);
            }
        }
        throw new NotFoundException("File " + file + " from xml type " + type
                + " resource ID #0x" + Integer.toHexString(id));
    }

    /** A color value, or the selector XML it names (AOSP ResourcesImpl). */
    ColorStateList loadColorStateList(TypedValue value, int id, Theme theme)
            throws NotFoundException {
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return ColorStateList.valueOf(value.data);
        }
        if (value.string == null) {
            throw new UnsupportedOperationException(
                    "Can't convert to color state list: type=0x" + Integer.toHexString(value.type));
        }
        final String file = value.string.toString();
        if (!file.endsWith(".xml")) {
            throw new NotFoundException("File " + file + " from color state list resource ID #0x"
                    + Integer.toHexString(id));
        }
        try (XmlResourceParser parser = loadXmlResourceParser(file, id, value.assetCookie,
                "colorstatelist")) {
            return ColorStateList.createFromXml(this, parser, theme);
        } catch (Exception e) {
            NotFoundException rnf = new NotFoundException(
                    "File " + file + " from color state list resource ID #0x"
                            + Integer.toHexString(id));
            rnf.initCause(e);
            throw rnf;
        }
    }

    /**
     * The drawable {@code value} names (AOSP ResourcesImpl): a color, an XML
     * drawable, or an image file decoded natively from the APK. {@code density}
     * 0 means the display's.
     */
    android.graphics.drawable.Drawable loadDrawable(TypedValue value, int id, int density,
            Theme theme) throws NotFoundException {
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return new android.graphics.drawable.ColorDrawable(value.data);
        }
        if (value.string == null) {
            throw new NotFoundException("Resource \"" + nameOf(id) + "\" (0x"
                    + Integer.toHexString(id) + ") is not a Drawable (color or path): " + value);
        }
        // As AOSP ResourcesImpl.loadDrawable: pretend the requested density is actually the
        // display density. If the drawable returned is not the requested density, then force
        // it to be scaled later by dividing its density by the ratio of requested density to
        // actual device density. Drawables that have undefined density or no density don't
        // need to be handled here.
        if (density > 0 && value.density > 0 && value.density != TypedValue.DENSITY_NONE) {
            if (value.density == density) {
                value.density = mMetrics.densityDpi;
            } else {
                value.density = (value.density * mMetrics.densityDpi) / density;
            }
        }
        final String file = value.string.toString();
        final boolean xml = file.endsWith(".xml");
        final String themeKey = xml && theme != null ? theme.key() : "";
        final long key = (long) id << 32 | (density & 0xFFFFFFFFL);
        if (id != 0) {
            android.graphics.drawable.Drawable.ConstantState cs = cachedDrawable(themeKey, key);
            if (cs != null) {
                return cs.newDrawable(this, theme);
            }
        }
        final android.graphics.drawable.Drawable dr;
        if (xml && file.startsWith("res/color/")) {
            ColorStateList csl = loadColorStateList(value, id, theme);
            android.graphics.drawable.ColorDrawable cd =
                    new android.graphics.drawable.ColorDrawable(0xFFFFFFFF);
            cd.setTintList(csl);
            dr = cd;
        } else if (xml) {
            try (XmlResourceParser rp = loadXmlResourceParser(file, id, value.assetCookie,
                    "drawable")) {
                dr = android.graphics.drawable.Drawable.createFromXml(this, rp, theme);
            } catch (NotFoundException e) {
                throw e;
            } catch (Exception e) {
                NotFoundException rnf = new NotFoundException("File " + file
                        + " from drawable resource ID #0x" + Integer.toHexString(id));
                rnf.initCause(e);
                throw rnf;
            }
        } else {
            dr = decodeImageDrawable(value, id, file);
        }
        final android.graphics.drawable.Drawable.ConstantState cs = dr.getConstantState();
        if (id != 0 && cs != null) {
            synchronized (mDrawableCache) {
                java.util.HashMap<Long, java.lang.ref.WeakReference<
                        android.graphics.drawable.Drawable.ConstantState>> m =
                        mDrawableCache.get(themeKey);
                if (m == null) {
                    m = new java.util.HashMap<>();
                    mDrawableCache.put(themeKey, m);
                }
                m.put(key, new java.lang.ref.WeakReference<>(cs));
            }
        }
        return dr;
    }

    private android.graphics.drawable.Drawable.ConstantState cachedDrawable(String themeKey,
            long key) {
        synchronized (mDrawableCache) {
            java.util.HashMap<Long, java.lang.ref.WeakReference<
                    android.graphics.drawable.Drawable.ConstantState>> m =
                    mDrawableCache.get(themeKey);
            if (m == null) {
                return null;
            }
            java.lang.ref.WeakReference<android.graphics.drawable.Drawable.ConstantState> ref =
                    m.get(key);
            android.graphics.drawable.Drawable.ConstantState cs = ref != null ? ref.get() : null;
            if (ref != null && cs == null) {
                m.remove(key);
            }
            return cs;
        }
    }

    private String nameOf(int id) {
        String name = id != 0 ? mAssets.getResourceName(id, 0) : null;
        return name != null ? name : "?";
    }

    /** A bitmap or nine-patch drawable from image file {@code file}. */
    private android.graphics.drawable.Drawable decodeImageDrawable(TypedValue value, int id,
            String file) {
        final int target = mMetrics.densityDpi;
        final int inDensity = value.density == TypedValue.DENSITY_DEFAULT
                ? android.util.DisplayMetrics.DENSITY_DEFAULT
                : value.density == TypedValue.DENSITY_NONE ? 0 : value.density;
        final int[] info = new int[5];
        final long h = decodeImage(value, id, inDensity, target, info);
        final android.graphics.Bitmap bitmap =
                android.graphics.Bitmap.fromDecode(h, info, false, target);
        final byte[] chunk = info[3] > 0 ? bitmap.getNinePatchChunk() : null;
        if (chunk != null && android.graphics.NinePatch.isNinePatchChunk(chunk)) {
            android.graphics.Rect padding = new android.graphics.Rect();
            android.graphics.NinePatch.getPadding(bitmap, padding);
            return new android.graphics.drawable.NinePatchDrawable(this, bitmap, chunk, padding,
                    file);
        }
        return new android.graphics.drawable.BitmapDrawable(this, bitmap);
    }

    /**
     * Decodes the image file resource {@code value} names (see
     * {@code AssetManager.decodeImage}); returns the native bitmap handle.
     *
     * @throws NotFoundException if it is not a file or not a decodable image
     */
    @droiduin.Internal
    public long decodeImage(TypedValue value, int id, int inDensity, int targetDensity,
            int[] outInfo) throws NotFoundException {
        if (value.string == null) {
            throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id)
                    + " is not an image file: " + value);
        }
        final String file = value.string.toString();
        long h;
        try {
            h = mAssets.decodeImage(value.assetCookie, file, inDensity, targetDensity, outInfo);
        } catch (java.io.IOException e) {
            NotFoundException rnf = new NotFoundException("File " + file
                    + " from drawable resource ID #0x" + Integer.toHexString(id));
            rnf.initCause(e);
            throw rnf;
        }
        if (h == 0) {
            throw new NotFoundException("File " + file + " from drawable resource ID #0x"
                    + Integer.toHexString(id) + " is not a decodable image");
        }
        return h;
    }

    /** Font resources loaded so far, by cookie and file (AOSP's {@code sTypefaceCache}). */
    private static final java.util.HashMap<String, android.graphics.Typeface> sFonts =
            new java.util.HashMap<>();

    /**
     * The font file or {@code <font-family>} XML {@code value} names (AOSP
     * ResourcesImpl.loadFont); null if it can't be loaded, e.g. a downloadable font family.
     */
    android.graphics.Typeface getFont(TypedValue value, int id) {
        if (value.string == null) {
            throw new NotFoundException("Resource \"" + getResourceName(id) + "\" ("
                    + Integer.toHexString(id) + ") is not a Font: " + value);
        }
        String file = value.string.toString();
        if (!file.startsWith("res/")) {
            return null;
        }
        String key = value.assetCookie + ":" + file;
        synchronized (sFonts) {
            android.graphics.Typeface t = sFonts.get(key);
            if (t != null) {
                return t;
            }
        }
        android.graphics.Typeface t;
        try {
            if (file.endsWith(".xml")) {
                t = loadFontFamily(file, id, value.assetCookie);
            } else {
                byte[] data;
                try (java.io.InputStream in = mAssets.openNonAsset(value.assetCookie, file)) {
                    data = in.readAllBytes();
                }
                t = android.graphics.Typeface.fromFontData(data, 0, null, -1, -1);
            }
        } catch (java.io.IOException | org.xmlpull.v1.XmlPullParserException e) {
            return null;
        }
        if (t != null) {
            synchronized (sFonts) {
                sFonts.put(key, t);
            }
        }
        return t;
    }

    /** A {@code <font-family>} of font files; null for a downloadable (provider) family. */
    private android.graphics.Typeface loadFontFamily(String file, int id, int cookie)
            throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        android.graphics.fonts.FontFamily.Builder family = null;
        try (XmlResourceParser p = loadXmlResourceParser(file, id, cookie, "font")) {
            for (int ev; (ev = p.next()) != XmlResourceParser.END_DOCUMENT;) {
                if (ev != XmlResourceParser.START_TAG || !"font".equals(p.getName())) {
                    continue;
                }
                int font = fontAttr(p, "font");
                if (font == 0) {
                    continue;
                }
                android.graphics.fonts.Font.Builder b =
                        new android.graphics.fonts.Font.Builder(this, font)
                                .setTtcIndex(fontAttr(p, "ttcIndex"))
                                .setSlant(fontAttr(p, "fontStyle"));
                int weight = fontAttr(p, "fontWeight");
                if (weight > 0) {
                    b.setWeight(weight);
                }
                String axes = p.getAttributeValue(ANDROID_NS, "fontVariationSettings");
                if (axes == null) {
                    axes = p.getAttributeValue(AUTO_NS, "fontVariationSettings");
                }
                b.setFontVariationSettings(axes);
                android.graphics.fonts.Font f = b.build();
                if (family == null) {
                    family = new android.graphics.fonts.FontFamily.Builder(f);
                } else {
                    try {
                        family.addFont(f);
                    } catch (IllegalArgumentException duplicateStyle) {
                        // AOSP keeps the first font of a style.
                    }
                }
            }
        }
        return family == null ? null
                : new android.graphics.Typeface.CustomFallbackBuilder(family.build()).build();
    }

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final String AUTO_NS = "http://schemas.android.com/apk/res-auto";

    /**
     * Integer or reference attribute {@code name} of a {@code <font>}, android or app
     * namespace; 0 if absent, except -1 for an absent fontStyle.
     */
    private static int fontAttr(XmlResourceParser p, String name) {
        int absent = name.equals("fontStyle") ? -1 : 0;
        for (String ns : new String[] {ANDROID_NS, AUTO_NS}) {
            int v = name.equals("font")
                    ? p.getAttributeResourceValue(ns, name, absent)
                    : p.getAttributeIntValue(ns, name, absent);
            if (v != absent) {
                return v;
            }
        }
        return absent;
    }
    @Deprecated public Resources(android.content.res.AssetManager p0, android.util.DisplayMetrics p1, android.content.res.Configuration p2) {
        mAssets = p0;
        mMetrics.setToDefaults();
        // Not the overridable updateConfiguration: as on Android, a subclass's override must
        // not run before its own fields are initialized.
        applyConfiguration(p2, p1);
    }
    /**
     * As AOSP: appends the loaders not added yet; their values take precedence over the APKs'.
     * The loaders belong to this Resources' AssetManager; an Activity's Resources start with
     * the application's ({@link #addLoadersOf}).
     */
    public void addLoaders(android.content.res.loader.ResourcesLoader... p0) {
        synchronized (mLoaderLock) {
            java.util.List<android.content.res.loader.ResourcesLoader> old = mAssets.getLoaders();
            java.util.ArrayList<android.content.res.loader.ResourcesLoader> next =
                    new java.util.ArrayList<>(old);
            for (android.content.res.loader.ResourcesLoader loader : p0) {
                if (!next.contains(loader)) {
                    next.add(loader);
                }
            }
            if (next.size() == old.size()) {
                return;
            }
            loadersChanged(next);
            for (int i = old.size(); i < next.size(); i++) {
                next.get(i).registerOnProvidersChangedCallback(this, mLoaderCallbacks);
            }
        }
    }

    /**
     * Adds {@code source}'s loaders: as AOSP's {@code ContextImpl.createActivityContext}, an
     * Activity's Resources start with the application's loaders.
     */
    @droiduin.Internal
    public void addLoadersOf(Resources source) {
        java.util.List<android.content.res.loader.ResourcesLoader> loaders =
                source.mAssets.getLoaders();
        if (!loaders.isEmpty()) {
            addLoaders(loaders.toArray(new android.content.res.loader.ResourcesLoader[0]));
        }
    }

    private final Object mLoaderLock = new Object();
    /** Reapplies the loaders when one of them changes its providers. */
    private final android.content.res.loader.ResourcesLoader.UpdateCallbacks mLoaderCallbacks =
            this::reapplyLoaders;

    private void reapplyLoaders(android.content.res.loader.ResourcesLoader loader) {
        synchronized (mLoaderLock) {
            loadersChanged(mAssets.getLoaders());
        }
    }

    private void loadersChanged(java.util.List<android.content.res.loader.ResourcesLoader> loaders) {
        mAssets.setLoaders(loaders);
        synchronized (mDrawableCache) {
            mDrawableCache.clear();
        }
    }
    public final void finishPreloading() {
        throw new droiduin.NotImplemented("android.content.res.Resources#finishPreloading()");
    }
    public final void flushLayoutCache() {
        throw new droiduin.NotImplemented("android.content.res.Resources#flushLayoutCache()");
    }
    public android.content.res.XmlResourceParser getAnimation(int p0) throws android.content.res.Resources.NotFoundException {
        return loadXmlResourceParser(p0, "anim");
    }
    public final android.content.res.AssetManager getAssets() {
        return mAssets;
    }
    public static int getAttributeSetSourceResId(android.util.AttributeSet p0) {
        if (p0 == null || !(p0 instanceof XmlBlock.Parser)) {
            return ID_NULL;
        }
        return ((XmlBlock.Parser) p0).getSourceResId();
    }
    public boolean getBoolean(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(p0, value, true);
            if (value.type >= TypedValue.TYPE_FIRST_INT
                    && value.type <= TypedValue.TYPE_LAST_INT) {
                return value.data != 0;
            }
            throw notValid(p0, value);
        } finally {
            releaseTempTypedValue(value);
        }
    }
    @Deprecated public int getColor(int p0) throws android.content.res.Resources.NotFoundException {
        return getColor(p0, null);
    }
    public int getColor(int p0, android.content.res.Resources.Theme p1) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(p0, value, true);
            if (value.type >= TypedValue.TYPE_FIRST_INT
                    && value.type <= TypedValue.TYPE_LAST_INT) {
                return value.data;
            } else if (value.type != TypedValue.TYPE_STRING) {
                throw notValid(p0, value);
            }
            return loadColorStateList(value, p0, p1).getDefaultColor();
        } finally {
            releaseTempTypedValue(value);
        }
    }
    @Deprecated public android.content.res.ColorStateList getColorStateList(int p0) throws android.content.res.Resources.NotFoundException {
        return getColorStateList(p0, null);
    }
    public android.content.res.ColorStateList getColorStateList(int p0, android.content.res.Resources.Theme p1) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(p0, value, true);
            return loadColorStateList(value, p0, p1);
        } finally {
            releaseTempTypedValue(value);
        }
    }
    public android.content.res.Configuration getConfiguration() {
        return mConfiguration;
    }
    public float getDimension(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(p0, value, true);
            if (value.type == TypedValue.TYPE_DIMENSION) {
                return TypedValue.complexToDimension(value.data, mMetrics);
            }
            throw notValid(p0, value);
        } finally {
            releaseTempTypedValue(value);
        }
    }
    public int getDimensionPixelOffset(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(p0, value, true);
            if (value.type == TypedValue.TYPE_DIMENSION) {
                return TypedValue.complexToDimensionPixelOffset(value.data, mMetrics);
            }
            throw notValid(p0, value);
        } finally {
            releaseTempTypedValue(value);
        }
    }
    public int getDimensionPixelSize(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(p0, value, true);
            if (value.type == TypedValue.TYPE_DIMENSION) {
                return TypedValue.complexToDimensionPixelSize(value.data, mMetrics);
            }
            throw notValid(p0, value);
        } finally {
            releaseTempTypedValue(value);
        }
    }
    public android.util.DisplayMetrics getDisplayMetrics() {
        return mMetrics;
    }
    @Deprecated public android.graphics.drawable.Drawable getDrawable(int p0) throws android.content.res.Resources.NotFoundException {
        return getDrawable(p0, null);
    }
    public android.graphics.drawable.Drawable getDrawable(int p0, android.content.res.Resources.Theme p1) throws android.content.res.Resources.NotFoundException {
        return getDrawableForDensity(p0, 0, p1);
    }
    @Deprecated public android.graphics.drawable.Drawable getDrawableForDensity(int p0, int p1) throws android.content.res.Resources.NotFoundException {
        return getDrawableForDensity(p0, p1, null);
    }
    public android.graphics.drawable.Drawable getDrawableForDensity(int p0, int p1, android.content.res.Resources.Theme p2) {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValueForDensity(p0, p1, value, true);
            return loadDrawable(value, p0, p1, p2);
        } finally {
            releaseTempTypedValue(value);
        }
    }
    public float getFloat(int p0) {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(p0, value, true);
            if (value.type == TypedValue.TYPE_FLOAT) {
                return value.getFloat();
            }
            throw notValid(p0, value);
        } finally {
            releaseTempTypedValue(value);
        }
    }
    public android.graphics.Typeface getFont(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(p0, value, true);
            android.graphics.Typeface t = getFont(value, p0);
            if (t != null) {
                return t;
            }
        } finally {
            releaseTempTypedValue(value);
        }
        throw new NotFoundException("Font resource ID #0x" + Integer.toHexString(p0)
                + " could not be retrieved.");
    }
    public float getFraction(int p0, int p1, int p2) {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(p0, value, true);
            if (value.type == TypedValue.TYPE_FRACTION) {
                return TypedValue.complexToFraction(value.data, p1, p2);
            }
            throw notValid(p0, value);
        } finally {
            releaseTempTypedValue(value);
        }
    }
    public int getIdentifier(String p0, String p1, String p2) {
        if (p0 == null) {
            throw new NullPointerException("name is null");
        }
        try {
            return Integer.parseInt(p0);
        } catch (Exception e) {
            // Ignore
        }
        // [@][package:][type/]entry, defaults from the arguments (AOSP ExtractResourceName).
        String name = p0.startsWith("@") ? p0.substring(1) : p0;
        String pkg = p2;
        String type = p1;
        int colon = name.indexOf(':');
        if (colon >= 0) {
            pkg = name.substring(0, colon);
            name = name.substring(colon + 1);
        }
        int slash = name.indexOf('/');
        if (slash >= 0) {
            type = name.substring(0, slash);
            name = name.substring(slash + 1);
        }
        if (pkg == null || pkg.isEmpty() || type == null || type.isEmpty()) {
            return 0;
        }
        return mAssets.getResourceIdentifier(pkg + ":" + type + "/" + name);
    }
    public int[] getIntArray(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedArray a = obtainTypedArray(p0);
        try {
            final int[] out = new int[a.length()];
            for (int i = 0; i < out.length; i++) {
                final int type = a.getType(i);
                out[i] = type >= TypedValue.TYPE_FIRST_INT && type <= TypedValue.TYPE_LAST_INT
                        ? a.mData[i * TypedArray.STYLE_NUM_ENTRIES + TypedArray.STYLE_DATA] : 0;
            }
            return out;
        } finally {
            a.recycle();
        }
    }
    public int getInteger(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            getValue(p0, value, true);
            if (value.type >= TypedValue.TYPE_FIRST_INT
                    && value.type <= TypedValue.TYPE_LAST_INT) {
                return value.data;
            }
            throw notValid(p0, value);
        } finally {
            releaseTempTypedValue(value);
        }
    }
    public android.content.res.XmlResourceParser getLayout(int p0) throws android.content.res.Resources.NotFoundException {
        return loadXmlResourceParser(p0, "layout");
    }
    @Deprecated public android.graphics.Movie getMovie(int p0) throws android.content.res.Resources.NotFoundException {
        // AOSP: the raw resource, decoded by Movie.
        final java.io.InputStream is = openRawResource(p0);
        final android.graphics.Movie movie = android.graphics.Movie.decodeStream(is);
        try {
            is.close();
        } catch (java.io.IOException e) {
            // Ignored, as AOSP does.
        }
        return movie;
    }
    public String getQuantityString(int id, int quantity, java.lang.Object... formatArgs) throws android.content.res.Resources.NotFoundException {
        final String raw = getQuantityText(id, quantity).toString();
        return String.format(configLocale(), raw, formatArgs);
    }
    public String getQuantityString(int id, int quantity) throws android.content.res.Resources.NotFoundException {
        return getQuantityText(id, quantity).toString();
    }
    /**
     * The plurals item for {@code quantity}'s category in the configuration's language
     * ({@link droiduin.res.PluralRules}), falling back to {@code other} (AOSP ResourcesImpl).
     */
    public CharSequence getQuantityText(int id, int quantity) throws android.content.res.Resources.NotFoundException {
        final int category = droiduin.res.PluralRules.select(configLocale(), quantity);
        CharSequence res = getBagText(id, category);
        if (res == null && category != droiduin.res.PluralRules.OTHER) {
            res = getBagText(id, droiduin.res.PluralRules.OTHER);
        }
        if (res != null) {
            return res;
        }
        throw new NotFoundException("Plural resource ID #0x" + Integer.toHexString(id)
                + " quantity=" + quantity + " item=" + droiduin.res.PluralRules.name(category));
    }

    /** Item {@code key} of bag {@code id} as text, or null. */
    private CharSequence getBagText(int id, int key) {
        final TypedValue value = obtainTempTypedValue();
        try {
            if (mAssets.getResourceBagValue(id, key, value)) {
                return value.type == TypedValue.TYPE_STRING ? value.string
                        : value.coerceToString();
            }
            return null;
        } finally {
            releaseTempTypedValue(value);
        }
    }

    private java.util.Locale configLocale() {
        final java.util.Locale locale = mConfiguration.locale;
        return locale != null ? locale : java.util.Locale.getDefault();
    }
    public String getResourceEntryName(int p0) throws android.content.res.Resources.NotFoundException {
        String str = mAssets.getResourceName(p0, 3);
        if (str != null) return str;
        throw new NotFoundException("Unable to find resource ID #0x" + Integer.toHexString(p0));
    }
    public String getResourceName(int p0) throws android.content.res.Resources.NotFoundException {
        String str = mAssets.getResourceName(p0, 0);
        if (str != null) return str;
        throw new NotFoundException("Unable to find resource ID #0x" + Integer.toHexString(p0));
    }
    public String getResourcePackageName(int p0) throws android.content.res.Resources.NotFoundException {
        String str = mAssets.getResourceName(p0, 1);
        if (str != null) return str;
        throw new NotFoundException("Unable to find resource ID #0x" + Integer.toHexString(p0));
    }
    public String getResourceTypeName(int p0) throws android.content.res.Resources.NotFoundException {
        String str = mAssets.getResourceName(p0, 2);
        if (str != null) return str;
        throw new NotFoundException("Unable to find resource ID #0x" + Integer.toHexString(p0));
    }
    public String getString(int p0) throws android.content.res.Resources.NotFoundException {
        return getText(p0).toString();
    }
    public String getString(int p0, java.lang.Object... p1) throws android.content.res.Resources.NotFoundException {
        final String raw = getString(p0);
        return String.format(configLocale(), raw, p1);
    }
    public String[] getStringArray(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedArray a = obtainTypedArray(p0);
        try {
            final String[] out = new String[a.length()];
            for (int i = 0; i < out.length; i++) {
                out[i] = a.getType(i) == TypedValue.TYPE_STRING ? a.getString(i) : null;
            }
            return out;
        } finally {
            a.recycle();
        }
    }
    public static android.content.res.Resources getSystem() {
        synchronized (Resources.class) {
            if (sSystem == null) {
                if (sSystemLoader == null) {
                    throw new IllegalStateException("no system resources: no app is running");
                }
                sSystem = sSystemLoader.get();
            }
            return sSystem;
        }
    }

    private static Resources sSystem;
    private static java.util.function.Supplier<Resources> sSystemLoader;

    /**
     * AOSP's hidden method (without its CompatibilityInfo): the system Resources, when loaded,
     * take the new global configuration and display metrics. ResourcesManager calls it with
     * every configuration it applies, so {@link #getSystem} follows the display's density,
     * as apps sizing bitmaps from it rely on.
     */
    @droiduin.Internal
    public static void updateSystemConfiguration(Configuration config,
            android.util.DisplayMetrics metrics) {
        final Resources system;
        synchronized (Resources.class) {
            system = sSystem;
        }
        if (system != null) {
            system.updateConfiguration(config, metrics);
        }
    }

    /** How {@link #getSystem} loads the framework-only resources on first use. */
    @droiduin.Internal
    public static void setSystemLoader(java.util.function.Supplier<Resources> loader) {
        synchronized (Resources.class) {
            sSystemLoader = loader;
            sSystem = null;
        }
    }
    public CharSequence getText(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            if (mAssets.getResourceValue(p0, value, true)) {
                CharSequence res = value.type == TypedValue.TYPE_STRING
                        ? value.string : value.coerceToString();
                if (res != null) {
                    return res;
                }
            }
        } finally {
            releaseTempTypedValue(value);
        }
        throw new NotFoundException("String resource ID #0x" + Integer.toHexString(p0));
    }
    public CharSequence getText(int p0, CharSequence p1) {
        final TypedValue value = obtainTempTypedValue();
        try {
            if (p0 != 0 && mAssets.getResourceValue(p0, value, true)) {
                CharSequence res = value.type == TypedValue.TYPE_STRING
                        ? value.string : value.coerceToString();
                if (res != null) {
                    return res;
                }
            }
        } finally {
            releaseTempTypedValue(value);
        }
        return p1;
    }
    public CharSequence[] getTextArray(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedArray a = obtainTypedArray(p0);
        try {
            final CharSequence[] out = new CharSequence[a.length()];
            for (int i = 0; i < out.length; i++) {
                out[i] = a.getType(i) == TypedValue.TYPE_STRING ? a.getText(i) : null;
            }
            return out;
        } finally {
            a.recycle();
        }
    }
    public void getValue(int p0, android.util.TypedValue p1, boolean p2) throws android.content.res.Resources.NotFoundException {
        if (!mAssets.getResourceValue(p0, p1, p2)) {
            throw new NotFoundException("Resource ID #0x" + Integer.toHexString(p0));
        }
    }
    public void getValue(String p0, android.util.TypedValue p1, boolean p2) throws android.content.res.Resources.NotFoundException {
        int id = getIdentifier(p0, "string", null);
        if (id != 0) {
            getValue(id, p1, p2);
            return;
        }
        throw new NotFoundException("String resource name " + p0);
    }
    public void getValueForDensity(int p0, int p1, android.util.TypedValue p2, boolean p3) throws android.content.res.Resources.NotFoundException {
        // As AOSP ResourcesImpl: the variant a screen of density p1 would pick.
        if (!mAssets.getResourceValue(p0, p1, p2, p3)) {
            throw new NotFoundException("Resource ID #0x" + Integer.toHexString(p0));
        }
    }
    public android.content.res.XmlResourceParser getXml(int p0) throws android.content.res.Resources.NotFoundException {
        return loadXmlResourceParser(p0, "xml");
    }
    public final android.content.res.Resources.Theme newTheme() {
        return new Theme();
    }
    public android.content.res.TypedArray obtainAttributes(android.util.AttributeSet p0, int[] p1) {
        final int len = p1.length;
        final TypedArray array = TypedArray.obtain(this, len);
        final XmlBlock.Parser parser = (XmlBlock.Parser) p0;
        mAssets.retrieveAttributes(parser, p1, array.mData, array.mIndices);
        array.mXml = parser;
        return array;
    }
    public android.content.res.TypedArray obtainTypedArray(int p0) throws android.content.res.Resources.NotFoundException {
        final int[] rows = mAssets.getResourceArray(p0);
        if (rows == null) {
            throw new NotFoundException("Array resource ID #0x" + Integer.toHexString(p0));
        }
        final TypedArray array = TypedArray.obtain(this, rows.length / TypedArray.STYLE_NUM_ENTRIES);
        System.arraycopy(rows, 0, array.mData, 0, rows.length);
        array.mIndices[0] = 0;
        return array;
    }
    public java.io.InputStream openRawResource(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            return openRawResource(p0, value);
        } finally {
            releaseTempTypedValue(value);
        }
    }
    public java.io.InputStream openRawResource(int p0, android.util.TypedValue p1) throws android.content.res.Resources.NotFoundException {
        String file = rawFile(p0, p1);
        try {
            return mAssets.openNonAsset(p1.assetCookie, file);
        } catch (java.io.IOException e) {
            throw new NotFoundException("File " + file + " from resource ID #0x"
                    + Integer.toHexString(p0), e);
        }
    }
    public android.content.res.AssetFileDescriptor openRawResourceFd(int p0) throws android.content.res.Resources.NotFoundException {
        final TypedValue value = obtainTempTypedValue();
        try {
            String file = rawFile(p0, value);
            try {
                return mAssets.openNonAssetFd(value.assetCookie, file);
            } catch (java.io.IOException e) {
                throw new NotFoundException("File " + file + " from resource ID #0x"
                        + Integer.toHexString(p0), e);
            }
        } finally {
            releaseTempTypedValue(value);
        }
    }

    /** The APK path of file resource {@code id}, with its value in {@code value}. */
    private String rawFile(int id, TypedValue value) throws NotFoundException {
        getValue(id, value, true);
        if (value.type != TypedValue.TYPE_STRING || value.string == null) {
            throw notValid(id, value);
        }
        return value.string.toString();
    }
    /**
     * AOSP's {@code <extra android:name android:value>} parsing: a string, boolean, integer
     * (or color) or float value into the bundle under its name.
     */
    public void parseBundleExtra(String p0, android.util.AttributeSet p1, android.os.Bundle p2) throws org.xmlpull.v1.XmlPullParserException {
        // com.android.internal.R.styleable.Extra: name, value (ascending ids).
        TypedArray sa = obtainAttributes(p1, new int[] {android.R.attr.name, android.R.attr.value});
        try {
            String name = sa.getString(0);
            if (name == null) {
                throw new org.xmlpull.v1.XmlPullParserException("<" + p0
                        + "> requires an android:name attribute at "
                        + p1.getPositionDescription());
            }
            TypedValue v = sa.peekValue(1);
            if (v == null) {
                throw new org.xmlpull.v1.XmlPullParserException("<" + p0
                        + "> requires an android:value or android:resource attribute at "
                        + p1.getPositionDescription());
            }
            if (v.type == TypedValue.TYPE_STRING) {
                p2.putCharSequence(name, v.coerceToString());
            } else if (v.type == TypedValue.TYPE_INT_BOOLEAN) {
                p2.putBoolean(name, v.data != 0);
            } else if (v.type >= TypedValue.TYPE_FIRST_INT && v.type <= TypedValue.TYPE_LAST_INT) {
                p2.putInt(name, v.data);
            } else if (v.type == TypedValue.TYPE_FLOAT) {
                p2.putFloat(name, v.getFloat());
            } else {
                throw new org.xmlpull.v1.XmlPullParserException("<" + p0
                        + "> only supports string, integer, float, color, and boolean at "
                        + p1.getPositionDescription());
            }
        } finally {
            sa.recycle();
        }
    }
    public void parseBundleExtras(android.content.res.XmlResourceParser p0, android.os.Bundle p1) throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        // AOSP: every <extra> child of the current tag, other children skipped.
        int outerDepth = p0.getDepth();
        int type;
        while ((type = p0.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT
                && (type != org.xmlpull.v1.XmlPullParser.END_TAG || p0.getDepth() > outerDepth)) {
            if (type != org.xmlpull.v1.XmlPullParser.START_TAG) {
                continue;
            }
            if (p0.getName().equals("extra")) {
                parseBundleExtra("extra", p0, p1);
            }
            int depth = p0.getDepth();
            while ((type = p0.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT
                    && (type != org.xmlpull.v1.XmlPullParser.END_TAG || p0.getDepth() > depth)) {
                // skip the tag's content
            }
        }
    }
    public static void registerResourcePaths(String p0, android.content.pm.ApplicationInfo p1) {
        throw new droiduin.NotImplemented("android.content.res.Resources#registerResourcePaths(java.lang.String,android.content.pm.ApplicationInfo)");
    }
    public void removeLoaders(android.content.res.loader.ResourcesLoader... p0) {
        synchronized (mLoaderLock) {
            java.util.List<android.content.res.loader.ResourcesLoader> old = mAssets.getLoaders();
            java.util.ArrayList<android.content.res.loader.ResourcesLoader> next =
                    new java.util.ArrayList<>(old);
            java.util.List<android.content.res.loader.ResourcesLoader> removed =
                    java.util.Arrays.asList(p0);
            next.removeAll(removed);
            if (next.size() == old.size()) {
                return;
            }
            loadersChanged(next);
            for (android.content.res.loader.ResourcesLoader loader : p0) {
                if (old.contains(loader)) {
                    loader.unregisterOnProvidersChangedCallback(this);
                }
            }
        }
    }
    @Deprecated public void updateConfiguration(android.content.res.Configuration p0, android.util.DisplayMetrics p1) {
        applyConfiguration(p0, p1);
    }

    /**
     * AOSP's hidden accessor: the loader of app drawable classes named in drawable XML; null
     * when the app hasn't set one (the app's own loader is used then).
     */
    @droiduin.Internal
    public ClassLoader getClassLoader() {
        return mClassLoader;
    }

    /**
     * As AOSP ResourcesImpl.updateConfiguration: {@code p0}'s defined fields are merged in
     * ({@code updateFrom}), so a partial configuration (an app's {@code new Configuration()}
     * with only a locale) keeps night mode, font scale and the screen's fields. Of several
     * locales, resources use the first one the app has resources for (English counting as
     * supported), which then heads the configuration's list.
     */
    private void applyConfiguration(Configuration p0, android.util.DisplayMetrics p1) {
        synchronized (mLock) {
            if (p0 != null) {
                mConfiguration.updateFrom(p0);
                if (mConfiguration.getLocales().isEmpty()) {
                    mConfiguration.setLocales(android.os.LocaleList.getDefault());
                }
            }
            android.os.LocaleList locales = mConfiguration.getLocales();
            if (!locales.equals(mSelectedFor)) {
                mSelectedLocale = selectLocale(locales);
                mSelectedFor = mConfiguration.getLocales();
            }
            if (p1 != null) {
                mMetrics.setTo(p1);
            }
            if (mConfiguration.densityDpi != Configuration.DENSITY_DPI_UNDEFINED) {
                mMetrics.densityDpi = mConfiguration.densityDpi;
                mMetrics.density = mConfiguration.densityDpi * DisplayMetrics.DENSITY_DEFAULT_SCALE;
            }
            mMetrics.scaledDensity = mMetrics.density
                    * (mConfiguration.fontScale != 0 ? mConfiguration.fontScale : 1.0f);
            mMetrics.fontScaleConverter =
                    FontScaleConverterFactory.forScale(mConfiguration.fontScale);
            mAssets.setConfiguration(mConfiguration, mMetrics, mSelectedLocale);
            android.graphics.Bitmap.setDefaultDensity(mMetrics.densityDpi);
            synchronized (mDrawableCache) {
                mDrawableCache.clear();
            }
        }
    }
    /**
     * The theme a context without one uses (AOSP's hidden method): {@code curTheme} when set,
     * else Android's default for {@code targetSdkVersion}.
     */
    @droiduin.Internal
    public static int selectDefaultTheme(int curTheme, int targetSdkVersion) {
        return selectSystemTheme(curTheme, targetSdkVersion,
                android.R.style.Theme,
                android.R.style.Theme_Holo,
                android.R.style.Theme_DeviceDefault,
                android.R.style.Theme_DeviceDefault_Light_DarkActionBar);
    }

    /** AOSP's hidden method: {@code curTheme}, else the theme for the targetSdk's era. */
    @droiduin.Internal
    public static int selectSystemTheme(int curTheme, int targetSdkVersion, int orig, int holo,
            int dark, int deviceDefault) {
        if (curTheme != ID_NULL) {
            return curTheme;
        }
        if (targetSdkVersion < android.os.Build.VERSION_CODES.HONEYCOMB) {
            return orig;
        }
        if (targetSdkVersion < android.os.Build.VERSION_CODES.ICE_CREAM_SANDWICH) {
            return holo;
        }
        if (targetSdkVersion < android.os.Build.VERSION_CODES.N) {
            return dark;
        }
        return deviceDefault;
    }

    /** The locale list {@link #mSelectedLocale} was picked from (after the pick). */
    private android.os.LocaleList mSelectedFor;
    /** The language tag resources are matched against ({@link #selectLocale}). */
    private String mSelectedLocale;

    /**
     * As AOSP ResourcesImpl.updateConfiguration: the tag of the first of {@code locales} the
     * app's resources (else framework-res's) support, English counting as supported; with one
     * locale, that one. Moves the pick to the head of the configuration's locales.
     */
    private String selectLocale(android.os.LocaleList locales) {
        if (locales.size() > 1) {
            String[] availableLocales = mAssets.getNonSystemLocales();
            if (android.os.LocaleList.isPseudoLocalesOnly(availableLocales)) {
                // No app defined locales, so grab the system locales.
                availableLocales = mAssets.getLocales();
                if (android.os.LocaleList.isPseudoLocalesOnly(availableLocales)) {
                    availableLocales = null;
                }
            }
            if (availableLocales != null) {
                final java.util.Locale bestLocale =
                        locales.getFirstMatchWithEnglishSupported(availableLocales);
                if (bestLocale != null) {
                    if (!bestLocale.equals(locales.get(0))) {
                        mConfiguration.setLocales(new android.os.LocaleList(bestLocale, locales));
                    }
                    return adjustLanguageTag(bestLocale.toLanguageTag());
                }
            }
        }
        return adjustLanguageTag(locales.get(0).toLanguageTag());
    }

    /**
     * {@code Locale.toLanguageTag} will transform the obsolete (and deprecated)
     * language codes "in", "ji" and "iw" to "id", "yi" and "he" respectively.
     *
     * All released versions of android prior to "L" used the deprecated language
     * tags, so we will need to support them for backwards compatibility.
     *
     * Note that this conversion needs to take place *after* the call to
     * {@code toLanguageTag} because that will convert all the deprecated codes to
     * the new ones, even if they're set manually.
     */
    // From AOSP frameworks/base/core/java/android/content/res/ResourcesImpl.java
    static String adjustLanguageTag(String languageTag) {
        final int separator = languageTag.indexOf('-');
        final String language;
        final String remainder;

        if (separator == -1) {
            language = languageTag;
            remainder = "";
        } else {
            language = languageTag.substring(0, separator);
            remainder = languageTag.substring(separator);
        }

        // No need to convert to lower cases because the language in the return value of
        // Locale.toLanguageTag has been lower-cased.
        final String adjustedLanguage;
        switch(language) {
            case "id":
                adjustedLanguage = "in";
                break;
            case "yi":
                adjustedLanguage = "ji";
                break;
            case "he":
                adjustedLanguage = "iw";
                break;
            default:
                adjustedLanguage = language;
                break;
        }
        return adjustedLanguage + remainder;
    }

    public static class NotFoundException extends java.lang.RuntimeException {
        public NotFoundException() {
        }
        public NotFoundException(String name) {
            super(name);
        }
        public NotFoundException(String name, Exception cause) {
            super(name, cause);
        }
    }
    public final class Theme {
        /** Native theme handle. */
        private long mTheme;
        private final Object mLock = new Object();
        /** Applied styles as [resId, force] pairs, for toString and equality. */
        private int[] mStyles = new int[0];
        /** Drawable cache key: the applied styles, null until computed. */
        private String mKey;

        Theme() {
            mTheme = mAssets.newTheme();
        }

        public void applyStyle(int p0, boolean p1) {
            synchronized (mLock) {
                AssetManager.nativeThemeApplyStyle(mTheme, p0, p1);
                int n = mStyles.length;
                mStyles = java.util.Arrays.copyOf(mStyles, n + 2);
                mStyles[n] = p0;
                mStyles[n + 1] = p1 ? 1 : 0;
                mKey = null;
            }
        }
        public void dump(int p0, String p1, String p2) {
            throw new droiduin.NotImplemented("android.content.res.Resources.Theme#dump(int,java.lang.String,java.lang.String)");
        }
        public int[] getAttributeResolutionStack(int p0, int p1, int p2) {
            throw new droiduin.NotImplemented("android.content.res.Resources.Theme#getAttributeResolutionStack(int,int,int)");
        }
        public int getChangingConfigurations() {
            synchronized (mLock) {
                return AssetManager.configNativeToJava(
                        AssetManager.nativeThemeGetChangingConfigurations(mTheme));
            }
        }
        public android.graphics.drawable.Drawable getDrawable(int p0) throws android.content.res.Resources.NotFoundException {
            return Resources.this.getDrawable(p0, this);
        }
        public int getExplicitStyle(android.util.AttributeSet set) {
            if (set == null) {
                return ID_NULL;
            }
            int styleAttr = set.getStyleAttribute();
            if (styleAttr == ID_NULL) {
                return ID_NULL;
            }
            String styleAttrType = getResources().getResourceTypeName(styleAttr);
            if ("attr".equals(styleAttrType)) {
                TypedValue explicitStyle = new TypedValue();
                boolean resolved = resolveAttribute(styleAttr, explicitStyle, true);
                if (resolved) {
                    return explicitStyle.resourceId;
                }
            } else if ("style".equals(styleAttrType)) {
                return styleAttr;
            }
            return ID_NULL;
        }
        public android.content.res.Resources getResources() {
            return Resources.this;
        }
        public android.content.res.TypedArray obtainStyledAttributes(int[] p0) {
            return obtainStyledAttributes(null, p0, 0, 0);
        }
        public android.content.res.TypedArray obtainStyledAttributes(int p0, int[] p1) throws android.content.res.Resources.NotFoundException {
            return obtainStyledAttributes(null, p1, 0, p0);
        }
        public android.content.res.TypedArray obtainStyledAttributes(android.util.AttributeSet set, int[] attrs, int defStyleAttr, int defStyleRes) {
            synchronized (mLock) {
                final int len = attrs.length;
                final TypedArray array = TypedArray.obtain(Resources.this, len);
                // Like AOSP, only compiled XML attribute sets are accepted.
                final XmlBlock.Parser parser = (XmlBlock.Parser) set;
                mAssets.applyStyle(mTheme, defStyleAttr, defStyleRes, parser, attrs,
                        array.mData, array.mIndices);
                array.mTheme = this;
                array.mXml = parser;
                return array;
            }
        }
        public void rebase() {
            // Native themes replay their styles after a configuration change on their own.
        }
        /**
         * AOSP's hidden method: {@code attrs} with values from this theme for the attribute
         * ids in {@code values} (0 entries stay undefined).
         */
        @droiduin.Internal
        public TypedArray resolveAttributes(int[] values, int[] attrs) {
            synchronized (mLock) {
                final int len = attrs.length;
                if (values == null || len != values.length) {
                    throw new IllegalArgumentException(
                            "Base attribute values must the same length as attrs");
                }
                final TypedArray array = TypedArray.obtain(Resources.this, len);
                mAssets.resolveThemeAttrs(mTheme, values, attrs, array.mData, array.mIndices);
                array.mTheme = this;
                array.mXml = null;
                return array;
            }
        }
        public boolean resolveAttribute(int p0, android.util.TypedValue p1, boolean p2) {
            synchronized (mLock) {
                return mAssets.getThemeValue(mTheme, p0, p1, p2);
            }
        }
        public void setTo(android.content.res.Resources.Theme other) {
            synchronized (mLock) {
                synchronized (other.mLock) {
                    AssetManager.nativeThemeCopy(mTheme, other.mTheme);
                    mStyles = other.mStyles.clone();
                    mKey = null;
                }
            }
        }

        /** Themes with the same applied styles share cached drawables (AOSP ThemeKey). */
        String key() {
            synchronized (mLock) {
                String k = mKey;
                if (k == null) {
                    k = mKey = toString();
                }
                return k;
            }
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder("Theme{");
            for (int i = 0; i < mStyles.length; i += 2) {
                if (i > 0) sb.append(", ");
                sb.append("0x").append(Integer.toHexString(mStyles[i]));
                if (mStyles[i + 1] != 0) sb.append('!');
            }
            return sb.append('}').toString();
        }

        @SuppressWarnings("deprecation")
        @Override
        protected void finalize() throws Throwable {
            try {
                if (mTheme != 0) {
                    AssetManager.nativeThemeDestroy(mTheme);
                    mTheme = 0;
                }
            } finally {
                super.finalize();
            }
        }
    }
}
