package droiduin.display;

import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.WindowManagerGlobal;

import droiduin.view.TouchTrace;
import droiduin.view.ViewRoot;

/**
 * The main thread's Wayland connection (Rust {@code natives/display.rs}). The display fd sits
 * in the main Looper's epoll; when it is readable, the Looper's {@code nativePollOnce} reads
 * the events and calls the static {@code on*} methods below, which route them to their
 * {@link Surface}: an Activity {@link Window} or a {@link SubWindow}. All calls happen on the
 * main thread, but {@link #logMainStack}.
 *
 * <p>Input goes through the app's window stack ({@link WindowManagerGlobal}) first, as
 * Android's input dispatcher does: keys go to the topmost focusable window, whichever surface
 * the compositor gave keyboard focus to (never a dialog: a subsurface gets none), and a press
 * on a window below a touch-modal one (a dialog or focusable popup) becomes an outside touch
 * for that window and is consumed, with the rest of its gesture.
 *
 * <p>Back reaches the key target as a Back key press from Droiduin's title bar
 * ({@link #onBack}), the mouse's back button and a touchpad swipe ({@link BackKeys}); the
 * mouse's back and forward buttons are keys only, as Android's cursor input mapper makes
 * them, never a pointer press.
 */
public final class Bridge {
    private static final String TAG = "Bridge";
    private static Surface[] sWindows = new Surface[0];
    /** The connection is up. */
    private static boolean sConnected;
    /** The app has started ({@link #startupDone}). */
    private static boolean sStarted;

    /** The surface with keyboard focus, or null: game controllers' input goes there. */
    private static Surface sFocused;

    /** Key repeat from the seat ({@code wl_keyboard.repeat_info}); rate 0 = no repeat. */
    static int sRepeatRate = 25;
    static int sRepeatDelayMs = 600;

    private Bridge() {}

    /**
     * A connection to a display that droiduin-system passed with an activity start, for a
     * process started without one ({@link #offer}); main thread only.
     */
    private static android.os.ParcelFileDescriptor sOffered;

    /**
     * Connects on the calling thread, which must own the prepared Looper: over the offered
     * connection, if any, else to the display the environment names.
     */
    static boolean connect() {
        int socket = -1;
        if (sOffered != null) {
            socket = sOffered.detachFd();
            sOffered = null;
        }
        sConnected = nConnect(Looper.myQueue(), socket);
        if (sConnected && sStarted) {
            nStartupDone();
        }
        if (sConnected) {
            // A process that stays after its last window closed (it hosts components for
            // other apps) draws again: a new task's window, a service's overlay.
            droiduin.view.Frames.resume();
        }
        return sConnected;
    }

    /**
     * Main thread: keeps {@code socket}, a connection droiduin-system made to the display of
     * the app that started an activity here, for the next window when this process has no
     * display of its own (it was started headless, for a service or provider, before any
     * caller with a display): its windows then open there, as an Android process shows any
     * activity that starts in it. Unused when already connected.
     */
    static void offer(android.os.ParcelFileDescriptor socket) {
        if (sConnected || "1".equals(System.getProperty("droiduin.headless"))) {
            close(socket);
            return;
        }
        close(sOffered);
        sOffered = socket;
    }

    private static void close(android.os.ParcelFileDescriptor socket) {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (java.io.IOException e) {
            // Nothing to do.
        }
    }

    /**
     * Whether windows can open on a display: the connection is up or can be made (not a
     * {@code droiduin.headless} run, and a display named by {@code WAYLAND_DISPLAY} or
     * offered with an activity start).
     */
    static boolean hasDisplay() {
        return sConnected || !"1".equals(System.getProperty("droiduin.headless"))
                && (sOffered != null || System.getenv("WAYLAND_DISPLAY") != null);
    }

    /**
     * Connects (main thread) for a window opened without the task's (an overlay), unless the
     * app has no display ({@link #hasDisplay}), or draws for a snapshot or the explorer.
     * Whether the connection is up.
     */
    static boolean connectForOverlay() {
        if (sConnected) {
            return true;
        }
        if (!hasDisplay() || System.getProperty("droiduin.snapshot") != null
                || droiduin.explore.Explorer.ENABLED) {
            return false;
        }
        return connect();
    }

