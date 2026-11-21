package droiduin;

/** Phase 0 smoke test: Rust launcher, VM, Java, Rust native, back to Java. */
public final class Hello {
    public static void main(String[] args) {
        System.out.println(Native.hello() + " (args: " + String.join(" ", args) + ")");
    }
}
