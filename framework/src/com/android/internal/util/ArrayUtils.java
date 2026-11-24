package com.android.internal.util;

/**
 * The part of Android's internal {@code ArrayUtils} that the copied AOSP collections use.
 * The JVM has no unpadded allocation ({@code VMRuntime.newUnpaddedArray}), so arrays are
 * exactly the requested size.
 */
public final class ArrayUtils {
    private ArrayUtils() {}

    public static int[] newUnpaddedIntArray(int minLen) {
        return new int[minLen];
    }

    public static long[] newUnpaddedLongArray(int minLen) {
        return new long[minLen];
    }

    public static boolean[] newUnpaddedBooleanArray(int minLen) {
        return new boolean[minLen];
    }

    public static float[] newUnpaddedFloatArray(int minLen) {
        return new float[minLen];
    }

    public static char[] newUnpaddedCharArray(int minLen) {
        return new char[minLen];
    }

    private static final java.util.concurrent.ConcurrentHashMap<Class<?>, Object[]> sEmpty =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** A shared empty array of {@code kind}. */
    @SuppressWarnings("unchecked")
    public static <T> T[] emptyArray(Class<T> kind) {
        if (kind == Object.class) {
            return (T[]) libcore.util.EmptyArray.OBJECT;
        }
        return (T[]) sEmpty.computeIfAbsent(kind,
                k -> (Object[]) java.lang.reflect.Array.newInstance(k, 0));
    }

    public static Object[] newUnpaddedObjectArray(int minLen) {
        return new Object[minLen];
    }

    @SuppressWarnings("unchecked")
    public static <T> T[] newUnpaddedArray(Class<T> clazz, int minLen) {
        return (T[]) java.lang.reflect.Array.newInstance(clazz, minLen);
    }

    /** Throws {@link ArrayIndexOutOfBoundsException} unless {@code 0 <= index < len}. */
    public static void checkBounds(int len, int index) {
        if (index < 0 || len <= index) {
            throw new ArrayIndexOutOfBoundsException("length=" + len + "; index=" + index);
        }
    }

    /** {@link java.util.Arrays#deepToString} for any value, arrays of primitives included. */
    public static String deepToString(Object value) {
        if (value != null && value.getClass().isArray()) {
            String s = java.util.Arrays.deepToString(new Object[] {value});
            return s.substring(1, s.length() - 1);
        }
        return String.valueOf(value);
    }

    /** Whether {@code array} holds every value of {@code check} (AOSP's char overload). */
    public static boolean containsAll(char[] array, char[] check) {
        if (check == null) {
            return true;
        }
        for (char checkItem : check) {
            if (!contains(array, checkItem)) {
                return false;
            }
        }
        return true;
    }

    private static boolean contains(char[] array, char value) {
        if (array == null) {
            return false;
        }
        for (char element : array) {
            if (element == value) {
                return true;
            }
        }
        return false;
    }
}
