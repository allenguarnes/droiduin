package droiduin;

/**
 * Thrown by every framework member Droiduin does not implement yet. With
 * {@code -Ddroiduin.trace_not_implemented=1} each one is also logged with its stack when thrown,
 * which shows the gaps an app catches and swallows (an image loader's failed decode, say).
 */
public final class NotImplemented extends RuntimeException {
    private static final boolean TRACE = "1".equals(
            System.getProperty("droiduin.trace_not_implemented"));

    private final String member;

    /** @param member the member's erased signature, e.g. {@code android.widget.TextView#setText(java.lang.CharSequence)} */
    public NotImplemented(String member) {
        super("not implemented: " + member);
        this.member = member;
        if (TRACE) {
            // stderr, as Log writes it: android.util is not on the stub-compile classpath.
            System.err.println("W/NotImplemented: " + member);
            printStackTrace();
        }
    }

    /**
     * Throws {@code NotImplemented(member)}. Generated constructors pass this
     * as their first {@code super(...)} argument, typed as that parameter, so
     * they fail before the superclass constructor runs.
     */
    public static <T> T fail(String member) {
        throw new NotImplemented(member);
    }

    /** The member's erased signature. */
    public String member() {
        return member;
    }
}
