package com.android.providers.contacts;

import static droiduin.app.PrivateStores.rows;

import android.accounts.Account;
import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.OperationApplicationException;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CallLog;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.GroupMembership;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.DisplayPhoto;
import android.provider.ContactsContract.Groups;
import android.provider.ContactsContract.RawContacts;
import android.provider.ContactsContract.SyncState;

import droiduin.app.StoreOwners;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Droiduin: moves an app's contacts or call log between its private stores
 * ({@link PrivateStore}) and Contacts Storage, the store allowed apps share ({@code droiduin
 * contacts|call-log move}, with the app stopped).
 *
 * <p>Contacts: to the private store go the raw contacts and groups of the accounts the app
 * owns in the shared one ({@link StoreOwners}; the device's own contacts, of no account,
 * belong to no app and stay); to the shared store, everything of the private one. Each raw
 * contact takes its data rows along (group memberships pointing at the moved groups), its
 * photo at full size (the store makes its display photo and thumbnail again), and each
 * account its sync state. Raw contacts deleted and waiting for a sync stay behind (and go
 * with the originals), as do aggregation exceptions, the profile and per-account settings.
 *
 * <p>Call log: entries have no owner, so the whole store moves, either way.
 *
 * <p>Copy, then delete, through the providers as the sync adapter, which keeps every row as
 * it is (source ids, dirty flags, sync columns). The copy is one batch: into the private
 * store, one database transaction; into the shared one (another process, call by call),
 * undone on failure by deleting what it added. Only a complete copy deletes the originals, so
 * a failure never loses data.
 */
final class StoreMove {
    private static final String[] GROUP_COLUMNS = {Groups._ID, Groups.ACCOUNT_NAME,
            Groups.ACCOUNT_TYPE, Groups.DATA_SET, Groups.SOURCE_ID, Groups.DIRTY, Groups.TITLE,
            Groups.NOTES, Groups.SYSTEM_ID, Groups.GROUP_VISIBLE, Groups.DELETED,
            Groups.SHOULD_SYNC, Groups.AUTO_ADD, Groups.FAVORITES, Groups.GROUP_IS_READ_ONLY,
            Groups.SYNC1, Groups.SYNC2, Groups.SYNC3, Groups.SYNC4};
    private static final String[] RAW_COLUMNS = {RawContacts._ID, RawContacts.ACCOUNT_NAME,
            RawContacts.ACCOUNT_TYPE, RawContacts.DATA_SET, RawContacts.SOURCE_ID,
            RawContacts.DIRTY, RawContacts.STARRED, RawContacts.PINNED,
            RawContacts.CUSTOM_RINGTONE, RawContacts.SEND_TO_VOICEMAIL,
            RawContacts.AGGREGATION_MODE, RawContacts.SYNC1, RawContacts.SYNC2, RawContacts.SYNC3, RawContacts.SYNC4};
    private static final String[] DATA_COLUMNS = {Data.RAW_CONTACT_ID, Data.MIMETYPE,
            Data.IS_PRIMARY, Data.IS_SUPER_PRIMARY, Data.DATA1, Data.DATA2,
            Data.DATA3, Data.DATA4, Data.DATA5, Data.DATA6, Data.DATA7, Data.DATA8, Data.DATA9,
            Data.DATA10, Data.DATA11, Data.DATA12, Data.DATA13, Data.DATA14, Data.DATA15,
            Data.SYNC1, Data.SYNC2, Data.SYNC3, Data.SYNC4};
    private static final String[] SYNC_STATE_COLUMNS = {SyncState.ACCOUNT_NAME,
            SyncState.ACCOUNT_TYPE, SyncState.DATA};
    /** The call log's columns an entry keeps; the rest the store derives again. */
    private static final String[] CALL_COLUMNS = {Calls._ID, Calls.NUMBER,
            Calls.NUMBER_PRESENTATION, Calls.POST_DIAL_DIGITS, Calls.VIA_NUMBER, Calls.DATE,
            Calls.DURATION, Calls.DATA_USAGE, Calls.TYPE, Calls.FEATURES,
            Calls.PHONE_ACCOUNT_COMPONENT_NAME, Calls.PHONE_ACCOUNT_ID, Calls.NEW, Calls.IS_READ,
            Calls.CACHED_NAME, Calls.CACHED_NUMBER_TYPE, Calls.CACHED_NUMBER_LABEL,
            Calls.COUNTRY_ISO, Calls.GEOCODED_LOCATION, Calls.TRANSCRIPTION,
            Calls.BLOCK_REASON, Calls.CALL_SCREENING_APP_NAME,
            Calls.CALL_SCREENING_COMPONENT_NAME, Calls.PRIORITY, Calls.SUBJECT};

