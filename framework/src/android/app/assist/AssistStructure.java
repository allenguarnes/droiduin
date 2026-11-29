/*
 * Copyright (C) 2015 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/app/assist/AssistStructure.java @ android-15.0.0_r36

package android.app.assist;

import android.content.ComponentName;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.LocaleList;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.Pair;
import android.view.View;
import android.view.ViewStructure;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;

import java.util.ArrayList;
import java.util.List;

/**
 * The structure of an app's windows, as autofill sees it: one {@link WindowNode} per window
 * with a tree of {@link ViewNode}s, filled by the views' {@code dispatchProvideAutofillStructure}
 * through {@link #forAutofill}'s {@code ViewStructure} (AOSP's {@code ViewNodeBuilder}).
 *
 * <p>It crosses from the app to the autofill service's process in a format of Droiduin's own
 * (both ends run this class), not AOSP's: the nodes in pre-order, each with its child count.
 * As AOSP's {@code sanitizeForParceling(true)}, a fill request's copy leaves out the text and
 * autofill value of a node whose data is sensitive ({@code setDataIsSensitive}: what the user
 * typed, not text from the app's resources) and its checked state; a save request's keeps
 * them.
 */
public class AssistStructure implements android.os.Parcelable {
    private ComponentName mActivityComponent;
    private boolean mIsHomeActivity;
    private int mFlags;
    private long mAcquisitionStartTime;
    private long mAcquisitionEndTime;
    private boolean mSanitizeOnWrite;
    private final ArrayList<WindowNode> mWindowNodes = new ArrayList<>();

    public AssistStructure() {
    }

    /**
     * The autofill structure of {@code roots}, the windows of {@code activity} the session
     * needs, each laid out at {@code frames[i]} (window coordinates on screen).
     */
    @droiduin.Internal
    public static AssistStructure forAutofill(ComponentName activity, View[] roots,
            Rect[] frames, CharSequence[] titles, int flags) {
        AssistStructure s = new AssistStructure();
        s.mAcquisitionStartTime = android.os.SystemClock.uptimeMillis();
        s.mActivityComponent = activity;
        s.mFlags = flags;
        for (int i = 0; i < roots.length; i++) {
            WindowNode w = new WindowNode();
            Rect f = frames[i];
            w.mX = f.left;
            w.mY = f.top;
            w.mWidth = f.width();
            w.mHeight = f.height();
            w.mTitle = titles[i];
            w.mRoot = new ViewNode();
            ViewNodeBuilder b = new ViewNodeBuilder(s, w.mRoot);
            roots[i].dispatchProvideAutofillStructure(b, flags);
            s.mWindowNodes.add(w);
        }
        s.mAcquisitionEndTime = android.os.SystemClock.uptimeMillis();
        return s;
    }

    /** As AOSP's hidden one: a fill request's copy leaves sensitive data out. */
    @droiduin.Internal
    public void sanitizeForParceling(boolean sanitize) {
        mSanitizeOnWrite = sanitize;
    }

    /** Makes {@code component} the structure's activity (the app the caller really is). */
    @droiduin.Internal
    public void setActivityComponent(ComponentName component) {
        mActivityComponent = component;
    }

    public int describeContents() {
        return 0;
    }
    public long getAcquisitionEndTime() {
        return mAcquisitionEndTime;
    }
    public long getAcquisitionStartTime() {
        return mAcquisitionStartTime;
    }
    public android.content.ComponentName getActivityComponent() {
        return mActivityComponent;
    }
    public android.app.assist.AssistStructure.WindowNode getWindowNodeAt(int p0) {
        return mWindowNodes.get(p0);
    }
    public int getWindowNodeCount() {
        return mWindowNodes.size();
    }
    public boolean isHomeActivity() {
        return mIsHomeActivity;
    }

