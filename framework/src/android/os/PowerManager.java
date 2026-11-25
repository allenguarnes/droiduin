package android.os;

/**
 * The {@code power} service. The desktop decides when the screen sleeps, so the device is
 * always interactive and never in doze. Wake locks are counted per process: while a screen
 * wake lock ({@code SCREEN_DIM}, {@code SCREEN_BRIGHT} or {@code FULL}) is held, the task's
 * window carries a Wayland idle inhibitor, so the compositor keeps the screen on while the
 * window is visible. Partial wake locks keep nothing awake: the process never suspends on
 * its own. Power save mode is the host's {@code power-saver} profile, read from
 * power-profiles-daemon's state file (or the ACPI platform profile), no D-Bus involved. There
 * are no thermal readings: the status is {@link #THERMAL_STATUS_NONE} and listeners are
 * never called.
 */
public final class PowerManager {
    @Deprecated public static final int ACQUIRE_CAUSES_WAKEUP = 268435456;
    public static final String ACTION_DEVICE_IDLE_MODE_CHANGED = "android.os.action.DEVICE_IDLE_MODE_CHANGED";
    public static final String ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED = "android.os.action.LIGHT_DEVICE_IDLE_MODE_CHANGED";
    public static final String ACTION_LOW_POWER_STANDBY_ENABLED_CHANGED = "android.os.action.LOW_POWER_STANDBY_ENABLED_CHANGED";
    public static final String ACTION_LOW_POWER_STANDBY_POLICY_CHANGED = "android.os.action.LOW_POWER_STANDBY_POLICY_CHANGED";
    public static final String ACTION_POWER_SAVE_MODE_CHANGED = "android.os.action.POWER_SAVE_MODE_CHANGED";
    public static final String FEATURE_WAKE_ON_LAN_IN_LOW_POWER_STANDBY = "com.android.lowpowerstandby.WAKE_ON_LAN";
    @Deprecated public static final int FULL_WAKE_LOCK = 26;
    public static final int LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF = 2;
    public static final int LOCATION_MODE_FOREGROUND_ONLY = 3;
    public static final int LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF = 1;
    public static final int LOCATION_MODE_NO_CHANGE = 0;
    public static final int LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF = 4;
    public static final int LOW_POWER_STANDBY_ALLOWED_REASON_ONGOING_CALL = 4;
    public static final int LOW_POWER_STANDBY_ALLOWED_REASON_TEMP_POWER_SAVE_ALLOWLIST = 2;
    public static final int LOW_POWER_STANDBY_ALLOWED_REASON_VOICE_INTERACTION = 1;
    public static final int ON_AFTER_RELEASE = 536870912;
    public static final int PARTIAL_WAKE_LOCK = 1;
    public static final int PROXIMITY_SCREEN_OFF_WAKE_LOCK = 32;
    public static final int RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY = 1;
    @Deprecated public static final int SCREEN_BRIGHT_WAKE_LOCK = 10;
    @Deprecated public static final int SCREEN_DIM_WAKE_LOCK = 6;
    public static final int THERMAL_STATUS_CRITICAL = 4;
    public static final int THERMAL_STATUS_EMERGENCY = 5;
    public static final int THERMAL_STATUS_LIGHT = 1;
    public static final int THERMAL_STATUS_MODERATE = 2;
    public static final int THERMAL_STATUS_NONE = 0;
    public static final int THERMAL_STATUS_SEVERE = 3;
    public static final int THERMAL_STATUS_SHUTDOWN = 6;

    private static final String TAG = "PowerManager";
    /** AOSP's hidden level mask and timeout release flag. */
    private static final int WAKE_LOCK_LEVEL_MASK = 0x0000ffff;
    private static final int RELEASE_FLAG_TIMEOUT = 0x10000;
    private static final PowerManager INSTANCE = new PowerManager();
    /** power-profiles-daemon's saved state (world-readable), then the ACPI profile. */
    private static final String PPD_STATE = "/var/lib/power-profiles-daemon/state.ini";
    private static final String ACPI_PROFILE = "/sys/firmware/acpi/platform_profile";

    /** Screen wake locks held in the process; guarded by the class. */
    private static int sScreenLocks;

    PowerManager() {
    }

