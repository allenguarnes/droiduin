/*
 * Copyright (C) 2020 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/view/ContentInfo.java @ android-15.0.0_r36

package android.view;

import android.content.ClipData;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

import java.util.Objects;

/**
 * Content inserted into a view ({@link View#performReceiveContent}): the clip, where it came
 * from, flags and extras. The hidden input-method and drag-and-drop permission holders AOSP
 * keeps for its own sources are not carried (no such source passes URI grants here).
 */
public final class ContentInfo implements Parcelable {
    public static final int SOURCE_APP = 0;
    public static final int SOURCE_CLIPBOARD = 1;
    public static final int SOURCE_INPUT_METHOD = 2;
    public static final int SOURCE_DRAG_AND_DROP = 3;
    public static final int SOURCE_AUTOFILL = 4;
    public static final int SOURCE_PROCESS_TEXT = 5;

    public static final int FLAG_CONVERT_TO_PLAIN_TEXT = 1 << 0;

    static String sourceToString(int source) {
        switch (source) {
            case SOURCE_APP: return "SOURCE_APP";
            case SOURCE_CLIPBOARD: return "SOURCE_CLIPBOARD";
            case SOURCE_INPUT_METHOD: return "SOURCE_INPUT_METHOD";
            case SOURCE_DRAG_AND_DROP: return "SOURCE_DRAG_AND_DROP";
            case SOURCE_AUTOFILL: return "SOURCE_AUTOFILL";
            case SOURCE_PROCESS_TEXT: return "SOURCE_PROCESS_TEXT";
        }
        return String.valueOf(source);
    }

    static String flagsToString(int flags) {
        if ((flags & FLAG_CONVERT_TO_PLAIN_TEXT) != 0) {
            return "FLAG_CONVERT_TO_PLAIN_TEXT";
        }
        return String.valueOf(flags);
    }

    private final ClipData mClip;
    private final int mSource;
    private final int mFlags;
    private final Uri mLinkUri;
    private final Bundle mExtras;

    private ContentInfo(Builder b) {
        this.mClip = Objects.requireNonNull(b.mClip);
        if (b.mSource < 0 || b.mSource > SOURCE_PROCESS_TEXT) {
            throw new IllegalArgumentException(String.format("source is out of range of [%d, %d] (%s)",
                    0, SOURCE_PROCESS_TEXT, b.mSource < 0 ? "too low" : "too high"));
        }
        this.mSource = b.mSource;
        if ((b.mFlags & FLAG_CONVERT_TO_PLAIN_TEXT) != b.mFlags) {
            throw new IllegalArgumentException("Requested flags 0x"
                    + Integer.toHexString(b.mFlags) + ", but only 0x"
                    + Integer.toHexString(FLAG_CONVERT_TO_PLAIN_TEXT) + " are allowed");
        }
        this.mFlags = b.mFlags;
        this.mLinkUri = b.mLinkUri;
        this.mExtras = b.mExtras;
    }

    @Override
    public String toString() {
        return "ContentInfo{"
                + "clip=" + mClip
                + ", source=" + sourceToString(mSource)
                + ", flags=" + flagsToString(mFlags)
                + ", linkUri=" + mLinkUri
                + ", extras=" + mExtras
                + "}";
    }

    public ClipData getClip() {
        return mClip;
    }

    public int getSource() {
        return mSource;
    }

    public int getFlags() {
        return mFlags;
    }

    public Uri getLinkUri() {
        return mLinkUri;
    }

    public Bundle getExtras() {
        return mExtras;
    }

    public static final class Builder {
        private ClipData mClip;
        private int mSource;
        private int mFlags;
        private Uri mLinkUri;
        private Bundle mExtras;

        public Builder(ContentInfo other) {
            mClip = other.mClip;
            mSource = other.mSource;
            mFlags = other.mFlags;
            mLinkUri = other.mLinkUri;
            mExtras = other.mExtras;
        }

        public Builder(ClipData clip, int source) {
            mClip = clip;
            mSource = source;
        }

        public Builder setClip(ClipData clip) {
            mClip = clip;
            return this;
        }

        public Builder setSource(int source) {
            mSource = source;
            return this;
        }

        public Builder setFlags(int flags) {
            mFlags = flags;
            return this;
        }

        public Builder setLinkUri(Uri linkUri) {
            mLinkUri = linkUri;
            return this;
        }

        public Builder setExtras(Bundle extras) {
            mExtras = extras;
            return this;
        }

        public ContentInfo build() {
            return new ContentInfo(this);
        }
    }

    @Override
    public int describeContents() {
        return 0;
    }

    /** AOSP's layout; the input-method and drag permission holders are always absent. */
    @Override
    public void writeToParcel(Parcel dest, int flags) {
        mClip.writeToParcel(dest, flags);
        dest.writeInt(mSource);
        dest.writeInt(mFlags);
        Uri.writeToParcel(dest, mLinkUri);
        dest.writeBundle(mExtras);
        dest.writeInt(0); // InputContentInfo
        dest.writeInt(0); // DragAndDropPermissions
    }

    public static final Parcelable.Creator<ContentInfo> CREATOR =
            new Parcelable.Creator<ContentInfo>() {
        @Override
        public ContentInfo createFromParcel(Parcel parcel) {
            ClipData clip = ClipData.CREATOR.createFromParcel(parcel);
            int source = parcel.readInt();
            int flags = parcel.readInt();
            Uri linkUri = Uri.CREATOR.createFromParcel(parcel);
            Bundle extras = parcel.readBundle();
            if (parcel.readInt() != 0 || parcel.readInt() != 0) {
                throw new IllegalArgumentException("ContentInfo permission holders are not supported");
            }
            return new ContentInfo.Builder(clip, source)
                    .setFlags(flags)
                    .setLinkUri(linkUri)
                    .setExtras(extras)
                    .build();
        }

        @Override
        public ContentInfo[] newArray(int size) {
            return new ContentInfo[size];
        }
    };
}
