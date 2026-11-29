/*
 * Copyright (C) 2022 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/service/autofill/Field.java @ android-15.0.0_r36
package android.service.autofill;

import java.util.regex.Pattern;

/** One field of a {@link Dataset}: its value, filter and presentations. */
public final class Field {
    private final android.view.autofill.AutofillValue mValue;
    /** Whether a filter was set (a null pattern then means "never filter: hide on typing"). */
    private final boolean mFilterSet;
    private final Pattern mFilter;
    private final Presentations mPresentations;

    Field(android.view.autofill.AutofillValue value, boolean filterSet, Pattern filter,
            Presentations presentations) {
        mValue = value;
        mFilterSet = filterSet;
        mFilter = filter;
        mPresentations = presentations;
    }
    public java.util.regex.Pattern getFilter() {
        return mFilter;
    }
    public android.service.autofill.Presentations getPresentations() {
        return mPresentations;
    }
    public android.view.autofill.AutofillValue getValue() {
        return mValue;
    }

    /** Whether {@link Builder#setFilter} was called. */
    boolean filterSet() {
        return mFilterSet;
    }

    public static final class Builder {
        private android.view.autofill.AutofillValue mValue;
        private boolean mFilterSet;
        private Pattern mFilter;
        private Presentations mPresentations;
        private boolean mBuilt;

        public Builder() {
        }
        public android.service.autofill.Field build() {
            checkNotUsed();
            mBuilt = true;
            return new Field(mValue, mFilterSet, mFilter, mPresentations);
        }
        public android.service.autofill.Field.Builder setFilter(java.util.regex.Pattern p0) {
            checkNotUsed();
            mFilterSet = true;
            mFilter = p0;
            return this;
        }
        public android.service.autofill.Field.Builder setPresentations(android.service.autofill.Presentations p0) {
            checkNotUsed();
            mPresentations = java.util.Objects.requireNonNull(p0);
            return this;
        }
        public android.service.autofill.Field.Builder setValue(android.view.autofill.AutofillValue p0) {
            checkNotUsed();
            mValue = java.util.Objects.requireNonNull(p0);
            return this;
        }

        private void checkNotUsed() {
            if (mBuilt) {
                throw new IllegalStateException(
                        "This Builder should not be reused. Use a new Builder instance instead");
            }
        }
    }
}
