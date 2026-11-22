package android.view.inputmethod;

import android.graphics.RectF;

/** Editor and handwriting bounds reported with {@link CursorAnchorInfo} (value object). */
public final class EditorBoundsInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.EditorBoundsInfo> CREATOR = null;
    private RectF mEditorBounds;
    private RectF mHandwritingBounds;

    EditorBoundsInfo() {
    }
    public int describeContents() {
        return 0;
    }
    public RectF getEditorBounds() {
        return mEditorBounds;
    }
    public RectF getHandwritingBounds() {
        return mHandwritingBounds;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.EditorBoundsInfo#writeToParcel(android.os.Parcel,int)");
    }
    public static final class Builder {
        private RectF mEditorBounds;
        private RectF mHandwritingBounds;

        public Builder() {
        }
        public EditorBoundsInfo build() {
            EditorBoundsInfo info = new EditorBoundsInfo();
            info.mEditorBounds = mEditorBounds;
            info.mHandwritingBounds = mHandwritingBounds;
            return info;
        }
        public Builder setEditorBounds(RectF bounds) {
            mEditorBounds = bounds != null ? new RectF(bounds) : null;
            return this;
        }
        public Builder setHandwritingBounds(RectF bounds) {
            mHandwritingBounds = bounds != null ? new RectF(bounds) : null;
            return this;
        }
    }
}