    /**
     * Main thread, right before its Looper runs: the app has started (its Application and
     * first activity created). Until then the display gives a stalled main thread a longer
     * grace before it counts as not responding, and answers the compositor's pings for it.
     */
    public static void startupDone() {
        sStarted = true;
        if (sConnected) {
            nStartupDone();
        }
    }

    /** Whether the connection is up. */
    static boolean connected() {
        return sConnected;
    }

    /** Destroys every window and closes the connection; before the Looper quits. */
    static void disconnect() {
        nDisconnect();
        sWindows = new Surface[0];
        sFocused = null;
        sConnected = false;
    }

    /**
     * Opens a toplevel for {@code window} of app {@code packageName} (its {@code app_id} is
     * the app's desktop file id), sized by the app's size mode and the window defaults the
     * Hub sets: {@code widthDp} x {@code heightDp} is its remembered size (0 x 0: none),
     * {@code maximized} whether it was maximized then. With {@code dialog} (its first
     * activity is a dialog) it opens of fixed size, cropped to all of its content
     * ({@link #setCrop}). Returns its id, or -1.
     */
    static int createWindow(Window window, String title, String packageName, int widthDp,
            int heightDp, boolean maximized, boolean dialog) {
        return register(nCreateWindow(title, packageName, widthDp, heightDp, maximized,
                dialog), window);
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
     * Shows only {@code rect} (px in its content) of toplevel {@code id}, in a window of that
     * size the user can't resize, while the content keeps its size; {@code card} (in
     * {@code rect}) is what the window's geometry is, or with Droiduin's title bar, all that
     * it shows. Null shows all of it again. A dialog that is its task's root gets a window of
     * its own size this way.
     */
    static void setCrop(int id, android.graphics.Rect rect, android.graphics.Rect card) {
        if (rect == null) {
            nSetCrop(id, 0, 0, 0, 0, 0, 0, 0, 0);
        } else {
            nSetCrop(id, rect.left, rect.top, rect.width(), rect.height(), card.left,
                    card.top, card.width(), card.height());
        }
    }

    /**
     * Opens a dialog of window {@code parent} (a subsurface of it) with its content at
     * {@code frame}, px in the parent, and {@code insets} (px) of surface around the content;
     * returns its id, or -1.
     */
    static int createDialog(SubWindow window, int parent, android.graphics.Rect frame,
            android.graphics.Rect insets) {
        return register(nCreateDialog(parent, frame.left, frame.top, frame.width(),
                frame.height(), insets.left, insets.top, insets.right, insets.bottom), window);
    }

    /** Retitles an Activity's toplevel. */
    static void setTitle(int id, String title) {
        nSetTitle(id, title);
    }

    /** Asks the compositor to focus toplevel {@code id} (xdg-activation). */
    static void activate(int id) {
        nActivate(id);
    }

    /**
     * Makes toplevel {@code id} a child ({@code modal}: a modal one) of the toplevel another
     * process exported as {@code handle} (xdg-foreign), or of none (null). Whether the
     * compositor ties them.
     */
    static boolean setForeignParent(int id, String handle, boolean modal) {
        return nSetForeignParent(id, handle, modal);
    }

    /** This process's task window's xdg-foreign handle; null before it is exported. */
    static String parentHandle() {
        return nParentHandle();
    }

