package droiduin.app;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * Android's account chooser (AOSP {@code ChooseTypeAndAccountActivity}) for
 * {@link AccountManager#newChooseAccountIntent}: Droiduin shows it outside the app, in a
 * window and process of its own (as Android's system activity: the app can't pick for the
 * user), listing the accounts the intent allows ({@code allowableAccounts},
 * {@code allowableAccountTypes}) that the caller sees or that the user may make visible to it
 * (Android 8 visibility: another app's accounts are hidden from it until the user picks one
 * there), plus "Add account" when exactly one allowed type has an authenticator. The pick
 * becomes visible to the caller, as AOSP, and returns {@code RESULT_OK} with
 * {@link AccountManager#KEY_ACCOUNT_NAME} and {@link AccountManager#KEY_ACCOUNT_TYPE};
 * cancelling, {@code RESULT_CANCELED}. As Android 15, the user is always asked, even for one
 * account; with no account and one addable type it goes straight to adding one
 * ({@link AccountManager#addAccount} from the caller's activity, so the authenticator's own
 * screens show), and the account added becomes visible to the caller.
 *
 * <p>The chooser stands in for AOSP's dialog activity over the caller
 * ({@link ActivityTask#startOutside}): the caller pauses until the answer, which it gets
 * before {@code onResume}.
 */
public final class AccountChooser {
    static {
        droiduin.Native.bind(AccountChooser.class);
    }

    private static final String TAG = "AccountChooser";
    /** The component {@link AccountManager#newChooseAccountIntent} names. */
    private static final String CLASS = "android.accounts.ChooseTypeAndAccountActivity";

    private AccountChooser() {}

    static boolean handles(Intent intent) {
        ComponentName c = intent.getComponent();
        return c != null && "android".equals(c.getPackageName()) && CLASS.equals(c.getClassName());
    }

    static void start(Intent intent, Activity caller, int requestCode) {
        if (caller == null) {
            Log.w(TAG, "No activity to choose an account in");
            return;
        }
        String addType = addableType(AccountManager.get(caller),
                intent.getStringArrayExtra("allowableAccountTypes"));
        ActivityTask.Outside chooser = ActivityTask.startOutside(caller, requestCode, false);
        Thread choosing = new Thread(() -> choose(intent, caller, chooser, addType),
                "AccountChooser");
        choosing.setDaemon(true);
        choosing.start();
    }

    /** Off the main thread: waits for the user. */
    private static void choose(Intent intent, Activity caller, ActivityTask.Outside chooser,
            String addType) {
        ArrayList<Account> allowable = intent.getParcelableArrayListExtra("allowableAccounts");
        String[] pairs = null;
        if (allowable != null) {
            pairs = new String[allowable.size() * 2];
            for (int i = 0; i < allowable.size(); i++) {
                pairs[2 * i] = allowable.get(i).type;
                pairs[2 * i + 1] = allowable.get(i).name;
            }
        }
        String[] choice;
        try {
            choice = nativeChoose(intent.getStringExtra("descriptionTextOverride"), addType,
                    intent.getStringArrayExtra("allowableAccountTypes"), pairs);
        } catch (UnsatisfiedLinkError e) {
            choice = null;
        }
        if (choice != null && choice.length == 3) {
            Log.i(TAG, "Picked an account");
            Account picked = new Account(choice[2], choice[1]);
            deliver(chooser, picked);
        } else if (choice != null && choice.length == 1 && addType != null) {
            caller.runOnUiThread(() -> add(intent, caller, chooser, addType));
        } else {
            Log.i(TAG, "No account chosen");
            chooser.finish(Activity.RESULT_CANCELED, null);
        }
    }

    /** The one allowed type with an authenticator, or null. */
    private static String addableType(AccountManager am, String[] types) {
        String found = null;
        for (android.accounts.AuthenticatorDescription d : am.getAuthenticatorTypes()) {
            if (types == null || Arrays.asList(types).contains(d.type)) {
                if (found != null) {
                    return null;
                }
                found = d.type;
            }
        }
        return found;
    }

    /** Adds an account of {@code type}; AOSP's chooser stays (the caller paused) meanwhile. */
    private static void add(Intent intent, Activity caller, ActivityTask.Outside chooser,
            String type) {
        Bundle options = intent.getBundleExtra("addAccountOptions");
        AccountManager.get(caller).addAccount(type, intent.getStringExtra("authTokenType"),
                intent.getStringArrayExtra("addAccountRequiredFeatures"), options, caller,
                future -> {
                    try {
                        Bundle result = future.getResult();
                        String name = result.getString(AccountManager.KEY_ACCOUNT_NAME);
                        String added = result.getString(AccountManager.KEY_ACCOUNT_TYPE);
                        if (name != null && added != null) {
                            Account a = new Account(name, added);
                            new Thread(() -> {
                                if (!added(a)) {
                                    Log.w(TAG, "The added account is not visible to the app");
                                }
                                deliver(chooser, a);
                            }, "AccountChooser").start();
                            return;
                        }
                    } catch (android.accounts.OperationCanceledException
                            | android.accounts.AuthenticatorException | java.io.IOException
                            | RuntimeException e) {
                        Log.i(TAG, "No account added: " + e);
                    }
                    chooser.finish(Activity.RESULT_CANCELED, null);
                }, null);
    }

    /**
     * Android's "grant credentials" prompt (AOSP {@code GrantCredentialsPermissionActivity}),
     * shown outside the app, waiting for the user: whether the user let the app have account
     * {@code name}'s (type {@code type}) tokens of {@code tokenType}, which the system then
     * records.
     */
    public static boolean grantCredentials(String type, String name, String tokenType) {
        try {
            return nativeGrantCredentials(type, name, tokenType != null ? tokenType : "");
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    /** Makes the account the user added visible to the app; whether it did. */
    private static boolean added(Account a) {
        try {
            return nativeAdded(a.type, a.name);
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    private static void deliver(ActivityTask.Outside chooser, Account a) {
        Intent data = new Intent()
                .putExtra(AccountManager.KEY_ACCOUNT_NAME, a.name)
                .putExtra(AccountManager.KEY_ACCOUNT_TYPE, a.type);
        chooser.finish(Activity.RESULT_OK, data);
    }

    /**
     * Droiduin's chooser for the app ({@code accounts} as type, name pairs; null arrays allow
     * any), waiting for the user: {@code {"account", type, name}}, {@code {"add"}}, or an empty
     * array when cancelled.
     */
    private static native String[] nativeChoose(String title, String addType, String[] types,
            String[] accounts);

    private static native boolean nativeAdded(String type, String name);

    private static native boolean nativeGrantCredentials(String type, String name,
            String tokenType);
}
