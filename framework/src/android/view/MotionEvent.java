package android.view;

/**
 * A movement event (touch, mouse, stylus). Pure Java: Android backs this class with a native
 * {@code MotionEvent}; here the pointer data lives in arrays of this object. Coordinates are
 * stored in window space; {@link #getX} adds the offset that {@link #offsetLocation}
 * accumulates as the event travels down the view tree, and {@link #getRawX} omits it.
 * Instances are pooled ({@link #obtain} / {@link #recycle}).
 *
 * <p>Batching keeps no history: {@link #addBatch} replaces the current sample, so
 * {@link #getHistorySize} is always 0. Matrix transforms are not implemented.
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
    public static final android.os.Parcelable.Creator<android.view.MotionEvent> CREATOR = null;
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
    /** Axes stored per pointer: {@code AXIS_X} (0) through {@code AXIS_GENERIC_16} (47). */
    private static final int NUM_AXES = 48;
    private static final int MAX_POOL = 10;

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
    private float mXOffset;
    private float mYOffset;
    private float mXPrecision;
    private float mYPrecision;
    private long mDownTimeNanos;
    private long mEventTimeNanos;
    private int mPointerCount;
    private int[] mPointerIds = new int[2];
    private int[] mToolTypes = new int[2];
    /** {@code NUM_AXES} values per pointer, x and y in window coordinates. */
    private float[] mAxes = new float[2 * NUM_AXES];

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

    private void ensurePointers(int count) {
        if (mPointerIds.length < count) {
            mPointerIds = new int[count];
            mToolTypes = new int[count];
            mAxes = new float[count * NUM_AXES];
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
        mXOffset = 0;
        mYOffset = 0;
        mXPrecision = xPrecision;
        mYPrecision = yPrecision;
        mDownTimeNanos = downTimeNanos;
        mEventTimeNanos = eventTimeNanos;
    }

    private void setPointers(int pointerCount, int[] ids, int[] toolTypes,
            android.view.MotionEvent.PointerCoords[] coords) {
        if (pointerCount < 1) {
            throw new IllegalArgumentException("pointerCount must be at least 1");
        }
        ensurePointers(pointerCount);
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

    public static android.view.MotionEvent obtain(long downTime, long eventTime, int action, float x, float y, float pressure, float size, int metaState, float xPrecision, float yPrecision, int deviceId, int edgeFlags) {
        MotionEvent ev = obtain();
        ev.initialize(deviceId, InputDevice.SOURCE_UNKNOWN, 0, action, 0, edgeFlags, metaState,
                0, xPrecision, yPrecision, downTime * 1_000_000L, eventTime * 1_000_000L);
        ev.ensurePointers(1);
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

    public static android.view.MotionEvent obtain(long downTime, long eventTime, int action, float x, float y, int metaState) {
        return obtain(downTime, eventTime, action, x, y, 1.0f, 1.0f, metaState, 1.0f, 1.0f, 0, 0);
    }

    public static android.view.MotionEvent obtain(android.view.MotionEvent other) {
        if (other == null) {
            throw new IllegalArgumentException("other motion event must not be null");
        }
        MotionEvent ev = obtain();
        ev.copyFrom(other);
        return ev;
    }

    public static android.view.MotionEvent obtainNoHistory(android.view.MotionEvent other) {
        return obtain(other); // No event keeps history.
    }

    private void copyFrom(MotionEvent o) {
        initialize(o.mDeviceId, o.mSource, o.mDisplayId, o.mAction, o.mFlags, o.mEdgeFlags,
                o.mMetaState, o.mButtonState, o.mXPrecision, o.mYPrecision, o.mDownTimeNanos,
                o.mEventTimeNanos);
        mActionButton = o.mActionButton;
        mClassification = o.mClassification;
        mXOffset = o.mXOffset;
        mYOffset = o.mYOffset;
        ensurePointers(o.mPointerCount);
        mPointerCount = o.mPointerCount;
        System.arraycopy(o.mPointerIds, 0, mPointerIds, 0, mPointerCount);
        System.arraycopy(o.mToolTypes, 0, mToolTypes, 0, mPointerCount);
        System.arraycopy(o.mAxes, 0, mAxes, 0, mPointerCount * NUM_AXES);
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
        ev.ensurePointers(oldPointerCount);
        final int oldAction = mAction;
        final int oldActionMasked = oldAction & ACTION_MASK;
        final int oldActionPointerIndex = (oldAction & ACTION_POINTER_INDEX_MASK)
                >> ACTION_POINTER_INDEX_SHIFT;
        int newActionPointerIndex = -1;
        int newPointerCount = 0;
        for (int i = 0; i < oldPointerCount; i++) {
            final int id = mPointerIds[i];
            final int idBit = 1 << id;
            if ((idBit & idBits) != 0) {
                if (i == oldActionPointerIndex) {
                    newActionPointerIndex = newPointerCount;
                }
                ev.mPointerIds[newPointerCount] = id;
                ev.mToolTypes[newPointerCount] = mToolTypes[i];
                System.arraycopy(mAxes, i * NUM_AXES, ev.mAxes, newPointerCount * NUM_AXES,
                        NUM_AXES);
                newPointerCount++;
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
                mButtonState, mXPrecision, mYPrecision, mDownTimeNanos, mEventTimeNanos);
        ev.mClassification = mClassification;
        ev.mActionButton = mActionButton;
        ev.mXOffset = mXOffset;
        ev.mYOffset = mYOffset;
        ev.mPointerCount = newPointerCount;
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

    private float axis(int pointerIndex, int axis) {
        if (pointerIndex < 0 || pointerIndex >= mPointerCount) {
            throw new IllegalArgumentException("pointerIndex out of range");
        }
        if (axis < 0 || axis >= NUM_AXES) {
            return 0;
        }
        float v = mAxes[pointerIndex * NUM_AXES + axis];
        if (axis == AXIS_X) {
            v += mXOffset;
        } else if (axis == AXIS_Y) {
            v += mYOffset;
        }
        return v;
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

    public void addBatch(long eventTime, float x, float y, float pressure, float size, int metaState) {
        mEventTimeNanos = eventTime * 1_000_000L;
        mAxes[AXIS_X] = x - mXOffset;
        mAxes[AXIS_Y] = y - mYOffset;
        mAxes[AXIS_PRESSURE] = pressure;
        mAxes[AXIS_SIZE] = size;
        mMetaState |= metaState;
    }

    public void addBatch(long eventTime, android.view.MotionEvent.PointerCoords[] pointerCoords, int metaState) {
        mEventTimeNanos = eventTime * 1_000_000L;
        for (int i = 0; i < mPointerCount; i++) {
            pointerCoords[i].writeTo(mAxes, i * NUM_AXES);
            mAxes[i * NUM_AXES + AXIS_X] -= mXOffset;
            mAxes[i * NUM_AXES + AXIS_Y] -= mYOffset;
        }
        mMetaState |= metaState;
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
        return axis(0, axis);
    }

    public float getAxisValue(int axis, int pointerIndex) {
        return axis(pointerIndex, axis);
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
        return mEventTimeNanos / 1_000_000L;
    }

    public long getEventTimeNanos() {
        return mEventTimeNanos;
    }

    public int getFlags() {
        return mFlags;
    }

    public int getHistorySize() {
        return 0;
    }

    public int getMetaState() {
        return mMetaState;
    }

    public float getOrientation() {
        return axis(0, AXIS_ORIENTATION);
    }

    public float getOrientation(int pointerIndex) {
        return axis(pointerIndex, AXIS_ORIENTATION);
    }

    public void getPointerCoords(int pointerIndex, android.view.MotionEvent.PointerCoords outPointerCoords) {
        if (pointerIndex < 0 || pointerIndex >= mPointerCount) {
            throw new IllegalArgumentException("pointerIndex out of range");
        }
        outPointerCoords.readFrom(mAxes, pointerIndex * NUM_AXES);
        outPointerCoords.x += mXOffset;
        outPointerCoords.y += mYOffset;
    }

    public int getPointerCount() {
        return mPointerCount;
    }

    public int getPointerId(int pointerIndex) {
        if (pointerIndex < 0 || pointerIndex >= mPointerCount) {
            throw new IllegalArgumentException("pointerIndex out of range");
        }
        return mPointerIds[pointerIndex];
    }

    public void getPointerProperties(int pointerIndex, android.view.MotionEvent.PointerProperties outPointerProperties) {
        outPointerProperties.id = getPointerId(pointerIndex);
        outPointerProperties.toolType = mToolTypes[pointerIndex];
    }

    public float getPressure() {
        return axis(0, AXIS_PRESSURE);
    }

    public float getPressure(int pointerIndex) {
        return axis(pointerIndex, AXIS_PRESSURE);
    }

    public float getRawX() {
        return getRawX(0);
    }

    public float getRawX(int pointerIndex) {
        return axis(pointerIndex, AXIS_X) - mXOffset;
    }

    public float getRawY() {
        return getRawY(0);
    }

    public float getRawY(int pointerIndex) {
        return axis(pointerIndex, AXIS_Y) - mYOffset;
    }

    public float getSize() {
        return axis(0, AXIS_SIZE);
    }

    public float getSize(int pointerIndex) {
        return axis(pointerIndex, AXIS_SIZE);
    }

    public int getSource() {
        return mSource;
    }

    public float getToolMajor() {
        return axis(0, AXIS_TOOL_MAJOR);
    }

    public float getToolMajor(int pointerIndex) {
        return axis(pointerIndex, AXIS_TOOL_MAJOR);
    }

    public float getToolMinor() {
        return axis(0, AXIS_TOOL_MINOR);
    }

    public float getToolMinor(int pointerIndex) {
        return axis(pointerIndex, AXIS_TOOL_MINOR);
    }

    public int getToolType(int pointerIndex) {
        if (pointerIndex < 0 || pointerIndex >= mPointerCount) {
            throw new IllegalArgumentException("pointerIndex out of range");
        }
        return mToolTypes[pointerIndex];
    }

    public float getTouchMajor() {
        return axis(0, AXIS_TOUCH_MAJOR);
    }

    public float getTouchMajor(int pointerIndex) {
        return axis(pointerIndex, AXIS_TOUCH_MAJOR);
    }

    public float getTouchMinor() {
        return axis(0, AXIS_TOUCH_MINOR);
    }

    public float getTouchMinor(int pointerIndex) {
        return axis(pointerIndex, AXIS_TOUCH_MINOR);
    }

    public float getX() {
        return axis(0, AXIS_X);
    }

    public float getX(int pointerIndex) {
        return axis(pointerIndex, AXIS_X);
    }

    public float getXPrecision() {
        return mXPrecision;
    }

    public float getY() {
        return axis(0, AXIS_Y);
    }

    public float getY(int pointerIndex) {
        return axis(pointerIndex, AXIS_Y);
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
        mXOffset += deltaX;
        mYOffset += deltaY;
    }

    public void setAction(int action) {
        mAction = action;
    }

    public void setEdgeFlags(int flags) {
        mEdgeFlags = flags;
    }

    public void setLocation(float x, float y) {
        mXOffset += x - getX();
        mYOffset += y - getY();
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
                .append(", eventTime=").append(getEventTime())
                .append(", downTime=").append(getDownTime())
                .append(", source=0x").append(Integer.toHexString(mSource))
                .append(" }").toString();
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
    public static int axisFromString(String p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#axisFromString(java.lang.String)");
    }
    public static String axisToString(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#axisToString(int)");
    }
    public float getHistoricalAxisValue(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalAxisValue(int,int)");
    }
    public float getHistoricalAxisValue(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalAxisValue(int,int,int)");
    }
    public long getHistoricalEventTime(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalEventTime(int)");
    }
    public long getHistoricalEventTimeNanos(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalEventTimeNanos(int)");
    }
    public float getHistoricalOrientation(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalOrientation(int)");
    }
    public float getHistoricalOrientation(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalOrientation(int,int)");
    }
    public void getHistoricalPointerCoords(int p0, int p1, android.view.MotionEvent.PointerCoords p2) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalPointerCoords(int,int,android.view.MotionEvent.PointerCoords)");
    }
    public float getHistoricalPressure(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalPressure(int)");
    }
    public float getHistoricalPressure(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalPressure(int,int)");
    }
    public float getHistoricalSize(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalSize(int)");
    }
    public float getHistoricalSize(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalSize(int,int)");
    }
    public float getHistoricalToolMajor(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalToolMajor(int)");
    }
    public float getHistoricalToolMajor(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalToolMajor(int,int)");
    }
    public float getHistoricalToolMinor(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalToolMinor(int)");
    }
    public float getHistoricalToolMinor(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalToolMinor(int,int)");
    }
    public float getHistoricalTouchMajor(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalTouchMajor(int)");
    }
    public float getHistoricalTouchMajor(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalTouchMajor(int,int)");
    }
    public float getHistoricalTouchMinor(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalTouchMinor(int)");
    }
    public float getHistoricalTouchMinor(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalTouchMinor(int,int)");
    }
    public float getHistoricalX(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalX(int)");
    }
    public float getHistoricalX(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalX(int,int)");
    }
    public float getHistoricalY(int p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalY(int)");
    }
    public float getHistoricalY(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#getHistoricalY(int,int)");
    }
    @Deprecated public static android.view.MotionEvent obtain(long p0, long p1, int p2, int p3, float p4, float p5, float p6, float p7, int p8, float p9, float p10, int p11, int p12) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#obtain(long,long,int,int,float,float,float,float,int,float,float,int,int)");
    }
    public void transform(android.graphics.Matrix p0) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#transform(android.graphics.Matrix)");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.view.MotionEvent#writeToParcel(android.os.Parcel,int)");
    }
}
