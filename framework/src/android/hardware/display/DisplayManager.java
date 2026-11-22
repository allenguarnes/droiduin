package android.hardware.display;

import android.view.Display;

import java.util.ArrayList;
import java.util.concurrent.Executor;

/**
 * The {@code display} service: one display, {@link Display#DEFAULT_DISPLAY}, which is the
 * app's window ({@link Display}). Listeners hear {@code onDisplayChanged} when the Wayland
 * outputs change (modes, refresh rate, the window moving to another output), on their
 * handler or executor. No virtual displays, no presentation displays.
 */
public final class DisplayManager {
    public static final String DISPLAY_CATEGORY_PRESENTATION = "android.hardware.display.category.PRESENTATION";
    public static final long EVENT_FLAG_DISPLAY_ADDED = 1L;
    public static final long EVENT_FLAG_DISPLAY_CHANGED = 4L;
    public static final long EVENT_FLAG_DISPLAY_REFRESH_RATE = 8L;
    public static final long EVENT_FLAG_DISPLAY_REMOVED = 2L;
    public static final long EVENT_FLAG_DISPLAY_STATE = 16L;
    public static final int MATCH_CONTENT_FRAMERATE_ALWAYS = 2;
    public static final int MATCH_CONTENT_FRAMERATE_NEVER = 0;
    public static final int MATCH_CONTENT_FRAMERATE_SEAMLESSS_ONLY = 1;
    public static final int MATCH_CONTENT_FRAMERATE_UNKNOWN = -1;
    public static final int VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR = 16;
    public static final int VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY = 8;
    public static final int VIRTUAL_DISPLAY_FLAG_PRESENTATION = 2;
    public static final int VIRTUAL_DISPLAY_FLAG_PUBLIC = 1;
    public static final int VIRTUAL_DISPLAY_FLAG_SECURE = 4;
    private final android.content.Context mContext;
    /** Registered listeners and where each one runs. */
    private final ArrayList<Registration> mListeners = new ArrayList<>();
    private final Runnable mOutputsChanged = new Runnable() {
        @Override
        public void run() {
            Registration[] all;
            synchronized (mListeners) {
                all = mListeners.toArray(new Registration[0]);
            }
            for (Registration r : all) {
                r.changed();
            }
        }
    };

    DisplayManager() {
        this(null);
    }

    /** The display service of {@code context}. */
    @droiduin.Internal
    public DisplayManager(android.content.Context context) {
        mContext = context;
    }

    private Display display() {
        android.util.DisplayMetrics metrics = mContext != null
                ? mContext.getResources().getDisplayMetrics()
                : android.content.res.Resources.getSystem().getDisplayMetrics();
        return Display.forWindow(metrics);
    }
    public android.hardware.display.VirtualDisplay createVirtualDisplay(String p0, int p1, int p2, int p3, android.view.Surface p4, int p5) {
        throw new droiduin.NotImplemented("android.hardware.display.DisplayManager#createVirtualDisplay(java.lang.String,int,int,int,android.view.Surface,int)");
    }
    public android.hardware.display.VirtualDisplay createVirtualDisplay(String p0, int p1, int p2, int p3, android.view.Surface p4, int p5, android.hardware.display.VirtualDisplay.Callback p6, android.os.Handler p7) {
        throw new droiduin.NotImplemented("android.hardware.display.DisplayManager#createVirtualDisplay(java.lang.String,int,int,int,android.view.Surface,int,android.hardware.display.VirtualDisplay.Callback,android.os.Handler)");
    }
    public android.hardware.display.VirtualDisplay createVirtualDisplay(android.hardware.display.VirtualDisplayConfig p0) {
        throw new droiduin.NotImplemented("android.hardware.display.DisplayManager#createVirtualDisplay(android.hardware.display.VirtualDisplayConfig)");
    }
    public android.hardware.display.VirtualDisplay createVirtualDisplay(android.hardware.display.VirtualDisplayConfig p0, android.os.Handler p1, android.hardware.display.VirtualDisplay.Callback p2) {
        throw new droiduin.NotImplemented("android.hardware.display.DisplayManager#createVirtualDisplay(android.hardware.display.VirtualDisplayConfig,android.os.Handler,android.hardware.display.VirtualDisplay.Callback)");
    }
    public android.view.Display getDisplay(int displayId) {
        return displayId == Display.DEFAULT_DISPLAY ? display() : null;
    }
    public android.view.Display[] getDisplays() {
        return new Display[] {display()};
    }
    public android.view.Display[] getDisplays(String category) {
        return category == null ? getDisplays() : new Display[0];
    }
    public android.hardware.display.HdrConversionMode getHdrConversionMode() {
        throw new droiduin.NotImplemented("android.hardware.display.DisplayManager#getHdrConversionMode()");
    }
    public int getMatchContentFrameRateUserPreference() {
        return MATCH_CONTENT_FRAMERATE_NEVER;
    }
    public void registerDisplayListener(DisplayListener listener, android.os.Handler handler) {
        android.os.Looper looper = handler != null ? handler.getLooper()
                : android.os.Looper.myLooper();
        if (looper == null) {
            looper = android.os.Looper.getMainLooper();
        }
        register(listener, new android.os.Handler(looper)::post,
                EVENT_FLAG_DISPLAY_ADDED | EVENT_FLAG_DISPLAY_CHANGED
                        | EVENT_FLAG_DISPLAY_REMOVED);
    }
    public void registerDisplayListener(Executor executor, long eventFlags,
            DisplayListener listener) {
        register(listener, executor, eventFlags);
    }
    public void unregisterDisplayListener(DisplayListener listener) {
        synchronized (mListeners) {
            mListeners.removeIf(r -> r.listener == listener);
            if (mListeners.isEmpty()) {
                droiduin.display.Output.removeListener(mOutputsChanged);
            }
        }
    }

    private void register(DisplayListener listener, Executor executor, long flags) {
        if (listener == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        synchronized (mListeners) {
            for (Registration r : mListeners) {
                if (r.listener == listener) {
                    return;
                }
            }
            mListeners.add(new Registration(listener, executor, flags));
            droiduin.display.Output.addListener(mOutputsChanged);
        }
    }

    private record Registration(DisplayListener listener, Executor executor, long flags) {
        void changed() {
            if ((flags & (EVENT_FLAG_DISPLAY_CHANGED | EVENT_FLAG_DISPLAY_REFRESH_RATE)) != 0) {
                executor.execute(() -> listener.onDisplayChanged(Display.DEFAULT_DISPLAY));
            }
        }
    }
    public static interface DisplayListener {
        public void onDisplayAdded(int p0);
        public void onDisplayChanged(int p0);
        public void onDisplayRemoved(int p0);
    }
}
