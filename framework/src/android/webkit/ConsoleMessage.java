package android.webkit;

/** A JavaScript console message, as {@link WebChromeClient#onConsoleMessage} gets it. */
public class ConsoleMessage {
    private final String mMessage;
    private final String mSourceId;
    private final int mLineNumber;
    private final MessageLevel mLevel;

    public ConsoleMessage(String message, String sourceId, int lineNumber, MessageLevel msgLevel) {
        mMessage = message;
        mSourceId = sourceId;
        mLineNumber = lineNumber;
        mLevel = msgLevel;
    }

    public int lineNumber() {
        return mLineNumber;
    }

    public String message() {
        return mMessage;
    }

    public MessageLevel messageLevel() {
        return mLevel;
    }

    public String sourceId() {
        return mSourceId;
    }

    public enum MessageLevel {
        DEBUG, ERROR, LOG, TIP, WARNING;
    }
}
