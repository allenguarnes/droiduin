package droiduin.app;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.content.ContentProvider;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.function.Function;

/**
 * The app each account's data belongs to in a store every allowed app shares (Calendar
 * Storage's calendars, Contacts Storage's contacts), for moving an app's data between that
 * store and its private one ({@link PrivateStores}, {@code droiduin calendar|contacts move})
 * and the hub's count of it, in a table of Droiduin's own in the store's database
 * ({@link #TABLE}). An account (name and type) belongs to the app that created its first row
 * there ({@link #record}); one that came before the table, to the app whose authenticator
 * manages its type, else to what the store's own rule finds ({@link #backfill}), else to none
 * (it never moves). The code of both storages links to this class in the framework.
 */
public final class StoreOwners {
    private static final String TAG = "StoreOwners";
    /** Read by {@code droiduin calendar|contacts} (crates/droiduin's private_stores) too. */
    public static final String TABLE = "DroiduinAccountOwners";
    /** The provider {@code call} listing the accounts of the calling app ({@link #owned}). */
    public static final String OWNED = "droiduin:owned_accounts";
    private static final String NAMES = "names";
    private static final String TYPES = "types";

    private StoreOwners() {}

    public static void createTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE + " (account_name TEXT NOT NULL,"
                + " account_type TEXT NOT NULL, package TEXT NOT NULL,"
                + " PRIMARY KEY (account_name, account_type))");
    }

    /** Data of account {@code name}/{@code type} was created by {@code pkg}. */
    public static void record(SQLiteDatabase db, String name, String type, String pkg) {
        if (name == null || type == null || TextUtils.isEmpty(pkg)) {
            return;
        }
        db.execSQL("INSERT OR IGNORE INTO " + TABLE + " VALUES (?, ?, ?)",
                new Object[] {name, type, pkg});
    }

    /**
     * Finds the owners of the accounts {@code unowned} (a query of name and type, joined with
     * {@link #TABLE} so it lists only those without one) returns: the app whose authenticator
     * manages the type, else {@code fallback}'s answer for {@code [name, type]} (null: none).
     */
    public static void backfill(SQLiteDatabase db, Context context, String unowned,
            Function<String[], String> fallback) {
        HashMap<String, String> authenticators = new HashMap<>();
        try {
            for (AuthenticatorDescription d
                    : AccountManager.get(context).getAuthenticatorTypes()) {
                authenticators.put(d.type, d.packageName);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "No authenticators: " + e);
        }
        ArrayList<String[]> accounts = new ArrayList<>();
        try (Cursor c = db.rawQuery(unowned, null)) {
            while (c.moveToNext()) {
                accounts.add(new String[] {c.getString(0), c.getString(1)});
            }
        }
        for (String[] account : accounts) {
            String owner = authenticators.get(account[1]);
            if (owner == null && fallback != null) {
                owner = fallback.apply(account);
            }
            if (owner != null) {
                record(db, account[0], account[1], owner);
            }
        }
    }

    /**
     * The provider call {@link #OWNED}: the accounts of {@code pkg}, which must be the caller
     * (an app learns only its own). Its store backfills first.
     */
    public static Bundle owned(SQLiteDatabase db, String caller, String pkg) {
        if (pkg == null || !pkg.equals(caller)) {
            throw new SecurityException(caller + " may list only its own accounts");
        }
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

    /** The accounts the shared store {@code shared} (of {@code authority}) gives {@code pkg}. */
    public static List<Account> ownedBy(ContentProvider shared, String authority, String pkg) {
        Bundle b = shared.call(authority, OWNED, pkg, null);
        ArrayList<Account> out = new ArrayList<>();
        String[] names = b.getStringArray(NAMES);
        String[] types = b.getStringArray(TYPES);
        for (int i = 0; i < names.length; i++) {
            out.add(new Account(names[i], types[i]));
        }
        return out;
    }
}
