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

// Derived from AOSP frameworks/base/core/java/android/database/CursorWindow.java @ android-15.0.0_r36

package android.database;

import static java.util.Objects.requireNonNull;

import android.database.sqlite.SQLiteClosable;
import android.database.sqlite.SQLiteException;
import android.os.Parcel;
import android.os.Parcelable;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;

/**
 * A buffer containing multiple cursor rows.
 * <p>
 * Unlike AOSP, whose window is native memory read through one JNI call per cell, this window
 * is plain Java arrays: a type byte and a {@code long} per cell (the INTEGER value, the FLOAT
 * bits, or {@code offset << 32 | length} of a TEXT/BLOB value in a byte heap). The SQLite
 * natives fill a whole window in a single call ({@code SQLiteConnection
 * .nativeExecuteForCursorWindow} writes {@link #mTypes}, {@link #mValues}, {@link #mHeap} and
 * the counts directly), and every getter is pure Java. TEXT is kept as UTF-8, SQLite's own
 * encoding, and decoded on read. Value conversions between types follow AOSP's
 * {@code CursorWindow.cpp}.
 * </p>
 */
public class CursorWindow extends SQLiteClosable implements Parcelable {
    /** AOSP's {@code config_cursorWindowSize} (2 MB). */
    private static final int DEFAULT_WINDOW_SIZE_BYTES = 2048 * 1024;
    /** Bytes a cell counts against the window size besides heap bytes (as the fill native). */
    private static final int CELL_BYTES = 12;
    /**
     * Size of windows made without an explicit size (AOSP's hidden field of this name). Apps
     * raise it by reflection to fit larger rows.
     */
    private static int sCursorWindowSize = DEFAULT_WINDOW_SIZE_BYTES;

    private int mStartPos;
    private final String mName;

    // The storage. The fill native writes these fields by name; keep them in sync with
    // crates/droiduin/src/natives/sqlite/window.rs.
    private byte[] mTypes = new byte[0];
    private long[] mValues = new long[0];
    private byte[] mHeap = new byte[0];
    private int mNumRows;
    private int mNumColumns;
    private int mHeapSize;
    private final int mWindowSizeBytes;
    private boolean mDisposed;

    /**
     * Creates a new empty cursor window and gives it a name.
     *
     * @param name The name of the cursor window, or null if none.
     */
    public CursorWindow(String name) {
        this(name, sCursorWindowSize);
    }

    /**
     * Creates a new empty cursor window and gives it a name.
     *
     * @param name The name of the cursor window, or null if none.
     * @param windowSizeBytes Size of cursor window in bytes.
     */
    public CursorWindow(String name, long windowSizeBytes) {
        if (windowSizeBytes < 0) {
            throw new IllegalArgumentException("Window size cannot be less than 0");
        }
        mStartPos = 0;
        mName = name != null && name.length() != 0 ? name : "<unnamed>";
        mWindowSizeBytes = (int) Math.min(windowSizeBytes, Integer.MAX_VALUE);
    }

    /**
     * Creates a new empty cursor window.
     *
     * @param localWindow True if this window will be used in this process only.
     * @deprecated There is no longer a distinction between local and remote cursor windows.
     */
    @Deprecated
    public CursorWindow(boolean localWindow) {
        this((String) null);
    }

    private CursorWindow(Parcel source) {
        mStartPos = source.readInt();
        mName = source.readString();
        mWindowSizeBytes = source.readInt();
        mNumRows = source.readInt();
        mNumColumns = source.readInt();
        mTypes = source.createByteArray();
        mValues = source.createLongArray();
        mHeap = source.createByteArray();
        mHeapSize = mHeap.length;
    }

    private void dispose() {
        mDisposed = true;
        mTypes = null;
        mValues = null;
        mHeap = null;
        mNumRows = 0;
    }

    private void checkOpen() {
        if (mDisposed) {
            throw new IllegalStateException(
                    "attempt to re-open an already-closed object: " + this);
        }
    }

