package droiduin.a11y;

import android.view.View;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Iterator;

/**
 * Accessibility node ids, as the AT-SPI bridge exports them: a view's accessibility id in
 * the low 32 bits, and the virtual descendant id ({@code AccessibilityNodeProvider}; -1,
 * {@code HOST_VIEW_ID}, for the view itself) in the high 32 bits. 0 is the application,
 * -1 no node. Views get their id the first time accessibility asks for it.
 */
public final class NodeIds {
    public static final long APP = 0;
    public static final int HOST = android.view.accessibility.AccessibilityNodeProvider.HOST_VIEW_ID;

    private static final HashMap<Integer, WeakReference<View>> sViews = new HashMap<>();
    private static int sNext = 1;
    /** Map size at which collected views are swept out next. */
    private static int sSweepAt = 1024;

    private NodeIds() {
    }

    /** A new accessibility id for {@code view} ({@code View.getAccessibilityViewId}). */
    public static synchronized int register(View view) {
        if (sViews.size() >= sSweepAt) {
            for (Iterator<WeakReference<View>> it = sViews.values().iterator(); it.hasNext();) {
                if (it.next().get() == null) {
                    it.remove();
                }
            }
            sSweepAt = Math.max(1024, sViews.size() * 2);
        }
        final int id = sNext++;
        sViews.put(id, new WeakReference<>(view));
        return id;
    }

    /** The node of {@code view} or its virtual descendant; -1 without a view. */
    public static long of(View view, int virtualId) {
        if (view == null) {
            return -1;
        }
        return ((long) virtualId << 32) | (view.getAccessibilityViewId() & 0xffffffffL);
    }

    /** The view of node {@code id}, null once it is gone. */
    static synchronized View view(long id) {
        final WeakReference<View> ref = sViews.get((int) id);
        return ref != null ? ref.get() : null;
    }

    static int virtualId(long id) {
        return (int) (id >>> 32);
    }
}
