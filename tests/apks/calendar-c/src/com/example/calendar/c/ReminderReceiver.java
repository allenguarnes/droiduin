package com.example.calendar.c;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.provider.CalendarContract;
import android.provider.CalendarContract.CalendarAlerts;
import android.util.Log;

/** A reminder of the app's calendar: logs the alert it is for. */
public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        long alarm = intent.getLongExtra(CalendarAlerts.ALARM_TIME, -1);
        String titles = "";
        try (Cursor c = context.getContentResolver().query(CalendarAlerts.CONTENT_URI,
                new String[] {CalendarAlerts.TITLE}, CalendarAlerts.ALARM_TIME + "=?",
                new String[] {String.valueOf(alarm)}, null)) {
            while (c != null && c.moveToNext()) {
                titles += c.getString(0);
            }
        } catch (RuntimeException e) {
            titles = e.toString();
        }
        Log.d(MainActivity.TAG, "reminder " + context.getPackageName() + " "
                + intent.getData().getAuthority() + " alert=" + titles);
    }
}
