package libcore.util;

/** Shared empty arrays (Android's {@code libcore.util.EmptyArray}). */
public final class EmptyArray {
    private EmptyArray() {}

    public static final boolean[] BOOLEAN = new boolean[0];
    public static final char[] CHAR = new char[0];
    public static final float[] FLOAT = new float[0];
    public static final int[] INT = new int[0];
    public static final long[] LONG = new long[0];
    public static final Object[] OBJECT = new Object[0];
    public static final String[] STRING = new String[0];
}
