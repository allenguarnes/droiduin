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
// Derived from AOSP frameworks/base/core/java/android/service/autofill/FillResponse.java @ android-15.0.0_r36
package android.service.autofill;

import android.content.IntentSender;
import android.os.Bundle;
import android.view.autofill.AutofillId;
import android.widget.RemoteViews;

import java.util.ArrayList;
import java.util.List;

/**
 * A service's answer to a fill request: datasets, or an authentication covering fields, a
 * save info, client state, ignored ids, a header and footer for the picker. As AOSP's
 * builder, with its checks; kept in the service's process (not parcelled).
 */
public final class FillResponse implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.service.autofill.FillResponse> CREATOR = null;
    public static final int FLAG_DELAY_FILL = 4;
    public static final int FLAG_DISABLE_ACTIVITY_ONLY = 2;
    public static final int FLAG_TRACK_CONTEXT_COMMITED = 1;

    private final ArrayList<Dataset> mDatasets;
    private final SaveInfo mSaveInfo;
    private final Bundle mClientState;
    private final RemoteViews mPresentation;
    private final RemoteViews mHeader;
    private final RemoteViews mFooter;
    private final IntentSender mAuthentication;
    private final AutofillId[] mAuthenticationIds;
    private final AutofillId[] mIgnoredIds;
    private final long mDisableDuration;
    private final int mFlags;

    private FillResponse(Builder b) {
        mDatasets = b.mDatasets;
        mSaveInfo = b.mSaveInfo;
        mClientState = b.mClientState;
        mPresentation = b.mPresentation;
        mHeader = b.mHeader;
        mFooter = b.mFooter;
        mAuthentication = b.mAuthentication;
        mAuthenticationIds = b.mAuthenticationIds;
        mIgnoredIds = b.mIgnoredIds;
        mDisableDuration = b.mDisableDuration;
        mFlags = b.mFlags;
    }

    @droiduin.Internal
    public List<Dataset> getDatasets() {
        return mDatasets != null ? mDatasets : List.of();
    }

    @droiduin.Internal
    public SaveInfo getSaveInfo() {
        return mSaveInfo;
    }

    @droiduin.Internal
    public Bundle getClientState() {
        return mClientState;
    }

    @droiduin.Internal
    public RemoteViews getPresentation() {
        return mPresentation;
    }

    @droiduin.Internal
    public RemoteViews getHeader() {
        return mHeader;
    }

    @droiduin.Internal
    public RemoteViews getFooter() {
        return mFooter;
    }

    @droiduin.Internal
    public IntentSender getAuthentication() {
        return mAuthentication;
    }

    @droiduin.Internal
    public AutofillId[] getAuthenticationIds() {
        return mAuthenticationIds;
    }

    @droiduin.Internal
    public AutofillId[] getIgnoredIds() {
        return mIgnoredIds;
    }

    @droiduin.Internal
    public long getDisableDuration() {
        return mDisableDuration;
    }

    @droiduin.Internal
    public int getFlags() {
        return mFlags;
    }

    @Override
    public String toString() {
        return "FillResponse: [datasets=" + (mDatasets != null ? mDatasets.size() : 0)
                + (mSaveInfo != null ? ", saveInfo" : "")
                + (mAuthentication != null ? ", hasAuthentication" : "") + "]";
    }

    public int describeContents() {
        return 0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.service.autofill.FillResponse#writeToParcel(android.os.Parcel,int)");
    }
    public static final class Builder {
        private ArrayList<Dataset> mDatasets;
        private SaveInfo mSaveInfo;
        private Bundle mClientState;
        private RemoteViews mPresentation;
        private RemoteViews mHeader;
        private RemoteViews mFooter;
        private IntentSender mAuthentication;
        private AutofillId[] mAuthenticationIds;
        private AutofillId[] mIgnoredIds;
        private long mDisableDuration;
        private AutofillId[] mFieldClassificationIds;
        private int mFlags;
        private boolean mDestroyed;

        public Builder() {
        }
        public android.service.autofill.FillResponse.Builder addDataset(android.service.autofill.Dataset p0) {
            throwIfDestroyed();
            throwIfDisableAutofillCalled();
            if (p0 == null) {
                return this;
            }
            if (mDatasets == null) {
                mDatasets = new ArrayList<>();
            }
            mDatasets.add(p0);
            return this;
        }
        public android.service.autofill.FillResponse build() {
            throwIfDestroyed();
            if (mAuthentication == null && mDatasets == null && mSaveInfo == null
                    && mDisableDuration == 0 && mFieldClassificationIds == null
                    && mClientState == null) {
                throw new IllegalStateException("need to provide: at least one DataSet, or a "
                        + "SaveInfo, or an authentication with a presentation, "
                        + "or a FieldsDetection, or a client state, or disable autofill");
            }
            if (mDatasets == null && (mHeader != null || mFooter != null)) {
                throw new IllegalStateException(
                        "must add at least 1 dataset when using header or footer");
            }
            mDestroyed = true;
            return new FillResponse(this);
        }
        public android.service.autofill.FillResponse.Builder disableAutofill(long p0) {
            throwIfDestroyed();
            if (p0 <= 0) {
                throw new IllegalArgumentException("duration must be greater than 0");
            }
            if (mAuthentication != null || mDatasets != null || mSaveInfo != null
                    || mFieldClassificationIds != null || mClientState != null) {
                throw new IllegalStateException("disableAutofill() must be the only method "
                        + "called");
            }
            mDisableDuration = p0;
            return this;
        }
        @Deprecated public android.service.autofill.FillResponse.Builder setAuthentication(android.view.autofill.AutofillId[] p0, android.content.IntentSender p1, android.widget.RemoteViews p2) {
            throwIfDestroyed();
            throwIfDisableAutofillCalled();
            if (mHeader != null || mFooter != null) {
                throw new IllegalStateException("Already called #setHeader() or #setFooter()");
            }
            if (p1 == null ^ p2 == null) {
                throw new IllegalArgumentException("authentication and presentation"
                        + " must be both non-null or null");
            }
            mAuthentication = p1;
            mPresentation = p2;
            mAuthenticationIds = assertValid(p0);
            return this;
        }
        @Deprecated public android.service.autofill.FillResponse.Builder setAuthentication(android.view.autofill.AutofillId[] p0, android.content.IntentSender p1, android.widget.RemoteViews p2, android.service.autofill.InlinePresentation p3) {
            return setAuthentication(p0, p1, p2);
        }
        @Deprecated public android.service.autofill.FillResponse.Builder setAuthentication(android.view.autofill.AutofillId[] p0, android.content.IntentSender p1, android.widget.RemoteViews p2, android.service.autofill.InlinePresentation p3, android.service.autofill.InlinePresentation p4) {
            return setAuthentication(p0, p1, p2);
        }
        public android.service.autofill.FillResponse.Builder setAuthentication(android.view.autofill.AutofillId[] p0, android.content.IntentSender p1, android.service.autofill.Presentations p2) {
            throwIfDestroyed();
            throwIfDisableAutofillCalled();
            if (p1 == null) {
                mAuthentication = null;
                mPresentation = null;
                mAuthenticationIds = null;
                return this;
            }
            if (p2 == null) {
                throw new NullPointerException("presentations must be non-null");
            }
            if (p2.getMenuPresentation() == null && p2.getInlinePresentation() == null
                    && p2.getDialogPresentation() == null) {
                throw new IllegalArgumentException("authentication needs a presentation");
            }
            mAuthentication = p1;
            mPresentation = p2.getMenuPresentation();
            mAuthenticationIds = assertValid(p0);
            return this;
        }
        public android.service.autofill.FillResponse.Builder setClientState(android.os.Bundle p0) {
            throwIfDestroyed();
            throwIfDisableAutofillCalled();
            mClientState = p0;
            return this;
        }
        public android.service.autofill.FillResponse.Builder setDetectedFieldClassifications(java.util.Set<android.service.assist.classification.FieldClassification> p0) {
            throwIfDestroyed();
            return this;
        }
        public android.service.autofill.FillResponse.Builder setDialogHeader(android.widget.RemoteViews p0) {
            throwIfDestroyed();
            java.util.Objects.requireNonNull(p0);
            return this;
        }
        public android.service.autofill.FillResponse.Builder setFieldClassificationIds(android.view.autofill.AutofillId... p0) {
            throwIfDestroyed();
            throwIfDisableAutofillCalled();
            mFieldClassificationIds = assertValid(p0);
            return this;
        }
        public android.service.autofill.FillResponse.Builder setFillDialogTriggerIds(android.view.autofill.AutofillId... p0) {
            throwIfDestroyed();
            return this;
        }
        public android.service.autofill.FillResponse.Builder setFlags(int p0) {
            throwIfDestroyed();
            if ((p0 & ~(FLAG_TRACK_CONTEXT_COMMITED | FLAG_DISABLE_ACTIVITY_ONLY
                    | FLAG_DELAY_FILL)) != 0) {
                throw new IllegalArgumentException("invalid flags " + p0);
            }
            mFlags = p0;
            return this;
        }
        public android.service.autofill.FillResponse.Builder setFooter(android.widget.RemoteViews p0) {
            throwIfDestroyed();
            throwIfAuthenticationCalled();
            mFooter = java.util.Objects.requireNonNull(p0);
            return this;
        }
        public android.service.autofill.FillResponse.Builder setHeader(android.widget.RemoteViews p0) {
            throwIfDestroyed();
            throwIfAuthenticationCalled();
            mHeader = java.util.Objects.requireNonNull(p0);
            return this;
        }
        public android.service.autofill.FillResponse.Builder setIconResourceId(int p0) {
            throwIfDestroyed();
            return this;
        }
        public android.service.autofill.FillResponse.Builder setIgnoredIds(android.view.autofill.AutofillId... p0) {
            throwIfDestroyed();
            mIgnoredIds = p0;
            return this;
        }
        public android.service.autofill.FillResponse.Builder setPresentationCancelIds(int[] p0) {
            throwIfDestroyed();
            return this;
        }
        public android.service.autofill.FillResponse.Builder setSaveInfo(android.service.autofill.SaveInfo p0) {
            throwIfDestroyed();
            throwIfDisableAutofillCalled();
            mSaveInfo = p0;
            return this;
        }
        public android.service.autofill.FillResponse.Builder setServiceDisplayNameResourceId(int p0) {
            throwIfDestroyed();
            return this;
        }
        public android.service.autofill.FillResponse.Builder setShowFillDialogIcon(boolean p0) {
            throwIfDestroyed();
            return this;
        }
        public android.service.autofill.FillResponse.Builder setShowSaveDialogIcon(boolean p0) {
            throwIfDestroyed();
            return this;
        }
        public android.service.autofill.FillResponse.Builder setUserData(android.service.autofill.UserData p0) {
            throwIfDestroyed();
            return this;
        }

        private static AutofillId[] assertValid(AutofillId[] ids) {
            if (ids == null || ids.length == 0) {
                throw new IllegalArgumentException("must have at least one id: " + ids);
            }
            for (AutofillId id : ids) {
                if (id == null) {
                    throw new IllegalArgumentException("ids cannot contain null");
                }
            }
            return ids;
        }

        private void throwIfDestroyed() {
            if (mDestroyed) {
                throw new IllegalStateException("Already called #build()");
            }
        }

        private void throwIfDisableAutofillCalled() {
            if (mDisableDuration > 0) {
                throw new IllegalStateException("Already called #disableAutofill()");
            }
        }

        private void throwIfAuthenticationCalled() {
            if (mAuthentication != null) {
                throw new IllegalStateException("Already called #setAuthentication()");
            }
        }
    }
}
