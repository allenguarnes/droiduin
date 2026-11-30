package com.example.calendar.c;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Reminders;
import android.util.Log;

import java.util.TreeSet;

/**
 * A calendar app, run as com.example.calendar.c or .d: with the extra {@code mode=write}, it
 * creates a local calendar of its own (as its sync adapter, account "Local <package>") with
 * an event named after its package and, with {@code reminder=<seconds>}, an event that many
 * seconds and a minute ahead with a one-minute reminder; with {@code mode=list}, it logs the
 * calendars and events it sees.
 */
public class MainActivity extends Activity {
    static final String TAG = "CalC";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String mode = getIntent().getStringExtra("mode");
        try {
            if ("write".equals(mode)) {
                write(getContentResolver(), getIntent().getIntExtra("reminder", 0));
            } else {
                list(getContentResolver());
            }
        } catch (RuntimeException e) {
            Log.d(TAG, "error " + e);
        }
        Log.d(TAG, "done");
        finish();
    }

    private String account() {
        return "Local " + getPackageName();
    }

    private Uri asSyncAdapter(Uri uri) {
        return uri.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(Calendars.ACCOUNT_NAME, account())
                .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                .build();
    }

    private void write(ContentResolver cr, int reminderIn) {
        String app = getPackageName().substring(getPackageName().lastIndexOf('.') + 1);
        ContentValues c = new ContentValues();
        c.put(Calendars.ACCOUNT_NAME, account());
        c.put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL);
        c.put(Calendars.NAME, app);
        c.put(Calendars.CALENDAR_DISPLAY_NAME, "Calendar " + app);
        c.put(Calendars.CALENDAR_COLOR, 0xff3366cc);
        c.put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER);
        c.put(Calendars.OWNER_ACCOUNT, account());
        c.put(Calendars.VISIBLE, 1);
        c.put(Calendars.SYNC_EVENTS, 1);
        c.put(Calendars.CALENDAR_TIME_ZONE, "UTC");
        long calendar = ContentUris.parseId(cr.insert(asSyncAdapter(Calendars.CONTENT_URI), c));

        ContentValues e = new ContentValues();
        e.put(Events.CALENDAR_ID, calendar);
        e.put(Events.TITLE, "Event " + app);
        e.put(Events.DTSTART, 1893492000000L);
        e.put(Events.DURATION, "P3600S");
        e.put(Events.EVENT_TIMEZONE, "UTC");
        boolean event = cr.insert(Events.CONTENT_URI, e) != null;
        boolean reminder = false;
        if (reminderIn > 0) {
            long begin = (System.currentTimeMillis() / 1000 + reminderIn + 60) * 1000;
            e = new ContentValues();
            e.put(Events.CALENDAR_ID, calendar);
            e.put(Events.TITLE, "Ping " + app);
            e.put(Events.DTSTART, begin);
            e.put(Events.DURATION, "P1800S");
            e.put(Events.EVENT_TIMEZONE, "UTC");
            Uri ping = cr.insert(Events.CONTENT_URI, e);
            ContentValues r = new ContentValues();
            r.put(Reminders.EVENT_ID, ContentUris.parseId(ping));
            r.put(Reminders.MINUTES, 1);
            r.put(Reminders.METHOD, Reminders.METHOD_ALERT);
            reminder = cr.insert(Reminders.CONTENT_URI, r) != null;
        }
        Log.d(TAG, "wrote calendar=" + (calendar > 0) + " event=" + event
                + " reminder=" + reminder);
    }

    private void list(ContentResolver cr) {
        TreeSet<String> calendars = new TreeSet<>();
        try (Cursor c = cr.query(Calendars.CONTENT_URI,
                new String[] {Calendars.CALENDAR_DISPLAY_NAME}, null, null, null)) {
            while (c.moveToNext()) {
                calendars.add(c.getString(0));
            }
        }
        TreeSet<String> events = new TreeSet<>();
        try (Cursor c = cr.query(Events.CONTENT_URI, new String[] {Events.TITLE},
                Events.DELETED + "=0", null, null)) {
            while (c.moveToNext()) {
                events.add(c.getString(0));
            }
        }
        Log.d(TAG, "sees calendars=" + String.join(",", calendars)
                + " events=" + String.join(",", events));
    }
}
