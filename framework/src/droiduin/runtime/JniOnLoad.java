package droiduin.runtime;

/**
 * Calls a library's {@code JNI_OnLoad}. {@link NativeLoader} defines a copy of this class in
 * each app class loader that loads a library: JNI's {@code FindClass} uses the class loader
 * of the class whose native method is running, so {@code JNI_OnLoad} running inside
 * {@link #call} of that copy finds the app's classes.
 */
final class JniOnLoad {
    private JniOnLoad() {}

    /** Calls {@code jint JNI_OnLoad(JavaVM*, void*)} at {@code fn}; returns its result. */
    static native int call(long fn);
}