    /** The node of {@code id}, or null (AOSP's hidden {@code Helper.findViewNodeByAutofillId}). */
    @droiduin.Internal
    public ViewNode findNode(AutofillId id) {
        ArrayList<ViewNode> stack = new ArrayList<>();
        for (WindowNode w : mWindowNodes) {
            stack.add(w.mRoot);
        }
        while (!stack.isEmpty()) {
            ViewNode n = stack.remove(stack.size() - 1);
            if (id.equals(n.mAutofillId)) {
                return n;
            }
            for (int i = n.mChildCount - 1; i >= 0; i--) {
                stack.add(n.mChildren[i]);
            }
        }
        return null;
    }

    /** Every node with an autofill id, in pre-order. */
    @droiduin.Internal
    public List<ViewNode> autofillNodes() {
        ArrayList<ViewNode> out = new ArrayList<>();
        for (WindowNode w : mWindowNodes) {
            collect(w.mRoot, out);
        }
        return out;
    }

    private static void collect(ViewNode n, ArrayList<ViewNode> out) {
        if (n.mAutofillId != null) {
            out.add(n);
        }
        for (int i = 0; i < n.mChildCount; i++) {
            collect(n.mChildren[i], out);
        }
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeTypedObject(mActivityComponent, 0);
        p0.writeBoolean(mIsHomeActivity);
        p0.writeInt(mFlags);
        p0.writeLong(mAcquisitionStartTime);
        p0.writeLong(mAcquisitionEndTime);
        p0.writeInt(mWindowNodes.size());
        for (WindowNode w : mWindowNodes) {
            p0.writeInt(w.mX);
            p0.writeInt(w.mY);
            p0.writeInt(w.mWidth);
            p0.writeInt(w.mHeight);
            p0.writeInt(w.mDisplayId);
            p0.writeCharSequence(w.mTitle);
            w.mRoot.write(p0, mSanitizeOnWrite);
        }
    }

    public static final android.os.Parcelable.Creator<android.app.assist.AssistStructure> CREATOR =
            new Parcelable.Creator<AssistStructure>() {
        @Override
        public AssistStructure createFromParcel(Parcel in) {
            AssistStructure s = new AssistStructure();
            s.mActivityComponent = in.readTypedObject(ComponentName.CREATOR);
            s.mIsHomeActivity = in.readBoolean();
            s.mFlags = in.readInt();
            s.mAcquisitionStartTime = in.readLong();
            s.mAcquisitionEndTime = in.readLong();
            int windows = in.readInt();
            for (int i = 0; i < windows; i++) {
                WindowNode w = new WindowNode();
                w.mX = in.readInt();
                w.mY = in.readInt();
                w.mWidth = in.readInt();
                w.mHeight = in.readInt();
                w.mDisplayId = in.readInt();
                w.mTitle = in.readCharSequence();
                w.mRoot = ViewNode.read(in);
                s.mWindowNodes.add(w);
            }
            return s;
        }

        @Override
        public AssistStructure[] newArray(int size) {
            return new AssistStructure[size];
        }
    };

    public static class ViewNode {
        public static final int TEXT_COLOR_UNDEFINED = 1;
        public static final int TEXT_STYLE_BOLD = 1;
        public static final int TEXT_STYLE_ITALIC = 2;
        public static final int TEXT_STYLE_STRIKE_THRU = 8;
        public static final int TEXT_STYLE_UNDERLINE = 4;

        static final int FLAGS_DISABLED = 0x1;
        static final int FLAGS_CLICKABLE = 0x2;
        static final int FLAGS_LONG_CLICKABLE = 0x4;
        static final int FLAGS_CONTEXT_CLICKABLE = 0x8;
        static final int FLAGS_FOCUSABLE = 0x10;
        static final int FLAGS_FOCUSED = 0x20;
        static final int FLAGS_ACCESSIBILITY_FOCUSED = 0x40;
        static final int FLAGS_CHECKABLE = 0x80;
        static final int FLAGS_CHECKED = 0x100;
        static final int FLAGS_SELECTED = 0x200;
        static final int FLAGS_ACTIVATED = 0x400;
        static final int FLAGS_OPAQUE = 0x800;
        static final int FLAGS_ASSIST_BLOCKED = 0x1000;

