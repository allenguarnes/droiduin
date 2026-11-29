package com.example.ipc.c;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * Disabled in the manifest: enabled at runtime, as Meta's apps enable their exported
 * providers ({@link NotesProvider}'s "late" call), and created then, in the running process.
 */
public class LateProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args,
            String sortOrder) {
        MatrixCursor c = new MatrixCursor(new String[] {"text", "package"});
        c.addRow(new Object[] {"late from c", getCallingPackage()});
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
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
