package com.example.sqlite;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

/**
 * Version 1 creates {@code notes} and {@code tags}; version 2 adds a column and an FTS index
 * and turns on write-ahead logging (as Room does).
 */
class NotesHelper extends SQLiteOpenHelper {
    private final int mVersion;

    NotesHelper(Context context, int version) {
        super(context, "notes.db", null, version);
        mVersion = version;
        setWriteAheadLoggingEnabled(version >= 2);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        Log.d(MainActivity.TAG, "onCreate v" + mVersion + " inTransaction=" + db.inTransaction());
        db.execSQL("CREATE TABLE notes (_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " title TEXT NOT NULL UNIQUE, body TEXT, score REAL, data BLOB)");
        db.execSQL("CREATE TABLE tags (note_id INTEGER NOT NULL REFERENCES notes(_id),"
                + " name TEXT)");
        if (mVersion >= 2) {
            onUpgrade(db, 1, mVersion);
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        Log.d(MainActivity.TAG, "onUpgrade " + oldVersion + "->" + newVersion
                + " inTransaction=" + db.inTransaction());
        db.execSQL("ALTER TABLE notes ADD COLUMN tag TEXT");
        db.execSQL("CREATE VIRTUAL TABLE notes_fts USING fts4(title, body)");
    }

    @Override
    public void onOpen(SQLiteDatabase db) {
        Log.d(MainActivity.TAG, "onOpen v" + db.getVersion());
    }
}
