package droiduin.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.net.Uri;
import android.util.Log;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * The stores of an app allowed its calendar, contacts or call log privately ("Allow
 * privately"): stores of its own, the code of Calendar or Contacts Storage (AOSP
 * CalendarProvider2, ContactsProvider2 and CallLogProvider, {@code priv-app/*.jar} beside
 * framework.jar; each jar's {@code PrivateStore} sets one up) run in the app's process over
 * databases in a directory of its data dir ({@link Store#dir}), which no other app reaches and
 * which go with the app's data. Allowed (Allow), the app uses the store every allowed app
 * shares, Calendar or Contacts Storage's, through droiduin-system ({@link RemoteProviders}).
 *
 * <p>{@link Providers} asks here for a store's authorities after the app's own providers: the
 * answer decides at the first use in the process, and stays until the process ends (a change
 * between Allow and Allow privately restarts the app). A store is made then, not before: an
 * app that never touches its contacts has none. Its changes reach observers in this process
 * only. The calendar's alarms are {@link PrivateCalendar}'s; Contacts Storage has none.
 *
 * <p>{@code droiduin calendar|contacts|call-log move} runs the app's process just to move its
 * data between the two stores ({@link #move}), with each jar's {@code StoreMove} code.
 */
public final class PrivateStores {
    private static final String TAG = "PrivateStores";

    /** A store an app may have privately. */
    enum Store {
        CALENDAR(Permissions.CALENDAR, "Calendar Storage", "CalendarProvider.jar",
                "com.android.providers.calendar.PrivateStore", "droiduin-calendar",
                "android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR",
                android.provider.CalendarContract.AUTHORITY),
        CONTACTS(Permissions.CONTACTS, "Contacts Storage", "ContactsProvider.jar",
                "com.android.providers.contacts.PrivateStore", "droiduin-contacts",
                "android.permission.READ_CONTACTS", "android.permission.WRITE_CONTACTS",
                android.provider.ContactsContract.AUTHORITY, "contacts"),
        CALL_LOG(Permissions.CALL_LOG, "Contacts Storage", "ContactsProvider.jar",
                "com.android.providers.contacts.PrivateStore", "droiduin-contacts",
                "android.permission.READ_CALL_LOG", "android.permission.WRITE_CALL_LOG",
                android.provider.CallLog.AUTHORITY);

        /** Its permission group ({@link Permissions}). */
        final String group;
        /** The preinstalled package serving the shared store. */
        final String storage;
        /** Its code: a jar in the framework's {@code priv-app/}, and the class there. */
        final String jar;
        final String code;
        /** The store's directory in the app's data dir. */
        final String dir;
        final String read;
        final String write;
        /** Its authorities, the first the one its provider is asked for. */
        final String[] authorities;

        /** Set once the app's answer was found to be Allow privately. */
        volatile boolean mPrivate;
        volatile ContentProvider mProvider;

        Store(String group, String storage, String jar, String code, String dir, String read,
                String write, String... authorities) {
            this.group = group;
            this.storage = storage;
            this.jar = jar;
            this.code = code;
            this.dir = dir;
            this.read = read;
            this.write = write;
            this.authorities = authorities;
        }

        /** Whether the app's manifest asks for the store. */
        boolean requested() {
            return Permissions.requested(read) || Permissions.requested(write);
        }

        static Store of(String authority) {
            for (Store s : values()) {
                for (String a : s.authorities) {
                    if (a.equals(authority)) {
                        return s;
                    }
                }
            }
            return null;
        }

        static Store ofGroup(String group) {
            for (Store s : values()) {
                if (s.group.equals(group)) {
                    return s;
                }
            }
            throw new IllegalArgumentException("No store of " + group);
        }
    }

    /** The code's classes by jar. */
    private static final HashMap<String, Class<?>> sCode = new HashMap<>();
    /** This process only moves the app's data ({@link #move}). */
    private static volatile boolean sMoving;

    private PrivateStores() {}

    /**
     * Whether this process serves {@code authority} from the app's private store: a store's,
     * for an app allowed it privately that isn't the storage itself.
     */
    static boolean serves(String authority) {
        Store store = Store.of(authority);
        return store != null && serves(store);
    }

    static boolean serves(Store store) {
        if (store.mPrivate) {
            return true;
        }
        Context app = Services.application();
        if (app == null || !store.requested() || Providers.isOwn(store.authorities[0])
                || !Permissions.isPrivate(app, store.group)) {
            return false;
        }
        store.mPrivate = true;
        return true;
    }

    /** The private store for {@code authority} when this process serves it, else null. */
    static ContentProvider get(String authority) {
        Store store = Store.of(authority);
        if (store == null || !serves(store)) {
            return null;
        }
        ContentProvider provider = store.mProvider;
        return provider != null ? provider : open(Services.application(), store, true);
    }

    /**
     * Notes for the hub that the app read or changed the shared calendar or contacts
     * ({@link RemoteProviders}, once the storage answered: a refused call is no access). Not
     * the private store's use, a single contact a picker granted an app not allowed them, nor
     * the user's {@link #move}.
     */
    static void recordSharedAccess(String authority) {
        Store store = Store.of(authority);
        if ((store == Store.CALENDAR || store == Store.CONTACTS) && !sMoving
                && store.requested() && Permissions.ALLOW.equals(Permissions.stored(store.group))) {
            Permissions.recordAccess(store.group);
        }
    }

    /** Whether {@code store}'s private store is open in this process. */
    static boolean isOpen(Store store) {
        return store.mProvider != null;
    }

    /**
     * The app's private {@code store}, made (and its database opened) now if it wasn't; for
     * the app's own use ({@code started}: not an alarm's or a move's), its first pass too
     * (the calendar sets its alarms again, which droiduin-system keeps in memory only).
     */
    static synchronized ContentProvider open(Context app, Store store, boolean started) {
        if (store.mProvider == null) {
            ContentProvider provider = (ContentProvider) call(store, "open", app,
                    new File(app.getDataDir(), store.dir), store.authorities[0]);
            store.mProvider = provider;
            if (started && store == Store.CALENDAR) {
                call(store, "rearm", provider, false);
            }
            Log.i(TAG, "Opened the app's private " + store.group);
        }
        return store.mProvider;
    }

    /** {@code <store's code>.<name>(args)}, its class loaded from its storage's jar. */
    static Object call(Store store, String name, Object... args) {
        try {
            Method m = null;
            for (Method c : code(store).getMethods()) {
                if (c.getName().equals(name) && c.getParameterCount() == args.length) {
                    m = c;
                }
            }
            if (m == null) {
                throw new NoSuchMethodException(store.code + "." + name);
            }
            return m.invoke(null, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException r) {
                throw r;
            }
            throw new IllegalStateException(cause);
        } catch (ReflectiveOperationException | java.io.IOException e) {
            throw new IllegalStateException(store.storage + "'s code: " + e, e);
        }
    }

    private static synchronized Class<?> code(Store store)
            throws ReflectiveOperationException, java.io.IOException {
        Class<?> code = sCode.get(store.jar);
        if (code == null) {
            File framework = new File(System.getProperty("droiduin.framework_res", ""))
                    .getAbsoluteFile().getParentFile();
            File jar = new File(framework, "priv-app/" + store.jar);
            if (!jar.isFile()) {
                throw new java.io.FileNotFoundException(jar.getPath());
            }
            ClassLoader loader = new java.net.URLClassLoader(
                    new java.net.URL[] {jar.toURI().toURL()},
                    PrivateStores.class.getClassLoader());
            code = Class.forName(store.code, true, loader);
            sCode.put(store.jar, code);
        }
        return code;
    }

    /**
     * {@code droiduin calendar|contacts|call-log move}: moves the app's data of permission
     * group {@code group} between its private store and the shared one ({@code toPrivate}),
     * with the app stopped (this process runs none of its code). The summary line; throws when
     * nothing moved.
     */
    static String move(Context app, String group, boolean toPrivate) {
        sMoving = true;
        Store store = Store.ofGroup(group);
        ContentProvider own = open(app, store, false);
        ContentProvider shared = RemoteProviders.get(store.authorities[0]);
        if (shared == null) {
            throw new IllegalStateException(store.storage + " isn't installed");
        }
        String summary = (String) call(store, "move", app, store.authorities[0], own, shared,
                toPrivate);
        if (toPrivate && store == Store.CALENDAR) {
            // The moved reminders' alarms, in this app's name (the next start sets them all).
            call(store, "rearm", own, true);
        }
        return summary;
    }

    /**
     * {@code projection}'s columns of the rows of {@code uri} in {@code store} that
     * {@code selection} takes: what a move copies (the storages' {@code StoreMove}).
     */
    public static ArrayList<ContentValues> rows(ContentProvider store, Uri uri,
            String[] projection, String selection, String[] args, String order) {
        ArrayList<ContentValues> out = new ArrayList<>();
        try (Cursor c = store.query(uri, projection, selection, args, order)) {
            while (c != null && c.moveToNext()) {
                ContentValues v = new ContentValues();
                DatabaseUtils.cursorRowToContentValues(c, v);
                out.add(v);
            }
        }
        return out;
    }
}
