package com.example.ipc.c;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;

/** Two notes to read (READ_NOTES), none to write (WRITE_NOTES), and a file. */
public class NotesProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args,
            String sortOrder) {
        MatrixCursor c = new MatrixCursor(new String[] {"_id", "text", "caller", "package"});
        if ("big".equals(uri.getLastPathSegment())) {
            // 3000 rows of 400 characters: about 2.4 MB in a parcel.
            StringBuilder pad = new StringBuilder();
            while (pad.length() < 400) {
                pad.append('x');
            }
            for (int i = 0; i < 3000; i++) {
                String text = (i + ":" + pad).substring(0, 400);
                c.addRow(new Object[] {(long) i, text, Binder.getCallingUid(), getCallingPackage()});
            }
            return c;
        }
        c.addRow(new Object[] {1L, "hello", Binder.getCallingUid(), getCallingPackage()});
        c.addRow(new Object[] {2L, "world", Binder.getCallingUid(), getCallingPackage()});
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return Uri.withAppendedPath(uri, "3");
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
        return "vnd.android.cursor.dir/vnd.example.note";
    }

    /**
     * "process": this process's token (its start time), to tell one run from the next;
     * "late": enables {@link LateProvider} (arg "1") or gives it its manifest state again.
     */
    @Override
    public android.os.Bundle call(String method, String arg, android.os.Bundle extras) {
        if ("late".equals(method)) {
            getContext().getPackageManager().setComponentEnabledSetting(
                    new android.content.ComponentName(getContext(), LateProvider.class),
                    "1".equals(arg) ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    PackageManager.DONT_KILL_APP);
            return null;
        }
        if (!"process".equals(method)) {
            return null;
        }
        android.os.Bundle b = new android.os.Bundle();
        b.putLong("token", STARTED);
        return b;
    }

    private static final long STARTED = System.nanoTime();

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = new File(getContext().getFilesDir(), "note.txt");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write("file from c".getBytes("UTF-8"));
        } catch (IOException e) {
            throw new FileNotFoundException(e.toString());
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }
}
