package droiduin.app;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.provider.CalendarContract;
import android.util.Log;

import droiduin.app.PrivateStores.Store;

/**
 * The alarms of an app's private calendar ({@link PrivateStores}: the calendar of an app
 * allowed it privately). Its alarms (the next reminder, the batched check, the rescan) are the
 * app's own {@code PendingIntent}s, naming Calendar Storage's alarm receiver in the app's
 * package ({@link #RECEIVER}); droiduin-system hands them to the app's process (starting it in
 * the background), whose {@link Broadcasts} deliver them to {@link AlarmReceiver}. A reminder
 * is passed on to the app's own receivers as Calendar Storage broadcasts it to all on Android
 * ({@code EVENT_REMINDER}), and the store sets the next one.
 */
public final class PrivateCalendar {
    private static final String TAG = "PrivateCalendar";
    /**
     * Calendar Storage's alarm receiver (AOSP {@code CalendarProviderBroadcastReceiver}), which
     * the private store's alarms name in the app's own package.
     */
    public static final String RECEIVER =
            "com.android.providers.calendar.CalendarProviderBroadcastReceiver";

    private PrivateCalendar() {}

    /** Whether the app's manifest asks for the calendar. */
    static boolean requested() {
        return Store.CALENDAR.requested();
    }

    /**
     * The intent of a reminder alarm at {@code alarmTime} ({@code CalendarAlerts.scheduleAlarm}):
     * Android's {@code EVENT_REMINDER} for Calendar Storage and every app; in an app allowed
     * the calendar privately (or one whose private store is open here, moving its calendars),
     * aimed at its own store's receiver, which passes it on to the app.
     */
    public static Intent reminderIntent(Context context, long alarmTime) {
        Intent intent = new Intent(CalendarContract.ACTION_EVENT_REMINDER);
        intent.setData(ContentUris.withAppendedId(CalendarContract.CONTENT_URI, alarmTime));
        if (PrivateStores.isOpen(Store.CALENDAR) || PrivateStores.serves(Store.CALENDAR)) {
            intent.setComponent(new ComponentName(context.getPackageName(), RECEIVER));
        }
        return intent;
    }

    /**
     * The private store's alarm receiver: a reminder goes on to the app's own receivers (the
     * one Android's Calendar Storage broadcasts), then the store sets its next alarm. Nothing
     * happens while the app uses the shared store: its parked store's alarms go nowhere.
     */
    static final class AlarmReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!PrivateStores.serves(Store.CALENDAR)) {
                Log.i(TAG, "Not using its private calendar: ignored " + intent.getAction());
                return;
            }
            ContentProvider provider = PrivateStores.open(context, Store.CALENDAR, false);
            if (CalendarContract.ACTION_EVENT_REMINDER.equals(intent.getAction())) {
                Intent reminder = new Intent(intent);
                reminder.setComponent(null);
                reminder.setPackage(context.getPackageName());
                context.sendBroadcast(reminder);
            }
            PendingResult result = goAsync();
            Thread t = new Thread(() -> {
                try {
                    PrivateStores.call(Store.CALENDAR, "onAlarm", provider, intent);
                } finally {
                    result.finish();
                }
            }, "PrivateCalendarAlarm");
            t.start();
        }
    }
}
