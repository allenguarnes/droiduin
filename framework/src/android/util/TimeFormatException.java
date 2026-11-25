package android.util;

/** Thrown by {@link android.text.format.Time}'s parsers on a malformed string (AOSP). */
public class TimeFormatException extends java.lang.RuntimeException {
    TimeFormatException() {
    }

    /** AOSP's hidden constructor, which Time uses. */
    @droiduin.Internal
    public TimeFormatException(String s) {
        super(s);
    }
}
