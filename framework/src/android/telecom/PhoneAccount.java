/*
 * Copyright (C) 2014 The Android Open Source Project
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
// Derived from AOSP frameworks/base/telecomm/java/android/telecom/PhoneAccount.java @ android-15.0.0_r36
package android.telecom;

/**
 * A calling account registered with Telecom. Values only: with no Telecom service running,
 * registered accounts are not kept. Group ids and audio routes of AOSP's hidden API are not kept.
 */
public final class PhoneAccount implements android.os.Parcelable {
    public static final int CAPABILITY_ADHOC_CONFERENCE_CALLING = 16384;
    public static final int CAPABILITY_CALL_COMPOSER = 32768;
    public static final int CAPABILITY_CALL_PROVIDER = 2;
    public static final int CAPABILITY_CALL_SUBJECT = 64;
    public static final int CAPABILITY_CONNECTION_MANAGER = 1;
    public static final int CAPABILITY_PLACE_EMERGENCY_CALLS = 16;
    public static final int CAPABILITY_RTT = 4096;
    public static final int CAPABILITY_SELF_MANAGED = 2048;
    public static final int CAPABILITY_SIM_SUBSCRIPTION = 4;
    public static final int CAPABILITY_SUPPORTS_CALL_STREAMING = 524288;
    public static final int CAPABILITY_SUPPORTS_TRANSACTIONAL_OPERATIONS = 262144;
    public static final int CAPABILITY_SUPPORTS_VIDEO_CALLING = 1024;
    public static final int CAPABILITY_SUPPORTS_VOICE_CALLING_INDICATIONS = 65536;
    public static final int CAPABILITY_VIDEO_CALLING = 8;
    public static final int CAPABILITY_VIDEO_CALLING_RELIES_ON_PRESENCE = 256;
    public static final int CAPABILITY_VOICE_CALLING_AVAILABLE = 131072;
    public static final android.os.Parcelable.Creator<android.telecom.PhoneAccount> CREATOR =
            new android.os.Parcelable.Creator<android.telecom.PhoneAccount>() {
        @Override
        public PhoneAccount createFromParcel(android.os.Parcel in) {
            Builder b = new Builder(in.readParcelable(null, PhoneAccountHandle.class),
                    android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in));
            b.mAddress = in.readParcelable(null, android.net.Uri.class);
            b.mSubscriptionAddress = in.readParcelable(null, android.net.Uri.class);
            b.mCapabilities = in.readInt();
            b.mHighlightColor = in.readInt();
            b.mShortDescription = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            b.mSupportedUriSchemes.addAll(in.createStringArrayList());
            b.mIcon = in.readParcelable(null, android.graphics.drawable.Icon.class);
            b.mIsEnabled = in.readInt() == 1;
            b.mExtras = in.readBundle();
            if (in.readInt() == 1) {
                b.mSimultaneousCallingRestriction = new java.util.HashSet<>(
                        in.createTypedArrayList(PhoneAccountHandle.CREATOR));
            }
            return new PhoneAccount(b);
        }

