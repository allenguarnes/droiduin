/*
 * Copyright (C) 2024 The Android Open Source Project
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
// Derived from AOSP frameworks/base/media/java/android/media/metrics/EditingEndedEvent.java @ android-15.0.0_r36

package android.media.metrics;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Event for an editing operation having ended. */

public final class EditingEndedEvent extends Event implements Parcelable {

    // The special value 0 is reserved for the field being unspecified in the proto.

    /** The editing operation was successful. */
    public static final int FINAL_STATE_SUCCEEDED = 1;

    /** The editing operation was canceled. */
    public static final int FINAL_STATE_CANCELED = 2;

    /** The editing operation failed due to an error. */
    public static final int FINAL_STATE_ERROR = 3;

    private final int mFinalState;

    private final float mFinalProgressPercent;

    // The special value 0 is reserved for the field being unspecified in the proto.

    /** Special value representing that no error occurred. */
    public static final int ERROR_CODE_NONE = 1;

    /** Error code for unexpected runtime errors. */
    public static final int ERROR_CODE_FAILED_RUNTIME_CHECK = 2;

    /** Error code for non-specific errors during input/output. */
    public static final int ERROR_CODE_IO_UNSPECIFIED = 3;

    /** Error code for network connection failures. */
    public static final int ERROR_CODE_IO_NETWORK_CONNECTION_FAILED = 4;

    /** Error code for network timeouts. */
    public static final int ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT = 5;

    /** Caused by an HTTP server returning an unexpected HTTP response status code. */
    public static final int ERROR_CODE_IO_BAD_HTTP_STATUS = 6;

    /** Caused by a non-existent file. */
    public static final int ERROR_CODE_IO_FILE_NOT_FOUND = 7;

    /**
     * Caused by lack of permission to perform an IO operation. For example, lack of permission to
     * access internet or external storage.
     */
    public static final int ERROR_CODE_IO_NO_PERMISSION = 8;

    /**
     * Caused by failing to load data via cleartext HTTP, when the app's network security
     * configuration does not permit it.
     */
    public static final int ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED = 9;

    /** Caused by reading data out of the data bounds. */
    public static final int ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE = 10;

    /** Caused by a decoder initialization failure. */
    public static final int ERROR_CODE_DECODER_INIT_FAILED = 11;

    /** Caused by a failure while trying to decode media samples. */
    public static final int ERROR_CODE_DECODING_FAILED = 12;

    /** Caused by trying to decode content whose format is not supported. */
    public static final int ERROR_CODE_DECODING_FORMAT_UNSUPPORTED = 13;

    /** Caused by an encoder initialization failure. */
    public static final int ERROR_CODE_ENCODER_INIT_FAILED = 14;

    /** Caused by a failure while trying to encode media samples. */
    public static final int ERROR_CODE_ENCODING_FAILED = 15;

    /** Caused by trying to encode content whose format is not supported. */
    public static final int ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED = 16;

    /** Caused by a video frame processing failure. */
    public static final int ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED = 17;

    /** Caused by an audio processing failure. */
    public static final int ERROR_CODE_AUDIO_PROCESSING_FAILED = 18;

    /** Caused by a failure while muxing media samples. */
    public static final int ERROR_CODE_MUXING_FAILED = 19;

    /** Special value for unknown {@linkplain #getTimeSinceCreatedMillis() time since creation}. */
    public static final int TIME_SINCE_CREATED_UNKNOWN = -1;

    /** Special value for unknown {@linkplain #getFinalProgressPercent() final progress}. */
    public static final int PROGRESS_PERCENT_UNKNOWN = -1;

    private final int mErrorCode;
    // Hiding field from superclass as for playback events.
    private final long mTimeSinceCreatedMillis;

    private final String mExporterName;
    private final String mMuxerName;
    private final ArrayList<MediaItemInfo> mInputMediaItemInfos;
    private final MediaItemInfo mOutputMediaItemInfo;

