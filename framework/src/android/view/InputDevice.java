package android.view;

/**
 * Input devices. Droiduin delivers all Wayland seat input as device 0, a keyboard, mouse and
 * touch screen in one; -1 is the virtual keyboard of synthesized key events. Game controllers
 * are devices of their own, from 1 up ({@link droiduin.display.Gamepads}), described as AOSP's
 * input reader describes them: sources, motion ranges, key codes, ids, descriptor, controller
 * number. A controller that rumbles has vibrators, as AOSP's
 * ({@link android.hardware.input.InputDeviceVibratorManager}); the other devices' vibrator
 * managers, and every device's sensor manager, are the host's empty ones. Lights and battery
 * state need {@code LightsManager} and {@code BatteryState} implementations, which are not
 * here.
 */
public final class InputDevice implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.InputDevice> CREATOR =
            new android.os.Parcelable.Creator<InputDevice>() {
        @Override
        public InputDevice createFromParcel(android.os.Parcel in) {
            final int id = in.readInt();
            final String name = in.readString();
            final String descriptor = in.readString();
            final int vendor = in.readInt();
            final int product = in.readInt();
            final int controllerNumber = in.readInt();
            final int sources = in.readInt();
            final int keyboardType = in.readInt();
            final boolean external = in.readInt() != 0;
            final boolean hasVibrator = in.readInt() != 0;
            final MotionRange[] ranges = new MotionRange[in.readInt()];
            for (int i = 0; i < ranges.length; i++) {
                ranges[i] = new MotionRange(in.readInt(), in.readInt(), in.readFloat(),
                        in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat());
            }
            return new InputDevice(id, name, descriptor, vendor, product, controllerNumber,
                    sources, keyboardType, external, hasVibrator, ranges, in.createIntArray());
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
    private static final InputDevice SEAT = new InputDevice(0, "Droiduin seat", "droiduin:0", 0,
            0, 0, SOURCE_KEYBOARD | SOURCE_MOUSE | SOURCE_TOUCHSCREEN, KEYBOARD_TYPE_ALPHABETIC,
            false, false, new MotionRange[] {
                new MotionRange(MotionEvent.AXIS_X, SOURCE_MOUSE, 0, MAX_COORDINATE),
                new MotionRange(MotionEvent.AXIS_Y, SOURCE_MOUSE, 0, MAX_COORDINATE),
                new MotionRange(MotionEvent.AXIS_VSCROLL, SOURCE_MOUSE, -1, 1),
                new MotionRange(MotionEvent.AXIS_HSCROLL, SOURCE_MOUSE, -1, 1),
                new MotionRange(MotionEvent.AXIS_X, SOURCE_TOUCHSCREEN, 0, MAX_COORDINATE),
                new MotionRange(MotionEvent.AXIS_Y, SOURCE_TOUCHSCREEN, 0, MAX_COORDINATE),
                new MotionRange(MotionEvent.AXIS_PRESSURE, SOURCE_TOUCHSCREEN, 0, 1),
                new MotionRange(MotionEvent.AXIS_SIZE, SOURCE_TOUCHSCREEN, 0, 1),
            }, null);
    private static final InputDevice VIRTUAL = new InputDevice(KeyCharacterMap.VIRTUAL_KEYBOARD,
            "Virtual", "droiduin:-1", 0, 0, 0, SOURCE_KEYBOARD, KEYBOARD_TYPE_ALPHABETIC, false,
            false, new MotionRange[0], null);

    private final int mId;
    private final String mName;
    private final String mDescriptor;
    private final int mVendorId;
    private final int mProductId;
    private final int mControllerNumber;
    private final int mSources;
    private final int mKeyboardType;
    private final boolean mExternal;
    private final boolean mHasVibrator;
    private final java.util.List<MotionRange> mRanges;
    /** The key codes the device has, sorted; null: every key code (the seat's keyboard). */
    private final int[] mKeyCodes;
    /** Made on first use, as AOSP's. */
    private android.os.Vibrator mVibrator;
    private android.os.VibratorManager mVibratorManager;

    private InputDevice(int id, String name, String descriptor, int vendorId, int productId,
            int controllerNumber, int sources, int keyboardType, boolean external,
            boolean hasVibrator, MotionRange[] ranges, int[] keyCodes) {
        mId = id;
        mName = name;
        mDescriptor = descriptor;
        mVendorId = vendorId;
        mProductId = productId;
        mControllerNumber = controllerNumber;
        mSources = sources;
        mKeyboardType = keyboardType;
        mExternal = external;
        mHasVibrator = hasVibrator;
        mRanges = java.util.List.of(ranges);
        mKeyCodes = keyCodes;
    }

    /**
     * A game controller: {@code axes} its joystick axes, {@code ranges} each one's min, max,
     * flat, fuzz and resolution, {@code keyCodes} the key codes its buttons make (sorted);
     * {@code hasVibrator}: it rumbles.
     */
    @droiduin.Internal
    public static InputDevice gamepad(int id, String name, String descriptor, int vendorId,
            int productId, int controllerNumber, int sources, boolean external,
            boolean hasVibrator, int[] axes, float[] ranges, int[] keyCodes) {
        final MotionRange[] motionRanges = new MotionRange[axes.length];
        for (int i = 0; i < axes.length; i++) {
            final int r = i * 5;
            motionRanges[i] = new MotionRange(axes[i], SOURCE_JOYSTICK, ranges[r],
                    ranges[r + 1], ranges[r + 2], ranges[r + 3], ranges[r + 4]);
        }
        return new InputDevice(id, name, descriptor, vendorId, productId, controllerNumber,
                sources, (sources & SOURCE_KEYBOARD) == SOURCE_KEYBOARD
                        ? KEYBOARD_TYPE_NON_ALPHABETIC : KEYBOARD_TYPE_NONE,
                external, hasVibrator, motionRanges, keyCodes);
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
        return mControllerNumber;
    }
    public String getDescriptor() {
        return mDescriptor;
    }
    /**
     * The seat (id 0: keyboard, mouse and touch screen), the virtual keyboard (-1), or a game
     * controller.
     */
    public static android.view.InputDevice getDevice(int p0) {
        if (p0 == 0) {
            return SEAT;
        }
        return p0 == KeyCharacterMap.VIRTUAL_KEYBOARD ? VIRTUAL
                : droiduin.display.Gamepads.device(p0);
    }
    public static int[] getDeviceIds() {
        final int[] pads = droiduin.display.Gamepads.ids();
        final int[] ids = new int[2 + pads.length];
        ids[0] = KeyCharacterMap.VIRTUAL_KEYBOARD;
        System.arraycopy(pads, 0, ids, 2, pads.length);
        return ids;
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
        return mKeyboardType;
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
        return mProductId;
    }
    public android.hardware.SensorManager getSensorManager() {
        return android.hardware.SensorManager.get();
    }
    public int getSources() {
        return mSources;
    }
    public int getVendorId() {
        return mVendorId;
    }
    /** The whole device's vibrator (both motors of a controller that rumbles), or none. */
    @Deprecated public android.os.Vibrator getVibrator() {
        synchronized (mRanges) {
            if (mVibrator == null) {
                mVibrator = mHasVibrator
                        ? android.hardware.input.InputDeviceVibrator.forDevice(mId)
                        : android.os.VibratorManager.defaultVibrator();
            }
            return mVibrator;
        }
    }
    public android.os.VibratorManager getVibratorManager() {
        synchronized (mRanges) {
            if (mVibratorManager == null) {
                mVibratorManager = mHasVibrator
                        ? new android.hardware.input.InputDeviceVibratorManager(mId)
                        : android.os.VibratorManager.get();
            }
            return mVibratorManager;
        }
    }
    public boolean[] hasKeys(int... p0) {
        if (mKeyCodes == null) {
            return KeyCharacterMap.deviceHasKeys(p0);
        }
        final boolean[] has = new boolean[p0.length];
        for (int i = 0; i < p0.length; i++) {
            has[i] = java.util.Arrays.binarySearch(mKeyCodes, p0[i]) >= 0;
        }
        return has;
    }
    public boolean hasMicrophone() {
        return false;
    }
    public boolean isEnabled() {
        return true;
    }
    public boolean isExternal() {
        return mExternal;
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
        p0.writeString(mDescriptor);
        p0.writeInt(mVendorId);
        p0.writeInt(mProductId);
        p0.writeInt(mControllerNumber);
        p0.writeInt(mSources);
        p0.writeInt(mKeyboardType);
        p0.writeInt(mExternal ? 1 : 0);
        p0.writeInt(mHasVibrator ? 1 : 0);
        p0.writeInt(mRanges.size());
        for (MotionRange r : mRanges) {
            p0.writeInt(r.mAxis);
            p0.writeInt(r.mSource);
            p0.writeFloat(r.mMin);
            p0.writeFloat(r.mMax);
            p0.writeFloat(r.mFlat);
            p0.writeFloat(r.mFuzz);
            p0.writeFloat(r.mResolution);
        }
        p0.writeIntArray(mKeyCodes);
    }
    public static final class MotionRange {
        private final int mAxis;
        private final int mSource;
        private final float mMin;
        private final float mMax;
        private final float mFlat;
        private final float mFuzz;
        private final float mResolution;

        MotionRange(int axis, int source, float min, float max) {
            this(axis, source, min, max, 0, 0, 0);
        }

        MotionRange(int axis, int source, float min, float max, float flat, float fuzz,
                float resolution) {
            mAxis = axis;
            mSource = source;
            mMin = min;
            mMax = max;
            mFlat = flat;
            mFuzz = fuzz;
            mResolution = resolution;
        }
        public int getAxis() {
            return mAxis;
        }
        public float getFlat() {
            return mFlat;
        }
        public float getFuzz() {
            return mFuzz;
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
            return mResolution;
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
