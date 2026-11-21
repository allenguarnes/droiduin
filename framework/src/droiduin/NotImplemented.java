package droiduin;

/** Thrown by every framework member Droiduin does not implement yet. */
public final class NotImplemented extends RuntimeException {
    private final String member;

    /** @param member the member's erased signature, e.g. {@code android.widget.TextView#setText(java.lang.CharSequence)} */
    public NotImplemented(String member) {
        super("not implemented: " + member);
        this.member = member;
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
