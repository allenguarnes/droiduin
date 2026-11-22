package android.view.inputmethod;

public class EditorInfo implements android.text.InputType, android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.EditorInfo> CREATOR = null;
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
    private java.util.Set<Class<? extends PreviewableHandwritingGesture>> mGesturePreviews = java.util.Collections.emptySet();
    private java.util.List<Class<? extends HandwritingGesture>> mGestures = java.util.Collections.emptyList();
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
        return mGesturePreviews;
    }
    public java.util.List<java.lang.Class<? extends android.view.inputmethod.HandwritingGesture>> getSupportedHandwritingGestures() {
        return mGestures;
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
        mGesturePreviews = java.util.Objects.requireNonNull(p0);
    }
    public void setSupportedHandwritingGestures(java.util.List<java.lang.Class<? extends android.view.inputmethod.HandwritingGesture>> p0) {
        mGestures = java.util.Objects.requireNonNull(p0);
    }
    public void setWritingToolsEnabled(boolean p0) {
        mWritingToolsEnabled = p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.EditorInfo#writeToParcel(android.os.Parcel,int)");
    }
}
