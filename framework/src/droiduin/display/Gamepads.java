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
// Derived from AOSP frameworks/native/services/inputflinger/reader/EventHub.cpp and
// frameworks/base/data/keyboards/Generic.kcm @ android-15.0.0_r36

package droiduin.display;

import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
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
 *       ({@link KeyTaps}).
 *   <li>Windows without focus, and apps without a focused window, get nothing.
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
        final int[] axes;
        /** The axis values of the last motion, filled by the natives. */
        final float[] values;
        final MotionEvent.PointerProperties[] properties = {new MotionEvent.PointerProperties()};
        final MotionEvent.PointerCoords[] coords = {new MotionEvent.PointerCoords()};

        Pad(InputDevice device, int[] axes) {
            this.device = device;
            this.axes = axes;
            this.values = new float[axes.length];
            properties[0].toolType = MotionEvent.TOOL_TYPE_UNKNOWN;
        }
    }

    private static final Object sLock = new Object();
    private static boolean sStarted;
    /** The controllers present at start are being listed: no listener hears of them. */
    private static boolean sListing;
    private static volatile Pad[] sPads = new Pad[0];
    /** Bit n: controller number n + 1 is taken. */
    private static int sNumbers;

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
            int product, int sources, int[] axes, float[] ranges, int[] keyCodes) {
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
                    vendor, product, number, sources, bus == 0x03 || bus == 0x05, axes, ranges,
                    keyCodes);
            pad = new Pad(device, axes);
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
        if (pad == null || w == null || w.root() == null || KeyTaps.editing()) {
            return;
        }
        final MotionEvent.PointerCoords coords = pad.coords[0];
        for (int i = 0; i < pad.axes.length; i++) {
            coords.setAxisValue(pad.axes[i], pad.values[i]);
        }
        final MotionEvent ev = MotionEvent.obtain(time, time, MotionEvent.ACTION_MOVE, 1,
                pad.properties, pad.coords, 0, 0, 0, 0, id, 0, InputDevice.SOURCE_JOYSTICK, 0);
        final Surface t = Bridge.keySurface(w);
        if (t.root() != null) {
            t.input().joystick(t.root(), ev);
        }
        ev.recycle();
    }

    private static native void nStart();

    private static native void nAttach(android.os.MessageQueue queue);
}
