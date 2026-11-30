package com.android.providers.contacts;

import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.content.ContentProvider;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.ProviderInfo;
import android.provider.CallLog;
import android.provider.ContactsContract;

import java.io.File;

/**
 * Droiduin: Contacts Storage's providers as the private stores of an app allowed its contacts
 * or call log privately, which the framework ({@code droiduin.app.PrivateStores}) runs in the
 * app's own process: the same code over databases in a directory of the app's data dir
 * ({@code contacts2.db}, {@code profile.db}, {@code calllog.db}, the photo store's
 * {@code photos/}), its context the app's ({@link StoreContext}). Contacts Storage sets no
 * alarm and schedules no job, so neither do these. Not part of Contacts Storage itself.
 */
public final class PrivateStore {
    private PrivateStore() {}

    /**
     * A private store over {@code dir}, attached to {@code app}: the call log's for
     * {@code authority} {@code call_log}, else the contacts'.
     */
    public static ContentProvider open(Context app, File dir, String authority) {
        StoreContext context = new StoreContext(app, dir);
        ProviderInfo info = new ProviderInfo();
        info.packageName = app.getPackageName();
        ContentProvider provider;
        if (CallLog.AUTHORITY.equals(authority)) {
            provider = new CallLogProvider();
            info.authority = CallLog.AUTHORITY;
            info.readPermission = "android.permission.READ_CALL_LOG";
            info.writePermission = "android.permission.WRITE_CALL_LOG";
        } else {
            provider = new ContactsProvider2();
            info.authority = "contacts;" + ContactsContract.AUTHORITY;
            info.readPermission = "android.permission.READ_CONTACTS";
            info.writePermission = "android.permission.WRITE_CONTACTS";
        }
        info.name = provider.getClass().getName();
        provider.attachInfo(context, info);
        return provider;
    }

    /** Whether {@code context} is a private store's: an app's, which sees only its accounts. */
    static boolean isPrivate(Context context) {
        return context instanceof StoreContext;
    }

    /**
     * Whether the accounts of {@code type} may be out of the sight of the store of
     * {@code context}: a private store's sees only the accounts its app may, so an account of
     * a type the app's own authenticators don't manage may just be hidden from it, not gone.
     */
    static boolean outOfSight(Context context, String type) {
        if (!isPrivate(context)) {
            return false;
        }
        for (AuthenticatorDescription d : AccountManager.get(context).getAuthenticatorTypes()) {
            if (context.getPackageName().equals(d.packageName) && d.type.equals(type)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Moves the app's data of {@code authority} (its contacts, or its call log for
     * {@code call_log}) to {@code own}, its private store, from {@code shared}
     * ({@code toPrivate}), or back. The summary.
     */
    public static String move(Context app, String authority, ContentProvider own,
            ContentProvider shared, boolean toPrivate) {
        if (CallLog.AUTHORITY.equals(authority)) {
            return StoreMove.moveCalls(own, shared, toPrivate);
        }
        return StoreMove.moveContacts(app.getPackageName(), own, shared, toPrivate);
    }

    /**
     * The app's context as the stores see it: their databases and files (the photo stores)
     * in the store's directory, their preferences apart from the app's.
     */
    private static final class StoreContext extends ContextWrapper {
        private final File mDir;

        StoreContext(Context app, File dir) {
            super(app);
            mDir = dir;
        }

        @Override
        public File getDatabasePath(String name) {
            mDir.mkdirs();
            return new File(mDir, name);
        }

        @Override
        public boolean deleteDatabase(String name) {
            return android.database.sqlite.SQLiteDatabase.deleteDatabase(getDatabasePath(name));
        }

        @Override
        public File getFilesDir() {
            mDir.mkdirs();
            return mDir;
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            // Never the app's own (the default preferences carry the app's name).
            return super.getSharedPreferences(mDir.getName() + "." + name, mode);
        }
    }
}
