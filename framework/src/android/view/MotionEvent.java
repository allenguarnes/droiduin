package android.view;

/**
 * A movement event (touch, mouse, stylus). Pure Java: Android backs this class with a native
 * {@code MotionEvent}; here the samples live in arrays of this object. Axis values are stored
 * in window space, one sample per {@link #addBatch} plus the current one, and an affine
 * transform (the offset {@link #offsetLocation} accumulates as the event travels down the view
 * tree, and any {@link #transform} matrix) maps them to what {@link #getX} and the other
 * getters return. {@link #getRawX} omits the transform. As in AOSP, the transform does not move
 * joystick, touchpad or relative-mouse axes, and only the linear part applies to events that
 * are not from a pointer source. Instances are pooled ({@link #obtain} / {@link #recycle}).
 */
public final class MotionEvent extends android.view.InputEvent implements android.os.Parcelable {
    public static final int ACTION_BUTTON_PRESS = 11;
    public static final int ACTION_BUTTON_RELEASE = 12;
    public static final int ACTION_CANCEL = 3;
    public static final int ACTION_DOWN = 0;
    public static final int ACTION_HOVER_ENTER = 9;
    public static final int ACTION_HOVER_EXIT = 10;
    public static final int ACTION_HOVER_MOVE = 7;
    public static final int ACTION_MASK = 255;
    public static final int ACTION_MOVE = 2;
    public static final int ACTION_OUTSIDE = 4;
    @Deprecated public static final int ACTION_POINTER_1_DOWN = 5;
    @Deprecated public static final int ACTION_POINTER_1_UP = 6;
    @Deprecated public static final int ACTION_POINTER_2_DOWN = 261;
    @Deprecated public static final int ACTION_POINTER_2_UP = 262;
    @Deprecated public static final int ACTION_POINTER_3_DOWN = 517;
    @Deprecated public static final int ACTION_POINTER_3_UP = 518;
    public static final int ACTION_POINTER_DOWN = 5;
    @Deprecated public static final int ACTION_POINTER_ID_MASK = 65280;
    @Deprecated public static final int ACTION_POINTER_ID_SHIFT = 8;
    public static final int ACTION_POINTER_INDEX_MASK = 65280;
    public static final int ACTION_POINTER_INDEX_SHIFT = 8;
    public static final int ACTION_POINTER_UP = 6;
    public static final int ACTION_SCROLL = 8;
    public static final int ACTION_UP = 1;
    public static final int AXIS_BRAKE = 23;
    public static final int AXIS_DISTANCE = 24;
    public static final int AXIS_GAS = 22;
    public static final int AXIS_GENERIC_1 = 32;
    public static final int AXIS_GENERIC_10 = 41;
    public static final int AXIS_GENERIC_11 = 42;
    public static final int AXIS_GENERIC_12 = 43;
    public static final int AXIS_GENERIC_13 = 44;
    public static final int AXIS_GENERIC_14 = 45;
    public static final int AXIS_GENERIC_15 = 46;
    public static final int AXIS_GENERIC_16 = 47;
    public static final int AXIS_GENERIC_2 = 33;
    public static final int AXIS_GENERIC_3 = 34;
    public static final int AXIS_GENERIC_4 = 35;
    public static final int AXIS_GENERIC_5 = 36;
    public static final int AXIS_GENERIC_6 = 37;
    public static final int AXIS_GENERIC_7 = 38;
    public static final int AXIS_GENERIC_8 = 39;
    public static final int AXIS_GENERIC_9 = 40;
    public static final int AXIS_GESTURE_PINCH_SCALE_FACTOR = 52;
    public static final int AXIS_GESTURE_SCROLL_X_DISTANCE = 50;
    public static final int AXIS_GESTURE_SCROLL_Y_DISTANCE = 51;
    public static final int AXIS_GESTURE_X_OFFSET = 48;
    public static final int AXIS_GESTURE_Y_OFFSET = 49;
    public static final int AXIS_HAT_X = 15;
    public static final int AXIS_HAT_Y = 16;
    public static final int AXIS_HSCROLL = 10;
    public static final int AXIS_LTRIGGER = 17;
    public static final int AXIS_ORIENTATION = 8;
    public static final int AXIS_PRESSURE = 2;
    public static final int AXIS_RELATIVE_X = 27;
    public static final int AXIS_RELATIVE_Y = 28;
    public static final int AXIS_RTRIGGER = 18;
    public static final int AXIS_RUDDER = 20;
    public static final int AXIS_RX = 12;
    public static final int AXIS_RY = 13;
    public static final int AXIS_RZ = 14;
    public static final int AXIS_SCROLL = 26;
    public static final int AXIS_SIZE = 3;
    public static final int AXIS_THROTTLE = 19;
    public static final int AXIS_TILT = 25;
    public static final int AXIS_TOOL_MAJOR = 6;
    public static final int AXIS_TOOL_MINOR = 7;
    public static final int AXIS_TOUCH_MAJOR = 4;
    public static final int AXIS_TOUCH_MINOR = 5;
    public static final int AXIS_VSCROLL = 9;
    public static final int AXIS_WHEEL = 21;
    public static final int AXIS_X = 0;
    public static final int AXIS_Y = 1;
    public static final int AXIS_Z = 11;
    public static final int BUTTON_BACK = 8;
    public static final int BUTTON_FORWARD = 16;
    public static final int BUTTON_PRIMARY = 1;
    public static final int BUTTON_SECONDARY = 2;
    public static final int BUTTON_STYLUS_PRIMARY = 32;
    public static final int BUTTON_STYLUS_SECONDARY = 64;
    public static final int BUTTON_TERTIARY = 4;
    public static final int CLASSIFICATION_AMBIGUOUS_GESTURE = 1;
    public static final int CLASSIFICATION_DEEP_PRESS = 2;
    public static final int CLASSIFICATION_NONE = 0;
    public static final int CLASSIFICATION_PINCH = 5;
    public static final int CLASSIFICATION_TWO_FINGER_SWIPE = 3;
    public static final android.os.Parcelable.Creator<android.view.MotionEvent> CREATOR =
            new android.os.Parcelable.Creator<MotionEvent>() {
        @Override
        public MotionEvent createFromParcel(android.os.Parcel in) {
            in.readInt(); // skip the token: this is a MotionEvent
            return createFromParcelBody(in);
        }

        @Override
        public MotionEvent[] newArray(int size) {
            return new MotionEvent[size];
        }
    };
    public static final int EDGE_BOTTOM = 2;
    public static final int EDGE_LEFT = 4;
    public static final int EDGE_RIGHT = 8;
    public static final int EDGE_TOP = 1;
    public static final int FLAG_CANCELED = 32;
    public static final int FLAG_WINDOW_IS_OBSCURED = 1;
    public static final int FLAG_WINDOW_IS_PARTIALLY_OBSCURED = 2;
    public static final int INVALID_POINTER_ID = -1;
    public static final int TOOL_TYPE_ERASER = 4;
    public static final int TOOL_TYPE_FINGER = 1;
    public static final int TOOL_TYPE_MOUSE = 3;
    public static final int TOOL_TYPE_STYLUS = 2;
    public static final int TOOL_TYPE_UNKNOWN = 0;
    /** Axes stored per pointer and sample: AOSP's {@code PointerCoords} holds axes 0 to 63. */
    private static final int NUM_AXES = 64;
    private static final int MAX_POOL = 10;
    /** InputEvent's parcel token for a MotionEvent. */
    static final int PARCEL_TOKEN_MOTION_EVENT = 1;
    /** Size of the input event HMAC that AOSP's native parcel format carries (all zero here). */
    private static final int HMAC_SIZE = 32;
    /** Native {@code MAX_POINTERS} and {@code MAX_SAMPLES} bound what a parcel may claim. */
    private static final int MAX_POINTERS = 16;
    private static final int MAX_SAMPLES = 1 << 15;