    /** Input video was decoded and re-encoded. */
    public static final long OPERATION_TYPE_VIDEO_TRANSCODE = 1;

    /** Input audio was decoded and re-encoded. */
    public static final long OPERATION_TYPE_AUDIO_TRANSCODE = 1L << 1;

    /** Input video was edited. */
    public static final long OPERATION_TYPE_VIDEO_EDIT = 1L << 2;

    /** Input audio was edited. */
    public static final long OPERATION_TYPE_AUDIO_EDIT = 1L << 3;

    /** Input video samples were written (muxed) directly to the output file without transcoding. */
    public static final long OPERATION_TYPE_VIDEO_TRANSMUX = 1L << 4;

    /** Input audio samples were written (muxed) directly to the output file without transcoding. */
    public static final long OPERATION_TYPE_AUDIO_TRANSMUX = 1L << 5;

    /** The editing operation was paused before it completed. */
    public static final long OPERATION_TYPE_PAUSED = 1L << 6;

    /** The editing operation resumed a previous (paused) operation. */
    public static final long OPERATION_TYPE_RESUMED = 1L << 7;

    private final long mOperationTypes;

    private EditingEndedEvent(
            int finalState,
            float finalProgressPercent,
            int errorCode,
            long timeSinceCreatedMillis,
            String exporterName,
            String muxerName,
            ArrayList<MediaItemInfo> inputMediaItemInfos,
            MediaItemInfo outputMediaItemInfo,
            long operationTypes,
            Bundle extras) {
        mFinalState = finalState;
        mFinalProgressPercent = finalProgressPercent;
        mErrorCode = errorCode;
        mTimeSinceCreatedMillis = timeSinceCreatedMillis;
        mExporterName = exporterName;
        mMuxerName = muxerName;
        mInputMediaItemInfos = inputMediaItemInfos;
        mOutputMediaItemInfo = outputMediaItemInfo;
        mOperationTypes = operationTypes;
        mMetricsBundle = extras.deepCopy();
    }

    /** Returns the state of the editing session when it ended. */
    public int getFinalState() {
        return mFinalState;
    }

    /**
     * Returns the progress of the editing operation in percent at the moment that it ended, or
     * {@link #PROGRESS_PERCENT_UNKNOWN} if unknown.
     */
    public float getFinalProgressPercent() {
        return mFinalProgressPercent;
    }

    /** Returns the error code for a {@linkplain #FINAL_STATE_ERROR failed} editing session. */
    public int getErrorCode() {
        return mErrorCode;
    }

    /**
     * Gets the elapsed time since creating of the editing session, in milliseconds, or {@link
     * #TIME_SINCE_CREATED_UNKNOWN} if unknown.
     *
     * @return The elapsed time since creating the editing session, in milliseconds, or {@link
     *     #TIME_SINCE_CREATED_UNKNOWN} if unknown.
     * @see LogSessionId
     * @see EditingSession
     */
    @Override
    public long getTimeSinceCreatedMillis() {
        return mTimeSinceCreatedMillis;
    }

    /**
     * Returns the name of the library implementing the exporting operation, for example, a Maven
     * artifact ID like "androidx.media3.media3-transformer:1.3.0-beta01", or {@code null} if
     * unknown.
     */
    public String getExporterName() {
        return mExporterName;
    }

    /**
     * Returns the name of the library implementing the media muxing operation, for example, a Maven
     * artifact ID like "androidx.media3.media3-muxer:1.3.0-beta01", or {@code null} if unknown.
     */
    public String getMuxerName() {
        return mMuxerName;
    }

    /** Gets information about the input media items, or an empty list if unspecified. */
    public List<MediaItemInfo> getInputMediaItemInfos() {
        return new ArrayList<>(mInputMediaItemInfos);
    }

    /** Gets information about the output media item, or {@code null} if unspecified. */
    public MediaItemInfo getOutputMediaItemInfo() {
        return mOutputMediaItemInfo;
    }

