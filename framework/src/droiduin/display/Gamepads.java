/*
 * Copyright (C) 2010 The Android Open Source Project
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
// Derived from AOSP frameworks/native/services/inputflinger/reader/EventHub.cpp,
// frameworks/base/data/keyboards/Generic.kcm and
// frameworks/base/services/core/java/com/android/server/input/InputManagerService.java
// (VibrationInfo) @ android-15.0.0_r36

package droiduin.display;

import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

/**
 * The app's game controllers (Rust {@code natives/gamepad.rs}): their {@link InputDevice}s, and
 * their input for the focused window, as Android's input reader and dispatcher make it.
 *
 * <ul>
 *   <li>Nothing is opened until the app first asks for input devices or a window gets focus
 *       ({@link #start}); then the controllers present are listed, and later ones come and go
 *       with {@link InputManager.InputDeviceListener} calls.
 *   <li>Buttons are key events from the controller's device with its key sources (keyboard,
 *       gamepad, D-pad), held, repeated and sent to the focused window as keyboard keys are
 *       ({@link Keyboard}); an unhandled button falls back to the key Android's
 *       {@code Generic.kcm} names ({@link #fallback}). A controller unplugged with buttons held
 *       releases them, canceled.
 *   <li>Axes are joystick {@code ACTION_MOVE} events for the focused window; unhandled stick
 *       and hat motions become D-pad keys ({@link SyntheticJoystick}).
 *   <li>A button the user bound to a point of the window is a finger there instead
 *       ({@link KeyTaps}), as is a direction of the D-pad hat, which is bound as the D-pad
 *       key it stands for. A stick (or the hat) that drives the key mapping's joystick moves
 *       its finger ({@link Bridge#padSticks}); the app sees it at rest.
 *   <li>Windows without focus, and apps without a focused window, get nothing.
 *   <li>A controller that rumbles has vibrators ({@code InputDeviceVibrator}): their
 *       one-shots and waveforms become steps of an amplitude ({@link #vibrate}, as AOSP's
 *       input manager makes them), which the natives play on its motors.
 * </ul>
 */
public final class Gamepads {
    static {
        droiduin.Native.bind(Gamepads.class);
    }

    private static final int KEY_SOURCES =
            InputDevice.SOURCE_KEYBOARD | InputDevice.SOURCE_DPAD | InputDevice.SOURCE_GAMEPAD;

    /** One open controller. */
    private static final class Pad {
        final InputDevice device;
        /** Whether it rumbles. */
        final boolean vibrator;
        final int[] axes;
        /** The axis values of the last motion, filled by the natives. */
        final float[] values;
        final MotionEvent.PointerProperties[] properties = {new MotionEvent.PointerProperties()};
        final MotionEvent.PointerCoords[] coords = {new MotionEvent.PointerCoords()};
        /**
         * Where in {@link #values} the left stick's x and y, the right stick's and the
         * D-pad hat's are; -1: the controller has no such axis.
         */
        final int[] sticks = new int[6];
        /** Each one's flat: the range around its center that is still at rest. */
        final float[] flats = new float[6];
        /** The hat's directions that are pushed ({@link #HAT_KEYS}' bits). */
        int hatDown;
        /** Those the key mapping took as keys: their releases are its too. */
        int hatTaken;

        /** {@code ranges}: five values an axis, the third its flat. */
        Pad(InputDevice device, boolean vibrator, int[] axes, float[] ranges) {
            this.device = device;
            this.vibrator = vibrator;
            this.axes = axes;
            this.values = new float[axes.length];
            properties[0].toolType = MotionEvent.TOOL_TYPE_UNKNOWN;
            // The right stick is Z and RZ, as Android's layouts for the common controllers
            // name it; RX and RY on the others.
            final boolean z = index(MotionEvent.AXIS_Z) >= 0 && index(MotionEvent.AXIS_RZ) >= 0;
            final int[] ids = {MotionEvent.AXIS_X, MotionEvent.AXIS_Y,
                    z ? MotionEvent.AXIS_Z : MotionEvent.AXIS_RX,
                    z ? MotionEvent.AXIS_RZ : MotionEvent.AXIS_RY,
                    MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y};
            for (int i = 0; i < ids.length; i++) {
                sticks[i] = index(ids[i]);
                flats[i] = sticks[i] >= 0 ? ranges[sticks[i] * 5 + 2] : 0f;
            }
        }

