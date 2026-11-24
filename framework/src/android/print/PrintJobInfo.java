/*
 * Copyright (C) 2013 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/print/PrintJobInfo.java @ android-15.0.0_r36

package android.print;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

import java.util.Arrays;

/**
 * A snapshot of a print job's state ({@link PrintJob#getInfo}). Droiduin keeps AOSP's fields
 * an app can read; the spooler's own bookkeeping (progress, status text, cancelling) is left
 * out, and printers are the desktop's, so {@link #getPrinterId} is null.
 */
public final class PrintJobInfo implements Parcelable {
    public static final int STATE_CREATED = 1;
    public static final int STATE_QUEUED = 2;
    public static final int STATE_STARTED = 3;
    public static final int STATE_BLOCKED = 4;
    public static final int STATE_COMPLETED = 5;
    public static final int STATE_FAILED = 6;
    public static final int STATE_CANCELED = 7;

    private PrintJobId mId;
    private String mLabel;
    private PrinterId mPrinterId;
    private int mState;
    private long mCreationTime;
    private int mCopies;
    private PageRange[] mPageRanges;
    private PrintAttributes mAttributes;
    private Bundle mAdvancedOptions;

    PrintJobInfo() {
    }

    PrintJobInfo(PrintJobInfo other) {
        mId = other.mId;
        mLabel = other.mLabel;
        mPrinterId = other.mPrinterId;
        mState = other.mState;
        mCreationTime = other.mCreationTime;
        mCopies = other.mCopies;
        mPageRanges = other.mPageRanges;
        mAttributes = other.mAttributes;
        mAdvancedOptions = other.mAdvancedOptions;
    }

    private PrintJobInfo(Parcel parcel) {
        mId = parcel.readParcelable(null, PrintJobId.class);
        mLabel = parcel.readString();
        mPrinterId = parcel.readParcelable(null, PrinterId.class);
        mState = parcel.readInt();
        mCreationTime = parcel.readLong();
        mCopies = parcel.readInt();
        Parcelable[] parcelables = parcel.readParcelableArray(null, PageRange.class);
        if (parcelables != null) {
            mPageRanges = new PageRange[parcelables.length];
            for (int i = 0; i < parcelables.length; i++) {
                mPageRanges[i] = (PageRange) parcelables[i];
            }
        }
        mAttributes = parcel.readParcelable(null, PrintAttributes.class);
        mAdvancedOptions = parcel.readBundle();
    }

    public PrintJobId getId() {
        return mId;
    }

    void setId(PrintJobId id) {
        mId = id;
    }

    public String getLabel() {
        return mLabel;
    }

    void setLabel(String label) {
        mLabel = label;
    }

    public PrinterId getPrinterId() {
        return mPrinterId;
    }

    public int getState() {
        return mState;
    }

    void setState(int state) {
        mState = state;
    }

    public long getCreationTime() {
        return mCreationTime;
    }

    void setCreationTime(long creationTime) {
        if (creationTime < 0) {
            throw new IllegalArgumentException("creationTime must be non-negative.");
        }
        mCreationTime = creationTime;
    }

    public int getCopies() {
        return mCopies;
    }

    void setCopies(int copyCount) {
        if (copyCount < 1) {
            throw new IllegalArgumentException("Copies must be more than one.");
        }
        mCopies = copyCount;
    }

    public PageRange[] getPages() {
        return mPageRanges;
    }

    void setPages(PageRange[] pageRanges) {
        mPageRanges = pageRanges;
    }

    public PrintAttributes getAttributes() {
        return mAttributes;
    }

    void setAttributes(PrintAttributes attributes) {
        mAttributes = attributes;
    }

    public boolean hasAdvancedOption(String key) {
        return mAdvancedOptions != null && mAdvancedOptions.containsKey(key);
    }

    public String getAdvancedStringOption(String key) {
        if (mAdvancedOptions != null) {
            return mAdvancedOptions.getString(key);
        }
        return null;
    }

    public int getAdvancedIntOption(String key) {
        if (mAdvancedOptions != null) {
            return mAdvancedOptions.getInt(key);
        }
        return 0;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeParcelable(mId, flags);
        parcel.writeString(mLabel);
        parcel.writeParcelable(mPrinterId, flags);
        parcel.writeInt(mState);
        parcel.writeLong(mCreationTime);
        parcel.writeInt(mCopies);
        parcel.writeParcelableArray(mPageRanges, flags);
        parcel.writeParcelable(mAttributes, flags);
        parcel.writeBundle(mAdvancedOptions);
    }

    @Override
    public String toString() {
        return "PrintJobInfo{label: " + mLabel + ", id: " + mId + ", state: "
                + stateToString(mState) + ", printer: " + mPrinterId + ", creationTime: "
                + mCreationTime + ", copies: " + mCopies + ", attributes: " + mAttributes
                + ", pages: " + (mPageRanges != null ? Arrays.toString(mPageRanges) : null)
                + ", hasAdvancedOptions: " + (mAdvancedOptions != null) + "}";
    }

    static String stateToString(int state) {
        switch (state) {
            case STATE_CREATED: return "STATE_CREATED";
            case STATE_QUEUED: return "STATE_QUEUED";
            case STATE_STARTED: return "STATE_STARTED";
            case STATE_BLOCKED: return "STATE_BLOCKED";
            case STATE_FAILED: return "STATE_FAILED";
            case STATE_COMPLETED: return "STATE_COMPLETED";
            case STATE_CANCELED: return "STATE_CANCELED";
            default: return "STATE_UNKNOWN";
        }
    }

    /**
     * Builder for creating a {@link PrintJobInfo}.
     */
    public static final class Builder {
        private final PrintJobInfo mPrototype;

        public Builder(PrintJobInfo prototype) {
            mPrototype = (prototype != null)
                    ? new PrintJobInfo(prototype)
                    : new PrintJobInfo();
        }

        public void setCopies(int copies) {
            mPrototype.mCopies = copies;
        }

        public void setAttributes(PrintAttributes attributes) {
            mPrototype.mAttributes = attributes;
        }

        public void setPages(PageRange[] pages) {
            mPrototype.mPageRanges = pages;
        }

        public void putAdvancedOption(String key, String value) {
            java.util.Objects.requireNonNull(key, "key cannot be null");
            if (mPrototype.mAdvancedOptions == null) {
                mPrototype.mAdvancedOptions = new Bundle();
            }
            mPrototype.mAdvancedOptions.putString(key, value);
        }

        public void putAdvancedOption(String key, int value) {
            if (mPrototype.mAdvancedOptions == null) {
                mPrototype.mAdvancedOptions = new Bundle();
            }
            mPrototype.mAdvancedOptions.putInt(key, value);
        }

        public PrintJobInfo build() {
            return mPrototype;
        }
    }

    public static final Parcelable.Creator<PrintJobInfo> CREATOR =
            new Creator<PrintJobInfo>() {
        @Override
        public PrintJobInfo createFromParcel(Parcel parcel) {
            return new PrintJobInfo(parcel);
        }

        @Override
        public PrintJobInfo[] newArray(int size) {
            return new PrintJobInfo[size];
        }
    };
}
