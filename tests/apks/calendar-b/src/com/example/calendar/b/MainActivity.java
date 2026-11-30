package com.example.calendar.b;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CalendarContract;
import android.provider.CalendarContract.CalendarAlerts;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Instances;
import android.util.Log;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.TimeZone;

/**
 * Another app reading Calendar Storage: the package is there and enabled, writes are refused
 * (it holds READ_CALENDAR only), its database is out of reach, and once it says it is ready it waits for the writer
 * (calendar-a): its observer of the events hears the writer's changes, it reads the daily
 * event's instances of a week (by range, by day and by search: the exception date left out),
 * and Calendar Storage's reminder broadcast reaches its receiver, whose alert it reads. A run
 * with the calendar permission denied is refused reads.
 */
public class MainActivity extends Activity {
    static final String TAG = "CalB";
    /** 2030-01-01 00:00 UTC and a week later. */
    static final long WEEK_START = 1893456000000L;
    static final long WEEK_END = WEEK_START + 7 * 86_400_000L;

    static MainActivity sActivity;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private boolean mInstancesSeen;
    private boolean mReminded;
    private String mFirstChange;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        sActivity = this;
        ContentResolver cr = getContentResolver();
        String enabled;
        try {
            android.content.pm.ApplicationInfo info = getPackageManager()
                    .getApplicationInfo("com.android.providers.calendar", 0);
            // privateFlags is hidden: apps read it by reflection. 8: PRIVATE_FLAG_PRIVILEGED.
            int privateFlags = android.content.pm.ApplicationInfo.class
                    .getField("privateFlags").getInt(info);
            enabled = info.enabled + " system="
                    + ((info.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0)
                    + " privileged=" + ((privateFlags & 8) != 0) + " own=" + ((getApplicationInfo()
                    .flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0);
        } catch (ReflectiveOperationException e) {
            enabled = e.toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            enabled = "NameNotFound";
        }
        android.content.pm.ProviderInfo provider =
                getPackageManager().resolveContentProvider(CalendarContract.AUTHORITY, 0);
        String calendars;
        try (Cursor c = cr.query(Calendars.CONTENT_URI, null, null, null, null)) {
            calendars = String.valueOf(c.getCount());
        } catch (SecurityException e) {
            Log.d(TAG, "storage enabled=" + enabled + " read=SecurityException");
            finish();
            return;
        }
        String write;
        try {
            ContentValues v = new ContentValues();
            v.put(Events.TITLE, "Not mine");
            cr.insert(Events.CONTENT_URI, v);
            write = "inserted";
        } catch (SecurityException e) {
            write = "SecurityException";
        }
        Log.d(TAG, "storage enabled=" + enabled + " provider=" + provider.packageName + ","
                + provider.readPermission + " calendars=" + calendars + " write=" + write
                + " type=" + cr.getType(Events.CONTENT_URI) + " db=" + new java.io.File(
                        "/data/data/com.android.providers.calendar/databases/calendar.db")
                        .exists());
        cr.registerContentObserver(Events.CONTENT_URI, false, new ContentObserver(mHandler) {
            @Override
            public void onChange(boolean selfChange, Uri uri) {
                if (mFirstChange == null) {
                    mFirstChange = uri + " self=" + selfChange;
                }
                checkInstances();
            }
        });
        Log.d(TAG, "ready");
        mHandler.postDelayed(() -> {
            Log.d(TAG, "timeout instances=" + mInstancesSeen + " reminded=" + mReminded);
            finish();
        }, 150_000);
    }

    /** Logs the daily event's instances of the week once the writer has written them. */
    private void checkInstances() {
        if (mInstancesSeen) {
            return;
        }
        ContentResolver cr = getContentResolver();
        String days = days(Instances.query(cr, new String[] {Instances.TITLE, Instances.BEGIN,
                Instances.START_DAY}, WEEK_START, WEEK_END));
        if (!days.equals("1,2,4,5")) {
            return;
        }
        mInstancesSeen = true;
        int firstDay = julianDay(WEEK_START);
        Uri.Builder byDay = Instances.CONTENT_BY_DAY_URI.buildUpon();
        ContentUris.appendId(byDay, firstDay);
        ContentUris.appendId(byDay, firstDay + 6);
        String dayList = days(cr.query(byDay.build(), new String[] {Instances.TITLE,
                Instances.BEGIN, Instances.START_DAY}, null, null, null));
        String found = days(Instances.query(cr, new String[] {Instances.TITLE, Instances.BEGIN,
                Instances.START_DAY}, WEEK_START, WEEK_END, "standup"));
        Log.d(TAG, "observed " + mFirstChange + " instances=" + days + " byDay=" + dayList
                + " search=" + found);
        finishWhenDone();
    }

    /** The days of month (UTC) of the "Standup" rows of {@code c}, in order (and closes it). */
    private static String days(Cursor c) {
        ArrayList<String> days = new ArrayList<>();
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        try {
            while (c.moveToNext()) {
                if ("Standup".equals(c.getString(0))) {
                    utc.setTimeInMillis(c.getLong(1));
                    days.add(String.valueOf(utc.get(Calendar.DAY_OF_MONTH)));
                }
            }
        } finally {
            c.close();
        }
        java.util.Collections.sort(days);
        return String.join(",", days);
    }

    private static int julianDay(long millis) {
        return android.text.format.Time.getJulianDay(millis, 0);
    }

    /** The reminder broadcast's alarm time ({@link ReminderReceiver}). */
    void reminded(long alarmTime) {
        String alerts;
        try (Cursor c = getContentResolver().query(CalendarAlerts.CONTENT_URI,
                new String[] {CalendarAlerts.TITLE, CalendarAlerts.MINUTES},
                CalendarAlerts.ALARM_TIME + "=?", new String[] {String.valueOf(alarmTime)},
                null)) {
            alerts = c.moveToFirst() ? c.getString(0) + "," + c.getInt(1) + "min" : "none";
        }
        mReminded = true;
        Log.d(TAG, "reminder alert=" + alerts);
        finishWhenDone();
    }

    private void finishWhenDone() {
        if (mInstancesSeen && mReminded) {
            Log.d(TAG, "done");
            finish();
        }
    }
}
