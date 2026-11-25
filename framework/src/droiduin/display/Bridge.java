package droiduin.display;

import android.os.Looper;
import android.view.WindowManagerGlobal;

import droiduin.view.ViewRoot;

/**
 * The main thread's Wayland connection (Rust {@code natives/display.rs}). The display fd sits
 * in the main Looper's epoll; when it is readable, the Looper's {@code nativePollOnce} reads
 * the events and calls the static {@code on*} methods below, which route them to their
 * {@link Surface}: an Activity {@link Window} or a {@link SubWindow}. All calls happen on the
 * main thread.
 *
 * <p>Input goes through the app's window stack ({@link WindowManagerGlobal}) first, as
 * Android's input dispatcher does: keys go to the topmost focusable window, whichever surface
 * the compositor gave keyboard focus to (never a dialog: a subsurface gets none), and a press
 * on a window below a touch-modal one (a dialog or focusable popup) becomes an outside touch
 * for that window and is consumed, with the rest of its gesture.
 */
final class Bridge {
    private static Surface[] sWindows = new Surface[0];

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
        sWindows = new Surface[0];
    }

    /**
     * Opens a toplevel for {@code window} of app {@code packageName} (its {@code app_id} is
     * the app's desktop file id), sized by the app's size mode and the window defaults the
     * Hub sets: {@code widthDp} x {@code heightDp} is its remembered size (0 x 0: none),
     * {@code maximized} whether it was maximized then. Returns its id, or -1.
     */
    static int createWindow(Window window, String title, String packageName, int widthDp,
            int heightDp, boolean maximized) {
        return register(nCreateWindow(title, packageName, widthDp, heightDp, maximized),
                window);
    }

    /**
     * Locks toplevel {@code id} to the shape the app's size mode gives an activity with these
     * {@code ActivityInfo} values. Returns the window's new {@code [width, height]} px when
     * its size changed, else null; with {@code notify} the change also arrives as a configure.
     */
    static int[] setShape(int id, int orientation, float minAspect, float maxAspect,
            boolean resizeable, boolean notify) {
        return nSetShape(id, orientation, minAspect, maxAspect, resizeable, notify);
    }

    /**
     * Opens a dialog of window {@code parent} (a subsurface of it) at {@code frame}, px in the
     * parent; returns its id, or -1.
     */
    static int createDialog(SubWindow window, int parent, android.graphics.Rect frame) {
        return register(nCreateDialog(parent, frame.left, frame.top, frame.width(),
                frame.height()), window);
    }

    /** Retitles an Activity's toplevel. */
    static void setTitle(int id, String title) {
        nSetTitle(id, title);
    }

    /** Asks the compositor to focus toplevel {@code id} (xdg-activation). */
    static void activate(int id) {
        nActivate(id);
    }

    /** Asks the compositor to focus toplevel {@code id} with a handed-over activation token. */
    static void activate(int id, String token) {
        nActivateWith(id, token);
    }

    /**
     * The modes of the output window {@code id} is on: the current mode's index, then width,
     * height and refresh rate (mHz) per mode; null without a display or output.
     */
    static int[] output(int id) {
        return nOutput(id);
    }

    /** The surface whose root draws {@code view} (a decor view), or null. */
    static Surface surfaceOfView(android.view.View view) {
        for (Surface s : sWindows) {
            if (s != null && s.root() != null && s.root().getView() == view) {
                return s;
            }
        }
        return null;
    }

    /**
     * Opens a popup of window {@code parent} with {@code width} x {@code height} px of content
     * and {@code insets} (px) of surface around it. {@code place} is the positioner: anchor
     * rect x, y, width, height, anchor, gravity (xdg_positioner enum values), offset x, y, all
     * px. {@code flags}: 1 grab, 2 no input. Returns its id, or -1.
     */
    static int createPopup(SubWindow window, int parent, int[] place, int width, int height,
            int flags, android.graphics.Rect insets) {
        return register(nCreatePopup(parent, place[0], place[1], place[2], place[3], place[4],
                place[5], place[6], place[7], width, height, flags, insets.left, insets.top,
                insets.right, insets.bottom), window);
    }

    /** Shows {@code PointerIcon} type {@code type} as the cursor. */
    static void setCursor(int type) {
        nSetCursor(type);
    }

    /**
     * Shows a {@code width} x {@code height} ARGB image in window {@code window}'s px as the
     * cursor, with its hot spot at {@code hotX}, {@code hotY}.
     */
    static void setCursorImage(int window, int[] argb, int width, int height, int hotX,
            int hotY) {
        nSetCursorImage(window, argb, width, height, hotX, hotY);
    }

    /** Moves or resizes a popup; {@code place} as for {@link #createPopup}. */
    static boolean reposition(int id, int[] place, int width, int height) {
        return nReposition(id, place[0], place[1], place[2], place[3], place[4], place[5],
                place[6], place[7], width, height);
    }

    /** Moves and resizes a dialog to {@code frame}, px in its parent. */
    static boolean placeDialog(int id, android.graphics.Rect frame) {
        return nPlaceDialog(id, frame.left, frame.top, frame.width(), frame.height());
    }

    static boolean textInputAvailable() {
        return nTextInputAvailable();
    }

    /** See {@link TextInput#serve}; window -1 serves no editor. */
    static void setTextInput(int window, int inputType, int imeOptions, String text,
            int selStart, int selEnd, int x, int y, int width, int height) {
        nSetTextInput(window, inputType, imeOptions, text, selStart, selEnd, x, y, width, height);
    }

    /** Adds ({@code on}) or removes window {@code id}'s idle inhibitor. */
    static void idleInhibit(int id, boolean on) {
        nIdleInhibit(id, on);
    }

    /**
     * Makes window {@code id} opaque (frames start from opaque black, and without
     * {@code holes} the compositor skips what is behind it) or translucent again (frames start
     * transparent).
     */
    static void setOpaque(int id, boolean opaque, boolean holes) {
        nSetOpaque(id, opaque, holes);
    }

    /** Destroys a sub-window surface (and, natively, any still open on top of it). */
    static void destroy(int id) {
        if (window(id) != null) {
            sWindows[id] = null;
            nDestroy(id);
        }
    }

    /** The id of {@code surface}, or -1 if it has none. */
    static int idOf(Surface surface) {
        for (int i = 0; surface != null && i < sWindows.length; i++) {
            if (sWindows[i] == surface) {
                return i;
            }
        }
        return -1;
    }

    /** The id of the surface {@code root} draws into, or -1 (headless, or not shown). */
    static int windowIdOf(ViewRoot root) {
        return idOf(surfaceOf(root));
    }

    private static Surface surfaceOf(ViewRoot root) {
        for (Surface s : sWindows) {
            if (s != null && s.root() == root) {
                return s;
            }
        }
        return null;
    }

    private static int register(int id, Surface window) {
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

    private static Surface window(int id) {
        return id >= 0 && id < sWindows.length ? sWindows[id] : null;
    }

    // ---- upcalls from nativePollOnce / nPoll ----

    private static void onConfigure(int id, int width, int height, float density,
            boolean activated, boolean maximized, boolean floating) {
        Surface w = window(id);
        if (w instanceof Window main) {
            main.onState(maximized, floating);
        }
        if (w != null) {
            w.onConfigure(width, height, density);
        }
    }

    /** Outputs changed: the default display's modes may be different. */
    private static void onOutputs() {
        Output.changed();
    }

    private static void onPosition(int id, int x, int y) {
        Surface w = window(id);
        if (w != null) {
            w.onPosition(x, y);
        }
    }

    private static void onFrame(int id) {
        Surface w = window(id);
        if (w != null) {
            w.mapped = true;
            w.onFrame();
        }
    }

    /** Window {@code -1}: the connection is gone, and with it every window. */
    private static void onClose(int id) {
        if (id < 0) {
            for (Surface w : sWindows.clone()) {
                if (w != null) {
                    w.onClose();
                }
            }
            return;
        }
        Surface w = window(id);
        if (w != null) {
            w.onClose();
        }
    }

    private static void onFocus(int id, boolean focused) {
        Surface w = window(id);
        if (w != null) {
            w.onFocus(focused);
        }
    }

    /**
     * {@code kind}: 0 enter, 1 leave, 2 motion, 3 button down, 4 button up; {@code metaState}:
     * the keyboard's modifiers at the event.
     */
    private static void onPointer(int id, int kind, float x, float y, int button,
            int metaState) {
        Surface w = window(id);
        if (w != null && !blocked(w, kind == 3, kind == 4, kind == 2)) {
            w.input().pointer(w.root(), kind, x - w.insetLeft(), y - w.insetTop(), button,
                    metaState);
        }
    }

    /**
     * A scroll at {@code (x, y)}: {@code dx}/{@code dy} in px (positive: right, down) and
     * wheel detents {@code stepsX}/{@code stepsY} (0 for smooth sources); {@code finger}: a
     * touchpad (or other continuous) source, which ends its scroll with {@code stop};
     * {@code metaState}: the keyboard's modifiers at the event.
     */
    private static void onScroll(int id, float x, float y, float dx, float dy, int stepsX,
            int stepsY, boolean finger, boolean stop, int metaState) {
        Surface w = window(id);
        if (w != null && !WindowManagerGlobal.getInstance().isTouchBlocked(w.root())) {
            w.input().scroll(w.root(), x - w.insetLeft(), y - w.insetTop(), dx, dy, stepsX,
                    stepsY, finger, stop, metaState);
        }
    }

    /** {@code kind}: 0 down, 1 motion, 2 up, 3 cancel (all points). */
    private static void onTouch(int id, int kind, int pointer, float x, float y) {
        Surface w = window(id);
        if (w != null && !blocked(w, kind == 0, kind == 2 || kind == 3, kind == 1)) {
            w.input().touch(w.root(), kind, pointer, x - w.insetLeft(), y - w.insetTop());
        }
    }

    /** {@code unicode} is -1 when the layout produced no printable character. */
    private static void onKey(int id, boolean pressed, int keyCode, int scanCode, int metaState,
            int unicode) {
        Surface w = window(id);
        if (w == null) {
            return;
        }
        ViewRoot target = WindowManagerGlobal.getInstance().keyTarget(w.root());
        Surface t = target != w.root() ? surfaceOf(target) : null;
        if (t != null) {
            t.input().key(target, pressed, keyCode, scanCode, metaState, unicode);
        } else {
            w.input().key(w.root(), pressed, keyCode, scanCode, metaState, unicode);
        }
    }

    /**
     * Whether a press, release or drag on {@code w} is swallowed: a press below a touch-modal
     * window is delivered to that window as an outside touch instead, and the rest of the
     * gesture is dropped.
     */
    private static boolean blocked(Surface w, boolean down, boolean up, boolean move) {
        if (down) {
            w.blockedGesture = w.root() != null
                    && WindowManagerGlobal.getInstance().dispatchOutsideTouch(w.root());
            return w.blockedGesture;
        }
        if (w.blockedGesture && (up || move)) {
            if (up) {
                w.blockedGesture = false;
            }
            return true;
        }
        return false;
    }

    private static void onRepeatInfo(int rate, int delayMs) {
        sRepeatRate = rate;
        sRepeatDelayMs = delayMs;
    }

    /**
     * An input method's edit for the editor served in window {@code id} (one
     * {@code zwp_text_input_v3.done}); cursor -1 when hidden, strings null when absent.
     */
    private static void onTextInput(int id, String preedit, int cursorBegin, int cursorEnd,
            String commit, int deleteBefore, int deleteAfter) {
        android.view.inputmethod.InputMethodManager.get().onTextInput(id, preedit, cursorBegin,
                cursorEnd, commit, deleteBefore, deleteAfter);
    }

    /** Another client set the selection (clipboard). */
    private static void onSelection() {
        Clipboard.hostChanged();
    }

    private static native boolean nConnect(android.os.MessageQueue queue);

    private static native void nDisconnect();

    private static native int nCreateWindow(String title, String packageName, int widthDp,
            int heightDp, boolean maximized);

    private static native int[] nSetShape(int id, int orientation, float minAspect,
            float maxAspect, boolean resizeable, boolean notify);

    private static native void nSetTitle(int id, String title);

    private static native void nActivate(int id);

    private static native void nActivateWith(int id, String token);

    private static native int[] nOutput(int id);

    private static native void nPoll(int timeoutMs);

    private static native boolean nSubmit(int window, long picture);

    private static native int nCreateDialog(int parent, int x, int y, int width, int height);

    private static native int nCreatePopup(int parent, int anchorX, int anchorY,
            int anchorWidth, int anchorHeight, int anchor, int gravity, int offsetX, int offsetY,
            int width, int height, int flags, int insetLeft, int insetTop, int insetRight,
            int insetBottom);

    private static native void nSetCursor(int type);

    private static native void nSetCursorImage(int window, int[] argb, int width, int height,
            int hotX, int hotY);

    private static native boolean nReposition(int id, int anchorX, int anchorY,
            int anchorWidth, int anchorHeight, int anchor, int gravity, int offsetX, int offsetY,
            int width, int height);

    private static native boolean nPlaceDialog(int id, int x, int y, int width, int height);

    private static native void nDestroy(int id);

    private static native void nIdleInhibit(int id, boolean on);

    private static native void nSetOpaque(int id, boolean opaque, boolean holes);

    private static native boolean nTextInputAvailable();

    private static native void nSetTextInput(int window, int inputType, int imeOptions,
            String text, int selStart, int selEnd, int x, int y, int width, int height);
}
