/*
 * Copyright (C) 2016 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/service/autofill/Dataset.java @ android-15.0.0_r36
package android.service.autofill;

import android.content.IntentSender;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;
import android.widget.RemoteViews;

import java.util.ArrayList;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A set of values the user can fill at once, with how it shows in the picker and, optionally,
 * the authentication (an activity of the service's) it needs first. Kept as AOSP's: parallel
 * lists per field (id, value, presentation, filter), filled in by the builder's setters. It
 * stays in the service's process (Droiduin's picker shows it there), so it is not parcelled.
 */
public final class Dataset implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.service.autofill.Dataset> CREATOR = null;

    final ArrayList<AutofillId> mFieldIds;
    final ArrayList<AutofillValue> mFieldValues;
    final ArrayList<RemoteViews> mFieldPresentations;
    final ArrayList<RemoteViews> mFieldDialogPresentations;
    /** Per field: whether a filter was set (null: none, so filtered by its value). */
    final ArrayList<Boolean> mFieldFilterSet;
    final ArrayList<Pattern> mFieldFilters;
    final ArrayList<String> mAutofillDatatypes;
    final RemoteViews mPresentation;
    final RemoteViews mDialogPresentation;
    final IntentSender mAuthentication;
    final String mId;

    private Dataset(Builder b) {
        mFieldIds = b.mFieldIds;
        mFieldValues = b.mFieldValues;
        mFieldPresentations = b.mFieldPresentations;
        mFieldDialogPresentations = b.mFieldDialogPresentations;
        mFieldFilterSet = b.mFieldFilterSet;
        mFieldFilters = b.mFieldFilters;
        mAutofillDatatypes = b.mAutofillDatatypes;
        mPresentation = b.mPresentation;
        mDialogPresentation = b.mDialogPresentation;
        mAuthentication = b.mAuthentication;
        mId = b.mId;
    }

    /** AOSP {@code @TestApi}: the fields' ids (an entry null for a field set by hint). */
    @droiduin.Internal
    public ArrayList<AutofillId> getFieldIds() {
        return mFieldIds;
    }

    @droiduin.Internal
    public ArrayList<AutofillValue> getFieldValues() {
        return mFieldValues;
    }

    /** The field's own menu presentation, else the dataset's. */
    @droiduin.Internal
    public RemoteViews getFieldPresentation(int index) {
        RemoteViews own = mFieldPresentations.get(index);
        return own != null ? own : mPresentation;
    }

    /** Whether field {@code index} had a filter set ({@link #getFilter} may be null). */
    @droiduin.Internal
    public boolean hasFilter(int index) {
        return mFieldFilterSet.get(index);
    }

    @droiduin.Internal
    public Pattern getFilter(int index) {
        return mFieldFilters.get(index);
    }

    @droiduin.Internal
    public IntentSender getAuthentication() {
        return mAuthentication;
    }

    @droiduin.Internal
    public String getId() {
        return mId;
    }

    @Override
    public String toString() {
        return "Dataset[" + (mId == null ? "noId" : "id=" + mId.length() + "_chars")
                + ", fieldIds=" + mFieldIds
                + (mAuthentication != null ? ", hasAuthentication" : "") + ']';
    }

    public int describeContents() {
        return 0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.service.autofill.Dataset#writeToParcel(android.os.Parcel,int)");
    }
    public static final class Builder {
        private final ArrayList<AutofillId> mFieldIds = new ArrayList<>();
        private final ArrayList<AutofillValue> mFieldValues = new ArrayList<>();
        private final ArrayList<RemoteViews> mFieldPresentations = new ArrayList<>();
        private final ArrayList<RemoteViews> mFieldDialogPresentations = new ArrayList<>();
        private final ArrayList<Boolean> mFieldFilterSet = new ArrayList<>();
        private final ArrayList<Pattern> mFieldFilters = new ArrayList<>();
        private final ArrayList<String> mAutofillDatatypes = new ArrayList<>();
        private RemoteViews mPresentation;
        private RemoteViews mDialogPresentation;
        private IntentSender mAuthentication;
        private String mId;
        private boolean mDestroyed;

        @Deprecated public Builder(android.widget.RemoteViews p0) {
            mPresentation = Objects.requireNonNull(p0, "presentation must be non-null");
        }
        public Builder(android.service.autofill.Presentations p0) {
            Objects.requireNonNull(p0, "presentations must be non-null");
            mPresentation = p0.getMenuPresentation();
            mDialogPresentation = p0.getDialogPresentation();
        }
        public Builder() {
        }
        public android.service.autofill.Dataset build() {
            throwIfDestroyed();
            mDestroyed = true;
            if (mFieldIds.isEmpty() && mAutofillDatatypes.isEmpty()) {
                throw new IllegalStateException("at least one of field or datatype must be set");
            }
            return new Dataset(this);
        }
        public android.service.autofill.Dataset.Builder setAuthentication(android.content.IntentSender p0) {
            throwIfDestroyed();
            mAuthentication = p0;
            return this;
        }
        public android.service.autofill.Dataset.Builder setField(android.view.autofill.AutofillId p0, android.service.autofill.Field p1) {
            throwIfDestroyed();
            if (p1 == null) {
                set(p0, null, null, false, null, null);
                return this;
            }
            Presentations presentations = p1.getPresentations();
            set(p0, p1.getValue(),
                    presentations != null ? presentations.getMenuPresentation() : null,
                    p1.filterSet(), p1.getFilter(),
                    presentations != null ? presentations.getDialogPresentation() : null);
            return this;
        }
        /**
         * A field for a type Android's own field detection finds; Droiduin has none, so the
         * field is kept but never matches a view.
         */
        public android.service.autofill.Dataset.Builder setField(String p0, android.service.autofill.Field p1) {
            throwIfDestroyed();
            Objects.requireNonNull(p0, "datatype cannot be null");
            Objects.requireNonNull(p1, "field cannot be null");
            mAutofillDatatypes.add(p0);
            return this;
        }
        public android.service.autofill.Dataset.Builder setFieldForAllHints(android.service.autofill.Field p0) {
            return setField("*", p0);
        }
        public android.service.autofill.Dataset.Builder setId(String p0) {
            throwIfDestroyed();
            mId = p0;
            return this;
        }
        @Deprecated public android.service.autofill.Dataset.Builder setInlinePresentation(android.service.autofill.InlinePresentation p0) {
            throwIfDestroyed();
            Objects.requireNonNull(p0, "inlinePresentation must be non-null");
            return this;
        }
        @Deprecated public android.service.autofill.Dataset.Builder setInlinePresentation(android.service.autofill.InlinePresentation p0, android.service.autofill.InlinePresentation p1) {
            throwIfDestroyed();
            Objects.requireNonNull(p0, "inlinePresentation must be non-null");
            Objects.requireNonNull(p1, "inlineTooltipPresentation must be non-null");
            return this;
        }
        @Deprecated public android.service.autofill.Dataset.Builder setValue(android.view.autofill.AutofillId p0, android.view.autofill.AutofillValue p1) {
            throwIfDestroyed();
            set(p0, p1, null, false, null, null);
            return this;
        }
        @Deprecated public android.service.autofill.Dataset.Builder setValue(android.view.autofill.AutofillId p0, android.view.autofill.AutofillValue p1, android.widget.RemoteViews p2) {
            throwIfDestroyed();
            set(p0, p1, Objects.requireNonNull(p2, "presentation cannot be null"), false, null,
                    null);
            return this;
        }
        @Deprecated public android.service.autofill.Dataset.Builder setValue(android.view.autofill.AutofillId p0, android.view.autofill.AutofillValue p1, java.util.regex.Pattern p2) {
            throwIfDestroyed();
            if (mPresentation == null) {
                throw new IllegalStateException("Dataset presentation not set on constructor");
            }
            set(p0, p1, null, true, p2, null);
            return this;
        }
        @Deprecated public android.service.autofill.Dataset.Builder setValue(android.view.autofill.AutofillId p0, android.view.autofill.AutofillValue p1, java.util.regex.Pattern p2, android.widget.RemoteViews p3) {
            throwIfDestroyed();
            set(p0, p1, Objects.requireNonNull(p3, "presentation cannot be null"), true, p2,
                    null);
            return this;
        }
        @Deprecated public android.service.autofill.Dataset.Builder setValue(android.view.autofill.AutofillId p0, android.view.autofill.AutofillValue p1, android.widget.RemoteViews p2, android.service.autofill.InlinePresentation p3) {
            throwIfDestroyed();
            Objects.requireNonNull(p3, "inlinePresentation cannot be null");
            set(p0, p1, Objects.requireNonNull(p2, "presentation cannot be null"), false, null,
                    null);
            return this;
        }
        @Deprecated public android.service.autofill.Dataset.Builder setValue(android.view.autofill.AutofillId p0, android.view.autofill.AutofillValue p1, android.widget.RemoteViews p2, android.service.autofill.InlinePresentation p3, android.service.autofill.InlinePresentation p4) {
            throwIfDestroyed();
            Objects.requireNonNull(p3, "inlinePresentation cannot be null");
            Objects.requireNonNull(p4, "inlineTooltipPresentation cannot be null");
            set(p0, p1, Objects.requireNonNull(p2, "presentation cannot be null"), false, null,
                    null);
            return this;
        }
        @Deprecated public android.service.autofill.Dataset.Builder setValue(android.view.autofill.AutofillId p0, android.view.autofill.AutofillValue p1, java.util.regex.Pattern p2, android.widget.RemoteViews p3, android.service.autofill.InlinePresentation p4) {
            throwIfDestroyed();
            Objects.requireNonNull(p4, "inlinePresentation cannot be null");
            set(p0, p1, Objects.requireNonNull(p3, "presentation cannot be null"), true, p2,
                    null);
            return this;
        }
        @Deprecated public android.service.autofill.Dataset.Builder setValue(android.view.autofill.AutofillId p0, android.view.autofill.AutofillValue p1, java.util.regex.Pattern p2, android.widget.RemoteViews p3, android.service.autofill.InlinePresentation p4, android.service.autofill.InlinePresentation p5) {
            throwIfDestroyed();
            Objects.requireNonNull(p4, "inlinePresentation cannot be null");
            Objects.requireNonNull(p5, "inlineTooltipPresentation cannot be null");
            set(p0, p1, Objects.requireNonNull(p3, "presentation cannot be null"), true, p2,
                    null);
            return this;
        }

        /** AOSP {@code setLifeTheUniverseAndEverything}: sets or replaces field {@code id}. */
        private void set(AutofillId id, AutofillValue value, RemoteViews presentation,
                boolean filterSet, Pattern filter, RemoteViews dialogPresentation) {
            Objects.requireNonNull(id, "id cannot be null");
            int i = mFieldIds.indexOf(id);
            if (i >= 0) {
                mFieldValues.set(i, value);
                mFieldPresentations.set(i, presentation);
                mFieldDialogPresentations.set(i, dialogPresentation);
                mFieldFilterSet.set(i, filterSet);
                mFieldFilters.set(i, filter);
                return;
            }
            mFieldIds.add(id);
            mFieldValues.add(value);
            mFieldPresentations.add(presentation);
            mFieldDialogPresentations.add(dialogPresentation);
            mFieldFilterSet.add(filterSet);
            mFieldFilters.add(filter);
        }

        private void throwIfDestroyed() {
            if (mDestroyed) {
                throw new IllegalStateException("Already called #build()");
            }
        }
    }
}