    /** Asks the compositor to minimize toplevel {@code id} (xdg_toplevel.set_minimized). */
    static void minimize(int id) {
        nMinimize(id);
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

    /**
     * Opens an overlay window ("display over other apps") of app {@code packageName}: a
     * toplevel of its own, undecorated, of {@code width} x {@code height} px of content and,
     * without {@code input}, an empty input region. Returns its id, or -1.
     */
    static int createOverlay(SubWindow window, String title, String packageName, int width,
            int height, boolean input) {
        return register(nCreateOverlay(title, packageName, width, height, input), window);
    }

    /**
     * The density a new window opens at before the compositor names its scale (the outputs'
     * scale and the render scale); 0 when not connected.
     */
    static float initialDensity() {
        return nInitialDensity();
    }

    /** Resizes overlay {@code id} to {@code width} x {@code height} px of content. */
    static boolean resizeOverlay(int id, int width, int height) {
        return nResizeOverlay(id, width, height);
    }

    /** Gives overlay {@code id} input over its whole surface, or none. */
    static void setOverlayInput(int id, boolean input) {
        nSetOverlayInput(id, input);
    }

    /**
     * Gives dialog {@code id} input over its content (not its insets), or none (the pointer
     * goes to the windows below).
     */
    static void setDialogInput(int id, boolean input) {
        nSetDialogInput(id, input);
    }

    /** Starts the compositor's interactive move of overlay {@code id} for the latest press. */
    static void moveOverlay(int id) {
        nMoveOverlay(id);
    }

    /** Asks for pointer capture for window {@code id} or releases it; false: refused. */
    static boolean setPointerCapture(int id, boolean on) {
        return nSetPointerCapture(id, on);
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

    /** Moves and resizes a dialog's content to {@code frame}, px in its parent. */
    static boolean placeDialog(int id, android.graphics.Rect frame) {
        return nPlaceDialog(id, frame.left, frame.top, frame.width(), frame.height());
    }

    /**
     * Stacks subsurface window {@code id} directly below {@code sibling}, a subsurface of the
     * same parent; applies with the parent's next commit.
     */
    static void placeBelow(int id, int sibling) {
        nPlaceBelow(id, sibling);
    }

    /** See {@link KeyboardLayouts#read}: the active index, then five strings per layout. */
    static String[] keyboardLayouts() {
        return nKeyboardLayouts();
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

    /**
     * Shows toplevel {@code id}'s starting window until its first frame: {@code argb} with the
     * picture {@code picture} ({@link droiduin.graphics.DisplayList#recordPicture}, handed over;
     * 0 for none) centered on it.
     */
    static void setStarting(int id, int argb, long picture) {
        nSetStarting(id, argb, picture);
    }

    /**
     * Paints toplevel {@code id}'s title bar in {@code argb} (0 or translucent: the neutral
     * bar) and re-reads the night mode.
     */
    static void setCaptionColor(int id, int argb) {
        nSetCaptionColor(id, argb);
    }

    /** {@link BackKeys}' bits from the Hub's switches. */
    static int backKeys() {
        return nBackKeys();
    }

    /** Whether the app's primary mouse button is a finger: its Touch input switch. */
    static boolean touchInput() {
        return nTouchInput();
    }

    /**
     * What key {@code keyCode} going down for window {@code window} is ({@link KeyTaps}): -3
     * the key mapping's own (a joystick direction, mouse-look's toggle), whose release goes
     * to {@link #keyUp}, -2 a key for the app, -1 the key mapping editor's, else the toplevel
     * it touches, at the px written to {@code at}.
     */
    static int keyTap(int window, int keyCode, float[] at) {
        return nKeyTap(window, keyCode, at);
    }

    /** A key {@link #keyTap} answered -3 for went up. */
    static void keyUp(int keyCode) {
        nKeyUp(keyCode);
    }

    /**
     * A game controller's left stick, right stick and D-pad hat as they are now (each axis
     * -1..1, 0 at rest), for the key mapping of focused window {@code window}. Returns which
     * of them are not the app's: bit 0 the left stick, 1 the right, 2 the hat.
     */
    static int padSticks(int window, float lx, float ly, float rx, float ry, float hx,
            float hy) {
        return nPadSticks(window, lx, ly, rx, ry, hx, hy);
    }

    /** A touch point made here ({@link KeyTaps}), as one the compositor delivered. */
    static void touch(int id, int kind, int pointer, float x, float y, long time) {
        onTouch(id, kind, pointer, x, y, time);
    }

    /** Destroys a sub-window surface (and, natively, any still open on top of it). */
    static void destroy(int id) {
        if (window(id) != null) {
            if (sWindows[id] == sFocused) {
                sFocused = null;
            }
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
            sConnected = false;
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

    private static void onVisibility(int id, boolean visible) {
        if (window(id) instanceof Window main) {
            main.onVisibility(visible);
        }
    }

    private static void onFocus(int id, boolean focused) {
        Surface w = window(id);
        if (focused) {
            sFocused = w;
        } else if (w == sFocused) {
            sFocused = null;
        }
        if (!focused) {
            // Before the window forgets its touches: the keys' releases go with the focus.
            KeyTaps.cancel();
        }
        if (w != null) {
            w.onFocus(focused);
        }
        if (focused && w != null) {
            // Game controllers are read once a window can get their input.
            Gamepads.start();
        }
    }

    /** The surface with keyboard focus, or null. */
    static Surface focused() {
        return sFocused != null && sFocused.root() != null ? sFocused : null;
    }

    /** Window {@code id} got or lost pointer capture ({@link PointerCapture}). */
    private static void onPointerCapture(int id, boolean captured) {
        Surface w = window(id);
        if (w != null && w.root() != null) {
            w.input().captureChanged(w.root());
            w.root().pointerCaptureChanged(captured);
        }
    }

    /**
     * {@code kind}: 0 enter, 1 leave, 2 motion, 3 button down, 4 button up, 5 captured motion
     * ({@code x}, {@code y}: the device's unaccelerated deltas); {@code metaState}:
     * the keyboard's modifiers at the event; {@code time}: when it happened
     * ({@link android.os.SystemClock#uptimeMillis} clock, as for every input upcall).
     */
    private static void onPointer(int id, int kind, float x, float y, int button,
            int metaState, long time) {
        Surface w = window(id);
        final boolean trace = TouchTrace.ON && (kind == 3 || kind == 4);
        if (trace) {
            traceArrival(id, w, (kind == 3 ? "pointer press (mouse, button 0x"
                    : "pointer release (mouse, button 0x") + Integer.toHexString(button)
                    + (button == 0x110 ? ", tool finger)" : ", tool mouse)"), x, y);
        }
        if (w != null && (kind == 3 || kind == 4) && sideButton(w, kind == 3, button, time)) {
            if (trace) {
                TouchTrace.log("dispatch: a back/forward side button: a key, not a touch");
            }
            return;
        }
        // Taken before the press: a touch-modal window may close on its ACTION_OUTSIDE.
        final String above = trace ? traceAbove(w) : null;
        if (w != null && !blocked(w, kind == 3, kind == 4, kind == 2)) {
            if (trace) {
                traceInput(w, true);
            }
            w.input().pointer(w.root(), kind, x - w.insetLeft(), y - w.insetTop(), button,
                    metaState, time);
        } else if (trace) {
            traceDrop(id, w, kind == 3, above);
        }
    }

    /**
     * A scroll at {@code (x, y)}: {@code dx}/{@code dy} in px (positive: right, down) and
     * wheel detents {@code stepsX}/{@code stepsY} (0 for smooth sources); {@code finger}: a
     * touchpad (or other continuous) source, which ends its scroll with {@code stop};
     * {@code metaState}: the keyboard's modifiers at the event.
     */
    private static void onScroll(int id, float x, float y, float dx, float dy, int stepsX,
            int stepsY, boolean finger, boolean stop, int metaState, long time) {
        Surface w = window(id);
        if (w != null && !WindowManagerGlobal.getInstance().isTouchBlocked(w.root())
                && w.input().scroll(w.root(), x - w.insetLeft(), y - w.insetTop(), dx, dy,
                        stepsX, stepsY, finger, stop, metaState, time)) {
            if (Log.DIAGNOSTICS) {
                Log.i(TAG, "Back from a touchpad swipe");
            }
            final long now = SystemClock.uptimeMillis();
            key(w, true, KeyEvent.KEYCODE_BACK, 0, now);
            key(w, false, KeyEvent.KEYCODE_BACK, 0, now);
        }
    }

    /** Frames per thread in {@link #logMainStack}'s other threads. */
    private static final int OTHER_FRAMES = 16;

    /**
     * Logs the main thread's stack while it does not respond, as Android's ANR traces keep
     * it; called by the natives on a thread of their own when the main thread stalls past the
     * threshold, and when the not-responding prompt shows. When the main thread waits (for a
     * lock, a future, or in native code), the other threads' stacks follow: one of them holds
     * what it waits for.
     */
    private static void logMainStack() {
        Thread main = Looper.getMainLooper().getThread();
        StackTraceElement[] stack = main.getStackTrace();
        Thread.State state = main.getState();
        StringBuilder sb = new StringBuilder("main thread stack (").append(state).append("):");
        append(sb, stack, stack.length);
        boolean waits = state != Thread.State.RUNNABLE
                || stack.length > 0 && stack[0].isNativeMethod();
        if (waits) {
            for (java.util.Map.Entry<Thread, StackTraceElement[]> e
                    : Thread.getAllStackTraces().entrySet()) {
                Thread t = e.getKey();
                if (t == main || t == Thread.currentThread() || e.getValue().length == 0) {
                    continue;
                }
                sb.append("\n\"").append(t.getName()).append("\" (").append(t.getState())
                        .append("):");
                append(sb, e.getValue(), OTHER_FRAMES);
            }
        }
        Log.w("droiduin", sb.toString());
    }

    private static void append(StringBuilder sb, StackTraceElement[] stack, int max) {
        int n = Math.min(stack.length, max);
        for (int i = 0; i < n; i++) {
            sb.append("\n\tat ").append(stack[i]);
        }
        if (n < stack.length) {
            sb.append("\n\t... ").append(stack.length - n).append(" more");
        }
    }

    /** Droiduin's title bar Back button: a Back key press and release. */
    private static void onBack(int id) {
        Surface w = window(id);
        if (w != null) {
            final long now = SystemClock.uptimeMillis();
            key(w, true, KeyEvent.KEYCODE_BACK, 0, now);
            key(w, false, KeyEvent.KEYCODE_BACK, 0, now);
        }
    }

    /** The size menu's App info: the app's page in the Hub. */
    private static void onAppInfo(int id) {
        Surface w = window(id);
        if (w != null && w.root() != null) {
            droiduin.app.HostIntents.openAppInfo(w.root().getView().getContext()
                    .getPackageName());
        }
    }

    /** The size menu's Foldable preview: the hinge's posture, 0 when it is off. */
    private static void onFold(int id, int posture) {
        if (window(id) instanceof Window w) {
            w.onFold(posture);
        }
    }

    /** The size menu chose another size: the app restarts at it ({@link Window#onRestart}). */
    private static void onRestart(int id) {
        if (window(id) instanceof Window w) {
            w.onRestart();
        }
    }

    /**
     * The key mapping editor opened over window {@code id}, or closed: while it is open the
     * app gets no input, and what it held is cancelled.
     */
    private static void onKeyEditing(int id, boolean editing) {
        KeyTaps.setEditing(editing);
        if (editing) {
            KeyTaps.cancel();
            final Surface w = window(id);
            if (w != null && w.root() != null) {
                w.input().cancel(w.root());
            }
        }
    }

    /**
     * The app's key mapping settings changed outside this process (the Hub); from the
     * settings watcher's thread. The display follows them on the main thread.
     */
    private static void onKeyMappingChanged() {
        new android.os.Handler(Looper.getMainLooper()).post(Bridge::nSyncKeyMapping);
    }

    /**
     * The Hub asked for the app's key mapping editor (its button, for a window without
     * Droiduin's title bar and its menu); from the settings watcher's thread. The display
     * opens it over the app's window on the main thread.
     */
    private static void onKeyEditRequested() {
        new android.os.Handler(Looper.getMainLooper()).post(Bridge::nEditKeyMapping);
    }

    /** Linux mouse buttons: side and back are Back, extra and forward are Forward. */
    private static final int BTN_SIDE = 0x113;
    private static final int BTN_EXTRA = 0x114;
    private static final int BTN_FORWARD = 0x115;
    private static final int BTN_BACK = 0x116;

    /**
     * A back or forward mouse button: Android's {@code KEYCODE_BACK} or
     * {@code KEYCODE_FORWARD} press or release for the key target (the back button only when
     * the Hub's switch is on). Whether {@code button} was one.
     */
    private static boolean sideButton(Surface w, boolean down, int button, long time) {
        int keyCode;
        if (button == BTN_SIDE || button == BTN_BACK) {
            if (!BackKeys.mouse()) {
                return true;
            }
            keyCode = KeyEvent.KEYCODE_BACK;
        } else if (button == BTN_EXTRA || button == BTN_FORWARD) {
            keyCode = KeyEvent.KEYCODE_FORWARD;
        } else {
            return false;
        }
        key(w, down, keyCode, 0, time);
        return true;
    }

    /** A key press or release for {@code w}'s key target, as from the keyboard. */
    private static void key(Surface w, boolean pressed, int keyCode, int scanCode, long time) {
        Keyboard.key(w, pressed, keyCode, scanCode, 0, -1, false, time);
    }

    /** {@code kind}: 0 down, 1 motion, 2 up, 3 cancel (all points; no {@code time}). */
    private static void onTouch(int id, int kind, int pointer, float x, float y, long time) {
        Surface w = window(id);
        final boolean trace = TouchTrace.ON && (kind == 0 || kind == 2);
        if (trace) {
            traceArrival(id, w, (kind == 0 ? "touch down" : "touch up")
                    + " (touchscreen, point " + pointer + ", tool finger)", x, y);
        }
        final String above = trace ? traceAbove(w) : null;
        if (w != null && !blocked(w, kind == 0, kind == 2 || kind == 3, kind == 1)) {
            if (trace) {
                traceInput(w, false);
            }
            w.input().touch(w.root(), kind, pointer, x - w.insetLeft(), y - w.insetTop(), time);
        } else if (trace) {
            traceDrop(id, w, kind == 0, above);
        }
    }

    // ---- touch trace (detailed logs; TouchTrace) ----

    /** A press or release ({@code what}) arrived on window {@code id} at surface px x, y. */
    private static void traceArrival(int id, Surface w, String what, float x, float y) {
        TouchTrace.log("in: " + what + " on window " + id + " "
                + (w != null ? w.describe() : "(none)") + " at " + x + "," + y
                + (w != null ? " -> " + (x - w.insetLeft()) + "," + (y - w.insetTop()) : ""));
    }

    /** The windows above {@code w}'s root ({@link WindowManagerGlobal#describeAbove}). */
    private static String traceAbove(Surface w) {
        return w != null && w.root() != null
                ? WindowManagerGlobal.getInstance().describeAbove(w.root()) : "";
    }

    /**
     * Why a traced press or release on window {@code id} never reached its input;
     * {@code above}: the windows above it before the press.
     */
    private static void traceDrop(int id, Surface w, boolean down, String above) {
        if (w == null) {
            TouchTrace.log("dispatch: dropped: no window found for id " + id);
        } else if (down) {
            TouchTrace.log("dispatch: dropped: a touch-modal window above takes the press as"
                    + " ACTION_OUTSIDE" + above);
        } else {
            TouchTrace.log("dispatch: dropped: its press went to a touch-modal window above");
        }
    }

    /** What {@code w}'s input does with a traced event short of its root's dispatch. */
    private static void traceInput(Surface w, boolean pointer) {
        final ViewRoot root = w.root();
        if (root == null) {
            TouchTrace.log("dispatch: dropped: no view root on the window yet");
        } else if (pointer && root.hasPointerCapture()) {
            TouchTrace.log("dispatch: the pointer is captured: captured motion to the focused"
                    + " view, no DOWN/UP");
        }
    }

    /** {@code unicode} is -1 when the layout produced no printable character. */
    private static void onKey(int id, boolean pressed, int keyCode, int scanCode, int metaState,
            int unicode, long time) {
        Surface w = window(id);
        if (w != null && !KeyTaps.key(w, pressed, keyCode, time)) {
            Keyboard.key(w, pressed, keyCode, scanCode, metaState, unicode, true, time);
        }
    }

    /** The window whose root gets the keys the compositor delivers to {@code w} now. */
    static Surface keySurface(Surface w) {
        ViewRoot target = WindowManagerGlobal.getInstance().keyTarget(w.root());
        Surface t = target != w.root() ? surfaceOf(target) : null;
        return t != null ? t : w;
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

    /** The keyboard's keymap or active layout changed. */
    private static void onKeyboardLayout() {
        droiduin.app.HostInputMethod.layoutChanged();
    }

    /** Another client set the selection (clipboard). */
    private static void onSelection() {
        Clipboard.hostChanged();
    }

    private static native boolean nConnect(android.os.MessageQueue queue, int socket);

    private static native void nDisconnect();

    private static native int nCreateWindow(String title, String packageName, int widthDp,
            int heightDp, boolean maximized, boolean dialog);

    private static native int[] nSetShape(int id, int orientation, float minAspect,
            float maxAspect, boolean resizeable, boolean notify);

    private static native void nSetCrop(int id, int x, int y, int width, int height,
            int cardX, int cardY, int cardWidth, int cardHeight);

    private static native void nSetTitle(int id, String title);

    private static native boolean nSetForeignParent(int id, String handle, boolean modal);

    private static native String nParentHandle();

    private static native void nActivate(int id);
    private static native void nMinimize(int id);

    private static native void nStartupDone();

    private static native void nActivateWith(int id, String token);

    private static native int[] nOutput(int id);

    private static native void nPoll(int timeoutMs);

    private static native boolean nSubmit(int window, long picture);

    private static native int nCreateDialog(int parent, int x, int y, int width, int height,
            int insetLeft, int insetTop, int insetRight, int insetBottom);

    private static native int nCreatePopup(int parent, int anchorX, int anchorY,
            int anchorWidth, int anchorHeight, int anchor, int gravity, int offsetX, int offsetY,
            int width, int height, int flags, int insetLeft, int insetTop, int insetRight,
            int insetBottom);

    private static native int nCreateOverlay(String title, String packageName, int width,
            int height, boolean input);

    private static native float nInitialDensity();

    private static native boolean nResizeOverlay(int id, int width, int height);

    private static native void nSetOverlayInput(int id, boolean input);

    private static native void nSetDialogInput(int id, boolean input);

    private static native void nMoveOverlay(int id);

    private static native boolean nSetPointerCapture(int id, boolean on);

    private static native void nSetCursor(int type);

    private static native void nSetCursorImage(int window, int[] argb, int width, int height,
            int hotX, int hotY);

    private static native boolean nReposition(int id, int anchorX, int anchorY,
            int anchorWidth, int anchorHeight, int anchor, int gravity, int offsetX, int offsetY,
            int width, int height);

    private static native boolean nPlaceDialog(int id, int x, int y, int width, int height);

    private static native void nPlaceBelow(int id, int sibling);

    private static native void nDestroy(int id);

    private static native void nIdleInhibit(int id, boolean on);

    private static native void nSetStarting(int id, int argb, long picture);

    private static native void nSetOpaque(int id, boolean opaque, boolean holes);

    private static native boolean nTextInputAvailable();

    private static native String[] nKeyboardLayouts();

    private static native void nSetCaptionColor(int id, int argb);

    private static native int nBackKeys();

    private static native boolean nTouchInput();

    private static native int nKeyTap(int window, int keyCode, float[] at);

    private static native void nKeyUp(int keyCode);

    private static native int nPadSticks(int window, float lx, float ly, float rx, float ry,
            float hx, float hy);

    private static native void nSyncKeyMapping();

    private static native void nEditKeyMapping();

    private static native void nSetTextInput(int window, int inputType, int imeOptions,
            String text, int selStart, int selEnd, int x, int y, int width, int height);
}
