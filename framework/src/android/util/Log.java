package android.util;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.UnknownHostException;

/**
 * Logging to stderr, one {@code P/Tag: message} line per message line, where {@code P} is the
 * priority letter as in logcat ({@code V D I W E F}); each message is also kept for the app's
 * own {@code logcat}. Every priority is written, as logcat stores every priority;
 * {@link #isLoggable} reports Android's default level, {@link #INFO} ({@link #DEBUG} with
 * detailed logs on), which libraries check before debug output.
 */
public final class Log {
    public static final int VERBOSE = 2;
    public static final int DEBUG = 3;
    public static final int INFO = 4;
    public static final int WARN = 5;
    public static final int ERROR = 6;
    public static final int ASSERT = 7;

    /**
     * Whether Droiduin's detailed logs are on ({@code droiduin run --verbose} or the hub's
     * Detailed logs, which set {@code DROIDUIN_VERBOSE=1}): the framework's own diagnostic lines
     * print only then.
     */
    @droiduin.Internal
    public static final boolean DIAGNOSTICS = "1".equals(System.getenv("DROIDUIN_VERBOSE"));

    private static final char[] LETTERS = {'?', '?', 'V', 'D', 'I', 'W', 'E', 'F'};

    private Log() {}

    public static int v(String tag, String msg) {
        return println(VERBOSE, tag, msg);
    }

    public static int v(String tag, String msg, Throwable tr) {
        return println(VERBOSE, tag, withTrace(msg, tr));
    }

    public static int d(String tag, String msg) {
        return println(DEBUG, tag, msg);
    }

    public static int d(String tag, String msg, Throwable tr) {
        return println(DEBUG, tag, withTrace(msg, tr));
    }

    public static int i(String tag, String msg) {
        return println(INFO, tag, msg);
    }

    public static int i(String tag, String msg, Throwable tr) {
        return println(INFO, tag, withTrace(msg, tr));
    }

    public static int w(String tag, String msg) {
        return println(WARN, tag, msg);
    }

    public static int w(String tag, String msg, Throwable tr) {
        return println(WARN, tag, withTrace(msg, tr));
    }

    public static int w(String tag, Throwable tr) {
        return println(WARN, tag, getStackTraceString(tr));
    }

    public static int e(String tag, String msg) {
        return println(ERROR, tag, msg);
    }

    public static int e(String tag, String msg, Throwable tr) {
        return println(ERROR, tag, withTrace(msg, tr));
    }

    /** "What a Terrible Failure": logged at {@link #ASSERT}; the process keeps running. */
    public static int wtf(String tag, String msg) {
        return println(ASSERT, tag, msg);
    }

    public static int wtf(String tag, Throwable tr) {
        return println(ASSERT, tag, getStackTraceString(tr));
    }

    public static int wtf(String tag, String msg, Throwable tr) {
        return println(ASSERT, tag, withTrace(msg, tr));
    }

    /** Whether {@code level} is at or above the default level (see the class comment). */
    public static boolean isLoggable(String tag, int level) {
        return level >= (DIAGNOSTICS ? DEBUG : INFO);
    }

    /**
     * The stack trace of {@code tr}, or {@code ""} when {@code tr} is null or caused by an
     * {@link UnknownHostException} (as on Android, to keep network-off noise out of logs).
     */
    public static String getStackTraceString(Throwable tr) {
        for (Throwable t = tr; t != null; t = t.getCause()) {
            if (t instanceof UnknownHostException) {
                return "";
            }
        }
        if (tr == null) {
            return "";
        }
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw, false);
        tr.printStackTrace(pw);
        pw.flush();
        return sw.toString();
    }

    /** Writes {@code msg} at {@code priority}; returns the number of bytes written. */
    public static int println(int priority, String tag, String msg) {
        if (msg == null) {
            throw new NullPointerException("println needs a message");
        }
        char letter = priority >= 0 && priority < LETTERS.length ? LETTERS[priority] : '?';
        StringBuilder out = new StringBuilder(msg.length() + 32);
        int start = 0;
        int len = msg.length();
        // Trailing newlines do not produce empty lines, as in logcat.
        while (len > 0 && msg.charAt(len - 1) == '\n') {
            len--;
        }
        do {
            int end = msg.indexOf('\n', start);
            if (end < 0 || end > len) {
                end = len;
            }
            out.append(letter).append('/').append(tag).append(": ");
            out.append(msg, start, end).append('\n');
            start = end + 1;
        } while (start < len);
        String text = out.toString();
        System.err.print(text);
        record(priority, tag, msg);
        return text.length();
    }

    /** Whether the natives that keep lines for the app's {@code logcat} are bound. */
    private static volatile boolean sRecording = true;

    /** Keeps the line for the app's own {@code logcat} ({@code droiduin.runtime.Logcat}). */
    private static void record(int priority, String tag, String msg) {
        if (sRecording) {
            try {
                nRecord(priority, tag, msg);
            } catch (UnsatisfiedLinkError e) {
                sRecording = false; // no natives (the class path without droiduin's)
            }
        }
    }

    private static native void nRecord(int priority, String tag, String msg);

    private static String withTrace(String msg, Throwable tr) {
        return msg + '\n' + getStackTraceString(tr);
    }
}
