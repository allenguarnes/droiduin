package droiduin;

/** Entry points implemented in Rust (crates/droiduin) and bound with RegisterNatives at startup. */
public final class Native {
    private Native() {}

    public static native String hello();

    /**
     * Binds the natives of {@code c}, from its static initializer: classes of features most
     * apps never use have theirs bound when they initialize instead of at startup, which would
     * load and initialize every one of them in every app (crates/droiduin/src/natives/mod.rs
     * lists them). Throws {@link UnsatisfiedLinkError} for a class it has no natives for.
     */
    public static native void bind(Class<?> c);
}
