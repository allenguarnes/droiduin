package android.location;

import android.os.Parcel;
import android.os.Parcelable;

/**
 * How often and how precisely a location client wants updates. Same defaults and checks as
 * AOSP; only the public API.
 */
public final class LocationRequest implements Parcelable {
    public static final long PASSIVE_INTERVAL = Long.MAX_VALUE;
    public static final int QUALITY_BALANCED_POWER_ACCURACY = 102;
    public static final int QUALITY_HIGH_ACCURACY = 100;
    public static final int QUALITY_LOW_POWER = 104;

    /** Minimum update interval not set: it follows the interval. */
    private static final long IMPLICIT_MIN_UPDATE_INTERVAL = -1;

    private final int mQuality;
    private final long mIntervalMillis;
    private final long mMinUpdateIntervalMillis;
    private final long mDurationMillis;
    private final int mMaxUpdates;
    private final float mMinUpdateDistanceMeters;
    private final long mMaxUpdateDelayMillis;

    LocationRequest(int quality, long intervalMillis, long minUpdateIntervalMillis,
            long durationMillis, int maxUpdates, float minUpdateDistanceMeters,
            long maxUpdateDelayMillis) {
        mQuality = quality;
        mIntervalMillis = intervalMillis;
        mMinUpdateIntervalMillis = minUpdateIntervalMillis;
        mDurationMillis = durationMillis;
        mMaxUpdates = maxUpdates;
        mMinUpdateDistanceMeters = minUpdateDistanceMeters;
        mMaxUpdateDelayMillis = maxUpdateDelayMillis;
    }

    public int getQuality() {
        return mQuality;
    }

    public long getIntervalMillis() {
        return mIntervalMillis;
    }

    public long getMinUpdateIntervalMillis() {
        if (mMinUpdateIntervalMillis == IMPLICIT_MIN_UPDATE_INTERVAL) {
            return mIntervalMillis;
        }
        return Math.min(mMinUpdateIntervalMillis, mIntervalMillis);
    }

    public long getDurationMillis() {
        return mDurationMillis;
    }

    public int getMaxUpdates() {
        return mMaxUpdates;
    }

    public float getMinUpdateDistanceMeters() {
        return mMinUpdateDistanceMeters;
    }

    public long getMaxUpdateDelayMillis() {
        return mMaxUpdateDelayMillis;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeInt(mQuality);
        parcel.writeLong(mIntervalMillis);
        parcel.writeLong(mMinUpdateIntervalMillis);
        parcel.writeLong(mDurationMillis);
        parcel.writeInt(mMaxUpdates);
        parcel.writeFloat(mMinUpdateDistanceMeters);
        parcel.writeLong(mMaxUpdateDelayMillis);
    }

