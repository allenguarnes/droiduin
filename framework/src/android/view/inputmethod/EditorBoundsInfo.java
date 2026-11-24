package android.view.inputmethod;

import android.graphics.RectF;

/** Editor and handwriting bounds reported with {@link CursorAnchorInfo} (value object). */
public final class EditorBoundsInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.EditorBoundsInfo> CREATOR =
            new android.os.Parcelable.Creator<EditorBoundsInfo>() {
        @Override
        public EditorBoundsInfo createFromParcel(android.os.Parcel in) {
            EditorBoundsInfo info = new EditorBoundsInfo();
            info.mEditorBounds = in.readTypedObject(RectF.CREATOR);
            info.mHandwritingBounds = in.readTypedObject(RectF.CREATOR);
            return info;
        }

        @Override
        public EditorBoundsInfo[] newArray(int size) {
            return new EditorBoundsInfo[size];
        }
    };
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
        p0.writeTypedObject(mEditorBounds, p1);
        p0.writeTypedObject(mHandwritingBounds, p1);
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
