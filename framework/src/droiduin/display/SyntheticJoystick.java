/*
 * Copyright (C) 2006 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/core/java/android/view/ViewRootImpl.java
// (SyntheticJoystickHandler) @ android-15.0.0_r36

package droiduin.display;

import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import droiduin.view.ViewRoot;

/**
 * One window's D-pad keys made from joystick motions its views left unhandled, as
 * {@code ViewRootImpl}'s synthetic input stage makes them: the left stick and the hat pressed
 * at least halfway press {@code DPAD_UP/DOWN/LEFT/RIGHT} ({@code FLAG_FALLBACK}), repeated
 * from the key repeat timeout while held; a handled motion, focus loss or closing the window
 * releases them, canceled.
 */
final class SyntheticJoystick extends Handler {
    private static final int MSG_ENQUEUE_X_AXIS_KEY_REPEAT = 1;
    private static final int MSG_ENQUEUE_Y_AXIS_KEY_REPEAT = 2;

    private static final int STATE_UP_OR_LEFT = -1;
    private static final int STATE_NEUTRAL = 0;
    private static final int STATE_DOWN_OR_RIGHT = 1;

    /** {AXIS_HAT_X, AXIS_HAT_Y} and {AXIS_X, AXIS_Y}. */
    private final int[] mAxisStatesHat = {STATE_NEUTRAL, STATE_NEUTRAL};
    private final int[] mAxisStatesStick = {STATE_NEUTRAL, STATE_NEUTRAL};
    /** The canceled release of each device's held key, sent if the window lets go first. */
    private final SparseArray<KeyEvent> mDeviceKeyEvents = new SparseArray<>();
    private ViewRoot mRoot;

    SyntheticJoystick() {
        super(Looper.getMainLooper(), null, true);
    }

    @Override
    public void handleMessage(Message msg) {
        switch (msg.what) {
            case MSG_ENQUEUE_X_AXIS_KEY_REPEAT, MSG_ENQUEUE_Y_AXIS_KEY_REPEAT -> {
                final KeyEvent oldEvent = (KeyEvent) msg.obj;
                final KeyEvent e = KeyEvent.changeTimeRepeat(oldEvent,
                        SystemClock.uptimeMillis(), oldEvent.getRepeatCount() + 1);
                enqueue(e);
                final Message m = obtainMessage(msg.what, e);
                m.setAsynchronous(true);
                sendMessageDelayed(m, ViewConfiguration.getKeyRepeatDelay());
            }
            default -> { }
        }
    }

    /** A joystick motion {@code root}'s views did not handle. */
    void process(ViewRoot root, MotionEvent event) {
        mRoot = root;
        final int historySize = event.getHistorySize();
        for (int h = 0; h < historySize; h++) {
            final long time = event.getHistoricalEventTime(h);
            update(event, time, MotionEvent.AXIS_X,
                    event.getHistoricalAxisValue(MotionEvent.AXIS_X, 0, h));
            update(event, time, MotionEvent.AXIS_Y,
                    event.getHistoricalAxisValue(MotionEvent.AXIS_Y, 0, h));
            update(event, time, MotionEvent.AXIS_HAT_X,
                    event.getHistoricalAxisValue(MotionEvent.AXIS_HAT_X, 0, h));
            update(event, time, MotionEvent.AXIS_HAT_Y,
                    event.getHistoricalAxisValue(MotionEvent.AXIS_HAT_Y, 0, h));
        }
        final long time = event.getEventTime();
        update(event, time, MotionEvent.AXIS_X, event.getAxisValue(MotionEvent.AXIS_X));
        update(event, time, MotionEvent.AXIS_Y, event.getAxisValue(MotionEvent.AXIS_Y));
        update(event, time, MotionEvent.AXIS_HAT_X, event.getAxisValue(MotionEvent.AXIS_HAT_X));
        update(event, time, MotionEvent.AXIS_HAT_Y, event.getAxisValue(MotionEvent.AXIS_HAT_Y));
    }

