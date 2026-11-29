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
// Derived from AOSP frameworks/base/core/java/android/view/autofill/AutofillId.java @ android-15.0.0_r36
package android.view.autofill;

import android.os.Parcel;
import android.os.Parcelable;
import android.view.View;

import java.util.Objects;

/** A view's (or a virtual child's) autofill id, unique in the app's process. */
public final class AutofillId implements Parcelable {
    private static final int NO_SESSION = 0;

    private static final int FLAG_IS_VIRTUAL_INT = 0x1;
    private static final int FLAG_IS_VIRTUAL_LONG = 0x2;
    private static final int FLAG_HAS_SESSION = 0x4;

    private final int mViewId;
    private final int mFlags;
    private final int mVirtualIntId;
    private final long mVirtualLongId;
    private final int mSessionId;

    /** A view's id ({@code View.getAutofillViewId}). */
    @droiduin.Internal
    public AutofillId(int id) {
        this(0, id, View.NO_ID, NO_SESSION);
    }

    /** A virtual child of {@code hostId} in a content capture session (AOSP's hidden one). */
    @droiduin.Internal
    public AutofillId(AutofillId hostId, long virtualChildId, int sessionId) {
        this(FLAG_IS_VIRTUAL_LONG | FLAG_HAS_SESSION, hostId.mViewId, virtualChildId, sessionId);
    }

    /** A virtual child {@code virtualChildId} of {@code parent} (AOSP's hidden one). */
    @droiduin.Internal
    public AutofillId(AutofillId parent, int virtualChildId) {
        this(FLAG_IS_VIRTUAL_INT, parent.mViewId, virtualChildId, NO_SESSION);
    }

    private AutofillId(int flags, int parentId, long virtualChildId, int sessionId) {
        mFlags = flags;
        mViewId = parentId;
        mVirtualIntId = (flags & FLAG_IS_VIRTUAL_INT) != 0 ? (int) virtualChildId : View.NO_ID;
        mVirtualLongId = (flags & FLAG_IS_VIRTUAL_LONG) != 0 ? virtualChildId : View.NO_ID;
        mSessionId = sessionId;
    }

    public static AutofillId create(View host, int virtualId) {
        Objects.requireNonNull(host);
        return new AutofillId(FLAG_IS_VIRTUAL_INT, host.getAutofillId().mViewId, virtualId,
                NO_SESSION);
    }

    public int getViewId() {
        return mViewId;
    }

    public int getAutofillVirtualId() {
        return mVirtualIntId;
    }

    public boolean isVirtual() {
        return (mFlags & (FLAG_IS_VIRTUAL_INT | FLAG_IS_VIRTUAL_LONG)) != 0;
    }

    public boolean isInAutofillSession() {
        return (mFlags & FLAG_HAS_SESSION) != 0;
    }

    public int getSessionId() {
        return mSessionId;
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + mViewId;
        result = prime * result + mVirtualIntId;
        result = prime * result + (int) (mVirtualLongId ^ (mVirtualLongId >>> 32));
        result = prime * result + mSessionId;
        return result;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        final AutofillId other = (AutofillId) obj;
        return mViewId == other.mViewId && mVirtualIntId == other.mVirtualIntId
                && mVirtualLongId == other.mVirtualLongId && mSessionId == other.mSessionId;
    }

    @Override
    public String toString() {
        final StringBuilder builder = new StringBuilder().append(mViewId);
        if ((mFlags & FLAG_IS_VIRTUAL_INT) != 0) {
            builder.append(":i").append(mVirtualIntId);
        } else if ((mFlags & FLAG_IS_VIRTUAL_LONG) != 0) {
            builder.append(":l").append(mVirtualLongId);
        }
        if (isInAutofillSession()) {
            builder.append('@').append(mSessionId);
        }
        return builder.toString();
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeInt(mViewId);
        parcel.writeInt(mFlags);
        if (isInAutofillSession()) {
            parcel.writeInt(mSessionId);
        }
        if ((mFlags & FLAG_IS_VIRTUAL_INT) != 0) {
            parcel.writeInt(mVirtualIntId);
        } else if ((mFlags & FLAG_IS_VIRTUAL_LONG) != 0) {
            parcel.writeLong(mVirtualLongId);
        }
    }

    public static final Parcelable.Creator<AutofillId> CREATOR =
            new Parcelable.Creator<AutofillId>() {
        @Override
        public AutofillId createFromParcel(Parcel source) {
            final int viewId = source.readInt();
            final int flags = source.readInt();
            final int sessionId = (flags & FLAG_HAS_SESSION) != 0 ? source.readInt() : NO_SESSION;
            if ((flags & FLAG_IS_VIRTUAL_INT) != 0) {
                return new AutofillId(flags, viewId, source.readInt(), sessionId);
            }
            if ((flags & FLAG_IS_VIRTUAL_LONG) != 0) {
                return new AutofillId(flags, viewId, source.readLong(), sessionId);
            }
            return new AutofillId(flags, viewId, View.NO_ID, sessionId);
        }

        @Override
        public AutofillId[] newArray(int size) {
            return new AutofillId[size];
        }
    };
}
