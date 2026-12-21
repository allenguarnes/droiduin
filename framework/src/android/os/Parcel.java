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
// Derived from AOSP frameworks/base/core/java/android/os/Parcel.java @ android-15.0.0_r36

package android.os;

import android.util.ArrayMap;
import android.util.Size;
import android.util.SizeF;
import android.util.SparseArray;
import android.util.SparseBooleanArray;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.io.Serializable;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;

/**
 * A Parcel: a growable little-endian byte buffer with Android's wire layout (every item
 * 4-byte aligned, strings as UTF-16 with a length prefix, the {@code VAL_*} type tags of
 * {@link #writeValue}). Binders, interfaces and file descriptors are kept as live objects in
 * a side table and written as their index; within the process they stay those objects. A
 * transaction to another process ({@link BinderTransport}) sends the side table as the
 * frame's object entries, which the broker translates, and the receiving Parcel's table holds
 * the binders, proxies and descriptors they became; descriptors it received are closed when
 * it is recycled, as on Android. Parcelables are written with their class name and read back
 * through their {@code CREATOR} field, as on Android.
 */
public final class Parcel {
    private static final VarHandle INT =
            MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle LONG =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

    private static final int POOL_SIZE = 6;
    private static final Parcel[] sPool = new Parcel[POOL_SIZE];

    private static final HashMap<ClassLoader, HashMap<String, Parcelable.Creator<?>>> sCreators =
            new HashMap<>();

    // Keep in sync with AOSP: these tags are the wire format of writeValue.
    private static final int VAL_NULL = -1;
    private static final int VAL_STRING = 0;
    private static final int VAL_INTEGER = 1;
    private static final int VAL_MAP = 2; // length-prefixed
    private static final int VAL_BUNDLE = 3;
    private static final int VAL_PARCELABLE = 4; // length-prefixed
    private static final int VAL_SHORT = 5;
    private static final int VAL_LONG = 6;
    private static final int VAL_FLOAT = 7;
    private static final int VAL_DOUBLE = 8;
    private static final int VAL_BOOLEAN = 9;
    private static final int VAL_CHARSEQUENCE = 10;
    private static final int VAL_LIST = 11; // length-prefixed
    private static final int VAL_SPARSEARRAY = 12; // length-prefixed
    private static final int VAL_BYTEARRAY = 13;
    private static final int VAL_STRINGARRAY = 14;
    private static final int VAL_IBINDER = 15;
    private static final int VAL_PARCELABLEARRAY = 16; // length-prefixed
    private static final int VAL_OBJECTARRAY = 17; // length-prefixed
    private static final int VAL_INTARRAY = 18;
    private static final int VAL_LONGARRAY = 19;
    private static final int VAL_BYTE = 20;
    private static final int VAL_SERIALIZABLE = 21; // length-prefixed
    private static final int VAL_SPARSEBOOLEANARRAY = 22;
    private static final int VAL_BOOLEANARRAY = 23;
    private static final int VAL_CHARSEQUENCEARRAY = 24;
    private static final int VAL_PERSISTABLEBUNDLE = 25;
    private static final int VAL_SIZE = 26;
    private static final int VAL_SIZEF = 27;
    private static final int VAL_DOUBLEARRAY = 28;
    private static final int VAL_CHAR = 29;
    private static final int VAL_SHORTARRAY = 30;
    private static final int VAL_CHARARRAY = 31;
    private static final int VAL_FLOATARRAY = 32;

    // Exception codes of writeException / readException.
    private static final int EX_SECURITY = -1;
    private static final int EX_BAD_PARCELABLE = -2;
    private static final int EX_ILLEGAL_ARGUMENT = -3;
    private static final int EX_NULL_POINTER = -4;
    private static final int EX_ILLEGAL_STATE = -5;
    private static final int EX_NETWORK_MAIN_THREAD = -6;
    private static final int EX_UNSUPPORTED_OPERATION = -7;
    private static final int EX_PARCELABLE = -9;

    // Bundle magic numbers, as BaseBundle writes them.
    private static final int BUNDLE_MAGIC = 0x4C444E42; // 'B' 'N' 'D' 'L'

    public static final Parcelable.Creator<String> STRING_CREATOR =
            new Parcelable.Creator<String>() {
                @Override
                public String createFromParcel(Parcel source) {
                    return source.readString();
                }

                @Override
                public String[] newArray(int size) {
                    return new String[size];
                }
            };

    private byte[] mData = new byte[64];
    private int mPos;
    private int mSize;
    /** Live objects (binders, interfaces, file descriptors), written as their index. */
    private ArrayList<Object> mObjects;
    /** What object indices read from here on count from ({@link #setReadObjectBase}). */
    private int mObjectBase;
    private boolean mHasFds;
    /** Descriptors received from another process, closed on {@link #recycle}. */
    private ArrayList<ParcelFileDescriptor> mOwnedFds;

    Parcel() {
    }

    public static Parcel obtain() {
        synchronized (sPool) {
            for (int i = 0; i < POOL_SIZE; i++) {
                Parcel p = sPool[i];
                if (p != null) {
                    sPool[i] = null;
                    return p;
                }
            }
        }
        return new Parcel();
    }

    public static Parcel obtain(IBinder binder) {
        return obtain();
    }

