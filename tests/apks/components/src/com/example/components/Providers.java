package com.example.components;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;

/** The app's content providers. */
final class Providers {
    private Providers() {}

    /** Logs its creation; nothing else. */
    abstract static class Logging extends ContentProvider {
        @Override
        public void attachInfo(Context context, ProviderInfo info) {
            Log.d(App.TAG, "provider attach " + getClass().getSimpleName() + " order="
                    + info.initOrder + " appContext=" + (context.getApplicationContext() != null));
            super.attachInfo(context, info);
        }

        @Override
        public boolean onCreate() {
            Log.d(App.TAG, "provider onCreate " + getClass().getSimpleName()
                    + " context=" + (getContext() != null));
            return true;
        }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection, String[] args,
                String sort) {
            return null;
        }

        @Override
        public String getType(Uri uri) {
            return null;
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return null;
        }

        @Override
        public int delete(Uri uri, String selection, String[] args) {
            return 0;
        }

        @Override
        public int update(Uri uri, ContentValues values, String selection, String[] args) {
            return 0;
        }
    }

    public static final class Early extends Logging {}

    public static final class Disabled extends Logging {}

    /** An in-memory table of names. */
    public static final class Data extends Logging {
        private final ArrayList<String> mNames = new ArrayList<>();

        @Override
        public Cursor query(Uri uri, String[] projection, String selection, String[] args,
                String sort) {
            MatrixCursor c = new MatrixCursor(new String[] {"_id", "name"});
            for (int i = 0; i < mNames.size(); i++) {
                if (selection == null || mNames.get(i).equals(args[0])) {
                    c.addRow(new Object[] {i + 1, mNames.get(i)});
                }
            }
            return c;
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            mNames.add(values.getAsString("name"));
            getContext().getContentResolver().notifyChange(uri, null);
            return Uri.withAppendedPath(uri, String.valueOf(mNames.size()));
        }

        @Override
        public String getType(Uri uri) {
            return "vnd.android.cursor.dir/vnd.example.name";
        }

        /** Blobs through openAssetFile alone, no openFile (as Google Keep's provider). */
        @Override
        public android.content.res.AssetFileDescriptor openAssetFile(Uri uri, String mode)
                throws FileNotFoundException {
            File file = new File(getContext().getFilesDir(), "blob-" + uri.getLastPathSegment());
            return new android.content.res.AssetFileDescriptor(
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode)), 0, -1);
        }

        @Override
        public Bundle call(String method, String arg, Bundle extras) {
            Bundle out = new Bundle();
            out.putString("echo", method + ":" + arg);
            return out;
        }
    }

    /** Serves files of the app's files dir, like androidx FileProvider without AndroidX. */
    public static final class Files extends Logging {
        @Override
        public void attachInfo(Context context, ProviderInfo info) {
            super.attachInfo(context, info);
            if (info.exported || !info.grantUriPermissions) {
                throw new SecurityException("must be unexported and grant URI permissions");
            }
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            File file = new File(getContext().getFilesDir(), uri.getLastPathSegment());
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode));
        }

        @Override
        public String getType(Uri uri) {
            return "text/plain";
        }
    }
}