        private int index(int axis) {
            for (int i = 0; i < axes.length; i++) {
                if (axes[i] == axis) {
                    return i;
                }
            }
            return -1;
        }

        /**
         * The value of stick axis {@code i} of {@link #sticks} for the key mapping: 0
         * without the axis, and inside its flat (apps apply the flat themselves; the key
         * mapping's joystick lifts its finger at rest).
         */
        float stick(int i) {
            if (sticks[i] < 0) {
                return 0f;
            }
            final float v = values[sticks[i]];
            return Math.abs(v) <= flats[i] ? 0f : v;
        }
    }

    /** {@link Bridge#padSticks}' bit for the hat. */
    private static final int HAT = 4;
    /** The D-pad keys the hat's directions stand for: left, right, up, down. */
    private static final int[] HAT_KEYS = {KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN};
    /** How far the hat is pushed to count as a direction (a hat is -1, 0 or 1). */
    private static final float HAT_PUSHED = 0.5f;

    private static final Object sLock = new Object();
    private static boolean sStarted;
    /** The controllers present at start are being listed: no listener hears of them. */
    private static boolean sListing;
    private static volatile Pad[] sPads = new Pad[0];
    /** Bit n: controller number n + 1 is taken. */
    private static int sNumbers;
    /** The last vibrator token given out. */
    private static final java.util.concurrent.atomic.AtomicInteger sTokens =
            new java.util.concurrent.atomic.AtomicInteger();
    /** AOSP InputManagerService's amplitude for {@link VibrationEffect#DEFAULT_AMPLITUDE}. */
    private static final int DEFAULT_VIBRATION_MAGNITUDE = 192;

    private Gamepads() {}

    /** Lists and starts reading the controllers, once; any thread. */
    public static void start() {
        synchronized (sLock) {
            if (sStarted) {
                return;
            }
            sStarted = true;
            sListing = true;
            try {
                nStart();
            } finally {
                sListing = false;
            }
        }
        final Looper main = Looper.getMainLooper();
        if (main.isCurrentThread()) {
            nAttach(main.getQueue());
        } else {
            new Handler(main).post(() -> nAttach(main.getQueue()));
        }
    }

    /** The open controllers' device ids. */
    public static int[] ids() {
        start();
        final Pad[] pads = sPads;
        final int[] ids = new int[pads.length];
        for (int i = 0; i < pads.length; i++) {
            ids[i] = pads[i].device.getId();
        }
        return ids;
    }

    /** Controller {@code id}'s device, or null. */
    public static InputDevice device(int id) {
        start();
        final Pad pad = pad(id);
        return pad != null ? pad.device : null;
    }

    private static Pad pad(int id) {
        for (Pad pad : sPads) {
            if (pad.device.getId() == id) {
                return pad;
            }
        }
        return null;
    }

    /** A new token for a vibrator: its vibrations are its own to cancel. */
    public static int vibratorToken() {
        return sTokens.incrementAndGet();
    }

    /** Controller {@code id}'s vibrator ids: its strong and weak motor if it rumbles. */
    public static int[] vibratorIds(int id) {
        final Pad pad = pad(id);
        return pad != null && pad.vibrator ? new int[] {0, 1} : new int[0];
    }

    /**
     * Plays {@code effect} on controller {@code id}'s motors for vibrator {@code token}, as
     * AOSP InputManagerService's {@code vibrate} (its {@code VibrationInfo}): a one-shot or
     * waveform becomes its steps' durations and amplitudes (0..255); any other effect is not
     * supported, and stops what plays.
     */
    public static void vibrate(int id, VibrationEffect effect, int token) {
        long[] pattern = new long[0];
        int[] amplitudes = new int[0];
        int repeat = -1;
        if (effect instanceof VibrationEffect.Composed composed) {
            final int count = composed.getStepCount();
            pattern = new long[count];
            amplitudes = new int[count];
            repeat = composed.getRepeatIndex();
            for (int i = 0; i < count; i++) {
                final float amplitude = composed.getAmplitude(i);
                amplitudes[i] = Float.compare(amplitude, VibrationEffect.DEFAULT_AMPLITUDE) == 0
                        ? DEFAULT_VIBRATION_MAGNITUDE : (int) (amplitude * 255);
                pattern[i] = composed.getDuration(i);
            }
        } else {
            android.util.Log.w("InputManagerService",
                    "Input devices don't support effect " + effect);
            android.util.Log.w("InputManagerService",
                    "Only oneshot and step waveforms are supported on input devices");
        }
        nVibrate(id, pattern, amplitudes, repeat, token);
    }

