package droiduin.display;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import droiduin.view.ViewRoot;

/**
 * Turns one window's Wayland input into {@link MotionEvent}s and {@link KeyEvent}s for its
 * {@link ViewRoot}, stamped with {@link SystemClock#uptimeMillis} at dispatch.
 *
 * <ul>
 *   <li>Pointer: the primary button is a touch-like gesture (DOWN, MOVE while pressed, UP)
 *       from {@code SOURCE_MOUSE} with {@code TOOL_TYPE_MOUSE} and the button state.
 *       Hover and scroll (ACTION_HOVER_MOVE, ACTION_SCROLL) are dropped: views have no
 *       generic-motion dispatch yet.
 *   <li>Touch: multi-pointer DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP and CANCEL from
 *       {@code SOURCE_TOUCHSCREEN}; Android pointer ids are the lowest free ones.
 *   <li>Keys: the Rust side maps evdev codes to key codes; repeats are generated here from
 *       the seat's repeat rate and delay, with {@code getRepeatCount} counting up.
 * </ul>
 */
final class Input {
    private static final int MAX_POINTERS = 10;
    private static final int BTN_LEFT = 0x110;

    private final MotionEvent.PointerProperties[] mProps =
            new MotionEvent.PointerProperties[MAX_POINTERS];
    private final MotionEvent.PointerCoords[] mCoords =
            new MotionEvent.PointerCoords[MAX_POINTERS];
    private final Handler mHandler = new Handler(Looper.myLooper());
    private ViewRoot mRoot;
    private int mMetaState;

    // Pointer.
    private int mButtons;
    private long mPointerDownTime;

    // Touch points in down order: Wayland id, Android id, position.
    private final int[] mTouchIds = new int[MAX_POINTERS];
    private final int[] mTouchPointerIds = new int[MAX_POINTERS];
    private final float[] mTouchX = new float[MAX_POINTERS];
    private final float[] mTouchY = new float[MAX_POINTERS];
    private int mTouchCount;
    private long mTouchDownTime;

    // Key repeat of the last pressed key.
    private int mRepeatKeyCode;
    private int mRepeatScanCode = -1;
    private int mRepeatUnicode;
    private int mRepeatCount;
    private long mKeyDownTime;

    private final Runnable mRepeat = new Runnable() {
        @Override
        public void run() {
            if (mRoot == null || Bridge.sRepeatRate <= 0) {
                return;
            }
            mRepeatCount++;
            sendKey(mRoot, KeyEvent.ACTION_DOWN, mRepeatKeyCode, mRepeatScanCode, mRepeatUnicode,
                    mRepeatCount);
            mHandler.postDelayed(this, Math.max(1, 1000 / Bridge.sRepeatRate));
        }
    };

    Input() {
        for (int i = 0; i < MAX_POINTERS; i++) {
            mProps[i] = new MotionEvent.PointerProperties();
            mCoords[i] = new MotionEvent.PointerCoords();
        }
    }

    /** Ends key repeat and forgets pressed buttons and touches (focus loss, close). */
    void reset() {
        mHandler.removeCallbacks(mRepeat);
        mRepeatScanCode = -1;
        mButtons = 0;
        mTouchCount = 0;
    }

    // ---- pointer ----

    void pointer(ViewRoot root, int kind, float x, float y, int button) {
        if (root == null) {
            return;
        }
        final boolean primary = button == BTN_LEFT;
        switch (kind) {
            case 2: // motion
                if ((mButtons & MotionEvent.BUTTON_PRIMARY) != 0) {
                    sendPointer(root, MotionEvent.ACTION_MOVE, x, y);
                }
                break;
            case 3: // button down
                if (primary && (mButtons & MotionEvent.BUTTON_PRIMARY) == 0) {
                    mButtons |= MotionEvent.BUTTON_PRIMARY;
                    mPointerDownTime = SystemClock.uptimeMillis();
                    sendPointer(root, MotionEvent.ACTION_DOWN, x, y);
                } else {
                    mButtons |= buttonBit(button);
                }
                break;
            case 4: // button up
                mButtons &= ~buttonBit(button);
                if (primary) {
                    sendPointer(root, MotionEvent.ACTION_UP, x, y);
                }
                break;
            default: // enter, leave, axis: nothing to deliver yet
                break;
        }
    }

    private static int buttonBit(int button) {
        switch (button) {
            case BTN_LEFT: return MotionEvent.BUTTON_PRIMARY;
            case BTN_LEFT + 1: return MotionEvent.BUTTON_SECONDARY;
            case BTN_LEFT + 2: return MotionEvent.BUTTON_TERTIARY;
            case BTN_LEFT + 3: return MotionEvent.BUTTON_BACK;
            case BTN_LEFT + 4: return MotionEvent.BUTTON_FORWARD;
            default: return 0;
        }
    }

    private void sendPointer(ViewRoot root, int action, float x, float y) {
        MotionEvent.PointerProperties p = mProps[0];
        p.clear();
        p.id = 0;
        p.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords c = mCoords[0];
        c.clear();
        c.x = x;
        c.y = y;
        c.pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        dispatch(root, mPointerDownTime, action, 1, mButtons, InputDevice.SOURCE_MOUSE);
    }

