package com.android.providers.calendar;

import android.accounts.Account;
import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentValues;
import android.content.OperationApplicationException;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.net.Uri;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Attendees;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Colors;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.ExtendedProperties;
import android.provider.CalendarContract.Reminders;
import android.provider.CalendarContract.SyncState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Droiduin: moves an app's calendars between its private store ({@link PrivateStore}) and
 * Calendar Storage, the store allowed apps share ({@code droiduin calendar move}, with the app
 * stopped). To the private store go the calendars of the accounts the app owns in the shared
 * one ({@link AccountOwners}); to the shared store, every calendar of the private one. Each
 * calendar takes its events along, whichever app wrote them, with their reminders, attendees
 * and extended properties, and its account's colors and sync state. Alarm states
 * (CalendarAlerts) stay: the store they land in sets its reminders' alarms itself.
 *
 * <p>Copy, then delete, through the providers as the calendars' sync adapter, which keeps
 * every row as it is (sync ids, dirty flags, mutators, deleted rows waiting for a sync). The
 * copy is one batch: into the private store, one database transaction; into the shared one
 * (another process, call by call), undone on failure by deleting the calendars it added. Only
 * a complete copy deletes the originals, so a failure never loses a calendar.
 */
final class StoreMove {
    private static final String[] COLOR_COLUMNS = {Colors.ACCOUNT_NAME, Colors.ACCOUNT_TYPE,
            Colors.DATA, Colors.COLOR_TYPE, Colors.COLOR_KEY, Colors.COLOR};
    private static final String[] CALENDAR_COLUMNS = {Calendars._ID, Calendars.ACCOUNT_NAME,
            Calendars.ACCOUNT_TYPE, Calendars._SYNC_ID, Calendars.DIRTY, Calendars.MUTATORS,
            Calendars.NAME, Calendars.CALENDAR_DISPLAY_NAME, Calendars.CALENDAR_COLOR,
            Calendars.CALENDAR_COLOR_KEY, Calendars.CALENDAR_ACCESS_LEVEL, Calendars.VISIBLE,
            Calendars.SYNC_EVENTS, Calendars.CALENDAR_LOCATION, Calendars.CALENDAR_TIME_ZONE,
            Calendars.OWNER_ACCOUNT, Calendars.IS_PRIMARY, Calendars.CAN_ORGANIZER_RESPOND,
            Calendars.CAN_MODIFY_TIME_ZONE, Calendars.CAN_PARTIALLY_UPDATE,
            Calendars.MAX_REMINDERS, Calendars.ALLOWED_REMINDERS,
            Calendars.ALLOWED_AVAILABILITY, Calendars.ALLOWED_ATTENDEE_TYPES, Calendars.DELETED,
            Calendars.CAL_SYNC1, Calendars.CAL_SYNC2, Calendars.CAL_SYNC3, Calendars.CAL_SYNC4,
            Calendars.CAL_SYNC5, Calendars.CAL_SYNC6, Calendars.CAL_SYNC7, Calendars.CAL_SYNC8,
            Calendars.CAL_SYNC9, Calendars.CAL_SYNC10};
    /** The Events table's columns but the computed {@code lastDate}. */
    private static final String[] EVENT_COLUMNS = {Events._ID, Events.CALENDAR_ID,
            Events.ORIGINAL_ID, Events._SYNC_ID, Events.DIRTY, Events.MUTATORS,
            Events.LAST_SYNCED, Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION,
            Events.EVENT_COLOR, Events.EVENT_COLOR_KEY, Events.STATUS,
            Events.SELF_ATTENDEE_STATUS, Events.DTSTART, Events.DTEND, Events.EVENT_TIMEZONE,
            Events.DURATION, Events.ALL_DAY, Events.ACCESS_LEVEL, Events.AVAILABILITY,
            Events.HAS_ALARM, Events.HAS_EXTENDED_PROPERTIES, Events.RRULE, Events.RDATE,
            Events.EXRULE, Events.EXDATE, Events.ORIGINAL_SYNC_ID, Events.ORIGINAL_INSTANCE_TIME,
            Events.ORIGINAL_ALL_DAY, Events.HAS_ATTENDEE_DATA, Events.GUESTS_CAN_MODIFY,
            Events.GUESTS_CAN_INVITE_OTHERS, Events.GUESTS_CAN_SEE_GUESTS, Events.ORGANIZER,
            Events.IS_ORGANIZER, Events.DELETED, Events.EVENT_END_TIMEZONE,
            Events.CUSTOM_APP_PACKAGE, Events.CUSTOM_APP_URI, Events.UID_2445,
            Events.SYNC_DATA1, Events.SYNC_DATA2, Events.SYNC_DATA3, Events.SYNC_DATA4,
            Events.SYNC_DATA5, Events.SYNC_DATA6, Events.SYNC_DATA7, Events.SYNC_DATA8,
            Events.SYNC_DATA9, Events.SYNC_DATA10};
    private static final String[] REMINDER_COLUMNS = {Reminders.EVENT_ID, Reminders.MINUTES,
            Reminders.METHOD};
    private static final String[] ATTENDEE_COLUMNS = {Attendees.EVENT_ID,
            Attendees.ATTENDEE_NAME, Attendees.ATTENDEE_EMAIL, Attendees.ATTENDEE_STATUS,
            Attendees.ATTENDEE_RELATIONSHIP, Attendees.ATTENDEE_TYPE, Attendees.ATTENDEE_IDENTITY,
            Attendees.ATTENDEE_ID_NAMESPACE};
    private static final String[] EXTENDED_COLUMNS = {ExtendedProperties.EVENT_ID,
            ExtendedProperties.NAME, ExtendedProperties.VALUE};
    private static final String[] SYNC_STATE_COLUMNS = {SyncState.ACCOUNT_NAME,
            SyncState.ACCOUNT_TYPE, SyncState.DATA};
    private static final String ACCOUNT = "account_name=? AND account_type=?";

