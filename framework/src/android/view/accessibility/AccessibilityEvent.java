// State-only accessibility (no accessibility services): accessors from the API stub, field-backed.
package android.view.accessibility;

public final class AccessibilityEvent extends android.view.accessibility.AccessibilityRecord implements android.os.Parcelable {
    public static final int CONTENT_CHANGE_TYPE_CHECKED = 8192;
    public static final int CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION = 4;
    public static final int CONTENT_CHANGE_TYPE_CONTENT_INVALID = 1024;
    public static final int CONTENT_CHANGE_TYPE_DRAG_CANCELLED = 512;
    public static final int CONTENT_CHANGE_TYPE_DRAG_DROPPED = 256;
    public static final int CONTENT_CHANGE_TYPE_DRAG_STARTED = 128;
    public static final int CONTENT_CHANGE_TYPE_ENABLED = 4096;
    public static final int CONTENT_CHANGE_TYPE_ERROR = 2048;
    public static final int CONTENT_CHANGE_TYPE_EXPANDED = 16384;
    public static final int CONTENT_CHANGE_TYPE_PANE_APPEARED = 16;
    public static final int CONTENT_CHANGE_TYPE_PANE_DISAPPEARED = 32;
    public static final int CONTENT_CHANGE_TYPE_PANE_TITLE = 8;
    public static final int CONTENT_CHANGE_TYPE_STATE_DESCRIPTION = 64;
    public static final int CONTENT_CHANGE_TYPE_SUBTREE = 1;
    public static final int CONTENT_CHANGE_TYPE_SUPPLEMENTAL_DESCRIPTION = 32768;
    public static final int CONTENT_CHANGE_TYPE_TEXT = 2;
    public static final int CONTENT_CHANGE_TYPE_UNDEFINED = 0;
    public static final android.os.Parcelable.Creator<android.view.accessibility.AccessibilityEvent> CREATOR =
            new android.os.Parcelable.Creator<AccessibilityEvent>() {
                @Override
                public AccessibilityEvent createFromParcel(android.os.Parcel in) {
                    AccessibilityEvent e = new AccessibilityEvent();
                    e.initFromParcel(in);
                    return e;
                }

                @Override
                public AccessibilityEvent[] newArray(int size) {
                    return new AccessibilityEvent[size];
                }
            };
    public static final int INVALID_POSITION = -1;
    @Deprecated public static final int MAX_TEXT_LENGTH = 500;
    public static final int SPEECH_STATE_LISTENING_END = 8;
    public static final int SPEECH_STATE_LISTENING_START = 4;
    public static final int SPEECH_STATE_SPEAKING_END = 2;
    public static final int SPEECH_STATE_SPEAKING_START = 1;
    public static final int TYPES_ALL_MASK = -1;
    @Deprecated public static final int TYPE_ANNOUNCEMENT = 16384;
    public static final int TYPE_ASSIST_READING_CONTEXT = 16777216;
    public static final int TYPE_GESTURE_DETECTION_END = 524288;
    public static final int TYPE_GESTURE_DETECTION_START = 262144;
    public static final int TYPE_NOTIFICATION_STATE_CHANGED = 64;
    public static final int TYPE_SPEECH_STATE_CHANGE = 33554432;
    public static final int TYPE_TOUCH_EXPLORATION_GESTURE_END = 1024;
    public static final int TYPE_TOUCH_EXPLORATION_GESTURE_START = 512;
    public static final int TYPE_TOUCH_INTERACTION_END = 2097152;
    public static final int TYPE_TOUCH_INTERACTION_START = 1048576;
    public static final int TYPE_VIEW_ACCESSIBILITY_FOCUSED = 32768;
    public static final int TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED = 65536;
    public static final int TYPE_VIEW_CLICKED = 1;
    public static final int TYPE_VIEW_CONTEXT_CLICKED = 8388608;
    public static final int TYPE_VIEW_FOCUSED = 8;
    public static final int TYPE_VIEW_HOVER_ENTER = 128;
    public static final int TYPE_VIEW_HOVER_EXIT = 256;
    public static final int TYPE_VIEW_LONG_CLICKED = 2;
    public static final int TYPE_VIEW_SCROLLED = 4096;
    public static final int TYPE_VIEW_SELECTED = 4;
    public static final int TYPE_VIEW_TARGETED_BY_SCROLL = 67108864;
    public static final int TYPE_VIEW_TEXT_CHANGED = 16;
    public static final int TYPE_VIEW_TEXT_SELECTION_CHANGED = 8192;
    public static final int TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY = 131072;
    public static final int TYPE_WINDOWS_CHANGED = 4194304;
    public static final int TYPE_WINDOW_CONTENT_CHANGED = 2048;
    public static final int TYPE_WINDOW_STATE_CHANGED = 32;
    public static final int WINDOWS_CHANGE_ACCESSIBILITY_FOCUSED = 128;
    public static final int WINDOWS_CHANGE_ACTIVE = 32;
    public static final int WINDOWS_CHANGE_ADDED = 1;
    public static final int WINDOWS_CHANGE_BOUNDS = 8;
    public static final int WINDOWS_CHANGE_CHILDREN = 512;
    public static final int WINDOWS_CHANGE_FOCUSED = 64;
    public static final int WINDOWS_CHANGE_LAYER = 16;
    public static final int WINDOWS_CHANGE_PARENT = 256;
    public static final int WINDOWS_CHANGE_PIP = 1024;
    public static final int WINDOWS_CHANGE_REMOVED = 2;
    public static final int WINDOWS_CHANGE_TITLE = 4;
    public AccessibilityEvent() {

    }
    public AccessibilityEvent(int p0) {
        mEventType = p0;
    }
    public AccessibilityEvent(android.view.accessibility.AccessibilityEvent p0) {
        init(p0);
        mAccessibilityDataSensitive = p0.mAccessibilityDataSensitive;
        mAction = p0.mAction;
        mContentChangeTypes = p0.mContentChangeTypes;
        mEventTime = p0.mEventTime;
        mEventType = p0.mEventType;
        mMovementGranularity = p0.mMovementGranularity;
        mPackageName = p0.mPackageName;
        mSpeechStateChangeTypes = p0.mSpeechStateChangeTypes;
        for (AccessibilityRecord r : p0.mRecords) {
            mRecords.add(new AccessibilityRecord(r));
        }
    }
    private final java.util.ArrayList<AccessibilityRecord> mRecords = new java.util.ArrayList<>();
    private boolean mAccessibilityDataSensitive;
    private int mAction;
    private int mContentChangeTypes;
    private long mEventTime;
    private int mEventType;
    private int mMovementGranularity;
    private CharSequence mPackageName;
    private int mSpeechStateChangeTypes;
    public void appendRecord(android.view.accessibility.AccessibilityRecord p0) {
        mRecords.add(p0);
    }
    public int describeContents() {
        return 0;
    }
    public static String eventTypeToString(int p0) {
        if (p0 == TYPES_ALL_MASK) {
            return "TYPES_ALL_MASK";
        }
        StringBuilder sb = new StringBuilder();
        for (java.lang.reflect.Field f : AccessibilityEvent.class.getFields()) {
            try {
                if (f.getName().startsWith("TYPE_") && f.getType() == int.class
                        && (p0 & f.getInt(null)) != 0 && Integer.bitCount(f.getInt(null)) == 1) {
                    sb.append(sb.length() > 0 ? ", " : "").append(f.getName());
                }
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        }
        return sb.length() == 0 ? "0x" + Integer.toHexString(p0) : sb.toString();
    }
    public int getAction() {
        return mAction;
    }
    public int getContentChangeTypes() {
        return mContentChangeTypes;
    }
    public long getEventTime() {
        return mEventTime;
    }
    public int getEventType() {
        return mEventType;
    }
    public int getMovementGranularity() {
        return mMovementGranularity;
    }
    public CharSequence getPackageName() {
        return mPackageName;
    }
    public android.view.accessibility.AccessibilityRecord getRecord(int p0) {
        return mRecords.get(p0);
    }
    public int getRecordCount() {
        return mRecords.size();
    }
    public int getSpeechStateChangeTypes() {
        return mSpeechStateChangeTypes;
    }
    public int getWindowChanges() {
        return 0;
    }
    public void initFromParcel(android.os.Parcel p0) {
        mEventType = p0.readInt();
        mEventTime = p0.readLong();
        mPackageName = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(p0);
    }
    public boolean isAccessibilityDataSensitive() {
        return mAccessibilityDataSensitive;
    }
    @Deprecated public static android.view.accessibility.AccessibilityEvent obtain(int p0) {
        return new AccessibilityEvent(p0);
    }
    @Deprecated public static android.view.accessibility.AccessibilityEvent obtain(android.view.accessibility.AccessibilityEvent p0) {
        return new AccessibilityEvent(p0);
    }
    @Deprecated public static android.view.accessibility.AccessibilityEvent obtain() {
        return new AccessibilityEvent();
    }
    public void setAccessibilityDataSensitive(boolean p0) {
        mAccessibilityDataSensitive = p0;
    }
    public void setAction(int p0) {
        mAction = p0;
    }
    public void setContentChangeTypes(int p0) {
        mContentChangeTypes = p0;
    }
    public void setEventTime(long p0) {
        mEventTime = p0;
    }
    public void setEventType(int p0) {
        mEventType = p0;
    }
    public void setMovementGranularity(int p0) {
        mMovementGranularity = p0;
    }
    public void setPackageName(CharSequence p0) {
        mPackageName = p0;
    }
    public void setSpeechStateChangeTypes(int p0) {
        mSpeechStateChangeTypes = p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        // ponytail: only the type, time and package travel; no service reads events.
        p0.writeInt(mEventType);
        p0.writeLong(mEventTime);
        android.text.TextUtils.writeToParcel(mPackageName, p0, p1);
    }
}