    /**
     * Gets the name of this cursor window, never null.
     */
    @droiduin.Internal public String getName() {
        return mName;
    }

    /**
     * Clears out the existing contents of the window, making it safe to reuse
     * for new data.
     * <p>
     * The start position ({@link #getStartPosition()}), number of rows ({@link #getNumRows()}),
     * and number of columns in the cursor are all reset to zero.
     * </p>
     */
    public void clear() {
        checkOpen();
        mStartPos = 0;
        mNumRows = 0;
        mNumColumns = 0;
        mHeapSize = 0;
    }

    /**
     * Gets the start position of this cursor window.
     *
     * @return The zero-based start position.
     */
    public int getStartPosition() {
        return mStartPos;
    }

    /**
     * Sets the start position of this cursor window.
     *
     * @param pos The new zero-based start position.
     */
    public void setStartPosition(int pos) {
        mStartPos = pos;
    }

    /**
     * Gets the number of rows in this window.
     *
     * @return The number of rows in this cursor window.
     */
    public int getNumRows() {
        return mNumRows;
    }

    /**
     * Sets the number of columns in this window.
     * <p>
     * This method must be called before any rows are added to the window, otherwise
     * it will fail to set the number of columns if it differs from the current number
     * of columns.
     * </p>
     *
     * @param columnNum The new number of columns.
     * @return True if successful.
     */
    public boolean setNumColumns(int columnNum) {
        checkOpen();
        if ((mNumColumns > 0 || mNumRows > 0) && mNumColumns != columnNum) {
            return false;
        }
        mNumColumns = columnNum;
        return true;
    }

    /**
     * Allocates a new row at the end of this cursor window, all of whose fields are null.
     *
     * @return True if successful, false if the cursor window is out of memory.
     */
    public boolean allocRow() {
        checkOpen();
        int cells = (mNumRows + 1) * mNumColumns;
        if ((long) cells * CELL_BYTES + mHeapSize > mWindowSizeBytes) {
            return false;
        }
        if (cells > mTypes.length) {
            int capacity = Math.max(cells, mTypes.length * 2);
            mTypes = java.util.Arrays.copyOf(mTypes, capacity);
            mValues = java.util.Arrays.copyOf(mValues, capacity);
        }
        int first = mNumRows * mNumColumns;
        java.util.Arrays.fill(mTypes, first, cells, (byte) Cursor.FIELD_TYPE_NULL);
        java.util.Arrays.fill(mValues, first, cells, 0L);
        mNumRows += 1;
        return true;
    }

    /**
     * Frees the last row in this cursor window.
     */
    public void freeLastRow() {
        checkOpen();
        if (mNumRows > 0) {
            mNumRows -= 1;
        }
    }

    /**
     * Returns true if the field at the specified row and column index
     * has type {@link Cursor#FIELD_TYPE_NULL}.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return True if the field has type {@link Cursor#FIELD_TYPE_NULL}.
     * @deprecated Use {@link #getType(int, int)} instead.
     */
    @Deprecated
    public boolean isNull(int row, int column) {
        return getType(row, column) == Cursor.FIELD_TYPE_NULL;
    }

    /**
     * Returns true if the field at the specified row and column index
     * has type {@link Cursor#FIELD_TYPE_BLOB} or {@link Cursor#FIELD_TYPE_NULL}.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return True if the field has type {@link Cursor#FIELD_TYPE_BLOB} or
     * {@link Cursor#FIELD_TYPE_NULL}.
     * @deprecated Use {@link #getType(int, int)} instead.
     */
    @Deprecated
    public boolean isBlob(int row, int column) {
        int type = getType(row, column);
        return type == Cursor.FIELD_TYPE_BLOB || type == Cursor.FIELD_TYPE_NULL;
    }