    /** The process-wide (stateless) instance behind {@code Context.POWER_SERVICE}. */
    @droiduin.Internal
    public static PowerManager get() {
        return INSTANCE;
    }

    public void addThermalHeadroomListener(android.os.PowerManager.OnThermalHeadroomChangedListener p0) {
    }
    public void addThermalHeadroomListener(java.util.concurrent.Executor p0, android.os.PowerManager.OnThermalHeadroomChangedListener p1) {
    }
    public void addThermalStatusListener(android.os.PowerManager.OnThermalStatusChangedListener p0) {
    }
    public void addThermalStatusListener(java.util.concurrent.Executor p0, android.os.PowerManager.OnThermalStatusChangedListener p1) {
    }
    /** No battery prediction: null, as on a device without one. */
    public java.time.Duration getBatteryDischargePrediction() {
        return null;
    }
    public int getCurrentThermalStatus() {
        return THERMAL_STATUS_NONE;
    }
    public int getLocationPowerSaveMode() {
        return LOCATION_MODE_NO_CHANGE;
    }
    /** Unsupported: NaN, as Android returns without a thermal HAL. */
    public float getThermalHeadroom(int p0) {
        return Float.NaN;
    }
    public java.util.Map<java.lang.Integer, java.lang.Float> getThermalHeadroomThresholds() {
        return java.util.Collections.emptyMap();
    }
    public boolean isAllowedInLowPowerStandby(int p0) {
        return true;
    }
    public boolean isAllowedInLowPowerStandby(String p0) {
        return true;
    }
    public boolean isBatteryDischargePredictionPersonalized() {
        return false;
    }
    public boolean isDeviceIdleMode() {
        return false;
    }
    public boolean isDeviceLightIdleMode() {
        return false;
    }
    public boolean isExemptFromLowPowerStandby() {
        return true;
    }
    /** Nothing restricts apps in the background here, so every app is exempt. */
    public boolean isIgnoringBatteryOptimizations(String p0) {
        return true;
    }
    public boolean isInteractive() {
        return true;
    }
    public boolean isLowPowerStandbyEnabled() {
        return false;
    }
    /** The host's power-saver profile is active. */
    public boolean isPowerSaveMode() {
        final String state = read(PPD_STATE);
        if (state != null) {
            for (String line : state.split("\n")) {
                if (line.startsWith("Profile=")) {
                    return line.substring(8).trim().equals("power-saver");
                }
            }
        }
        final String acpi = read(ACPI_PROFILE);
        return acpi != null && acpi.trim().equals("low-power");
    }
    @Deprecated public boolean isRebootingUserspaceSupported() {
        return false;
    }
    @Deprecated public boolean isScreenOn() {
        return true;
    }
    public boolean isSustainedPerformanceModeSupported() {
        return false;
    }
    public boolean isWakeLockLevelSupported(int p0) {
        switch (p0) {
            case PARTIAL_WAKE_LOCK:
            case SCREEN_DIM_WAKE_LOCK:
            case SCREEN_BRIGHT_WAKE_LOCK:
            case FULL_WAKE_LOCK:
                return true;
            default:
                return false;
        }
    }
    public android.os.PowerManager.WakeLock newWakeLock(int p0, String p1) {
        if (p1 == null) {
            throw new IllegalArgumentException("The tag must not be null.");
        }
        return new WakeLock(p0, p1);
    }
    /** Apps hold no {@code REBOOT} permission. */
    public void reboot(String p0) {
        throw new SecurityException("Neither user nor current process has android.permission.REBOOT.");
    }
    public void removeThermalHeadroomListener(android.os.PowerManager.OnThermalHeadroomChangedListener p0) {
    }
    public void removeThermalStatusListener(android.os.PowerManager.OnThermalStatusChangedListener p0) {
    }
    public static interface OnThermalHeadroomChangedListener {
        public void onThermalHeadroomChanged(float p0, float p1, int p2, java.util.Map<java.lang.Integer, java.lang.Float> p3);
    }
    public static interface OnThermalStatusChangedListener {
        public void onThermalStatusChanged(int p0);
    }
    public static interface WakeLockStateListener {
        public void onStateChanged(boolean p0);
    }

