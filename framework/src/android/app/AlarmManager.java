package android.app;

/**
 * The {@code alarm} service. As Android's AlarmManagerService keeps them in the system server,
 * alarms with a PendingIntent live in droiduin-system (crates/system/src/broker/am/alarms.rs):
 * they fire after this process exited too, the broker sending the PendingIntent as this app
 * (a broadcast or service starts the creator's process in the background when it doesn't
 * run). Their identity is the PendingIntent record's: an equal PendingIntent, made again in a
 * later process, replaces or cancels the alarm, as on Android. A process that sets one
 * attaches to the broker, so alarms due while it runs reach it.
 *
 * <p>Listener alarms ({@link OnAlarmListener}) stay in the process, as on Android, where they
 * die with it: they fire on their handler or executor while the app runs. So do PendingIntent
 * alarms the broker keeps no record of (one from {@code createPendingResult}, or no broker).
 *
 * <p>The broker gets each alarm's window as AOSP's AlarmManager passes it (exact, heuristic for
 * the inexact calls of apps targeting API 19+, or {@code setWindow}'s) and its flags
 * (allow-while-idle), and delivers it as AlarmManagerService would: within its window, and
 * subject to App Standby and the user's background restriction of the app. Alarms kept in the
 * process go off on time. Nothing wakes the machine.
 *
 * <p>Exact alarms follow AOSP's permission rule as far as it reports it: {@link
 * #canScheduleExactAlarms} is false for an app targeting API 31+ that requests neither
 * SCHEDULE_EXACT_ALARM (which Droiduin grants every app that requests it) nor USE_EXACT_ALARM,
 * unless it is a system package, and such an app's allow-while-idle alarms lose their App
 * Standby exemption, as AOSP's alarm service lowers them to {@code FLAG_ALLOW_WHILE_IDLE_COMPAT}
 * (always for apps targeting API 30 or lower, and for inexact ones). Unlike AOSP, an exact
 * alarm without the permission is still set rather than refused with a SecurityException:
 * Droiduin's own Calendar Storage sets exact alarms inside the apps that keep a private
 * calendar.
 */
