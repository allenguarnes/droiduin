package android.os;

/**
 * StrictMode policies are built and stored (per thread for {@link ThreadPolicy}, process-wide
 * for {@link VmPolicy}) but never enforced: no violation is ever detected or reported.
 */
public final class StrictMode {
    private static final ThreadLocal<ThreadPolicy> sThreadPolicy =
            ThreadLocal.withInitial(() -> ThreadPolicy.LAX);
    private static volatile VmPolicy sVmPolicy = VmPolicy.LAX;

    StrictMode() {
    }

    public static ThreadPolicy allowThreadDiskReads() {
        final ThreadPolicy old = getThreadPolicy();
        setThreadPolicy(new ThreadPolicy.Builder(old).permitDiskReads().build());
        return old;
    }

    public static ThreadPolicy allowThreadDiskWrites() {
        final ThreadPolicy old = getThreadPolicy();
        setThreadPolicy(new ThreadPolicy.Builder(old).permitDiskWrites().permitDiskReads().build());
        return old;
    }

    /** AOSP: detect everything and log violations (stored only). */
    public static void enableDefaults() {
        setThreadPolicy(new ThreadPolicy.Builder().detectAll().penaltyLog().build());
        setVmPolicy(new VmPolicy.Builder().detectAll().penaltyLog().build());
    }

    public static ThreadPolicy getThreadPolicy() {
        return sThreadPolicy.get();
    }

    public static VmPolicy getVmPolicy() {
        return sVmPolicy;
    }

    public static void noteSlowCall(String name) {
    }

    public static void setThreadPolicy(ThreadPolicy policy) {
        sThreadPolicy.set(policy);
    }

    public static void setVmPolicy(VmPolicy policy) {
        sVmPolicy = policy;
    }

    public static interface OnThreadViolationListener {
        public void onThreadViolation(android.os.strictmode.Violation p0);
    }

    public static interface OnVmViolationListener {
        public void onVmViolation(android.os.strictmode.Violation p0);
    }

    public static final class ThreadPolicy {
        public static final ThreadPolicy LAX = new ThreadPolicy(0, null, null);
        final int mMask;
        final java.util.concurrent.Executor mExecutor;
        final OnThreadViolationListener mListener;

        ThreadPolicy(int mask, java.util.concurrent.Executor executor,
                OnThreadViolationListener listener) {
            mMask = mask;
            mExecutor = executor;
            mListener = listener;
        }

        @Override
        public String toString() {
            return "[StrictMode.ThreadPolicy; mask=" + mMask + "]";
        }

        public static final class Builder {
            private static final int DETECT_ALL = 0x7f;
            private int mMask;
            private java.util.concurrent.Executor mExecutor;
            private OnThreadViolationListener mListener;

            public Builder() {
            }

            public Builder(ThreadPolicy policy) {
                mMask = policy.mMask;
                mExecutor = policy.mExecutor;
                mListener = policy.mListener;
            }

            public ThreadPolicy build() {
                return new ThreadPolicy(mMask, mExecutor, mListener);
            }

            public Builder detectAll() {
                mMask |= DETECT_ALL;
                return this;
            }

            public Builder detectCustomSlowCalls() {
                mMask |= 1 << 0;
                return this;
            }

            public Builder detectDiskReads() {
                mMask |= 1 << 1;
                return this;
            }

            public Builder detectDiskWrites() {
                mMask |= 1 << 2;
                return this;
            }

            public Builder detectExplicitGc() {
                mMask |= 1 << 3;
                return this;
            }

            public Builder detectNetwork() {
                mMask |= 1 << 4;
                return this;
            }

            public Builder detectResourceMismatches() {
                mMask |= 1 << 5;
                return this;
            }

            public Builder detectUnbufferedIo() {
                mMask |= 1 << 6;
                return this;
            }

            public Builder penaltyDeath() {
                mMask |= 1 << 7;
                return this;
            }

            public Builder penaltyDeathOnNetwork() {
                mMask |= 1 << 8;
                return this;
            }

            public Builder penaltyDialog() {
                mMask |= 1 << 9;
                return this;
            }

            public Builder penaltyDropBox() {
                mMask |= 1 << 10;
                return this;
            }

            public Builder penaltyFlashScreen() {
                mMask |= 1 << 11;
                return this;
            }

            public Builder penaltyListener(java.util.concurrent.Executor p0, android.os.StrictMode.OnThreadViolationListener p1) {
                mExecutor = p0;
                mListener = p1;
                mMask |= 1 << 13;
                return this;
            }

            public Builder penaltyLog() {
                mMask |= 1 << 12;
                return this;
            }

            public Builder permitAll() {
                mMask &= ~DETECT_ALL;
                return this;
            }

            public Builder permitCustomSlowCalls() {
                mMask &= ~(1 << 0);
                return this;
            }

            public Builder permitDiskReads() {
                mMask &= ~(1 << 1);
                return this;
            }

