package com.android.providers.calendar;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.text.TextUtils;

import com.android.providers.calendar.CalendarDatabaseHelper.Tables;

import droiduin.app.StoreOwners;

import java.util.TreeSet;

/**
 * Droiduin: the app each account's calendars belong to in Calendar Storage
 * ({@link StoreOwners}, which keeps the table): the app that created the account's first
 * calendar here; for an account that came before the table, the app whose authenticator
 * manages its type, else the one app the {@code mutators} of its calendars and their events
 * name (API 33's record of which apps changed a row), else none (it never moves).
 */
final class AccountOwners {
    private AccountOwners() {}

    /** Finds the owners of the accounts that have calendars and none recorded. */
    static void backfill(SQLiteDatabase db, Context context) {
        StoreOwners.backfill(db, context, "SELECT DISTINCT c.account_name, c.account_type FROM "
                + Tables.CALENDARS + " c LEFT JOIN " + StoreOwners.TABLE + " o USING"
                + " (account_name, account_type) WHERE o.package IS NULL"
                + " AND c.account_name IS NOT NULL AND c.account_type IS NOT NULL",
                account -> onlyMutator(db, account));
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

    /** The provider call {@link StoreOwners#OWNED}: the calling app's accounts. */
    static Bundle owned(SQLiteDatabase db, Context context, String caller, String pkg) {
        if (pkg != null && pkg.equals(caller)) {
            backfill(db, context);
        }
        return StoreOwners.owned(db, caller, pkg);
    }
}