    private StoreMove() {}

    // -- Contacts.

    static String moveContacts(String pkg, ContentProvider own, ContentProvider shared,
            boolean toPrivate) {
        ContentProvider from = toPrivate ? shared : own;
        ContentProvider to = toPrivate ? own : shared;
        List<Key> accounts = toPrivate ? owned(shared, pkg) : accounts(own);
        // Contacts, groups, photos.
        int[] counts = new int[3];
        ArrayList<ContentProviderOperation> copy = new ArrayList<>();
        HashSet<Long> rawBefore = ids(to, RawContacts.CONTENT_URI, null, null);
        HashSet<Long> groupsBefore = ids(to, Groups.CONTENT_URI, null, null);
        for (Key a : accounts) {
            copyAccount(from, to, a, copy, counts);
        }
        if (counts[0] == 0 && counts[1] == 0) {
            return "Nothing to move: no contacts";
        }
        try {
            to.applyBatch(ContactsContract.AUTHORITY, copy);
        } catch (OperationApplicationException | RuntimeException e) {
            if (!toPrivate) {
                // Call by call: undo what got there (a private store's batch undid itself).
                undo(to, RawContacts.CONTENT_URI, rawBefore);
                undo(to, Groups.CONTENT_URI, groupsBefore);
            }
            throw new IllegalStateException("copying failed, nothing moved: " + e, e);
        }
        ArrayList<ContentProviderOperation> delete = new ArrayList<>();
        for (Key a : accounts) {
            String selection = a.selection();
            String[] args = a.args();
            // The raw contacts take their data rows along.
            for (Uri uri : new Uri[] {RawContacts.CONTENT_URI, Groups.CONTENT_URI}) {
                delete.add(ContentProviderOperation.newDelete(asSyncAdapter(uri))
                        .withSelection(selection, args).build());
            }
            if (a.name() != null) {
                delete.add(ContentProviderOperation.newDelete(asSyncAdapter(SyncState.CONTENT_URI))
                        .withSelection(selection, args).build());
            }
        }
        try {
            from.applyBatch(ContactsContract.AUTHORITY, delete);
        } catch (OperationApplicationException | RuntimeException e) {
            throw new IllegalStateException("copied, but the originals stay: " + e, e);
        }
        return "Moved " + plural(counts[0], "contact", "contacts") + " with "
                + plural(counts[2], "photo", "photos") + " and "
                + plural(counts[1], "group", "groups") + " to the app's "
                + (toPrivate ? "private contacts" : "shared contacts storage");
    }

    /** An account by name and type; both null for the device's own contacts (no account). */
    private record Key(String name, String type) {
        /** The selection of its rows. */
        String selection() {
            return name == null ? RawContacts.ACCOUNT_NAME + " IS NULL AND "
                    + RawContacts.ACCOUNT_TYPE + " IS NULL"
                    : RawContacts.ACCOUNT_NAME + "=? AND " + RawContacts.ACCOUNT_TYPE + "=?";
        }

        String[] args() {
            return name == null ? null : new String[] {name, type};
        }
    }

    /** The accounts of {@code pkg} in the shared store {@code shared}. */
    private static List<Key> owned(ContentProvider shared, String pkg) {
        ArrayList<Key> out = new ArrayList<>();
        for (Account a : StoreOwners.ownedBy(shared, ContactsContract.AUTHORITY, pkg)) {
            out.add(new Key(a.name, a.type));
        }
        return out;
    }

