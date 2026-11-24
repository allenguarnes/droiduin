package android.view.textclassifier;

import android.os.Bundle;
import android.os.LocaleList;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A suggested text selection: its range, entity types with scores and optionally a
 * classification. Parceling is not implemented.
 */
public final class TextSelection implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.textclassifier.TextSelection> CREATOR = null;

    private final int mStartIndex;
    private final int mEndIndex;
    private final EntityConfidence mEntityConfidence;
    private final String mId;
    private final TextClassification mTextClassification;
    private final Bundle mExtras;

    TextSelection() {
        this(new Builder(0, 1));
    }

    private TextSelection(Builder b) {
        mStartIndex = b.mStartIndex;
        mEndIndex = b.mEndIndex;
        mEntityConfidence = new EntityConfidence(b.mEntityConfidence);
        mId = b.mId;
        mTextClassification = b.mTextClassification;
        mExtras = b.mExtras == null ? Bundle.EMPTY : b.mExtras;
    }

    public int describeContents() {
        return 0;
    }
    public float getConfidenceScore(String p0) {
        return mEntityConfidence.getConfidenceScore(p0);
    }
    public String getEntity(int p0) {
        return mEntityConfidence.getEntity(p0);
    }
    public int getEntityCount() {
        return mEntityConfidence.getEntityCount();
    }
    public android.os.Bundle getExtras() {
        return mExtras;
    }
    public String getId() {
        return mId;
    }
    public int getSelectionEndIndex() {
        return mEndIndex;
    }
    public int getSelectionStartIndex() {
        return mStartIndex;
    }
    public android.view.textclassifier.TextClassification getTextClassification() {
        return mTextClassification;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.view.textclassifier.TextSelection#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public String toString() {
        return String.format(Locale.US,
                "TextSelection {id=%s, startIndex=%d, endIndex=%d, entities=%s}",
                mId, mStartIndex, mEndIndex, mEntityConfidence);
    }

    public static final class Builder {
        private final int mStartIndex;
        private final int mEndIndex;
        private final Map<String, Float> mEntityConfidence = new HashMap<>();
        private String mId;
        private TextClassification mTextClassification;
        private Bundle mExtras;

        public Builder(int p0, int p1) {
            if (p0 < 0 || p1 <= p0) {
                throw new IllegalArgumentException();
            }
            mStartIndex = p0;
            mEndIndex = p1;
        }
        public android.view.textclassifier.TextSelection build() {
            return new TextSelection(this);
        }
        public android.view.textclassifier.TextSelection.Builder setEntityType(String p0, float p1) {
            java.util.Objects.requireNonNull(p0);
            mEntityConfidence.put(p0, p1);
            return this;
        }
        public android.view.textclassifier.TextSelection.Builder setExtras(android.os.Bundle p0) {
            mExtras = p0;
            return this;
        }
        public android.view.textclassifier.TextSelection.Builder setId(String p0) {
            mId = p0;
            return this;
        }
        public android.view.textclassifier.TextSelection.Builder setTextClassification(android.view.textclassifier.TextClassification p0) {
            mTextClassification = p0;
            return this;
        }
    }

    /** A request object for generating TextSelection. */
    public static final class Request implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.view.textclassifier.TextSelection.Request> CREATOR = null;

        private final CharSequence mText;
        private final int mStartIndex;
        private final int mEndIndex;
        private final LocaleList mDefaultLocales;
        private final boolean mIncludeTextClassification;
        private final Bundle mExtras;

        Request() {
            this(new Builder(" ", 0, 1));
        }

        private Request(Builder b) {
            mText = b.mText;
            mStartIndex = b.mStartIndex;
            mEndIndex = b.mEndIndex;
            mDefaultLocales = b.mDefaultLocales;
            mIncludeTextClassification = b.mIncludeTextClassification;
            mExtras = b.mExtras == null ? Bundle.EMPTY : b.mExtras;
        }

        public int describeContents() {
            return 0;
        }
        /** The calling package as the system classifier would see it; null in the app. */
        public String getCallingPackageName() {
            return null;
        }
        public android.os.LocaleList getDefaultLocales() {
            return mDefaultLocales;
        }
        public int getEndIndex() {
            return mEndIndex;
        }
        public android.os.Bundle getExtras() {
            return mExtras;
        }
        public int getStartIndex() {
            return mStartIndex;
        }
        public CharSequence getText() {
            return mText;
        }
        public boolean shouldIncludeTextClassification() {
            return mIncludeTextClassification;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.view.textclassifier.TextSelection.Request#writeToParcel(android.os.Parcel,int)");
        }

        public static final class Builder {
            private final CharSequence mText;
            private final int mStartIndex;
            private final int mEndIndex;
            private LocaleList mDefaultLocales;
            private boolean mIncludeTextClassification;
            private Bundle mExtras;

            public Builder(CharSequence p0, int p1, int p2) {
                TextClassification.checkArgument(p0, p1, p2);
                mText = p0;
                mStartIndex = p1;
                mEndIndex = p2;
            }
            public android.view.textclassifier.TextSelection.Request build() {
                return new Request(this);
            }
            public android.view.textclassifier.TextSelection.Request.Builder setDefaultLocales(android.os.LocaleList p0) {
                mDefaultLocales = p0;
                return this;
            }
            public android.view.textclassifier.TextSelection.Request.Builder setExtras(android.os.Bundle p0) {
                mExtras = p0;
                return this;
            }
            public android.view.textclassifier.TextSelection.Request.Builder setIncludeTextClassification(boolean p0) {
                mIncludeTextClassification = p0;
                return this;
            }
        }
    }
}
