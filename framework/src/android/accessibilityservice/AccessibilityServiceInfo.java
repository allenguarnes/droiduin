/*
 * Copyright (C) 2009 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/accessibilityservice/AccessibilityServiceInfo.java @ android-15.0.0_r36

package android.accessibilityservice;

/**
 * Describes an accessibility service. There are no Android accessibility services here: the
 * only info the framework hands out stands for the desktop assistive technology listening
 * over AT-SPI ({@link #forAtSpi}). Infos parsed from a service's metadata (resolve info,
 * settings activity, localized texts) do not exist. The string helpers and {@link #toString}
 * follow AOSP.
 */
public class AccessibilityServiceInfo implements android.os.Parcelable {
    public static final int CAPABILITY_CAN_CONTROL_MAGNIFICATION = 16;
    public static final int CAPABILITY_CAN_PERFORM_GESTURES = 32;
    @Deprecated public static final int CAPABILITY_CAN_REQUEST_ENHANCED_WEB_ACCESSIBILITY = 4;
    public static final int CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS = 8;
    public static final int CAPABILITY_CAN_REQUEST_FINGERPRINT_GESTURES = 64;
    public static final int CAPABILITY_CAN_REQUEST_TOUCH_EXPLORATION = 2;
    public static final int CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT = 1;
    public static final int CAPABILITY_CAN_TAKE_SCREENSHOT = 128;
    public static final android.os.Parcelable.Creator<android.accessibilityservice.AccessibilityServiceInfo> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public AccessibilityServiceInfo createFromParcel(android.os.Parcel in) {
                    AccessibilityServiceInfo info = new AccessibilityServiceInfo();
                    info.eventTypes = in.readInt();
                    info.packageNames = in.createStringArray();
                    info.feedbackType = in.readInt();
                    info.notificationTimeout = in.readLong();
                    info.mNonInteractiveUiTimeout = in.readInt();
                    info.mInteractiveUiTimeout = in.readInt();
                    info.flags = in.readInt();
                    info.mId = in.readString();
                    info.mCapabilities = in.readInt();
                    info.mIsAccessibilityTool = in.readInt() != 0;
                    info.mMotionEventSources = in.readInt();
                    return info;
                }
                @Override
                public AccessibilityServiceInfo[] newArray(int size) {
                    return new AccessibilityServiceInfo[size];
                }
            };
    public static final int DEFAULT = 1;
    public static final int FEEDBACK_ALL_MASK = -1;
    public static final int FEEDBACK_AUDIBLE = 4;
    public static final int FEEDBACK_BRAILLE = 32;
    public static final int FEEDBACK_GENERIC = 16;
    public static final int FEEDBACK_HAPTIC = 2;
    public static final int FEEDBACK_SPOKEN = 1;
    public static final int FEEDBACK_VISUAL = 8;
    public static final int FLAG_ENABLE_ACCESSIBILITY_VOLUME = 128;
    public static final int FLAG_INCLUDE_NOT_IMPORTANT_VIEWS = 2;
    public static final int FLAG_INPUT_METHOD_EDITOR = 32768;
    public static final int FLAG_REPORT_VIEW_IDS = 16;
    public static final int FLAG_REQUEST_2_FINGER_PASSTHROUGH = 8192;
    public static final int FLAG_REQUEST_ACCESSIBILITY_BUTTON = 256;
    @Deprecated public static final int FLAG_REQUEST_ENHANCED_WEB_ACCESSIBILITY = 8;
    public static final int FLAG_REQUEST_FILTER_KEY_EVENTS = 32;
    public static final int FLAG_REQUEST_FINGERPRINT_GESTURES = 512;
    public static final int FLAG_REQUEST_MULTI_FINGER_GESTURES = 4096;
    public static final int FLAG_REQUEST_SHORTCUT_WARNING_DIALOG_SPOKEN_FEEDBACK = 1024;
    public static final int FLAG_REQUEST_TOUCH_EXPLORATION_MODE = 4;
    public static final int FLAG_RETRIEVE_INTERACTIVE_WINDOWS = 64;
    public static final int FLAG_SEND_MOTION_EVENTS = 16384;
    public static final int FLAG_SERVICE_HANDLES_DOUBLE_TAP = 2048;
    public int eventTypes;
    public int feedbackType;
    public int flags;
    public long notificationTimeout;
    public String[] packageNames;

    private String mId;
    private int mCapabilities;
    private int mNonInteractiveUiTimeout;
    private int mInteractiveUiTimeout;
    private int mMotionEventSources;
    private boolean mIsAccessibilityTool;

    public AccessibilityServiceInfo() {
    }

    /**
     * The info for the desktop assistive technology (a screen reader over AT-SPI): spoken
     * feedback, every event type, window content retrieval, no touch exploration (it follows
     * keyboard focus), id {@code droiduin/at-spi}.
     */
    @droiduin.Internal
    public static AccessibilityServiceInfo forAtSpi() {
        AccessibilityServiceInfo info = new AccessibilityServiceInfo();
        info.mId = "droiduin/at-spi";
        info.eventTypes = android.view.accessibility.AccessibilityEvent.TYPES_ALL_MASK;
        info.feedbackType = FEEDBACK_SPOKEN;
        info.flags = DEFAULT | FLAG_INCLUDE_NOT_IMPORTANT_VIEWS | FLAG_REPORT_VIEW_IDS
                | FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        info.mCapabilities = CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT;
        info.mIsAccessibilityTool = true;
        return info;
    }

    public static String capabilityToString(int capability) {
        switch (capability) {
            case CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT:
                return "CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT";
            case CAPABILITY_CAN_REQUEST_TOUCH_EXPLORATION:
                return "CAPABILITY_CAN_REQUEST_TOUCH_EXPLORATION";
            case CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS:
                return "CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS";
            case CAPABILITY_CAN_CONTROL_MAGNIFICATION:
                return "CAPABILITY_CAN_CONTROL_MAGNIFICATION";
            case CAPABILITY_CAN_PERFORM_GESTURES:
                return "CAPABILITY_CAN_PERFORM_GESTURES";
            case CAPABILITY_CAN_REQUEST_FINGERPRINT_GESTURES:
                return "CAPABILITY_CAN_REQUEST_FINGERPRINT_GESTURES";
            case CAPABILITY_CAN_TAKE_SCREENSHOT:
                return "CAPABILITY_CAN_TAKE_SCREENSHOT";
            default:
                return "UNKNOWN";
        }
    }
    public int describeContents() {
        return 0;
    }
    public static String feedbackTypeToString(int feedbackType) {
        StringBuilder builder = new StringBuilder("[");
        while (feedbackType != 0) {
            int bit = 1 << Integer.numberOfTrailingZeros(feedbackType);
            feedbackType &= ~bit;
            String name;
            switch (bit) {
                case FEEDBACK_AUDIBLE: name = "FEEDBACK_AUDIBLE"; break;
                case FEEDBACK_HAPTIC: name = "FEEDBACK_HAPTIC"; break;
                case FEEDBACK_GENERIC: name = "FEEDBACK_GENERIC"; break;
                case FEEDBACK_SPOKEN: name = "FEEDBACK_SPOKEN"; break;
                case FEEDBACK_VISUAL: name = "FEEDBACK_VISUAL"; break;
                case FEEDBACK_BRAILLE: name = "FEEDBACK_BRAILLE"; break;
                default: continue;
            }
            if (builder.length() > 1) {
                builder.append(", ");
            }
            builder.append(name);
        }
        return builder.append(']').toString();
    }
    public static String flagToString(int flag) {
        switch (flag) {
            case DEFAULT:
                return "DEFAULT";
            case FLAG_INCLUDE_NOT_IMPORTANT_VIEWS:
                return "FLAG_INCLUDE_NOT_IMPORTANT_VIEWS";
            case FLAG_REQUEST_TOUCH_EXPLORATION_MODE:
                return "FLAG_REQUEST_TOUCH_EXPLORATION_MODE";
            case FLAG_SERVICE_HANDLES_DOUBLE_TAP:
                return "FLAG_SERVICE_HANDLES_DOUBLE_TAP";
            case FLAG_REQUEST_MULTI_FINGER_GESTURES:
                return "FLAG_REQUEST_MULTI_FINGER_GESTURES";
            case FLAG_REQUEST_2_FINGER_PASSTHROUGH:
                return "FLAG_REQUEST_2_FINGER_PASSTHROUGH";
            case FLAG_SEND_MOTION_EVENTS:
                return "FLAG_SEND_MOTION_EVENTS";
            case FLAG_REQUEST_ENHANCED_WEB_ACCESSIBILITY:
                return "FLAG_REQUEST_ENHANCED_WEB_ACCESSIBILITY";
            case FLAG_REPORT_VIEW_IDS:
                return "FLAG_REPORT_VIEW_IDS";
            case FLAG_REQUEST_FILTER_KEY_EVENTS:
                return "FLAG_REQUEST_FILTER_KEY_EVENTS";
            case FLAG_RETRIEVE_INTERACTIVE_WINDOWS:
                return "FLAG_RETRIEVE_INTERACTIVE_WINDOWS";
            case FLAG_ENABLE_ACCESSIBILITY_VOLUME:
                return "FLAG_ENABLE_ACCESSIBILITY_VOLUME";
            case FLAG_REQUEST_ACCESSIBILITY_BUTTON:
                return "FLAG_REQUEST_ACCESSIBILITY_BUTTON";
            case FLAG_REQUEST_FINGERPRINT_GESTURES:
                return "FLAG_REQUEST_FINGERPRINT_GESTURES";
            case FLAG_REQUEST_SHORTCUT_WARNING_DIALOG_SPOKEN_FEEDBACK:
                return "FLAG_REQUEST_SHORTCUT_WARNING_DIALOG_SPOKEN_FEEDBACK";
            case FLAG_INPUT_METHOD_EDITOR:
                return "FLAG_INPUT_METHOD_EDITOR";
            default:
                return null;
        }
    }
    @Deprecated public boolean getCanRetrieveWindowContent() {
        return (mCapabilities & CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0;
    }
    public int getCapabilities() {
        return mCapabilities;
    }
    @Deprecated public String getDescription() {
        return null;
    }
    public String getId() {
        return mId;
    }
    public int getInteractiveUiTimeoutMillis() {
        return mInteractiveUiTimeout;
    }
    public int getMotionEventSources() {
        return mMotionEventSources;
    }
    public int getNonInteractiveUiTimeoutMillis() {
        return mNonInteractiveUiTimeout;
    }
    public android.content.pm.ResolveInfo getResolveInfo() {
        return null;
    }
    public String getSettingsActivityName() {
        return null;
    }
    public String getTileServiceName() {
        return null;
    }
    public boolean isAccessibilityTool() {
        return mIsAccessibilityTool;
    }
    public String loadDescription(android.content.pm.PackageManager p0) {
        return null;
    }
    public CharSequence loadIntro(android.content.pm.PackageManager p0) {
        return null;
    }
    public CharSequence loadSummary(android.content.pm.PackageManager p0) {
        return null;
    }
    public void setInteractiveUiTimeoutMillis(int p0) {
        mInteractiveUiTimeout = p0;
    }
    public void setMotionEventSources(int p0) {
        mMotionEventSources = p0;
    }
    public void setNonInteractiveUiTimeoutMillis(int p0) {
        mNonInteractiveUiTimeout = p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(eventTypes);
        p0.writeStringArray(packageNames);
        p0.writeInt(feedbackType);
        p0.writeLong(notificationTimeout);
        p0.writeInt(mNonInteractiveUiTimeout);
        p0.writeInt(mInteractiveUiTimeout);
        p0.writeInt(flags);
        p0.writeString(mId);
        p0.writeInt(mCapabilities);
        p0.writeInt(mIsAccessibilityTool ? 1 : 0);
        p0.writeInt(mMotionEventSources);
    }
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("eventTypes:[");
        for (int bits = eventTypes; bits != 0; ) {
            int bit = 1 << Integer.numberOfTrailingZeros(bits);
            sb.append(android.view.accessibility.AccessibilityEvent.eventTypeToString(bit));
            bits &= ~bit;
            if (bits != 0) {
                sb.append(", ");
            }
        }
        sb.append("], packageNames:[");
        if (packageNames != null) {
            sb.append(String.join(", ", packageNames));
        }
        sb.append("], feedbackTypes:[");
        for (int bits = feedbackType; bits != 0; ) {
            int bit = 1 << Integer.numberOfTrailingZeros(bits);
            sb.append(feedbackTypeToString(bit));
            bits &= ~bit;
            if (bits != 0) {
                sb.append(", ");
            }
        }
        sb.append("], notificationTimeout: ").append(notificationTimeout)
                .append(", nonInteractiveUiTimeout: ").append(mNonInteractiveUiTimeout)
                .append(", interactiveUiTimeout: ").append(mInteractiveUiTimeout)
                .append(", flags:[");
        for (int bits = flags; bits != 0; ) {
            int bit = 1 << Integer.numberOfTrailingZeros(bits);
            sb.append(flagToString(bit));
            bits &= ~bit;
            if (bits != 0) {
                sb.append(", ");
            }
        }
        sb.append("], id: ").append(mId)
                .append(", resolveInfo: null, settingsActivityName: null, tileServiceName: null")
                .append(", summary: null, isAccessibilityTool: ").append(mIsAccessibilityTool)
                .append(", capabilities:[");
        for (int bits = mCapabilities; bits != 0; ) {
            int bit = 1 << Integer.numberOfTrailingZeros(bits);
            sb.append(capabilityToString(bit));
            bits &= ~bit;
            if (bits != 0) {
                sb.append(", ");
            }
        }
        return sb.append(']').toString();
    }
}
