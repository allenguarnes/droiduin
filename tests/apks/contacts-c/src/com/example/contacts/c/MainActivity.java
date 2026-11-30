package com.example.contacts.c;

import android.app.Activity;
import android.content.ContentProviderOperation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.GroupMembership;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.Groups;
import android.provider.ContactsContract.RawContacts;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.TreeSet;

/**
 * A contacts app, run as com.example.contacts.c or .d: with the extra {@code mode=write}, it
 * writes, as the sync adapter of an account of its own ("Local <package>", its type the
 * package), a group named after its package and a contact named after it with a phone number,
 * a 256 px photo and a membership in that group, then a call from a number of its own; with
 * {@code mode=list}, it logs the contacts (with their display photos' widths), groups and
 * calls it sees.
 */
public class MainActivity extends Activity {
    static final String TAG = "ConC";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            if ("write".equals(getIntent().getStringExtra("mode"))) {
                write(getContentResolver());
            } else {
                list(getContentResolver());
            }
        } catch (Exception e) {
            Log.d(TAG, "error " + e);
        }
        Log.d(TAG, "done");
        finish();
    }

    private String app() {
        return getPackageName().substring(getPackageName().lastIndexOf('.') + 1);
    }

    private static Uri asSyncAdapter(Uri uri) {
        return uri.buildUpon().appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER,
                "true").build();
    }

    private void write(ContentResolver cr) throws Exception {
        String app = app();
        String account = "Local " + getPackageName();
        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        ops.add(ContentProviderOperation.newInsert(asSyncAdapter(Groups.CONTENT_URI))
                .withValue(Groups.ACCOUNT_NAME, account)
                .withValue(Groups.ACCOUNT_TYPE, getPackageName())
                .withValue(Groups.TITLE, "Group " + app)
                .withValue(Groups.GROUP_VISIBLE, 1).build());
        ops.add(ContentProviderOperation.newInsert(asSyncAdapter(RawContacts.CONTENT_URI))
                .withValue(RawContacts.ACCOUNT_NAME, account)
                .withValue(RawContacts.ACCOUNT_TYPE, getPackageName())
                .withValue(RawContacts.SOURCE_ID, "contact-" + app).build());
        ops.add(data(StructuredName.CONTENT_ITEM_TYPE)
                .withValue(StructuredName.DISPLAY_NAME, "Contact " + app).build());
        ops.add(data(Phone.CONTENT_ITEM_TYPE).withValue(Phone.NUMBER, number())
                .withValue(Phone.TYPE, Phone.TYPE_MOBILE).build());
        ops.add(data(Photo.CONTENT_ITEM_TYPE).withValue(Photo.PHOTO, photo()).build());
        ops.add(data(GroupMembership.CONTENT_ITEM_TYPE)
                .withValueBackReference(GroupMembership.GROUP_ROW_ID, 0).build());
        cr.applyBatch(ContactsContract.AUTHORITY, ops);

        ContentValues call = new ContentValues();
        call.put(Calls.NUMBER, number());
        call.put(Calls.TYPE, Calls.INCOMING_TYPE);
        call.put(Calls.DATE, System.currentTimeMillis());
        call.put(Calls.DURATION, 7);
        Uri calls = cr.insert(Calls.CONTENT_URI, call);
        Log.d(TAG, "wrote contact=" + (count(cr, RawContacts.CONTENT_URI) > 0)
                + " call=" + (calls != null));
    }

    /** The data row of the raw contact the batch inserted second. */
    private static ContentProviderOperation.Builder data(String mimeType) {
        return ContentProviderOperation.newInsert(asSyncAdapter(Data.CONTENT_URI))
                .withValueBackReference(Data.RAW_CONTACT_ID, 1)
                .withValue(Data.MIMETYPE, mimeType);
    }

    private String number() {
        return "555010" + (app().equals("c") ? 1 : 2);
    }

    private static byte[] photo() {
        Bitmap b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.rgb(40, 120, 200));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, out);
        return out.toByteArray();
    }

    private void list(ContentResolver cr) {
        TreeSet<String> contacts = new TreeSet<>();
        try (Cursor c = cr.query(Contacts.CONTENT_URI,
                new String[] {Contacts._ID, Contacts.DISPLAY_NAME}, null, null, null)) {
            while (c.moveToNext()) {
                Uri contact = ContentUris.withAppendedId(Contacts.CONTENT_URI, c.getLong(0));
                contacts.add(c.getString(1) + ":" + width(
                        Contacts.openContactPhotoInputStream(cr, contact, true)));
            }
        }
        TreeSet<String> groups = new TreeSet<>();
        try (Cursor c = cr.query(Groups.CONTENT_URI, new String[] {Groups.TITLE},
                Groups.DELETED + "=0", null, null)) {
            while (c.moveToNext()) {
                groups.add(c.getString(0));
            }
        }
        TreeSet<String> calls = new TreeSet<>();
        try (Cursor c = cr.query(Calls.CONTENT_URI, new String[] {Calls.NUMBER}, null, null,
                null)) {
            while (c.moveToNext()) {
                calls.add(c.getString(0));
            }
        }
        Log.d(TAG, "sees contacts=" + String.join(",", contacts) + " groups="
                + String.join(",", groups) + " calls=" + String.join(",", calls));
    }

    private static int count(ContentResolver cr, Uri uri) {
        try (Cursor c = cr.query(uri, new String[] {"_id"}, null, null, null)) {
            return c.getCount();
        }
    }

    /** The width of the image {@code in} holds; -1 without one. */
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
            } catch (IOException e) {
                // Read already.
            }
        }
    }
}
