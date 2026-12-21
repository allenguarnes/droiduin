package android.os;

/** A {@link BaseBundle} for any value type, parceled in Android's Bundle layout. */

public final class Bundle extends android.os.BaseBundle implements java.lang.Cloneable, android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.Bundle> CREATOR =
            new Parcelable.Creator<Bundle>() {
                @Override
                public Bundle createFromParcel(Parcel in) {
                    return in.readBundle();
                }

                @Override
                public Bundle[] newArray(int size) {
                    return new Bundle[size];
                }
            };
    public static final android.os.Bundle EMPTY = new Bundle();
    public Bundle() {
        super();
    }
    public Bundle(ClassLoader p0) {
        super();
        mClassLoader = p0;
    }
    public Bundle(int p0) {
        super(p0);
    }
    public Bundle(android.os.Bundle p0) {
        super(p0);
    }
    public Bundle(android.os.PersistableBundle p0) {
        super(p0);
    }
    public Object clone() {
        return new Bundle(this);
    }
    public android.os.Bundle deepCopy() {
        return new Bundle(this); // ponytail: shallow copy of nested Bundles/arrays
    }
    public int describeContents() {
        return 0;
    }
    public android.os.IBinder getBinder(String p0) {
        return typed(p0, android.os.IBinder.class);
    }
    public android.os.Bundle getBundle(String p0) {
        return typed(p0, android.os.Bundle.class);
    }
    public byte getByte(String p0) {
        Byte v = typed(p0, Byte.class);
        return v != null ? v : (byte) 0;
    }
    public Byte getByte(String p0, byte p1) {
        Byte v = typed(p0, Byte.class);
        return v != null ? v : p1;
    }
    public byte[] getByteArray(String p0) {
        return typed(p0, byte[].class);
    }
    public char getChar(String p0) {
        Character v = typed(p0, Character.class);
        return v != null ? v : '\0';
    }
    public char getChar(String p0, char p1) {
        Character v = typed(p0, Character.class);
        return v != null ? v : p1;
    }
    public char[] getCharArray(String p0) {
        return typed(p0, char[].class);
    }
    public CharSequence getCharSequence(String p0) {
        return typed(p0, CharSequence.class);
    }
    public CharSequence getCharSequence(String p0, CharSequence p1) {
        CharSequence v = typed(p0, CharSequence.class);
        return v != null ? v : p1;
    }
    public CharSequence[] getCharSequenceArray(String p0) {
        return typed(p0, CharSequence[].class);
    }
    public java.util.ArrayList<java.lang.CharSequence> getCharSequenceArrayList(String p0) {
        return (java.util.ArrayList<java.lang.CharSequence>) typed(p0, java.util.ArrayList.class);
    }
    public ClassLoader getClassLoader() {
        return mClassLoader;
    }
    public float getFloat(String p0) {
        Float v = typed(p0, Float.class);
        return v != null ? v : 0f;
    }
    public float getFloat(String p0, float p1) {
        Float v = typed(p0, Float.class);
        return v != null ? v : p1;
    }
    public float[] getFloatArray(String p0) {
        return typed(p0, float[].class);
    }
    public java.util.ArrayList<java.lang.Integer> getIntegerArrayList(String p0) {
        return (java.util.ArrayList<java.lang.Integer>) typed(p0, java.util.ArrayList.class);
    }
    @Deprecated public <T extends android.os.Parcelable> T getParcelable(String p0) {
        return (T) typed(p0, android.os.Parcelable.class);
    }
    public <T> T getParcelable(String p0, Class<T> p1) {
        return typed(p0, p1);
    }
    @Deprecated public android.os.Parcelable[] getParcelableArray(String p0) {
        return typed(p0, android.os.Parcelable[].class);
    }
    public <T> T[] getParcelableArray(String p0, Class<T> p1) {
        java.util.Objects.requireNonNull(p1);
        Object[] a = typed(p0, Object[].class);
        if (a == null || p1.isAssignableFrom(a.getClass().getComponentType())) {
            return (T[]) a;
        }
        // AOSP reads it as an array of the item class (a Parcelable[] from another process
        // as an Account[]); an item of another class is a type mismatch (null).
        T[] typedArray = (T[]) java.lang.reflect.Array.newInstance(p1, a.length);
        for (int i = 0; i < a.length; i++) {
            if (a[i] != null && !p1.isInstance(a[i])) {
                return null;
            }
            typedArray[i] = (T) a[i];
        }
        return typedArray;
    }
    @Deprecated public <T extends android.os.Parcelable> java.util.ArrayList<T> getParcelableArrayList(String p0) {
        return (java.util.ArrayList<T>) typed(p0, java.util.ArrayList.class);
    }
    public <T> java.util.ArrayList<T> getParcelableArrayList(String p0, Class<? extends T> p1) {
        return (java.util.ArrayList<T>) typed(p0, java.util.ArrayList.class);
    }
    @Deprecated public java.io.Serializable getSerializable(String p0) {
        return typed(p0, java.io.Serializable.class);
    }
    public <T extends java.io.Serializable> T getSerializable(String p0, Class<T> p1) {
        return typed(p0, p1);
    }
    public short getShort(String p0) {
        Short v = typed(p0, Short.class);
        return v != null ? v : (short) 0;
    }
    public short getShort(String p0, short p1) {
        Short v = typed(p0, Short.class);
        return v != null ? v : p1;
    }
    public short[] getShortArray(String p0) {
        return typed(p0, short[].class);
    }
    public android.util.Size getSize(String p0) {
        return typed(p0, android.util.Size.class);
    }
    public android.util.SizeF getSizeF(String p0) {
        return typed(p0, android.util.SizeF.class);
    }
    @Deprecated public <T extends android.os.Parcelable> android.util.SparseArray<T> getSparseParcelableArray(String p0) {
        return (android.util.SparseArray<T>) typed(p0, android.util.SparseArray.class);
    }
    public <T> android.util.SparseArray<T> getSparseParcelableArray(String p0, Class<? extends T> p1) {
        return (android.util.SparseArray<T>) typed(p0, android.util.SparseArray.class);
    }
    public java.util.ArrayList<java.lang.String> getStringArrayList(String p0) {
        return (java.util.ArrayList<java.lang.String>) typed(p0, java.util.ArrayList.class);
    }
    public boolean hasFileDescriptors() {
        Parcel p = mParcelledData;
        if (p != null) {
            return p.hasFileDescriptors();
        }
        for (Object v : map().values()) {
            if (hasFileDescriptors(v)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasFileDescriptors(Object v) {
        if (v instanceof ParcelFileDescriptor || v instanceof java.io.FileDescriptor) {
            return true;
        }
        if (v instanceof Bundle) {
            return ((Bundle) v).hasFileDescriptors();
        }
        if (v instanceof Parcelable) {
            return (((Parcelable) v).describeContents() & Parcelable.CONTENTS_FILE_DESCRIPTOR) != 0;
        }
        if (v instanceof Object[]) {
            for (Object o : (Object[]) v) {
                if (hasFileDescriptors(o)) {
                    return true;
                }
            }
        } else if (v instanceof java.util.List) {
            for (Object o : (java.util.List<?>) v) {
                if (hasFileDescriptors(o)) {
                    return true;
                }
            }
        } else if (v instanceof android.util.SparseArray) {
            android.util.SparseArray<?> a = (android.util.SparseArray<?>) v;
            for (int i = 0; i < a.size(); i++) {
                if (hasFileDescriptors(a.valueAt(i))) {
                    return true;
                }
            }
        }
        return false;
    }
    public void putAll(android.os.Bundle p0) {
        map().putAll(p0.map());
    }
    public void putBinder(String p0, android.os.IBinder p1) {
        map().put(p0, p1);
    }
    public void putBundle(String p0, android.os.Bundle p1) {
        map().put(p0, p1);
    }
    public void putByte(String p0, byte p1) {
        map().put(p0, p1);
    }
    public void putByteArray(String p0, byte[] p1) {
        map().put(p0, p1);
    }
    public void putChar(String p0, char p1) {
        map().put(p0, p1);
    }
    public void putCharArray(String p0, char[] p1) {
        map().put(p0, p1);
    }
    public void putCharSequence(String p0, CharSequence p1) {
        map().put(p0, p1);
    }
    public void putCharSequenceArray(String p0, CharSequence[] p1) {
        map().put(p0, p1);
    }
    public void putCharSequenceArrayList(String p0, java.util.ArrayList<java.lang.CharSequence> p1) {
        map().put(p0, p1);
    }
    public void putFloat(String p0, float p1) {
        map().put(p0, p1);
    }
    public void putFloatArray(String p0, float[] p1) {
        map().put(p0, p1);
    }
    public void putIntegerArrayList(String p0, java.util.ArrayList<java.lang.Integer> p1) {
        map().put(p0, p1);
    }
    public void putParcelable(String p0, android.os.Parcelable p1) {
        map().put(p0, p1);
    }
    public void putParcelableArray(String p0, android.os.Parcelable[] p1) {
        map().put(p0, p1);
    }
    public void putParcelableArrayList(String p0, java.util.ArrayList<? extends android.os.Parcelable> p1) {
        map().put(p0, p1);
    }
    public void putSerializable(String p0, java.io.Serializable p1) {
        map().put(p0, p1);
    }
    public void putShort(String p0, short p1) {
        map().put(p0, p1);
    }
    public void putShortArray(String p0, short[] p1) {
        map().put(p0, p1);
    }
    public void putSize(String p0, android.util.Size p1) {
        map().put(p0, p1);
    }
    public void putSizeF(String p0, android.util.SizeF p1) {
        map().put(p0, p1);
    }
    public void putSparseParcelableArray(String p0, android.util.SparseArray<? extends android.os.Parcelable> p1) {
        map().put(p0, p1);
    }
    public void putStringArrayList(String p0, java.util.ArrayList<java.lang.String> p1) {
        map().put(p0, p1);
    }
    public void readFromParcel(android.os.Parcel p0) {
        int length = p0.readInt();
        if (length < 0) {
            throw new RuntimeException("Bad length in parcel: " + length);
        }
        readParcelledBody(p0, length);
    }
    public void setClassLoader(ClassLoader p0) {
        mClassLoader = p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        writeToParcelInner(p0);
    }
    /** As AOSP's: {@code Bundle[{key=value, ...}]}, or its size while still parcelled. */
    @Override
    public synchronized String toString() {
        Parcel p = mParcelledData;
        if (p != null) {
            return "Bundle[mParcelledData.dataSize=" + p.dataSize() + "]";
        }
        return "Bundle[" + mMap.toString() + "]";
    }
}
