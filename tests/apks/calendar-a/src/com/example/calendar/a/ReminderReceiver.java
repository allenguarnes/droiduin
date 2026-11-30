package com.example.calendar.a;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.CalendarContract;
import android.util.Log;

/** Calendar Storage's reminder, which starts this app when it doesn't run. */
public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        long alarm = intent.getLongExtra(CalendarContract.CalendarAlerts.ALARM_TIME, -1);
        Log.d(MainActivity.TAG, "reminder " + intent.getAction() + " "
                + intent.getData().getAuthority() + " alarmTime="
                + (intent.getData().getLastPathSegment().equals(String.valueOf(alarm))));
    }
}
