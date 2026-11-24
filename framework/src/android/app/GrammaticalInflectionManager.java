package android.app;

/**
 * The app's grammatical gender. The desktop sets none ({@link #getSystemGrammaticalGender});
 * an app's request is kept for this process and read back, without the configuration change
 * AOSP applies, so resources keep their unqualified strings.
 */
public class GrammaticalInflectionManager {
    private static final GrammaticalInflectionManager INSTANCE =
            new GrammaticalInflectionManager();
    private volatile int mGender;

    GrammaticalInflectionManager() {
    }

    @droiduin.Internal
    public static GrammaticalInflectionManager get() {
        return INSTANCE;
    }
    public int getApplicationGrammaticalGender() {
        return mGender;
    }
    public int getSystemGrammaticalGender() {
        return android.content.res.Configuration.GRAMMATICAL_GENDER_NOT_SPECIFIED;
    }
    public void setRequestedApplicationGrammaticalGender(int p0) {
        if (p0 < android.content.res.Configuration.GRAMMATICAL_GENDER_NOT_SPECIFIED
                || p0 > android.content.res.Configuration.GRAMMATICAL_GENDER_MASCULINE) {
            throw new IllegalArgumentException("Unknown grammatical gender");
        }
        mGender = p0;
    }
}
