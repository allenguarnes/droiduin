package com.android.providers.calendar;

import android.content.ContentProvider;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ProviderInfo;
import android.provider.CalendarContract;

import java.io.File;

/**
 * Droiduin: Calendar Storage's provider as the private store of an app allowed its calendar
 * privately, which the framework ({@code droiduin.app.PrivateStores}) runs in the app's own
 * process: the same code over a database in a directory of the app's data dir, its context
 * the app's ({@link StoreContext}), its alarms the app's own. Not part of Calendar Storage
 * itself.
 */
public final class PrivateStore {
    private PrivateStore() {}

    /**
     * A private store over {@code dir}'s {@code calendar.db}, attached to {@code app}; for
     * {@code authority}, the calendar's.
     */
    public static ContentProvider open(Context app, File dir, String authority) {
        StoreContext context = new StoreContext(app, dir);
        CalendarProvider2 provider = new CalendarProvider2();
        ProviderInfo info = new ProviderInfo();
        info.authority = CalendarContract.AUTHORITY;
        info.name = CalendarProvider2.class.getName();
        info.packageName = app.getPackageName();
        info.readPermission = "android.permission.READ_CALENDAR";
        info.writePermission = "android.permission.WRITE_CALENDAR";
        context.mProvider = provider;
        provider.attachInfo(context, info);
        return provider;
    }

    /** Whether {@code context} is a private store's: an app's, which sees only its accounts. */
    static boolean isPrivate(Context context) {
        return context instanceof StoreContext;
    }

    /**
     * Sets the store's alarms again, as Calendar Storage does at boot (droiduin-system keeps
     * alarms in memory only): its next reminder's, in this process (on a thread of its own
     * unless {@code wait}), not through an alarm a few seconds later as AOSP's
     * {@code CalendarReceiver} asks, which would start the app again once it ended.
     */
    public static void rearm(ContentProvider provider, boolean wait) {
        CalendarProvider2 store = (CalendarProvider2) provider;
        Runnable pass = () -> store.getOrCreateCalendarAlarmManager()
                .runScheduleNextAlarm(true, store);
        if (wait) {
            pass.run();
        } else {
            new Thread(pass, "PrivateCalendarRearm").start();
        }
    }

    /**
     * One of the store's alarms (or a clock change) arrived: looks for the next reminder and
     * sets its alarm, as Calendar Storage's {@code CalendarProviderJobService} does.
     */
    public static void onAlarm(ContentProvider provider, Intent intent) {
        CalendarProvider2 store = (CalendarProvider2) provider;
        store.getOrCreateCalendarAlarmManager().runScheduleNextAlarm(
                intent.getBooleanExtra(CalendarAlarmManager.KEY_REMOVE_ALARMS, false), store);
    }

    /**
     * Moves the app's calendars to {@code own}, its private store, from {@code shared}
     * ({@code toPrivate}), or back; {@code authority} is the calendar's. The summary.
     */
    public static String move(Context app, String authority, ContentProvider own,
            ContentProvider shared, boolean toPrivate) {
        return StoreMove.move(app.getPackageName(), own, shared, toPrivate);
    }

    /**
     * The app's context as the store sees it: its database in the store's directory, and the
     * broadcast that asks for an alarm check right away handled here (Calendar Storage's
     * receiver isn't the app's).
     */
    private static final class StoreContext extends ContextWrapper {
        private final File mDir;
        CalendarProvider2 mProvider;

        StoreContext(Context app, File dir) {
            super(app);
            mDir = dir;
        }

        @Override
        public File getDatabasePath(String name) {
            mDir.mkdirs();
            return new File(mDir, name);
        }

        @Override
        public boolean deleteDatabase(String name) {
            return android.database.sqlite.SQLiteDatabase.deleteDatabase(getDatabasePath(name));
        }

        @Override
        public void sendBroadcast(Intent intent) {
            if (intent.getComponent() != null && intent.getComponent().getClassName()
                    .equals(CalendarProviderBroadcastReceiver.class.getName())) {
                // CalendarAlarmManager.checkNextAlarmCheckRightNow.
                Thread t = new Thread(() -> onAlarm(mProvider, intent), "PrivateCalendarCheck");
                t.start();
                return;
            }
            super.sendBroadcast(intent);
        }
    }
}
