package com.example.calendar.a;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Entity;
import android.content.EntityIterator;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.EventsEntity;
import android.provider.CalendarContract.ExtendedProperties;
import android.provider.CalendarContract.Reminders;
import android.util.Log;

/**
 * Writes to Calendar Storage as a calendar app with its own local calendar: the calendar as
 * its sync adapter (account type LOCAL), a daily event with an exception date, an event a
 * minute and a bit from now, repeating the next day, with a one-minute reminder, an extended
 * property (refused unless as the sync adapter), and reads the event back as an entity. Run
 * again (its calendar is there), it deletes that reminder.
 */
public class MainActivity extends Activity {
    static final String TAG = "CalA";
    static final String ACCOUNT = "Local";
    /** 2030-01-01 10:00 UTC. */
    static final long STANDUP = 1893492000000L;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            if (!deleteReminder(getContentResolver())) {
                write(getContentResolver());
            }
        } catch (RuntimeException e) {
            Log.d(TAG, "error " + e);
        }
        Log.d(TAG, "done");
        finish();
    }

    static Uri asSyncAdapter(Uri uri) {
        return uri.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(Calendars.ACCOUNT_NAME, ACCOUNT)
                .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                .build();
    }

    /** Deletes the reminder of "Ping" if the calendar is there already; false if not. */
    private boolean deleteReminder(ContentResolver cr) {
        long ping;
        try (Cursor c = cr.query(Events.CONTENT_URI, new String[] {Events._ID},
                Events.TITLE + "=?", new String[] {"Ping"}, null)) {
            if (!c.moveToFirst()) {
                return false;
            }
            ping = c.getLong(0);
        }
        int deleted = cr.delete(Reminders.CONTENT_URI, Reminders.EVENT_ID + "=?",
                new String[] {String.valueOf(ping)});
        Log.d(TAG, "deleted reminders=" + deleted);
        return true;
    }

    private void write(ContentResolver cr) {
        ContentValues c = new ContentValues();
        c.put(Calendars.ACCOUNT_NAME, ACCOUNT);
        c.put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL);
        c.put(Calendars.NAME, "test");
        c.put(Calendars.CALENDAR_DISPLAY_NAME, "Test calendar");
        c.put(Calendars.CALENDAR_COLOR, 0xff3366cc);
        c.put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER);
        c.put(Calendars.OWNER_ACCOUNT, ACCOUNT);
        c.put(Calendars.VISIBLE, 1);
        c.put(Calendars.SYNC_EVENTS, 1);
        c.put(Calendars.CALENDAR_TIME_ZONE, "UTC");
        long calendar = ContentUris.parseId(cr.insert(asSyncAdapter(Calendars.CONTENT_URI), c));

        ContentValues e = new ContentValues();
        e.put(Events.CALENDAR_ID, calendar);
        e.put(Events.TITLE, "Standup");
        e.put(Events.DTSTART, STANDUP);
        e.put(Events.DURATION, "P3600S");
        e.put(Events.RRULE, "FREQ=DAILY;COUNT=5");
        e.put(Events.EXDATE, "20300103T100000Z");
        e.put(Events.EVENT_TIMEZONE, "UTC");
        long standup = ContentUris.parseId(cr.insert(Events.CONTENT_URI, e));

        // Its reminder is due in about 20 s, and again a day later (whole seconds: recurring
        // instances are expanded to the second).
        long begin = (System.currentTimeMillis() / 1000 + 80) * 1000;
        e = new ContentValues();
        e.put(Events.CALENDAR_ID, calendar);
        e.put(Events.TITLE, "Ping");
        e.put(Events.DTSTART, begin);
        e.put(Events.DURATION, "P1800S");
        e.put(Events.RRULE, "FREQ=DAILY;COUNT=2");
        e.put(Events.EVENT_TIMEZONE, "UTC");
        Uri ping = cr.insert(Events.CONTENT_URI, e);
        ContentValues r = new ContentValues();
        r.put(Reminders.EVENT_ID, ContentUris.parseId(ping));
        r.put(Reminders.MINUTES, 1);
        r.put(Reminders.METHOD, Reminders.METHOD_ALERT);
        cr.insert(Reminders.CONTENT_URI, r);
        String hasAlarm;
        try (Cursor q = cr.query(ping, new String[] {Events.HAS_ALARM}, null, null, null)) {
            hasAlarm = q.moveToFirst() ? q.getString(0) : "none";
        }

        ContentValues x = new ContentValues();
        x.put(ExtendedProperties.EVENT_ID, standup);
        x.put(ExtendedProperties.NAME, "color");
        x.put(ExtendedProperties.VALUE, "blue");
        String extended;
        try {
            cr.insert(ExtendedProperties.CONTENT_URI, x);
            extended = "inserted";
        } catch (IllegalArgumentException ex) {
            extended = "IllegalArgumentException";
        }
        extended += "," + (cr.insert(asSyncAdapter(ExtendedProperties.CONTENT_URI), x) != null);

        int subValues;
        String title;
        EntityIterator it = EventsEntity.newEntityIterator(cr.query(
                asSyncAdapter(EventsEntity.CONTENT_URI), null, Events._ID + "=?",
                new String[] {String.valueOf(standup)}, null), cr);
        try {
            Entity entity = it.next();
            title = entity.getEntityValues().getAsString(Events.TITLE);
            subValues = entity.getSubValues().size();
        } finally {
            it.close();
        }
        Log.d(TAG, "alarm " + (begin - 60_000));
        Log.d(TAG, "wrote calendar=" + (calendar > 0) + " events=" + (standup > 0)
                + "," + (ping != null) + " hasAlarm=" + hasAlarm + " extended=" + extended
                + " entity=" + title + "," + subValues);
    }
}