    /**
     * Every account with a raw contact or a group in {@code store}, the device's own (no
     * account) too.
     */
    private static List<Key> accounts(ContentProvider store) {
        LinkedHashSet<Key> found = new LinkedHashSet<>();
        for (Uri uri : new Uri[] {RawContacts.CONTENT_URI, Groups.CONTENT_URI}) {
            try (Cursor c = store.query(uri, new String[] {RawContacts.ACCOUNT_NAME,
                    RawContacts.ACCOUNT_TYPE}, null, null, null)) {
                while (c != null && c.moveToNext()) {
                    boolean none = c.isNull(0) || c.isNull(1);
                    found.add(none ? new Key(null, null)
                            : new Key(c.getString(0), c.getString(1)));
                }
            }
        }
        return new ArrayList<>(found);
    }

    /**
     * Adds the inserts copying account {@code a} from {@code from} to {@code ops}: its groups,
     * its raw contacts (not deleted) with their data rows, its sync state; counts raw
     * contacts, groups (not deleted) and photos.
     */
    private static void copyAccount(ContentProvider from, ContentProvider to, Key a,
            ArrayList<ContentProviderOperation> ops, int[] counts) {
        String selection = a.selection();
        String[] args = a.args();
        // Old group id -> the index of its insert.
        HashMap<Long, Integer> groups = new HashMap<>();
        for (ContentValues g : rows(from, asSyncAdapter(Groups.CONTENT_URI), GROUP_COLUMNS,
                selection, args, Groups._ID)) {
            long old = g.getAsLong(Groups._ID);
            g.remove(Groups._ID);
            groups.put(old, ops.size());
            ops.add(ContentProviderOperation.newInsert(asSyncAdapter(Groups.CONTENT_URI))
                    .withValues(g).build());
            if (!flag(g, Groups.DELETED)) {
                counts[1]++;
            }
        }
        // Old raw contact id -> the index of its insert.
        HashMap<Long, Integer> raws = new HashMap<>();
        for (ContentValues r : rows(from, asSyncAdapter(RawContacts.CONTENT_URI), RAW_COLUMNS,
                "(" + selection + ") AND " + RawContacts.DELETED + "=0", args,
                RawContacts._ID)) {
            long old = r.getAsLong(RawContacts._ID);
            r.remove(RawContacts._ID);
            raws.put(old, ops.size());
            ops.add(ContentProviderOperation.newInsert(asSyncAdapter(RawContacts.CONTENT_URI))
                    .withValues(r).build());
            counts[0]++;
        }
        if (!raws.isEmpty()) {
            StringBuilder in = new StringBuilder(Data.RAW_CONTACT_ID + " IN (");
            for (long old : raws.keySet()) {
                in.append(old).append(',');
            }
            in.setCharAt(in.length() - 1, ')');
            for (ContentValues d : rows(from, asSyncAdapter(Data.CONTENT_URI), DATA_COLUMNS,
                    in.toString(), null, Data._ID)) {
                int at = raws.get(d.getAsLong(Data.RAW_CONTACT_ID));
                d.remove(Data.RAW_CONTACT_ID);
                String mimeType = d.getAsString(Data.MIMETYPE);
                ContentProviderOperation.Builder b = ContentProviderOperation
                        .newInsert(asSyncAdapter(Data.CONTENT_URI))
                        .withValueBackReference(Data.RAW_CONTACT_ID, at);
                if (GroupMembership.CONTENT_ITEM_TYPE.equals(mimeType)) {
                    Long group = d.getAsLong(GroupMembership.GROUP_ROW_ID);
                    if (group == null || !groups.containsKey(group)) {
                        continue;
                    }
                    d.remove(GroupMembership.GROUP_ROW_ID);
                    b.withValueBackReference(GroupMembership.GROUP_ROW_ID, groups.get(group));
                } else if (Photo.CONTENT_ITEM_TYPE.equals(mimeType)) {
                    // The display photo at full size, else the thumbnail.
                    Long file = d.getAsLong(Photo.PHOTO_FILE_ID);
                    d.remove(Photo.PHOTO_FILE_ID);
                    byte[] full = file != null ? displayPhoto(from, file) : null;
                    if (full != null) {
                        d.put(Photo.PHOTO, full);
                    }
                    if (d.getAsByteArray(Photo.PHOTO) != null) {
                        counts[2]++;
                    }
                }
                ops.add(b.withValues(d).build());
            }
        }
        if (a.name() != null) {
            for (ContentValues v : rows(from, asSyncAdapter(SyncState.CONTENT_URI),
                    SYNC_STATE_COLUMNS, selection, args, null)) {
                ops.add(ContentProviderOperation.newInsert(asSyncAdapter(SyncState.CONTENT_URI))
                        .withValues(v).build());
            }
        }
    }

