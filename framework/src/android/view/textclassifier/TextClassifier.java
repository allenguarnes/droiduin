/*
 * Copyright (C) 2017 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/view/textclassifier/TextClassifier.java @ android-15.0.0_r36

package android.view.textclassifier;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Interface for providing text classification related features. The default methods answer as
 * a device without a classifier does: the selection as given, an empty classification, no
 * links. Language detection and conversation actions are not implemented.
 */
public interface TextClassifier {
    public static final String EXTRA_FROM_TEXT_CLASSIFIER = "android.view.textclassifier.extra.FROM_TEXT_CLASSIFIER";
    public static final String EXTRA_TEXT_ORIGIN_PACKAGE = "android.view.textclassifier.extra.TEXT_ORIGIN_PACKAGE";
    public static final String HINT_TEXT_IS_EDITABLE = "android.text_is_editable";
    public static final String HINT_TEXT_IS_NOT_EDITABLE = "android.text_is_not_editable";
    public static final String TYPE_ADDRESS = "address";
    public static final String TYPE_DATE = "date";
    public static final String TYPE_DATE_TIME = "datetime";
    public static final String TYPE_EMAIL = "email";
    public static final String TYPE_FLIGHT_NUMBER = "flight";
    public static final String TYPE_OTHER = "other";
    public static final String TYPE_OTP = "otp";
    public static final String TYPE_PHONE = "phone";
    public static final String TYPE_UNKNOWN = "";
    public static final String TYPE_URL = "url";
    public static final String WIDGET_TYPE_CLIPBOARD = "clipboard";
    public static final String WIDGET_TYPE_CUSTOM_EDITTEXT = "customedit";
    public static final String WIDGET_TYPE_CUSTOM_TEXTVIEW = "customview";
    public static final String WIDGET_TYPE_CUSTOM_UNSELECTABLE_TEXTVIEW = "nosel-customview";
    public static final String WIDGET_TYPE_EDITTEXT = "edittext";
    public static final String WIDGET_TYPE_EDIT_WEBVIEW = "edit-webview";
    public static final String WIDGET_TYPE_NOTIFICATION = "notification";
    public static final String WIDGET_TYPE_TEXTVIEW = "textview";
    public static final String WIDGET_TYPE_UNKNOWN = "unknown";
    public static final String WIDGET_TYPE_UNSELECTABLE_TEXTVIEW = "nosel-textview";
    public static final String WIDGET_TYPE_WEBVIEW = "webview";

    /** The classifier that does nothing: what {@link TextClassificationManager} gives here. */
    public static final android.view.textclassifier.TextClassifier NO_OP = new TextClassifier() {
        @Override
        public String toString() {
            return "TextClassifier.NO_OP";
        }
    };

    public default android.view.textclassifier.TextClassification classifyText(android.view.textclassifier.TextClassification.Request p0) {
        Objects.requireNonNull(p0);
        return new TextClassification.Builder().build();
    }
    public default android.view.textclassifier.TextClassification classifyText(CharSequence p0, int p1, int p2, android.os.LocaleList p3) {
        return classifyText(new TextClassification.Request.Builder(p0, p1, p2)
                .setDefaultLocales(p3)
                .build());
    }
    public default void destroy() {
    }
    public default android.view.textclassifier.TextLanguage detectLanguage(android.view.textclassifier.TextLanguage.Request p0) {
        throw new droiduin.NotImplemented("android.view.textclassifier.TextClassifier#detectLanguage(android.view.textclassifier.TextLanguage.Request)");
    }
    public default android.view.textclassifier.TextLinks generateLinks(android.view.textclassifier.TextLinks.Request p0) {
        Objects.requireNonNull(p0);
        return new TextLinks.Builder(p0.getText().toString()).build();
    }
    public default int getMaxGenerateLinksTextLength() {
        return Integer.MAX_VALUE;
    }
    public default boolean isDestroyed() {
        return false;
    }
    public default void onSelectionEvent(android.view.textclassifier.SelectionEvent p0) {
    }
    public default void onTextClassifierEvent(android.view.textclassifier.TextClassifierEvent p0) {
    }
    public default android.view.textclassifier.ConversationActions suggestConversationActions(android.view.textclassifier.ConversationActions.Request p0) {
        throw new droiduin.NotImplemented("android.view.textclassifier.TextClassifier#suggestConversationActions(android.view.textclassifier.ConversationActions.Request)");
    }
    public default android.view.textclassifier.TextSelection suggestSelection(android.view.textclassifier.TextSelection.Request p0) {
        Objects.requireNonNull(p0);
        return new TextSelection.Builder(p0.getStartIndex(), p0.getEndIndex()).build();
    }
    public default android.view.textclassifier.TextSelection suggestSelection(CharSequence p0, int p1, int p2, android.os.LocaleList p3) {
        return suggestSelection(new TextSelection.Request.Builder(p0, p1, p2)
                .setDefaultLocales(p3)
                .build());
    }

