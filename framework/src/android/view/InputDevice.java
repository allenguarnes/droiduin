package android.view;

/**
 * Input devices. Droiduin delivers all Wayland seat input as device 0, a keyboard, mouse and
 * touch screen in one; -1 is the virtual keyboard of synthesized key events. Neither has
 * vibrators or sensors: their managers are the host's empty ones. Lights and battery state
 * need {@code LightsManager} and {@code BatteryState} implementations, which are not here.
 */
public final class InputDevice implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.InputDevice> CREATOR =
            new android.os.Parcelable.Creator<InputDevice>() {
        @Override
        public InputDevice createFromParcel(android.os.Parcel in) {
            final int id = in.readInt();
            final String name = in.readString();
            final int sources = in.readInt();
            final MotionRange[] ranges = new MotionRange[in.readInt()];
            for (int i = 0; i < ranges.length; i++) {
                ranges[i] = new MotionRange(in.readInt(), in.readInt(), in.readFloat(),
                        in.readFloat());
            }
            return new InputDevice(id, name, sources, ranges);
        }

        @Override
        public InputDevice[] newArray(int size) {
            return new InputDevice[size];
        }
    };
    public static final int KEYBOARD_TYPE_ALPHABETIC = 2;
    public static final int KEYBOARD_TYPE_NONE = 0;
    public static final int KEYBOARD_TYPE_NON_ALPHABETIC = 1;
    @Deprecated public static final int MOTION_RANGE_ORIENTATION = 8;
    @Deprecated public static final int MOTION_RANGE_PRESSURE = 2;
    @Deprecated public static final int MOTION_RANGE_SIZE = 3;
    @Deprecated public static final int MOTION_RANGE_TOOL_MAJOR = 6;
    @Deprecated public static final int MOTION_RANGE_TOOL_MINOR = 7;
    @Deprecated public static final int MOTION_RANGE_TOUCH_MAJOR = 4;
    @Deprecated public static final int MOTION_RANGE_TOUCH_MINOR = 5;
    @Deprecated public static final int MOTION_RANGE_X = 0;
    @Deprecated public static final int MOTION_RANGE_Y = 1;
    public static final int SOURCE_ANY = -256;
    public static final int SOURCE_BLUETOOTH_STYLUS = 49154;
    public static final int SOURCE_CLASS_BUTTON = 1;
    public static final int SOURCE_CLASS_JOYSTICK = 16;
    public static final int SOURCE_CLASS_MASK = 255;
    public static final int SOURCE_CLASS_NONE = 0;
    public static final int SOURCE_CLASS_POINTER = 2;
    public static final int SOURCE_CLASS_POSITION = 8;
    public static final int SOURCE_CLASS_TRACKBALL = 4;
    public static final int SOURCE_DPAD = 513;
    public static final int SOURCE_GAMEPAD = 1025;
    public static final int SOURCE_HDMI = 33554433;
    public static final int SOURCE_JOYSTICK = 16777232;
    public static final int SOURCE_KEYBOARD = 257;
    public static final int SOURCE_MOUSE = 8194;
    public static final int SOURCE_MOUSE_RELATIVE = 131076;
    public static final int SOURCE_ROTARY_ENCODER = 4194304;
    public static final int SOURCE_SENSOR = 67108864;
    public static final int SOURCE_STYLUS = 16386;
    public static final int SOURCE_TOUCHPAD = 1048584;
    public static final int SOURCE_TOUCHSCREEN = 4098;
    public static final int SOURCE_TOUCH_NAVIGATION = 2097152;
    public static final int SOURCE_TRACKBALL = 65540;
    public static final int SOURCE_UNKNOWN = 0;
    private static final float MAX_COORDINATE = Short.MAX_VALUE;
    private static final InputDevice SEAT = new InputDevice(0, "Droiduin seat",
            SOURCE_KEYBOARD | SOURCE_MOUSE | SOURCE_TOUCHSCREEN, new MotionRange[] {
                new MotionRange(MotionEvent.AXIS_X, SOURCE_MOUSE, 0, MAX_COORDINATE),
                new MotionRange(MotionEvent.AXIS_Y, SOURCE_MOUSE, 0, MAX_COORDINATE),
                new MotionRange(MotionEvent.AXIS_VSCROLL, SOURCE_MOUSE, -1, 1),
                new MotionRange(MotionEvent.AXIS_HSCROLL, SOURCE_MOUSE, -1, 1),
                new MotionRange(MotionEvent.AXIS_X, SOURCE_TOUCHSCREEN, 0, MAX_COORDINATE),
                new MotionRange(MotionEvent.AXIS_Y, SOURCE_TOUCHSCREEN, 0, MAX_COORDINATE),
                new MotionRange(MotionEvent.AXIS_PRESSURE, SOURCE_TOUCHSCREEN, 0, 1),
                new MotionRange(MotionEvent.AXIS_SIZE, SOURCE_TOUCHSCREEN, 0, 1),
            });
    private static final InputDevice VIRTUAL = new InputDevice(KeyCharacterMap.VIRTUAL_KEYBOARD,
            "Virtual", SOURCE_KEYBOARD, new MotionRange[0]);

    private final int mId;
    private final String mName;
    private final int mSources;
    private final java.util.List<MotionRange> mRanges;

    private InputDevice(int id, String name, int sources, MotionRange[] ranges) {
        mId = id;
        mName = name;
        mSources = sources;
        mRanges = java.util.List.of(ranges);
    }

    @Override
    public String toString() {
        return "Input Device " + mId + ": " + mName;
    }
    public int describeContents() {
        return 0;
    }
    public android.hardware.BatteryState getBatteryState() {
        throw new droiduin.NotImplemented("android.view.InputDevice#getBatteryState()");
    }
    public int getControllerNumber() {
        return 0;
    }
    public String getDescriptor() {
        return "droiduin:" + mId;
    }
    /** The seat (id 0: keyboard, mouse and touch screen) and the virtual keyboard (-1). */
    public static android.view.InputDevice getDevice(int p0) {
        return p0 == 0 ? SEAT : p0 == KeyCharacterMap.VIRTUAL_KEYBOARD ? VIRTUAL : null;
    }
    public static int[] getDeviceIds() {
        return new int[] {KeyCharacterMap.VIRTUAL_KEYBOARD, 0};
    }
    public int getId() {
        return mId;
    }
    public android.view.KeyCharacterMap getKeyCharacterMap() {
        return KeyCharacterMap.load(mId);
    }
    /** The seat's layout is US QWERTY, so a location's key code is its own. */
    public int getKeyCodeForKeyLocation(int p0) {
        return p0;
    }
    public int getKeyboardType() {
        return KEYBOARD_TYPE_ALPHABETIC;
    }
    public android.hardware.lights.LightsManager getLightsManager() {
        throw new droiduin.NotImplemented("android.view.InputDevice#getLightsManager()");
    }
    public android.view.InputDevice.MotionRange getMotionRange(int p0) {
        for (MotionRange r : mRanges) {
            if (r.mAxis == p0) {
                return r;
            }
        }
        return null;
    }
    public android.view.InputDevice.MotionRange getMotionRange(int p0, int p1) {
        for (MotionRange r : mRanges) {
            if (r.mAxis == p0 && r.mSource == p1) {
                return r;
            }
        }
        return null;
    }
    public java.util.List<android.view.InputDevice.MotionRange> getMotionRanges() {
        return mRanges;
    }
    public String getName() {
        return mName;
    }
    public int getProductId() {
        return 0;
    }
    public android.hardware.SensorManager getSensorManager() {
        return android.hardware.SensorManager.get();
    }
    public int getSources() {
        return mSources;
    }
    public int getVendorId() {
        return 0;
    }
    @Deprecated public android.os.Vibrator getVibrator() {
        return android.os.VibratorManager.defaultVibrator();
    }
    public android.os.VibratorManager getVibratorManager() {
        return android.os.VibratorManager.get();
    }
    public boolean[] hasKeys(int... p0) {
        return KeyCharacterMap.deviceHasKeys(p0);
    }
    public boolean hasMicrophone() {
        return false;
    }
    public boolean isEnabled() {
        return true;
    }
    public boolean isExternal() {
        return false;
    }
    public boolean isVirtual() {
        return mId == KeyCharacterMap.VIRTUAL_KEYBOARD;
    }
    public boolean supportsSource(int p0) {
        return (mSources & p0) == p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(mId);
        p0.writeString(mName);
        p0.writeInt(mSources);
        p0.writeInt(mRanges.size());
        for (MotionRange r : mRanges) {
            p0.writeInt(r.mAxis);
            p0.writeInt(r.mSource);
            p0.writeFloat(r.mMin);
            p0.writeFloat(r.mMax);
        }
    }
    public static final class MotionRange {
        private final int mAxis;
        private final int mSource;
        private final float mMin;
        private final float mMax;

        MotionRange(int axis, int source, float min, float max) {
            mAxis = axis;
            mSource = source;
            mMin = min;
            mMax = max;
        }
        public int getAxis() {
            return mAxis;
        }
        public float getFlat() {
            return 0;
        }
        public float getFuzz() {
            return 0;
        }
        public float getMax() {
            return mMax;
        }
        public float getMin() {
            return mMin;
        }
        public float getRange() {
            return mMax - mMin;
        }
        public float getResolution() {
            return 0;
        }
        public int getSource() {
            return mSource;
        }
        public boolean isFromSource(int p0) {
            return (mSource & p0) == p0;
        }
    }
    public static final class ViewBehavior {
        ViewBehavior() {
        }
        public boolean shouldSmoothScroll(int p0, int p1) {
            return false; // AOSP's default: the device does not ask for smooth scrolling
        }
    }
}
