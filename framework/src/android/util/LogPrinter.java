package android.util;

/** A {@link Printer} that sends each line to {@link Log} at one priority and tag. */
public class LogPrinter implements android.util.Printer {
    private final int mPriority;
    private final String mTag;

    public LogPrinter(int p0, String p1) {
        mPriority = p0;
        mTag = p1;
    }

    public void println(String p0) {
        Log.println(mPriority, mTag, p0);
    }
}
