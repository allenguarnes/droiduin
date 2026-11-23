package obf;

import sun.misc.Unsafe;

/**
 * Fake of an R8-obfuscated HiddenApiBypass, with the real one's shape and the behavior of
 * the translator's stand-ins. The real initializer gets Unsafe through
 * {@code Unsafe.class.getDeclaredMethod("getUnsafe")} and ART offsets from
 * {@code Executable.artMethod}; this one only names them, on stderr.
 */
public final class nk3 {
    /** R8's class-initialization trigger: read, never written. */
    public static int a;

    private static final Unsafe unsafe;

    static {
        System.err.println("getUnsafe");
        System.err.println("artMethod");
        unsafe = null;
    }

    /** {@code invoke(VMRuntime.class, thiz, name, args)} with its constant class folded in. */
    public static Object a(Object thiz, String name, Object... args) throws NoSuchMethodException {
        throw new NoSuchMethodException(name + " " + unsafe);
    }

    public static boolean setHiddenApiExemptions(String... prefixes) {
        return true;
    }
}