        @Override
        public PhoneAccount[] newArray(int size) {
            return new PhoneAccount[size];
        }
    };
    public static final String EXTRA_ADD_SELF_MANAGED_CALLS_TO_INCALLSERVICE = "android.telecom.extra.ADD_SELF_MANAGED_CALLS_TO_INCALLSERVICE";
    public static final String EXTRA_ALWAYS_USE_VOIP_AUDIO_MODE = "android.telecom.extra.ALWAYS_USE_VOIP_AUDIO_MODE";
    public static final String EXTRA_CALL_SUBJECT_CHARACTER_ENCODING = "android.telecom.extra.CALL_SUBJECT_CHARACTER_ENCODING";
    public static final String EXTRA_CALL_SUBJECT_MAX_LENGTH = "android.telecom.extra.CALL_SUBJECT_MAX_LENGTH";
    public static final String EXTRA_LOG_SELF_MANAGED_CALLS = "android.telecom.extra.LOG_SELF_MANAGED_CALLS";
    public static final String EXTRA_SUPPORTS_HANDOVER_FROM = "android.telecom.extra.SUPPORTS_HANDOVER_FROM";
    public static final String EXTRA_SUPPORTS_HANDOVER_TO = "android.telecom.extra.SUPPORTS_HANDOVER_TO";
    public static final int NO_HIGHLIGHT_COLOR = 0;
    public static final int NO_RESOURCE_ID = -1;
    public static final String SCHEME_SIP = "sip";
    public static final String SCHEME_TEL = "tel";
    public static final String SCHEME_VOICEMAIL = "voicemail";
    private final PhoneAccountHandle mAccountHandle;
    private final android.net.Uri mAddress;
    private final android.net.Uri mSubscriptionAddress;
    private final int mCapabilities;
    private final int mHighlightColor;
    private final CharSequence mLabel;
    private final CharSequence mShortDescription;
    private final java.util.List<String> mSupportedUriSchemes;
    private final android.graphics.drawable.Icon mIcon;
    private final boolean mIsEnabled;
    private final android.os.Bundle mExtras;
    private final java.util.Set<PhoneAccountHandle> mSimultaneousCallingRestriction;

    private PhoneAccount(Builder b) {
        mAccountHandle = b.mAccountHandle;
        mAddress = b.mAddress;
        mSubscriptionAddress = b.mSubscriptionAddress;
        mCapabilities = b.mCapabilities;
        mHighlightColor = b.mHighlightColor;
        mLabel = b.mLabel;
        mShortDescription = b.mShortDescription;
        mSupportedUriSchemes = java.util.Collections.unmodifiableList(
                new java.util.ArrayList<>(b.mSupportedUriSchemes));
        mIcon = b.mIcon;
        mIsEnabled = b.mIsEnabled;
        mExtras = b.mExtras;
        mSimultaneousCallingRestriction = b.mSimultaneousCallingRestriction;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PhoneAccount)) {
            return false;
        }
        PhoneAccount that = (PhoneAccount) o;
        return mCapabilities == that.mCapabilities && mHighlightColor == that.mHighlightColor
                && mIsEnabled == that.mIsEnabled
                && java.util.Objects.equals(mAccountHandle, that.mAccountHandle)
                && java.util.Objects.equals(mAddress, that.mAddress)
                && java.util.Objects.equals(mSubscriptionAddress, that.mSubscriptionAddress)
                && java.util.Objects.equals(mLabel, that.mLabel)
                && java.util.Objects.equals(mShortDescription, that.mShortDescription)
                && java.util.Objects.equals(mSupportedUriSchemes, that.mSupportedUriSchemes)
                && java.util.Objects.equals(mSimultaneousCallingRestriction,
                        that.mSimultaneousCallingRestriction);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(mAccountHandle, mAddress, mSubscriptionAddress,
                mCapabilities, mHighlightColor, mLabel, mShortDescription, mSupportedUriSchemes,
                mIsEnabled, mSimultaneousCallingRestriction);
    }

    @Override
    public String toString() {
        return "[[" + (mIsEnabled ? 'X' : ' ') + "] PhoneAccount: " + mAccountHandle
                + " Capabilities: " + mCapabilities + " Schemes: " + mSupportedUriSchemes + " ]";
    }
    public static android.telecom.PhoneAccount.Builder builder(android.telecom.PhoneAccountHandle p0, CharSequence p1) {
        return new Builder(p0, p1);
    }
    public int describeContents() {
        return 0;
    }
    public android.telecom.PhoneAccountHandle getAccountHandle() {
        return mAccountHandle;
    }
    public android.net.Uri getAddress() {
        return mAddress;
    }
    public int getCapabilities() {
        return mCapabilities;
    }
    public android.os.Bundle getExtras() {
        return mExtras;
    }
    public int getHighlightColor() {
        return mHighlightColor;
    }
    public android.graphics.drawable.Icon getIcon() {
        return mIcon;
    }
    public CharSequence getLabel() {
        return mLabel;
    }
    public CharSequence getShortDescription() {
        return mShortDescription;
    }
    public java.util.Set<android.telecom.PhoneAccountHandle> getSimultaneousCallingRestriction() {
        if (mSimultaneousCallingRestriction == null) {
            throw new IllegalStateException("This method can not be called if there is no simultaneous calling restriction. See #hasSimultaneousCallingRestriction");
        }
        return mSimultaneousCallingRestriction;
    }
    public android.net.Uri getSubscriptionAddress() {
        return mSubscriptionAddress;
    }
    public java.util.List<java.lang.String> getSupportedUriSchemes() {
        return mSupportedUriSchemes;
    }
    public boolean hasCapabilities(int p0) {
        return (mCapabilities & p0) == p0;
    }
    public boolean hasSimultaneousCallingRestriction() {
        return mSimultaneousCallingRestriction != null;
    }
    public boolean isEnabled() {
        return mIsEnabled;
    }
    public boolean supportsUriScheme(String p0) {
        if (p0 == null) {
            return false;
        }
        for (String scheme : mSupportedUriSchemes) {
            if (scheme != null && scheme.equals(p0)) {
                return true;
            }
        }
        return false;
    }
    public android.telecom.PhoneAccount.Builder toBuilder() {
        return new Builder(this);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeParcelable(mAccountHandle, 0);
        android.text.TextUtils.writeToParcel(mLabel, p0, p1);
        p0.writeParcelable(mAddress, 0);
        p0.writeParcelable(mSubscriptionAddress, 0);
        p0.writeInt(mCapabilities);
        p0.writeInt(mHighlightColor);
        android.text.TextUtils.writeToParcel(mShortDescription, p0, p1);
        p0.writeStringList(mSupportedUriSchemes);
        p0.writeParcelable(mIcon, 0);
        p0.writeInt(mIsEnabled ? 1 : 0);
        p0.writeBundle(mExtras);
        p0.writeInt(mSimultaneousCallingRestriction != null ? 1 : 0);
        if (mSimultaneousCallingRestriction != null) {
            p0.writeTypedList(new java.util.ArrayList<>(mSimultaneousCallingRestriction));
        }
    }
    public static class Builder {
        private PhoneAccountHandle mAccountHandle;
        private android.net.Uri mAddress;
        private android.net.Uri mSubscriptionAddress;
        private int mCapabilities;
        private int mHighlightColor = NO_HIGHLIGHT_COLOR;
        private CharSequence mLabel;
        private CharSequence mShortDescription;
        private final java.util.List<String> mSupportedUriSchemes = new java.util.ArrayList<>();
        private android.graphics.drawable.Icon mIcon;
        private boolean mIsEnabled;
        private android.os.Bundle mExtras;
        private java.util.Set<PhoneAccountHandle> mSimultaneousCallingRestriction;

        public Builder(android.telecom.PhoneAccountHandle p0, CharSequence p1) {
            mAccountHandle = p0;
            mLabel = p1;
        }
        public Builder(android.telecom.PhoneAccount p0) {
            mAccountHandle = p0.getAccountHandle();
            mAddress = p0.getAddress();
            mSubscriptionAddress = p0.getSubscriptionAddress();
            mCapabilities = p0.getCapabilities();
            mHighlightColor = p0.getHighlightColor();
            mLabel = p0.getLabel();
            mShortDescription = p0.getShortDescription();
            mSupportedUriSchemes.addAll(p0.getSupportedUriSchemes());
            mIcon = p0.getIcon();
            mIsEnabled = p0.isEnabled();
            mExtras = p0.getExtras();
            if (p0.hasSimultaneousCallingRestriction()) {
                mSimultaneousCallingRestriction = p0.getSimultaneousCallingRestriction();
            }
        }
        public android.telecom.PhoneAccount.Builder addSupportedUriScheme(String p0) {
            if (!android.text.TextUtils.isEmpty(p0) && !mSupportedUriSchemes.contains(p0)) {
                mSupportedUriSchemes.add(p0);
            }
            return this;
        }
        public android.telecom.PhoneAccount build() {
            if (mSupportedUriSchemes.isEmpty()) {
                addSupportedUriScheme(SCHEME_TEL);
            }
            return new PhoneAccount(this);
        }
        public android.telecom.PhoneAccount.Builder clearSimultaneousCallingRestriction() {
            mSimultaneousCallingRestriction = null;
            return this;
        }
        public android.telecom.PhoneAccount.Builder setAddress(android.net.Uri p0) {
            mAddress = p0;
            return this;
        }
        public android.telecom.PhoneAccount.Builder setCapabilities(int p0) {
            mCapabilities = p0;
            return this;
        }
        public android.telecom.PhoneAccount.Builder setExtras(android.os.Bundle p0) {
            mExtras = p0;
            return this;
        }
        public android.telecom.PhoneAccount.Builder setHighlightColor(int p0) {
            mHighlightColor = p0;
            return this;
        }
        public android.telecom.PhoneAccount.Builder setIcon(android.graphics.drawable.Icon p0) {
            mIcon = p0;
            return this;
        }
        public android.telecom.PhoneAccount.Builder setShortDescription(CharSequence p0) {
            mShortDescription = p0;
            return this;
        }
        public android.telecom.PhoneAccount.Builder setSimultaneousCallingRestriction(java.util.Set<android.telecom.PhoneAccountHandle> p0) {
            java.util.Objects.requireNonNull(p0);
            mSimultaneousCallingRestriction = p0;
            return this;
        }
        public android.telecom.PhoneAccount.Builder setSubscriptionAddress(android.net.Uri p0) {
            mSubscriptionAddress = p0;
            return this;
        }
        public android.telecom.PhoneAccount.Builder setSupportedUriSchemes(java.util.List<java.lang.String> p0) {
            mSupportedUriSchemes.clear();
            if (p0 != null) {
                for (String scheme : p0) {
                    addSupportedUriScheme(scheme);
                }
            }
            return this;
        }
    }
}
