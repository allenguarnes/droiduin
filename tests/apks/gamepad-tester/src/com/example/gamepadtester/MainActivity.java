package com.example.gamepadtester;

import android.app.Activity;
import android.graphics.Typeface;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.util.Log;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.text.DateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * A game controller tester using only public APIs, so the same APK shows on a phone what a
 * phone gets. Live view (the default) consumes every controller event and draws the chosen
 * controller; navigation test passes them on, to see the framework's fallbacks (focus moved
 * by the D-pad and stick, A clicks, B is Back). Every event is also logged under the tag
 * "GamepadTester".
 */
public class MainActivity extends Activity implements InputManager.InputDeviceListener {
    private static final String TAG = "GamepadTester";
    private static final int LOG_LINES = 30;

    private final SparseArray<PadView.State> mStates = new SparseArray<>();
    private final ArrayDeque<String> mLog = new ArrayDeque<>();
    private final ArrayDeque<String> mNotes = new ArrayDeque<>();
    private final List<Integer> mPickIds = new ArrayList<>();
    /** Titles of the controllers listed, kept to name one after it is unplugged. */
    private final SparseArray<String> mTitles = new SparseArray<>();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private InputManager mInput;
    private PadView mPad;
    private Spinner mPicker;
    private ArrayAdapter<String> mPickerItems;
    private TextView mRate, mNotesView, mDevicesView, mLogView, mVibration, mClicks;
    private GridLayout mGrid;
    private boolean mNavigation;
    /** The device shown when "Last active" is picked: the one that sent the last event. */
    private int mLastDevice = -1;
    private int mEvents, mClickCount;

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            mRate.setText(mEvents + " events/s" + (mNavigation
                    ? "  ·  navigation test: events go to the framework"
                    : "  ·  live view: the tester consumes controller events"));
            mEvents = 0;
            mHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mInput = getSystemService(InputManager.class);
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        mPicker = new Spinner(this);
        mPickerItems = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item);
        mPickerItems.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mPicker.setAdapter(mPickerItems);
        mPicker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                showPad();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                showPad();
            }
        });
        bar.addView(mPicker, new LinearLayout.LayoutParams(0, -2, 1));
        Switch nav = new Switch(this);
        nav.setText("Navigation test");
        nav.setSwitchPadding(dp(8));
        nav.setOnCheckedChangeListener((v, on) -> setNavigation(on));
        bar.addView(nav);
        root.addView(bar);

        mRate = text(root, 13);
        mPad = new PadView(this);
        root.addView(mPad);

        mGrid = new GridLayout(this);
        mGrid.setColumnCount(3);
        for (int i = 1; i <= 9; i++) {
            Button b = new Button(this);
            b.setText(String.valueOf(i));
            int n = i;
            b.setOnClickListener(v -> {
                mClickCount++;
                mClicks.setText("clicked " + mClickCount + " (button " + n + ")");
                Log.d(TAG, "clicked " + mClickCount + " button " + n);
            });
            mGrid.addView(b);
        }
        mGrid.setVisibility(View.GONE);
        root.addView(mGrid, new LinearLayout.LayoutParams(-2, -2));
        mClicks = text(root, 14);
        mClicks.setVisibility(View.GONE);

        LinearLayout rumble = new LinearLayout(this);
        rumble.setGravity(Gravity.CENTER_VERTICAL);
        Button rumbleButton = new Button(this);
        rumbleButton.setText("Rumble");
        rumbleButton.setOnClickListener(v -> rumble());
        rumble.addView(rumbleButton);
        mVibration = new TextView(this);
        mVibration.setPadding(dp(8), 0, 0, 0);
        rumble.addView(mVibration);
        root.addView(rumble);

        mNotesView = text(root, 13);
        heading(root, "Devices");
        mDevicesView = mono(text(root, 12));
        heading(root, "Event log (newest first)");
        mLogView = mono(text(root, 12));

        ScrollView scroll = new ScrollView(this);
        // Edge to edge (target SDK 35): keep clear of the action bar and system bars.
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);
        refreshDevices();
        mPad.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mInput.registerInputDeviceListener(this, null);
        refreshDevices();
        mHandler.post(mTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        mInput.unregisterInputDeviceListener(this);
        mHandler.removeCallbacks(mTick);
    }

    private void setNavigation(boolean on) {
        mNavigation = on;
        mGrid.setVisibility(on ? View.VISIBLE : View.GONE);
        mClicks.setVisibility(on ? View.VISIBLE : View.GONE);
        (on ? mGrid.getChildAt(4) : mPad).requestFocus();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (!fromController(e)) {
            return super.dispatchKeyEvent(e);
        }
        int code = e.getKeyCode();
        PadView.State s = state(e.getDeviceId());
        if (code < s.keys.length && e.getAction() != KeyEvent.ACTION_MULTIPLE) {
            s.keys[code] = e.getAction() == KeyEvent.ACTION_DOWN;
        }
        record(e.getDeviceId(), "key " + (e.getAction() == KeyEvent.ACTION_DOWN ? "down " : "up ")
                + KeyEvent.keyCodeToString(code) + " scan=" + e.getScanCode()
                + " repeat=" + e.getRepeatCount() + " flags=0x" + Integer.toHexString(e.getFlags())
                + " device=" + e.getDeviceId() + " source=0x" + Integer.toHexString(e.getSource()));
        return mNavigation ? super.dispatchKeyEvent(e) : true;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (!fromController(e)) {
            return super.dispatchGenericMotionEvent(e);
        }
        PadView.State s = state(e.getDeviceId());
        StringBuilder sb = new StringBuilder("motion ").append(MotionEvent.actionToString(e.getAction()));
        InputDevice d = e.getDevice();
        if (d != null) {
            for (InputDevice.MotionRange r : d.getMotionRanges()) {
                int axis = r.getAxis();
                float v = e.getAxisValue(axis);
                if (axis < s.axes.length && v != s.axes[axis]) {
                    s.axes[axis] = v;
                    sb.append(' ').append(MotionEvent.axisToString(axis).substring(5))
                            .append('=').append(String.format("%.3f", v));
                }
            }
        }
        record(e.getDeviceId(), sb.append(" history=").append(e.getHistorySize())
                .append(" device=").append(e.getDeviceId()).toString());
        return mNavigation ? super.dispatchGenericMotionEvent(e) : true;
    }

    @Override
    public void onBackPressed() {
        if (!mNavigation) {
            super.onBackPressed();
            return;
        }
        Toast.makeText(this, "Back pressed", Toast.LENGTH_SHORT).show();
        Log.d(TAG, "back pressed");
    }

    @Override
    public void onInputDeviceAdded(int id) {
        note("Added", id);
    }

    @Override
    public void onInputDeviceChanged(int id) {
        note("Changed", id);
    }

    @Override
    public void onInputDeviceRemoved(int id) {
        mStates.remove(id);
        note("Removed", id);
    }

    private static boolean fromController(android.view.InputEvent e) {
        return e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK)
                || Devices.isController(e.getDevice());
    }

    private PadView.State state(int device) {
        PadView.State s = mStates.get(device);
        if (s == null) {
            s = new PadView.State();
            mStates.put(device, s);
        }
        return s;
    }

    private void record(int device, String line) {
        Log.d(TAG, line);
        mEvents++;
        mLog.addFirst(line);
        if (mLog.size() > LOG_LINES) {
            mLog.removeLast();
        }
        mLogView.setText(String.join("\n", mLog));
        mLastDevice = device;
        showPad();
    }

    private void note(String what, int id) {
        InputDevice d = InputDevice.getDevice(id);
        String line = DateFormat.getTimeInstance().format(new Date()) + "  " + what + " "
                + (d != null ? Devices.title(d) : mTitles.get(id, "#" + id));
        Log.d(TAG, line);
        Toast.makeText(this, line, Toast.LENGTH_SHORT).show();
        mNotes.addFirst(line);
        if (mNotes.size() > 5) {
            mNotes.removeLast();
        }
        mNotesView.setText(String.join("\n", mNotes));
        refreshDevices();
    }

    /** Lists the controllers in the picker and the Devices section. */
    private void refreshDevices() {
        int picked = pickedDevice();
        mPickIds.clear();
        mPickIds.add(-1);
        mPickerItems.clear();
        mPickerItems.add("Last active controller");
        StringBuilder sb = new StringBuilder();
        for (int id : mInput.getInputDeviceIds()) {
            InputDevice d = mInput.getInputDevice(id);
            if (Devices.isController(d)) {
                mPickIds.add(id);
                mTitles.put(id, Devices.title(d));
                mPickerItems.add(Devices.title(d));
                sb.append(Devices.describe(d)).append('\n');
            }
        }
        mDevicesView.setText(sb.length() == 0 ? "No game controller connected." : sb.toString().trim());
        mPicker.setSelection(Math.max(0, mPickIds.indexOf(picked)));
        showPad();
    }

    /** The device picked by the user, or -1 for "Last active". */
    private int pickedDevice() {
        int i = mPicker.getSelectedItemPosition();
        return i > 0 && i < mPickIds.size() ? mPickIds.get(i) : -1;
    }

    private void showPad() {
        int id = pickedDevice();
        if (id == -1) {
            id = mLastDevice;
        }
        InputDevice d = id == -1 ? null : InputDevice.getDevice(id);
        if (d == null) {
            mPad.show(null, "Press a button on a controller");
            mVibration.setText("");
            return;
        }
        mPad.show(state(id), Devices.title(d));
        mVibration.setText(Devices.hasVibrator(d) ? "has a vibrator" : "no vibrator");
    }

    private void rumble() {
        int id = pickedDevice() != -1 ? pickedDevice() : mLastDevice;
        InputDevice d = id == -1 ? null : InputDevice.getDevice(id);
        if (d == null || !Devices.hasVibrator(d)) {
            Toast.makeText(this, "no vibrator", Toast.LENGTH_SHORT).show();
            return;
        }
        d.getVibratorManager().getDefaultVibrator()
                .vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private TextView text(LinearLayout parent, int sp) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setPadding(0, dp(4), 0, dp(4));
        parent.addView(t);
        return t;
    }

    private void heading(LinearLayout parent, String title) {
        TextView t = text(parent, 16);
        t.setText(title);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(12), 0, dp(2));
    }

    private static TextView mono(TextView t) {
        t.setTypeface(Typeface.MONOSPACE);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