    /** Releases the held keys, canceled, and forgets the axes' states. */
    void cancel() {
        removeMessages(MSG_ENQUEUE_X_AXIS_KEY_REPEAT);
        removeMessages(MSG_ENQUEUE_Y_AXIS_KEY_REPEAT);
        for (int i = 0; i < mDeviceKeyEvents.size(); i++) {
            final KeyEvent keyEvent = mDeviceKeyEvents.valueAt(i);
            if (keyEvent != null) {
                enqueue(KeyEvent.changeTimeRepeat(keyEvent, SystemClock.uptimeMillis(), 0));
            }
        }
        mDeviceKeyEvents.clear();
        mAxisStatesHat[0] = mAxisStatesHat[1] = STATE_NEUTRAL;
        mAxisStatesStick[0] = mAxisStatesStick[1] = STATE_NEUTRAL;
    }

    private void enqueue(KeyEvent event) {
        if (mRoot != null) {
            mRoot.dispatchKey(event);
        }
    }

    private void update(MotionEvent event, long time, int axis, float value) {
        final boolean xAxis = axis == MotionEvent.AXIS_X || axis == MotionEvent.AXIS_HAT_X;
        final int axisStateIndex = xAxis ? 0 : 1;
        final int repeatMessage = xAxis ? MSG_ENQUEUE_X_AXIS_KEY_REPEAT
                : MSG_ENQUEUE_Y_AXIS_KEY_REPEAT;
        final boolean stick = axis == MotionEvent.AXIS_X || axis == MotionEvent.AXIS_Y;
        final int newState = value >= 0.5f ? STATE_DOWN_OR_RIGHT
                : value <= -0.5f ? STATE_UP_OR_LEFT : STATE_NEUTRAL;
        final int currentState = stick ? mAxisStatesStick[axisStateIndex]
                : mAxisStatesHat[axisStateIndex];
        if (currentState == newState) {
            return;
        }
        final int metaState = event.getMetaState();
        final int deviceId = event.getDeviceId();
        final int source = event.getSource();
        if (currentState != STATE_NEUTRAL) {
            enqueue(new KeyEvent(time, time, KeyEvent.ACTION_UP,
                    keyCode(xAxis, currentState), 0, metaState, deviceId, 0,
                    KeyEvent.FLAG_FALLBACK, source));
            mDeviceKeyEvents.put(deviceId, null);
            removeMessages(repeatMessage);
        }
        if (newState != STATE_NEUTRAL) {
            final int keyCode = keyCode(xAxis, newState);
            final KeyEvent keyEvent = new KeyEvent(time, time, KeyEvent.ACTION_DOWN, keyCode, 0,
                    metaState, deviceId, 0, KeyEvent.FLAG_FALLBACK, source);
            enqueue(keyEvent);
            final Message m = obtainMessage(repeatMessage, keyEvent);
            m.setAsynchronous(true);
            sendMessageDelayed(m, ViewConfiguration.getKeyRepeatTimeout());
            mDeviceKeyEvents.put(deviceId, new KeyEvent(time, time, KeyEvent.ACTION_UP, keyCode,
                    0, metaState, deviceId, 0, KeyEvent.FLAG_FALLBACK | KeyEvent.FLAG_CANCELED,
                    source));
        }
        if (stick) {
            mAxisStatesStick[axisStateIndex] = newState;
        } else {
            mAxisStatesHat[axisStateIndex] = newState;
        }
    }

    private static int keyCode(boolean xAxis, int state) {
        if (xAxis) {
            return state == STATE_UP_OR_LEFT ? KeyEvent.KEYCODE_DPAD_LEFT
                    : KeyEvent.KEYCODE_DPAD_RIGHT;
        }
        return state == STATE_UP_OR_LEFT ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN;
    }
}
