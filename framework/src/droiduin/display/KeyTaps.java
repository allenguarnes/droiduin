package droiduin.display;

/**
 * Key mapping: keyboard keys and game controller buttons the user bound to points of the
 * app's window, for games made for touchscreens (Rust {@code display/keymap}; the bindings
 * are the app's key layout in Droiduin's settings). Main thread only.
 *
 * <p>While the app's Key mapping is on, a bound key going down is a finger going down at its
 * point, and its release lifts the finger: the key never reaches the app as a
 * {@link android.view.KeyEvent}, so it neither repeats nor falls back to another key. Each
 * held key is one touch point on the path real touches take ({@link Bridge#touch}, then
 * {@link Input#touch}): several held keys are several pointers of one gesture, with a mouse
 * finger (Touch input) and real touches, from {@code SOURCE_TOUCHSCREEN} with
 * {@code TOOL_TYPE_FINGER}. The finger lifts where it went down, whatever the settings are by
 * then. The window losing the keyboard takes the keys' releases with it, so the fingers they
 * hold are cancelled.
 *
 * <p>A key bound to a direction of the layout's joystick, as mouse-look's toggle, or to a
 * gesture (a swipe, a direction of the pinch, a macro) is the display's own: it makes the
 * joystick's finger, mouse-look's and the gestures' itself, as touch points on the same
 * path, and only hears here when such a key comes up ({@link Bridge#keyUp}). When the window
 * loses the keyboard it lifts them itself.
 *
 * <p>While the key mapping editor is open over a window ({@link #setEditing}) the app gets no
 * input: keyboard keys never come here (the display keeps them), and game controller buttons
 * go to the editor, which binds them.
 */
final class KeyTaps {
    /** Keys held as fingers at once; a further one is dropped, as a touchscreen's 11th. */
    private static final int MAX_HELD = 10;
    /** The display's answers to {@link Bridge#keyTap}. */
    private static final int KEY = -2;
    private static final int MAPPED = -3;

    private static final int[] sKeyCodes = new int[MAX_HELD];
    /** The toplevel each held key touches, and where. */
    private static final int[] sWindows = new int[MAX_HELD];
    private static final float[] sX = new float[MAX_HELD];
    private static final float[] sY = new float[MAX_HELD];
    private static int sHeld;
    /** The keys held that are the display's own ({@link #MAPPED}). */
    private static final int[] sMapped = new int[MAX_HELD];
    private static int sMappedCount;
    private static final float[] sAt = new float[2];
    private static boolean sEditing;

    private KeyTaps() {}

    /**
     * A key or game controller button for the focused window {@code w} (null: none) went
     * down or up. True when it is no key event for the app: a finger instead, or the key
     * mapping editor's.
     */
    static boolean key(Surface w, boolean pressed, int keyCode, long time) {
        final int i = indexOf(keyCode);
        if (!pressed) {
            if (i < 0) {
                for (int m = 0; m < sMappedCount; m++) {
                    if (sMapped[m] == keyCode) {
                        sMapped[m] = sMapped[--sMappedCount];
                        Bridge.keyUp(keyCode);
                        return true;
                    }
                }
                return sEditing;
            }
            final int window = sWindows[i];
            final float x = sX[i];
            final float y = sY[i];
            remove(i);
            Bridge.touch(window, 2, touchId(keyCode), x, y, time);
            return true;
        }
        if (i >= 0) {
            return true; // held: one finger per key
        }
        if (w == null) {
            return sEditing;
        }
        final int window = Bridge.keyTap(w.id(), keyCode, sAt);
        if (window == KEY) {
            return false;
        }
        if (window == MAPPED) {
            // Held again without a release seen (the repeat of a key the window got back
            // with): one entry.
            boolean held = false;
            for (int m = 0; m < sMappedCount; m++) {
                held |= sMapped[m] == keyCode;
            }
            if (!held && sMappedCount < MAX_HELD) {
                sMapped[sMappedCount++] = keyCode;
            }
            return true;
        }
        if (window >= 0 && sHeld < MAX_HELD) {
            sKeyCodes[sHeld] = keyCode;
            sWindows[sHeld] = window;
            sX[sHeld] = sAt[0];
            sY[sHeld] = sAt[1];
            sHeld++;
            Bridge.touch(window, 0, touchId(keyCode), sAt[0], sAt[1], time);
        }
        return true;
    }

    /**
     * The touch point id of {@code keyCode}'s finger: negative, which no Wayland touch point
     * is, and never the mouse finger's ({@code Integer.MIN_VALUE}).
     */
    static int touchId(int keyCode) {
        return -1 - keyCode;
    }

    /**
     * The keyboard left its window, or the editor opened: the held keys' releases won't
     * come, so their fingers are cancelled (with the rest of each window's touch gesture).
     */
    static void cancel() {
        // The display lifted its own fingers already.
        sMappedCount = 0;
        while (sHeld > 0) {
            final int window = sWindows[--sHeld];
            Bridge.touch(window, 3, 0, 0f, 0f, 0);
        }
    }

    /** The key mapping editor opened or closed. */
    static void setEditing(boolean editing) {
        sEditing = editing;
    }

    /** Whether the key mapping editor is open: the app gets no input. */
    static boolean editing() {
        return sEditing;
    }

    private static int indexOf(int keyCode) {
        for (int i = 0; i < sHeld; i++) {
            if (sKeyCodes[i] == keyCode) {
                return i;
            }
        }
        return -1;
    }

    private static void remove(int i) {
        sHeld--;
        System.arraycopy(sKeyCodes, i + 1, sKeyCodes, i, sHeld - i);
        System.arraycopy(sWindows, i + 1, sWindows, i, sHeld - i);
        System.arraycopy(sX, i + 1, sX, i, sHeld - i);
        System.arraycopy(sY, i + 1, sY, i, sHeld - i);
    }
}
