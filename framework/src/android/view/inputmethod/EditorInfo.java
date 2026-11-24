package android.view.inputmethod;

/**
 * What an editor tells the input method about itself. Values round-trip through Parcel in
 * AOSP's order, without the hidden target-user and internal fields.
 */
public class EditorInfo implements android.text.InputType, android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.EditorInfo> CREATOR =
            new android.os.Parcelable.Creator<EditorInfo>() {
        @Override
        public EditorInfo createFromParcel(android.os.Parcel in) {
            EditorInfo res = new EditorInfo();
            res.inputType = in.readInt();
            res.imeOptions = in.readInt();
            res.privateImeOptions = in.readString();
            res.actionLabel = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            res.actionId = in.readInt();
            res.initialSelStart = in.readInt();
            res.initialSelEnd = in.readInt();
            res.initialCapsMode = in.readInt();
            res.hintText = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            res.label = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            res.packageName = in.readString();
            res.mAutofillId = in.readTypedObject(android.view.autofill.AutofillId.CREATOR);
            res.fieldId = in.readInt();
            res.fieldName = in.readString();
            res.extras = in.readBundle();
            res.mGestureTypes = in.readInt();
            res.mGesturePreviewTypes = in.readInt();
            res.mStylusHandwritingEnabled = in.readBoolean();
            res.mWritingToolsEnabled = in.readBoolean();
            if (in.readBoolean()) {
                res.mInitialSurroundingText = in.readString();
                res.mInitialSurroundingOffset = in.readInt();
            }
            android.os.LocaleList hintLocales = android.os.LocaleList.CREATOR.createFromParcel(in);
            res.hintLocales = hintLocales.isEmpty() ? null : hintLocales;
            res.contentMimeTypes = in.createStringArray();
            res.mInitialToolType = in.readInt();
            return res;
        }

        @Override
        public EditorInfo[] newArray(int size) {
            return new EditorInfo[size];
        }
    };
    public static final int IME_ACTION_DONE = 6;
    public static final int IME_ACTION_GO = 2;
    public static final int IME_ACTION_NEXT = 5;
    public static final int IME_ACTION_NONE = 1;
    public static final int IME_ACTION_PREVIOUS = 7;
    public static final int IME_ACTION_SEARCH = 3;
    public static final int IME_ACTION_SEND = 4;
    public static final int IME_ACTION_UNSPECIFIED = 0;
    public static final int IME_FLAG_FORCE_ASCII = -2147483648;
    public static final int IME_FLAG_NAVIGATE_NEXT = 134217728;
    public static final int IME_FLAG_NAVIGATE_PREVIOUS = 67108864;
    public static final int IME_FLAG_NO_ACCESSORY_ACTION = 536870912;
    public static final int IME_FLAG_NO_ENTER_ACTION = 1073741824;
    public static final int IME_FLAG_NO_EXTRACT_UI = 268435456;
    public static final int IME_FLAG_NO_FULLSCREEN = 33554432;
    public static final int IME_FLAG_NO_PERSONALIZED_LEARNING = 16777216;
    public static final int IME_MASK_ACTION = 255;
    public static final int IME_NULL = 0;
    public int actionId;
    public CharSequence actionLabel;
    public String[] contentMimeTypes;
    public android.os.Bundle extras;
    public int fieldId;
    public String fieldName;
    public android.os.LocaleList hintLocales;
    public CharSequence hintText;
    public int imeOptions;
    public int initialCapsMode;
    public int initialSelEnd;
    public int initialSelStart;
    public int inputType;
    public CharSequence label;
    public String packageName;
    public String privateImeOptions;
    public EditorInfo() {
    }

    private android.view.autofill.AutofillId mAutofillId;
    private CharSequence mInitialSurroundingText;
    private int mInitialSurroundingOffset;
    private int mInitialToolType;
    private boolean mStylusHandwritingEnabled;
    private boolean mWritingToolsEnabled = true;
    /** {@code HandwritingGesture.GESTURE_TYPE_*} flags, as AOSP keeps them. */
    private int mGestureTypes;
    private int mGesturePreviewTypes;

    /** Gesture classes in AOSP's order, with their {@code GESTURE_TYPE_*} flag. */
    private static final Class<?>[] GESTURES = {
        SelectGesture.class, SelectRangeGesture.class, InsertGesture.class,
        InsertModeGesture.class, DeleteGesture.class, DeleteRangeGesture.class,
        RemoveSpaceGesture.class, JoinOrSplitGesture.class,
    };
    private static final int[] GESTURE_TYPES = {
        HandwritingGesture.GESTURE_TYPE_SELECT, HandwritingGesture.GESTURE_TYPE_SELECT_RANGE,
        HandwritingGesture.GESTURE_TYPE_INSERT, HandwritingGesture.GESTURE_TYPE_INSERT_MODE,
        HandwritingGesture.GESTURE_TYPE_DELETE, HandwritingGesture.GESTURE_TYPE_DELETE_RANGE,
        HandwritingGesture.GESTURE_TYPE_REMOVE_SPACE,
        HandwritingGesture.GESTURE_TYPE_JOIN_OR_SPLIT,
    };
    /** Only these gestures can be previewed. */
    private static final int PREVIEWABLE_TYPES = HandwritingGesture.GESTURE_TYPE_SELECT
            | HandwritingGesture.GESTURE_TYPE_SELECT_RANGE | HandwritingGesture.GESTURE_TYPE_DELETE
            | HandwritingGesture.GESTURE_TYPE_DELETE_RANGE;

    private static int gestureTypes(java.util.Collection<? extends Class<?>> gestures,
            int allowed) {
        java.util.Objects.requireNonNull(gestures);
        int types = 0;
        for (Class<?> gesture : gestures) {
            java.util.Objects.requireNonNull(gesture);
            int type = 0;
            for (int i = 0; i < GESTURES.length; i++) {
                if (GESTURES[i].equals(gesture)) {
                    type = GESTURE_TYPES[i];
                }
            }
            if ((type & allowed) == 0) {
                throw new IllegalArgumentException("Unsupported gesture type: " + gesture);
            }
            types |= type;
        }
        return types;
    }

    @SuppressWarnings("unchecked")
    private static <T> java.util.List<Class<? extends T>> gestureClasses(int types) {
        java.util.List<Class<? extends T>> list = new java.util.ArrayList<>();
        for (int i = 0; i < GESTURES.length; i++) {
            if ((types & GESTURE_TYPES[i]) != 0) {
                list.add((Class<? extends T>) GESTURES[i]);
            }
        }
        return list;
    }
    public int describeContents() {
        return 0;
    }
    public void dump(android.util.Printer p0, String p1) {
        p0.println(p1 + "inputType=0x" + Integer.toHexString(inputType) + " imeOptions=0x"
                + Integer.toHexString(imeOptions) + " privateImeOptions=" + privateImeOptions);
        p0.println(p1 + "actionLabel=" + actionLabel + " actionId=" + actionId);
        p0.println(p1 + "initialSelStart=" + initialSelStart + " initialSelEnd=" + initialSelEnd
                + " initialCapsMode=0x" + Integer.toHexString(initialCapsMode));
        p0.println(p1 + "hintText=" + hintText + " label=" + label);
        p0.println(p1 + "packageName=" + packageName + " fieldId=" + fieldId + " fieldName=" + fieldName);
    }
    public android.view.autofill.AutofillId getAutofillId() {
        return mAutofillId;
    }
    public CharSequence getInitialSelectedText(int p0) {
        if (mInitialSurroundingText == null) {
            return null;
        }
        int start = Math.min(initialSelStart, initialSelEnd) - mInitialSurroundingOffset;
        int end = Math.max(initialSelStart, initialSelEnd) - mInitialSurroundingOffset;
        if (start < 0 || end > mInitialSurroundingText.length()) {
            return null;
        }
        return mInitialSurroundingText.subSequence(start, end);
    }
    public android.view.inputmethod.SurroundingText getInitialSurroundingText(int p0, int p1, int p2) {
        CharSequence before = getInitialTextBeforeCursor(p0, p2);
        CharSequence after = getInitialTextAfterCursor(p1, p2);
        CharSequence selected = getInitialSelectedText(p2);
        if (before == null || after == null || selected == null) {
            return null;
        }
        CharSequence text = new StringBuilder(before).append(selected).append(after);
        int selStart = before.length();
        int offset = Math.min(initialSelStart, initialSelEnd) - before.length();
        return new SurroundingText(text, selStart, selStart + selected.length(), offset);
    }
    public CharSequence getInitialTextAfterCursor(int p0, int p1) {
        if (mInitialSurroundingText == null) {
            return null;
        }
        int end = Math.max(initialSelStart, initialSelEnd) - mInitialSurroundingOffset;
        if (end < 0 || end > mInitialSurroundingText.length()) {
            return null;
        }
        return mInitialSurroundingText.subSequence(end, Math.min(mInitialSurroundingText.length(), end + Math.max(0, p0)));
    }
    public CharSequence getInitialTextBeforeCursor(int p0, int p1) {
        if (mInitialSurroundingText == null) {
            return null;
        }
        int start = Math.min(initialSelStart, initialSelEnd) - mInitialSurroundingOffset;
        if (start < 0 || start > mInitialSurroundingText.length()) {
            return null;
        }
        return mInitialSurroundingText.subSequence(Math.max(0, start - Math.max(0, p0)), start);
    }
    public int getInitialToolType() {
        return mInitialToolType;
    }
    public java.util.Set<java.lang.Class<? extends android.view.inputmethod.PreviewableHandwritingGesture>> getSupportedHandwritingGesturePreviews() {
        return new java.util.LinkedHashSet<>(
                EditorInfo.<PreviewableHandwritingGesture>gestureClasses(mGesturePreviewTypes));
    }
    public java.util.List<java.lang.Class<? extends android.view.inputmethod.HandwritingGesture>> getSupportedHandwritingGestures() {
        return gestureClasses(mGestureTypes);
    }
    public boolean isStylusHandwritingEnabled() {
        return mStylusHandwritingEnabled;
    }
    public boolean isWritingToolsEnabled() {
        return mWritingToolsEnabled;
    }
    /** AOSP: rewrites newer input classes for an older IME; no IME here, so no change. */
    public final void makeCompatible(int p0) {
    }
    public void setAutofillId(android.view.autofill.AutofillId p0) {
        mAutofillId = p0;
    }
    public void setInitialSurroundingSubText(CharSequence p0, int p1) {
        java.util.Objects.requireNonNull(p0);
        mInitialSurroundingText = p0.toString();
        mInitialSurroundingOffset = p1;
    }
    public void setInitialSurroundingText(CharSequence p0) {
        setInitialSurroundingSubText(p0, 0);
    }
    public void setInitialToolType(int p0) {
        mInitialToolType = p0;
    }
    public void setStylusHandwritingEnabled(boolean p0) {
        mStylusHandwritingEnabled = p0;
    }
    public void setSupportedHandwritingGesturePreviews(java.util.Set<java.lang.Class<? extends android.view.inputmethod.PreviewableHandwritingGesture>> p0) {
        mGesturePreviewTypes = gestureTypes(p0, PREVIEWABLE_TYPES);
    }
    public void setSupportedHandwritingGestures(java.util.List<java.lang.Class<? extends android.view.inputmethod.HandwritingGesture>> p0) {
        mGestureTypes = gestureTypes(p0, -1);
    }
    public void setWritingToolsEnabled(boolean p0) {
        mWritingToolsEnabled = p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(inputType);
        p0.writeInt(imeOptions);
        p0.writeString(privateImeOptions);
        android.text.TextUtils.writeToParcel(actionLabel, p0, p1);
        p0.writeInt(actionId);
        p0.writeInt(initialSelStart);
        p0.writeInt(initialSelEnd);
        p0.writeInt(initialCapsMode);
        android.text.TextUtils.writeToParcel(hintText, p0, p1);
        android.text.TextUtils.writeToParcel(label, p0, p1);
        p0.writeString(packageName);
        p0.writeTypedObject(mAutofillId, p1);
        p0.writeInt(fieldId);
        p0.writeString(fieldName);
        p0.writeBundle(extras);
        p0.writeInt(mGestureTypes);
        p0.writeInt(mGesturePreviewTypes);
        p0.writeBoolean(mStylusHandwritingEnabled);
        p0.writeBoolean(mWritingToolsEnabled);
        p0.writeBoolean(mInitialSurroundingText != null);
        if (mInitialSurroundingText != null) {
            p0.writeString(mInitialSurroundingText.toString());
            p0.writeInt(mInitialSurroundingOffset);
        }
        (hintLocales != null ? hintLocales : android.os.LocaleList.getEmptyLocaleList())
                .writeToParcel(p0, p1);
        p0.writeStringArray(contentMimeTypes);
        p0.writeInt(mInitialToolType);
    }
}
