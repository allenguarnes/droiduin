package droiduin.app;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.provider.CalendarContract;
import android.util.Log;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * The calendar of an app allowed it privately ("Allow privately"): a store of its own, Calendar
 * Storage's code (AOSP CalendarProvider2, {@code priv-app/CalendarProvider.jar} beside
 * framework.jar) run in the app's process over a database in the app's data dir
 * ({@link #DIR}), which no other app reaches and which goes with the app's data. Allowed (Allow),
 * the app uses the store every allowed app shares, Calendar Storage's, through droiduin-system
 * ({@link RemoteProviders}).
 *
 * <p>{@link Providers} asks here for {@code com.android.calendar} after the app's own
 * providers: the answer decides at the first use in the process, and stays until the process
 * ends (a change between Allow and Allow privately restarts the app). The store is made then,
 * not before: an app that never touches the calendar has none. Its changes reach observers in
 * this process only.
 *
 * <p>Its alarms (the next reminder, the batched check, the rescan) are the app's own
 * {@code PendingIntent}s, naming Calendar Storage's alarm receiver in the app's package
 * ({@link #RECEIVER}); droiduin-system hands them to the app's process (starting it in the
 * background), whose {@link Broadcasts} deliver them to {@link AlarmReceiver}. A reminder is
 * passed on to the app's own receivers as Calendar Storage broadcasts it to all on Android
 * ({@code EVENT_REMINDER}), and the store sets the next one.
 */
public final class PrivateCalendar {
    private static final String TAG = "PrivateCalendar";
    static final String AUTHORITY = CalendarContract.AUTHORITY;
    /**
     * Calendar Storage's alarm receiver (AOSP {@code CalendarProviderBroadcastReceiver}), which
     * the private store's alarms name in the app's own package.
     */
    public static final String RECEIVER =
            "com.android.providers.calendar.CalendarProviderBroadcastReceiver";
    /** The private store's own code in Calendar Storage's jar. */
    private static final String STORE = "com.android.providers.calendar.PrivateStore";
    /** The store's directory in the app's data dir, holding its {@code calendar.db}. */
    public static final String DIR = "droiduin-calendar";

    private static final String READ = "android.permission.READ_CALENDAR";
    private static final String WRITE = "android.permission.WRITE_CALENDAR";

    /** Set once the app's answer was found to be Allow privately. */
    private static volatile boolean sPrivate;
    private static volatile ContentProvider sProvider;
    private static Class<?> sStore;

    private PrivateCalendar() {}

    /** Whether the app's manifest asks for the calendar. */
    static boolean requested() {
        return Permissions.requested(READ) || Permissions.requested(WRITE);
    }

    /**
     * Whether this process serves {@code authority} from the app's private store: the
     * calendar's, for an app allowed it privately that isn't Calendar Storage itself.
     */
    static boolean serves(String authority) {
        if (!AUTHORITY.equals(authority)) {
            return false;
        }
        if (sPrivate) {
            return true;
        }
        Context app = Services.application();
        if (app == null || !requested() || Providers.isOwn(AUTHORITY)
                || !Permissions.isPrivate(app, Permissions.CALENDAR)) {
            return false;
        }
        sPrivate = true;
        return true;
    }

    /** The private store for {@code authority} when this process serves it, else null. */
    static ContentProvider get(String authority) {
        if (!serves(authority)) {
            return null;
        }
        ContentProvider provider = sProvider;
        return provider != null ? provider : open(Services.application(), true);
    }

    /**
     * The app's private store, made (and its database opened) now if it wasn't; its alarms
     * set again when {@code rearm} (droiduin-system keeps alarms in memory only).
     */
    private static synchronized ContentProvider open(Context app, boolean rearm) {
        if (sProvider == null) {
            ContentProvider provider = (ContentProvider) call("open", app,
                    new File(app.getDataDir(), DIR));
            sProvider = provider;
            if (rearm) {
                call("rearm", provider, false);
            }
            Log.i(TAG, "Opened the app's private calendar");
        }
        return sProvider;
    }

    /** {@code PrivateStore.<name>(args)}, its class loaded from Calendar Storage's jar. */
    private static Object call(String name, Object... args) {
        try {
            Method m = null;
            for (Method c : store().getMethods()) {
                if (c.getName().equals(name) && c.getParameterCount() == args.length) {
                    m = c;
                }
            }
            if (m == null) {
                throw new NoSuchMethodException(STORE + "." + name);
            }
            return m.invoke(null, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException r) {
                throw r;
            }
            throw new IllegalStateException(cause);
        } catch (ReflectiveOperationException | java.io.IOException e) {
            throw new IllegalStateException("Calendar Storage's code: " + e, e);
        }
    }

    private static synchronized Class<?> store()
            throws ReflectiveOperationException, java.io.IOException {
        if (sStore == null) {
            File framework = new File(System.getProperty("droiduin.framework_res", ""))
                    .getAbsoluteFile().getParentFile();
            File jar = new File(framework, "priv-app/CalendarProvider.jar");
            if (!jar.isFile()) {
                throw new java.io.FileNotFoundException(jar.getPath());
            }
            ClassLoader loader = new java.net.URLClassLoader(
                    new java.net.URL[] {jar.toURI().toURL()},
                    PrivateCalendar.class.getClassLoader());
            sStore = Class.forName(STORE, true, loader);
        }
        return sStore;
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
        if (sProvider != null || serves(AUTHORITY)) {
            intent.setComponent(new ComponentName(context.getPackageName(), RECEIVER));
        }
        return intent;
    }

    /**
     * {@code droiduin calendar move}: moves the app's calendars between its private store and
     * the shared one ({@code toPrivate}), with the app stopped (this process runs none of its
     * code). The summary line; throws when nothing moved.
     */
    static String move(Context app, boolean toPrivate) {
        ContentProvider own = open(app, false);
        ContentProvider shared = RemoteProviders.get(AUTHORITY);
        if (shared == null) {
            throw new IllegalStateException("Calendar Storage isn't installed");
        }
        String summary = (String) call("move", app, own, shared, toPrivate);
        if (toPrivate) {
            // The moved reminders' alarms, in this app's name (the next start sets them all).
            call("rearm", own, true);
        }
        return summary;
    }

    /**
     * The private store's alarm receiver: a reminder goes on to the app's own receivers (the
     * one Android's Calendar Storage broadcasts), then the store sets its next alarm. Nothing
     * happens while the app uses the shared store: its parked store's alarms go nowhere.
     */
    static final class AlarmReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!serves(AUTHORITY)) {
                Log.i(TAG, "Not using its private calendar: ignored " + intent.getAction());
                return;
            }
            ContentProvider provider = open(context, false);
            if (CalendarContract.ACTION_EVENT_REMINDER.equals(intent.getAction())) {
                Intent reminder = new Intent(intent);
                reminder.setComponent(null);
                reminder.setPackage(context.getPackageName());
                context.sendBroadcast(reminder);
            }
            PendingResult result = goAsync();
            Thread t = new Thread(() -> {
                try {
                    call("onAlarm", provider, intent);
                } finally {
                    result.finish();
                }
            }, "PrivateCalendarAlarm");
            t.start();
        }
    }
}