    /**
     * Returns true if the field at the specified row and column index
     * has type {@link Cursor#FIELD_TYPE_INTEGER}.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return True if the field has type {@link Cursor#FIELD_TYPE_INTEGER}.
     * @deprecated Use {@link #getType(int, int)} instead.
     */
    @Deprecated
    public boolean isLong(int row, int column) {
        return getType(row, column) == Cursor.FIELD_TYPE_INTEGER;
    }

    /**
     * Returns true if the field at the specified row and column index
     * has type {@link Cursor#FIELD_TYPE_FLOAT}.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return True if the field has type {@link Cursor#FIELD_TYPE_FLOAT}.
     * @deprecated Use {@link #getType(int, int)} instead.
     */
    @Deprecated
    public boolean isFloat(int row, int column) {
        return getType(row, column) == Cursor.FIELD_TYPE_FLOAT;
    }

    /**
     * Returns true if the field at the specified row and column index
     * has type {@link Cursor#FIELD_TYPE_STRING} or {@link Cursor#FIELD_TYPE_NULL}.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return True if the field has type {@link Cursor#FIELD_TYPE_STRING}
     * or {@link Cursor#FIELD_TYPE_NULL}.
     * @deprecated Use {@link #getType(int, int)} instead.
     */
    @Deprecated
    public boolean isString(int row, int column) {
        int type = getType(row, column);
        return type == Cursor.FIELD_TYPE_STRING || type == Cursor.FIELD_TYPE_NULL;
    }

    /** The cell index of window-relative {@code row}, or -1 when out of range. */
    private int cell(int row, int column) {
        checkOpen();
        if (row < 0 || row >= mNumRows || column < 0 || column >= mNumColumns) {
            return -1;
        }
        return row * mNumColumns + column;
    }

    /** {@link #cell} that throws when out of range, as AOSP's getters. */
    private int cellOrThrow(int row, int column) {
        int cell = cell(row - mStartPos, column);
        if (cell < 0) {
            throw new IllegalStateException("Couldn't read row " + (row - mStartPos)
                    + ", col " + column + " from CursorWindow.  Make sure the Cursor is "
                    + "initialized correctly before accessing data from it.");
        }
        return cell;
    }

    /**
     * Returns the type of the field at the specified row and column index.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return The field type ({@link Cursor#FIELD_TYPE_NULL} when out of range).
     */
    public int getType(int row, int column) {
        int cell = cell(row - mStartPos, column);
        return cell < 0 ? Cursor.FIELD_TYPE_NULL : mTypes[cell];
    }

    /**
     * Gets the value of the field at the specified row and column index as a byte array.
     * A TEXT value is returned as its UTF-8 bytes plus a terminating NUL (as in AOSP).
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return The value of the field as a byte array.
     * @throws SQLiteException if the field is an INTEGER or FLOAT.
     */
    public byte[] getBlob(int row, int column) {
        int cell = cellOrThrow(row, column);
        switch (mTypes[cell]) {
            case Cursor.FIELD_TYPE_BLOB:
                return java.util.Arrays.copyOfRange(mHeap, offset(cell), offset(cell) + length(cell));
            case Cursor.FIELD_TYPE_STRING: {
                byte[] text = new byte[length(cell) + 1];
                System.arraycopy(mHeap, offset(cell), text, 0, length(cell));
                return text;
            }
            case Cursor.FIELD_TYPE_INTEGER:
                throw new SQLiteException("INTEGER data in nativeGetBlob ");
            case Cursor.FIELD_TYPE_FLOAT:
                throw new SQLiteException("FLOAT data in nativeGetBlob ");
            default:
                return null;
        }
    }

