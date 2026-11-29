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
// Derived from AOSP frameworks/base/core/java/android/service/autofill/SaveInfo.java @ android-15.0.0_r36
package android.service.autofill;

import android.content.IntentSender;
import android.view.autofill.AutofillId;

/**
 * What a service wants saved: the data type, the required and optional fields, the save
 * prompt's description and buttons, and when to save (flags, trigger id). As AOSP's builder;
 * validators, sanitizers and custom descriptions are kept but not applied.
 */
public final class SaveInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.service.autofill.SaveInfo> CREATOR = null;
    public static final int FLAG_DELAY_SAVE = 4;
    public static final int FLAG_DONT_SAVE_ON_FINISH = 2;
    public static final int FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE = 1;
    public static final int NEGATIVE_BUTTON_STYLE_CANCEL = 0;
    public static final int NEGATIVE_BUTTON_STYLE_NEVER = 2;
    public static final int NEGATIVE_BUTTON_STYLE_REJECT = 1;
    public static final int POSITIVE_BUTTON_STYLE_CONTINUE = 1;
    public static final int POSITIVE_BUTTON_STYLE_SAVE = 0;
    public static final int SAVE_DATA_TYPE_ADDRESS = 2;
    public static final int SAVE_DATA_TYPE_CREDIT_CARD = 4;
    public static final int SAVE_DATA_TYPE_DEBIT_CARD = 32;
    public static final int SAVE_DATA_TYPE_EMAIL_ADDRESS = 16;
    public static final int SAVE_DATA_TYPE_GENERIC = 0;
    public static final int SAVE_DATA_TYPE_GENERIC_CARD = 128;
    public static final int SAVE_DATA_TYPE_PASSWORD = 1;
    public static final int SAVE_DATA_TYPE_PAYMENT_CARD = 64;
    public static final int SAVE_DATA_TYPE_USERNAME = 8;

    private final int mType;
    private final AutofillId[] mRequiredIds;
    private final AutofillId[] mOptionalIds;
    private final CharSequence mDescription;
    private final int mFlags;
    private final int mNegativeButtonStyle;
    private final IntentSender mNegativeActionListener;
    private final int mPositiveButtonStyle;
    private final AutofillId mTriggerId;

    private SaveInfo(Builder b) {
        mType = b.mType;
        mRequiredIds = b.mRequiredIds;
        mOptionalIds = b.mOptionalIds;
        mDescription = b.mDescription;
        mFlags = b.mFlags;
        mNegativeButtonStyle = b.mNegativeButtonStyle;
        mNegativeActionListener = b.mNegativeActionListener;
        mPositiveButtonStyle = b.mPositiveButtonStyle;
        mTriggerId = b.mTriggerId;
    }

    @droiduin.Internal
    public int getType() {
        return mType;
    }

    @droiduin.Internal
    public AutofillId[] getRequiredIds() {
        return mRequiredIds;
    }

    @droiduin.Internal
    public AutofillId[] getOptionalIds() {
        return mOptionalIds;
    }

    @droiduin.Internal
    public CharSequence getDescription() {
        return mDescription;
    }

    @droiduin.Internal
    public int getFlags() {
        return mFlags;
    }

    @droiduin.Internal
    public int getNegativeActionStyle() {
        return mNegativeButtonStyle;
    }

    @droiduin.Internal
    public IntentSender getNegativeActionListener() {
        return mNegativeActionListener;
    }

    @droiduin.Internal
    public int getPositiveActionStyle() {
        return mPositiveButtonStyle;
    }

    @droiduin.Internal
    public AutofillId getTriggerId() {
        return mTriggerId;
    }

    @Override
    public String toString() {
        return "SaveInfo: [type=" + mType + ", requiredIds="
                + java.util.Arrays.toString(mRequiredIds) + ", optionalIds="
                + java.util.Arrays.toString(mOptionalIds) + ", flags=" + mFlags + "]";
    }

    public int describeContents() {
        return 0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.service.autofill.SaveInfo#writeToParcel(android.os.Parcel,int)");
    }
    public static final class Builder {
        private final int mType;
        private final AutofillId[] mRequiredIds;
        private AutofillId[] mOptionalIds;
        private CharSequence mDescription;
        private boolean mCustomDescription;
        private int mFlags;
        private int mNegativeButtonStyle = NEGATIVE_BUTTON_STYLE_CANCEL;
        private IntentSender mNegativeActionListener;
        private int mPositiveButtonStyle = POSITIVE_BUTTON_STYLE_SAVE;
        private AutofillId mTriggerId;
        private boolean mDestroyed;

        public Builder(int p0, android.view.autofill.AutofillId[] p1) {
            mType = p0;
            mRequiredIds = assertValid(p1);
        }
        public Builder(int p0) {
            mType = p0;
            mRequiredIds = null;
        }
        public android.service.autofill.SaveInfo.Builder addSanitizer(android.service.autofill.Sanitizer p0, android.view.autofill.AutofillId... p1) {
            throwIfDestroyed();
            java.util.Objects.requireNonNull(p0);
            assertValid(p1);
            return this;
        }
        public android.service.autofill.SaveInfo build() {
            throwIfDestroyed();
            if (mRequiredIds == null && mOptionalIds == null) {
                throw new IllegalStateException("must have at least one required or optional id");
            }
            mDestroyed = true;
            return new SaveInfo(this);
        }
        public android.service.autofill.SaveInfo.Builder setCustomDescription(android.service.autofill.CustomDescription p0) {
            throwIfDestroyed();
            if (mDescription != null) {
                throw new IllegalStateException(
                        "Can call setDescription() or setCustomDescription(), but not both");
            }
            mCustomDescription = true;
            return this;
        }
        public android.service.autofill.SaveInfo.Builder setDescription(CharSequence p0) {
            throwIfDestroyed();
            if (mCustomDescription) {
                throw new IllegalStateException(
                        "Can call setDescription() or setCustomDescription(), but not both");
            }
            mDescription = p0;
            return this;
        }
        public android.service.autofill.SaveInfo.Builder setFlags(int p0) {
            throwIfDestroyed();
            if ((p0 & ~(FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE | FLAG_DONT_SAVE_ON_FINISH
                    | FLAG_DELAY_SAVE)) != 0) {
                throw new IllegalArgumentException("invalid flags " + p0);
            }
            mFlags = p0;
            return this;
        }
        public android.service.autofill.SaveInfo.Builder setNegativeAction(int p0, android.content.IntentSender p1) {
            throwIfDestroyed();
            if (p0 < NEGATIVE_BUTTON_STYLE_CANCEL || p0 > NEGATIVE_BUTTON_STYLE_NEVER) {
                throw new IllegalArgumentException("style out of range: " + p0);
            }
            mNegativeButtonStyle = p0;
            mNegativeActionListener = p1;
            return this;
        }
        public android.service.autofill.SaveInfo.Builder setOptionalIds(android.view.autofill.AutofillId[] p0) {
            throwIfDestroyed();
            mOptionalIds = assertValid(p0);
            return this;
        }
        public android.service.autofill.SaveInfo.Builder setPositiveAction(int p0) {
            throwIfDestroyed();
            if (p0 < POSITIVE_BUTTON_STYLE_SAVE || p0 > POSITIVE_BUTTON_STYLE_CONTINUE) {
                throw new IllegalArgumentException("style out of range: " + p0);
            }
            mPositiveButtonStyle = p0;
            return this;
        }
        public android.service.autofill.SaveInfo.Builder setTriggerId(android.view.autofill.AutofillId p0) {
            throwIfDestroyed();
            mTriggerId = java.util.Objects.requireNonNull(p0);
            return this;
        }
        public android.service.autofill.SaveInfo.Builder setValidator(android.service.autofill.Validator p0) {
            throwIfDestroyed();
            java.util.Objects.requireNonNull(p0);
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
    }
}
