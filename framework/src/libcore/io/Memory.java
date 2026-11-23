package libcore.io;

import java.lang.reflect.Field;
import sun.misc.Unsafe;

/**
 * Android's {@code libcore.io.Memory}: raw memory access by 64-bit address, here through
 * {@link Unsafe}. Protobuf's {@code UnsafeUtil} probes for this class to detect Android, and R8
 * turns that probe into a direct class reference, so apps that shade protobuf (Firebase) need
 * it to exist. Once it exists, protobuf also needs these methods: without them it runs without
 * a memory accessor and fails (androidx DataStore).
 *
 * <p>{@code swap} reverses the byte order, as on Android.
 */
public final class Memory {
    private Memory() {}

    private static final Unsafe U;

    static {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (Unsafe) f.get(null);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public static byte peekByte(long address) {
        return U.getByte(address);
    }

    public static void pokeByte(long address, byte value) {
        U.putByte(address, value);
    }

    public static int peekInt(long address, boolean swap) {
        int v = U.getInt(address);
        return swap ? Integer.reverseBytes(v) : v;
    }

    public static void pokeInt(long address, int value, boolean swap) {
        U.putInt(address, swap ? Integer.reverseBytes(value) : value);
    }

    public static long peekLong(long address, boolean swap) {
        long v = U.getLong(address);
        return swap ? Long.reverseBytes(v) : v;
    }

    public static void pokeLong(long address, long value, boolean swap) {
        U.putLong(address, swap ? Long.reverseBytes(value) : value);
    }

    public static void peekByteArray(long address, byte[] dst, int offset, int count) {
        java.util.Objects.checkFromIndexSize(offset, count, dst.length);
        U.copyMemory(null, address, dst, Unsafe.ARRAY_BYTE_BASE_OFFSET + offset, count);
    }

    public static void pokeByteArray(long address, byte[] src, int offset, int count) {
        java.util.Objects.checkFromIndexSize(offset, count, src.length);
        U.copyMemory(src, Unsafe.ARRAY_BYTE_BASE_OFFSET + offset, null, address, count);
    }
}