        int mId = View.NO_ID;
        String mIdPackage;
        String mIdType;
        String mIdEntry;
        AutofillId mAutofillId;
        int mAutofillType = View.AUTOFILL_TYPE_NONE;
        String[] mAutofillHints;
        AutofillValue mAutofillValue;
        CharSequence[] mAutofillOptions;
        boolean mSanitized;
        int mImportantForAutofill;
        int mMinEms = -1;
        int mMaxEms = -1;
        int mMaxLength = -1;
        String mTextIdEntry;
        String mHintIdEntry;
        String[] mReceiveContentMimeTypes;
        int mX;
        int mY;
        int mScrollX;
        int mScrollY;
        int mWidth;
        int mHeight;
        Matrix mTransformation;
        float mElevation;
        float mAlpha = 1f;
        int mFlags;
        int mVisibility = View.VISIBLE;
        String mClassName;
        CharSequence mContentDescription;
        CharSequence mText;
        int mTextSelectionStart = -1;
        int mTextSelectionEnd = -1;
        float mTextSize;
        int mTextColor = TEXT_COLOR_UNDEFINED;
        int mTextBackgroundColor = TEXT_COLOR_UNDEFINED;
        int mTextStyle;
        int[] mLineCharOffsets;
        int[] mLineBaselines;
        String mHint;
        String mWebScheme;
        String mWebDomain;
        Bundle mExtras;
        LocaleList mLocaleList;
        int mInputType;
        ViewStructure.HtmlInfo mHtmlInfo;
        ViewNode[] mChildren = new ViewNode[0];
        int mChildCount;

        ViewNode() {
        }

