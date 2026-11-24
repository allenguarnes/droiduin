package android.hardware;

/**
 * A GPU/display synchronization fence. Buffers here are written by the CPU or finished before
 * they are handed on, so every fence is AOSP's empty one: not valid, treated as already
 * signaled, with no signal time.
 */
public final class SyncFence implements java.lang.AutoCloseable, android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.hardware.SyncFence> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public SyncFence createFromParcel(android.os.Parcel in) {
                    in.readBoolean();
                    return new SyncFence();
                }

                @Override
                public SyncFence[] newArray(int size) {
                    return new SyncFence[size];
                }
            };
    public static final long SIGNAL_TIME_INVALID = -1L;
    public static final long SIGNAL_TIME_PENDING = 9223372036854775807L;

    private SyncFence() {
    }

    public SyncFence(android.hardware.SyncFence other) {
    }

    /** AOSP's {@code SyncFence.createEmpty}. */
    static SyncFence createEmpty() {
        return new SyncFence();
    }

    /** An invalid fence counts as signaled. */
    public boolean await(java.time.Duration timeout) {
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("Timeout must be non-negative");
        }
        return true;
    }

    public boolean awaitForever() {
        return true;
    }

    public void close() {
    }

    public int describeContents() {
        return 0;
    }

    public long getSignalTime() {
        return SIGNAL_TIME_INVALID;
    }

    public boolean isValid() {
        return false;
    }

    public void writeToParcel(android.os.Parcel out, int flags) {
        out.writeBoolean(false);
    }
}
