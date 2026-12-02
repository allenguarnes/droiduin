package com.example.gamepad;

import android.app.Activity;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.Button;
import android.widget.LinearLayout;

/**
 * Logs what game controllers give an app (tests/framework/gamepad.sh): the devices listed at
 * start and plugged in or out later, every key event with its device, source, repeat count
 * and flags, and joystick motions. It handles BUTTON_Y and BUTTON_START (which finishes) and
 * leaves the rest to the framework: unhandled buttons fall back (BUTTON_A clicks the focused
 * Button as DPAD_CENTER) and unhandled stick and hat motions become D-pad keys.
 */
public class MainActivity extends Activity implements InputManager.InputDeviceListener {
    private static final String TAG = "Gamepad";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout layout = new LinearLayout(this);
        Button button = new Button(this);
        button.setText("Go");
        button.setOnClickListener(v -> Log.d(TAG, "click"));
        layout.addView(button);
        setContentView(layout);
        getSystemService(InputManager.class).registerInputDeviceListener(this, null);
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d.supportsSource(InputDevice.SOURCE_GAMEPAD)) {
                Log.d(TAG, "device " + describe(d));
            }
        }
        Log.d(TAG, "listed");
    }

    private static String describe(InputDevice d) {
        StringBuilder sb = new StringBuilder();
        sb.append(d.getId()).append(" name=").append(d.getName())
                .append(" sources=0x").append(Integer.toHexString(d.getSources()))
                .append(" vendor=0x").append(Integer.toHexString(d.getVendorId()))
                .append(" product=0x").append(Integer.toHexString(d.getProductId()))
                .append(" number=").append(d.getControllerNumber())
                .append(" external=").append(d.isExternal())
                .append(" keyboard=").append(d.getKeyboardType())
                .append(" descriptor=").append(d.getDescriptor().length())
                .append(" hasKeys=").append(java.util.Arrays.toString(d.hasKeys(
                        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_C,
                        KeyEvent.KEYCODE_DPAD_UP)))
                .append(" ranges=");
        for (InputDevice.MotionRange r : d.getMotionRanges()) {
            sb.append(MotionEvent.axisToString(r.getAxis())).append(String.format(
                    "[%.3f,%.3f flat=%.4f fuzz=%.5f] ", r.getMin(), r.getMax(), r.getFlat(),
                    r.getFuzz()));
        }
        return sb.toString().trim();
    }

    @Override
    public void onInputDeviceAdded(int deviceId) {
        Log.d(TAG, "added " + describe(InputDevice.getDevice(deviceId)));
    }

    @Override
    public void onInputDeviceRemoved(int deviceId) {
        Log.d(TAG, "removed " + deviceId + " " + (InputDevice.getDevice(deviceId) == null));
    }

    @Override
    public void onInputDeviceChanged(int deviceId) {
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        Log.d(TAG, "key " + (e.getAction() == KeyEvent.ACTION_DOWN ? "down " : "up ")
                + KeyEvent.keyCodeToString(e.getKeyCode()) + " device=" + e.getDeviceId()
                + " source=0x" + Integer.toHexString(e.getSource())
                + " repeat=" + e.getRepeatCount()
                + " flags=0x" + Integer.toHexString(e.getFlags()));
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e) {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_START) {
            Log.d(TAG, "done");
            finish();
            return true;
        }
        return keyCode == KeyEvent.KEYCODE_BUTTON_Y || super.onKeyDown(keyCode, e);
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            Log.d(TAG, String.format("motion device=%d x=%.3f y=%.3f z=%.3f rz=%.3f hatx=%.3f"
                    + " haty=%.3f ltrigger=%.3f brake=%.3f rtrigger=%.3f gas=%.3f",
                    e.getDeviceId(), e.getX(), e.getY(),
                    e.getAxisValue(MotionEvent.AXIS_Z), e.getAxisValue(MotionEvent.AXIS_RZ),
                    e.getAxisValue(MotionEvent.AXIS_HAT_X), e.getAxisValue(MotionEvent.AXIS_HAT_Y),
                    e.getAxisValue(MotionEvent.AXIS_LTRIGGER),
                    e.getAxisValue(MotionEvent.AXIS_BRAKE),
                    e.getAxisValue(MotionEvent.AXIS_RTRIGGER),
                    e.getAxisValue(MotionEvent.AXIS_GAS)));
        }
        return false;
    }
}
