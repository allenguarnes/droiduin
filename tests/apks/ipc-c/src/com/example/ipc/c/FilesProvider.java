package com.example.ipc.c;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * Not exported: other apps reach it only with a URI grant. A query answers with the URI's last
 * segment, an insert with the URI plus the value of "v", a call with its method, argument and
 * this process's name (OwnService, from :own).
 */
public class FilesProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args,
            String sortOrder) {
        MatrixCursor c = new MatrixCursor(new String[] {"name"});
        c.addRow(new Object[] {uri.getLastPathSegment()});
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return uri.buildUpon().appendPath(values.getAsString("v")).build();
    }

    @Override
    public android.os.Bundle call(String method, String arg, android.os.Bundle extras) {
        android.os.Bundle answer = new android.os.Bundle();
        answer.putString("answer", method + ":" + arg + "@" + android.os.Process.myProcessName());
        return answer;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }
}
