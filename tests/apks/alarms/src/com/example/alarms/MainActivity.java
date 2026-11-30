package com.example.alarms;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import java.util.TimeZone;

/**
 * First run: sets alarms with broadcast PendingIntents to {@link Fired} (A on the wall clock,
 * B, C and the mutable M on the elapsed clock) and an alarm clock, then exits. Second run, a
 * new process: finds the records the first one made (droiduin-system keeps them for the
 * alarms), cancels C and the alarm clock through equal PendingIntents made anew, and exits. A,
 * M and B fire later, into a process started for them. A run with a {@code set} extra sets
 * just that alarm, {@link #LATER} on ({@code hold}: an hour on, on the wall clock). A run
 * with a {@code watch} extra stays until the time zone changes, then logs the zone the
 * broadcast names and its own default zone.
 */
public class MainActivity extends Activity {
    static final String TAG = "Alarms";
    /** Wall-clock alarm A, elapsed alarms B and C (canceled), ms after the first run. */
    static final long A = 25_000;
    static final long B = 27_000;
    static final long C = 29_000;
    static final long M = 26_000;
    static final long LATER = 6_000;
    static final long CLOCK = 3_600_000;

    /** Set in this process's activity: a receiver in a process started for it sees false. */
    static boolean sStarted;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        sStarted = true;
        if (getIntent().hasExtra("watch")) {
            registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    Log.d(TAG, "zone running " + intent.getStringExtra(Intent.EXTRA_TIMEZONE)
                            + " default=" + TimeZone.getDefault().getID());
                    finish();
                }
            }, new IntentFilter(Intent.ACTION_TIMEZONE_CHANGED), RECEIVER_NOT_EXPORTED);
            Log.d(TAG, "watching");
            return;
        }
        String set = getIntent().getStringExtra("set");
        if ("hold".equals(set)) {
            getSystemService(AlarmManager.class).set(AlarmManager.RTC,
                    System.currentTimeMillis() + 3_600_000, fire(set, 0));
            Log.d(TAG, "set " + set);
            finish();
            return;
        }
        if (set != null) {
            getSystemService(AlarmManager.class).setExact(AlarmManager.ELAPSED_REALTIME,
                    SystemClock.elapsedRealtime() + LATER, fire(set, 0));
            Log.d(TAG, "set " + set);
            finish();
            return;
        }
        SharedPreferences prefs = getSharedPreferences("runs", MODE_PRIVATE);
        int run = prefs.getInt("run", 0) + 1;
        prefs.edit().putInt("run", run).commit();
        AlarmManager am = getSystemService(AlarmManager.class);
        long now = System.currentTimeMillis();
        long up = SystemClock.elapsedRealtime();
        if (run == 1) {
            am.set(AlarmManager.RTC, now + A, fire("A", 0));
            am.setExact(AlarmManager.ELAPSED_REALTIME, up + B, fire("B", 0));
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, up + C,
                    fire("C", 0));
            // Mutable: the alarm manager's fill-in (EXTRA_ALARM_COUNT) reaches it.
            Intent m = new Intent(this, Fired.class).setAction("com.example.alarms.M")
                    .putExtra("which", "M");
            am.setExact(AlarmManager.ELAPSED_REALTIME, up + M,
                    PendingIntent.getBroadcast(this, 0, m, PendingIntent.FLAG_MUTABLE));
            AlarmManager.AlarmClockInfo info =
                    new AlarmManager.AlarmClockInfo(now + CLOCK, show());
            am.setAlarmClock(info, fire("clock", 0));
            AlarmManager.AlarmClockInfo next = am.getNextAlarmClock();
            Log.d(TAG, "set next=" + (next != null && next.getTriggerTime() == now + CLOCK)
                    + " show=" + (next != null && show().equals(next.getShowIntent())));
        } else {
            Log.d(TAG, "found A=" + (fire("A", PendingIntent.FLAG_NO_CREATE) != null)
                    + " C=" + (fire("C", PendingIntent.FLAG_NO_CREATE) != null)
                    + " none=" + (fire("none", PendingIntent.FLAG_NO_CREATE) != null));
            am.cancel(fire("C", 0));
            am.cancel(fire("clock", 0));
            Log.d(TAG, "canceled next=" + am.getNextAlarmClock());
        }
        finish();
    }

    private PendingIntent fire(String which, int flags) {
        Intent intent = new Intent(this, Fired.class).setAction("com.example.alarms." + which)
                .putExtra("which", which);
        return PendingIntent.getBroadcast(this, 0, intent, PendingIntent.FLAG_IMMUTABLE | flags);
    }

    private PendingIntent show() {
        return PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
    }
}