    /**
     * Gets the value of the field at the specified row and column index as a string.
     * INTEGER and FLOAT values are formatted as C's {@code %lld} and {@code %g}.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return The value of the field as a string.
     * @throws SQLiteException if the field is a BLOB.
     */
    public String getString(int row, int column) {
        int cell = cellOrThrow(row, column);
        switch (mTypes[cell]) {
            case Cursor.FIELD_TYPE_STRING:
                return new String(mHeap, offset(cell), length(cell), StandardCharsets.UTF_8);
            case Cursor.FIELD_TYPE_INTEGER:
                return Long.toString(mValues[cell]);
            case Cursor.FIELD_TYPE_FLOAT:
                return formatG(Double.longBitsToDouble(mValues[cell]));
            case Cursor.FIELD_TYPE_BLOB:
                throw new SQLiteException("Unable to convert BLOB to string");
            default:
                return null;
        }
    }

    /**
     * Copies the text of the field at the specified row and column index into
     * a {@link CharArrayBuffer}, growing its array if needed.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @param buffer The {@link CharArrayBuffer} to hold the string.
     * @throws SQLiteException if the field is a BLOB.
     */
    public void copyStringToBuffer(int row, int column, CharArrayBuffer buffer) {
        if (buffer == null) {
            throw new IllegalArgumentException("CharArrayBuffer should not be null");
        }
        String s = getString(row, column);
        if (s == null) {
            buffer.sizeCopied = 0;
            return;
        }
        int n = s.length();
        if (buffer.data == null || buffer.data.length < n) {
            buffer.data = new char[n];
        }
        s.getChars(0, n, buffer.data, 0);
        buffer.sizeCopied = n;
    }

    /**
     * Gets the value of the field at the specified row and column index as a {@code long}.
     * TEXT is parsed as C's {@code strtoll(s, NULL, 0)}; FLOAT is truncated.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return The value of the field as a {@code long}.
     * @throws SQLiteException if the field is a BLOB.
     */
    public long getLong(int row, int column) {
        int cell = cellOrThrow(row, column);
        switch (mTypes[cell]) {
            case Cursor.FIELD_TYPE_INTEGER:
                return mValues[cell];
            case Cursor.FIELD_TYPE_STRING:
                return parseLong(mHeap, offset(cell), length(cell));
            case Cursor.FIELD_TYPE_FLOAT:
                return (long) Double.longBitsToDouble(mValues[cell]);
            case Cursor.FIELD_TYPE_BLOB:
                throw new SQLiteException("Unable to convert BLOB to long");
            default:
                return 0;
        }
    }

    /**
     * Gets the value of the field at the specified row and column index as a {@code double}.
     * TEXT is parsed as C's {@code strtod}.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return The value of the field as a {@code double}.
     * @throws SQLiteException if the field is a BLOB.
     */
    public double getDouble(int row, int column) {
        int cell = cellOrThrow(row, column);
        switch (mTypes[cell]) {
            case Cursor.FIELD_TYPE_FLOAT:
                return Double.longBitsToDouble(mValues[cell]);
            case Cursor.FIELD_TYPE_STRING:
                return parseDouble(new String(mHeap, offset(cell), length(cell),
                        StandardCharsets.UTF_8));
            case Cursor.FIELD_TYPE_INTEGER:
                return mValues[cell];
            case Cursor.FIELD_TYPE_BLOB:
                throw new SQLiteException("Unable to convert BLOB to double");
            default:
                return 0.0;
        }
    }

    /**
     * Gets the value of the field at the specified row and column index as a
     * {@code short}: the result of {@link #getLong(int, int)} cast to a {@code short}.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return The value of the field as a {@code short}.
     */
    public short getShort(int row, int column) {
        return (short) getLong(row, column);
    }

    /**
     * Gets the value of the field at the specified row and column index as an
     * {@code int}: the result of {@link #getLong(int, int)} cast to an {@code int}.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return The value of the field as an {@code int}.
     */
    public int getInt(int row, int column) {
        return (int) getLong(row, column);
    }

    /**
     * Gets the value of the field at the specified row and column index as a
     * {@code float}: the result of {@link #getDouble(int, int)} cast to a {@code float}.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return The value of the field as an float.
     */
    public float getFloat(int row, int column) {
        return (float) getDouble(row, column);
    }

