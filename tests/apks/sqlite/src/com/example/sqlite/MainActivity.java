package com.example.sqlite;

import android.app.Activity;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.CursorWrapper;
import android.database.DatabaseUtils;
import android.database.MatrixCursor;
import android.database.MergeCursor;
import android.database.SQLException;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteRawStatement;
import android.database.sqlite.SQLiteStatement;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.util.Log;

import java.io.File;
import java.util.Arrays;

/**
 * Exercises android.database.sqlite the way apps and Room use it, logging one line per check
 * under {@link #TAG} (compared by tests/framework/sqlite.sh) and timings under
 * {@code SqlitePerf}. Finishes when done.
 */
public class MainActivity extends Activity {
    static final String TAG = "Sqlite";
    private static final String PERF = "SqlitePerf";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            run();
        } catch (Throwable t) {
            Log.e(TAG, "FAILED", t);
        }
        finish();
    }

    private void run() {
        deleteDatabase("notes.db");
        File path = getDatabasePath("notes.db");
        Log.d(TAG, "path " + path.getParentFile().getName() + "/" + path.getName());

        NotesHelper v1 = new NotesHelper(this, 1);
        SQLiteDatabase db = v1.getWritableDatabase();
        Log.d(TAG, "v1 version=" + db.getVersion() + " journal="
                + DatabaseUtils.stringForQuery(db, "PRAGMA journal_mode", null)
                + " fk=" + DatabaseUtils.longForQuery(db, "PRAGMA foreign_keys", null)
                + " exists=" + path.isFile());
        long a = db.insert("notes", null, values("alpha", "first note", 1.5, new byte[] {1, 2, 3}));
        long b = db.insert("notes", null, values("beta", null, 2.25, null));
        long c = db.insert("notes", null, values("gamma", "third", 0.1, new byte[0]));
        Log.d(TAG, "insert ids " + a + "," + b + "," + c);
        v1.close();

        NotesHelper v2 = new NotesHelper(this, 2);
        db = v2.getWritableDatabase();
        Log.d(TAG, "v2 version=" + db.getVersion() + " rows="
                + DatabaseUtils.queryNumEntries(db, "notes") + " journal="
                + DatabaseUtils.stringForQuery(db, "PRAGMA journal_mode", null));
        crud(db);
        query(db);
        transactions(db);
        statements(db);
        fts(db);
        utils(db);
        errors(db);
        cursors(db);
        room(db);
        perf(db);
        v2.close();

        Log.d(TAG, "databaseList " + Arrays.asList(databaseList()).contains("notes.db"));
        Log.d(TAG, "deleteDatabase " + deleteDatabase("notes.db") + " exists=" + path.exists());
        Log.d(TAG, "done");
    }

    private static ContentValues values(String title, String body, double score, byte[] data) {
        ContentValues v = new ContentValues();
        v.put("title", title);
        v.put("body", body);
        v.put("score", score);
        v.put("data", data);
        return v;
    }

    private void crud(SQLiteDatabase db) {
        ContentValues v = new ContentValues();
        v.put("tag", "greek");
        int updated = db.update("notes", v, "score > ?", new String[] {"1"});
        long d = db.insert("notes", null, values("delta", "gone soon", 4, null));
        int deleted = db.delete("notes", "_id = ?", new String[] {String.valueOf(d)});
        long replaced = db.insertWithOnConflict("notes", null, values("alpha", "replaced", 9, null),
                SQLiteDatabase.CONFLICT_REPLACE);
        Log.d(TAG, "crud updated=" + updated + " deleted=" + deleted + " replacedId=" + replaced
                + " rows=" + DatabaseUtils.queryNumEntries(db, "notes"));
    }

    private void query(SQLiteDatabase db) {
        Cursor cur = db.rawQuery("SELECT _id, title, body, score, data, tag FROM notes"
                + " WHERE score >= ? ORDER BY title", new String[] {"0"});
        StringBuilder sb = new StringBuilder("query count=" + cur.getCount()
                + " cols=" + Arrays.toString(cur.getColumnNames()));
        while (cur.moveToNext()) {
            sb.append(" | ").append(cur.getLong(0)).append(' ').append(cur.getString(1))
                    .append(' ').append(cur.isNull(2) ? "null" : cur.getString(2))
                    .append(' ').append(cur.getDouble(3))
                    .append(' ').append(cur.getType(4))
                    .append(cur.isNull(4) ? "" : ":" + cur.getBlob(4).length)
                    .append(' ').append(cur.getString(cur.getColumnIndexOrThrow("tag")));
        }
        cur.close();
        Log.d(TAG, sb.toString());
        Cursor q = db.query("notes", new String[] {"title"}, "tag IS NULL", null, null, null,
                "title DESC", "1");
        q.moveToFirst();
        Log.d(TAG, "query() first=" + q.getString(0) + " closed=" + q.isClosed());
        q.close();
    }

    private void transactions(SQLiteDatabase db) {
        long before = DatabaseUtils.queryNumEntries(db, "notes");
        db.beginTransaction();
        try {
            db.insert("notes", null, values("rolled back", null, 0, null));
        } finally {
            db.endTransaction();
        }
        long afterRollback = DatabaseUtils.queryNumEntries(db, "notes");
        db.beginTransaction();
        try {
            db.insert("notes", null, values("committed", null, 0, null));
            db.beginTransaction();
            try {
                db.insert("notes", null, values("nested", null, 0, null));
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        Log.d(TAG, "transactions before=" + before + " afterRollback=" + afterRollback
                + " afterCommit=" + DatabaseUtils.queryNumEntries(db, "notes")
                + " inTransaction=" + db.inTransaction());
    }

    private void statements(SQLiteDatabase db) {
        SQLiteStatement insert = db.compileStatement(
                "INSERT INTO tags (note_id, name) VALUES (?, ?)");
        long first = 0;
        for (int i = 0; i < 3; i++) {
            insert.bindLong(1, 2);
            insert.bindString(2, "tag" + i);
            long id = insert.executeInsert();
            if (i == 0) {
                first = id;
            }
            insert.clearBindings();
        }
        insert.close();
        SQLiteStatement count = db.compileStatement("SELECT count(*) FROM tags WHERE note_id = ?");
        count.bindLong(1, 2);
        SQLiteStatement name = db.compileStatement("SELECT group_concat(name, '+') FROM tags");
        SQLiteStatement update = db.compileStatement("UPDATE tags SET name = upper(name)");
        Log.d(TAG, "statement firstRowId=" + first + " count=" + count.simpleQueryForLong()
                + " names=" + name.simpleQueryForString()
                + " updated=" + update.executeUpdateDelete()
                + " names=" + name.simpleQueryForString());
        count.close();
        name.close();
        update.close();
    }

    private void fts(SQLiteDatabase db) {
        db.execSQL("INSERT INTO notes_fts (title, body) SELECT title, body FROM notes");
        Cursor cur = db.rawQuery(
                "SELECT title FROM notes_fts WHERE notes_fts MATCH ? ORDER BY title",
                new String[] {"third OR replaced"});
        StringBuilder sb = new StringBuilder("fts4");
        while (cur.moveToNext()) {
            sb.append(' ').append(cur.getString(0));
        }
        cur.close();
        db.execSQL("CREATE VIRTUAL TABLE f5 USING fts5(x)");
        db.execSQL("INSERT INTO f5 VALUES ('sqlite on droiduin'), ('other text')");
        sb.append(" fts5=").append(DatabaseUtils.stringForQuery(db,
                "SELECT x FROM f5 WHERE f5 MATCH 'droiduin'", null));
        sb.append(" json=").append(DatabaseUtils.stringForQuery(db,
                "SELECT json_extract('{\"a\":[1,2,{\"b\":\"x\"}]}', '$.a[2].b')", null));
        db.execSQL("CREATE VIRTUAL TABLE rt USING rtree(id, x0, x1)");
        sb.append(" rtree=").append(DatabaseUtils.longForQuery(db, "SELECT count(*) FROM rt",
                null));
        Log.d(TAG, sb.toString());
    }

    private void utils(SQLiteDatabase db) {
        StringBuilder sb = new StringBuilder("utils");
        sb.append(" escape=").append(DatabaseUtils.sqlEscapeString("it's"));
        sb.append(" type=").append(DatabaseUtils.getSqlStatementType("  select 1"))
                .append(',').append(DatabaseUtils.getSqlStatementType("UPDATE x SET y=1"));
        sb.append(" long=").append(DatabaseUtils.longForQuery(db,
                "SELECT max(_id) FROM notes WHERE title != ?", new String[] {"nested"}));
        sb.append(" entries=").append(DatabaseUtils.queryNumEntries(db, "notes", "body IS NULL"));
        Cursor cur = db.rawQuery("SELECT title, score FROM notes WHERE title = 'beta'", null);
        cur.moveToFirst();
        ContentValues v = new ContentValues();
        DatabaseUtils.cursorRowToContentValues(cur, v);
        cur.close();
        sb.append(" row=").append(v.getAsString("title")).append('/')
                .append(v.getAsString("score"));
        sb.append(" floats=").append(DatabaseUtils.stringForQuery(db,
                "SELECT 3.14159265 || ''", null));
        Cursor f = db.rawQuery("SELECT 3.14159265, 1e20, 0.0001, 100000.0, 1234567.0, '0x1F', "
                + "' 42abc'", null);
        f.moveToFirst();
        sb.append(" getString=").append(f.getString(0)).append(',').append(f.getString(1))
                .append(',').append(f.getString(2)).append(',').append(f.getString(3))
                .append(',').append(f.getString(4))
                .append(" getLong=").append(f.getLong(5)).append(',').append(f.getLong(6));
        f.close();
        Log.d(TAG, sb.toString());
    }

    private void errors(SQLiteDatabase db) {
        StringBuilder sb = new StringBuilder("errors");
        sb.append(" insertDup=").append(db.insert("notes", null, values("beta", null, 0, null)));
        try {
            db.insertOrThrow("notes", null, values("beta", null, 0, null));
        } catch (SQLException e) {
            sb.append(' ').append(e.getClass().getSimpleName());
        }
        try {
            db.execSQL("INSERT INTO tags (note_id, name) VALUES (999, 'orphan')");
        } catch (SQLException e) {
            sb.append(' ').append(e.getClass().getSimpleName());
        }
        try {
            db.rawQuery("SELEC nonsense", null);
        } catch (SQLException e) {
            sb.append(' ').append(e.getClass().getSimpleName()).append(':')
                    .append(e.getMessage().contains("syntax error"));
        }
        CancellationSignal signal = new CancellationSignal();
        signal.cancel();
        try {
            db.rawQuery("SELECT * FROM notes", null, signal);
        } catch (OperationCanceledException e) {
            sb.append(" canceled");
        }
        Log.d(TAG, sb.toString());
    }

    private void cursors(SQLiteDatabase db) {
        MatrixCursor m = new MatrixCursor(new String[] {"_id", "name"});
        m.addRow(new Object[] {7, "matrix"});
        m.newRow().add("_id", 8).add("name", "built");
        Cursor notes = db.rawQuery("SELECT _id, title FROM notes WHERE _id = 2", null);
        Cursor merged = new MergeCursor(new Cursor[] {m, notes});
        Cursor wrapped = new CursorWrapper(merged);
        StringBuilder sb = new StringBuilder("cursors count=" + wrapped.getCount());
        while (wrapped.moveToNext()) {
            sb.append(' ').append(wrapped.getInt(0)).append(':').append(wrapped.getString(1));
        }
        wrapped.moveToPosition(1);
        sb.append(" pos1=").append(wrapped.getString(1));
        wrapped.close();
        Log.d(TAG, sb.toString());
    }

    /** The calls androidx.sqlite's framework wrappers (Room) make. */
    private void room(SQLiteDatabase db) {
        StringBuilder sb = new StringBuilder("room");
        Cursor c = db.rawQueryWithFactory((database, driver, editTable, query) -> {
            query.bindString(1, "gamma");
            return new SQLiteCursor(driver, editTable, query);
        }, "SELECT _id, title FROM notes WHERE title = ?", new String[0], "notes",
                new CancellationSignal());
        c.moveToFirst();
        sb.append(" factory=").append(c.getString(1)).append(" sqliteCursor=")
                .append(c instanceof SQLiteCursor);
        c.close();
        db.beginTransactionNonExclusive();
        try {
            SQLiteStatement s = db.compileStatement("INSERT INTO notes (title) VALUES (?)");
            s.bindString(1, "room");
            sb.append(" insertId>0=").append(s.executeInsert() > 0);
            sb.append(" yield=").append(db.yieldIfContendedSafely());
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        sb.append(" wal=").append(db.isWriteAheadLoggingEnabled());
        db.setCustomScalarFunction("reverse", s -> new StringBuilder(s).reverse().toString());
        sb.append(" udf=").append(DatabaseUtils.stringForQuery(db,
                "SELECT reverse('room')", null));
        db.beginTransaction();
        try (SQLiteRawStatement raw = db.createRawStatement(
                "SELECT count(*), max(title) FROM notes")) {
            raw.step();
            sb.append(" raw=").append(raw.getColumnInt(0)).append(',')
                    .append(raw.getColumnText(1));
        } finally {
            db.endTransaction();
        }
        sb.append(" attached=").append(db.getAttachedDbs().get(0).first)
                .append(" integrity=").append(db.isDatabaseIntegrityOk());
        Log.d(TAG, sb.toString());
    }

    private void perf(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE bench (_id INTEGER PRIMARY KEY, name TEXT, value REAL,"
                + " pad TEXT)");
        String pad = new String(new char[300]).replace('\0', 'p');
        long sum = 0;
        int rows = 0;
        for (int round = 0; round < 3; round++) {
            db.execSQL("DELETE FROM bench");
            long t0 = System.nanoTime();
            db.beginTransaction();
            try {
                SQLiteStatement s = db.compileStatement(
                        "INSERT INTO bench (_id, name, value, pad) VALUES (?, ?, ?, ?)");
                for (int i = 0; i < 10000; i++) {
                    s.bindLong(1, i);
                    s.bindString(2, "name" + i);
                    s.bindDouble(3, i * 0.5);
                    s.bindString(4, pad);
                    s.executeInsert();
                }
                s.close();
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            long t1 = System.nanoTime();
            db.beginTransaction();
            try {
                ContentValues v = new ContentValues();
                for (int i = 10000; i < 20000; i++) {
                    v.put("_id", i);
                    v.put("name", "name" + i);
                    v.put("value", i * 0.5);
                    v.put("pad", pad);
                    db.insert("bench", null, v);
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            long t2 = System.nanoTime();
            Cursor cur = db.rawQuery("SELECT _id, name, value, pad FROM bench WHERE _id < 10000",
                    null);
            sum = 0;
            rows = 0;
            while (cur.moveToNext()) {
                sum += cur.getLong(0) + cur.getString(1).length() + (long) cur.getDouble(2)
                        + cur.getString(3).length();
                rows++;
            }
            cur.close();
            long t3 = System.nanoTime();
            Log.d(PERF, "round " + round + ": insert 10k compiled " + ms(t1 - t0)
                    + " ms, insert 10k ContentValues " + ms(t2 - t1) + " ms, scan 10k "
                    + ms(t3 - t2) + " ms");
        }
        Log.d(TAG, "perf rows=" + rows + " checksum=" + sum);
    }

    private static String ms(long nanos) {
        return String.format(java.util.Locale.ROOT, "%.1f", nanos / 1e6);
    }
}
