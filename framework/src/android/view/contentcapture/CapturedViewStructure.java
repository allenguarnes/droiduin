package android.view.contentcapture;

import android.view.ViewStructure;
import android.view.autofill.AutofillId;

/**
 * A node a {@link ContentCaptureSession} makes for the app to fill. Nothing reads it (there is no
 * capture service), so it keeps only what its own getters return.
 */
final class CapturedViewStructure extends ViewStructure {
    private AutofillId mAutofillId;
    private CharSequence mText;
    private int mSelectionStart = -1;
    private int mSelectionEnd = -1;
    private CharSequence mHint;
    private android.os.Bundle mExtras;
    private int mChildCount;

    CapturedViewStructure(AutofillId id) {
        mAutofillId = id;
    }

    @Override public int addChildCount(int num) {
        int start = mChildCount;
        mChildCount += num;
        return start;
    }
    @Override public void asyncCommit() {}
    @Override public ViewStructure asyncNewChild(int index) {
        return new CapturedViewStructure(null);
    }
    @Override public AutofillId getAutofillId() {
        return mAutofillId;
    }
    @Override public int getChildCount() {
        return mChildCount;
    }
    @Override public android.os.Bundle getExtras() {
        if (mExtras == null) {
            mExtras = new android.os.Bundle();
        }
        return mExtras;
    }
    @Override public CharSequence getHint() {
        return mHint;
    }
    @Override public CharSequence getText() {
        return mText;
    }
    @Override public int getTextSelectionEnd() {
        return mSelectionEnd;
    }
    @Override public int getTextSelectionStart() {
        return mSelectionStart;
    }
    @Override public boolean hasExtras() {
        return mExtras != null;
    }
    @Override public ViewStructure newChild(int index) {
        return new CapturedViewStructure(null);
    }
    @Override public HtmlInfo.Builder newHtmlInfoBuilder(String tagName) {
        return new HtmlInfo.Builder() {
            private final java.util.ArrayList<android.util.Pair<String, String>> mAttributes =
                    new java.util.ArrayList<>();

            @Override
            public HtmlInfo.Builder addAttribute(String name, String value) {
                mAttributes.add(new android.util.Pair<>(name, value));
                return this;
            }

            @Override
            public HtmlInfo build() {
                java.util.List<android.util.Pair<String, String>> attributes =
                        java.util.List.copyOf(mAttributes);
                return new HtmlInfo() {
                    @Override
                    public String getTag() {
                        return tagName;
                    }

                    @Override
                    public java.util.List<android.util.Pair<String, String>> getAttributes() {
                        return attributes;
                    }
                };
            }
        };
    }
    @Override public void setAccessibilityFocused(boolean state) {}
    @Override public void setActivated(boolean state) {}
    @Override public void setAlpha(float alpha) {}
    @Override public void setAutofillHints(String[] hint) {}
    @Override public void setAutofillId(AutofillId id) {
        mAutofillId = id;
    }
    @Override public void setAutofillId(AutofillId parentId, int virtualId) {
        mAutofillId = new AutofillId(parentId, virtualId, 0);
    }
    @Override public void setAutofillOptions(CharSequence[] options) {}
    @Override public void setAutofillType(int type) {}
    @Override public void setAutofillValue(android.view.autofill.AutofillValue value) {}
    @Override public void setCheckable(boolean state) {}
    @Override public void setChecked(boolean state) {}
    @Override public void setChildCount(int num) {
        mChildCount = num;
    }
    @Override public void setClassName(String className) {}
    @Override public void setClickable(boolean state) {}
    @Override public void setContentDescription(CharSequence contentDescription) {}
    @Override public void setContextClickable(boolean state) {}
    @Override public void setDataIsSensitive(boolean sensitive) {}
    @Override public void setDimens(int left, int top, int scrollX, int scrollY, int width,
            int height) {}
    @Override public void setElevation(float elevation) {}
    @Override public void setEnabled(boolean state) {}
    @Override public void setFocusable(boolean state) {}
    @Override public void setFocused(boolean state) {}
    @Override public void setHint(CharSequence hint) {
        mHint = hint;
    }
    @Override public void setHtmlInfo(HtmlInfo htmlInfo) {}
    @Override public void setId(int id, String packageName, String typeName, String entryName) {}
    @Override public void setInputType(int inputType) {}
    @Override public void setLocaleList(android.os.LocaleList localeList) {}
    @Override public void setLongClickable(boolean state) {}
    @Override public void setOpaque(boolean opaque) {}
    @Override public void setSelected(boolean state) {}
    @Override public void setText(CharSequence text) {
        mText = text;
        mSelectionStart = mSelectionEnd = -1;
    }
    @Override public void setText(CharSequence text, int selectionStart, int selectionEnd) {
        mText = text;
        mSelectionStart = selectionStart;
        mSelectionEnd = selectionEnd;
    }
    @Override public void setTextLines(int[] charOffsets, int[] baselines) {}
    @Override public void setTextStyle(float size, int fgColor, int bgColor, int style) {}
    @Override public void setTransformation(android.graphics.Matrix matrix) {}
    @Override public void setVisibility(int visibility) {}
    @Override public void setWebDomain(String domain) {}
}