    // ---- touch ----

    void touch(ViewRoot root, int kind, int id, float x, float y) {
        if (root == null) {
            return;
        }
        if (kind == 3) { // cancel
            if (mTouchCount > 0) {
                fillTouch();
                dispatch(root, mTouchDownTime, MotionEvent.ACTION_CANCEL, mTouchCount, 0,
                        InputDevice.SOURCE_TOUCHSCREEN);
                mTouchCount = 0;
            }
            return;
        }
        int index = -1;
        for (int i = 0; i < mTouchCount; i++) {
            if (mTouchIds[i] == id) {
                index = i;
                break;
            }
        }
        if (kind == 0) { // down
            if (index >= 0 || mTouchCount == MAX_POINTERS) {
                return;
            }
            index = mTouchCount++;
            mTouchIds[index] = id;
            mTouchPointerIds[index] = lowestFreePointerId(index);
        } else if (index < 0) {
            return;
        }
        mTouchX[index] = x;
        mTouchY[index] = y;
        final int action;
        if (kind == 1) {
            action = MotionEvent.ACTION_MOVE;
        } else if (kind == 0) {
            if (mTouchCount == 1) {
                mTouchDownTime = SystemClock.uptimeMillis();
                action = MotionEvent.ACTION_DOWN;
            } else {
                action = MotionEvent.ACTION_POINTER_DOWN
                        | index << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
            }
        } else {
            action = mTouchCount == 1 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_POINTER_UP
                    | index << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        }
        fillTouch();
        dispatch(root, mTouchDownTime, action, mTouchCount, 0, InputDevice.SOURCE_TOUCHSCREEN);
        if (kind == 2) {
            mTouchCount--;
            for (int i = index; i < mTouchCount; i++) {
                mTouchIds[i] = mTouchIds[i + 1];
                mTouchPointerIds[i] = mTouchPointerIds[i + 1];
                mTouchX[i] = mTouchX[i + 1];
                mTouchY[i] = mTouchY[i + 1];
            }
        }
    }

    /** The lowest Android pointer id not used by the first {@code count} points. */
    private int lowestFreePointerId(int count) {
        for (int id = 0;; id++) {
            boolean used = false;
            for (int i = 0; i < count && !used; i++) {
                used = mTouchPointerIds[i] == id;
            }
            if (!used) {
                return id;
            }
        }
    }

    private void fillTouch() {
        for (int i = 0; i < mTouchCount; i++) {
            MotionEvent.PointerProperties p = mProps[i];
            p.clear();
            p.id = mTouchPointerIds[i];
            p.toolType = MotionEvent.TOOL_TYPE_FINGER;
            MotionEvent.PointerCoords c = mCoords[i];
            c.clear();
            c.x = mTouchX[i];
            c.y = mTouchY[i];
            c.pressure = 1f;
        }
    }

    private void dispatch(ViewRoot root, long downTime, int action, int count, int buttons,
            int source) {
        MotionEvent ev = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, count,
                mProps, mCoords, mMetaState, buttons, 1f, 1f, 0, 0, source, 0);
        try {
            root.dispatchTouch(ev);
        } finally {
            ev.recycle();
        }
    }

    // ---- keys ----

    void key(ViewRoot root, boolean pressed, int keyCode, int scanCode, int metaState,
            int unicode) {
        mMetaState = metaState;
        if (root == null) {
            return;
        }
        mRoot = root;
        if (pressed) {
            mHandler.removeCallbacks(mRepeat);
            mKeyDownTime = SystemClock.uptimeMillis();
            sendKey(root, KeyEvent.ACTION_DOWN, keyCode, scanCode, unicode, 0);
            if (Bridge.sRepeatRate > 0 && !KeyEvent.isModifierKey(keyCode)) {
                mRepeatKeyCode = keyCode;
                mRepeatScanCode = scanCode;
                mRepeatUnicode = unicode;
                mRepeatCount = 0;
                mHandler.postDelayed(mRepeat, Bridge.sRepeatDelayMs);
            } else {
                mRepeatScanCode = -1;
            }
        } else {
            if (scanCode == mRepeatScanCode) {
                mHandler.removeCallbacks(mRepeat);
                mRepeatScanCode = -1;
            }
            sendKey(root, KeyEvent.ACTION_UP, keyCode, scanCode, unicode, 0);
        }
    }

    private void sendKey(ViewRoot root, int action, int keyCode, int scanCode, int unicode,
            int repeat) {
        // ponytail: one downTime for all held keys (the last pressed); track per key if apps
        // compare it across chords.
        KeyEvent ev = new KeyEvent(mKeyDownTime, SystemClock.uptimeMillis(), action, keyCode,
                repeat, mMetaState, 0, scanCode, 0, InputDevice.SOURCE_KEYBOARD);
        if (unicode >= 0) {
            ev.setUnicodeChar(unicode);
        }
        root.dispatchKey(ev);
    }
}