    private static final Object sPoolLock = new Object();
    private static MotionEvent sPool;
    private static int sPoolSize;

    private MotionEvent mNext;
    private boolean mRecycled;

    private int mDeviceId;
    private int mSource;
    private int mDisplayId;
    private int mAction;
    private int mActionButton;
    private int mFlags;
    private int mEdgeFlags;
    private int mMetaState;
    private int mButtonState;
    private int mClassification;
    private float mXPrecision;
    private float mYPrecision;
    private long mDownTimeNanos;
    private int mPointerCount;
    /** Historical samples plus the current one (always the last); at least 1. */
    private int mSampleCount;
    private int[] mPointerIds = new int[2];
    private int[] mToolTypes = new int[2];
    private long[] mSampleTimesNanos = new long[1];
    /**
     * {@code NUM_AXES} values per pointer per sample, sample-major, in window coordinates:
     * the value of {@code axis} for pointer {@code p} in sample {@code s} is at
     * {@code (s * mPointerCount + p) * NUM_AXES + axis}.
     */
    private float[] mAxes = new float[2 * NUM_AXES];

    // Transform from stored to reported coordinates, x' = mSx*x + mKx*y + mTx and
    // y' = mKy*x + mSy*y + mTy (a Skia matrix without perspective).
    private float mSx;
    private float mKx;
    private float mTx;
    private float mKy;
    private float mSy;
    private float mTy;

    private MotionEvent() {
    }

    private static MotionEvent obtain() {
        final MotionEvent ev;
        synchronized (sPoolLock) {
            if (sPool == null) {
                return new MotionEvent();
            }
            ev = sPool;
            sPool = ev.mNext;
            sPoolSize--;
        }
        ev.mNext = null;
        ev.mRecycled = false;
        return ev;
    }

    /** Room for {@code samples} samples of {@code count} pointers; existing data is dropped. */
    private void ensureCapacity(int count, int samples) {
        if (mPointerIds.length < count) {
            mPointerIds = new int[count];
            mToolTypes = new int[count];
        }
        if (mSampleTimesNanos.length < samples) {
            mSampleTimesNanos = new long[samples];
        }
        if (mAxes.length < samples * count * NUM_AXES) {
            mAxes = new float[samples * count * NUM_AXES];
        }
    }

    private void initialize(int deviceId, int source, int displayId, int action, int flags,
            int edgeFlags, int metaState, int buttonState, float xPrecision, float yPrecision,
            long downTimeNanos, long eventTimeNanos) {
        mDeviceId = deviceId;
        mSource = source;
        mDisplayId = displayId;
        mAction = action;
        mActionButton = 0;
        mFlags = flags;
        mEdgeFlags = edgeFlags;
        mMetaState = metaState;
        mButtonState = buttonState;
        mClassification = CLASSIFICATION_NONE;
        mXPrecision = xPrecision;
        mYPrecision = yPrecision;
        mDownTimeNanos = downTimeNanos;
        mSampleCount = 1;
        mSampleTimesNanos[0] = eventTimeNanos;
        setIdentity();
    }

    private void setIdentity() {
        mSx = mSy = 1;
        mKx = mKy = mTx = mTy = 0;
    }

    private void setPointers(int pointerCount, int[] ids, int[] toolTypes,
            android.view.MotionEvent.PointerCoords[] coords) {
        if (pointerCount < 1) {
            throw new IllegalArgumentException("pointerCount must be at least 1");
        }
        ensureCapacity(pointerCount, 1);
        mPointerCount = pointerCount;
        java.util.Arrays.fill(mAxes, 0, pointerCount * NUM_AXES, 0f);
        for (int i = 0; i < pointerCount; i++) {
            mPointerIds[i] = ids[i];
            mToolTypes[i] = toolTypes == null ? TOOL_TYPE_UNKNOWN : toolTypes[i];
            coords[i].writeTo(mAxes, i * NUM_AXES);
        }
    }

    public static android.view.MotionEvent obtain(long downTime, long eventTime, int action, int pointerCount, android.view.MotionEvent.PointerProperties[] pointerProperties, android.view.MotionEvent.PointerCoords[] pointerCoords, int metaState, int buttonState, float xPrecision, float yPrecision, int deviceId, int edgeFlags, int source, int displayId, int flags, int classification) {
        MotionEvent ev = obtain(downTime, eventTime, action, pointerCount, pointerProperties,
                pointerCoords, metaState, buttonState, xPrecision, yPrecision, deviceId,
                edgeFlags, source, displayId, flags);
        ev.mClassification = classification;
        return ev;
    }

    public static android.view.MotionEvent obtain(long downTime, long eventTime, int action, int pointerCount, android.view.MotionEvent.PointerProperties[] pointerProperties, android.view.MotionEvent.PointerCoords[] pointerCoords, int metaState, int buttonState, float xPrecision, float yPrecision, int deviceId, int edgeFlags, int source, int flags) {
        return obtain(downTime, eventTime, action, pointerCount, pointerProperties, pointerCoords,
                metaState, buttonState, xPrecision, yPrecision, deviceId, edgeFlags, source, 0,
                flags);
    }