    /**
     * Copies a byte array into the field at the specified row and column index.
     *
     * @param value The value to store.
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return True if successful.
     */
    public boolean putBlob(byte[] value, int row, int column) {
        requireNonNull(value);
        return putBytes(Cursor.FIELD_TYPE_BLOB, value, row, column);
    }

    /**
     * Copies a string into the field at the specified row and column index.
     *
     * @param value The value to store.
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return True if successful.
     */
    public boolean putString(String value, int row, int column) {
        requireNonNull(value);
        return putBytes(Cursor.FIELD_TYPE_STRING, value.getBytes(StandardCharsets.UTF_8), row,
                column);
    }

    /**
     * Puts a long integer into the field at the specified row and column index.
     *
     * @param value The value to store.
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return True if successful.
     */
    public boolean putLong(long value, int row, int column) {
        return putValue(Cursor.FIELD_TYPE_INTEGER, value, row, column);
    }

    /**
     * Puts a double-precision floating point value into the field at the
     * specified row and column index.
     *
     * @param value The value to store.
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return True if successful.
     */
    public boolean putDouble(double value, int row, int column) {
        return putValue(Cursor.FIELD_TYPE_FLOAT, Double.doubleToRawLongBits(value), row, column);
    }

    /**
     * Puts a null value into the field at the specified row and column index.
     *
     * @param row The zero-based row index.
     * @param column The zero-based column index.
     * @return True if successful.
     */
    public boolean putNull(int row, int column) {
        return putValue(Cursor.FIELD_TYPE_NULL, 0, row, column);
    }

    private boolean putValue(int type, long value, int row, int column) {
        int cell = cell(row - mStartPos, column);
        if (cell < 0) {
            return false;
        }
        mTypes[cell] = (byte) type;
        mValues[cell] = value;
        return true;
    }

    private boolean putBytes(int type, byte[] value, int row, int column) {
        int cell = cell(row - mStartPos, column);
        if (cell < 0) {
            return false;
        }
        int size = mHeapSize + value.length;
        if ((long) mNumRows * mNumColumns * CELL_BYTES + size > mWindowSizeBytes) {
            return false;
        }
        if (size > mHeap.length) {
            mHeap = java.util.Arrays.copyOf(mHeap, Math.max(size, mHeap.length * 2));
        }
        System.arraycopy(value, 0, mHeap, mHeapSize, value.length);
        mTypes[cell] = (byte) type;
        mValues[cell] = (long) mHeapSize << 32 | value.length;
        mHeapSize = size;
        return true;
    }

    private int offset(int cell) {
        return (int) (mValues[cell] >>> 32);
    }

    private int length(int cell) {
        return (int) mValues[cell];
    }

