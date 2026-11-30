package droiduin.display;

import android.os.Handler;
import android.os.Looper;

/**
 * The host clipboard: the Wayland seat's selection (Rust {@code display/clipboard.rs}), for
 * {@link android.content.ClipboardManager}. {@link #state} and {@link #readText} work on any
 * thread; {@link #set} and {@link #clear} run on the main thread, which owns the display
 * connection (calls from other threads are posted there). Without a display everything
 * reports {@link #HEADLESS} and the clipboard stays in-process.
 */
public final class Clipboard {
    static {
        droiduin.Native.bind(Clipboard.class);
    }

    /** No display: the in-process clipboard is all there is. */
    public static final int HEADLESS = -1;
    /** No selection known (none set, or this window never had keyboard focus). */
    public static final int NONE = 0;
    /** The selection is this process's own. */
    public static final int OWN = 1;
    /** Another client offers text. */
    public static final int TEXT = 2;
    /** Another client offers something that is not text. */
    public static final int OTHER = 3;

    /** How long a paste waits for the selection's owner to send it. */
    private static final int READ_TIMEOUT_MS = 1000;

    private static volatile Runnable sListener;

    private Clipboard() {}

    /** One of {@link #HEADLESS}, {@link #NONE}, {@link #OWN}, {@link #TEXT}, {@link #OTHER}. */
    public static int state() {
        return nState();
    }

    /**
     * The text of a foreign selection, or null (none, our own, not text, or its owner did not
     * answer in time). Blocks until the owner has sent it: call on user action, not per frame.
     */
    public static String readText() {
        return nReadText(READ_TIMEOUT_MS);
    }

    /** Offers {@code text} (and {@code html}, may be null) as the host selection. */
    public static void set(final String text, final String html) {
        onMain(new Runnable() {
            @Override
            public void run() {
                nSet(text, html);
            }
        });
    }

    /** Withdraws the host selection if this process owns it. */
    public static void clear() {
        onMain(new Runnable() {
            @Override
            public void run() {
                nClear();
            }
        });
    }

    /** {@code listener} runs on the main thread when another client sets the selection. */
    public static void setListener(Runnable listener) {
        sListener = listener;
    }

    /** From {@link Bridge}: another client set the selection. */
    static void hostChanged() {
        Runnable l = sListener;
        if (l != null) {
            l.run();
        }
    }

    private static void onMain(Runnable r) {
        Looper main = Looper.getMainLooper();
        if (main == null || main.isCurrentThread()) {
            r.run();
        } else {
            new Handler(main).post(r);
        }
    }

    private static native int nState();

    private static native String nReadText(int timeoutMs);

    private static native boolean nSet(String text, String html);

    private static native void nClear();
}