            public Builder permitDiskWrites() {
                mMask &= ~(1 << 2);
                return this;
            }

            public Builder permitExplicitGc() {
                mMask &= ~(1 << 3);
                return this;
            }

            public Builder permitNetwork() {
                mMask &= ~(1 << 4);
                return this;
            }

            public Builder permitResourceMismatches() {
                mMask &= ~(1 << 5);
                return this;
            }

            public Builder permitUnbufferedIo() {
                mMask &= ~(1 << 6);
                return this;
            }
        }
    }

    public static final class VmPolicy {
        public static final VmPolicy LAX = new VmPolicy(0, null, null, java.util.Map.of());
        final int mMask;
        final java.util.concurrent.Executor mExecutor;
        final OnVmViolationListener mListener;
        final java.util.Map<Class, Integer> mClassInstanceLimits;

        VmPolicy(int mask, java.util.concurrent.Executor executor, OnVmViolationListener listener,
                java.util.Map<Class, Integer> classInstanceLimits) {
            mMask = mask;
            mExecutor = executor;
            mListener = listener;
            mClassInstanceLimits = classInstanceLimits;
        }

        @Override
        public String toString() {
            return "[StrictMode.VmPolicy; mask=" + mMask + "]";
        }

        public static final class Builder {
            private static final int DETECT_ALL = 0x3fff;
            private int mMask;
            private java.util.concurrent.Executor mExecutor;
            private OnVmViolationListener mListener;
            private final java.util.HashMap<Class, Integer> mClassInstanceLimits =
                    new java.util.HashMap<>();

            public Builder() {
            }

            public Builder(VmPolicy policy) {
                mMask = policy.mMask;
                mExecutor = policy.mExecutor;
                mListener = policy.mListener;
                mClassInstanceLimits.putAll(policy.mClassInstanceLimits);
            }

            public VmPolicy build() {
                return new VmPolicy(mMask, mExecutor, mListener,
                        java.util.Map.copyOf(mClassInstanceLimits));
            }

            public Builder detectActivityLeaks() {
                mMask |= 1 << 0;
                return this;
            }

            public Builder detectAll() {
                mMask |= DETECT_ALL;
                return this;
            }

            public Builder detectBlockedBackgroundActivityLaunch() {
                mMask |= 1 << 1;
                return this;
            }

            public Builder detectCleartextNetwork() {
                mMask |= 1 << 2;
                return this;
            }

            public Builder detectContentUriWithoutPermission() {
                mMask |= 1 << 3;
                return this;
            }

            public Builder detectCredentialProtectedWhileLocked() {
                mMask |= 1 << 4;
                return this;
            }

            public Builder detectFileUriExposure() {
                mMask |= 1 << 5;
                return this;
            }

            public Builder detectImplicitDirectBoot() {
                mMask |= 1 << 6;
                return this;
            }

            public Builder detectIncorrectContextUse() {
                mMask |= 1 << 7;
                return this;
            }

            public Builder detectLeakedClosableObjects() {
                mMask |= 1 << 8;
                return this;
            }

            public Builder detectLeakedRegistrationObjects() {
                mMask |= 1 << 9;
                return this;
            }

            public Builder detectLeakedSqlLiteObjects() {
                mMask |= 1 << 10;
                return this;
            }

            public Builder detectNonSdkApiUsage() {
                mMask |= 1 << 11;
                return this;
            }

            public Builder detectUnsafeIntentLaunch() {
                mMask |= 1 << 12;
                return this;
            }

            public Builder detectUntaggedSockets() {
                mMask |= 1 << 13;
                return this;
            }

            public Builder ignoreBlockedBackgroundActivityLaunch() {
                mMask &= ~(1 << 1);
                return this;
            }

            public Builder penaltyDeath() {
                mMask |= 1 << 14;
                return this;
            }

            public Builder penaltyDeathOnCleartextNetwork() {
                mMask |= 1 << 15;
                return this;
            }

            public Builder penaltyDeathOnFileUriExposure() {
                mMask |= 1 << 16;
                return this;
            }

            public Builder penaltyDropBox() {
                mMask |= 1 << 17;
                return this;
            }

            public Builder penaltyListener(java.util.concurrent.Executor p0, android.os.StrictMode.OnVmViolationListener p1) {
                mExecutor = p0;
                mListener = p1;
                mMask |= 1 << 19;
                return this;
            }

            public Builder penaltyLog() {
                mMask |= 1 << 18;
                return this;
            }

            public Builder permitNonSdkApiUsage() {
                mMask &= ~(1 << 11);
                return this;
            }

            public Builder permitUnsafeIntentLaunch() {
                mMask &= ~(1 << 12);
                return this;
            }

            public Builder setClassInstanceLimit(Class p0, int p1) {
                mClassInstanceLimits.put(p0, p1);
                return this;
            }
        }
    }
}
