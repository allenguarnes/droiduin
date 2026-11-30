package com.example.contacts.a;

import android.app.Activity;
import android.content.ContentProviderOperation;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.RawContacts;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;

/**
 * The writer: as the sync adapter of its own accounts it writes, in one batch, Ada Lovelace
 * twice (in two accounts, with the same name and email: Contacts Storage joins them into one
 * contact) with a phone number and a photo, and Charles Babbage with another number. An edit
 * made as an app, not the sync adapter, marks a raw contact dirty. Then it logs a call.
 */
public class MainActivity extends Activity {
    static final String TAG = "ContactsA";
    static final String TYPE = "com.example.contacts.a";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ContentResolver cr = getContentResolver();
        try {
            ArrayList<ContentProviderOperation> ops = new ArrayList<>();
            rawContact(ops, "Phone", "Ada Lovelace", "+1 650-253-0000", "ada@example.com",
                    photo());
            rawContact(ops, "Archive", "Ada Lovelace", null, "ada@example.com", null);
            rawContact(ops, "Phone", "Charles Babbage", "+44 20 7946 0000", null, null);
            cr.applyBatch(ContactsContract.AUTHORITY, ops);

            int contacts = count(cr, Contacts.CONTENT_URI, null);
            int raw = count(cr, RawContacts.CONTENT_URI, null);
            long ada1 = contactOf(cr, "Phone", "Ada Lovelace");
            long ada2 = contactOf(cr, "Archive", "Ada Lovelace");

            // An app's edit (not the sync adapter's) marks the raw contact dirty.
            ContentValues name = new ContentValues();
            name.put(StructuredName.GIVEN_NAME, "Charles");
            name.put(StructuredName.FAMILY_NAME, "Babbage");
            name.put(StructuredName.MIDDLE_NAME, "B.");
            cr.update(Data.CONTENT_URI, name, Data.MIMETYPE + "=? AND " + Data.DISPLAY_NAME
                    + "=?", new String[] {StructuredName.CONTENT_ITEM_TYPE, "Charles Babbage"});
            String dirty = dirty(cr, "Ada Lovelace") + "," + dirty(cr, "Charles B. Babbage");

            ContentValues call = new ContentValues();
            call.put(Calls.NUMBER, "6502530000");
            call.put(Calls.TYPE, Calls.INCOMING_TYPE);
            call.put(Calls.DATE, System.currentTimeMillis());
            call.put(Calls.DURATION, 42);
            call.put(Calls.NEW, 1);
            Uri callUri = cr.insert(Calls.CONTENT_URI, call);

            Log.d(TAG, "wrote contacts=" + contacts + " raw=" + raw + " joined="
                    + (ada1 == ada2 && ada1 > 0) + " dirty=" + dirty + " call="
                    + (callUri != null));
        } catch (Exception e) {
            Log.e(TAG, "write failed", e);
        }
        Log.d(TAG, "done");
        finish();
    }

    /** A raw contact of account {@code account} with its data rows, as the sync adapter. */
    private static void rawContact(ArrayList<ContentProviderOperation> ops, String account,
            String name, String phone, String email, byte[] photo) {
        int back = ops.size();
        ops.add(ContentProviderOperation.newInsert(asSyncAdapter(RawContacts.CONTENT_URI))
                .withValue(RawContacts.ACCOUNT_NAME, account)
                .withValue(RawContacts.ACCOUNT_TYPE, TYPE)
                .withValue(RawContacts.SOURCE_ID, account + ":" + name)
                .build());
        ops.add(data(back, StructuredName.CONTENT_ITEM_TYPE)
                .withValue(StructuredName.DISPLAY_NAME, name).build());
        if (phone != null) {
            ops.add(data(back, Phone.CONTENT_ITEM_TYPE).withValue(Phone.NUMBER, phone)
                    .withValue(Phone.TYPE, Phone.TYPE_MOBILE).build());
        }
        if (email != null) {
            ops.add(data(back, Email.CONTENT_ITEM_TYPE).withValue(Email.ADDRESS, email)
                    .withValue(Email.TYPE, Email.TYPE_HOME).build());
        }
        if (photo != null) {
            ops.add(data(back, Photo.CONTENT_ITEM_TYPE).withValue(Photo.PHOTO, photo).build());
        }
    }

    private static ContentProviderOperation.Builder data(int rawContact, String mimeType) {
        return ContentProviderOperation.newInsert(asSyncAdapter(Data.CONTENT_URI))
                .withValueBackReference(Data.RAW_CONTACT_ID, rawContact)
                .withValue(Data.MIMETYPE, mimeType);
    }

    private static Uri asSyncAdapter(Uri uri) {
        return uri.buildUpon().appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER,
                "true").build();
    }

    /** A 256 px square PNG. */
    private static byte[] photo() {
        Bitmap b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.rgb(200, 40, 40));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, out);
        return out.toByteArray();
    }

    private static int count(ContentResolver cr, Uri uri, String selection) {
        try (Cursor c = cr.query(uri, new String[] {"_id"}, selection, null, null)) {
            return c.getCount();
        }
    }

    private static long contactOf(ContentResolver cr, String account, String name) {
        try (Cursor c = cr.query(RawContacts.CONTENT_URI, new String[] {RawContacts.CONTACT_ID},
                RawContacts.ACCOUNT_NAME + "=? AND " + RawContacts.DISPLAY_NAME_PRIMARY + "=?",
                new String[] {account, name}, null)) {
            return c.moveToFirst() ? c.getLong(0) : -1;
        }
    }

    private static String dirty(ContentResolver cr, String name) {
        try (Cursor c = cr.query(RawContacts.CONTENT_URI, new String[] {RawContacts.DIRTY},
                RawContacts.ACCOUNT_NAME + "='Phone' AND " + RawContacts.DISPLAY_NAME_PRIMARY
                + "=?", new String[] {name}, null)) {
            return c.moveToFirst() ? c.getString(0) : "none";
        }
    }
}
