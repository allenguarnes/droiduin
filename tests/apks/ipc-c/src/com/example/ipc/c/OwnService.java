package com.example.ipc.c;

import android.app.Service;
import android.content.AttributionSource;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.util.Log;

/**
 * In a process of its own (:own): its binder answers with that process's name and pid, and
 * with what ipc-c's FilesProvider, in the main process, gives this process: through the
 * resolver, and through the provider's hidden {@code android.content.IContentProvider}
 * (ContentResolver's hidden {@code acquireProvider}, by reflection) its query, call and insert.
 */
public class OwnService extends Service {
    @Override
    public void onCreate() {
        Log.d(EchoService.TAG, "OwnService onCreate " + Process.myProcessName());
    }

    @Override
    public IBinder onBind(Intent intent) {
        return new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                String name = null;
                Cursor c = getContentResolver().query(
                        Uri.parse("content://com.example.ipc.c.files/from-own"), null, null,
                        null, null);
                if (c != null && c.moveToFirst()) {
                    name = c.getString(0);
                    c.close();
                }
                reply.writeString(Process.myProcessName() + " " + Process.myPid() + " " + name
                        + " " + throughIContentProvider());
                return true;
            }
        };
    }

    /** {@code <query>,<call>,<insert>} through FilesProvider's IContentProvider. */
    private String throughIContentProvider() {
        String authority = "com.example.ipc.c.files";
        Uri uri = Uri.parse("content://" + authority + "/from-icp");
        try {
            Class<?> icp = Class.forName("android.content.IContentProvider");
            ContentResolver resolver = getContentResolver();
            Object provider = ContentResolver.class.getMethod("acquireProvider", String.class)
                    .invoke(resolver, authority);
            AttributionSource source = getAttributionSource();
            Cursor c = (Cursor) icp.getMethod("query", AttributionSource.class, Uri.class,
                    String[].class, Bundle.class,
                    Class.forName("android.os.ICancellationSignal"))
                    .invoke(provider, source, uri, null, null, null);
            String queried = c != null && c.moveToFirst() ? c.getString(0) : null;
            if (c != null) {
                c.close();
            }
            Bundle called = (Bundle) icp.getMethod("call", AttributionSource.class,
                    String.class, String.class, String.class, Bundle.class)
                    .invoke(provider, source, authority, "ping", "x", null);
            ContentValues values = new ContentValues();
            values.put("v", "new");
            Uri inserted = (Uri) icp.getMethod("insert", AttributionSource.class, Uri.class,
                    ContentValues.class, Bundle.class)
                    .invoke(provider, source, uri, values, null);
            ContentResolver.class.getMethod("releaseProvider", icp).invoke(resolver, provider);
            return queried + "," + (called != null ? called.getString("answer") : null) + ","
                    + (inserted != null ? inserted.getLastPathSegment() : null);
        } catch (Throwable t) {
            return "failed:" + t;
        }
    }
}