    /** A small file's contents, or null if it can't be read. */
    private static String read(String path) {
        try {
            return new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path)),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException | SecurityException e) {
            return null;
        }
    }

    /** A screen wake lock was taken ({@code +1}) or let go ({@code -1}). */
    private static void screenLock(int delta) {
        final boolean held;
        synchronized (PowerManager.class) {
            final boolean before = sScreenLocks > 0;
            sScreenLocks += delta;
            held = sScreenLocks > 0;
            if (held == before) {
                return;
            }
        }
        // The display lives on the main thread.
        final Looper main = Looper.getMainLooper();
        if (main == null || main.isCurrentThread()) {
            screenLockChanged();
        } else {
            new Handler(main).post(PowerManager::screenLockChanged);
        }
    }

    /** Hands the current state to the window: posted updates may arrive out of order. */
    private static void screenLockChanged() {
        final boolean held;
        synchronized (PowerManager.class) {
            held = sScreenLocks > 0;
        }
        droiduin.display.Window.setScreenWakeLock(held);
    }

    /**
     * A wake lock: reference counted unless told otherwise, released early by a timeout
     * ({@link #acquire(long)}). Holding a screen level keeps the window's screen on.
     */
    public final class WakeLock {
        private final int mFlags;
        private final String mTag;
        private final boolean mScreen;
        private final Runnable mTimeout = () -> release(RELEASE_FLAG_TIMEOUT);
        private Handler mHandler;
        private boolean mRefCounted = true;
        /** Acquires not yet balanced, timeouts included / by release calls only. */
        private int mInternalCount;
        private int mExternalCount;
        private boolean mHeld;

        WakeLock(int flags, String tag) {
            mFlags = flags;
            mTag = tag;
            final int level = flags & WAKE_LOCK_LEVEL_MASK;
            mScreen = level == SCREEN_DIM_WAKE_LOCK || level == SCREEN_BRIGHT_WAKE_LOCK
                    || level == FULL_WAKE_LOCK;
        }
        public void acquire() {
            synchronized (this) {
                acquireLocked();
            }
        }
        public void acquire(long p0) {
            synchronized (this) {
                acquireLocked();
                handler().postDelayed(mTimeout, p0);
            }
        }
        public boolean isHeld() {
            synchronized (this) {
                return mHeld;
            }
        }
        public void release() {
            release(0);
        }
        public void release(int p0) {
            synchronized (this) {
                if (mInternalCount > 0) {
                    mInternalCount--;
                }
                if ((p0 & RELEASE_FLAG_TIMEOUT) == 0) {
                    mExternalCount--;
                }
                if (!mRefCounted || mInternalCount == 0) {
                    if (mHandler != null) {
                        mHandler.removeCallbacks(mTimeout);
                    }
                    if (mHeld) {
                        mHeld = false;
                        held(false);
                    }
                }
                if (mRefCounted && mExternalCount < 0) {
                    throw new RuntimeException("WakeLock under-locked " + mTag);
                }
            }
        }
        public void setReferenceCounted(boolean p0) {
            synchronized (this) {
                mRefCounted = p0;
            }
        }
        /** The lock is never disabled here, so the listener is never called. */
        public void setStateListener(java.util.concurrent.Executor p0, android.os.PowerManager.WakeLockStateListener p1) {
        }
        public void setWorkSource(android.os.WorkSource p0) {
        }
        @Override
        public String toString() {
            synchronized (this) {
                return "WakeLock{" + Integer.toHexString(System.identityHashCode(this))
                        + " held=" + mHeld + ", refCount=" + mInternalCount + "}";
            }
        }

        private void acquireLocked() {
            mInternalCount++;
            mExternalCount++;
            if (!mRefCounted || mInternalCount == 1) {
                if (mHandler != null) {
                    mHandler.removeCallbacks(mTimeout);
                }
                if (!mHeld) {
                    mHeld = true;
                    held(true);
                }
            }
        }

        private void held(boolean held) {
            if (android.util.Log.DIAGNOSTICS) {
                android.util.Log.d(TAG, "wake lock " + mTag + (held ? " acquired" : " released")
                        + " (flags 0x" + Integer.toHexString(mFlags) + ")");
            }
            if (mScreen) {
                screenLock(held ? 1 : -1);
            }
        }

        /** The timeout handler, on the main thread (the creating thread may have no Looper). */
        private Handler handler() {
            if (mHandler == null) {
                mHandler = new Handler(Looper.getMainLooper());
            }
            return mHandler;
        }
    }
}