    /** C's {@code strtoll(s, NULL, 0)} over UTF-8 bytes: base by prefix, saturating. */
    static long parseLong(byte[] b, int off, int len) {
        int i = off;
        int end = off + len;
        while (i < end && (b[i] == ' ' || (b[i] >= '\t' && b[i] <= '\r'))) {
            i++;
        }
        boolean negative = false;
        if (i < end && (b[i] == '+' || b[i] == '-')) {
            negative = b[i] == '-';
            i++;
        }
        int radix = 10;
        if (i < end && b[i] == '0') {
            if (i + 2 < end && (b[i + 1] == 'x' || b[i + 1] == 'X')
                    && Character.digit(b[i + 2], 16) >= 0) {
                radix = 16;
                i += 2;
            } else {
                radix = 8;
            }
        }
        // Accumulate as a negative number to cover Long.MIN_VALUE.
        long result = 0;
        boolean overflow = false;
        for (; i < end; i++) {
            int d = Character.digit(b[i], radix);
            if (d < 0) {
                break;
            }
            if (!overflow) {
                try {
                    result = Math.subtractExact(Math.multiplyExact(result, radix), d);
                } catch (ArithmeticException e) {
                    overflow = true;
                }
            }
        }
        if (overflow) {
            return negative ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
        return negative ? result : (result == Long.MIN_VALUE ? Long.MAX_VALUE : -result);
    }

    /** C's {@code strtod}: the longest decimal prefix, or inf/nan; 0 when none. */
    static double parseDouble(String s) {
        int i = 0;
        int n = s.length();
        while (i < n && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        int start = i;
        if (i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
            i++;
        }
        String rest = s.substring(i).toLowerCase(java.util.Locale.ROOT);
        boolean negative = start < n && s.charAt(start) == '-';
        if (rest.startsWith("inf")) {
            return negative ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        if (rest.startsWith("nan")) {
            return Double.NaN;
        }
        int digits = 0;
        while (i < n && Character.isDigit(s.charAt(i))) {
            i++;
            digits++;
        }
        if (i < n && s.charAt(i) == '.') {
            i++;
            while (i < n && Character.isDigit(s.charAt(i))) {
                i++;
                digits++;
            }
        }
        if (digits == 0) {
            return 0.0;
        }
        if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            int j = i + 1;
            if (j < n && (s.charAt(j) == '+' || s.charAt(j) == '-')) {
                j++;
            }
            if (j < n && Character.isDigit(s.charAt(j))) {
                while (j < n && Character.isDigit(s.charAt(j))) {
                    j++;
                }
                i = j;
            }
        }
        return Double.parseDouble(s.substring(start, i));
    }

    /** C's {@code printf("%g", v)}: 6 significant digits, trailing zeros removed. */
    static String formatG(double v) {
        if (Double.isNaN(v)) {
            return "nan";
        }
        if (Double.isInfinite(v)) {
            return v > 0 ? "inf" : "-inf";
        }
        if (v == 0) {
            return (1 / v < 0) ? "-0" : "0";
        }
        BigDecimal bd = new BigDecimal(v).round(new MathContext(6, RoundingMode.HALF_EVEN));
        int exp = bd.precision() - bd.scale() - 1;
        if (exp < -4 || exp >= 6) {
            String digits = bd.unscaledValue().abs().toString().replaceAll("0+$", "");
            StringBuilder sb = new StringBuilder();
            if (bd.signum() < 0) {
                sb.append('-');
            }
            sb.append(digits.charAt(0));
            if (digits.length() > 1) {
                sb.append('.').append(digits, 1, digits.length());
            }
            sb.append('e').append(exp < 0 ? '-' : '+');
            int e = Math.abs(exp);
            if (e < 10) {
                sb.append('0');
            }
            return sb.append(e).toString();
        }
        return bd.stripTrailingZeros().toPlainString();
    }

    public static final Parcelable.Creator<CursorWindow> CREATOR
            = new Parcelable.Creator<CursorWindow>() {
        public CursorWindow createFromParcel(Parcel source) {
            return new CursorWindow(source);
        }

        public CursorWindow[] newArray(int size) {
            return new CursorWindow[size];
        }
    };

    public static CursorWindow newFromParcel(Parcel p) {
        return CREATOR.createFromParcel(p);
    }

    public int describeContents() {
        return 0;
    }

    public void writeToParcel(Parcel dest, int flags) {
        checkOpen();
        int cells = mNumRows * mNumColumns;
        dest.writeInt(mStartPos);
        dest.writeString(mName);
        dest.writeInt(mWindowSizeBytes);
        dest.writeInt(mNumRows);
        dest.writeInt(mNumColumns);
        dest.writeByteArray(mTypes, 0, cells);
        dest.writeLongArray(java.util.Arrays.copyOf(mValues, cells));
        dest.writeByteArray(mHeap, 0, mHeapSize);

        if ((flags & Parcelable.PARCELABLE_WRITE_RETURN_VALUE) != 0) {
            releaseReference();
        }
    }

    @Override
    protected void onAllReferencesReleased() {
        dispose();
    }

    @Override
    public String toString() {
        return getName() + " {" + Integer.toHexString(System.identityHashCode(this)) + "}";
    }
}