public class AlarmManager {
    public static final String ACTION_NEXT_ALARM_CLOCK_CHANGED = "android.app.action.NEXT_ALARM_CLOCK_CHANGED";
    public static final String ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED = "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED";
    public static final int ELAPSED_REALTIME = 3;
    public static final int ELAPSED_REALTIME_WAKEUP = 2;
    public static final long INTERVAL_DAY = 86400000L;
    public static final long INTERVAL_FIFTEEN_MINUTES = 900000L;
    public static final long INTERVAL_HALF_DAY = 43200000L;
    public static final long INTERVAL_HALF_HOUR = 1800000L;
    public static final long INTERVAL_HOUR = 3600000L;
    public static final int RTC = 1;
    public static final int RTC_WAKEUP = 0;
    private AlarmManager(android.os.Looper looper, int targetSdk, boolean system) {
        mHandler = new android.os.Handler(looper);
        mTargetSdk = targetSdk;
        mSystem = system;
        mAlwaysExact = targetSdk < android.os.Build.VERSION_CODES.KITKAT;
    }
    public boolean canScheduleExactAlarms() {
        // AOSP: no permission needed before S, or on the power allowlist (system packages).
        return mTargetSdk < android.os.Build.VERSION_CODES.S || mSystem || holdsExactAlarm();
    }
    public void cancel(android.app.PendingIntent p0) {
        if (p0 == null) {
            throw new NullPointerException("cancel() called with a null PendingIntent");
        }
        remove(p0);
        android.os.IBinder token = p0.alarmToken(false);
        if (token != null) {
            droiduin.app.AmClient.cancelAlarm(token);
        }
    }
    public void cancel(android.app.AlarmManager.OnAlarmListener p0) {
        if (p0 == null) {
            throw new NullPointerException("cancel() called with a null OnAlarmListener");
        }
        remove(p0);
    }
    public void cancelAll() {
        synchronized (mAlarms) {
            for (Alarm a : mAlarms) {
                mHandler.removeCallbacks(a);
            }
            mAlarms.clear();
        }
        droiduin.app.AmClient.cancelAlarm(null);
    }
    public android.app.AlarmManager.AlarmClockInfo getNextAlarmClock() {
        AlarmClockInfo next = null;
        Object[] system = droiduin.app.AmClient.nextAlarmClock();
        if (system != null) {
            next = new AlarmClockInfo((Long) system[0], (PendingIntent) system[1]);
        }
        synchronized (mAlarms) {
            for (Alarm a : mAlarms) {
                if (a.clock != null && (next == null
                        || a.clock.getTriggerTime() < next.getTriggerTime())) {
                    next = a.clock;
                }
            }
        }
        return next;
    }
    public void set(int p0, long p1, android.app.PendingIntent p2) {
        schedule(p0, p1, legacyExactLength(), 0, 0, p2, null, null, null);
    }
    public void set(int p0, long p1, String p2, android.app.AlarmManager.OnAlarmListener p3, android.os.Handler p4) {
        schedule(p0, p1, legacyExactLength(), 0, 0, null, p3, p4, null);
    }
    public void setAlarmClock(android.app.AlarmManager.AlarmClockInfo p0, android.app.PendingIntent p1) {
        schedule(RTC_WAKEUP, p0.getTriggerTime(), WINDOW_EXACT, 0, 0, p1, null, null, p0);
    }
    public void setAndAllowWhileIdle(int p0, long p1, android.app.PendingIntent p2) {
        schedule(p0, p1, WINDOW_HEURISTIC, 0, FLAG_ALLOW_WHILE_IDLE, p2, null, null, null);
    }
    public void setExact(int p0, long p1, android.app.PendingIntent p2) {
        schedule(p0, p1, WINDOW_EXACT, 0, 0, p2, null, null, null);
    }
    public void setExact(int p0, long p1, String p2, android.app.AlarmManager.OnAlarmListener p3, android.os.Handler p4) {
        schedule(p0, p1, WINDOW_EXACT, 0, 0, null, p3, p4, null);
    }
    public void setExactAndAllowWhileIdle(int p0, long p1, android.app.PendingIntent p2) {
        schedule(p0, p1, WINDOW_EXACT, 0, FLAG_ALLOW_WHILE_IDLE, p2, null, null, null);
    }
    public void setInexactRepeating(int p0, long p1, long p2, android.app.PendingIntent p3) {
        schedule(p0, p1, WINDOW_HEURISTIC, p2, 0, p3, null, null, null);
    }
    public void setRepeating(int p0, long p1, long p2, android.app.PendingIntent p3) {
        schedule(p0, p1, legacyExactLength(), p2, 0, p3, null, null, null);
    }
    public void setTime(long p0) {
        throw new SecurityException("setTime requires android.permission.SET_TIME");
    }
    public void setTimeZone(String p0) {
        throw new SecurityException("setTimeZone requires android.permission.SET_TIME_ZONE");
    }
    public void setWindow(int p0, long p1, long p2, android.app.PendingIntent p3) {
        schedule(p0, p1, p2, 0, 0, p3, null, null, null);
    }
    public void setWindow(int p0, long p1, long p2, String p3, android.app.AlarmManager.OnAlarmListener p4, android.os.Handler p5) {
        schedule(p0, p1, p2, 0, 0, null, p4, p5, null);
    }
    public void setWindow(int p0, long p1, long p2, String p3, java.util.concurrent.Executor p4, android.app.AlarmManager.OnAlarmListener p5) {
        schedule(p0, p1, p2, 0, 0, null, p5, null, p4, null);
    }
    public static final class AlarmClockInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.app.AlarmManager.AlarmClockInfo> CREATOR = null;
        public AlarmClockInfo(long p0, android.app.PendingIntent p1) {
            mTriggerTime = p0;
            mShowIntent = p1;
        }
        public int describeContents() {
            return 0;
        }
        public android.app.PendingIntent getShowIntent() {
            return mShowIntent;
        }
        public long getTriggerTime() {
            return mTriggerTime;
        }