        public float getAlpha() {
            return mAlpha;
        }
        public String[] getAutofillHints() {
            return mAutofillHints;
        }
        public android.view.autofill.AutofillId getAutofillId() {
            return mAutofillId;
        }
        public CharSequence[] getAutofillOptions() {
            return mAutofillOptions;
        }
        public int getAutofillType() {
            return mAutofillType;
        }
        public android.view.autofill.AutofillValue getAutofillValue() {
            return mAutofillValue;
        }
        public android.app.assist.AssistStructure.ViewNode getChildAt(int p0) {
            return mChildren[p0];
        }
        public int getChildCount() {
            return mChildCount;
        }
        public String getClassName() {
            return mClassName;
        }
        public CharSequence getContentDescription() {
            return mContentDescription;
        }
        public float getElevation() {
            return mElevation;
        }
        public android.os.Bundle getExtras() {
            return mExtras;
        }
        public int getHeight() {
            return mHeight;
        }
        public String getHint() {
            return mHint;
        }
        public String getHintIdEntry() {
            return mHintIdEntry;
        }
        public android.view.ViewStructure.HtmlInfo getHtmlInfo() {
            return mHtmlInfo;
        }
        public int getId() {
            return mId;
        }
        public String getIdEntry() {
            return mIdEntry;
        }
        public String getIdPackage() {
            return mIdPackage;
        }
        public String getIdType() {
            return mIdType;
        }
        public int getImportantForAutofill() {
            return mImportantForAutofill;
        }
        public int getInputType() {
            return mInputType;
        }
        public int getLeft() {
            return mX;
        }
        public android.os.LocaleList getLocaleList() {
            return mLocaleList;
        }
        public int getMaxTextEms() {
            return mMaxEms;
        }
        public int getMaxTextLength() {
            return mMaxLength;
        }
        public int getMinTextEms() {
            return mMinEms;
        }
        public String[] getReceiveContentMimeTypes() {
            return mReceiveContentMimeTypes;
        }
        public int getScrollX() {
            return mScrollX;
        }
        public int getScrollY() {
            return mScrollY;
        }
        public CharSequence getText() {
            return mText;
        }
        public int getTextBackgroundColor() {
            return mTextBackgroundColor;
        }
        public int getTextColor() {
            return mTextColor;
        }
        public String getTextIdEntry() {
            return mTextIdEntry;
        }
        public int[] getTextLineBaselines() {
            return mLineBaselines;
        }
        public int[] getTextLineCharOffsets() {
            return mLineCharOffsets;
        }
        public int getTextSelectionEnd() {
            return mTextSelectionEnd;
        }
        public int getTextSelectionStart() {
            return mTextSelectionStart;
        }
        public float getTextSize() {
            return mTextSize;
        }
        public int getTextStyle() {
            return mTextStyle;
        }
        public int getTop() {
            return mY;
        }
        public android.graphics.Matrix getTransformation() {
            return mTransformation;
        }
        public int getVisibility() {
            return mVisibility;
        }
        public String getWebDomain() {
            return mWebDomain;
        }
        public String getWebScheme() {
            return mWebScheme;
        }
        public int getWidth() {
            return mWidth;
        }
        public boolean isAccessibilityFocused() {
            return (mFlags & FLAGS_ACCESSIBILITY_FOCUSED) != 0;
        }
        public boolean isActivated() {
            return (mFlags & FLAGS_ACTIVATED) != 0;
        }
        public boolean isAssistBlocked() {
            return (mFlags & FLAGS_ASSIST_BLOCKED) != 0;
        }
        public boolean isCheckable() {
            return (mFlags & FLAGS_CHECKABLE) != 0;
        }
        public boolean isChecked() {
            return (mFlags & FLAGS_CHECKED) != 0;
        }
        public boolean isClickable() {
            return (mFlags & FLAGS_CLICKABLE) != 0;
        }
        public boolean isContextClickable() {
            return (mFlags & FLAGS_CONTEXT_CLICKABLE) != 0;
        }
        public boolean isEnabled() {
            return (mFlags & FLAGS_DISABLED) == 0;
        }
        public boolean isFocusable() {
            return (mFlags & FLAGS_FOCUSABLE) != 0;
        }
        public boolean isFocused() {
            return (mFlags & FLAGS_FOCUSED) != 0;
        }
        public boolean isLongClickable() {
            return (mFlags & FLAGS_LONG_CLICKABLE) != 0;
        }
        public boolean isOpaque() {
            return (mFlags & FLAGS_OPAQUE) != 0;
        }
        public boolean isSelected() {
            return (mFlags & FLAGS_SELECTED) != 0;
        }

        /** AOSP hidden: whether the data is not sensitive (sent in fill requests). */
        @droiduin.Internal
        public boolean isSanitized() {
            return mSanitized;
        }

        /** AOSP hidden: the value the user entered, for a save request. */
        @droiduin.Internal
        public void updateAutofillValue(AutofillValue value) {
            mAutofillValue = value;
            if (value != null && value.isText()) {
                mText = value.getTextValue();
            }
        }

