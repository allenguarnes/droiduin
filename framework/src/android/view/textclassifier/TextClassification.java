package android.view.textclassifier;

import android.os.Bundle;
import android.os.LocaleList;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Information for generating a widget to handle classified text: entity types with scores,
 * actions and the legacy icon/label/intent. Parceling is not implemented (there is no
 * classifier process to send it to).
 */
public final class TextClassification implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.textclassifier.TextClassification> CREATOR = null;

    private final String mText;
    private final android.graphics.drawable.Drawable mLegacyIcon;
    private final String mLegacyLabel;
    private final android.content.Intent mLegacyIntent;
    private final android.view.View.OnClickListener mLegacyOnClickListener;
    private final List<android.app.RemoteAction> mActions;
    private final EntityConfidence mEntityConfidence;
    private final String mId;
    private final Bundle mExtras;

    TextClassification() {
        this(new Builder());
    }

    private TextClassification(Builder b) {
        mText = b.mText;
        mLegacyIcon = b.mLegacyIcon;
        mLegacyLabel = b.mLegacyLabel;
        mLegacyIntent = b.mLegacyIntent;
        mLegacyOnClickListener = b.mLegacyOnClickListener;
        mActions = Collections.unmodifiableList(new ArrayList<>(b.mActions));
        mEntityConfidence = new EntityConfidence(b.mTypeScoreMap);
        mId = b.mId;
        mExtras = b.mExtras == null ? Bundle.EMPTY : b.mExtras;
    }

    public int describeContents() {
        return 0;
    }
    public java.util.List<android.app.RemoteAction> getActions() {
        return mActions;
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
    @Deprecated public android.graphics.drawable.Drawable getIcon() {
        return mLegacyIcon;
    }
    public String getId() {
        return mId;
    }
    @Deprecated public android.content.Intent getIntent() {
        return mLegacyIntent;
    }
    @Deprecated public CharSequence getLabel() {
        return mLegacyLabel;
    }
    @Deprecated public android.view.View.OnClickListener getOnClickListener() {
        return mLegacyOnClickListener;
    }
    public String getText() {
        return mText;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.view.textclassifier.TextClassification#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public String toString() {
        return String.format(Locale.US, "TextClassification {text=%s, entities=%s, actions=%s, id=%s}",
                mText, mEntityConfidence, mActions, mId);
    }

    public static final class Builder {
        private final List<android.app.RemoteAction> mActions = new ArrayList<>();
        private final Map<String, Float> mTypeScoreMap = new HashMap<>();
        private String mText;
        private android.graphics.drawable.Drawable mLegacyIcon;
        private String mLegacyLabel;
        private android.content.Intent mLegacyIntent;
        private android.view.View.OnClickListener mLegacyOnClickListener;
        private String mId;
        private Bundle mExtras;

        public Builder() {
        }
        public android.view.textclassifier.TextClassification.Builder addAction(android.app.RemoteAction p0) {
            if (p0 == null) {
                throw new IllegalArgumentException("action must not be null");
            }
            mActions.add(p0);
            return this;
        }
        public android.view.textclassifier.TextClassification build() {
            return new TextClassification(this);
        }
        public android.view.textclassifier.TextClassification.Builder setEntityType(String p0, float p1) {
            mTypeScoreMap.put(p0, p1);
            return this;
        }
        public android.view.textclassifier.TextClassification.Builder setExtras(android.os.Bundle p0) {
            mExtras = p0;
            return this;
        }
        @Deprecated public android.view.textclassifier.TextClassification.Builder setIcon(android.graphics.drawable.Drawable p0) {
            mLegacyIcon = p0;
            return this;
        }
        public android.view.textclassifier.TextClassification.Builder setId(String p0) {
            mId = p0;
            return this;
        }
        @Deprecated public android.view.textclassifier.TextClassification.Builder setIntent(android.content.Intent p0) {
            mLegacyIntent = p0;
            return this;
        }
        @Deprecated public android.view.textclassifier.TextClassification.Builder setLabel(String p0) {
            mLegacyLabel = p0;
            return this;
        }
        @Deprecated public android.view.textclassifier.TextClassification.Builder setOnClickListener(android.view.View.OnClickListener p0) {
            mLegacyOnClickListener = p0;
            return this;
        }
        public android.view.textclassifier.TextClassification.Builder setText(String p0) {
            mText = p0;
            return this;
        }
    }

    /** A request object for generating TextClassification. */
    public static final class Request implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.view.textclassifier.TextClassification.Request> CREATOR = null;

        private final CharSequence mText;
        private final int mStartIndex;
        private final int mEndIndex;
        private final LocaleList mDefaultLocales;
        private final ZonedDateTime mReferenceTime;
        private final Bundle mExtras;

        Request() {
            this(new Builder(" ", 0, 1));
        }

        private Request(Builder b) {
            mText = b.mText;
            mStartIndex = b.mStartIndex;
            mEndIndex = b.mEndIndex;
            mDefaultLocales = b.mDefaultLocales;
            mReferenceTime = b.mReferenceTime;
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
        public java.time.ZonedDateTime getReferenceTime() {
            return mReferenceTime;
        }
        public int getStartIndex() {
            return mStartIndex;
        }
        public CharSequence getText() {
            return mText;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.view.textclassifier.TextClassification.Request#writeToParcel(android.os.Parcel,int)");
        }

        public static final class Builder {
            private final CharSequence mText;
            private final int mStartIndex;
            private final int mEndIndex;
            private LocaleList mDefaultLocales;
            private ZonedDateTime mReferenceTime;
            private Bundle mExtras;

            public Builder(CharSequence p0, int p1, int p2) {
                checkArgument(p0, p1, p2);
                mText = p0;
                mStartIndex = p1;
                mEndIndex = p2;
            }
            public android.view.textclassifier.TextClassification.Request build() {
                return new Request(this);
            }
            public android.view.textclassifier.TextClassification.Request.Builder setDefaultLocales(android.os.LocaleList p0) {
                mDefaultLocales = p0;
                return this;
            }
            public android.view.textclassifier.TextClassification.Request.Builder setExtras(android.os.Bundle p0) {
                mExtras = p0;
                return this;
            }
            public android.view.textclassifier.TextClassification.Request.Builder setReferenceTime(java.time.ZonedDateTime p0) {
                mReferenceTime = p0;
                return this;
            }
        }
    }

    /** AOSP's argument check for text ranges of classification and selection requests. */
    static void checkArgument(CharSequence text, int startIndex, int endIndex) {
        if (text == null || startIndex < 0 || endIndex > text.length() || endIndex <= startIndex) {
            throw new IllegalArgumentException();
        }
    }
}
