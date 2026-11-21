package droiduin.display;

import android.os.Looper;

/**
 * The main thread's Wayland connection (Rust {@code natives/display.rs}). The display fd sits
 * in the main Looper's epoll; when it is readable, the Looper's {@code nativePollOnce} reads
 * the events and calls the static {@code on*} methods below, which route them to their
 * {@link Window}. All calls happen on the main thread.
 */
final class Bridge {
    private static Window[] sWindows = new Window[0];

    /** Key repeat from the seat ({@code wl_keyboard.repeat_info}); rate 0 = no repeat. */
    static int sRepeatRate = 25;
    static int sRepeatDelayMs = 600;

    private Bridge() {}

    /** Connects on the calling thread, which must own the prepared Looper. */
    static boolean connect() {
        return nConnect(Looper.myQueue());
    }

    /** Destroys every window and closes the connection; before the Looper quits. */
    static void disconnect() {
        nDisconnect();
        sWindows = new Window[0];
    }

    /** Opens a toplevel for {@code window}; returns its id, or -1. */
    static int createWindow(Window window, String title, String appId, int widthDp,
            int heightDp) {
        int id = nCreateWindow(title, appId, widthDp, heightDp);
        if (id >= 0) {
            if (id >= sWindows.length) {
                sWindows = java.util.Arrays.copyOf(sWindows, id + 1);
            }
            sWindows[id] = window;
        }
        return id;
    }

    /** Waits up to {@code timeoutMs} for display events and delivers them (startup only). */
    static void poll(int timeoutMs) {
        nPoll(timeoutMs);
    }

    /** Presents a picture handle; ownership moves to the display even when this fails. */
    static boolean submit(int window, long picture) {
        return nSubmit(window, picture);
    }

    private static Window window(int id) {
        return id >= 0 && id < sWindows.length ? sWindows[id] : null;
    }

    // ---- upcalls from nativePollOnce / nPoll ----

    private static void onConfigure(int id, int width, int height, float density,
            boolean activated) {
        Window w = window(id);
        if (w != null) {
            w.onConfigure(width, height, density);
        }
    }

    private static void onFrame(int id) {
        Window w = window(id);
        if (w != null) {
            w.onFrame();
        }
    }

    /** Window {@code -1}: the connection is gone, and with it every window. */
    private static void onClose(int id) {
        if (id < 0) {
            for (Window w : sWindows.clone()) {
                if (w != null) {
                    w.onClose();
                }
            }
            return;
        }
        Window w = window(id);
        if (w != null) {
            w.onClose();
        }
    }

    private static void onFocus(int id, boolean focused) {
        Window w = window(id);
        if (w != null) {
            w.onFocus(focused);
        }
    }

    /** {@code kind}: 0 enter, 1 leave, 2 motion, 3 button down, 4 button up. */
    private static void onPointer(int id, int kind, float x, float y, int button) {
        Window w = window(id);
        if (w != null) {
            w.input().pointer(w.root(), kind, x, y, button);
        }
    }

    /**
     * A scroll at {@code (x, y)}: {@code dx}/{@code dy} in px (positive: right, down) and
     * wheel detents {@code stepsX}/{@code stepsY} (0 for smooth sources).
     */
    private static void onScroll(int id, float x, float y, float dx, float dy, int stepsX,
            int stepsY) {
        Window w = window(id);
        if (w != null) {
            w.input().scroll(w.root(), x, y, dx, dy, stepsX, stepsY);
        }
    }

    /** {@code kind}: 0 down, 1 motion, 2 up, 3 cancel (all points). */
    private static void onTouch(int id, int kind, int pointer, float x, float y) {
        Window w = window(id);
        if (w != null) {
            w.input().touch(w.root(), kind, pointer, x, y);
        }
    }

    /** {@code unicode} is -1 when the layout produced no printable character. */
    private static void onKey(int id, boolean pressed, int keyCode, int scanCode, int metaState,
            int unicode) {
        Window w = window(id);
        if (w != null) {
            w.input().key(w.root(), pressed, keyCode, scanCode, metaState, unicode);
        }
    }

    private static void onRepeatInfo(int rate, int delayMs) {
        sRepeatRate = rate;
        sRepeatDelayMs = delayMs;
    }

    private static native boolean nConnect(android.os.MessageQueue queue);

    private static native void nDisconnect();

    private static native int nCreateWindow(String title, String appId, int widthDp,
            int heightDp);

    private static native void nPoll(int timeoutMs);

    private static native boolean nSubmit(int window, long picture);
}