    /** Gets a set of flags describing the types of operations performed. */
    public long getOperationTypes() {
        return mOperationTypes;
    }

    /**
     * Gets metrics-related information that is not supported by dedicated methods.
     *
     * <p>It is intended to be used for backwards compatibility by the metrics infrastructure.
     */
    @Override
    public Bundle getMetricsBundle() {
        return mMetricsBundle;
    }

    @Override
    public String toString() {
        return "EditingEndedEvent { "
                + "finalState = "
                + mFinalState
                + ", "
                + "finalProgressPercent = "
                + mFinalProgressPercent
                + ", "
                + "errorCode = "
                + mErrorCode
                + ", "
                + "timeSinceCreatedMillis = "
                + mTimeSinceCreatedMillis
                + ", "
                + "exporterName = "
                + mExporterName
                + ", "
                + "muxerName = "
                + mMuxerName
                + ", "
                + "inputMediaItemInfos = "
                + mInputMediaItemInfos
                + ", "
                + "outputMediaItemInfo = "
                + mOutputMediaItemInfo
                + ", "
                + "operationTypes = "
                + mOperationTypes
                + " }";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        EditingEndedEvent that = (EditingEndedEvent) o;
        return mFinalState == that.mFinalState
                && mFinalProgressPercent == that.mFinalProgressPercent
                && mErrorCode == that.mErrorCode
                && Objects.equals(mInputMediaItemInfos, that.mInputMediaItemInfos)
                && Objects.equals(mOutputMediaItemInfo, that.mOutputMediaItemInfo)
                && mOperationTypes == that.mOperationTypes
                && mTimeSinceCreatedMillis == that.mTimeSinceCreatedMillis
                && Objects.equals(mExporterName, that.mExporterName)
                && Objects.equals(mMuxerName, that.mMuxerName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                mFinalState,
                mFinalProgressPercent,
                mErrorCode,
                mInputMediaItemInfos,
                mOutputMediaItemInfo,
                mOperationTypes,
                mTimeSinceCreatedMillis,
                mExporterName,
                mMuxerName);
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeInt(mFinalState);
        dest.writeFloat(mFinalProgressPercent);
        dest.writeInt(mErrorCode);
        dest.writeLong(mTimeSinceCreatedMillis);
        dest.writeString(mExporterName);
        dest.writeString(mMuxerName);
        dest.writeTypedList(mInputMediaItemInfos);
        dest.writeTypedObject(mOutputMediaItemInfo, /* parcelableFlags= */ 0);
        dest.writeLong(mOperationTypes);
        dest.writeBundle(mMetricsBundle);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    private EditingEndedEvent(Parcel in) {
        mFinalState = in.readInt();
        mFinalProgressPercent = in.readFloat();
        mErrorCode = in.readInt();
        mTimeSinceCreatedMillis = in.readLong();
        mExporterName = in.readString();
        mMuxerName = in.readString();
        mInputMediaItemInfos = new ArrayList<>();
        in.readTypedList(mInputMediaItemInfos, MediaItemInfo.CREATOR);
        mOutputMediaItemInfo = in.readTypedObject(MediaItemInfo.CREATOR);
        mOperationTypes = in.readLong();
        mMetricsBundle = in.readBundle();
    }

    public static final Creator<EditingEndedEvent> CREATOR =
            new Creator<>() {
                @Override
                public EditingEndedEvent[] newArray(int size) {
                    return new EditingEndedEvent[size];
                }

                @Override
                public EditingEndedEvent createFromParcel(Parcel in) {
                    return new EditingEndedEvent(in);
                }
            };

    /** Builder for {@link EditingEndedEvent} */
    public static final class Builder {
        private final int mFinalState;
        private final ArrayList<MediaItemInfo> mInputMediaItemInfos;
        private float mFinalProgressPercent;
        private int mErrorCode;
        private long mTimeSinceCreatedMillis;
        private String mExporterName;
        private String mMuxerName;
        private MediaItemInfo mOutputMediaItemInfo;
        private long mOperationTypes;
        private Bundle mMetricsBundle;

        /**
         * Creates a new Builder.
         *
         * @param finalState The state of the editing session when it ended.
         */
        public Builder(int finalState) {
            mFinalState = finalState;
            mFinalProgressPercent = PROGRESS_PERCENT_UNKNOWN;
            mErrorCode = ERROR_CODE_NONE;
            mTimeSinceCreatedMillis = TIME_SINCE_CREATED_UNKNOWN;
            mInputMediaItemInfos = new ArrayList<>();
            mMetricsBundle = new Bundle();
        }

        /**
         * Sets the progress of the editing operation in percent at the moment that it ended.
         *
         * @param finalProgressPercent The progress of the editing operation in percent at the
         *     moment that it ended.
         * @see #getFinalProgressPercent()
         */
        public Builder setFinalProgressPercent(
                float finalProgressPercent) {
            mFinalProgressPercent = finalProgressPercent;
            return this;
        }

        /**
         * Sets the elapsed time since creating the editing session, in milliseconds.
         *
         * @param timeSinceCreatedMillis The elapsed time since creating the editing session, in
         *     milliseconds, or {@link #TIME_SINCE_CREATED_UNKNOWN} if unknown.
         * @see #getTimeSinceCreatedMillis()
         */
        public Builder setTimeSinceCreatedMillis(
                long timeSinceCreatedMillis) {
            mTimeSinceCreatedMillis = timeSinceCreatedMillis;
            return this;
        }

        /**
         * The name of the library implementing the exporting operation. For example, a Maven
         * artifact ID like "androidx.media3.media3-transformer:1.3.0-beta01".
         *
         * @param exporterName The name of the library implementing the export operation.
         * @see #getExporterName()
         */
        public Builder setExporterName(String exporterName) {
            mExporterName = Objects.requireNonNull(exporterName);
            return this;
        }

        /**
         * The name of the library implementing the media muxing operation. For example, a Maven
         * artifact ID like "androidx.media3.media3-muxer:1.3.0-beta01".
         *
         * @param muxerName The name of the library implementing the media muxing operation.
         * @see #getMuxerName()
         */
        public Builder setMuxerName(String muxerName) {
            mMuxerName = Objects.requireNonNull(muxerName);
            return this;
        }

        /** Sets the error code for a {@linkplain #FINAL_STATE_ERROR failed} editing session. */
        public Builder setErrorCode(int value) {
            mErrorCode = value;
            return this;
        }

        /** Adds information about a media item that was input to the editing operation. */
        public Builder addInputMediaItemInfo(MediaItemInfo mediaItemInfo) {
            mInputMediaItemInfos.add(Objects.requireNonNull(mediaItemInfo));
            return this;
        }

        /** Sets information about the output media item. */
        public Builder setOutputMediaItemInfo(MediaItemInfo mediaItemInfo) {
            mOutputMediaItemInfo = Objects.requireNonNull(mediaItemInfo);
            return this;
        }

        /**
         * Adds an operation type to the set of operations performed.
         *
         * @param operationType A type of operation performed as part of this editing operation.
         */
        public Builder addOperationType(long operationType) {
            mOperationTypes |= operationType;
            return this;
        }

        /**
         * Sets metrics-related information that is not supported by dedicated methods.
         *
         * <p>Used for backwards compatibility by the metrics infrastructure.
         */
        public Builder setMetricsBundle(Bundle metricsBundle) {
            mMetricsBundle = Objects.requireNonNull(metricsBundle);
            return this;
        }

        /** Builds an instance. */
        public EditingEndedEvent build() {
            return new EditingEndedEvent(
                    mFinalState,
                    mFinalProgressPercent,
                    mErrorCode,
                    mTimeSinceCreatedMillis,
                    mExporterName,
                    mMuxerName,
                    mInputMediaItemInfos,
                    mOutputMediaItemInfo,
                    mOperationTypes,
                    mMetricsBundle);
        }
    }

}
