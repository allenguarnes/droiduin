package droiduin.display;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The output (monitor) the task's window is on, for {@code android.view.Display}: its modes
 * (size in px, refresh rate) from {@code wl_output}, and listeners told when outputs change
 * ({@code DisplayManager.DisplayListener}). Headless, or before the compositor names a mode,
 * there is one mode: 0 x 0 at 60 Hz.
 */
public final class Output {
    /** Refresh rate assumed when the output names none (headless, virtual outputs). */
    public static final float DEFAULT_REFRESH_RATE = 60f;

    private static final CopyOnWriteArrayList<Runnable> sListeners =
            new CopyOnWriteArrayList<>();
    /** The last modes read on the main thread, for other threads. */
    private static volatile int[] sModes = {0, 0, 0, 0};
    /** The current mode's refresh period in ns, from {@link #sModes}. */
    private static volatile long sPeriodNanos = periodOf(sModes);

    private Output() {}

    /**
     * The modes, three ints each (width px, height px, refresh rate in mHz, 0 if unknown),
     * after the current mode's index at {@code [0]}. Read from the display on the main
     * thread; other threads get the last values read there. Do not modify.
     */
    public static int[] modes() {
        android.os.Looper main = android.os.Looper.getMainLooper();
        if (main != null && main.isCurrentThread()) {
            int id = Window.mainId();
            int[] modes = id >= 0 ? Bridge.output(id) : null;
            if (modes != null && modes.length >= 4) {
                sModes = modes;
                sPeriodNanos = periodOf(modes);
            }
        }
        return sModes;
    }

    /** A mode's refresh rate in Hz from {@code mHz}; the default when the output has none. */
    public static float hz(int mHz) {
        return mHz > 0 ? mHz / 1000f : DEFAULT_REFRESH_RATE;
    }

    /**
     * The current mode's refresh period, ns, as of the last {@link #modes} read (the default
     * rate's before one).
     */
    public static long periodNanos() {
        return sPeriodNanos;
    }

    private static long periodOf(int[] modes) {
        int i = 1 + 3 * modes[0] + 2;
        return (long) (1e9 / hz(i < modes.length ? modes[i] : 0));
    }

    /** {@code listener} runs on the main thread whenever an output changes. */
    public static void addListener(Runnable listener) {
        sListeners.addIfAbsent(listener);
    }

    public static void removeListener(Runnable listener) {
        sListeners.remove(listener);
    }

    static void changed() {
        modes();
        for (Runnable r : sListeners) {
            r.run();
        }
    }
}
