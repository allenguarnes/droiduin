package droiduin.display;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;

/**
 * The seat's keyboard and the game controllers' buttons ({@link Gamepads}), made into
 * {@link KeyEvent}s as Android's keyboard input mapper and input dispatcher make them. Main
 * thread only. Keys and buttons the user bound to points of the window never come here
 * ({@link KeyTaps}).
 *
 * <ul>
 *   <li>Each held key keeps the time it went down (AOSP {@code KeyboardInputMapper}'s key
 *       downs): its repeats and its release carry it, whichever window they reach.
 *   <li>Holding the last pressed key repeats it, from the seat's repeat rate and delay, with
 *       {@code getRepeatCount} counting up and {@code FLAG_LONG_PRESS} on the first repeat; not
 *       for modifiers or keys made from mouse buttons or the title bar. Another press, or the
 *       key's release, ends it.
 *   <li>Every event goes to the key target of the window the compositor delivered the key to
 *       ({@link Bridge#keySurface}) at the time it is sent, as AOSP's dispatcher sends each key
 *       event, repeats included, to the window focused then. A window that loses focus with keys
 *       held gets their canceled releases, and a release reaches the focused window even when
 *       it never saw the press ({@link droiduin.view.ViewRoot#dispatchKey}).
 *   <li>A game controller's button the window doesn't handle goes on as its fallback key
 *       ({@link Gamepads#fallback}) with {@code FLAG_FALLBACK}, its repeats and release too, as
 *       AOSP's dispatcher sends a key character map's fallbacks; the fallback's release is
 *       canceled when the window handled the button's.
 * </ul>
 */
final class Keyboard {
    /** Keys held at once that keep their down time; more reuse the oldest's slot. */
    private static final int MAX_KEYS = 16;

    private static final int[] sDeviceIds = new int[MAX_KEYS];
    private static final int[] sKeyCodes = new int[MAX_KEYS];
    private static final int[] sScanCodes = new int[MAX_KEYS];
    private static final long[] sDownTimes = new long[MAX_KEYS];
    /** The fallback key a held key went on as, or 0. */
    private static final int[] sFallbacks = new int[MAX_KEYS];
    private static int sHeld;

    // Key repeat of the last pressed key, for the window the compositor delivered it to.
    private static Surface sRepeatSurface;
    private static int sRepeatDeviceId;
    private static int sRepeatSource;
    private static int sRepeatKeyCode;
    private static int sRepeatScanCode;
    private static int sRepeatMetaState;
    private static int sRepeatUnicode;
    private static int sRepeatCount;
    private static long sRepeatDownTime;
    private static Handler sHandler;
    private static final Runnable sRepeat = Keyboard::repeat;

    private Keyboard() {}

    /**
     * A key press or release the compositor delivered to {@code w}; {@code repeats}: holding it
     * repeats it, as keyboard keys do; {@code unicode} -1 when it types no character.
     */
    static void key(Surface w, boolean pressed, int keyCode, int scanCode, int metaState,
            int unicode, boolean repeats, long time) {
        key(w, 0, InputDevice.SOURCE_KEYBOARD, pressed, false, keyCode, scanCode, metaState,
                unicode, repeats, time);
    }

    /**
     * A button of game controller {@code deviceId}, its key sources {@code source}, for the
     * focused window {@code w} (null: none, so it is only noted); {@code canceled}: a release
     * because the controller went away.
     */
    static void button(Surface w, int deviceId, int source, boolean pressed, boolean canceled,
            int keyCode, int scanCode, long time) {
        key(w, deviceId, source, pressed, canceled, keyCode, scanCode, 0, -1, true, time);
    }

    private static void key(Surface w, int deviceId, int source, boolean pressed,
            boolean canceled, int keyCode, int scanCode, int metaState, int unicode,
            boolean repeats, long time) {
        if (pressed) {
            stopRepeat();
            final int i = press(deviceId, keyCode, scanCode, time);
            if (w == null) {
                return;
            }
            final boolean handled = send(w, deviceId, source, KeyEvent.ACTION_DOWN, keyCode,
                    scanCode, metaState, unicode, 0, time, time, 0);
            // The fallback is chosen at the first press, as AOSP's dispatcher does.
            sFallbacks[i] = handled || deviceId <= 0 ? 0 : Gamepads.fallback(keyCode);
            if (sFallbacks[i] != 0) {
                send(w, deviceId, source, KeyEvent.ACTION_DOWN, sFallbacks[i], scanCode, 0, -1,
                        0, time, time, KeyEvent.FLAG_FALLBACK);
            }
            if (repeats && Bridge.sRepeatRate > 0 && !KeyEvent.isModifierKey(keyCode)) {
                sRepeatSurface = w;
                sRepeatDeviceId = deviceId;
                sRepeatSource = source;
                sRepeatKeyCode = keyCode;
                sRepeatScanCode = scanCode;
                sRepeatMetaState = metaState;
                sRepeatUnicode = unicode;
                sRepeatCount = 0;
                sRepeatDownTime = time;
                handler().postDelayed(sRepeat, Bridge.sRepeatDelayMs);
            }
        } else {
            final int i = indexOf(deviceId, keyCode, scanCode);
            final long downTime = i >= 0 ? sDownTimes[i] : time;
            final int fallback = i >= 0 ? sFallbacks[i] : 0;
            if (i >= 0) {
                remove(i);
            }
            if (sRepeatSurface != null && deviceId == sRepeatDeviceId
                    && keyCode == sRepeatKeyCode && scanCode == sRepeatScanCode) {
                stopRepeat();
            }
            if (w == null) {
                return;
            }
            final int flags = canceled ? KeyEvent.FLAG_CANCELED : 0;
            final boolean handled = send(w, deviceId, source, KeyEvent.ACTION_UP, keyCode,
                    scanCode, metaState, unicode, 0, downTime, time, flags);
            if (fallback != 0) {
                send(w, deviceId, source, KeyEvent.ACTION_UP, fallback, scanCode, 0, -1, 0,
                        downTime, time, flags | KeyEvent.FLAG_FALLBACK
                                | (handled ? KeyEvent.FLAG_CANCELED : 0));
            }
        }
    }

