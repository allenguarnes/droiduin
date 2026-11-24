package android.view.inputmethod;

import android.graphics.Matrix;
import android.graphics.RectF;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Cursor and character positions an editor reports to the input method. The input method
 * manager reads the insertion marker for the desktop's text-input cursor rectangle.
 */
public final class CursorAnchorInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.CursorAnchorInfo> CREATOR =
            new android.os.Parcelable.Creator<CursorAnchorInfo>() {
        @Override
        public CursorAnchorInfo createFromParcel(android.os.Parcel in) {
            return new CursorAnchorInfo(in);
        }

        @Override
        public CursorAnchorInfo[] newArray(int size) {
            return new CursorAnchorInfo[size];
        }
    };
    public static final int FLAG_HAS_INVISIBLE_REGION = 2;
    public static final int FLAG_HAS_VISIBLE_REGION = 1;
    public static final int FLAG_IS_RTL = 4;

    private final int mSelectionStart;
    private final int mSelectionEnd;
    private final int mComposingTextStart;
    private final CharSequence mComposingText;
    private final int mInsertionMarkerFlags;
    private final float mInsertionMarkerHorizontal;
    private final float mInsertionMarkerTop;
    private final float mInsertionMarkerBaseline;
    private final float mInsertionMarkerBottom;
    /** Per character, from the composing start: left, top, right, bottom. */
    private final android.util.SparseArray<float[]> mCharacterBounds;
    private final android.util.SparseIntArray mCharacterFlags;
    private final EditorBoundsInfo mEditorBoundsInfo;
    private final TextAppearanceInfo mTextAppearanceInfo;
    private final List<RectF> mVisibleLineBounds;
    private final Matrix mMatrix;

    /** Reads what {@link #writeToParcel} wrote. */
    public CursorAnchorInfo(android.os.Parcel p0) {
        mSelectionStart = p0.readInt();
        mSelectionEnd = p0.readInt();
        mComposingTextStart = p0.readInt();
        mComposingText = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(p0);
        mInsertionMarkerFlags = p0.readInt();
        mInsertionMarkerHorizontal = p0.readFloat();
        mInsertionMarkerTop = p0.readFloat();
        mInsertionMarkerBaseline = p0.readFloat();
        mInsertionMarkerBottom = p0.readFloat();
        mCharacterBounds = new android.util.SparseArray<>();
        mCharacterFlags = new android.util.SparseIntArray();
        for (int i = p0.readInt(); i > 0; i--) {
            final int index = p0.readInt();
            mCharacterBounds.put(index, new float[] {
                    p0.readFloat(), p0.readFloat(), p0.readFloat(), p0.readFloat()});
            mCharacterFlags.put(index, p0.readInt());
        }
        mEditorBoundsInfo = p0.readTypedObject(EditorBoundsInfo.CREATOR);
        mTextAppearanceInfo = p0.readTypedObject(TextAppearanceInfo.CREATOR);
        final List<RectF> lines = new ArrayList<>();
        for (int i = p0.readInt(); i > 0; i--) {
            lines.add(new RectF(p0.readFloat(), p0.readFloat(), p0.readFloat(), p0.readFloat()));
        }
        mVisibleLineBounds = Collections.unmodifiableList(lines);
        final float[] values = new float[9];
        p0.readFloatArray(values);
        mMatrix = new Matrix();
        mMatrix.setValues(values);
    }

    private CursorAnchorInfo(Builder b) {
        mSelectionStart = b.mSelectionStart;
        mSelectionEnd = b.mSelectionEnd;
        mComposingTextStart = b.mComposingTextStart;
        mComposingText = b.mComposingText;
        mInsertionMarkerFlags = b.mInsertionMarkerFlags;
        mInsertionMarkerHorizontal = b.mInsertionMarkerHorizontal;
        mInsertionMarkerTop = b.mInsertionMarkerTop;
        mInsertionMarkerBaseline = b.mInsertionMarkerBaseline;
        mInsertionMarkerBottom = b.mInsertionMarkerBottom;
        mCharacterBounds = b.mCharacterBounds.clone();
        mCharacterFlags = b.mCharacterFlags.clone();
        mEditorBoundsInfo = b.mEditorBoundsInfo;
        mTextAppearanceInfo = b.mTextAppearanceInfo;
        mVisibleLineBounds = Collections.unmodifiableList(new ArrayList<>(b.mVisibleLineBounds));
        mMatrix = new Matrix(b.mMatrix);
    }

    public int describeContents() {
        return 0;
    }
    public RectF getCharacterBounds(int index) {
        float[] r = mCharacterBounds.get(index);
        return r != null ? new RectF(r[0], r[1], r[2], r[3]) : null;
    }
    public int getCharacterBoundsFlags(int index) {
        return mCharacterFlags.get(index, 0);
    }
    public CharSequence getComposingText() {
        return mComposingText;
    }
    public int getComposingTextStart() {
        return mComposingTextStart;
    }
    public EditorBoundsInfo getEditorBoundsInfo() {
        return mEditorBoundsInfo;
    }
    public float getInsertionMarkerBaseline() {
        return mInsertionMarkerBaseline;
    }
    public float getInsertionMarkerBottom() {
        return mInsertionMarkerBottom;
    }
    public int getInsertionMarkerFlags() {
        return mInsertionMarkerFlags;
    }
    public float getInsertionMarkerHorizontal() {
        return mInsertionMarkerHorizontal;
    }
    public float getInsertionMarkerTop() {
        return mInsertionMarkerTop;
    }
    public Matrix getMatrix() {
        return new Matrix(mMatrix);
    }
    public int getSelectionEnd() {
        return mSelectionEnd;
    }
    public int getSelectionStart() {
        return mSelectionStart;
    }
    public TextAppearanceInfo getTextAppearanceInfo() {
        return mTextAppearanceInfo;
    }
    public List<RectF> getVisibleLineBounds() {
        return mVisibleLineBounds;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(mSelectionStart);
        p0.writeInt(mSelectionEnd);
        p0.writeInt(mComposingTextStart);
        android.text.TextUtils.writeToParcel(mComposingText, p0, p1);
        p0.writeInt(mInsertionMarkerFlags);
        p0.writeFloat(mInsertionMarkerHorizontal);
        p0.writeFloat(mInsertionMarkerTop);
        p0.writeFloat(mInsertionMarkerBaseline);
        p0.writeFloat(mInsertionMarkerBottom);
        p0.writeInt(mCharacterBounds.size());
        for (int i = 0; i < mCharacterBounds.size(); i++) {
            final int index = mCharacterBounds.keyAt(i);
            final float[] r = mCharacterBounds.valueAt(i);
            p0.writeInt(index);
            p0.writeFloat(r[0]);
            p0.writeFloat(r[1]);
            p0.writeFloat(r[2]);
            p0.writeFloat(r[3]);
            p0.writeInt(mCharacterFlags.get(index, 0));
        }
        p0.writeTypedObject(mEditorBoundsInfo, p1);
        p0.writeTypedObject(mTextAppearanceInfo, p1);
        p0.writeInt(mVisibleLineBounds.size());
        for (RectF r : mVisibleLineBounds) {
            p0.writeFloat(r.left);
            p0.writeFloat(r.top);
            p0.writeFloat(r.right);
            p0.writeFloat(r.bottom);
        }
        final float[] values = new float[9];
        mMatrix.getValues(values);
        p0.writeFloatArray(values);
    }

    @Override
    public String toString() {
        return "CursorAnchorInfo{selection=" + mSelectionStart + "," + mSelectionEnd + " composing="
                + mComposingTextStart + "," + mComposingText + " marker=" + mInsertionMarkerHorizontal
                + "," + mInsertionMarkerTop + "," + mInsertionMarkerBaseline + "," + mInsertionMarkerBottom
                + "}";
    }

    public static final class Builder {
        private int mSelectionStart = -1;
        private int mSelectionEnd = -1;
        private int mComposingTextStart = -1;
        private CharSequence mComposingText;
        private int mInsertionMarkerFlags;
        private float mInsertionMarkerHorizontal = Float.NaN;
        private float mInsertionMarkerTop = Float.NaN;
        private float mInsertionMarkerBaseline = Float.NaN;
        private float mInsertionMarkerBottom = Float.NaN;
        private final android.util.SparseArray<float[]> mCharacterBounds = new android.util.SparseArray<>();
        private final android.util.SparseIntArray mCharacterFlags = new android.util.SparseIntArray();
        private EditorBoundsInfo mEditorBoundsInfo;
        private TextAppearanceInfo mTextAppearanceInfo;
        private final List<RectF> mVisibleLineBounds = new ArrayList<>();
        private final Matrix mMatrix = new Matrix();

        public Builder() {
        }
        public Builder addCharacterBounds(int index, float left, float top, float right, float bottom, int flags) {
            if (index < 0) {
                throw new IllegalArgumentException("index must not be a negative integer.");
            }
            mCharacterBounds.put(index, new float[] {left, top, right, bottom});
            mCharacterFlags.put(index, flags);
            return this;
        }
        public Builder addVisibleLineBounds(float left, float top, float right, float bottom) {
            mVisibleLineBounds.add(new RectF(left, top, right, bottom));
            return this;
        }
        public CursorAnchorInfo build() {
            return new CursorAnchorInfo(this);
        }
        public Builder clearVisibleLineBounds() {
            mVisibleLineBounds.clear();
            return this;
        }
        public void reset() {
            mSelectionStart = -1;
            mSelectionEnd = -1;
            mComposingTextStart = -1;
            mComposingText = null;
            mInsertionMarkerFlags = 0;
            mInsertionMarkerHorizontal = Float.NaN;
            mInsertionMarkerTop = Float.NaN;
            mInsertionMarkerBaseline = Float.NaN;
            mInsertionMarkerBottom = Float.NaN;
            mCharacterBounds.clear();
            mCharacterFlags.clear();
            mEditorBoundsInfo = null;
            mTextAppearanceInfo = null;
            mVisibleLineBounds.clear();
            mMatrix.reset();
        }
        public Builder setComposingText(int composingTextStart, CharSequence composingText) {
            mComposingTextStart = composingTextStart;
            mComposingText = composingText;
            return this;
        }
        public Builder setEditorBoundsInfo(EditorBoundsInfo bounds) {
            mEditorBoundsInfo = bounds;
            return this;
        }
        public Builder setInsertionMarkerLocation(float horizontal, float top, float baseline, float bottom, int flags) {
            mInsertionMarkerHorizontal = horizontal;
            mInsertionMarkerTop = top;
            mInsertionMarkerBaseline = baseline;
            mInsertionMarkerBottom = bottom;
            mInsertionMarkerFlags = flags;
            return this;
        }
        public Builder setMatrix(Matrix matrix) {
            mMatrix.set(matrix != null ? matrix : Matrix.IDENTITY_MATRIX);
            return this;
        }
        public Builder setSelectionRange(int newStart, int newEnd) {
            mSelectionStart = newStart;
            mSelectionEnd = newEnd;
            return this;
        }
        public Builder setTextAppearanceInfo(TextAppearanceInfo info) {
            mTextAppearanceInfo = info;
            return this;
        }
    }
}