    private StoreMove() {}

    static String move(String pkg, ContentProvider own, ContentProvider shared,
            boolean toPrivate) {
        ContentProvider from = toPrivate ? shared : own;
        ContentProvider to = toPrivate ? own : shared;
        List<Account> accounts = toPrivate ? owned(shared, pkg) : accounts(own);
        int[] counts = new int[2];
        ArrayList<ContentProviderOperation> copy = new ArrayList<>();
        HashMap<Account, HashSet<Long>> before = new HashMap<>();
        for (Account a : accounts) {
            before.put(a, calendarIds(to, a));
            copyAccount(from, to, a, copy, counts);
        }
        if (counts[0] == 0) {
            return "Nothing to move: no calendars";
        }
        try {
            to.applyBatch(CalendarContract.AUTHORITY, copy);
        } catch (OperationApplicationException | RuntimeException e) {
            if (!toPrivate) {
                // Call by call: undo what got there (a private store's batch undid itself).
                for (Account a : accounts) {
                    for (long id : calendarIds(to, a)) {
                        if (!before.get(a).contains(id)) {
                            to.delete(asSyncAdapter(Calendars.CONTENT_URI, a),
                                    Calendars._ID + "=" + id, null);
                        }
                    }
                }
            }
            throw new IllegalStateException("copying failed, nothing moved: " + e, e);
        }
        ArrayList<ContentProviderOperation> delete = new ArrayList<>();
        for (Account a : accounts) {
            String[] args = {a.name, a.type};
            // The calendars take their events, and those their reminders and the rest.
            for (Uri uri : new Uri[] {Calendars.CONTENT_URI, Colors.CONTENT_URI,
                    SyncState.CONTENT_URI}) {
                delete.add(ContentProviderOperation.newDelete(asSyncAdapter(uri, a))
                        .withSelection(ACCOUNT, args).build());
            }
        }
        try {
            from.applyBatch(CalendarContract.AUTHORITY, delete);
        } catch (OperationApplicationException | RuntimeException e) {
            throw new IllegalStateException("copied, but the originals stay: " + e, e);
        }
        return "Moved " + counts[0] + (counts[0] == 1 ? " calendar" : " calendars") + " and "
                + counts[1] + (counts[1] == 1 ? " event" : " events") + " to the app's "
                + (toPrivate ? "private calendar" : "shared calendar storage");
    }

    /** The accounts the shared store's owner records give {@code pkg}. */
    private static List<Account> owned(ContentProvider shared, String pkg) {
        android.os.Bundle b = shared.call(CalendarContract.AUTHORITY, AccountOwners.OWNED, pkg,
                null);
        ArrayList<Account> out = new ArrayList<>();
        String[] names = b.getStringArray(AccountOwners.NAMES);
        String[] types = b.getStringArray(AccountOwners.TYPES);
        for (int i = 0; i < names.length; i++) {
            out.add(new Account(names[i], types[i]));
        }
        return out;
    }

