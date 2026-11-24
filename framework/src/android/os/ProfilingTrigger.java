package android.os;

/** A system-triggered profiling request (AOSP's value class; see {@link ProfilingManager}). */
public final class ProfilingTrigger {
    public static final int TRIGGER_TYPE_ANR = 2;
    public static final int TRIGGER_TYPE_APP_FULLY_DRAWN = 1;
    public static final int TRIGGER_TYPE_NONE = 0;

    private final int mTriggerType;
    private final int mRateLimitingPeriodHours;

    private ProfilingTrigger(int triggerType, int rateLimitingPeriodHours) {
        mTriggerType = triggerType;
        mRateLimitingPeriodHours = rateLimitingPeriodHours;
    }

    public int getRateLimitingPeriodHours() {
        return mRateLimitingPeriodHours;
    }

    public int getTriggerType() {
        return mTriggerType;
    }

    public static final class Builder {
        private final int mTriggerType;
        private int mRateLimitingPeriodHours = 0;

        public Builder(int triggerType) {
            if (triggerType != TRIGGER_TYPE_APP_FULLY_DRAWN && triggerType != TRIGGER_TYPE_ANR) {
                throw new IllegalArgumentException("Invalid trigger type.");
            }
            mTriggerType = triggerType;
        }

        public android.os.ProfilingTrigger build() {
            return new ProfilingTrigger(mTriggerType, mRateLimitingPeriodHours);
        }

        public android.os.ProfilingTrigger.Builder setRateLimitingPeriodHours(int rateLimitingPeriodHours) {
            mRateLimitingPeriodHours = rateLimitingPeriodHours;
            return this;
        }
    }
}
