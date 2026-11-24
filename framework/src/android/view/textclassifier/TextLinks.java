package android.view.textclassifier;

import android.os.Bundle;
import android.os.LocaleList;
import android.text.Spannable;
import android.text.style.ClickableSpan;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Links a classifier found in a text, and their application to a Spannable as
 * {@link TextLinkSpan}s (AOSP's TextLinksParams rules: unsupported characters, a different
 * text, no links, and the ignore/replace strategies for existing ClickableSpans). Parceling is
 * not implemented.
 */
public final class TextLinks implements android.os.Parcelable {
    public static final int APPLY_STRATEGY_IGNORE = 0;
    public static final int APPLY_STRATEGY_REPLACE = 1;
    public static final android.os.Parcelable.Creator<android.view.textclassifier.TextLinks> CREATOR = null;
    public static final int STATUS_DIFFERENT_TEXT = 3;
    public static final int STATUS_LINKS_APPLIED = 0;
    public static final int STATUS_NO_LINKS_APPLIED = 2;
    public static final int STATUS_NO_LINKS_FOUND = 1;
    public static final int STATUS_UNSUPPORTED_CHARACTER = 4;

    private final String mFullText;
    private final List<TextLink> mLinks;
    private final Bundle mExtras;

    TextLinks() {
        this("", new ArrayList<>(), null);
    }

    private TextLinks(String fullText, ArrayList<TextLink> links, Bundle extras) {
        mFullText = fullText;
        mLinks = Collections.unmodifiableList(links);
        mExtras = extras == null ? Bundle.EMPTY : extras;
    }