    private static MotionEvent obtain(long downTime, long eventTime, int action,
            int pointerCount, PointerProperties[] pointerProperties, PointerCoords[] pointerCoords,
            int metaState, int buttonState, float xPrecision, float yPrecision, int deviceId,
            int edgeFlags, int source, int displayId, int flags) {
        MotionEvent ev = obtain();
        ev.initialize(deviceId, source, displayId, action, flags, edgeFlags, metaState,
                buttonState, xPrecision, yPrecision, downTime * 1_000_000L,
                eventTime * 1_000_000L);
        int[] ids = new int[pointerCount];
        int[] tools = new int[pointerCount];
        for (int i = 0; i < pointerCount; i++) {
            ids[i] = pointerProperties[i].id;
            tools[i] = pointerProperties[i].toolType;
        }
        ev.setPointers(pointerCount, ids, tools, pointerCoords);
        return ev;
    }

    @Deprecated public static android.view.MotionEvent obtain(long downTime, long eventTime, int action, int pointerCount, int[] pointerIds, android.view.MotionEvent.PointerCoords[] pointerCoords, int metaState, float xPrecision, float yPrecision, int deviceId, int edgeFlags, int source, int flags) {
        MotionEvent ev = obtain();
        ev.initialize(deviceId, source, 0, action, flags, edgeFlags, metaState, 0, xPrecision,
                yPrecision, downTime * 1_000_000L, eventTime * 1_000_000L);
        ev.setPointers(pointerCount, pointerIds, null, pointerCoords);
        return ev;
    }

    /** As in AOSP, the event comes from {@code SOURCE_CLASS_POINTER} on display 0. */
    public static android.view.MotionEvent obtain(long downTime, long eventTime, int action, float x, float y, float pressure, float size, int metaState, float xPrecision, float yPrecision, int deviceId, int edgeFlags) {
        MotionEvent ev = obtain();
        ev.initialize(deviceId, InputDevice.SOURCE_CLASS_POINTER, 0, action, 0, edgeFlags,
                metaState, 0, xPrecision, yPrecision, downTime * 1_000_000L,
                eventTime * 1_000_000L);
        ev.ensureCapacity(1, 1);
        ev.mPointerCount = 1;
        ev.mPointerIds[0] = 0;
        ev.mToolTypes[0] = TOOL_TYPE_UNKNOWN;
        java.util.Arrays.fill(ev.mAxes, 0, NUM_AXES, 0f);
        ev.mAxes[AXIS_X] = x;
        ev.mAxes[AXIS_Y] = y;
        ev.mAxes[AXIS_PRESSURE] = pressure;
        ev.mAxes[AXIS_SIZE] = size;
        return ev;
    }

    /** The pointer count is ignored, as in AOSP: the event has one pointer. */
    @Deprecated public static android.view.MotionEvent obtain(long downTime, long eventTime, int action, int pointerCount, float x, float y, float pressure, float size, int metaState, float xPrecision, float yPrecision, int deviceId, int edgeFlags) {
        return obtain(downTime, eventTime, action, x, y, pressure, size, metaState, xPrecision,
                yPrecision, deviceId, edgeFlags);
    }

    public static android.view.MotionEvent obtain(long downTime, long eventTime, int action, float x, float y, int metaState) {
        return obtain(downTime, eventTime, action, x, y, 1.0f, 1.0f, metaState, 1.0f, 1.0f, 0, 0);
    }

    public static android.view.MotionEvent obtain(android.view.MotionEvent other) {
        if (other == null) {
            throw new IllegalArgumentException("other motion event must not be null");
        }
        MotionEvent ev = obtain();
        ev.copyFrom(other, true);
        return ev;
    }

    public static android.view.MotionEvent obtainNoHistory(android.view.MotionEvent other) {
        if (other == null) {
            throw new IllegalArgumentException("other motion event must not be null");
        }
        MotionEvent ev = obtain();
        ev.copyFrom(other, false);
        return ev;
    }

    private void copyFrom(MotionEvent o, boolean keepHistory) {
        initialize(o.mDeviceId, o.mSource, o.mDisplayId, o.mAction, o.mFlags, o.mEdgeFlags,
                o.mMetaState, o.mButtonState, o.mXPrecision, o.mYPrecision, o.mDownTimeNanos,
                0);
        mActionButton = o.mActionButton;
        mClassification = o.mClassification;
        copyTransform(o);
        final int count = o.mPointerCount;
        final int first = keepHistory ? 0 : o.mSampleCount - 1;
        final int samples = o.mSampleCount - first;
        ensureCapacity(count, samples);
        mPointerCount = count;
        mSampleCount = samples;
        System.arraycopy(o.mPointerIds, 0, mPointerIds, 0, count);
        System.arraycopy(o.mToolTypes, 0, mToolTypes, 0, count);
        System.arraycopy(o.mSampleTimesNanos, first, mSampleTimesNanos, 0, samples);
        System.arraycopy(o.mAxes, first * count * NUM_AXES, mAxes, 0,
                samples * count * NUM_AXES);
    }

    private void copyTransform(MotionEvent o) {
        mSx = o.mSx;
        mKx = o.mKx;
        mTx = o.mTx;
        mKy = o.mKy;
        mSy = o.mSy;
        mTy = o.mTy;
    }

    public void recycle() {
        if (mRecycled) {
            throw new RuntimeException(this + " recycled twice!");
        }
        mRecycled = true;
        synchronized (sPoolLock) {
            if (sPoolSize < MAX_POOL) {
                sPoolSize++;
                mNext = sPool;
                sPool = this;
            }
        }
    }

    /**
     * A new event with only the pointers in {@code idBits}; the action becomes DOWN, UP or
     * MOVE as seen by those pointers (AOSP {@code MotionEvent.split}).
     */
    final MotionEvent split(int idBits) {
        MotionEvent ev = obtain();
        final int oldPointerCount = mPointerCount;
        final int oldAction = mAction;
        final int oldActionMasked = oldAction & ACTION_MASK;
        final int oldActionPointerIndex = (oldAction & ACTION_POINTER_INDEX_MASK)
                >> ACTION_POINTER_INDEX_SHIFT;
        int newActionPointerIndex = -1;
        int newPointerCount = 0;
        int[] map = new int[oldPointerCount];
        for (int i = 0; i < oldPointerCount; i++) {
            if (((1 << mPointerIds[i]) & idBits) != 0) {
                if (i == oldActionPointerIndex) {
                    newActionPointerIndex = newPointerCount;
                }
                map[newPointerCount++] = i;
            }
        }
        if (newPointerCount == 0) {
            ev.recycle();
            throw new IllegalArgumentException("idBits did not match any ids in the event");
        }
        final int newAction;
        if (oldActionMasked == ACTION_POINTER_DOWN || oldActionMasked == ACTION_POINTER_UP) {
            if (newActionPointerIndex < 0) {
                newAction = ACTION_MOVE; // The action pointer is not in this split.
            } else if (newPointerCount == 1) {
                newAction = oldActionMasked == ACTION_POINTER_DOWN
                        ? ACTION_DOWN
                        : (getFlags() & FLAG_CANCELED) == 0 ? ACTION_UP : ACTION_CANCEL;
            } else {
                newAction = oldActionMasked
                        | (newActionPointerIndex << ACTION_POINTER_INDEX_SHIFT);
            }
        } else {
            newAction = oldAction;
        }
        ev.initialize(mDeviceId, mSource, mDisplayId, newAction, mFlags, mEdgeFlags, mMetaState,
                mButtonState, mXPrecision, mYPrecision, mDownTimeNanos, 0);
        ev.mClassification = mClassification;
        ev.mActionButton = mActionButton;
        ev.copyTransform(this);
        ev.ensureCapacity(newPointerCount, mSampleCount);
        ev.mPointerCount = newPointerCount;
        ev.mSampleCount = mSampleCount;
        System.arraycopy(mSampleTimesNanos, 0, ev.mSampleTimesNanos, 0, mSampleCount);
        for (int n = 0; n < newPointerCount; n++) {
            final int i = map[n];
            ev.mPointerIds[n] = mPointerIds[i];
            ev.mToolTypes[n] = mToolTypes[i];
            for (int s = 0; s < mSampleCount; s++) {
                System.arraycopy(mAxes, (s * oldPointerCount + i) * NUM_AXES, ev.mAxes,
                        (s * newPointerCount + n) * NUM_AXES, NUM_AXES);
            }
        }
        return ev;
    }

