package droiduin.a11y;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The app's accessibility tree on the desktop's AT-SPI bus (served by the natives on their
 * own thread): the application root, one frame per window, and the nodes of its views.
 *
 * <p>The bridge starts with the app's first window. It asks for node snapshots and actions on
 * its thread; they run on the main thread here, with a timeout. It tells which event types
 * assistive technologies listen to ({@link #onState}), and only those reach {@link #send}.
 * Without an assistive technology a frame costs one static read ({@link #frameDrawn}).
 *
 * <p>Headless runs connect only when {@code AT_SPI_BUS_ADDRESS} names a bus.
 */
public final class AtSpi {
    static {
        droiduin.Native.bind(AtSpi.class);
    }

    private static final String TAG = "AtSpi";
    private static final boolean ALLOWED = !Boolean.getBoolean("droiduin.headless")
            || System.getenv("AT_SPI_BUS_ADDRESS") != null;
    /** How long the bridge waits for the main thread. */
    private static final long TIMEOUT_MS = 1000;
    /** Content changes and scrolls within this window are sent once (AOSP throttles alike). */
    private static final long COALESCE_MS = 100;

    /** Window root views, bottom to top (main thread). */
    private static final ArrayList<View> sWindows = new ArrayList<>();
    private static boolean sStarted;
    private static String sAppName = "";
    /** An assistive technology listens or once asked for the tree: frames invalidate it. */
    private static volatile boolean sActive;
    private static volatile int sMask;
    private static Handler sMain;
    private static boolean sLoggedTimeout;
    /** Coalesced events: source node → event type. */
    private static final LinkedHashMap<Long, Integer> sPending = new LinkedHashMap<>();
    private static final Runnable sFlush = new Runnable() {
        @Override
        public void run() {
            for (Map.Entry<Long, Integer> e : sPending.entrySet()) {
                nEvent(e.getValue(), e.getKey(), 0, 0, 0, 0, null, null);
            }
            sPending.clear();
        }
    };

    private AtSpi() {
    }

    private static native void nStart(String name, String locale);

    private static native void nEvent(int type, long source, int from, int to, int added,
            int removed, String text, String before);

    private static native void nWindows();

    private static native void nWindowFocus(long root, boolean focused);

    private static native void nInvalidate();

    /** A window was added ({@code ViewRoot.attach}); the first one starts the bridge. */
    public static void windowAdded(View root) {
        if (!ALLOWED) {
            return;
        }
        sWindows.add(root);
        if (!sStarted) {
            sStarted = true;
            sMain = new Handler(Looper.getMainLooper());
            sAppName = appName(root);
            nStart(sAppName, java.util.Locale.getDefault().toString());
        }
        nWindows();
    }

    /** A window was removed ({@code ViewRoot.die}). */
    public static void windowRemoved(View root) {
        if (sWindows.remove(root) && sStarted) {
            nWindows();
        }
    }

    /** A window gained or lost window focus. */
    public static void windowFocusChanged(View root, boolean focused) {
        if (sActive && sWindows.contains(root)) {
            nWindowFocus(NodeIds.of(root, NodeIds.HOST), focused);
        }
    }

    /** A frame was drawn: what the bridge cached is stale. */
    public static void frameDrawn() {
        if (sActive) {
            nInvalidate();
        }
    }

    /** An event for listening assistive technologies ({@code AccessibilityManager}). */
    public static void send(AccessibilityEvent event) {
        final int type = event.getEventType();
        if (!sStarted || (sMask & type) == 0) {
            return;
        }
        final long source = event.getSourceNodeId();
        switch (type) {
            case AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED:
            case AccessibilityEvent.TYPE_VIEW_SCROLLED:
                final Integer pending = sPending.get(source);
                sPending.put(source, pending != null ? pending | type : type);
                if (sPending.size() == 1) {
                    sMain.postDelayed(sFlush, COALESCE_MS);
                }
                return;
            case AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED:
                nEvent(type, source, event.getFromIndex(), 0, event.getAddedCount(),
                        event.getRemovedCount(), text(event), string(event.getBeforeText()));
                return;
            case AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED:
                nEvent(type, source, event.getFromIndex(), event.getToIndex(), 0, 0,
                        text(event), null);
                return;
            case AccessibilityEvent.TYPE_ANNOUNCEMENT:
                nEvent(type, source, 0, 0, 0, 0, text(event), null);
                return;
            default:
                nEvent(type, source, 0, 0, 0, 0, null, null);
        }
    }

    private static String text(AccessibilityEvent event) {
        final StringBuilder sb = new StringBuilder();
        for (CharSequence part : event.getText()) {
            if (part != null) {
                sb.append(part);
            }
        }
        return sb.toString();
    }

    private static String string(CharSequence s) {
        return s != null ? s.toString() : null;
    }

    private static String appName(View root) {
        try {
            return root.getContext().getApplicationInfo()
                    .loadLabel(root.getContext().getPackageManager()).toString();
        } catch (RuntimeException e) {
            return root.getContext().getPackageName();
        }
    }

    // -----------------------------------------------------------------------------------
    // Called by the bridge thread

    /** Encoded snapshots of nodes {@code ids} (see {@link NodeWriter}); null on timeout. */
    static byte[] snapshot(final long[] ids, final boolean children) {
        return onMainThread(new Callable<byte[]>() {
            @Override
            public byte[] call() {
                return NodeWriter.write(ids, children, sWindows, sAppName);
            }
        }, null);
    }

    /**
     * Performs {@code action} on node {@code id}: {@code i0}/{@code i1} are a selection's
     * bounds or a progress value's float bits, {@code text} new text.
     */
    static boolean perform(final long id, final int action, final int i0, final int i1,
            final String text) {
        final Boolean done = onMainThread(new Callable<Boolean>() {
            @Override
            public Boolean call() {
                final View view = NodeIds.view(id);
                if (view == null || !view.isAttachedToWindow()) {
                    return false;
                }
                final Bundle args = new Bundle();
                switch (action) {
                    case AccessibilityNodeInfo.ACTION_SET_SELECTION:
                        args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, i0);
                        args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, i1);
                        break;
                    case AccessibilityNodeInfo.ACTION_SET_TEXT:
                        args.putCharSequence(
                                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                        break;
                    default:
                        if (action == android.R.id.accessibilityActionSetProgress) {
                            args.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,
                                    Float.intBitsToFloat(i0));
                        }
                        break;
                }
                // AOSP: a view with a provider hands even its own node's actions to it.
                final AccessibilityNodeProvider provider = view.getAccessibilityNodeProvider();
                final int virtualId = NodeIds.virtualId(id);
                if (provider != null) {
                    return provider.performAction(virtualId, action, args);
                }
                return virtualId == NodeIds.HOST && view.performAccessibilityAction(action, args);
            }
        }, Boolean.FALSE);
        return done;
    }

    /**
     * The bridge's listening state: whether assistive technologies listen, to which event
     * types, and whether one asked for the tree yet.
     */
    static void onState(final boolean listening, final int mask, final boolean queried) {
        sActive = listening || queried;
        sMask = listening ? mask : 0;
        sMain.post(new Runnable() {
            @Override
            public void run() {
                AccessibilityManager.setState(listening, mask);
            }
        });
    }

    private static <T> T onMainThread(Callable<T> task, T fallback) {
        final FutureTask<T> future = new FutureTask<>(task);
        sMain.postAtFrontOfQueue(future);
        try {
            return future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(false);
            if (!sLoggedTimeout) {
                sLoggedTimeout = true;
                Log.w(TAG, "main thread busy: an accessibility query timed out");
            }
            return fallback;
        } catch (ExecutionException e) {
            Log.w(TAG, "accessibility query failed", e.getCause());
            return fallback;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fallback;
        }
    }
}