    public int apply(android.text.Spannable p0, int p1, java.util.function.Function<android.view.textclassifier.TextLinks.TextLink, android.view.textclassifier.TextLinks.TextLinkSpan> p2) {
        Objects.requireNonNull(p0);
        if (p1 != APPLY_STRATEGY_IGNORE && p1 != APPLY_STRATEGY_REPLACE) {
            throw new IllegalArgumentException("Invalid apply strategy.");
        }
        Function<TextLink, TextLinkSpan> factory = p2 != null ? p2 : TextLinkSpan::new;
        String text = p0.toString();
        if (android.text.util.Linkify.containsUnsupportedCharacters(text)) {
            return STATUS_UNSUPPORTED_CHARACTER;
        }
        if (!text.startsWith(mFullText)) {
            return STATUS_DIFFERENT_TEXT;
        }
        if (mLinks.isEmpty()) {
            return STATUS_NO_LINKS_FOUND;
        }
        int applied = 0;
        for (TextLink link : mLinks) {
            TextLinkSpan span = factory.apply(link);
            if (span == null) {
                continue;
            }
            ClickableSpan[] existing = p0.getSpans(link.getStart(), link.getEnd(), ClickableSpan.class);
            if (existing.length > 0) {
                if (p1 != APPLY_STRATEGY_REPLACE) {
                    continue;
                }
                for (ClickableSpan s : existing) {
                    p0.removeSpan(s);
                }
            }
            p0.setSpan(span, link.getStart(), link.getEnd(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            applied++;
        }
        return applied == 0 ? STATUS_NO_LINKS_APPLIED : STATUS_LINKS_APPLIED;
    }
    public int describeContents() {
        return 0;
    }
    public android.os.Bundle getExtras() {
        return mExtras;
    }
    public java.util.Collection<android.view.textclassifier.TextLinks.TextLink> getLinks() {
        return mLinks;
    }
    public CharSequence getText() {
        return mFullText;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.view.textclassifier.TextLinks#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public String toString() {
        return String.format(Locale.US, "TextLinks{fullText=%s, links=%s}", mFullText, mLinks);
    }

    public static final class Builder {
        private final String mFullText;
        private final ArrayList<TextLink> mLinks = new ArrayList<>();
        private Bundle mExtras;

        public Builder(String p0) {
            mFullText = Objects.requireNonNull(p0);
        }
        public android.view.textclassifier.TextLinks.Builder addLink(int p0, int p1, java.util.Map<java.lang.String, java.lang.Float> p2) {
            return addLink(p0, p1, p2, Bundle.EMPTY);
        }
        public android.view.textclassifier.TextLinks.Builder addLink(int p0, int p1, java.util.Map<java.lang.String, java.lang.Float> p2, android.os.Bundle p3) {
            mLinks.add(new TextLink(p0, p1, new EntityConfidence(p2), p3));
            return this;
        }
        public android.view.textclassifier.TextLinks build() {
            return new TextLinks(mFullText, new ArrayList<>(mLinks), mExtras);
        }
        public android.view.textclassifier.TextLinks.Builder clearTextLinks() {
            mLinks.clear();
            return this;
        }
        public android.view.textclassifier.TextLinks.Builder setExtras(android.os.Bundle p0) {
            mExtras = p0;
            return this;
        }
    }

    /** A request object for generating TextLinks. */
    public static final class Request implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.view.textclassifier.TextLinks.Request> CREATOR = null;

        private final CharSequence mText;
        private final LocaleList mDefaultLocales;
        private final TextClassifier.EntityConfig mEntityConfig;
        private final ZonedDateTime mReferenceTime;
        private final Bundle mExtras;

        Request() {
            this(new Builder(""));
        }

        private Request(Builder b) {
            mText = b.mText;
            mDefaultLocales = b.mDefaultLocales;
            mEntityConfig = b.mEntityConfig != null ? b.mEntityConfig
                    : new TextClassifier.EntityConfig.Builder().build();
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
        public android.view.textclassifier.TextClassifier.EntityConfig getEntityConfig() {
            return mEntityConfig;
        }
        public android.os.Bundle getExtras() {
            return mExtras;
        }
        public java.time.ZonedDateTime getReferenceTime() {
            return mReferenceTime;
        }
        public CharSequence getText() {
            return mText;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.view.textclassifier.TextLinks.Request#writeToParcel(android.os.Parcel,int)");
        }

        public static final class Builder {
            private final CharSequence mText;
            private LocaleList mDefaultLocales;
            private TextClassifier.EntityConfig mEntityConfig;
            private ZonedDateTime mReferenceTime;
            private Bundle mExtras;

            public Builder(CharSequence p0) {
                mText = Objects.requireNonNull(p0);
            }
            public android.view.textclassifier.TextLinks.Request build() {
                return new Request(this);
            }
            public android.view.textclassifier.TextLinks.Request.Builder setDefaultLocales(android.os.LocaleList p0) {
                mDefaultLocales = p0;
                return this;
            }
            public android.view.textclassifier.TextLinks.Request.Builder setEntityConfig(android.view.textclassifier.TextClassifier.EntityConfig p0) {
                mEntityConfig = p0;
                return this;
            }
            public android.view.textclassifier.TextLinks.Request.Builder setExtras(android.os.Bundle p0) {
                mExtras = p0;
                return this;
            }
            public android.view.textclassifier.TextLinks.Request.Builder setReferenceTime(java.time.ZonedDateTime p0) {
                mReferenceTime = p0;
                return this;
            }
        }
    }

    /** A link: a text range with entity types and scores. */
    public static final class TextLink implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.view.textclassifier.TextLinks.TextLink> CREATOR = null;

        private final int mStart;
        private final int mEnd;
        private final EntityConfidence mEntityScores;
        private final Bundle mExtras;

        TextLink() {
            this(0, 1, new EntityConfidence(Map.of("", 0f)), Bundle.EMPTY);
        }

        private TextLink(int start, int end, EntityConfidence entityScores, Bundle extras) {
            Objects.requireNonNull(entityScores);
            if (entityScores.getEntityCount() == 0) {
                throw new IllegalArgumentException("Entity type scores must not be empty");
            }
            if (start >= end) {
                throw new IllegalArgumentException("Start index must be smaller than end index");
            }
            mStart = start;
            mEnd = end;
            mEntityScores = entityScores;
            mExtras = Objects.requireNonNull(extras);
        }

        public int describeContents() {
            return 0;
        }
        public float getConfidenceScore(String p0) {
            return mEntityScores.getConfidenceScore(p0);
        }
        public int getEnd() {
            return mEnd;
        }
        public String getEntity(int p0) {
            return mEntityScores.getEntity(p0);
        }
        public int getEntityCount() {
            return mEntityScores.getEntityCount();
        }
        public android.os.Bundle getExtras() {
            return mExtras;
        }
        public int getStart() {
            return mStart;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.view.textclassifier.TextLinks.TextLink#writeToParcel(android.os.Parcel,int)");
        }
        @Override
        public String toString() {
            return String.format(Locale.US, "TextLink{start=%s, end=%s, entityScores=%s}",
                    mStart, mEnd, mEntityScores);
        }
    }

    /**
     * A ClickableSpan for a TextLink. Clicking it does nothing here: AOSP hands it to the
     * TextView's smart-link action mode, which needs a classifier.
     */
    public static class TextLinkSpan extends android.text.style.ClickableSpan {
        private final TextLink mTextLink;

        public TextLinkSpan(android.view.textclassifier.TextLinks.TextLink p0) {
            mTextLink = p0;
        }
        public final android.view.textclassifier.TextLinks.TextLink getTextLink() {
            return mTextLink;
        }
        public void onClick(android.view.View p0) {
        }
    }
}
