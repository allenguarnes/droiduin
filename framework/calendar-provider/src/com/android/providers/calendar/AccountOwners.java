package com.android.providers.calendar;

import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;

import com.android.providers.calendar.CalendarDatabaseHelper.Tables;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.TreeSet;

/**
 * Droiduin: the app each account's calendars belong to, for moving an app's calendars between
 * Calendar Storage (the store allowed apps share) and its private store ({@link PrivateStore},
 * {@code droiduin calendar move}) and the hub's count of them, in a table of Droiduin's own
 * ({@link #TABLE}). An account (name and type, {@code LOCAL} included) belongs to the app that
 * created its first calendar here; one that came before this table, to the app whose
 * authenticator manages its type, else to the one app the {@code mutators} of its calendars
 * and their events name (API 33's record of which apps changed a row), else to none (it never
 * moves).
 */
final class AccountOwners {
    private static final String TAG = "AccountOwners";
    /** Read by {@code droiduin calendar} (crates/droiduin) too. */
    static final String TABLE = "DroiduinAccountOwners";
    /** The provider {@code call} listing the accounts of the calling app ({@link #owned}). */
    static final String OWNED = "droiduin:owned_accounts";
    static final String NAMES = "names";
    static final String TYPES = "types";

    private AccountOwners() {}

    static void createTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE + " (account_name TEXT NOT NULL,"
                + " account_type TEXT NOT NULL, package TEXT NOT NULL,"
                + " PRIMARY KEY (account_name, account_type))");
    }

    /** A calendar of {@code name}/{@code type} was created by {@code pkg}. */
    static void record(SQLiteDatabase db, String name, String type, String pkg) {
        if (name == null || type == null || TextUtils.isEmpty(pkg)) {
            return;
        }
        db.execSQL("INSERT OR IGNORE INTO " + TABLE + " VALUES (?, ?, ?)",
                new Object[] {name, type, pkg});
    }

    /** Finds the owners of the accounts that have calendars and none recorded. */
    static void backfill(SQLiteDatabase db, Context context) {
        HashMap<String, String> authenticators = new HashMap<>();
        try {
            for (AuthenticatorDescription d
                    : AccountManager.get(context).getAuthenticatorTypes()) {
                authenticators.put(d.type, d.packageName);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "No authenticators: " + e);
        }
        ArrayList<String[]> unowned = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT DISTINCT c.account_name, c.account_type FROM "
                + Tables.CALENDARS + " c LEFT JOIN " + TABLE + " o USING (account_name,"
                + " account_type) WHERE o.package IS NULL AND c.account_name IS NOT NULL"
                + " AND c.account_type IS NOT NULL", null)) {
            while (c.moveToNext()) {
                unowned.add(new String[] {c.getString(0), c.getString(1)});
            }
        }
        for (String[] account : unowned) {
            String owner = authenticators.get(account[1]);
            if (owner == null) {
                owner = onlyMutator(db, account);
            }
            if (owner != null) {
                record(db, account[0], account[1], owner);
            }
        }
    }

    /** The one app the mutators of {@code account}'s calendars and events name, or null. */
    private static String onlyMutator(SQLiteDatabase db, String[] account) {
        TreeSet<String> apps = new TreeSet<>();
        String where = " c.account_name = ? AND c.account_type = ?";
        try (Cursor c = db.rawQuery("SELECT c.mutators FROM " + Tables.CALENDARS + " c WHERE"
                + where + " UNION SELECT e.mutators FROM " + Tables.EVENTS + " e JOIN "
                + Tables.CALENDARS + " c ON e.calendar_id = c._id WHERE" + where,
                new String[] {account[0], account[1], account[0], account[1]})) {
            while (c.moveToNext()) {
                String mutators = c.getString(0);
                if (!TextUtils.isEmpty(mutators)) {
                    for (String app : mutators.split(",")) {
                        apps.add(app.trim());
                    }
                }
            }
        }
        return apps.size() == 1 ? apps.first() : null;
    }

    /**
     * The provider call {@link #OWNED}: the accounts of {@code pkg}, which must be the caller
     * (an app learns only its own), as {@link #NAMES} and {@link #TYPES}.
     */
    static Bundle owned(SQLiteDatabase db, Context context, String caller, String pkg) {
        if (pkg == null || !pkg.equals(caller)) {
            throw new SecurityException(caller + " may list only its own accounts");
        }
        backfill(db, context);
        ArrayList<String> names = new ArrayList<>();
        ArrayList<String> types = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT account_name, account_type FROM " + TABLE
                + " WHERE package = ? ORDER BY account_type, account_name",
                new String[] {pkg})) {
            while (c.moveToNext()) {
                names.add(c.getString(0));
                types.add(c.getString(1));
            }
        }
        Bundle out = new Bundle();
        out.putStringArray(NAMES, names.toArray(new String[0]));
        out.putStringArray(TYPES, types.toArray(new String[0]));
        return out;
    }
}
