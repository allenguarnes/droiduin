package droiduin;

/** Entry points implemented in Rust (crates/droiduin) and bound with RegisterNatives at startup. */
public final class Native {
    private Native() {}

    public static native String hello();
}