    /** Configuration object for specifying what entity types to identify. */
    public static final class EntityConfig implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.view.textclassifier.TextClassifier.EntityConfig> CREATOR = null;

        private final List<String> mIncludedTypes;
        private final List<String> mExcludedTypes;
        private final List<String> mHints;
        private final boolean mIncludeTypesFromTextClassifier;

        EntityConfig() {
            this(Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), true);
        }

        private EntityConfig(List<String> includedEntityTypes, List<String> excludedEntityTypes,
                List<String> hints, boolean includeTypesFromTextClassifier) {
            mIncludedTypes = Objects.requireNonNull(includedEntityTypes);
            mExcludedTypes = Objects.requireNonNull(excludedEntityTypes);
            mHints = Objects.requireNonNull(hints);
            mIncludeTypesFromTextClassifier = includeTypesFromTextClassifier;
        }

        @Deprecated public static android.view.textclassifier.TextClassifier.EntityConfig create(java.util.Collection<java.lang.String> p0, java.util.Collection<java.lang.String> p1, java.util.Collection<java.lang.String> p2) {
            return new EntityConfig.Builder()
                    .setIncludedTypes(p1)
                    .setExcludedTypes(p2)
                    .setHints(p0)
                    .includeTypesFromTextClassifier(true)
                    .build();
        }
        @Deprecated public static android.view.textclassifier.TextClassifier.EntityConfig createWithExplicitEntityList(java.util.Collection<java.lang.String> p0) {
            return new EntityConfig.Builder()
                    .setIncludedTypes(p0)
                    .includeTypesFromTextClassifier(false)
                    .build();
        }
        @Deprecated public static android.view.textclassifier.TextClassifier.EntityConfig createWithHints(java.util.Collection<java.lang.String> p0) {
            return new EntityConfig.Builder()
                    .includeTypesFromTextClassifier(true)
                    .setHints(p0)
                    .build();
        }
        public int describeContents() {
            return 0;
        }
        public java.util.Collection<java.lang.String> getHints() {
            return mHints;
        }
        public java.util.Collection<java.lang.String> resolveEntityListModifications(java.util.Collection<java.lang.String> p0) {
            final Set<String> finalSet = new HashSet<>();
            if (mIncludeTypesFromTextClassifier) {
                finalSet.addAll(p0);
            }
            finalSet.addAll(mIncludedTypes);
            finalSet.removeAll(mExcludedTypes);
            return finalSet;
        }
        public boolean shouldIncludeTypesFromTextClassifier() {
            return mIncludeTypesFromTextClassifier;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            p0.writeStringList(mIncludedTypes);
            p0.writeStringList(mExcludedTypes);
            p0.writeStringList(mHints);
            p0.writeByte((byte) (mIncludeTypesFromTextClassifier ? 1 : 0));
        }

        /** Builder class to construct the {@link EntityConfig} object. */
        public static final class Builder {
            private Collection<String> mIncludedTypes;
            private Collection<String> mExcludedTypes;
            private Collection<String> mHints;
            private boolean mIncludeTypesFromTextClassifier = true;

            public Builder() {
            }
            public android.view.textclassifier.TextClassifier.EntityConfig build() {
                return new EntityConfig(
                        mIncludedTypes == null
                                ? Collections.emptyList()
                                : new ArrayList<>(mIncludedTypes),
                        mExcludedTypes == null
                                ? Collections.emptyList()
                                : new ArrayList<>(mExcludedTypes),
                        mHints == null
                                ? Collections.emptyList()
                                : Collections.unmodifiableList(new ArrayList<>(mHints)),
                        mIncludeTypesFromTextClassifier);
            }
            public android.view.textclassifier.TextClassifier.EntityConfig.Builder includeTypesFromTextClassifier(boolean p0) {
                mIncludeTypesFromTextClassifier = p0;
                return this;
            }
            public android.view.textclassifier.TextClassifier.EntityConfig.Builder setExcludedTypes(java.util.Collection<java.lang.String> p0) {
                mExcludedTypes = p0;
                return this;
            }
            public android.view.textclassifier.TextClassifier.EntityConfig.Builder setHints(java.util.Collection<java.lang.String> p0) {
                mHints = p0;
                return this;
            }
            public android.view.textclassifier.TextClassifier.EntityConfig.Builder setIncludedTypes(java.util.Collection<java.lang.String> p0) {
                mIncludedTypes = p0;
                return this;
            }
        }
    }
}