    /** Ends the key repeat if it repeats for the window {@code input} belongs to. */
    static void reset(Input input) {
        if (sRepeatSurface != null && sRepeatSurface.input() == input) {
            stopRepeat();
        }
    }

    private static void repeat() {
        if (sRepeatSurface == null || sRepeatSurface.root() == null || Bridge.sRepeatRate <= 0) {
            stopRepeat();
            return;
        }
        sRepeatCount++;
        final long now = SystemClock.uptimeMillis();
        final int flags = sRepeatCount == 1 ? KeyEvent.FLAG_LONG_PRESS : 0;
        final boolean handled = send(sRepeatSurface, sRepeatDeviceId, sRepeatSource,
                KeyEvent.ACTION_DOWN, sRepeatKeyCode, sRepeatScanCode, sRepeatMetaState,
                sRepeatUnicode, sRepeatCount, sRepeatDownTime, now, flags);
        final int i = indexOf(sRepeatDeviceId, sRepeatKeyCode, sRepeatScanCode);
        if (!handled && i >= 0 && sFallbacks[i] != 0) {
            send(sRepeatSurface, sRepeatDeviceId, sRepeatSource, KeyEvent.ACTION_DOWN,
                    sFallbacks[i], sRepeatScanCode, 0, -1, sRepeatCount, sRepeatDownTime, now,
                    flags | KeyEvent.FLAG_FALLBACK);
        }
        handler().postDelayed(sRepeat, Math.max(1, 1000 / Bridge.sRepeatRate));
    }

    private static void stopRepeat() {
        if (sRepeatSurface != null) {
            sRepeatSurface = null;
            sHandler.removeCallbacks(sRepeat);
        }
    }

    private static Handler handler() {
        if (sHandler == null) {
            sHandler = new Handler(Looper.getMainLooper());
        }
        return sHandler;
    }

    /** Records a press at {@code time} (a press again restarts it); its index. */
    private static int press(int deviceId, int keyCode, int scanCode, long time) {
        int i = indexOf(deviceId, keyCode, scanCode);
        if (i < 0) {
            if (sHeld == MAX_KEYS) {
                remove(0);
            }
            i = sHeld++;
            sDeviceIds[i] = deviceId;
            sKeyCodes[i] = keyCode;
            sScanCodes[i] = scanCode;
        }
        sDownTimes[i] = time;
        sFallbacks[i] = 0;
        return i;
    }

    private static int indexOf(int deviceId, int keyCode, int scanCode) {
        for (int i = 0; i < sHeld; i++) {
            if (sDeviceIds[i] == deviceId && sKeyCodes[i] == keyCode
                    && sScanCodes[i] == scanCode) {
                return i;
            }
        }
        return -1;
    }

    private static void remove(int i) {
        sHeld--;
        System.arraycopy(sDeviceIds, i + 1, sDeviceIds, i, sHeld - i);
        System.arraycopy(sKeyCodes, i + 1, sKeyCodes, i, sHeld - i);
        System.arraycopy(sScanCodes, i + 1, sScanCodes, i, sHeld - i);
        System.arraycopy(sDownTimes, i + 1, sDownTimes, i, sHeld - i);
        System.arraycopy(sFallbacks, i + 1, sFallbacks, i, sHeld - i);
    }

    /** Sends a key event to {@code w}'s key target; whether a view handled it. */
    private static boolean send(Surface w, int deviceId, int source, int action, int keyCode,
            int scanCode, int metaState, int unicode, int repeat, long downTime, long time,
            int flags) {
        if (w.root() == null) {
            return false;
        }
        final Surface t = Bridge.keySurface(w);
        // Pointer motions queued before the key go first.
        w.input().flushMotion();
        if (t != w) {
            t.input().flushMotion();
        }
        final KeyEvent ev = new KeyEvent(downTime, time, action, keyCode, repeat, metaState,
                deviceId, scanCode, flags, source);
        if (unicode >= 0) {
            ev.setUnicodeChar(unicode);
        }
        return t.root().dispatchKey(ev);
    }
}
