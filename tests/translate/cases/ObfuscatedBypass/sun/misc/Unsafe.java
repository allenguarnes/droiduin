package sun.misc;

/**
 * Compile-time stand-in: javac --release 8 hides the JDK's sun.misc.Unsafe. At run time the
 * JDK's own class (module jdk.unsupported) is loaded instead of this one.
 */
public final class Unsafe {
    private Unsafe() {}
}
