package obf;

import java.lang.reflect.Field;
import sun.misc.Unsafe;

/** An ordinary Unsafe user, as protobuf's UnsafeUtil: no ART names in its initializer. */
public final class UnsafeHolder {
    private static final Unsafe UNSAFE;

    static {
        System.err.println("getUnsafe");
        UNSAFE = load();
    }

    private static Unsafe load() {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            return (Unsafe) f.get(null);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    public static boolean ready() {
        return UNSAFE != null;
    }
}
