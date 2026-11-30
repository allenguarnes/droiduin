package com.example.contacts.b;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.PhoneLookup;
import android.provider.ContactsContract.RawContacts;
import android.util.Log;

import java.io.InputStream;

/**
 * Another app reading Contacts Storage: the package is there and enabled, writes are refused
 * (it holds READ_CONTACTS and READ_CALL_LOG only), its database is out of reach, and once it
 * says it is ready it waits for the writer (contacts-a): its observer hears the writer's
 * changes, it finds the joined contact, looks it up by a differently formatted phone number,
 * by email and by part of its name, reads the address book index, opens its display photo
 * and thumbnail, and reads the writer's call. A run with the contacts permission denied is
 * refused reads.
 */
public class MainActivity extends Activity {
    static final String TAG = "ContactsB";

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private String mRootChange;
    private boolean mContactsSeen;
    private boolean mCallSeen;
    private boolean mDone;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ContentResolver cr = getContentResolver();
        String enabled;
        try {
            enabled = String.valueOf(getPackageManager()
                    .getApplicationInfo("com.android.providers.contacts", 0).enabled);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            enabled = "NameNotFound";
        }
        String contacts;
        try (Cursor c = cr.query(Contacts.CONTENT_URI, null, null, null, null)) {
            contacts = String.valueOf(c.getCount());
        } catch (SecurityException e) {
            Log.d(TAG, "storage enabled=" + enabled + " read=SecurityException");
            finish();
            return;
        }
        android.content.pm.ProviderInfo provider =
                getPackageManager().resolveContentProvider(ContactsContract.AUTHORITY, 0);
        android.content.pm.ProviderInfo calls =
                getPackageManager().resolveContentProvider(Calls.CONTENT_URI.getAuthority(), 0);
        String write;
        try {
            cr.insert(RawContacts.CONTENT_URI, new ContentValues());
            write = "inserted";
        } catch (SecurityException e) {
            write = "SecurityException";
        }
        Log.d(TAG, "storage enabled=" + enabled + " provider=" + provider.packageName + ","
                + provider.readPermission + " calls=" + calls.packageName + ","
                + calls.readPermission + " contacts=" + contacts + " write=" + write
                + " type=" + cr.getType(Contacts.CONTENT_URI) + " db=" + new java.io.File(
                        "/data/data/com.android.providers.contacts/databases/contacts2.db")
                        .exists());
        cr.registerContentObserver(ContactsContract.AUTHORITY_URI, true,
                new ContentObserver(mHandler) {
                    @Override
                    public void onChange(boolean selfChange, Uri uri) {
                        // Contacts Storage notifies its root for every change.
                        if (mRootChange == null && ContactsContract.AUTHORITY_URI.equals(uri)) {
                            mRootChange = uri + " self=" + selfChange;
                        }
                        checkContacts();
                    }
                });
        cr.registerContentObserver(Calls.CONTENT_URI, true, new ContentObserver(mHandler) {
            @Override
            public void onChange(boolean selfChange, Uri uri) {
                checkCalls();
            }
        });
        Log.d(TAG, "ready");
        mHandler.postDelayed(() -> {
            Log.d(TAG, "timeout contacts=" + mContactsSeen + " call=" + mCallSeen);
            finish();
        }, 150_000);
    }

    /** Looks the writer's contacts up once both are there. */
    private void checkContacts() {
        if (mContactsSeen) {
            return;
        }
        ContentResolver cr = getContentResolver();
        long ada = -1;
        int count;
        try (Cursor c = cr.query(Contacts.CONTENT_URI, new String[] {Contacts._ID,
                Contacts.DISPLAY_NAME}, null, null, Contacts.DISPLAY_NAME)) {
            count = c.getCount();
            while (c.moveToNext()) {
                if ("Ada Lovelace".equals(c.getString(1))) {
                    ada = c.getLong(0);
                }
            }
        }
        if (count != 2 || ada < 0 || mRootChange == null) {
            return;
        }
        mContactsSeen = true;
        int raw;
        try (Cursor c = cr.query(RawContacts.CONTENT_URI, new String[] {RawContacts._ID},
                RawContacts.CONTACT_ID + "=?", new String[] {String.valueOf(ada)}, null)) {
            raw = c.getCount();
        }
        String byPhone = names(cr.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode("(650) 253-0000")), new String[] {PhoneLookup.DISPLAY_NAME}, null,
                null, null));
        String byEmail = names(cr.query(Uri.withAppendedPath(Email.CONTENT_LOOKUP_URI,
                Uri.encode("ada@example.com")), new String[] {ContactsContract.Data.DISPLAY_NAME},
                null, null, null));
        String byName = names(cr.query(Uri.withAppendedPath(Contacts.CONTENT_FILTER_URI,
                "babb"), new String[] {Contacts.DISPLAY_NAME}, null, null, null));
        String index;
        try (Cursor c = cr.query(Contacts.CONTENT_URI.buildUpon()
                .appendQueryParameter(Contacts.EXTRA_ADDRESS_BOOK_INDEX, "true").build(),
                new String[] {Contacts._ID}, null, null, Contacts.SORT_KEY_PRIMARY)) {
            Bundle extras = c.getExtras();
            String[] titles = extras.getStringArray(Contacts.EXTRA_ADDRESS_BOOK_INDEX_TITLES);
            int[] counts = extras.getIntArray(Contacts.EXTRA_ADDRESS_BOOK_INDEX_COUNTS);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; titles != null && i < titles.length; i++) {
                sb.append(i == 0 ? "" : ",").append(titles[i]).append(':').append(counts[i]);
            }
            index = sb.toString();
        }
        Uri contact = ContentUris.withAppendedId(Contacts.CONTENT_URI, ada);
        Log.d(TAG, "observed " + mRootChange + " contacts=" + count + " raw=" + raw
                + " phone=" + byPhone + " email=" + byEmail + " filter=" + byName
                + " index=" + index + " photo=" + width(Contacts.openContactPhotoInputStream(
                        cr, contact, true)) + "," + width(
                        Contacts.openContactPhotoInputStream(cr, contact, false)));
        checkCalls();
        finishWhenDone();
    }

    private void checkCalls() {
        if (mCallSeen || !mContactsSeen) {
            return;
        }
        try (Cursor c = getContentResolver().query(Calls.CONTENT_URI, new String[] {
                Calls.NUMBER, Calls.DURATION, Calls.TYPE}, null, null, Calls.DEFAULT_SORT_ORDER)) {
            if (!c.moveToFirst()) {
                return;
            }
            mCallSeen = true;
            Log.d(TAG, "call " + c.getString(0) + "," + c.getInt(1) + "," + c.getInt(2));
        }
        finishWhenDone();
    }

    private void finishWhenDone() {
        if (mContactsSeen && mCallSeen && !mDone) {
            mDone = true;
            Log.d(TAG, "done");
            finish();
        }
    }

    private static String names(Cursor c) {
        StringBuilder sb = new StringBuilder();
        try {
            while (c.moveToNext()) {
                sb.append(sb.length() == 0 ? "" : "|").append(c.getString(0));
            }
        } finally {
            c.close();
        }
        return sb.toString();
    }

    /** The width of the picture in {@code in}, or -1. */
    private static int width(InputStream in) {
        if (in == null) {
            return -1;
        }
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(in, null, o);
            return o.outWidth;
        } finally {
            try {
                in.close();
            } catch (java.io.IOException ignored) {
            }
        }
    }
}