        private void write(Parcel out, boolean sanitize) {
            boolean sensitive = !mSanitized && sanitize && mAutofillId != null;
            out.writeInt(mId);
            out.writeString(mIdPackage);
            out.writeString(mIdType);
            out.writeString(mIdEntry);
            out.writeTypedObject(mAutofillId, 0);
            out.writeInt(mAutofillType);
            out.writeStringArray(mAutofillHints);
            out.writeTypedObject(sensitive ? null : mAutofillValue, 0);
            out.writeCharSequenceArray(mAutofillOptions);
            out.writeBoolean(mSanitized);
            out.writeInt(mImportantForAutofill);
            out.writeInt(mMinEms);
            out.writeInt(mMaxEms);
            out.writeInt(mMaxLength);
            out.writeString(mTextIdEntry);
            out.writeString(mHintIdEntry);
            out.writeStringArray(mReceiveContentMimeTypes);
            out.writeInt(mX);
            out.writeInt(mY);
            out.writeInt(mScrollX);
            out.writeInt(mScrollY);
            out.writeInt(mWidth);
            out.writeInt(mHeight);
            if (mTransformation != null) {
                float[] values = new float[9];
                mTransformation.getValues(values);
                out.writeFloatArray(values);
            } else {
                out.writeFloatArray(null);
            }
            out.writeFloat(mElevation);
            out.writeFloat(mAlpha);
            // AOSP: a sanitized autofill request has no checked state.
            out.writeInt(sensitive ? mFlags & ~FLAGS_CHECKED : mFlags);
            out.writeInt(mVisibility);
            out.writeString(mClassName);
            out.writeCharSequence(mContentDescription);
            out.writeCharSequence(sensitive ? null : mText);
            out.writeInt(mTextSelectionStart);
            out.writeInt(mTextSelectionEnd);
            out.writeFloat(mTextSize);
            out.writeInt(mTextColor);
            out.writeInt(mTextBackgroundColor);
            out.writeInt(mTextStyle);
            out.writeIntArray(sensitive ? null : mLineCharOffsets);
            out.writeIntArray(sensitive ? null : mLineBaselines);
            out.writeString(mHint);
            out.writeString(mWebScheme);
            out.writeString(mWebDomain);
            out.writeBundle(mExtras);
            out.writeString(mLocaleList != null ? mLocaleList.toLanguageTags() : null);
            out.writeInt(mInputType);
            if (mHtmlInfo != null) {
                out.writeInt(1);
                out.writeString(mHtmlInfo.getTag());
                List<Pair<String, String>> attrs = mHtmlInfo.getAttributes();
                int n = attrs != null ? attrs.size() : 0;
                out.writeInt(n);
                for (int i = 0; i < n; i++) {
                    out.writeString(attrs.get(i).first);
                    out.writeString(attrs.get(i).second);
                }
            } else {
                out.writeInt(0);
            }
            out.writeInt(mChildCount);
            for (int i = 0; i < mChildCount; i++) {
                mChildren[i].write(out, sanitize);
            }
        }

