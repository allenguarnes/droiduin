package droiduin.view;

import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import java.util.ArrayList;

/**
 * Where each press and release went, for detailed logs ({@link Log#DIAGNOSTICS}): one line
 * when it arrives on a surface ({@code droiduin.display.Bridge}), one for the window root it
 * was dispatched to or what dropped it before the views, and one naming the deepest view whose
 * {@code dispatchTouchEvent} returned true (or "unhandled"), with every ViewGroup whose
 * {@code onInterceptTouchEvent} returned true on the way down ({@link ViewGroup}'s dispatch
 * reports both). Only ACTION_DOWN and ACTION_UP are traced. With detailed logs off every hook
 * is one check of the constant {@link #ON}. Main thread only.
 */
public final class TouchTrace {
    /** Detailed logs are on: the hooks trace. */
    public static final boolean ON = Log.DIAGNOSTICS;
    private static final String TAG = "Touch";

    /** A traced event is being dispatched to the views. */
    private static boolean sActive;
    /** The deepest view that took the traced event so far: the first one reported. */
    private static View sHandler;
    private static final ArrayList<View> sIntercepts = ON ? new ArrayList<>() : null;

    private TouchTrace() {}

    public static void log(String message) {
        Log.i(TAG, message);
    }

    /** Whether {@code ev} is traced: a pointer's or touch's ACTION_DOWN or ACTION_UP. */
    public static boolean traced(MotionEvent ev) {
        final int action = ev.getActionMasked();
        return action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP;
    }

    /** "DOWN"/"UP" with the event's source and tool type. */
    public static String name(MotionEvent ev) {
        final int source = ev.getSource();
        final String src = source == InputDevice.SOURCE_MOUSE ? "mouse"
                : source == InputDevice.SOURCE_TOUCHSCREEN ? "touchscreen"
                : "source 0x" + Integer.toHexString(source);
        return (ev.getActionMasked() == MotionEvent.ACTION_DOWN ? "DOWN" : "UP") + " (" + src
                + ", tool " + tool(ev.getToolType(0)) + ")";
    }

    private static String tool(int type) {
        switch (type) {
            case MotionEvent.TOOL_TYPE_FINGER: return "finger";
            case MotionEvent.TOOL_TYPE_MOUSE: return "mouse";
            case MotionEvent.TOOL_TYPE_STYLUS: return "stylus";
            case MotionEvent.TOOL_TYPE_ERASER: return "eraser";
            default: return Integer.toString(type);
        }
    }

    /** A traced event goes to {@code root}'s views. */
    static void begin() {
        sActive = true;
        sHandler = null;
        sIntercepts.clear();
    }

    /** {@code group}'s {@code onInterceptTouchEvent} returned true for the traced event. */
    public static void intercepted(ViewGroup group) {
        if (sActive) {
            sIntercepts.add(group);
        }
    }

    /** {@code view}'s {@code dispatchTouchEvent} returned true for the traced event. */
    public static void handled(View view) {
        if (sActive && sHandler == null) {
            sHandler = view;
        }
    }

    /** The traced event went through {@code root}'s views; logs where it ended. */
    static void end(MotionEvent ev, View root, boolean handled) {
        sActive = false;
        final View handler = sHandler != null ? sHandler : handled ? root : null;
        final StringBuilder b = new StringBuilder("views: ").append(name(ev)).append(' ');
        if (handler != null) {
            b.append("handled by ").append(describe(handler));
        } else {
            b.append("unhandled");
        }
        for (int i = 0; i < sIntercepts.size(); i++) {
            b.append(i == 0 ? "; intercepted by " : ", ").append(describe(sIntercepts.get(i)));
        }
        sHandler = null;
        sIntercepts.clear();
        log(b.toString());
    }

    /** A view's class, id entry name and bounds in its window, px. */
    public static String describe(View v) {
        final StringBuilder b = new StringBuilder(v.getClass().getName());
        final int id = v.getId();
        if (id != View.NO_ID) {
            b.append(" id/");
            try {
                b.append(v.getResources().getResourceEntryName(id));
            } catch (RuntimeException e) {
                b.append("0x").append(Integer.toHexString(id));
            }
        }
        final int[] at = new int[2];
        v.getLocationInWindow(at);
        return b.append(" [").append(at[0]).append(',').append(at[1]).append("][")
                .append(at[0] + v.getWidth()).append(',').append(at[1] + v.getHeight())
                .append(']').toString();
    }
}
