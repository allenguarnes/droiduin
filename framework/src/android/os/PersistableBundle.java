package android.os;

/**
 * A {@link BaseBundle} limited to persistable values (primitives, strings, their arrays and
 * nested PersistableBundles). Streams use a Parcel image of the bundle, not Android's XML:
 * Droiduin only reads back what it wrote itself.
 */
public final class PersistableBundle extends android.os.BaseBundle implements java.lang.Cloneable, android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.PersistableBundle> CREATOR =
            new Parcelable.Creator<PersistableBundle>() {
                @Override
                public PersistableBundle createFromParcel(Parcel in) {
                    return in.readPersistableBundle();
                }

                @Override
                public PersistableBundle[] newArray(int size) {
                    return new PersistableBundle[size];
                }
            };
    public static final android.os.PersistableBundle EMPTY = new PersistableBundle();
    public PersistableBundle() {
        super();
    }
    public PersistableBundle(int p0) {
        super(p0);
    }
    public PersistableBundle(android.os.PersistableBundle p0) {
        super(p0);
    }
    public Object clone() {
        return new PersistableBundle(this);
    }
    public android.os.PersistableBundle deepCopy() {
        PersistableBundle b = new PersistableBundle(mMap.size());
        for (java.util.Map.Entry<String, Object> e : mMap.entrySet()) {
            Object v = e.getValue();
            if (v instanceof PersistableBundle) {
                v = ((PersistableBundle) v).deepCopy();
            } else if (v instanceof int[]) {
                v = ((int[]) v).clone();
            } else if (v instanceof long[]) {
                v = ((long[]) v).clone();
            } else if (v instanceof double[]) {
                v = ((double[]) v).clone();
            } else if (v instanceof boolean[]) {
                v = ((boolean[]) v).clone();
            } else if (v instanceof String[]) {
                v = ((String[]) v).clone();
            }
            b.mMap.put(e.getKey(), v);
        }
        return b;
    }
    public int describeContents() {
        return 0;
    }
    public android.os.PersistableBundle getPersistableBundle(String p0) {
        return typed(p0, PersistableBundle.class);
    }
    public void putPersistableBundle(String p0, android.os.PersistableBundle p1) {
        mMap.put(p0, p1);
    }
    public static android.os.PersistableBundle readFromStream(java.io.InputStream p0) throws java.io.IOException {
        byte[] data = p0.readAllBytes();
        Parcel p = Parcel.obtain();
        try {
            p.unmarshall(data, 0, data.length);
            PersistableBundle b = p.readPersistableBundle();
            if (b == null) {
                throw new java.io.IOException("not a PersistableBundle stream");
            }
            return b;
        } catch (RuntimeException e) {
            throw new java.io.IOException(e);
        } finally {
            p.recycle();
        }
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        writeToParcelInner(p0);
    }
    public void writeToStream(java.io.OutputStream p0) throws java.io.IOException {
        Parcel p = Parcel.obtain();
        try {
            writeToParcel(p, 0);
            p0.write(p.marshall());
        } finally {
            p.recycle();
        }
    }
}