        private static ViewNode read(Parcel in) {
            ViewNode n = new ViewNode();
            n.mId = in.readInt();
            n.mIdPackage = in.readString();
            n.mIdType = in.readString();
            n.mIdEntry = in.readString();
            n.mAutofillId = in.readTypedObject(AutofillId.CREATOR);
            n.mAutofillType = in.readInt();
            n.mAutofillHints = in.createStringArray();
            n.mAutofillValue = in.readTypedObject(AutofillValue.CREATOR);
            n.mAutofillOptions = in.readCharSequenceArray();
            n.mSanitized = in.readBoolean();
            n.mImportantForAutofill = in.readInt();
            n.mMinEms = in.readInt();
            n.mMaxEms = in.readInt();
            n.mMaxLength = in.readInt();
            n.mTextIdEntry = in.readString();
            n.mHintIdEntry = in.readString();
            n.mReceiveContentMimeTypes = in.createStringArray();
            n.mX = in.readInt();
            n.mY = in.readInt();
            n.mScrollX = in.readInt();
            n.mScrollY = in.readInt();
            n.mWidth = in.readInt();
            n.mHeight = in.readInt();
            float[] matrix = in.createFloatArray();
            if (matrix != null) {
                n.mTransformation = new Matrix();
                n.mTransformation.setValues(matrix);
            }
            n.mElevation = in.readFloat();
            n.mAlpha = in.readFloat();
            n.mFlags = in.readInt();
            n.mVisibility = in.readInt();
            n.mClassName = in.readString();
            n.mContentDescription = in.readCharSequence();
            n.mText = in.readCharSequence();
            n.mTextSelectionStart = in.readInt();
            n.mTextSelectionEnd = in.readInt();
            n.mTextSize = in.readFloat();
            n.mTextColor = in.readInt();
            n.mTextBackgroundColor = in.readInt();
            n.mTextStyle = in.readInt();
            n.mLineCharOffsets = in.createIntArray();
            n.mLineBaselines = in.createIntArray();
            n.mHint = in.readString();
            n.mWebScheme = in.readString();
            n.mWebDomain = in.readString();
            n.mExtras = in.readBundle(ViewNode.class.getClassLoader());
            String locales = in.readString();
            n.mLocaleList = locales != null ? LocaleList.forLanguageTags(locales) : null;
            n.mInputType = in.readInt();
            if (in.readInt() != 0) {
                String tag = in.readString();
                int count = in.readInt();
                ArrayList<Pair<String, String>> attrs = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    attrs.add(new Pair<>(in.readString(), in.readString()));
                }
                n.mHtmlInfo = new HtmlInfoNode(tag, attrs);
            }
            n.mChildCount = in.readInt();
            n.mChildren = new ViewNode[n.mChildCount];
            for (int i = 0; i < n.mChildCount; i++) {
                n.mChildren[i] = read(in);
            }
            return n;
        }
    }

    public static class WindowNode {
        int mX;
        int mY;
        int mWidth;
        int mHeight;
        CharSequence mTitle;
        int mDisplayId;
        ViewNode mRoot;

        WindowNode() {
        }

        public int getDisplayId() {
            return mDisplayId;
        }
        public int getHeight() {
            return mHeight;
        }
        public int getLeft() {
            return mX;
        }
        public android.app.assist.AssistStructure.ViewNode getRootViewNode() {
            return mRoot;
        }
        public CharSequence getTitle() {
            return mTitle;
        }
        public int getTop() {
            return mY;
        }
        public int getWidth() {
            return mWidth;
        }
    }

    /** AOSP {@code AssistStructure.HtmlInfoNode}. */
    private static final class HtmlInfoNode extends ViewStructure.HtmlInfo {
        private final String mTag;
        private final List<Pair<String, String>> mAttributes;

        HtmlInfoNode(String tag, List<Pair<String, String>> attributes) {
            mTag = tag;
            mAttributes = attributes;
        }

        @Override
        public String getTag() {
            return mTag;
        }

        @Override
        public List<Pair<String, String>> getAttributes() {
            return mAttributes;
        }

        static final class Builder extends ViewStructure.HtmlInfo.Builder {
            private final String mTag;
            private final ArrayList<Pair<String, String>> mAttributes = new ArrayList<>();

            Builder(String tag) {
                mTag = tag;
            }

            @Override
            public Builder addAttribute(String name, String value) {
                mAttributes.add(new Pair<>(name, value));
                return this;
            }

            @Override
            public HtmlInfoNode build() {
                return new HtmlInfoNode(mTag, mAttributes);
            }
        }
    }

    /** AOSP {@code AssistStructure.ViewNodeBuilder}: fills one {@link ViewNode}. */
    static final class ViewNodeBuilder extends ViewStructure {
        final AssistStructure mAssist;
        final ViewNode mNode;

        ViewNodeBuilder(AssistStructure assist, ViewNode node) {
            mAssist = assist;
            mNode = node;
        }

        @Override
        public void setId(int id, String packageName, String typeName, String entryName) {
            mNode.mId = id;
            mNode.mIdPackage = packageName;
            mNode.mIdType = typeName;
            mNode.mIdEntry = entryName;
        }

        @Override
        public void setDimens(int left, int top, int scrollX, int scrollY, int width,
                int height) {
            mNode.mX = left;
            mNode.mY = top;
            mNode.mScrollX = scrollX;
            mNode.mScrollY = scrollY;
            mNode.mWidth = width;
            mNode.mHeight = height;
        }

        @Override
        public void setTransformation(Matrix matrix) {
            mNode.mTransformation = matrix == null || matrix.isIdentity() ? null
                    : new Matrix(matrix);
        }

        @Override
        public void setElevation(float elevation) {
            mNode.mElevation = elevation;
        }

        @Override
        public void setAlpha(float alpha) {
            mNode.mAlpha = alpha;
        }

        @Override
        public void setVisibility(int visibility) {
            mNode.mVisibility = visibility;
        }

        private void flag(int flag, boolean on) {
            mNode.mFlags = on ? mNode.mFlags | flag : mNode.mFlags & ~flag;
        }

        @Override
        public void setEnabled(boolean state) {
            flag(ViewNode.FLAGS_DISABLED, !state);
        }

        @Override
        public void setClickable(boolean state) {
            flag(ViewNode.FLAGS_CLICKABLE, state);
        }

        @Override
        public void setLongClickable(boolean state) {
            flag(ViewNode.FLAGS_LONG_CLICKABLE, state);
        }

        @Override
        public void setContextClickable(boolean state) {
            flag(ViewNode.FLAGS_CONTEXT_CLICKABLE, state);
        }

        @Override
        public void setFocusable(boolean state) {
            flag(ViewNode.FLAGS_FOCUSABLE, state);
        }

        @Override
        public void setFocused(boolean state) {
            flag(ViewNode.FLAGS_FOCUSED, state);
        }

        @Override
        public void setAccessibilityFocused(boolean state) {
            flag(ViewNode.FLAGS_ACCESSIBILITY_FOCUSED, state);
        }

        @Override
        public void setCheckable(boolean state) {
            flag(ViewNode.FLAGS_CHECKABLE, state);
        }

        @Override
        public void setChecked(boolean state) {
            flag(ViewNode.FLAGS_CHECKED, state);
        }

        @Override
        public void setSelected(boolean state) {
            flag(ViewNode.FLAGS_SELECTED, state);
        }

        @Override
        public void setActivated(boolean state) {
            flag(ViewNode.FLAGS_ACTIVATED, state);
        }

        @Override
        public void setOpaque(boolean opaque) {
            flag(ViewNode.FLAGS_OPAQUE, opaque);
        }

        @Override
        public void setClassName(String className) {
            mNode.mClassName = className;
        }

        @Override
        public void setContentDescription(CharSequence contentDescription) {
            mNode.mContentDescription = contentDescription;
        }

        @Override
        public void setText(CharSequence text) {
            mNode.mText = text != null ? text.toString() : null;
            mNode.mTextSelectionStart = mNode.mTextSelectionEnd = -1;
        }

        @Override
        public void setText(CharSequence text, int selectionStart, int selectionEnd) {
            mNode.mText = text != null ? text.toString() : null;
            mNode.mTextSelectionStart = selectionStart;
            mNode.mTextSelectionEnd = selectionEnd;
        }

        @Override
        public void setTextStyle(float size, int fgColor, int bgColor, int style) {
            mNode.mTextSize = size;
            mNode.mTextColor = fgColor;
            mNode.mTextBackgroundColor = bgColor;
            mNode.mTextStyle = style;
        }

        @Override
        public void setTextLines(int[] charOffsets, int[] baselines) {
            mNode.mLineCharOffsets = charOffsets;
            mNode.mLineBaselines = baselines;
        }

        @Override
        public void setTextIdEntry(String entryName) {
            mNode.mTextIdEntry = entryName;
        }

        @Override
        public void setHint(CharSequence hint) {
            mNode.mHint = hint != null ? hint.toString() : null;
        }

        @Override
        public void setHintIdEntry(String entryName) {
            mNode.mHintIdEntry = entryName;
        }

        @Override
        public CharSequence getText() {
            return mNode.mText;
        }

        @Override
        public int getTextSelectionStart() {
            return mNode.mTextSelectionStart;
        }

        @Override
        public int getTextSelectionEnd() {
            return mNode.mTextSelectionEnd;
        }

        @Override
        public CharSequence getHint() {
            return mNode.mHint;
        }

        @Override
        public Bundle getExtras() {
            if (mNode.mExtras == null) {
                mNode.mExtras = new Bundle();
            }
            return mNode.mExtras;
        }

        @Override
        public boolean hasExtras() {
            return mNode.mExtras != null;
        }

        @Override
        public void setChildCount(int num) {
            mNode.mChildren = new ViewNode[num];
            mNode.mChildCount = num;
        }

        @Override
        public int addChildCount(int num) {
            int start = mNode.mChildCount;
            ViewNode[] children = new ViewNode[start + num];
            System.arraycopy(mNode.mChildren, 0, children, 0, start);
            mNode.mChildren = children;
            mNode.mChildCount = start + num;
            return start;
        }

        @Override
        public int getChildCount() {
            return mNode.mChildCount;
        }

        @Override
        public ViewStructure newChild(int index) {
            ViewNode child = new ViewNode();
            mNode.mChildren[index] = child;
            return new ViewNodeBuilder(mAssist, child);
        }

        @Override
        public ViewStructure asyncNewChild(int index) {
            return newChild(index);
        }

        @Override
        public AutofillId getAutofillId() {
            return mNode.mAutofillId;
        }

        @Override
        public void setAutofillId(AutofillId id) {
            mNode.mAutofillId = id;
        }

        @Override
        public void setAutofillId(AutofillId parentId, int virtualId) {
            mNode.mAutofillId = new AutofillId(parentId, virtualId);
        }

        @Override
        public void setAutofillType(int type) {
            mNode.mAutofillType = type;
        }

        @Override
        public void setAutofillHints(String[] hints) {
            mNode.mAutofillHints = hints;
        }

        @Override
        public void setAutofillValue(AutofillValue value) {
            mNode.mAutofillValue = value;
        }

        @Override
        public void setAutofillOptions(CharSequence[] options) {
            mNode.mAutofillOptions = options;
        }

        @Override
        public void setImportantForAutofill(int mode) {
            mNode.mImportantForAutofill = mode;
        }

        @Override
        public void setReceiveContentMimeTypes(String[] mimeTypes) {
            mNode.mReceiveContentMimeTypes = mimeTypes;
        }

        @Override
        public void setInputType(int inputType) {
            mNode.mInputType = inputType;
        }

        @Override
        public void setDataIsSensitive(boolean sensitive) {
            mNode.mSanitized = !sensitive;
        }

        @Override
        public void setMinTextEms(int minEms) {
            mNode.mMinEms = minEms;
        }

        @Override
        public void setMaxTextEms(int maxEms) {
            mNode.mMaxEms = maxEms;
        }

        @Override
        public void setMaxTextLength(int maxLength) {
            mNode.mMaxLength = maxLength;
        }

        @Override
        public void asyncCommit() {
        }

        @Override
        public void setWebDomain(String domain) {
            if (domain == null) {
                mNode.mWebScheme = null;
                mNode.mWebDomain = null;
                return;
            }
            android.net.Uri uri = android.net.Uri.parse(domain);
            if (uri.getScheme() == null) {
                uri = android.net.Uri.parse("http://" + domain);
            }
            mNode.mWebScheme = uri.getScheme();
            mNode.mWebDomain = uri.getHost();
        }

        @Override
        public void setLocaleList(LocaleList localeList) {
            mNode.mLocaleList = localeList;
        }

        @Override
        public HtmlInfo.Builder newHtmlInfoBuilder(String tagName) {
            return new HtmlInfoNode.Builder(tagName);
        }

        @Override
        public void setHtmlInfo(HtmlInfo htmlInfo) {
            mNode.mHtmlInfo = htmlInfo;
        }
    }
}