    /** Stops controller {@code id}'s vibration if vibrator {@code token} started it. */
    public static void cancelVibrate(int id, int token) {
        nCancelVibrate(id, token);
    }

    /**
     * The key {@code Generic.kcm} makes an unhandled game controller button into (its
     * {@code fallback}), or 0. {@code BUTTON_MODE}'s {@code HOME} is the system's own, which no
     * app ever gets.
     */
    static int fallback(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_B:
                return KeyEvent.KEYCODE_BACK;
            case KeyEvent.KEYCODE_BUTTON_X:
                return KeyEvent.KEYCODE_DEL;
            case KeyEvent.KEYCODE_BUTTON_Y:
                return KeyEvent.KEYCODE_SPACE;
            case KeyEvent.KEYCODE_BUTTON_SELECT:
                return KeyEvent.KEYCODE_MENU;
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_C:
            case KeyEvent.KEYCODE_BUTTON_Z:
            case KeyEvent.KEYCODE_BUTTON_THUMBL:
            case KeyEvent.KEYCODE_BUTTON_THUMBR:
            case KeyEvent.KEYCODE_BUTTON_START:
                return KeyEvent.KEYCODE_DPAD_CENTER;
            default:
                return keyCode >= KeyEvent.KEYCODE_BUTTON_1 && keyCode <= KeyEvent.KEYCODE_BUTTON_16
                        ? KeyEvent.KEYCODE_DPAD_CENTER : 0;
        }
    }

    // ---- upcalls from the natives ----

    /** A controller was opened: its device; returns the array its axis values go into. */
    private static float[] onAdded(int id, String name, String uniq, int bus, int vendor,
            int product, int sources, boolean vibrator, int[] axes, float[] ranges,
            int[] keyCodes) {
        final InputDevice device;
        final Pad pad;
        final boolean announce;
        synchronized (sLock) {
            int number = 0;
            // AOSP EventHub numbers gamepads with a joystick or D-pad, lowest free first.
            if ((sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    && ((sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    || (sources & InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD)) {
                final int bit = Integer.numberOfTrailingZeros(~sNumbers);
                if (bit < 31) {
                    sNumbers |= 1 << bit;
                    number = bit + 1;
                }
            }
            // BUS_USB, BUS_BLUETOOTH: external (AOSP isExternalDeviceLocked).
            device = InputDevice.gamepad(id, name, descriptor(vendor, product, uniq, name),
                    vendor, product, number, sources, bus == 0x03 || bus == 0x05, vibrator, axes,
                    ranges, keyCodes);
            pad = new Pad(device, vibrator, axes, ranges);
            final Pad[] pads = java.util.Arrays.copyOf(sPads, sPads.length + 1);
            pads[pads.length - 1] = pad;
            sPads = pads;
            announce = !sListing;
        }
        if (announce) {
            InputManager.get().deviceAdded(id);
        }
        return pad.values;
    }

    /**
     * AOSP EventHub's descriptor: the SHA-1 of the vendor and product ids, the unique id and,
     * without ids, the name; a nonce keeps it unique among the open controllers.
     */
    private static String descriptor(int vendor, int product, String uniq, String name) {
        for (int nonce = 0; ; nonce++) {
            final StringBuilder raw = new StringBuilder(
                    String.format(":%04x:%04x:", vendor, product));
            if (!uniq.isEmpty()) {
                raw.append("uniqueId:").append(uniq);
            }
            if (nonce != 0) {
                raw.append(String.format("nonce:%04x", nonce));
            }
            if (vendor == 0 && product == 0 && !name.isEmpty()) {
                raw.append("name:").append(name);
            }
            final String descriptor = sha1(raw.toString());
            boolean taken = false;
            for (Pad pad : sPads) {
                taken |= pad.device.getDescriptor().equals(descriptor);
            }
            if (!taken) {
                return descriptor;
            }
        }
    }

    private static String sha1(String s) {
        try {
            final byte[] digest = java.security.MessageDigest.getInstance("SHA-1")
                    .digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            final StringBuilder hex = new StringBuilder(40);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xf, 16))
                        .append(Character.forDigit(b & 0xf, 16));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    /** Controller {@code id} went away (its held buttons were released first). */
    private static void onRemoved(int id) {
        final Pad gone;
        synchronized (sLock) {
            gone = pad(id);
            if (gone == null) {
                return;
            }
            final int number = gone.device.getControllerNumber();
            if (number > 0) {
                sNumbers &= ~(1 << (number - 1));
            }
            final Pad[] pads = new Pad[sPads.length - 1];
            int n = 0;
            for (Pad pad : sPads) {
                if (pad != gone) {
                    pads[n++] = pad;
                }
            }
            sPads = pads;
        }
        final Surface w = Bridge.focused();
        if (w != null) {
            // What it held of the key mapping goes with it.
            java.util.Arrays.fill(gone.values, 0f);
            mapped(gone, w, android.os.SystemClock.uptimeMillis());
            Bridge.keySurface(w).input().cancelJoystick();
        }
        InputManager.get().deviceRemoved(id);
    }

    /** A button of controller {@code id}; {@code canceled}: released by its removal. */
    private static void onKey(int id, boolean down, boolean canceled, int keyCode, int scanCode,
            long time) {
        final Pad pad = pad(id);
        // A button bound to a point is a finger there (a release canceled by the controller's
        // removal lifts it too); the key mapping editor takes them all.
        if (pad != null && !KeyTaps.key(Bridge.focused(), down, keyCode, time)) {
            Keyboard.button(Bridge.focused(), id, pad.device.getSources() & KEY_SOURCES, down,
                    canceled, keyCode, scanCode, time);
        }
    }

    /** Controller {@code id}'s axes moved: their values are in its array. */
    private static void onMotion(int id, long time) {
        final Pad pad = pad(id);
        final Surface w = Bridge.focused();
        if (pad == null || w == null || w.root() == null) {
            return;
        }
        final int taken = mapped(pad, w, time);
        if (KeyTaps.editing()) {
            return;
        }
        final MotionEvent.PointerCoords coords = pad.coords[0];
        for (int i = 0; i < pad.axes.length; i++) {
            coords.setAxisValue(pad.axes[i], pad.values[i]);
        }
        // The app sees the key mapping's sticks at rest.
        for (int i = 0; i < pad.sticks.length; i++) {
            if ((taken & 1 << i / 2) != 0 && pad.sticks[i] >= 0) {
                coords.setAxisValue(pad.axes[pad.sticks[i]], 0f);
            }
        }
        final MotionEvent ev = MotionEvent.obtain(time, time, MotionEvent.ACTION_MOVE, 1,
                pad.properties, pad.coords, 0, 0, 0, 0, id, 0, InputDevice.SOURCE_JOYSTICK, 0);
        final Surface t = Bridge.keySurface(w);
        if (t.root() != null) {
            t.input().joystick(t.root(), ev);
        }
        ev.recycle();
    }

    /**
     * Gives the key mapping {@code pad}'s sticks as they are now, and its hat's directions
     * as D-pad keys going down and up. Returns which sticks are not the app's
     * ({@link Bridge#padSticks}' bits): the hat too while one of its directions is a finger.
     */
    private static int mapped(Pad pad, Surface w, long time) {
        int taken = Bridge.padSticks(w.id(), pad.stick(0), pad.stick(1), pad.stick(2),
                pad.stick(3), pad.stick(4), pad.stick(5));
        int pushed = 0;
        if ((taken & HAT) == 0) {
            final float x = pad.stick(4);
            final float y = pad.stick(5);
            pushed = (x < -HAT_PUSHED ? 1 : 0) | (x > HAT_PUSHED ? 2 : 0)
                    | (y < -HAT_PUSHED ? 4 : 0) | (y > HAT_PUSHED ? 8 : 0);
        }
        final int changed = pushed ^ pad.hatDown;
        pad.hatDown = pushed;
        for (int i = 0; i < HAT_KEYS.length && changed != 0; i++) {
            final int bit = 1 << i;
            if ((changed & bit) == 0) {
                continue;
            }
            if ((pushed & bit) != 0) {
                if (KeyTaps.key(w, true, HAT_KEYS[i], time)) {
                    pad.hatTaken |= bit;
                }
            } else if ((pad.hatTaken & bit) != 0) {
                pad.hatTaken &= ~bit;
                KeyTaps.key(w, false, HAT_KEYS[i], time);
            }
        }
        return pad.hatTaken != 0 ? taken | HAT : taken;
    }

    private static native void nStart();

    private static native void nAttach(android.os.MessageQueue queue);

    private static native void nVibrate(int id, long[] pattern, int[] amplitudes, int repeat,
            int token);

    private static native void nCancelVibrate(int id, int token);
}