        private final long mTriggerTime;
        private final android.app.PendingIntent mShowIntent;

        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.AlarmManager.AlarmClockInfo#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static interface OnAlarmListener {
        public void onAlarm();
    }

    // AOSP's hidden window lengths and flags (AlarmManager.WINDOW_*, FLAG_*), as its setImpl
    // passes them to the alarm service.
    private static final long WINDOW_EXACT = 0;
    private static final long WINDOW_HEURISTIC = -1;
    private static final int FLAG_ALLOW_WHILE_IDLE = 1 << 2;
    private static final int FLAG_ALLOW_WHILE_IDLE_COMPAT = 1 << 5;

    private static AlarmManager sInstance;

    private final android.os.Handler mHandler;
    private final int mTargetSdk;
    /** A system package: Droiduin's preinstalled ones, a phone's priv-apps. */
    private final boolean mSystem;
    /** Apps targeting before API 19 get exact alarms from the inexact calls (AOSP). */
    private final boolean mAlwaysExact;
    private final java.util.ArrayList<Alarm> mAlarms = new java.util.ArrayList<>();

    /** The process's alarm service. */
    @droiduin.Internal
    public static synchronized AlarmManager get(android.content.Context context) {
        if (sInstance == null) {
            android.content.pm.ApplicationInfo info = context.getApplicationInfo();
            int targetSdk = info != null ? info.targetSdkVersion
                    : android.os.Build.VERSION_CODES.CUR_DEVELOPMENT;
            boolean system = info != null
                    && (info.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
            sInstance = new AlarmManager(context.getMainLooper(), targetSdk, system);
        }
        return sInstance;
    }

    /**
     * One alarm kept in this process: posted on the handler until it fires (and again, if it
     * repeats).
     */
    private final class Alarm implements Runnable {
        final int type;
        long trigger;
        final long interval;
        final PendingIntent operation;
        final OnAlarmListener listener;
        final android.os.Handler listenerHandler;
        final java.util.concurrent.Executor executor;
        final AlarmClockInfo clock;

        Alarm(int type, long trigger, long interval, PendingIntent operation,
                OnAlarmListener listener, android.os.Handler listenerHandler,
                java.util.concurrent.Executor executor, AlarmClockInfo clock) {
            this.type = type;
            this.trigger = trigger;
            this.interval = interval;
            this.operation = operation;
            this.listener = listener;
            this.listenerHandler = listenerHandler;
            this.executor = executor;
            this.clock = clock;
        }

        @Override
        public void run() {
            synchronized (mAlarms) {
                if (!mAlarms.contains(this)) {
                    return;
                }
                if (interval > 0) {
                    long now = now(type);
                    // Missed periods collapse into one delivery, as on Android.
                    trigger += Math.max(1, (now - trigger) / interval + 1) * interval;
                    post(this);
                } else {
                    mAlarms.remove(this);
                }
            }
            if (operation != null) {
                try {
                    operation.send();
                } catch (PendingIntent.CanceledException e) {
                    remove(operation);
                }
            } else if (executor != null) {
                executor.execute(listener::onAlarm);
            } else if (listenerHandler != null) {
                listenerHandler.post(listener::onAlarm);
            } else {
                listener.onAlarm();
            }
        }
    }

    private long legacyExactLength() {
        return mAlwaysExact ? WINDOW_EXACT : WINDOW_HEURISTIC;
    }

    /** Whether the app holds SCHEDULE_EXACT_ALARM, or USE_EXACT_ALARM (AOSP: from API 33). */
    private boolean holdsExactAlarm() {
        return droiduin.app.Permissions.requested(android.Manifest.permission.SCHEDULE_EXACT_ALARM)
                || mTargetSdk >= android.os.Build.VERSION_CODES.TIRAMISU
                && droiduin.app.Permissions.requested(
                        android.Manifest.permission.USE_EXACT_ALARM);
    }

    /**
     * {@code flags} as AOSP's alarm service keeps them: an allow-while-idle alarm keeps
     * {@code FLAG_ALLOW_WHILE_IDLE}, which exempts it from App Standby, only when it is exact,
     * from an app targeting API 31+ that holds an exact-alarm permission; otherwise it gets
     * {@code FLAG_ALLOW_WHILE_IDLE_COMPAT} instead.
     */
    private int serviceFlags(long window, int flags) {
        boolean lower = (flags & FLAG_ALLOW_WHILE_IDLE) != 0
                && (mTargetSdk < android.os.Build.VERSION_CODES.S || window != WINDOW_EXACT
                        || !holdsExactAlarm());
        return lower ? flags & ~FLAG_ALLOW_WHILE_IDLE | FLAG_ALLOW_WHILE_IDLE_COMPAT : flags;
    }

    /**
     * Sets an alarm: in droiduin-system for a PendingIntent it keeps (with {@code window} and
     * {@code flags}, as AOSP's setImpl), else in this process, exact.
     */
    private void schedule(int type, long trigger, long window, long interval, int flags,
            PendingIntent operation, OnAlarmListener listener, android.os.Handler handler,
            java.util.concurrent.Executor executor, AlarmClockInfo clock) {
        if (operation == null && listener == null) {
            throw new NullPointerException("Alarm needs a PendingIntent or a listener");
        }
        remove(operation != null ? operation : listener);
        if (operation != null && setInSystem(type, trigger, window, interval,
                serviceFlags(window, flags), operation, clock)) {
            return;
        }
        Alarm alarm = new Alarm(type, trigger, interval, operation, listener, handler, executor,
                clock);
        synchronized (mAlarms) {
            mAlarms.add(alarm);
            post(alarm);
        }
    }

    /** Sets {@code operation}'s alarm in droiduin-system; false when the broker can't keep it. */
    private static boolean setInSystem(int type, long trigger, long window, long interval,
            int flags, PendingIntent operation, AlarmClockInfo clock) {
        android.os.IBinder token = operation.alarmToken(true);
        if (token == null) {
            return false;
        }
        PendingIntent show = clock != null ? clock.getShowIntent() : null;
        droiduin.app.AppThread.alarmSet();
        int status = droiduin.app.AmClient.setAlarm(token, type, trigger, window, interval,
                flags, clock != null, show != null ? show.alarmToken(true) : null);
        if (status == droiduin.app.AmClient.RESULT_DENIED) {
            throw new IllegalStateException("Maximum limit of concurrent alarms 500 reached");
        }
        // A canceled PendingIntent sets nothing (its sends would fail).
        return status != droiduin.app.AmClient.RESULT_NOT_FOUND;
    }

    private void schedule(int type, long trigger, long window, long interval, int flags,
            PendingIntent operation, OnAlarmListener listener, android.os.Handler handler,
            AlarmClockInfo clock) {
        schedule(type, trigger, window, interval, flags, operation, listener, handler, null,
                clock);
    }

    private void post(Alarm alarm) {
        mHandler.removeCallbacks(alarm);
        mHandler.postDelayed(alarm, Math.max(0, alarm.trigger - now(alarm.type)));
    }

    /** Drops the alarm of {@code target} (a PendingIntent or listener), if any. */
    private void remove(Object target) {
        synchronized (mAlarms) {
            for (int i = mAlarms.size() - 1; i >= 0; i--) {
                Alarm a = mAlarms.get(i);
                if (a.operation != null && a.operation.equals(target) || a.listener == target) {
                    mHandler.removeCallbacks(a);
                    mAlarms.remove(i);
                }
            }
        }
    }

    private static long now(int type) {
        return type == RTC || type == RTC_WAKEUP ? System.currentTimeMillis()
                : android.os.SystemClock.elapsedRealtime();
    }
}
