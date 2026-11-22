package android.util;

/** Shared empty arrays (hidden in Android). */
final class EmptyArray {
    private EmptyArray() {}

    static final boolean[] BOOLEAN = new boolean[0];
    static final int[] INT = new int[0];
    static final long[] LONG = new long[0];
    static final Object[] OBJECT = new Object[0];
}
