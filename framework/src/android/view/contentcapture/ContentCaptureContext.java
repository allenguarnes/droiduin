package android.view.contentcapture;

/** What a content capture session is about: a locus id and the app's extras. */
public final class ContentCaptureContext implements android.os.Parcelable {
    private final android.content.LocusId mId;
    private final android.os.Bundle mExtras;

    ContentCaptureContext(android.content.LocusId id, android.os.Bundle extras) {
        mId = id;
        mExtras = extras;
    }

    public static ContentCaptureContext forLocusId(String id) {
        return new Builder(new android.content.LocusId(id)).build();
    }

    public android.os.Bundle getExtras() {
        return mExtras;
    }

    public android.content.LocusId getLocusId() {
        return mId;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(android.os.Parcel parcel, int flags) {
        parcel.writeParcelable(mId, flags);
        parcel.writeBundle(mExtras);
    }

    @Override
    public String toString() {
        return "Context[id=" + mId + (mExtras != null ? ", hasExtras" : "") + "]";
    }

    public static final android.os.Parcelable.Creator<ContentCaptureContext> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public ContentCaptureContext createFromParcel(android.os.Parcel parcel) {
                    android.content.LocusId id = parcel.readParcelable(
                            android.content.LocusId.class.getClassLoader(),
                            android.content.LocusId.class);
                    return new ContentCaptureContext(id, parcel.readBundle());
                }

                @Override
                public ContentCaptureContext[] newArray(int size) {
                    return new ContentCaptureContext[size];
                }
            };

    public static final class Builder {
        private final android.content.LocusId mId;
        private android.os.Bundle mExtras;
        private boolean mDestroyed;

        public Builder(android.content.LocusId id) {
            mId = java.util.Objects.requireNonNull(id);
        }

        public ContentCaptureContext build() {
            if (mDestroyed) {
                throw new IllegalStateException("Already called #build()");
            }
            mDestroyed = true;
            return new ContentCaptureContext(mId, mExtras);
        }

        public Builder setExtras(android.os.Bundle extras) {
            if (mDestroyed) {
                throw new IllegalStateException("Already called #build()");
            }
            mExtras = java.util.Objects.requireNonNull(extras);
            return this;
        }
    }
}