    public void recycle() {
        mPos = 0;
        mSize = 0;
        mObjects = null;
        mObjectBase = 0;
        mHasFds = false;
        closeOwnedFds();
        if (mData.length > 64 * 1024) {
            mData = new byte[64];
        }
        synchronized (sPool) {
            for (int i = 0; i < POOL_SIZE; i++) {
                if (sPool[i] == null) {
                    sPool[i] = this;
                    return;
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Buffer

    public int dataSize() {
        return mSize;
    }

    public int dataAvail() {
        return Math.max(0, mSize - mPos);
    }

    public int dataPosition() {
        return mPos;
    }

    public int dataCapacity() {
        return mData.length;
    }

    public void setDataSize(int size) {
        if (size < 0) {
            throw new IllegalArgumentException("size " + size);
        }
        ensure(size);
        mSize = size;
        if (mPos > size) {
            mPos = size;
        }
    }

    public void setDataPosition(int pos) {
        if (pos < 0 || pos > mSize) {
            throw new IllegalArgumentException("position " + pos + " outside [0, " + mSize + "]");
        }
        mPos = pos;
    }

    public void setDataCapacity(int size) {
        if (size > mData.length) {
            mData = java.util.Arrays.copyOf(mData, size);
        }
    }

    public void setPropagateAllowBlocking() {
    }

    public byte[] marshall() {
        if (mObjects != null && !mObjects.isEmpty()) {
            throw new RuntimeException("Tried to marshall a Parcel that contains objects");
        }
        return java.util.Arrays.copyOf(mData, mSize);
    }

    /**
     * The objects (binders, descriptors) the data refers to, in order: for envelopes between
     * an app's processes ({@code droiduin.app.Processes}), which carry them separately.
     */
    @droiduin.Internal
    public java.util.List<Object> envelopeObjects() {
        return mObjects == null ? java.util.List.of() : new ArrayList<>(mObjects);
    }

    /** {@link #marshall} without its check: the objects travel separately. */
    @droiduin.Internal
    public byte[] marshallData() {
        return java.util.Arrays.copyOf(mData, mSize);
    }

    /** Gives an unmarshalled parcel the objects its data refers to. */
    @droiduin.Internal
    public void setEnvelopeObjects(java.util.List<Object> objects) {
        mObjects = objects.isEmpty() ? null : new ArrayList<>(objects);
    }

    private void closeOwnedFds() {
        if (mOwnedFds != null) {
            for (ParcelFileDescriptor fd : mOwnedFds) {
                try {
                    fd.close();
                } catch (IOException ignored) {
                }
            }
            mOwnedFds = null;
        }
    }

    /** The buffer, for {@link BinderTransport} (its first {@link #dataSize} bytes count). */
    byte[] transportData() {
        return mData;
    }

    /** The side table, for {@link BinderTransport}; null when empty. */
    ArrayList<Object> transportObjects() {
        return mObjects;
    }

    /**
     * Replaces the contents with a parcel from another process ({@link BinderTransport}):
     * {@code length} bytes of {@code data} at {@code offset}, the objects its entries became,
     * and the descriptors among them, which this Parcel owns.
     */
    void setTransportContents(byte[] data, int offset, int length, ArrayList<Object> objects,
            ArrayList<ParcelFileDescriptor> owned) {
        closeOwnedFds();
        unmarshall(data, offset, length);
        mObjects = objects;
        mOwnedFds = owned;
        mHasFds = owned != null && !owned.isEmpty();
    }

    /** Moves {@code from}'s contents here (data, objects, owned descriptors); empties it. */
    void takeTransportContents(Parcel from) {
        closeOwnedFds();
        unmarshall(from.mData, 0, from.mSize);
        mObjects = from.mObjects;
        mOwnedFds = from.mOwnedFds;
        mHasFds = from.mHasFds;
        from.mObjects = null;
        from.mOwnedFds = null;
        from.mSize = 0;
        from.mPos = 0;
    }

    public void unmarshall(byte[] data, int offset, int length) {
        ensure(length);
        System.arraycopy(data, offset, mData, 0, length);
        mSize = length;
        mPos = 0;
        mObjects = null;
    }

    public void appendFrom(Parcel parcel, int offset, int length) {
        if (offset < 0 || length < 0 || offset + length > parcel.mSize) {
            throw new IllegalArgumentException("range " + offset + "+" + length);
        }
        int at = grow(length);
        System.arraycopy(parcel.mData, offset, mData, at, length);
        // ponytail: objects in the appended range are not carried over (no index rewrite).
    }

    public boolean hasFileDescriptors() {
        return mHasFds;
    }

    public boolean hasFileDescriptors(int offset, int length) {
        return mHasFds;
    }

    public void enforceNoDataAvail() {
        int n = dataAvail();
        if (n > 0) {
            throw new BadParcelableException("Parcel data not fully consumed, unread size: " + n);
        }
    }

    private void ensure(int capacity) {
        if (capacity > mData.length) {
            mData = java.util.Arrays.copyOf(mData, Math.max(capacity, mData.length * 3 / 2));
        }
    }

    /** Reserves {@code n} bytes (rounded up to 4) at the position and returns their start. */
    private int grow(int n) {
        int at = mPos;
        int end = at + ((n + 3) & ~3);
        ensure(end);
        if (end > mSize) {
            mSize = end;
        }
        mPos = end;
        return at;
    }

    /** Consumes {@code n} bytes (rounded up to 4) and returns their start, or -1 past the end. */
    private int take(int n) {
        int at = mPos;
        int end = at + ((n + 3) & ~3);
        if (n < 0 || end > mSize) {
            mPos = mSize;
            return -1;
        }
        mPos = end;
        return at;
    }

    // ---------------------------------------------------------------------------------------
    // Primitives

    public void writeInt(int val) {
        int at = grow(4); // before reading mData: grow may replace it
        INT.set(mData, at, val);
    }

    public void writeLong(long val) {
        int at = grow(8);
        LONG.set(mData, at, val);
    }

    public void writeFloat(float val) {
        writeInt(Float.floatToRawIntBits(val));
    }

    public void writeDouble(double val) {
        writeLong(Double.doubleToRawLongBits(val));
    }

    public void writeByte(byte val) {
        writeInt(val);
    }

    public void writeBoolean(boolean val) {
        writeInt(val ? 1 : 0);
    }

    public int readInt() {
        int at = take(4);
        return at < 0 ? 0 : (int) INT.get(mData, at);
    }

    public long readLong() {
        int at = take(8);
        return at < 0 ? 0 : (long) LONG.get(mData, at);
    }

    public float readFloat() {
        return Float.intBitsToFloat(readInt());
    }

    public double readDouble() {
        return Double.longBitsToDouble(readLong());
    }

    public byte readByte() {
        return (byte) (readInt() & 0xff);
    }

    public boolean readBoolean() {
        return readInt() != 0;
    }

    public void writeString(String val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        int n = val.length();
        writeInt(n);
        int at = grow((n + 1) * 2);
        for (int i = 0; i < n; i++) {
            char c = val.charAt(i);
            mData[at++] = (byte) c;
            mData[at++] = (byte) (c >> 8);
        }
        mData[at++] = 0;
        mData[at] = 0;
    }

    public String readString() {
        int n = readInt();
        if (n < 0) {
            return null;
        }
        int at = take((n + 1) * 2);
        if (at < 0) {
            return null;
        }
        char[] chars = new char[n];
        for (int i = 0; i < n; i++, at += 2) {
            chars[i] = (char) ((mData[at] & 0xff) | (mData[at + 1] & 0xff) << 8);
        }
        return new String(chars);
    }

    /** Writes a CharSequence ({@link android.text.TextUtils#writeToParcel}). */
    @droiduin.Internal
    public void writeCharSequence(CharSequence val) {
        android.text.TextUtils.writeToParcel(val, this, 0);
    }

    @droiduin.Internal
    public CharSequence readCharSequence() {
        return android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(this);
    }

    // ---------------------------------------------------------------------------------------
    // Arrays

    public void writeByteArray(byte[] b) {
        writeByteArray(b, 0, b != null ? b.length : 0);
    }

    public void writeByteArray(byte[] b, int offset, int len) {
        if (b == null) {
            writeInt(-1);
            return;
        }
        if (offset < 0 || len < 0 || offset + len > b.length) {
            throw new ArrayIndexOutOfBoundsException("offset " + offset + " len " + len);
        }
        writeInt(len);
        int at = grow(len);
        System.arraycopy(b, offset, mData, at, len);
    }

    public byte[] createByteArray() {
        int n = readInt();
        if (n < 0) {
            return null;
        }
        int at = take(n);
        return at < 0 ? null : java.util.Arrays.copyOfRange(mData, at, at + n);
    }

    public void readByteArray(byte[] val) {
        int n = readInt();
        int at = n == val.length ? take(n) : -1;
        if (at < 0) {
            throw new RuntimeException("bad array lengths");
        }
        System.arraycopy(mData, at, val, 0, n);
    }

    public void writeBlob(byte[] b) {
        writeByteArray(b);
    }

    public void writeBlob(byte[] b, int offset, int len) {
        writeByteArray(b, offset, len);
    }

    public byte[] readBlob() {
        return createByteArray();
    }

    /** Reads the length of a typed array, -1 for null, checking it fits what is left. */
    private int readArrayLength(int itemSize) {
        int n = readInt();
        if (n > 0 && (long) n * itemSize > dataAvail()) {
            throw new BadParcelableException("Array length " + n + " larger than the data");
        }
        return n;
    }

    private void checkLength(int expected) {
        if (readInt() != expected) {
            throw new RuntimeException("bad array lengths");
        }
    }

    public void writeBooleanArray(boolean[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (boolean v : val) {
            writeInt(v ? 1 : 0);
        }
    }

    public boolean[] createBooleanArray() {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        boolean[] a = new boolean[n];
        for (int i = 0; i < n; i++) {
            a[i] = readInt() != 0;
        }
        return a;
    }

    public void readBooleanArray(boolean[] val) {
        checkLength(val.length);
        for (int i = 0; i < val.length; i++) {
            val[i] = readInt() != 0;
        }
    }

    public void writeCharArray(char[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (char v : val) {
            writeInt(v);
        }
    }

    public char[] createCharArray() {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        char[] a = new char[n];
        for (int i = 0; i < n; i++) {
            a[i] = (char) readInt();
        }
        return a;
    }

    public void readCharArray(char[] val) {
        checkLength(val.length);
        for (int i = 0; i < val.length; i++) {
            val[i] = (char) readInt();
        }
    }

    private void writeShortArray(short[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (short v : val) {
            writeInt(v);
        }
    }

    private short[] createShortArray() {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        short[] a = new short[n];
        for (int i = 0; i < n; i++) {
            a[i] = (short) readInt();
        }
        return a;
    }

    public void writeIntArray(int[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (int v : val) {
            writeInt(v);
        }
    }

    public int[] createIntArray() {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        int[] a = new int[n];
        for (int i = 0; i < n; i++) {
            a[i] = readInt();
        }
        return a;
    }

    public void readIntArray(int[] val) {
        checkLength(val.length);
        for (int i = 0; i < val.length; i++) {
            val[i] = readInt();
        }
    }

    public void writeLongArray(long[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (long v : val) {
            writeLong(v);
        }
    }

    public long[] createLongArray() {
        int n = readArrayLength(8);
        if (n < 0) {
            return null;
        }
        long[] a = new long[n];
        for (int i = 0; i < n; i++) {
            a[i] = readLong();
        }
        return a;
    }

    public void readLongArray(long[] val) {
        checkLength(val.length);
        for (int i = 0; i < val.length; i++) {
            val[i] = readLong();
        }
    }

    public void writeFloatArray(float[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (float v : val) {
            writeFloat(v);
        }
    }

    public float[] createFloatArray() {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        float[] a = new float[n];
        for (int i = 0; i < n; i++) {
            a[i] = readFloat();
        }
        return a;
    }

    public void readFloatArray(float[] val) {
        checkLength(val.length);
        for (int i = 0; i < val.length; i++) {
            val[i] = readFloat();
        }
    }

    public void writeDoubleArray(double[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (double v : val) {
            writeDouble(v);
        }
    }

    public double[] createDoubleArray() {
        int n = readArrayLength(8);
        if (n < 0) {
            return null;
        }
        double[] a = new double[n];
        for (int i = 0; i < n; i++) {
            a[i] = readDouble();
        }
        return a;
    }

    public void readDoubleArray(double[] val) {
        checkLength(val.length);
        for (int i = 0; i < val.length; i++) {
            val[i] = readDouble();
        }
    }

    public void writeStringArray(String[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (String v : val) {
            writeString(v);
        }
    }

    public String[] createStringArray() {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        String[] a = new String[n];
        for (int i = 0; i < n; i++) {
            a[i] = readString();
        }
        return a;
    }

    public void readStringArray(String[] val) {
        checkLength(val.length);
        for (int i = 0; i < val.length; i++) {
            val[i] = readString();
        }
    }

    @droiduin.Internal
    public void writeCharSequenceArray(CharSequence[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (CharSequence v : val) {
            writeCharSequence(v);
        }
    }

    @droiduin.Internal
    public CharSequence[] readCharSequenceArray() {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        CharSequence[] a = new CharSequence[n];
        for (int i = 0; i < n; i++) {
            a[i] = readCharSequence();
        }
        return a;
    }

    public void writeStringList(List<String> val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.size());
        for (String v : val) {
            writeString(v);
        }
    }

    public ArrayList<String> createStringArrayList() {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        ArrayList<String> l = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            l.add(readString());
        }
        return l;
    }

    public void readStringList(List<String> list) {
        int n = readInt();
        readListInto(list, n, this::readString);
    }

    /** Replaces the first {@code n} items of {@code list} (adding or trimming as needed). */
    private static <T> void readListInto(List<T> list, int n,
            java.util.function.Supplier<T> reader) {
        int i = 0;
        for (int m = Math.min(list.size(), n); i < m; i++) {
            list.set(i, reader.get());
        }
        for (; i < n; i++) {
            list.add(reader.get());
        }
        while (list.size() > Math.max(n, 0)) {
            list.remove(list.size() - 1);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Objects without a byte form: binders, interfaces, file descriptors

    private void writeObject(Object o) {
        if (o == null) {
            writeInt(-1);
            return;
        }
        if (mObjects == null) {
            mObjects = new ArrayList<>();
        }
        writeInt(mObjects.size());
        mObjects.add(o);
    }

    private Object readObject() {
        int i = readInt();
        if (i >= 0) {
            i += mObjectBase;
        }
        return i < 0 || mObjects == null || i >= mObjects.size() ? null : mObjects.get(i);
    }

    /**
     * Object indices read from here on count from {@code base} (0 to undo): a part of a
     * parcel from another process whose objects come after another part's, as
     * droiduin-system sends a PendingIntent's fill-in intent after its own.
     */
    @droiduin.Internal
    public void setReadObjectBase(int base) {
        mObjectBase = base;
    }

    public void writeStrongBinder(IBinder val) {
        writeObject(val);
    }

    public void writeStrongInterface(IInterface val) {
        writeStrongBinder(val == null ? null : val.asBinder());
    }

    public IBinder readStrongBinder() {
        return (IBinder) readObject();
    }

    public void writeBinderArray(IBinder[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (IBinder v : val) {
            writeStrongBinder(v);
        }
    }

    public IBinder[] createBinderArray() {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        IBinder[] a = new IBinder[n];
        for (int i = 0; i < n; i++) {
            a[i] = readStrongBinder();
        }
        return a;
    }

    public void readBinderArray(IBinder[] val) {
        checkLength(val.length);
        for (int i = 0; i < val.length; i++) {
            val[i] = readStrongBinder();
        }
    }

    public void writeBinderList(List<IBinder> val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.size());
        for (IBinder v : val) {
            writeStrongBinder(v);
        }
    }

    public ArrayList<IBinder> createBinderArrayList() {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        ArrayList<IBinder> l = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            l.add(readStrongBinder());
        }
        return l;
    }

    public void readBinderList(List<IBinder> list) {
        readListInto(list, readInt(), this::readStrongBinder);
    }

    public <T extends IInterface> void writeInterfaceArray(T[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (T v : val) {
            writeStrongInterface(v);
        }
    }

    public <T extends IInterface> T[] createInterfaceArray(IntFunction<T[]> newArray,
            Function<IBinder, T> asInterface) {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        T[] a = newArray.apply(n);
        for (int i = 0; i < n; i++) {
            a[i] = asInterface.apply(readStrongBinder());
        }
        return a;
    }

    public <T extends IInterface> void readInterfaceArray(T[] val,
            Function<IBinder, T> asInterface) {
        checkLength(val.length);
        for (int i = 0; i < val.length; i++) {
            val[i] = asInterface.apply(readStrongBinder());
        }
    }

    public <T extends IInterface> void writeInterfaceList(List<T> val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.size());
        for (T v : val) {
            writeStrongInterface(v);
        }
    }

    public <T extends IInterface> ArrayList<T> createInterfaceArrayList(
            Function<IBinder, T> asInterface) {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        ArrayList<T> l = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            l.add(asInterface.apply(readStrongBinder()));
        }
        return l;
    }

    public <T extends IInterface> void readInterfaceList(List<T> list,
            Function<IBinder, T> asInterface) {
        readListInto(list, readInt(), () -> asInterface.apply(readStrongBinder()));
    }

    public void writeFileDescriptor(FileDescriptor val) {
        mHasFds |= val != null;
        writeObject(val);
    }

    /** Writes {@code fd}'s descriptor; this Parcel closes it when recycled. */
    @droiduin.Internal
    public void writeOwnedFileDescriptor(ParcelFileDescriptor fd) {
        writeFileDescriptor(fd.getFileDescriptor());
        if (mOwnedFds == null) {
            mOwnedFds = new ArrayList<>();
        }
        mOwnedFds.add(fd);
    }

    public ParcelFileDescriptor readFileDescriptor() {
        Object o = readObject();
        if (o == null) {
            return null;
        }
        if (o instanceof ParcelFileDescriptor) {
            return (ParcelFileDescriptor) o;
        }
        // The reader owns its own copy, as a descriptor read from a binder parcel.
        try {
            return ParcelFileDescriptor.dup((FileDescriptor) o);
        } catch (java.io.IOException e) {
            throw new BadParcelableException(e);
        }
    }

    public void writeInterfaceToken(String interfaceName) {
        writeInt(0); // strict mode policy
        writeInt(0); // work source uid
        writeInt(0x53595354); // 'SYST' header
        writeString(interfaceName);
    }

    public void enforceInterface(String interfaceName) {
        readInt();
        readInt();
        readInt();
        String name = readString();
        if (!java.util.Objects.equals(name, interfaceName)) {
            throw new SecurityException("Binder invocation to an incorrect interface");
        }
    }

    // ---------------------------------------------------------------------------------------
    // Exceptions

    public void writeException(Exception e) {
        int code = getExceptionCode(e);
        writeInt(code);
        if (code == 0) {
            if (e instanceof RuntimeException) {
                throw (RuntimeException) e;
            }
            throw new RuntimeException(e);
        }
        writeString(e.getMessage());
        writeInt(0); // no remote stack trace
        if (code == EX_PARCELABLE) {
            int start = dataPosition();
            writeInt(0);
            writeParcelable((Parcelable) e, Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
            int end = dataPosition();
            setDataPosition(start);
            writeInt(end - start);
            setDataPosition(end);
        }
    }

    private static int getExceptionCode(Throwable e) {
        if (e instanceof Parcelable && e.getClass().getClassLoader() == Parcelable.class
                .getClassLoader()) {
            return EX_PARCELABLE;
        } else if (e instanceof SecurityException) {
            return EX_SECURITY;
        } else if (e instanceof BadParcelableException) {
            return EX_BAD_PARCELABLE;
        } else if (e instanceof IllegalArgumentException) {
            return EX_ILLEGAL_ARGUMENT;
        } else if (e instanceof NullPointerException) {
            return EX_NULL_POINTER;
        } else if (e instanceof IllegalStateException) {
            return EX_ILLEGAL_STATE;
        } else if (e instanceof NetworkOnMainThreadException) {
            return EX_NETWORK_MAIN_THREAD;
        } else if (e instanceof UnsupportedOperationException) {
            return EX_UNSUPPORTED_OPERATION;
        }
        return 0;
    }

    public void writeNoException() {
        writeInt(0);
    }

    public void readException() {
        int code = readInt();
        if (code == 0) {
            return;
        }
        String msg = readString();
        readException(code, msg);
    }

    public void readException(int code, String msg) {
        int header = readInt();
        if (header > 0) {
            setDataPosition(Math.min(mSize, dataPosition() + header));
        }
        switch (code) {
            case EX_PARCELABLE:
                if (readInt() > 0) {
                    Object e = readParcelable(Parcelable.class.getClassLoader());
                    if (e instanceof RuntimeException) {
                        throw (RuntimeException) e;
                    }
                    throw new RuntimeException((Throwable) e);
                }
                throw new RuntimeException(msg);
            case EX_SECURITY:
                throw new SecurityException(msg);
            case EX_BAD_PARCELABLE:
                throw new BadParcelableException(msg);
            case EX_ILLEGAL_ARGUMENT:
                throw new IllegalArgumentException(msg);
            case EX_NULL_POINTER:
                throw new NullPointerException(msg);
            case EX_ILLEGAL_STATE:
                throw new IllegalStateException(msg);
            case EX_NETWORK_MAIN_THREAD:
                throw new NetworkOnMainThreadException();
            case EX_UNSUPPORTED_OPERATION:
                throw new UnsupportedOperationException(msg);
            default:
                throw new RuntimeException("Unknown exception code: " + code + " msg " + msg);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Parcelables

    public void writeParcelable(Parcelable p, int parcelableFlags) {
        if (p == null) {
            writeString(null);
            return;
        }
        writeParcelableCreator(p);
        p.writeToParcel(this, parcelableFlags);
    }

    public void writeParcelableCreator(Parcelable p) {
        writeString(p.getClass().getName());
    }

    public <T extends Parcelable> T readParcelable(ClassLoader loader) {
        return readParcelableInternal(loader, null);
    }

    public <T> T readParcelable(ClassLoader loader, Class<T> clazz) {
        java.util.Objects.requireNonNull(clazz);
        return readParcelableInternal(loader, clazz);
    }

    @SuppressWarnings("unchecked")
    private <T> T readParcelableInternal(ClassLoader loader, Class<T> clazz) {
        Parcelable.Creator<?> creator = readParcelableCreatorInternal(loader, clazz);
        if (creator == null) {
            return null;
        }
        if (creator instanceof Parcelable.ClassLoaderCreator<?>) {
            return (T) ((Parcelable.ClassLoaderCreator<?>) creator).createFromParcel(this,
                    loader);
        }
        return (T) creator.createFromParcel(this);
    }

    @Deprecated
    public Parcelable.Creator<?> readParcelableCreator(ClassLoader loader) {
        return readParcelableCreatorInternal(loader, null);
    }

    @SuppressWarnings("unchecked")
    public <T> Parcelable.Creator<T> readParcelableCreator(ClassLoader loader, Class<T> clazz) {
        java.util.Objects.requireNonNull(clazz);
        return (Parcelable.Creator<T>) readParcelableCreatorInternal(loader, clazz);
    }

    private Parcelable.Creator<?> readParcelableCreatorInternal(ClassLoader loader,
            Class<?> clazz) {
        String name = readString();
        if (name == null) {
            return null;
        }
        ClassLoader cl = loader != null ? loader : defaultLoader();
        Parcelable.Creator<?> creator;
        synchronized (sCreators) {
            HashMap<String, Parcelable.Creator<?>> map =
                    sCreators.computeIfAbsent(cl, k -> new HashMap<>());
            creator = map.get(name);
            if (creator == null) {
                creator = findCreator(name, cl);
                map.put(name, creator);
            }
        }
        if (clazz != null) {
            Class<?> declaring = creator.getClass().getEnclosingClass();
            if (declaring != null && !clazz.isAssignableFrom(declaring)) {
                throw new BadParcelableException("Parcelable creator " + name
                        + " is not a subclass of required class " + clazz.getName());
            }
        }
        return creator;
    }

    private static Parcelable.Creator<?> findCreator(String name, ClassLoader cl) {
        try {
            Class<?> c = Class.forName(name, false, cl);
            if (!Parcelable.class.isAssignableFrom(c)) {
                throw new BadParcelableException("Parcelable protocol requires subclassing "
                        + "from Parcelable on class " + name);
            }
            Field f = c.getField("CREATOR");
            f.setAccessible(true); // CREATORs of non-public classes are common, as on ART
            if ((f.getModifiers() & Modifier.STATIC) == 0) {
                throw new BadParcelableException("Parcelable protocol requires the CREATOR "
                        + "object to be static on class " + name);
            }
            if (!Parcelable.Creator.class.isAssignableFrom(f.getType())) {
                throw new BadParcelableException("Parcelable protocol requires a "
                        + "Parcelable.Creator object called CREATOR on class " + name);
            }
            Object creator = f.get(null);
            if (creator == null) {
                throw new BadParcelableException("Parcelable protocol requires a non-null "
                        + "Parcelable.Creator object called CREATOR on class " + name);
            }
            return (Parcelable.Creator<?>) creator;
        } catch (ClassNotFoundException e) {
            throw new BadParcelableException("ClassNotFoundException when unmarshalling: "
                    + name);
        } catch (NoSuchFieldException e) {
            throw new BadParcelableException("Parcelable protocol requires a "
                    + "Parcelable.Creator object called CREATOR on class " + name);
        } catch (IllegalAccessException e) {
            throw new BadParcelableException("IllegalAccessException when unmarshalling: "
                    + name);
        }
    }

    /** The class loader for a null loader: the app's (context) loader, else the framework's. */
    private static ClassLoader defaultLoader() {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        return cl != null ? cl : Parcel.class.getClassLoader();
    }

    public <T extends Parcelable> void writeParcelableArray(T[] value, int parcelableFlags) {
        if (value == null) {
            writeInt(-1);
            return;
        }
        writeInt(value.length);
        for (T v : value) {
            writeParcelable(v, parcelableFlags);
        }
    }

    public Parcelable[] readParcelableArray(ClassLoader loader) {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        Parcelable[] a = new Parcelable[n];
        for (int i = 0; i < n; i++) {
            a[i] = readParcelableInternal(loader, null);
        }
        return a;
    }

    @SuppressWarnings("unchecked")
    public <T> T[] readParcelableArray(ClassLoader loader, Class<T> clazz) {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        T[] a = (T[]) Array.newInstance(clazz, n);
        for (int i = 0; i < n; i++) {
            a[i] = readParcelableInternal(loader, clazz);
        }
        return a;
    }

    public <T extends Parcelable> void writeParcelableList(List<T> val, int flags) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.size());
        for (T v : val) {
            writeParcelable(v, flags);
        }
    }

    public <T extends Parcelable> List<T> readParcelableList(List<T> list, ClassLoader cl) {
        readListInto(list, readInt(), () -> readParcelableInternal(cl, null));
        return list;
    }

    public <T> List<T> readParcelableList(List<T> list, ClassLoader cl,
            Class<? extends T> clazz) {
        java.util.Objects.requireNonNull(clazz);
        readListInto(list, readInt(), () -> readParcelableInternal(cl, clazz));
        return list;
    }

    public <T extends Parcelable> void writeTypedObject(T val, int parcelableFlags) {
        if (val != null) {
            writeInt(1);
            val.writeToParcel(this, parcelableFlags);
        } else {
            writeInt(0);
        }
    }

    public <T> T readTypedObject(Parcelable.Creator<T> c) {
        return readInt() != 0 ? c.createFromParcel(this) : null;
    }

    public <T extends Parcelable> void writeTypedArray(T[] val, int parcelableFlags) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (T v : val) {
            writeTypedObject(v, parcelableFlags);
        }
    }

    public <T> T[] createTypedArray(Parcelable.Creator<T> c) {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        T[] a = c.newArray(n);
        for (int i = 0; i < n; i++) {
            a[i] = readTypedObject(c);
        }
        return a;
    }

    public <T> void readTypedArray(T[] val, Parcelable.Creator<T> c) {
        checkLength(val.length);
        for (int i = 0; i < val.length; i++) {
            val[i] = readTypedObject(c);
        }
    }

    public <T extends Parcelable> void writeTypedList(List<T> val) {
        writeTypedList(val, 0);
    }

    public <T extends Parcelable> void writeTypedList(List<T> val, int parcelableFlags) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.size());
        for (T v : val) {
            writeTypedObject(v, parcelableFlags);
        }
    }

    public <T> ArrayList<T> createTypedArrayList(Parcelable.Creator<T> c) {
        int n = readArrayLength(4);
        if (n < 0) {
            return null;
        }
        ArrayList<T> l = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            l.add(readTypedObject(c));
        }
        return l;
    }

    public <T> void readTypedList(List<T> list, Parcelable.Creator<T> c) {
        readListInto(list, readInt(), () -> readTypedObject(c));
    }

    public <T extends Parcelable> void writeTypedSparseArray(SparseArray<T> val,
            int parcelableFlags) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        int n = val.size();
        writeInt(n);
        for (int i = 0; i < n; i++) {
            writeInt(val.keyAt(i));
            writeTypedObject(val.valueAt(i), parcelableFlags);
        }
    }

    public <T extends Parcelable> SparseArray<T> createTypedSparseArray(
            Parcelable.Creator<T> c) {
        int n = readArrayLength(8);
        if (n < 0) {
            return null;
        }
        SparseArray<T> a = new SparseArray<>(n);
        for (int i = 0; i < n; i++) {
            int key = readInt();
            a.append(key, readTypedObject(c));
        }
        return a;
    }

    public <T extends Parcelable> void writeTypedArrayMap(ArrayMap<String, T> val,
            int parcelableFlags) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        int n = val.size();
        writeInt(n);
        for (int i = 0; i < n; i++) {
            writeString(val.keyAt(i));
            writeTypedObject(val.valueAt(i), parcelableFlags);
        }
    }

    public <T extends Parcelable> ArrayMap<String, T> createTypedArrayMap(
            Parcelable.Creator<T> c) {
        int n = readArrayLength(8);
        if (n < 0) {
            return null;
        }
        ArrayMap<String, T> m = new ArrayMap<>(n);
        for (int i = 0; i < n; i++) {
            String key = readString();
            m.append(key, readTypedObject(c));
        }
        return m;
    }

    // ---------------------------------------------------------------------------------------
    // Fixed-size multi-dimensional arrays

    public <T> void writeFixedArray(T val, int parcelableFlags, int... dimensions) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeFixedArrayInternal(val, parcelableFlags, 0, dimensions);
    }

    private void writeFixedArrayInternal(Object val, int flags, int index, int[] dims) {
        int n = Array.getLength(val);
        if (n != dims[index]) {
            throw new BadParcelableException("bad size: " + n + " != " + dims[index]);
        }
        writeInt(n);
        Class<?> ct = val.getClass().getComponentType();
        if (index + 1 < dims.length) {
            for (int i = 0; i < n; i++) {
                writeFixedArrayInternal(Array.get(val, i), flags, index + 1, dims);
            }
        } else if (ct == boolean.class) {
            for (boolean v : (boolean[]) val) writeBoolean(v);
        } else if (ct == byte.class) {
            for (byte v : (byte[]) val) writeByte(v);
        } else if (ct == char.class) {
            for (char v : (char[]) val) writeInt(v);
        } else if (ct == int.class) {
            for (int v : (int[]) val) writeInt(v);
        } else if (ct == long.class) {
            for (long v : (long[]) val) writeLong(v);
        } else if (ct == float.class) {
            for (float v : (float[]) val) writeFloat(v);
        } else if (ct == double.class) {
            for (double v : (double[]) val) writeDouble(v);
        } else if (ct == String.class) {
            for (String v : (String[]) val) writeString(v);
        } else if (IBinder.class.isAssignableFrom(ct)) {
            for (Object v : (Object[]) val) writeStrongBinder((IBinder) v);
        } else if (IInterface.class.isAssignableFrom(ct)) {
            for (Object v : (Object[]) val) writeStrongInterface((IInterface) v);
        } else if (Parcelable.class.isAssignableFrom(ct)) {
            for (Object v : (Object[]) val) writeTypedObject((Parcelable) v, flags);
        } else {
            throw new BadParcelableException("unknown fixed-array type: " + ct);
        }
    }

    public <T> void readFixedArray(T val) {
        readFixedArrayInternal(val, null, null);
    }

    public <T, S extends IInterface> void readFixedArray(T val, Function<IBinder, S> asInterface) {
        readFixedArrayInternal(val, asInterface, null);
    }

    public <T, S extends Parcelable> void readFixedArray(T val, Parcelable.Creator<S> c) {
        readFixedArrayInternal(val, null, c);
    }

    private void readFixedArrayInternal(Object val, Function<IBinder, ?> asInterface,
            Parcelable.Creator<?> c) {
        int n = readInt();
        if (n != Array.getLength(val)) {
            throw new BadParcelableException("Bad length: expected " + Array.getLength(val)
                    + ", but got " + n);
        }
        Class<?> ct = val.getClass().getComponentType();
        for (int i = 0; i < n; i++) {
            if (ct.isArray()) {
                readFixedArrayInternal(Array.get(val, i), asInterface, c);
            } else {
                Array.set(val, i, readFixedItem(ct, asInterface, c));
            }
        }
    }

    private Object readFixedItem(Class<?> ct, Function<IBinder, ?> asInterface,
            Parcelable.Creator<?> c) {
        if (ct == boolean.class) return readBoolean();
        if (ct == byte.class) return readByte();
        if (ct == char.class) return (char) readInt();
        if (ct == int.class) return readInt();
        if (ct == long.class) return readLong();
        if (ct == float.class) return readFloat();
        if (ct == double.class) return readDouble();
        if (ct == String.class) return readString();
        if (asInterface != null) return asInterface.apply(readStrongBinder());
        if (c != null) return readTypedObject(c);
        if (IBinder.class.isAssignableFrom(ct)) return readStrongBinder();
        throw new BadParcelableException("unknown fixed-array type: " + ct);
    }

    @SuppressWarnings("unchecked")
    public <T> T createFixedArray(Class<T> cls, int... dimensions) {
        return (T) createFixedArrayInternal(cls, null, null, dimensions);
    }

    @SuppressWarnings("unchecked")
    public <T, S extends IInterface> T createFixedArray(Class<T> cls,
            Function<IBinder, S> asInterface, int... dimensions) {
        return (T) createFixedArrayInternal(cls, asInterface, null, dimensions);
    }

    @SuppressWarnings("unchecked")
    public <T, S extends Parcelable> T createFixedArray(Class<T> cls, Parcelable.Creator<S> c,
            int... dimensions) {
        return (T) createFixedArrayInternal(cls, null, c, dimensions);
    }

    private Object createFixedArrayInternal(Class<?> cls, Function<IBinder, ?> asInterface,
            Parcelable.Creator<?> c, int[] dimensions) {
        int at = dataPosition();
        if (readInt() < 0) {
            return null;
        }
        setDataPosition(at);
        Class<?> leaf = cls;
        while (leaf.isArray()) {
            leaf = leaf.getComponentType();
        }
        Object val = Array.newInstance(leaf, dimensions);
        readFixedArrayInternal(val, asInterface, c);
        return val;
    }

    // ---------------------------------------------------------------------------------------
    // Bundles, maps, lists, sparse arrays

    public void writeBundle(Bundle val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        val.writeToParcel(this, 0);
    }

    public Bundle readBundle() {
        return readBundle(null);
    }

    public Bundle readBundle(ClassLoader loader) {
        int length = readInt();
        if (length < 0) {
            return null;
        }
        Bundle b = new Bundle();
        b.readParcelledBody(this, length); // unparcelled on first use, as on Android
        if (loader != null) {
            b.setClassLoader(loader);
        }
        return b;
    }

    public void writePersistableBundle(PersistableBundle val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        val.writeToParcel(this, 0);
    }

    public PersistableBundle readPersistableBundle() {
        return readPersistableBundle(null);
    }

    public PersistableBundle readPersistableBundle(ClassLoader loader) {
        int length = readInt();
        if (length < 0) {
            return null;
        }
        PersistableBundle b = new PersistableBundle();
        b.readMapBody(this, length, loader);
        return b;
    }

    /** Writes a Bundle body: length, magic, then key/value pairs, length backpatched. */
    void writeBundleMap(Map<String, Object> map) {
        int lengthAt = dataPosition();
        writeInt(-1);
        writeInt(BUNDLE_MAGIC);
        int start = dataPosition();
        writeInt(map.size());
        for (Map.Entry<String, Object> e : map.entrySet()) {
            writeString(e.getKey());
            writeValue(e.getValue());
        }
        int end = dataPosition();
        setDataPosition(lengthAt);
        writeInt(end - start);
        setDataPosition(end);
    }

    /** Reads a Bundle body after its length into {@code map}. */
    void readBundleMap(Map<String, Object> map, int length, ClassLoader loader) {
        if (length == 0) {
            return; // AOSP writes an empty Bundle as length 0, without magic
        }
        readBundleMagic();
        readBundleEntries(map, loader);
    }

    private void readBundleMagic() {
        int magic = readInt();
        if (magic != BUNDLE_MAGIC) {
            throw new IllegalStateException("Bad magic number for Bundle: 0x"
                    + Integer.toHexString(magic));
        }
    }

    /** Reads a Bundle's key/value pairs (after its magic) into {@code map}. */
    void readBundleEntries(Map<String, Object> map, ClassLoader loader) {
        int n = readInt();
        for (int i = 0; i < n; i++) {
            String key = readString();
            map.put(key, readValue(loader));
        }
    }

    /**
     * Reads a Bundle body after its length as a Parcel of its own holding a copy of its
     * entries' bytes, for {@link BaseBundle#unparcel} to read later; null for an empty one.
     * The copy refers to the objects (binders, descriptors) of this Parcel: it keeps its own
     * list of them, with its own copies of the descriptors this Parcel closes when recycled.
     */
    Parcel readBundleImage(int length) {
        if (length == 0) {
            return null;
        }
        readBundleMagic();
        int size = length; // counted from after the magic
        if (size > dataAvail()) {
            throw new BadParcelableException("Bundle length " + length + " exceeds the "
                    + dataAvail() + " bytes left");
        }
        Parcel image = new Parcel();
        image.unmarshall(mData, mPos, size);
        mPos += size;
        if (mObjects != null && !mObjects.isEmpty()) {
            ArrayList<Object> objects = new ArrayList<>(mObjects);
            for (int i = 0; i < objects.size(); i++) {
                Object o = objects.get(i);
                ParcelFileDescriptor owned = ownedFd(o);
                if (owned != null) {
                    try {
                        objects.set(i, owned.dup()); // closed once unreachable
                    } catch (IOException e) {
                        throw new BadParcelableException(e);
                    }
                }
                image.mHasFds |= o instanceof FileDescriptor || o instanceof ParcelFileDescriptor;
            }
            image.mObjects = objects;
            image.mObjectBase = mObjectBase;
        }
        return image;
    }

    /** The descriptor this Parcel closes when recycled that object {@code o} is, or null. */
    private ParcelFileDescriptor ownedFd(Object o) {
        if (mOwnedFds != null) {
            for (ParcelFileDescriptor fd : mOwnedFds) {
                if (o == fd || o == fd.getFileDescriptor()) {
                    return fd;
                }
            }
        }
        return null;
    }

    /**
     * Writes a still-parcelled Bundle's {@code image} as its body, unless its bytes refer to
     * objects (whose indices would not hold here): then false, and nothing is written.
     */
    boolean writeBundleImage(Parcel image) {
        if (image.mObjects != null && !image.mObjects.isEmpty()) {
            return false;
        }
        synchronized (image) {
            writeInt(image.mSize);
            writeInt(BUNDLE_MAGIC);
            appendFrom(image, 0, image.mSize);
        }
        return true;
    }

    public void writeMap(Map val) {
        writeMapInternal(val);
    }

    private void writeMapInternal(Map<?, ?> val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        Set<? extends Map.Entry<?, ?>> entries = val.entrySet();
        writeInt(entries.size());
        for (Map.Entry<?, ?> e : entries) {
            writeValue(e.getKey());
            writeValue(e.getValue());
        }
    }

    @SuppressWarnings("unchecked")
    public void readMap(Map outVal, ClassLoader loader) {
        readMapInternal(outVal, readInt(), loader);
    }

    public <K, V> void readMap(Map<? super K, ? super V> outVal, ClassLoader loader,
            Class<K> clazzKey, Class<V> clazzValue) {
        readMapInternal(outVal, readInt(), loader);
    }

    @SuppressWarnings("unchecked")
    private void readMapInternal(Map outVal, int n, ClassLoader loader) {
        for (int i = 0; i < n; i++) {
            Object key = readValue(loader);
            outVal.put(key, readValue(loader));
        }
    }

    @SuppressWarnings("unchecked")
    public HashMap readHashMap(ClassLoader loader) {
        int n = readInt();
        if (n < 0) {
            return null;
        }
        HashMap m = new HashMap(n);
        readMapInternal(m, n, loader);
        return m;
    }

    public <K, V> HashMap<K, V> readHashMap(ClassLoader loader, Class<? extends K> clazzKey,
            Class<? extends V> clazzValue) {
        @SuppressWarnings("unchecked")
        HashMap<K, V> m = readHashMap(loader);
        return m;
    }

    public void writeList(List val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.size());
        for (Object v : val) {
            writeValue(v);
        }
    }

    @SuppressWarnings("unchecked")
    public void readList(List outVal, ClassLoader loader) {
        int n = readInt();
        for (int i = 0; i < n; i++) {
            outVal.add(readValue(loader));
        }
    }

    public <T> void readList(List<? super T> outVal, ClassLoader loader, Class<T> clazz) {
        readList((List) outVal, loader);
    }

    @SuppressWarnings("unchecked")
    public ArrayList readArrayList(ClassLoader loader) {
        int n = readInt();
        if (n < 0) {
            return null;
        }
        ArrayList l = new ArrayList(n);
        for (int i = 0; i < n; i++) {
            l.add(readValue(loader));
        }
        return l;
    }

    @SuppressWarnings("unchecked")
    public <T> ArrayList<T> readArrayList(ClassLoader loader, Class<? extends T> clazz) {
        return readArrayList(loader);
    }

    public void writeArray(Object[] val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        writeInt(val.length);
        for (Object v : val) {
            writeValue(v);
        }
    }

    public Object[] readArray(ClassLoader loader) {
        int n = readInt();
        if (n < 0) {
            return null;
        }
        Object[] a = new Object[n];
        for (int i = 0; i < n; i++) {
            a[i] = readValue(loader);
        }
        return a;
    }

    @SuppressWarnings("unchecked")
    public <T> T[] readArray(ClassLoader loader, Class<T> clazz) {
        int n = readInt();
        if (n < 0) {
            return null;
        }
        T[] a = (T[]) Array.newInstance(clazz, n);
        for (int i = 0; i < n; i++) {
            a[i] = clazz.cast(readValue(loader));
        }
        return a;
    }

    public <T> void writeSparseArray(SparseArray<T> val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        int n = val.size();
        writeInt(n);
        for (int i = 0; i < n; i++) {
            writeInt(val.keyAt(i));
            writeValue(val.valueAt(i));
        }
    }

    @SuppressWarnings("unchecked")
    public <T> SparseArray<T> readSparseArray(ClassLoader loader) {
        int n = readInt();
        if (n < 0) {
            return null;
        }
        SparseArray<T> a = new SparseArray<>(n);
        for (int i = 0; i < n; i++) {
            int key = readInt();
            a.append(key, (T) readValue(loader));
        }
        return a;
    }

    public <T> SparseArray<T> readSparseArray(ClassLoader loader, Class<? extends T> clazz) {
        return readSparseArray(loader);
    }

    public void writeSparseBooleanArray(SparseBooleanArray val) {
        if (val == null) {
            writeInt(-1);
            return;
        }
        int n = val.size();
        writeInt(n);
        for (int i = 0; i < n; i++) {
            writeInt(val.keyAt(i));
            writeByte((byte) (val.valueAt(i) ? 1 : 0));
        }
    }

    public SparseBooleanArray readSparseBooleanArray() {
        int n = readInt();
        if (n < 0) {
            return null;
        }
        SparseBooleanArray a = new SparseBooleanArray(n);
        for (int i = 0; i < n; i++) {
            int key = readInt();
            a.append(key, readByte() == 1);
        }
        return a;
    }

    public void writeSize(Size val) {
        writeInt(val.getWidth());
        writeInt(val.getHeight());
    }

    public Size readSize() {
        int w = readInt();
        return new Size(w, readInt());
    }

    public void writeSizeF(SizeF val) {
        writeFloat(val.getWidth());
        writeFloat(val.getHeight());
    }

    public SizeF readSizeF() {
        float w = readFloat();
        return new SizeF(w, readFloat());
    }

    // ---------------------------------------------------------------------------------------
    // Serializable

    public void writeSerializable(Serializable s) {
        if (s == null) {
            writeString(null);
            return;
        }
        writeString(s.getClass().getName());
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(s);
        } catch (IOException e) {
            throw new BadParcelableException("Parcelable encountered IOException writing "
                    + "serializable object (name = " + s.getClass().getName() + ")");
        }
        writeByteArray(baos.toByteArray());
    }

    public Serializable readSerializable() {
        return readSerializableInternal(null, null);
    }

    public <T> T readSerializable(ClassLoader loader, Class<T> clazz) {
        java.util.Objects.requireNonNull(clazz);
        return readSerializableInternal(loader == null ? getClass().getClassLoader() : loader,
                clazz);
    }

    @SuppressWarnings("unchecked")
    private <T> T readSerializableInternal(ClassLoader loader, Class<T> clazz) {
        String name = readString();
        if (name == null) {
            return null;
        }
        byte[] bytes = createByteArray();
        ClassLoader cl = loader != null ? loader : defaultLoader();
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(bytes)) {
            @Override
            protected Class<?> resolveClass(ObjectStreamClass osClass)
                    throws IOException, ClassNotFoundException {
                return Class.forName(osClass.getName(), false, cl);
            }
        }) {
            Object o = ois.readObject();
            if (clazz != null && !clazz.isInstance(o)) {
                throw new BadParcelableException("Serializable object " + name
                        + " is not a subclass of required class " + clazz.getName());
            }
            return (T) o;
        } catch (IOException e) {
            throw new BadParcelableException("Parcelable encountered IOException reading a "
                    + "Serializable object (name = " + name + ")");
        } catch (ClassNotFoundException e) {
            throw new BadParcelableException("Parcelable encountered ClassNotFoundException "
                    + "reading a Serializable object (name = " + name + ")");
        }
    }

    // ---------------------------------------------------------------------------------------
    // Values with a type tag

    public void writeValue(Object v) {
        int type = getValueType(v);
        writeInt(type);
        if (isLengthPrefixed(type)) {
            int lengthAt = dataPosition();
            writeInt(-1);
            int start = dataPosition();
            writeValue(type, v);
            int end = dataPosition();
            setDataPosition(lengthAt);
            writeInt(end - start);
            setDataPosition(end);
        } else {
            writeValue(type, v);
        }
    }

    private static int getValueType(Object v) {
        if (v == null) return VAL_NULL;
        if (v instanceof String) return VAL_STRING;
        if (v instanceof Integer) return VAL_INTEGER;
        if (v instanceof Map) return VAL_MAP;
        if (v instanceof Bundle) return VAL_BUNDLE;
        if (v instanceof PersistableBundle) return VAL_PERSISTABLEBUNDLE;
        if (v instanceof SizeF) return VAL_SIZEF;
        if (v instanceof Parcelable) return VAL_PARCELABLE;
        if (v instanceof Short) return VAL_SHORT;
        if (v instanceof Long) return VAL_LONG;
        if (v instanceof Float) return VAL_FLOAT;
        if (v instanceof Double) return VAL_DOUBLE;
        if (v instanceof Boolean) return VAL_BOOLEAN;
        if (v instanceof CharSequence) return VAL_CHARSEQUENCE;
        if (v instanceof List) return VAL_LIST;
        if (v instanceof SparseArray) return VAL_SPARSEARRAY;
        if (v instanceof boolean[]) return VAL_BOOLEANARRAY;
        if (v instanceof byte[]) return VAL_BYTEARRAY;
        if (v instanceof String[]) return VAL_STRINGARRAY;
        if (v instanceof CharSequence[]) return VAL_CHARSEQUENCEARRAY;
        if (v instanceof IBinder) return VAL_IBINDER;
        if (v instanceof Parcelable[]) return VAL_PARCELABLEARRAY;
        if (v instanceof int[]) return VAL_INTARRAY;
        if (v instanceof long[]) return VAL_LONGARRAY;
        if (v instanceof Byte) return VAL_BYTE;
        if (v instanceof Size) return VAL_SIZE;
        if (v instanceof double[]) return VAL_DOUBLEARRAY;
        if (v instanceof Character) return VAL_CHAR;
        if (v instanceof short[]) return VAL_SHORTARRAY;
        if (v instanceof char[]) return VAL_CHARARRAY;
        if (v instanceof float[]) return VAL_FLOATARRAY;
        if (v.getClass().isArray() && v.getClass().getComponentType() == Object.class) {
            return VAL_OBJECTARRAY;
        }
        if (v instanceof SparseBooleanArray) return VAL_SPARSEBOOLEANARRAY;
        if (v instanceof Serializable) return VAL_SERIALIZABLE;
        throw new IllegalArgumentException("Parcel: unknown type for value " + v);
    }

    private void writeValue(int type, Object v) {
        switch (type) {
            case VAL_NULL: break;
            case VAL_STRING: writeString((String) v); break;
            case VAL_INTEGER: writeInt((Integer) v); break;
            case VAL_MAP: writeMap((Map) v); break;
            case VAL_BUNDLE: writeBundle((Bundle) v); break;
            case VAL_PERSISTABLEBUNDLE: writePersistableBundle((PersistableBundle) v); break;
            case VAL_PARCELABLE: writeParcelable((Parcelable) v, 0); break;
            case VAL_SHORT: writeInt((Short) v); break;
            case VAL_LONG: writeLong((Long) v); break;
            case VAL_FLOAT: writeFloat((Float) v); break;
            case VAL_DOUBLE: writeDouble((Double) v); break;
            case VAL_BOOLEAN: writeInt((Boolean) v ? 1 : 0); break;
            case VAL_CHARSEQUENCE: writeCharSequence((CharSequence) v); break;
            case VAL_LIST: writeList((List) v); break;
            case VAL_SPARSEARRAY: writeSparseArray((SparseArray) v); break;
            case VAL_BOOLEANARRAY: writeBooleanArray((boolean[]) v); break;
            case VAL_BYTEARRAY: writeByteArray((byte[]) v); break;
            case VAL_STRINGARRAY: writeStringArray((String[]) v); break;
            case VAL_CHARSEQUENCEARRAY: writeCharSequenceArray((CharSequence[]) v); break;
            case VAL_IBINDER: writeStrongBinder((IBinder) v); break;
            case VAL_PARCELABLEARRAY: writeParcelableArray((Parcelable[]) v, 0); break;
            case VAL_INTARRAY: writeIntArray((int[]) v); break;
            case VAL_LONGARRAY: writeLongArray((long[]) v); break;
            case VAL_BYTE: writeInt((Byte) v); break;
            case VAL_SIZE: writeSize((Size) v); break;
            case VAL_SIZEF: writeSizeF((SizeF) v); break;
            case VAL_DOUBLEARRAY: writeDoubleArray((double[]) v); break;
            case VAL_CHAR: writeInt((Character) v); break;
            case VAL_SHORTARRAY: writeShortArray((short[]) v); break;
            case VAL_CHARARRAY: writeCharArray((char[]) v); break;
            case VAL_FLOATARRAY: writeFloatArray((float[]) v); break;
            case VAL_OBJECTARRAY: writeArray((Object[]) v); break;
            case VAL_SPARSEBOOLEANARRAY: writeSparseBooleanArray((SparseBooleanArray) v); break;
            case VAL_SERIALIZABLE: writeSerializable((Serializable) v); break;
            default: throw new RuntimeException("Parcel: unable to marshal value " + v);
        }
    }

    private static boolean isLengthPrefixed(int type) {
        switch (type) {
            case VAL_MAP:
            case VAL_PARCELABLE:
            case VAL_LIST:
            case VAL_SPARSEARRAY:
            case VAL_PARCELABLEARRAY:
            case VAL_OBJECTARRAY:
            case VAL_SERIALIZABLE:
                return true;
            default:
                return false;
        }
    }

    public Object readValue(ClassLoader loader) {
        int type = readInt();
        if (isLengthPrefixed(type)) {
            readInt();
        }
        return readValue(type, loader);
    }

    private Object readValue(int type, ClassLoader loader) {
        switch (type) {
            case VAL_NULL: return null;
            case VAL_STRING: return readString();
            case VAL_INTEGER: return readInt();
            case VAL_MAP: return readHashMap(loader);
            case VAL_PARCELABLE: return readParcelableInternal(loader, null);
            case VAL_SHORT: return (short) readInt();
            case VAL_LONG: return readLong();
            case VAL_FLOAT: return readFloat();
            case VAL_DOUBLE: return readDouble();
            case VAL_BOOLEAN: return readInt() == 1;
            case VAL_CHARSEQUENCE: return readCharSequence();
            case VAL_LIST: return readArrayList(loader);
            case VAL_BOOLEANARRAY: return createBooleanArray();
            case VAL_BYTEARRAY: return createByteArray();
            case VAL_STRINGARRAY: return createStringArray();
            case VAL_CHARSEQUENCEARRAY: return readCharSequenceArray();
            case VAL_IBINDER: return readStrongBinder();
            case VAL_OBJECTARRAY: return readArray(loader);
            case VAL_INTARRAY: return createIntArray();
            case VAL_LONGARRAY: return createLongArray();
            case VAL_BYTE: return readByte();
            case VAL_SERIALIZABLE: return readSerializableInternal(loader, null);
            case VAL_PARCELABLEARRAY: return readParcelableArray(loader);
            case VAL_SPARSEARRAY: return readSparseArray(loader);
            case VAL_SPARSEBOOLEANARRAY: return readSparseBooleanArray();
            case VAL_BUNDLE: return readBundle(loader);
            case VAL_PERSISTABLEBUNDLE: return readPersistableBundle(loader);
            case VAL_SIZE: return readSize();
            case VAL_SIZEF: return readSizeF();
            case VAL_DOUBLEARRAY: return createDoubleArray();
            case VAL_CHAR: return (char) readInt();
            case VAL_SHORTARRAY: return createShortArray();
            case VAL_CHARARRAY: return createCharArray();
            case VAL_FLOATARRAY: return createFloatArray();
            default:
                int off = dataPosition() - 4;
                throw new BadParcelableException("Parcel " + this + ": Unmarshalling unknown type"
                        + " code " + type + " at offset " + off);
        }
    }
}