    /** The bytes of display photo {@code file} of {@code store}; null when unreadable. */
    private static byte[] displayPhoto(ContentProvider store, long file) {
        Uri uri = ContentUris.withAppendedId(DisplayPhoto.CONTENT_URI, file);
        try (AssetFileDescriptor fd = store.openAssetFile(uri, "r");
                InputStream in = fd.createInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            in.transferTo(out);
            return out.toByteArray();
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("StoreMove", "Display photo " + file + ": " + e);
            return null;
        }
    }

    // -- Call log.

    static String moveCalls(ContentProvider own, ContentProvider shared, boolean toPrivate) {
        ContentProvider from = toPrivate ? shared : own;
        ContentProvider to = toPrivate ? own : shared;
        HashSet<Long> before = ids(to, Calls.CONTENT_URI, null, null);
        ArrayList<ContentProviderOperation> copy = new ArrayList<>();
        for (ContentValues v : rows(from, Calls.CONTENT_URI, CALL_COLUMNS, null, null,
                Calls._ID)) {
            v.remove(Calls._ID);
            copy.add(ContentProviderOperation.newInsert(Calls.CONTENT_URI).withValues(v).build());
        }
        if (copy.isEmpty()) {
            return "Nothing to move: no calls";
        }
        try {
            to.applyBatch(CallLog.AUTHORITY, copy);
        } catch (OperationApplicationException | RuntimeException e) {
            if (!toPrivate) {
                undo(to, Calls.CONTENT_URI, before);
            }
            throw new IllegalStateException("copying failed, nothing moved: " + e, e);
        }
        try {
            from.delete(Calls.CONTENT_URI, null, null);
        } catch (RuntimeException e) {
            throw new IllegalStateException("copied, but the originals stay: " + e, e);
        }
        return "Moved " + plural(copy.size(), "call", "calls") + " to the app's "
                + (toPrivate ? "private call log" : "shared call log");
    }

    // -- Both.

    /** The ids of the rows of {@code uri} in {@code store}. */
    private static HashSet<Long> ids(ContentProvider store, Uri uri, String selection,
            String[] args) {
        HashSet<Long> ids = new HashSet<>();
        try (Cursor c = store.query(asSyncAdapter(uri), new String[] {"_id"}, selection, args,
                null)) {
            while (c != null && c.moveToNext()) {
                ids.add(c.getLong(0));
            }
        }
        return ids;
    }

    /** Deletes the rows of {@code uri} in {@code store} that weren't there {@code before}. */
    private static void undo(ContentProvider store, Uri uri, HashSet<Long> before) {
        for (long id : ids(store, uri, null, null)) {
            if (!before.contains(id)) {
                store.delete(asSyncAdapter(uri), "_id=" + id, null);
            }
        }
    }

    private static boolean flag(ContentValues v, String column) {
        Integer value = v.getAsInteger(column);
        return value != null && value != 0;
    }

    private static String plural(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    private static Uri asSyncAdapter(Uri uri) {
        return uri.buildUpon()
                .appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true")
                .build();
    }
}
