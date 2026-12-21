package android.os;

/**
 * Key/value store shared by {@link Bundle} and {@link PersistableBundle}, kept as an
 * insertion-ordered map. A Bundle read from a Parcel stays parcelled, as on Android: it keeps
 * a copy of its bytes and unparcels them on first use, with the class loader set by then
 * ({@link Bundle#setClassLoader}), since apps set their loader after {@code createFromParcel}.
 * Typed getters return the default when the key is missing or holds another type (logging
 * the mismatch, as Android does).
 */
public class BaseBundle {
    final android.util.ArrayMap<String, Object> mMap;
    /** The loader values are unparcelled with; null for the app's (context) loader. */
    ClassLoader mClassLoader;
    /**
     * The body not yet unparcelled (after its magic), a Parcel of its own that nothing
     * recycles; null once unparcelled. Never changed, only read under its own lock.
     */
    volatile Parcel mParcelledData;
    /**
     * The reading thread's context loader, for unparcelling without {@link #mClassLoader}:
     * the loader an eager read would have used.
     */
    private ClassLoader mReadLoader;

    BaseBundle() {
        this(0);
    }

    BaseBundle(int capacity) {
        mMap = new android.util.ArrayMap<>(capacity);
    }

    BaseBundle(BaseBundle b) {
        synchronized (b) {
            mClassLoader = b.mClassLoader;
            mReadLoader = b.mReadLoader;
            mParcelledData = b.mParcelledData;
            mMap = mParcelledData != null ? new android.util.ArrayMap<>()
                    : new android.util.ArrayMap<>(b.mMap);
        }
    }

    /** The map, unparcelled first if still parcelled. */
    final android.util.ArrayMap<String, Object> map() {
        if (mParcelledData != null) {
            unparcel();
        }
        return mMap;
    }

    /**
     * Unparcels the values with the current loader. On failure (a class the loader can't
     * find) the bundle stays parcelled, so a later call with the right loader succeeds.
     */
    final synchronized void unparcel() {
        Parcel p = mParcelledData;
        if (p == null) {
            return;
        }
        android.util.ArrayMap<String, Object> values = new android.util.ArrayMap<>();
        synchronized (p) {
            p.setDataPosition(0);
            p.readBundleEntries(values, mClassLoader != null ? mClassLoader : mReadLoader);
        }
        mMap.clear();
        mMap.putAll(values);
        mParcelledData = null;
    }

    /** Writes the length-prefixed map body (Android's Bundle wire layout). */
    final void writeToParcelInner(Parcel parcel) {
        Parcel p = mParcelledData;
        if (p != null && parcel.writeBundleImage(p)) {
            return;
        }
        parcel.writeBundleMap(map());
    }

    /** Replaces the map with the body {@link #writeToParcelInner} wrote, after its length. */
    final void readMapBody(Parcel parcel, int length, ClassLoader loader) {
        mParcelledData = null;
        mMap.clear();
        parcel.readBundleMap(mMap, length, loader);
    }

    /**
     * Keeps the body {@link #writeToParcelInner} wrote, after its length, to unparcel on
     * first use; the source Parcel may be recycled or reused right away.
     */
    final synchronized void readParcelledBody(Parcel parcel, int length) {
        mMap.clear();
        mParcelledData = parcel.readBundleImage(length);
        mReadLoader = Thread.currentThread().getContextClassLoader();
    }

    /** Puts a value of any supported type (AOSP's hidden {@code putObject}). */
    @droiduin.Internal
    public void putObject(String key, Object value) {
        map().put(key, value);
    }

    /** The value of {@code key} if it is a {@code c}, else null. */
    final <T> T typed(String key, Class<T> c) {
        Object o = map().get(key);
        if (o == null || c.isInstance(o)) {
            return c.cast(o);
        }
        android.util.Log.w("Bundle", "Key " + key + " expected " + c.getName() + " but value was a "
                + o.getClass().getName() + ".  The default value was returned.");
        return null;
    }
    public void clear() {
        synchronized (this) {
            mParcelledData = null; // dropped unread, so a missing class can't fail it
        }
        mMap.clear();
    }
    public boolean containsKey(String p0) {
        return map().containsKey(p0);
    }
    @Deprecated public Object get(String p0) {
        return map().get(p0);
    }
    public boolean getBoolean(String p0) {
        Boolean v = typed(p0, Boolean.class);
        return v != null ? v : false;
    }
    public boolean getBoolean(String p0, boolean p1) {
        Boolean v = typed(p0, Boolean.class);
        return v != null ? v : p1;
    }
    public boolean[] getBooleanArray(String p0) {
        return typed(p0, boolean[].class);
    }
    public double getDouble(String p0) {
        Double v = typed(p0, Double.class);
        return v != null ? v : 0.0;
    }
    public double getDouble(String p0, double p1) {
        Double v = typed(p0, Double.class);
        return v != null ? v : p1;
    }
    public double[] getDoubleArray(String p0) {
        return typed(p0, double[].class);
    }
    public int getInt(String p0) {
        Integer v = typed(p0, Integer.class);
        return v != null ? v : 0;
    }
    public int getInt(String p0, int p1) {
        Integer v = typed(p0, Integer.class);
        return v != null ? v : p1;
    }
    public int[] getIntArray(String p0) {
        return typed(p0, int[].class);
    }
    public long getLong(String p0) {
        Long v = typed(p0, Long.class);
        return v != null ? v : 0L;
    }
    public long getLong(String p0, long p1) {
        Long v = typed(p0, Long.class);
        return v != null ? v : p1;
    }
    public long[] getLongArray(String p0) {
        return typed(p0, long[].class);
    }
    public String getString(String p0) {
        return typed(p0, String.class);
    }
    public String getString(String p0, String p1) {
        String v = typed(p0, String.class);
        return v != null ? v : p1;
    }
    public String[] getStringArray(String p0) {
        return typed(p0, String[].class);
    }
    public boolean isEmpty() {
        return map().isEmpty();
    }
    public java.util.Set<java.lang.String> keySet() {
        return map().keySet();
    }
    public void putAll(android.os.PersistableBundle p0) {
        map().putAll(p0.mMap);
    }
    public void putBoolean(String p0, boolean p1) {
        map().put(p0, p1);
    }
    public void putBooleanArray(String p0, boolean[] p1) {
        map().put(p0, p1);
    }
    public void putDouble(String p0, double p1) {
        map().put(p0, p1);
    }
    public void putDoubleArray(String p0, double[] p1) {
        map().put(p0, p1);
    }
    public void putInt(String p0, int p1) {
        map().put(p0, p1);
    }
    public void putIntArray(String p0, int[] p1) {
        map().put(p0, p1);
    }
    public void putLong(String p0, long p1) {
        map().put(p0, p1);
    }
    public void putLongArray(String p0, long[] p1) {
        map().put(p0, p1);
    }
    public void putString(String p0, String p1) {
        map().put(p0, p1);
    }
    public void putStringArray(String p0, String[] p1) {
        map().put(p0, p1);
    }
    public void remove(String p0) {
        map().remove(p0);
    }
    public int size() {
        return map().size();
    }
}