    public static final Parcelable.Creator<LocationRequest> CREATOR =
            new Parcelable.Creator<LocationRequest>() {
                @Override
                public LocationRequest createFromParcel(Parcel in) {
                    return new LocationRequest(in.readInt(), in.readLong(), in.readLong(),
                            in.readLong(), in.readInt(), in.readFloat(), in.readLong());
                }

                @Override
                public LocationRequest[] newArray(int size) {
                    return new LocationRequest[size];
                }
            };

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LocationRequest that)) return false;
        return mQuality == that.mQuality
                && mIntervalMillis == that.mIntervalMillis
                && mMinUpdateIntervalMillis == that.mMinUpdateIntervalMillis
                && mDurationMillis == that.mDurationMillis
                && mMaxUpdates == that.mMaxUpdates
                && Float.compare(mMinUpdateDistanceMeters, that.mMinUpdateDistanceMeters) == 0
                && mMaxUpdateDelayMillis == that.mMaxUpdateDelayMillis;
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(mQuality, mIntervalMillis, mMinUpdateIntervalMillis,
                mDurationMillis, mMaxUpdates, mMinUpdateDistanceMeters, mMaxUpdateDelayMillis);
    }

    @Override
    public String toString() {
        StringBuilder s = new StringBuilder("Request[");
        s.append(mIntervalMillis == PASSIVE_INTERVAL ? "PASSIVE" : "@" + mIntervalMillis + "ms");
        s.append(' ').append(switch (mQuality) {
            case QUALITY_HIGH_ACCURACY -> "HIGH_ACCURACY";
            case QUALITY_LOW_POWER -> "LOW_POWER";
            default -> "BALANCED";
        });
        if (mDurationMillis != Long.MAX_VALUE) s.append(", duration=").append(mDurationMillis);
        if (mMaxUpdates != Integer.MAX_VALUE) s.append(", maxUpdates=").append(mMaxUpdates);
        if (mMinUpdateDistanceMeters > 0) {
            s.append(", minUpdateDistance=").append(mMinUpdateDistanceMeters);
        }
        return s.append(']').toString();
    }

    public static final class Builder {
        private long mIntervalMillis;
        private int mQuality = QUALITY_BALANCED_POWER_ACCURACY;
        private long mDurationMillis = Long.MAX_VALUE;
        private int mMaxUpdates = Integer.MAX_VALUE;
        private long mMinUpdateIntervalMillis = IMPLICIT_MIN_UPDATE_INTERVAL;
        private float mMinUpdateDistanceMeters;
        private long mMaxUpdateDelayMillis;

        public Builder(long intervalMillis) {
            setIntervalMillis(intervalMillis);
        }

        public Builder(LocationRequest request) {
            mIntervalMillis = request.mIntervalMillis;
            mQuality = request.mQuality;
            mDurationMillis = request.mDurationMillis;
            mMaxUpdates = request.mMaxUpdates;
            mMinUpdateIntervalMillis = request.mMinUpdateIntervalMillis;
            mMinUpdateDistanceMeters = request.mMinUpdateDistanceMeters;
            mMaxUpdateDelayMillis = request.mMaxUpdateDelayMillis;
        }

        public Builder setIntervalMillis(long intervalMillis) {
            if (intervalMillis < 0) {
                throw new IllegalArgumentException("intervalMillis must be greater than or equal to 0");
            }
            mIntervalMillis = intervalMillis;
            return this;
        }

        public Builder setQuality(int quality) {
            if (quality != QUALITY_HIGH_ACCURACY && quality != QUALITY_BALANCED_POWER_ACCURACY
                    && quality != QUALITY_LOW_POWER) {
                throw new IllegalArgumentException("quality must be a defined QUALITY constant, not " + quality);
            }
            mQuality = quality;
            return this;
        }

        public Builder setDurationMillis(long durationMillis) {
            if (durationMillis <= 0) {
                throw new IllegalArgumentException("durationMillis must be greater than 0");
            }
            mDurationMillis = durationMillis;
            return this;
        }

        public Builder setMaxUpdates(int maxUpdates) {
            if (maxUpdates <= 0) {
                throw new IllegalArgumentException("maxUpdates must be greater than 0");
            }
            mMaxUpdates = maxUpdates;
            return this;
        }

        public Builder setMinUpdateIntervalMillis(long minUpdateIntervalMillis) {
            if (minUpdateIntervalMillis < 0) {
                throw new IllegalArgumentException("minUpdateIntervalMillis must be greater than or equal to 0");
            }
            mMinUpdateIntervalMillis = minUpdateIntervalMillis;
            return this;
        }

        public Builder clearMinUpdateIntervalMillis() {
            mMinUpdateIntervalMillis = IMPLICIT_MIN_UPDATE_INTERVAL;
            return this;
        }

        public Builder setMinUpdateDistanceMeters(float minUpdateDistanceMeters) {
            if (!(minUpdateDistanceMeters >= 0 && minUpdateDistanceMeters < Float.POSITIVE_INFINITY)) {
                throw new IllegalArgumentException("minUpdateDistanceMeters must be greater than or equal to 0");
            }
            mMinUpdateDistanceMeters = minUpdateDistanceMeters;
            return this;
        }

        public Builder setMaxUpdateDelayMillis(long maxUpdateDelayMillis) {
            if (maxUpdateDelayMillis < 0) {
                throw new IllegalArgumentException("maxUpdateDelayMillis must be greater than or equal to 0");
            }
            mMaxUpdateDelayMillis = maxUpdateDelayMillis;
            return this;
        }

        public LocationRequest build() {
            if (mIntervalMillis == PASSIVE_INTERVAL && mMinUpdateIntervalMillis != IMPLICIT_MIN_UPDATE_INTERVAL) {
                throw new IllegalStateException("passive location requests must have an implicit minimum update interval");
            }
            return new LocationRequest(mQuality, mIntervalMillis, mMinUpdateIntervalMillis,
                    mDurationMillis, mMaxUpdates, mMinUpdateDistanceMeters, mMaxUpdateDelayMillis);
        }
    }
}
