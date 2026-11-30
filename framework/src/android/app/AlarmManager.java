package android.app;

/**
 * The {@code alarm} service, in process: alarms fire on the main thread while the app runs
 * and are gone when it exits (nothing wakes the device or starts the app). An alarm with a
 * PendingIntent sends it; one with a listener calls it on its handler or executor. Setting an
 * alarm for the same PendingIntent or listener replaces it, as on Android. Every alarm is
 * exact; windows and idle allowances do not matter here. A PendingIntent's alarm is replaced or
 * cancelled by any equal PendingIntent (the same record), as on Android. A process that asks
 * for it (Calendar Storage, whose reminders are its alarms) stays while an alarm is pending
 * ({@code droiduin.app.AppThread#keepForAlarms}).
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
    private AlarmManager(android.os.Looper looper) {
        mHandler = new android.os.Handler(looper);
    }
    public boolean canScheduleExactAlarms() {
        return true;
    }
    public void cancel(android.app.PendingIntent p0) {
        if (p0 == null) {
            throw new NullPointerException("cancel() called with a null PendingIntent");
        }
        remove(p0);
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
    }
    public android.app.AlarmManager.AlarmClockInfo getNextAlarmClock() {
        synchronized (mAlarms) {
            AlarmClockInfo next = null;
            for (Alarm a : mAlarms) {
                if (a.clock != null && (next == null
                        || a.clock.getTriggerTime() < next.getTriggerTime())) {
                    next = a.clock;
                }
            }
            return next;
        }
    }
    public void set(int p0, long p1, android.app.PendingIntent p2) {
        schedule(p0, p1, 0, p2, null, null, null);
    }
    public void set(int p0, long p1, String p2, android.app.AlarmManager.OnAlarmListener p3, android.os.Handler p4) {
        schedule(p0, p1, 0, null, p3, p4, null);
    }
    public void setAlarmClock(android.app.AlarmManager.AlarmClockInfo p0, android.app.PendingIntent p1) {
        schedule(RTC_WAKEUP, p0.getTriggerTime(), 0, p1, null, null, p0);
    }
    public void setAndAllowWhileIdle(int p0, long p1, android.app.PendingIntent p2) {
        schedule(p0, p1, 0, p2, null, null, null);
    }
    public void setExact(int p0, long p1, android.app.PendingIntent p2) {
        schedule(p0, p1, 0, p2, null, null, null);
    }
    public void setExact(int p0, long p1, String p2, android.app.AlarmManager.OnAlarmListener p3, android.os.Handler p4) {
        schedule(p0, p1, 0, null, p3, p4, null);
    }
    public void setExactAndAllowWhileIdle(int p0, long p1, android.app.PendingIntent p2) {
        schedule(p0, p1, 0, p2, null, null, null);
    }
    public void setInexactRepeating(int p0, long p1, long p2, android.app.PendingIntent p3) {
        schedule(p0, p1, p2, p3, null, null, null);
    }
    public void setRepeating(int p0, long p1, long p2, android.app.PendingIntent p3) {
        schedule(p0, p1, p2, p3, null, null, null);
    }
    public void setTime(long p0) {
        throw new SecurityException("setTime requires android.permission.SET_TIME");
    }
    public void setTimeZone(String p0) {
        throw new SecurityException("setTimeZone requires android.permission.SET_TIME_ZONE");
    }
    public void setWindow(int p0, long p1, long p2, android.app.PendingIntent p3) {
        schedule(p0, p1, 0, p3, null, null, null);
    }
    public void setWindow(int p0, long p1, long p2, String p3, android.app.AlarmManager.OnAlarmListener p4, android.os.Handler p5) {
        schedule(p0, p1, 0, null, p4, p5, null);
    }
    public void setWindow(int p0, long p1, long p2, String p3, java.util.concurrent.Executor p4, android.app.AlarmManager.OnAlarmListener p5) {
        schedule(p0, p1, 0, null, p5, null, p4, null);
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

    private static AlarmManager sInstance;

    private final android.os.Handler mHandler;
    private final java.util.ArrayList<Alarm> mAlarms = new java.util.ArrayList<>();

    /** The process's alarm service. */
    @droiduin.Internal
    public static synchronized AlarmManager get(android.content.Context context) {
        if (sInstance == null) {
            sInstance = new AlarmManager(context.getMainLooper());
        }
        return sInstance;
    }

    /** One alarm: posted on the handler until it fires (and again, if it repeats). */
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
            droiduin.app.AppThread.alarmsChanged();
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

    private void schedule(int type, long trigger, long interval, PendingIntent operation,
            OnAlarmListener listener, android.os.Handler handler,
            java.util.concurrent.Executor executor, AlarmClockInfo clock) {
        if (operation == null && listener == null) {
            throw new NullPointerException("Alarm needs a PendingIntent or a listener");
        }
        remove(operation != null ? operation : listener);
        Alarm alarm = new Alarm(type, trigger, interval, operation, listener, handler, executor,
                clock);
        synchronized (mAlarms) {
            mAlarms.add(alarm);
            post(alarm);
        }
        droiduin.app.AppThread.alarmsChanged();
    }

    private void schedule(int type, long trigger, long interval, PendingIntent operation,
            OnAlarmListener listener, android.os.Handler handler, AlarmClockInfo clock) {
        schedule(type, trigger, interval, operation, listener, handler, null, clock);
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
        droiduin.app.AppThread.alarmsChanged();
    }

    /** Whether the process's alarm service has an alarm pending. */
    @droiduin.Internal
    public static boolean anyPending() {
        AlarmManager am;
        synchronized (AlarmManager.class) {
            am = sInstance;
        }
        if (am == null) {
            return false;
        }
        synchronized (am.mAlarms) {
            return !am.mAlarms.isEmpty();
        }
    }

    private static long now(int type) {
        return type == RTC || type == RTC_WAKEUP ? System.currentTimeMillis()
                : android.os.SystemClock.elapsedRealtime();
    }
}