    /** Bits of all pointer ids in this event (AOSP {@code getPointerIdBits}). */
    final int getPointerIdBits() {
        int idBits = 0;
        for (int i = 0; i < mPointerCount; i++) {
            idBits |= 1 << mPointerIds[i];
        }
        return idBits;
    }

    // ---- Transform (AOSP libs/input/Input.cpp calculateTransformedAxisValue) ----

    /** Joystick, touchpad and relative-mouse axes are never transformed. */
    private boolean disregardsTransform() {
        return isFromSource(InputDevice.SOURCE_CLASS_JOYSTICK)
                || isFromSource(InputDevice.SOURCE_CLASS_POSITION)
                || isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE);
    }

    /** Only pointer events are in display space; others get the transform without offset. */
    private boolean appliesOffset() {
        return isFromSource(InputDevice.SOURCE_CLASS_POINTER);
    }

    private boolean isLinearIdentity() {
        return mSx == 1 && mSy == 1 && mKx == 0 && mKy == 0;
    }

    private void checkPointer(int pointerIndex) {
        if (pointerIndex < 0 || pointerIndex >= mPointerCount) {
            throw new IllegalArgumentException("pointerIndex out of range");
        }
    }

    private int historicalBase(int pointerIndex, int pos) {
        checkPointer(pointerIndex);
        if (pos < 0 || pos >= mSampleCount - 1) {
            throw new IllegalArgumentException("historyPos out of range");
        }
        return (pos * mPointerCount + pointerIndex) * NUM_AXES;
    }

    private int currentBase(int pointerIndex) {
        checkPointer(pointerIndex);
        return ((mSampleCount - 1) * mPointerCount + pointerIndex) * NUM_AXES;
    }

    /** The reported value of {@code axis} for the stored pointer sample at {@code base}. */
    private float transformed(int base, int axis) {
        if (axis < 0 || axis >= NUM_AXES) {
            return 0;
        }
        final float v = mAxes[base + axis];
        if (disregardsTransform()) {
            return v;
        }
        switch (axis) {
            case AXIS_X:
            case AXIS_Y: {
                final float x = mAxes[base + AXIS_X];
                final float y = mAxes[base + AXIS_Y];
                final boolean offset = appliesOffset();
                return axis == AXIS_X
                        ? mSx * x + mKx * y + (offset ? mTx : 0)
                        : mKy * x + mSy * y + (offset ? mTy : 0);
            }
            case AXIS_RELATIVE_X:
            case AXIS_RELATIVE_Y: {
                final float x = mAxes[base + AXIS_RELATIVE_X];
                final float y = mAxes[base + AXIS_RELATIVE_Y];
                return axis == AXIS_RELATIVE_X ? mSx * x + mKx * y : mKy * x + mSy * y;
            }
            case AXIS_ORIENTATION:
                return isLinearIdentity() ? v : transformAngle(v);
            default:
                return v;
        }
    }

    /**
     * AOSP {@code transformAngle} for a directional orientation: the clockwise angle from
     * vertical of the transformed unit vector.
     */
    private float transformAngle(float angle) {
        final float x = (float) Math.sin(angle);
        final float y = (float) -Math.cos(angle);
        final float tx = mSx * x + mKx * y;
        final float ty = mKy * x + mSy * y;
        return (float) Math.atan2(tx, -ty);
    }

    private void transformedCoords(int base, PointerCoords out) {
        out.readFrom(mAxes, base);
        if (disregardsTransform()) {
            return;
        }
        out.x = transformed(base, AXIS_X);
        out.y = transformed(base, AXIS_Y);
        out.orientation = transformed(base, AXIS_ORIENTATION);
        if (out.getAxisValue(AXIS_RELATIVE_X) != 0 || out.getAxisValue(AXIS_RELATIVE_Y) != 0) {
            out.setAxisValue(AXIS_RELATIVE_X, transformed(base, AXIS_RELATIVE_X));
            out.setAxisValue(AXIS_RELATIVE_Y, transformed(base, AXIS_RELATIVE_Y));
        }
    }

    /**
     * Stores reported coordinates at {@code base} by undoing the transform, so a batch added
     * through {@link #addBatch} reads back as given.
     */
    private void storeUntransformed(int base) {
        if (disregardsTransform()) {
            return;
        }
        final float det = mSx * mSy - mKx * mKy;
        if (det == 0) {
            return;
        }
        final boolean offset = appliesOffset();
        final float x = mAxes[base + AXIS_X] - (offset ? mTx : 0);
        final float y = mAxes[base + AXIS_Y] - (offset ? mTy : 0);
        if (isLinearIdentity()) {
            mAxes[base + AXIS_X] = x;
            mAxes[base + AXIS_Y] = y;
            return;
        }
        mAxes[base + AXIS_X] = (mSy * x - mKx * y) / det;
        mAxes[base + AXIS_Y] = (mSx * y - mKy * x) / det;
    }

    public void transform(android.graphics.Matrix matrix) {
        if (matrix == null) {
            throw new IllegalArgumentException("matrix must not be null");
        }
        float[] m = new float[9];
        matrix.getValues(m);
        // New transform = matrix * current (the matrix applies after what is already there).
        final float sx = m[0] * mSx + m[1] * mKy;
        final float kx = m[0] * mKx + m[1] * mSy;
        final float tx = m[0] * mTx + m[1] * mTy + m[2];
        final float ky = m[3] * mSx + m[4] * mKy;
        final float sy = m[3] * mKx + m[4] * mSy;
        final float ty = m[3] * mTx + m[4] * mTy + m[5];
        mSx = sx;
        mKx = kx;
        mTx = tx;
        mKy = ky;
        mSy = sy;
        mTy = ty;
    }

    public static String actionToString(int action) {
        switch (action) {
            case ACTION_DOWN: return "ACTION_DOWN";
            case ACTION_UP: return "ACTION_UP";
            case ACTION_CANCEL: return "ACTION_CANCEL";
            case ACTION_OUTSIDE: return "ACTION_OUTSIDE";
            case ACTION_MOVE: return "ACTION_MOVE";
            case ACTION_HOVER_MOVE: return "ACTION_HOVER_MOVE";
            case ACTION_SCROLL: return "ACTION_SCROLL";
            case ACTION_HOVER_ENTER: return "ACTION_HOVER_ENTER";
            case ACTION_HOVER_EXIT: return "ACTION_HOVER_EXIT";
            case ACTION_BUTTON_PRESS: return "ACTION_BUTTON_PRESS";
            case ACTION_BUTTON_RELEASE: return "ACTION_BUTTON_RELEASE";
        }
        int index = (action & ACTION_POINTER_INDEX_MASK) >> ACTION_POINTER_INDEX_SHIFT;
        switch (action & ACTION_MASK) {
            case ACTION_POINTER_DOWN: return "ACTION_POINTER_DOWN(" + index + ")";
            case ACTION_POINTER_UP: return "ACTION_POINTER_UP(" + index + ")";
            default: return Integer.toString(action);
        }
    }

    /** Native axis labels (AOSP InputEventLabels), indexed by axis; null where none. */
    private static final String[] AXIS_LABELS = {
        "X", "Y", "PRESSURE", "SIZE", "TOUCH_MAJOR", "TOUCH_MINOR", "TOOL_MAJOR", "TOOL_MINOR",
        "ORIENTATION", "VSCROLL", "HSCROLL", "Z", "RX", "RY", "RZ", "HAT_X", "HAT_Y",
        "LTRIGGER", "RTRIGGER", "THROTTLE", "RUDDER", "WHEEL", "GAS", "BRAKE", "DISTANCE",
        "TILT", "SCROLL", "RELATIVE_X", "RELATIVE_Y", null, null, null,
        "GENERIC_1", "GENERIC_2", "GENERIC_3", "GENERIC_4", "GENERIC_5", "GENERIC_6",
        "GENERIC_7", "GENERIC_8", "GENERIC_9", "GENERIC_10", "GENERIC_11", "GENERIC_12",
        "GENERIC_13", "GENERIC_14", "GENERIC_15", "GENERIC_16", "GESTURE_X_OFFSET",
        "GESTURE_Y_OFFSET", "GESTURE_SCROLL_X_DISTANCE", "GESTURE_SCROLL_Y_DISTANCE",
        "GESTURE_PINCH_SCALE_FACTOR", "GESTURE_SWIPE_FINGER_COUNT",
    };
    private static final String LABEL_PREFIX = "AXIS_";

    public static String axisToString(int axis) {
        String label = axis >= 0 && axis < AXIS_LABELS.length ? AXIS_LABELS[axis] : null;
        return label != null ? LABEL_PREFIX + label : Integer.toString(axis);
    }

    public static int axisFromString(String symbolicName) {
        if (symbolicName.startsWith(LABEL_PREFIX)) {
            String label = symbolicName.substring(LABEL_PREFIX.length());
            for (int axis = 0; axis < AXIS_LABELS.length; axis++) {
                if (label.equals(AXIS_LABELS[axis])) {
                    return axis;
                }
            }
            symbolicName = label;
        }
        try {
            return Integer.parseInt(symbolicName, 10);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /** Appends a sample; its coordinates are in the event's current (transformed) space. */
    public void addBatch(long eventTime, float x, float y, float pressure, float size, int metaState) {
        final int base = appendSample(eventTime);
        mAxes[base + AXIS_X] = x;
        mAxes[base + AXIS_Y] = y;
        mAxes[base + AXIS_PRESSURE] = pressure;
        mAxes[base + AXIS_SIZE] = size;
        storeUntransformed(base);
        mMetaState |= metaState;
    }

    public void addBatch(long eventTime, android.view.MotionEvent.PointerCoords[] pointerCoords, int metaState) {
        final int first = appendSample(eventTime);
        for (int i = 0; i < mPointerCount; i++) {
            final int base = first + i * NUM_AXES;
            pointerCoords[i].writeTo(mAxes, base);
            storeUntransformed(base);
        }
        mMetaState |= metaState;
    }

    /** Grows the sample arrays by one zeroed sample; returns its pointer 0 base. */
    private int appendSample(long eventTime) {
        final int stride = mPointerCount * NUM_AXES;
        final int needed = (mSampleCount + 1) * stride;
        if (mAxes.length < needed) {
            mAxes = java.util.Arrays.copyOf(mAxes, Math.max(needed, mAxes.length * 2));
        }
        if (mSampleTimesNanos.length <= mSampleCount) {
            mSampleTimesNanos = java.util.Arrays.copyOf(mSampleTimesNanos, mSampleCount * 2);
        }
        final int base = mSampleCount * stride;
        java.util.Arrays.fill(mAxes, base, base + stride, 0f);
        mSampleTimesNanos[mSampleCount++] = eventTime * 1_000_000L;
        return base;
    }

    public int findPointerIndex(int pointerId) {
        for (int i = 0; i < mPointerCount; i++) {
            if (mPointerIds[i] == pointerId) {
                return i;
            }
        }
        return -1;
    }

    public int getAction() {
        return mAction;
    }

    /** AOSP's hidden {@code FLAG_HOVER_EXIT_PENDING}: a hover exit follows this move. */
    private static final int FLAG_HOVER_EXIT_PENDING = 0x4;

    boolean isHoverExitPending() {
        return (mFlags & FLAG_HOVER_EXIT_PENDING) != 0;
    }

    void setHoverExitPending(boolean hoverExitPending) {
        mFlags = hoverExitPending ? mFlags | FLAG_HOVER_EXIT_PENDING
                : mFlags & ~FLAG_HOVER_EXIT_PENDING;
    }

    public int getActionButton() {
        return mActionButton;
    }

    public int getActionIndex() {
        return (mAction & ACTION_POINTER_INDEX_MASK) >> ACTION_POINTER_INDEX_SHIFT;
    }

    public int getActionMasked() {
        return mAction & ACTION_MASK;
    }

    public float getAxisValue(int axis) {
        return transformed(currentBase(0), axis);
    }

    public float getAxisValue(int axis, int pointerIndex) {
        return transformed(currentBase(pointerIndex), axis);
    }

    public int getButtonState() {
        return mButtonState;
    }

    public int getClassification() {
        return mClassification;
    }

    public int getDeviceId() {
        return mDeviceId;
    }

    public long getDownTime() {
        return mDownTimeNanos / 1_000_000L;
    }

    public int getEdgeFlags() {
        return mEdgeFlags;
    }

    public long getEventTime() {
        return getEventTimeNanos() / 1_000_000L;
    }

    public long getEventTimeNanos() {
        return mSampleTimesNanos[mSampleCount - 1];
    }

    public int getFlags() {
        return mFlags;
    }

    public int getHistorySize() {
        return mSampleCount - 1;
    }

    public long getHistoricalEventTime(int pos) {
        return getHistoricalEventTimeNanos(pos) / 1_000_000L;
    }

    public long getHistoricalEventTimeNanos(int pos) {
        if (pos < 0 || pos >= mSampleCount - 1) {
            throw new IllegalArgumentException("historyPos out of range");
        }
        return mSampleTimesNanos[pos];
    }

    public float getHistoricalAxisValue(int axis, int pos) {
        return transformed(historicalBase(0, pos), axis);
    }

    public float getHistoricalAxisValue(int axis, int pointerIndex, int pos) {
        return transformed(historicalBase(pointerIndex, pos), axis);
    }

    public void getHistoricalPointerCoords(int pointerIndex, int pos, android.view.MotionEvent.PointerCoords outPointerCoords) {
        transformedCoords(historicalBase(pointerIndex, pos), outPointerCoords);
    }

    public float getHistoricalX(int pos) {
        return getHistoricalAxisValue(AXIS_X, 0, pos);
    }

    public float getHistoricalX(int pointerIndex, int pos) {
        return getHistoricalAxisValue(AXIS_X, pointerIndex, pos);
    }

    public float getHistoricalY(int pos) {
        return getHistoricalAxisValue(AXIS_Y, 0, pos);
    }

    public float getHistoricalY(int pointerIndex, int pos) {
        return getHistoricalAxisValue(AXIS_Y, pointerIndex, pos);
    }

    public float getHistoricalPressure(int pos) {
        return getHistoricalAxisValue(AXIS_PRESSURE, 0, pos);
    }

    public float getHistoricalPressure(int pointerIndex, int pos) {
        return getHistoricalAxisValue(AXIS_PRESSURE, pointerIndex, pos);
    }

    public float getHistoricalSize(int pos) {
        return getHistoricalAxisValue(AXIS_SIZE, 0, pos);
    }

    public float getHistoricalSize(int pointerIndex, int pos) {
        return getHistoricalAxisValue(AXIS_SIZE, pointerIndex, pos);
    }

    public float getHistoricalTouchMajor(int pos) {
        return getHistoricalAxisValue(AXIS_TOUCH_MAJOR, 0, pos);
    }

    public float getHistoricalTouchMajor(int pointerIndex, int pos) {
        return getHistoricalAxisValue(AXIS_TOUCH_MAJOR, pointerIndex, pos);
    }

    public float getHistoricalTouchMinor(int pos) {
        return getHistoricalAxisValue(AXIS_TOUCH_MINOR, 0, pos);
    }

    public float getHistoricalTouchMinor(int pointerIndex, int pos) {
        return getHistoricalAxisValue(AXIS_TOUCH_MINOR, pointerIndex, pos);
    }

    public float getHistoricalToolMajor(int pos) {
        return getHistoricalAxisValue(AXIS_TOOL_MAJOR, 0, pos);
    }

    public float getHistoricalToolMajor(int pointerIndex, int pos) {
        return getHistoricalAxisValue(AXIS_TOOL_MAJOR, pointerIndex, pos);
    }

    public float getHistoricalToolMinor(int pos) {
        return getHistoricalAxisValue(AXIS_TOOL_MINOR, 0, pos);
    }

    public float getHistoricalToolMinor(int pointerIndex, int pos) {
        return getHistoricalAxisValue(AXIS_TOOL_MINOR, pointerIndex, pos);
    }

    public float getHistoricalOrientation(int pos) {
        return getHistoricalAxisValue(AXIS_ORIENTATION, 0, pos);
    }

    public float getHistoricalOrientation(int pointerIndex, int pos) {
        return getHistoricalAxisValue(AXIS_ORIENTATION, pointerIndex, pos);
    }

    public int getMetaState() {
        return mMetaState;
    }

    public float getOrientation() {
        return getAxisValue(AXIS_ORIENTATION, 0);
    }

    public float getOrientation(int pointerIndex) {
        return getAxisValue(AXIS_ORIENTATION, pointerIndex);
    }

    public void getPointerCoords(int pointerIndex, android.view.MotionEvent.PointerCoords outPointerCoords) {
        transformedCoords(currentBase(pointerIndex), outPointerCoords);
    }

    public int getPointerCount() {
        return mPointerCount;
    }

    public int getPointerId(int pointerIndex) {
        checkPointer(pointerIndex);
        return mPointerIds[pointerIndex];
    }

    public void getPointerProperties(int pointerIndex, android.view.MotionEvent.PointerProperties outPointerProperties) {
        outPointerProperties.id = getPointerId(pointerIndex);
        outPointerProperties.toolType = mToolTypes[pointerIndex];
    }

    public float getPressure() {
        return getAxisValue(AXIS_PRESSURE, 0);
    }

    public float getPressure(int pointerIndex) {
        return getAxisValue(AXIS_PRESSURE, pointerIndex);
    }

    public float getRawX() {
        return getRawX(0);
    }

    public float getRawX(int pointerIndex) {
        return mAxes[currentBase(pointerIndex) + AXIS_X];
    }

    public float getRawY() {
        return getRawY(0);
    }

    public float getRawY(int pointerIndex) {
        return mAxes[currentBase(pointerIndex) + AXIS_Y];
    }

    public float getSize() {
        return getAxisValue(AXIS_SIZE, 0);
    }

    public float getSize(int pointerIndex) {
        return getAxisValue(AXIS_SIZE, pointerIndex);
    }

    public int getSource() {
        return mSource;
    }

    public float getToolMajor() {
        return getAxisValue(AXIS_TOOL_MAJOR, 0);
    }

    public float getToolMajor(int pointerIndex) {
        return getAxisValue(AXIS_TOOL_MAJOR, pointerIndex);
    }

    public float getToolMinor() {
        return getAxisValue(AXIS_TOOL_MINOR, 0);
    }

    public float getToolMinor(int pointerIndex) {
        return getAxisValue(AXIS_TOOL_MINOR, pointerIndex);
    }

    public int getToolType(int pointerIndex) {
        checkPointer(pointerIndex);
        return mToolTypes[pointerIndex];
    }

    public float getTouchMajor() {
        return getAxisValue(AXIS_TOUCH_MAJOR, 0);
    }

    public float getTouchMajor(int pointerIndex) {
        return getAxisValue(AXIS_TOUCH_MAJOR, pointerIndex);
    }

    public float getTouchMinor() {
        return getAxisValue(AXIS_TOUCH_MINOR, 0);
    }

    public float getTouchMinor(int pointerIndex) {
        return getAxisValue(AXIS_TOUCH_MINOR, pointerIndex);
    }

    public float getX() {
        return getAxisValue(AXIS_X, 0);
    }

    public float getX(int pointerIndex) {
        return getAxisValue(AXIS_X, pointerIndex);
    }

    public float getXPrecision() {
        return mXPrecision;
    }

    public float getY() {
        return getAxisValue(AXIS_Y, 0);
    }

    public float getY(int pointerIndex) {
        return getAxisValue(AXIS_Y, pointerIndex);
    }

    public float getYPrecision() {
        return mYPrecision;
    }

    public boolean isButtonPressed(int button) {
        if (button == 0) {
            return false;
        }
        return (getButtonState() & button) == button;
    }

    public void offsetLocation(float deltaX, float deltaY) {
        mTx += deltaX;
        mTy += deltaY;
    }

    public void setAction(int action) {
        mAction = action;
    }

    /** AOSP hidden: the button of an ACTION_BUTTON_PRESS or ACTION_BUTTON_RELEASE. */
    @droiduin.Internal
    public final void setActionButton(int button) {
        mActionButton = button;
    }

    public void setEdgeFlags(int flags) {
        mEdgeFlags = flags;
    }

    public void setLocation(float x, float y) {
        offsetLocation(x - getX(), y - getY());
    }

    public void setSource(int source) {
        mSource = source;
    }

    @Override
    public String toString() {
        StringBuilder msg = new StringBuilder("MotionEvent { action=")
                .append(actionToString(getAction()));
        for (int i = 0; i < mPointerCount; i++) {
            msg.append(", id[").append(i).append("]=").append(mPointerIds[i])
                    .append(", x[").append(i).append("]=").append(getX(i))
                    .append(", y[").append(i).append("]=").append(getY(i));
        }
        return msg.append(", buttonState=").append(mButtonState)
                .append(", metaState=").append(mMetaState)
                .append(", historySize=").append(getHistorySize())
                .append(", eventTime=").append(getEventTime())
                .append(", downTime=").append(getDownTime())
                .append(", source=0x").append(Integer.toHexString(mSource))
                .append(" }").toString();
    }

    // ---- Parcel: AOSP's native MotionEvent::writeToParcel layout ----

    public void writeToParcel(android.os.Parcel out, int flags) {
        out.writeInt(PARCEL_TOKEN_MOTION_EVENT);
        out.writeInt(mPointerCount);
        out.writeInt(mSampleCount);
        out.writeInt(0); // id
        out.writeInt(mDeviceId);
        out.writeInt(mSource);
        out.writeInt(mDisplayId);
        out.writeByteArray(new byte[HMAC_SIZE]);
        out.writeInt(mAction);
        out.writeInt(mActionButton);
        out.writeInt(mFlags);
        out.writeInt(mEdgeFlags);
        out.writeInt(mMetaState);
        out.writeInt(mButtonState);
        out.writeByte((byte) mClassification);
        writeTransform(out, mSx, mKx, mTx, mKy, mSy, mTy);
        out.writeFloat(mXPrecision);
        out.writeFloat(mYPrecision);
        out.writeFloat(Float.NaN); // raw cursor x: AMOTION_EVENT_INVALID_CURSOR_POSITION
        out.writeFloat(Float.NaN); // raw cursor y
        writeTransform(out, 1, 0, 0, 0, 1, 0); // raw transform
        out.writeLong(mDownTimeNanos);
        for (int i = 0; i < mPointerCount; i++) {
            out.writeInt(mPointerIds[i]);
            out.writeInt(mToolTypes[i]);
        }
        for (int s = 0; s < mSampleCount; s++) {
            out.writeLong(mSampleTimesNanos[s]);
            for (int i = 0; i < mPointerCount; i++) {
                final int base = (s * mPointerCount + i) * NUM_AXES;
                long bits = 0;
                for (int a = 0; a < NUM_AXES; a++) {
                    if (mAxes[base + a] != 0) {
                        bits |= 1L << a;
                    }
                }
                out.writeLong(bits);
                for (int a = 0; a < NUM_AXES; a++) {
                    if ((bits & (1L << a)) != 0) {
                        out.writeFloat(mAxes[base + a]);
                    }
                }
                out.writeBoolean(false); // isResampled
            }
        }
    }

    /** ui::Transform order: dsdx, dtdx, tx, dtdy, dsdy, ty. */
    private static void writeTransform(android.os.Parcel out, float sx, float kx, float tx,
            float ky, float sy, float ty) {
        out.writeFloat(sx);
        out.writeFloat(ky);
        out.writeFloat(tx);
        out.writeFloat(sy);
        out.writeFloat(kx);
        out.writeFloat(ty);
    }

    /** Reads what {@link #writeToParcel} wrote after the token. */
    static MotionEvent createFromParcelBody(android.os.Parcel in) {
        final int pointerCount = in.readInt();
        final int sampleCount = in.readInt();
        if (pointerCount <= 0 || pointerCount > MAX_POINTERS || sampleCount <= 0
                || sampleCount > MAX_SAMPLES) {
            throw new RuntimeException("Bad MotionEvent parcel");
        }
        MotionEvent ev = obtain();
        in.readInt(); // id
        final int deviceId = in.readInt();
        final int source = in.readInt();
        final int displayId = in.readInt();
        in.createByteArray(); // HMAC
        final int action = in.readInt();
        final int actionButton = in.readInt();
        final int flags = in.readInt();
        final int edgeFlags = in.readInt();
        final int metaState = in.readInt();
        final int buttonState = in.readInt();
        final int classification = in.readByte();
        final float sx = in.readFloat();
        final float ky = in.readFloat();
        final float tx = in.readFloat();
        final float sy = in.readFloat();
        final float kx = in.readFloat();
        final float ty = in.readFloat();
        final float xPrecision = in.readFloat();
        final float yPrecision = in.readFloat();
        in.readFloat(); // raw cursor x
        in.readFloat(); // raw cursor y
        for (int i = 0; i < 6; i++) {
            in.readFloat(); // raw transform: raw coordinates are stored ones here
        }
        final long downTimeNanos = in.readLong();
        ev.initialize(deviceId, source, displayId, action, flags, edgeFlags, metaState,
                buttonState, xPrecision, yPrecision, downTimeNanos, 0);
        ev.mActionButton = actionButton;
        ev.mClassification = classification;
        ev.mSx = sx;
        ev.mKx = kx;
        ev.mTx = tx;
        ev.mKy = ky;
        ev.mSy = sy;
        ev.mTy = ty;
        ev.ensureCapacity(pointerCount, sampleCount);
        ev.mPointerCount = pointerCount;
        ev.mSampleCount = sampleCount;
        for (int i = 0; i < pointerCount; i++) {
            ev.mPointerIds[i] = in.readInt();
            ev.mToolTypes[i] = in.readInt();
        }
        java.util.Arrays.fill(ev.mAxes, 0, sampleCount * pointerCount * NUM_AXES, 0f);
        for (int s = 0; s < sampleCount; s++) {
            ev.mSampleTimesNanos[s] = in.readLong();
            for (int i = 0; i < pointerCount; i++) {
                final int base = (s * pointerCount + i) * NUM_AXES;
                final long bits = in.readLong();
                for (int a = 0; a < NUM_AXES; a++) {
                    if ((bits & (1L << a)) != 0) {
                        ev.mAxes[base + a] = in.readFloat();
                    }
                }
                in.readBoolean(); // isResampled
            }
        }
        return ev;
    }

    public static final class PointerCoords {
        public float orientation;
        public float pressure;
        public float size;
        public float toolMajor;
        public float toolMinor;
        public float touchMajor;
        public float touchMinor;
        public float x;
        public float y;
        /** Axes past {@code AXIS_ORIENTATION}, allocated on first use. */
        private float[] mExtra;

        public PointerCoords() {
        }

        public PointerCoords(android.view.MotionEvent.PointerCoords other) {
            copyFrom(other);
        }

        public void clear() {
            orientation = pressure = size = toolMajor = toolMinor = touchMajor = touchMinor = 0;
            x = y = 0;
            if (mExtra != null) {
                java.util.Arrays.fill(mExtra, 0f);
            }
        }

        public void copyFrom(android.view.MotionEvent.PointerCoords other) {
            orientation = other.orientation;
            pressure = other.pressure;
            size = other.size;
            toolMajor = other.toolMajor;
            toolMinor = other.toolMinor;
            touchMajor = other.touchMajor;
            touchMinor = other.touchMinor;
            x = other.x;
            y = other.y;
            mExtra = other.mExtra == null ? null : other.mExtra.clone();
        }

        public float getAxisValue(int axis) {
            switch (axis) {
                case AXIS_X: return x;
                case AXIS_Y: return y;
                case AXIS_PRESSURE: return pressure;
                case AXIS_SIZE: return size;
                case AXIS_TOUCH_MAJOR: return touchMajor;
                case AXIS_TOUCH_MINOR: return touchMinor;
                case AXIS_TOOL_MAJOR: return toolMajor;
                case AXIS_TOOL_MINOR: return toolMinor;
                case AXIS_ORIENTATION: return orientation;
                default:
                    if (axis < 0 || axis >= NUM_AXES) {
                        throw new IllegalArgumentException("Axis out of range.");
                    }
                    return mExtra == null ? 0 : mExtra[axis - AXIS_ORIENTATION - 1];
            }
        }

        public boolean isResampled() {
            return false;
        }

        public void setAxisValue(int axis, float value) {
            switch (axis) {
                case AXIS_X: x = value; break;
                case AXIS_Y: y = value; break;
                case AXIS_PRESSURE: pressure = value; break;
                case AXIS_SIZE: size = value; break;
                case AXIS_TOUCH_MAJOR: touchMajor = value; break;
                case AXIS_TOUCH_MINOR: touchMinor = value; break;
                case AXIS_TOOL_MAJOR: toolMajor = value; break;
                case AXIS_TOOL_MINOR: toolMinor = value; break;
                case AXIS_ORIENTATION: orientation = value; break;
                default:
                    if (axis < 0 || axis >= NUM_AXES) {
                        throw new IllegalArgumentException("Axis out of range.");
                    }
                    if (mExtra == null) {
                        mExtra = new float[NUM_AXES - AXIS_ORIENTATION - 1];
                    }
                    mExtra[axis - AXIS_ORIENTATION - 1] = value;
            }
        }

        void writeTo(float[] axes, int offset) {
            axes[offset + AXIS_X] = x;
            axes[offset + AXIS_Y] = y;
            axes[offset + AXIS_PRESSURE] = pressure;
            axes[offset + AXIS_SIZE] = size;
            axes[offset + AXIS_TOUCH_MAJOR] = touchMajor;
            axes[offset + AXIS_TOUCH_MINOR] = touchMinor;
            axes[offset + AXIS_TOOL_MAJOR] = toolMajor;
            axes[offset + AXIS_TOOL_MINOR] = toolMinor;
            axes[offset + AXIS_ORIENTATION] = orientation;
            if (mExtra != null) {
                System.arraycopy(mExtra, 0, axes, offset + AXIS_ORIENTATION + 1, mExtra.length);
            } else {
                java.util.Arrays.fill(axes, offset + AXIS_ORIENTATION + 1, offset + NUM_AXES, 0f);
            }
        }

        void readFrom(float[] axes, int offset) {
            x = axes[offset + AXIS_X];
            y = axes[offset + AXIS_Y];
            pressure = axes[offset + AXIS_PRESSURE];
            size = axes[offset + AXIS_SIZE];
            touchMajor = axes[offset + AXIS_TOUCH_MAJOR];
            touchMinor = axes[offset + AXIS_TOUCH_MINOR];
            toolMajor = axes[offset + AXIS_TOOL_MAJOR];
            toolMinor = axes[offset + AXIS_TOOL_MINOR];
            orientation = axes[offset + AXIS_ORIENTATION];
            for (int a = AXIS_ORIENTATION + 1; a < NUM_AXES; a++) {
                if (axes[offset + a] != 0 || mExtra != null) {
                    setAxisValue(a, axes[offset + a]);
                }
            }
        }
    }

    public static final class PointerProperties {
        public int id;
        public int toolType;

        public PointerProperties() {
            clear();
        }

        public PointerProperties(android.view.MotionEvent.PointerProperties other) {
            copyFrom(other);
        }

        public void clear() {
            id = INVALID_POINTER_ID;
            toolType = TOOL_TYPE_UNKNOWN;
        }

        public void copyFrom(android.view.MotionEvent.PointerProperties other) {
            id = other.id;
            toolType = other.toolType;
        }
    }
}
