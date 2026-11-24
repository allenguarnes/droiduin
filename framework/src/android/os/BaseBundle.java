package android.os;

/**
 * Key/value store shared by {@link Bundle} and {@link PersistableBundle}, kept as a plain
 * insertion-ordered map: Droiduin never parcels across processes, so values are unparceled
 * eagerly (no lazy values). Typed getters return the default when the key is missing or holds another
 * type (logging the mismatch, as Android does).
 */
public class BaseBundle {
    final java.util.LinkedHashMap<String, Object> mMap;

    BaseBundle() {
        this(0);
    }

    BaseBundle(int capacity) {
        mMap = new java.util.LinkedHashMap<>(Math.max(capacity, 4));
    }

    BaseBundle(BaseBundle b) {
        mMap = new java.util.LinkedHashMap<>(b.mMap);
    }

    /** Writes the length-prefixed map body (Android's Bundle wire layout). */
    final void writeToParcelInner(Parcel parcel) {
        parcel.writeBundleMap(mMap);
    }

    /** Replaces the map with the body {@link #writeToParcelInner} wrote, after its length. */
    final void readMapBody(Parcel parcel, int length, ClassLoader loader) {
        mMap.clear();
        parcel.readBundleMap(mMap, length, loader);
    }

    /** Puts a value of any supported type (AOSP's hidden {@code putObject}). */
    @droiduin.Internal
    public void putObject(String key, Object value) {
        mMap.put(key, value);
    }

    /** The value of {@code key} if it is a {@code c}, else null. */
    final <T> T typed(String key, Class<T> c) {
        Object o = mMap.get(key);
        if (o == null || c.isInstance(o)) {
            return c.cast(o);
        }
        android.util.Log.w("Bundle", "Key " + key + " expected " + c.getName() + " but value was a "
                + o.getClass().getName() + ".  The default value was returned.");
        return null;
    }
    public void clear() {
        mMap.clear();
    }
    public boolean containsKey(String p0) {
        return mMap.containsKey(p0);
    }
    @Deprecated public Object get(String p0) {
        return mMap.get(p0);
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
        return mMap.isEmpty();
    }
    public java.util.Set<java.lang.String> keySet() {
        return mMap.keySet();
    }
    public void putAll(android.os.PersistableBundle p0) {
        mMap.putAll(p0.mMap);
    }
    public void putBoolean(String p0, boolean p1) {
        mMap.put(p0, p1);
    }
    public void putBooleanArray(String p0, boolean[] p1) {
        mMap.put(p0, p1);
    }
    public void putDouble(String p0, double p1) {
        mMap.put(p0, p1);
    }
    public void putDoubleArray(String p0, double[] p1) {
        mMap.put(p0, p1);
    }
    public void putInt(String p0, int p1) {
        mMap.put(p0, p1);
    }
    public void putIntArray(String p0, int[] p1) {
        mMap.put(p0, p1);
    }
    public void putLong(String p0, long p1) {
        mMap.put(p0, p1);
    }
    public void putLongArray(String p0, long[] p1) {
        mMap.put(p0, p1);
    }
    public void putString(String p0, String p1) {
        mMap.put(p0, p1);
    }
    public void putStringArray(String p0, String[] p1) {
        mMap.put(p0, p1);
    }
    public void remove(String p0) {
        mMap.remove(p0);
    }
    public int size() {
        return mMap.size();
    }
}