    /** Every account with a calendar in {@code store}. */
    private static List<Account> accounts(ContentProvider store) {
        LinkedHashSet<Account> out = new LinkedHashSet<>();
        try (Cursor c = store.query(Calendars.CONTENT_URI,
                new String[] {Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE}, null, null,
                null)) {
            while (c.moveToNext()) {
                if (!c.isNull(0) && !c.isNull(1)) {
                    out.add(new Account(c.getString(0), c.getString(1)));
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static HashSet<Long> calendarIds(ContentProvider store, Account a) {
        HashSet<Long> ids = new HashSet<>();
        try (Cursor c = store.query(asSyncAdapter(Calendars.CONTENT_URI, a),
                new String[] {Calendars._ID}, ACCOUNT, new String[] {a.name, a.type}, null)) {
            while (c.moveToNext()) {
                ids.add(c.getLong(0));
            }
        }
        return ids;
    }

    /**
     * Adds the inserts copying account {@code a} from {@code from} to {@code ops}: its colors
     * {@code to} lacks, its calendars with their events (originals before their exceptions)
     * and those events' rows, its sync state; counts calendars and events (not deleted).
     */
    private static void copyAccount(ContentProvider from, ContentProvider to, Account a,
            ArrayList<ContentProviderOperation> ops, int[] counts) {
        String[] args = {a.name, a.type};
        HashSet<String> colors = new HashSet<>();
        for (ContentValues v : rows(to, asSyncAdapter(Colors.CONTENT_URI, a), COLOR_COLUMNS,
                ACCOUNT, args, null)) {
            colors.add(v.getAsString(Colors.COLOR_TYPE) + "/" + v.getAsString(Colors.COLOR_KEY));
        }
        for (ContentValues v : rows(from, asSyncAdapter(Colors.CONTENT_URI, a), COLOR_COLUMNS,
                ACCOUNT, args, null)) {
            if (colors.add(v.getAsString(Colors.COLOR_TYPE) + "/"
                    + v.getAsString(Colors.COLOR_KEY))) {
                ops.add(insert(Colors.CONTENT_URI, a, v).build());
            }
        }
        for (ContentValues calendar : rows(from, asSyncAdapter(Calendars.CONTENT_URI, a),
                CALENDAR_COLUMNS, ACCOUNT, args, null)) {
            long id = calendar.getAsLong(Calendars._ID);
            calendar.remove(Calendars._ID);
            int calendarAt = ops.size();
            ops.add(insert(Calendars.CONTENT_URI, a, calendar).build());
            counts[0]++;
            // Old event id -> the index of its insert.
            HashMap<Long, Integer> events = new HashMap<>();
            for (ContentValues e : rows(from, asSyncAdapter(Events.CONTENT_URI, a),
                    EVENT_COLUMNS, Events.CALENDAR_ID + "=" + id, null,
                    Events.ORIGINAL_ID + " IS NOT NULL, " + Events._ID)) {
                long old = e.getAsLong(Events._ID);
                Long original = e.getAsLong(Events.ORIGINAL_ID);
                e.remove(Events._ID);
                e.remove(Events.CALENDAR_ID);
                e.remove(Events.ORIGINAL_ID);
                ContentProviderOperation.Builder b = insert(Events.CONTENT_URI, a, e)
                        .withValueBackReference(Events.CALENDAR_ID, calendarAt);
                if (original != null && events.containsKey(original)) {
                    b.withValueBackReference(Events.ORIGINAL_ID, events.get(original));
                }
                events.put(old, ops.size());
                ops.add(b.build());
                if (e.getAsInteger(Events.DELETED) == null || e.getAsInteger(Events.DELETED) == 0) {
                    counts[1]++;
                }
            }
            if (events.isEmpty()) {
                continue;
            }
            StringBuilder in = new StringBuilder(" IN (");
            for (long old : events.keySet()) {
                in.append(old).append(',');
            }
            in.setCharAt(in.length() - 1, ')');
            Object[][] children = {
                    {Reminders.CONTENT_URI, REMINDER_COLUMNS, Reminders.EVENT_ID},
                    {Attendees.CONTENT_URI, ATTENDEE_COLUMNS, Attendees.EVENT_ID},
                    {ExtendedProperties.CONTENT_URI, EXTENDED_COLUMNS,
                            ExtendedProperties.EVENT_ID}};
            for (Object[] child : children) {
                Uri uri = (Uri) child[0];
                String eventId = (String) child[2];
                for (ContentValues v : rows(from, asSyncAdapter(uri, a), (String[]) child[1],
                        eventId + in, null, null)) {
                    int at = events.get(v.getAsLong(eventId));
                    v.remove(eventId);
                    ops.add(insert(uri, a, v).withValueBackReference(eventId, at).build());
                }
            }
        }
        for (ContentValues v : rows(from, asSyncAdapter(SyncState.CONTENT_URI, a),
                SYNC_STATE_COLUMNS, ACCOUNT, args, null)) {
            ops.add(insert(SyncState.CONTENT_URI, a, v).build());
        }
    }

    private static ContentProviderOperation.Builder insert(Uri uri, Account a, ContentValues v) {
        return ContentProviderOperation.newInsert(asSyncAdapter(uri, a)).withValues(v);
    }

    /** {@code projection}'s columns of the rows of {@code uri} that {@code selection} takes. */
    private static ArrayList<ContentValues> rows(ContentProvider store, Uri uri,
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

    static Uri asSyncAdapter(Uri uri, Account a) {
        return uri.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(Calendars.ACCOUNT_NAME, a.name)
                .appendQueryParameter(Calendars.ACCOUNT_TYPE, a.type)
                .build();
    }
}
