package droiduin.display;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;

/**
 * The seat's keyboard, made into {@link KeyEvent}s as Android's keyboard input mapper and
 * input dispatcher make them. Main thread only.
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
 * </ul>
 */
final class Keyboard {
    /** Keys held at once that keep their down time; more reuse the oldest's slot. */
    private static final int MAX_KEYS = 16;

    private static final int[] sKeyCodes = new int[MAX_KEYS];
    private static final int[] sScanCodes = new int[MAX_KEYS];
    private static final long[] sDownTimes = new long[MAX_KEYS];
    private static int sHeld;

    // Key repeat of the last pressed key, for the window the compositor delivered it to.
    private static Surface sRepeatSurface;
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
        if (pressed) {
            stopRepeat();
            final long downTime = press(keyCode, scanCode, time);
            send(w, KeyEvent.ACTION_DOWN, keyCode, scanCode, metaState, unicode, 0, downTime,
                    time);
            if (repeats && Bridge.sRepeatRate > 0 && !KeyEvent.isModifierKey(keyCode)) {
                sRepeatSurface = w;
                sRepeatKeyCode = keyCode;
                sRepeatScanCode = scanCode;
                sRepeatMetaState = metaState;
                sRepeatUnicode = unicode;
                sRepeatCount = 0;
                sRepeatDownTime = downTime;
                handler().postDelayed(sRepeat, Bridge.sRepeatDelayMs);
            }
        } else {
            final long downTime = release(keyCode, scanCode, time);
            if (sRepeatSurface != null && keyCode == sRepeatKeyCode
                    && scanCode == sRepeatScanCode) {
                stopRepeat();
            }
            send(w, KeyEvent.ACTION_UP, keyCode, scanCode, metaState, unicode, 0, downTime,
                    time);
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
        send(sRepeatSurface, KeyEvent.ACTION_DOWN, sRepeatKeyCode, sRepeatScanCode,
                sRepeatMetaState, sRepeatUnicode, sRepeatCount, sRepeatDownTime,
                SystemClock.uptimeMillis());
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

    /** Records a press at {@code time}; its down time (a press again restarts it). */
    private static long press(int keyCode, int scanCode, long time) {
        int i = indexOf(keyCode, scanCode);
        if (i < 0) {
            if (sHeld == MAX_KEYS) {
                remove(0);
            }
            i = sHeld++;
            sKeyCodes[i] = keyCode;
            sScanCodes[i] = scanCode;
        }
        sDownTimes[i] = time;
        return time;
    }

    /** Forgets a held key; its down time, or {@code time} if it was not held. */
    private static long release(int keyCode, int scanCode, long time) {
        final int i = indexOf(keyCode, scanCode);
        if (i < 0) {
            return time;
        }
        final long downTime = sDownTimes[i];
        remove(i);
        return downTime;
    }

    private static int indexOf(int keyCode, int scanCode) {
        for (int i = 0; i < sHeld; i++) {
            if (sKeyCodes[i] == keyCode && sScanCodes[i] == scanCode) {
                return i;
            }
        }
        return -1;
    }

    private static void remove(int i) {
        sHeld--;
        System.arraycopy(sKeyCodes, i + 1, sKeyCodes, i, sHeld - i);
        System.arraycopy(sScanCodes, i + 1, sScanCodes, i, sHeld - i);
        System.arraycopy(sDownTimes, i + 1, sDownTimes, i, sHeld - i);
    }

    private static void send(Surface w, int action, int keyCode, int scanCode, int metaState,
            int unicode, int repeat, long downTime, long time) {
        if (w.root() == null) {
            return;
        }
        final Surface t = Bridge.keySurface(w);
        // Pointer motions queued before the key go first.
        w.input().flushMotion();
        if (t != w) {
            t.input().flushMotion();
        }
        final KeyEvent ev = new KeyEvent(downTime, time, action, keyCode, repeat, metaState, 0,
                scanCode, repeat == 1 ? KeyEvent.FLAG_LONG_PRESS : 0,
                InputDevice.SOURCE_KEYBOARD);
        if (unicode >= 0) {
            ev.setUnicodeChar(unicode);
        }
        t.root().dispatchKey(ev);
    }
}
