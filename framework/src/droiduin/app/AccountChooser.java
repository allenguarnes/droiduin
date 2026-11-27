package droiduin.app;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Android's account chooser (AOSP {@code ChooseTypeAndAccountActivity}) for
 * {@link AccountManager#newChooseAccountIntent}: shown in the caller's window as a
 * DeviceDefault alert dialog in the system's night mode, listing the accounts the intent
 * allows ({@code allowableAccounts}, {@code allowableAccountTypes}) that the caller sees or
 * that the user may make visible to it (Android 8 visibility: another app's accounts are
 * hidden from it until the user picks one here), plus "Add account" when exactly one allowed
 * type has an authenticator. Picking one makes it visible to the caller, as AOSP, and returns
 * {@code RESULT_OK} with {@link AccountManager#KEY_ACCOUNT_NAME} and
 * {@link AccountManager#KEY_ACCOUNT_TYPE}; cancelling, {@code RESULT_CANCELED}. As Android 15,
 * the user is always asked, even for one account; with no account and one addable type it
 * goes straight to adding one ({@link AccountManager#addAccount} from the caller's activity,
 * so the authenticator's own screens show). droiduin-system lists the accounts and records
 * the pick for the caller's uid; unlike AOSP's system activity, this one runs in the app.
 */
final class AccountChooser {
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
        caller.runOnUiThread(() -> choose(intent, caller, requestCode));
    }

    private static void choose(Intent intent, Activity caller, int requestCode) {
        AccountManager am = AccountManager.get(caller);
        ArrayList<Account> allowable = intent.getParcelableArrayListExtra("allowableAccounts");
        String[] types = intent.getStringArrayExtra("allowableAccountTypes");
        List<Account> accounts = new ArrayList<>();
        for (Account a : choosable()) {
            if ((allowable == null || allowable.contains(a))
                    && (types == null || Arrays.asList(types).contains(a.type))) {
                accounts.add(a);
            }
        }
        String addType = addableType(am, types);
        if (accounts.isEmpty() && addType != null) {
            add(intent, caller, requestCode, addType);
            return;
        }
        boolean night = (caller.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        AlertDialog.Builder b = new AlertDialog.Builder(caller, night
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
        int n = accounts.size() + (addType != null ? 1 : 0);
        CharSequence[] items = new CharSequence[n];
        for (int i = 0; i < accounts.size(); i++) {
            items[i] = accounts.get(i).name;
        }
        if (addType != null) {
            items[n - 1] = "Add account";
        }
        String title = intent.getStringExtra("descriptionTextOverride");
        boolean[] answered = new boolean[1];
        b.setTitle(title != null ? title : "Choose an account")
                .setItems(items, (d, which) -> {
                    answered[0] = true;
                    if (which < accounts.size()) {
                        chosen(caller, requestCode, accounts.get(which));
                    } else {
                        add(intent, caller, requestCode, addType);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> {
                    if (!answered[0]) {
                        ActivityTask.postResult(caller, requestCode, Activity.RESULT_CANCELED,
                                null);
                    }
                })
                .show();
        if (Log.DIAGNOSTICS) {
            Log.i(TAG, "Choosing among " + accounts.size() + " accounts");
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

    private static void add(Intent intent, Activity caller, int requestCode, String type) {
        Bundle options = intent.getBundleExtra("addAccountOptions");
        AccountManager.get(caller).addAccount(type, intent.getStringExtra("authTokenType"),
                intent.getStringArrayExtra("addAccountRequiredFeatures"), options, caller,
                future -> {
                    try {
                        Bundle result = future.getResult();
                        String name = result.getString(AccountManager.KEY_ACCOUNT_NAME);
                        String added = result.getString(AccountManager.KEY_ACCOUNT_TYPE);
                        if (name != null && added != null) {
                            chosen(caller, requestCode, new Account(name, added));
                            return;
                        }
                    } catch (android.accounts.OperationCanceledException
                            | android.accounts.AuthenticatorException | java.io.IOException
                            | RuntimeException e) {
                        Log.i(TAG, "No account added: " + e);
                    }
                    ActivityTask.postResult(caller, requestCode, Activity.RESULT_CANCELED, null);
                }, null);
    }

    /** The accounts the caller sees or the user may make visible to it. */
    private static List<Account> choosable() {
        List<Account> out = new ArrayList<>();
        android.os.Parcel p = android.os.Parcel.obtain();
        try {
            android.os.Parcel reply = AmClient.call(AmClient.ACCOUNTS_CHOOSABLE, p);
            try {
                for (int n = reply.readInt(); n > 0; n--) {
                    String name = reply.readString();
                    out.add(new Account(name, reply.readString()));
                }
            } finally {
                reply.recycle();
            }
        } catch (android.os.RemoteException e) {
            Log.w(TAG, "Accounts not read: " + e);
        } finally {
            p.recycle();
        }
        return out;
    }

    /** The user picked {@code a}: visible to the caller from now on. */
    private static void chosen(Activity caller, int requestCode, Account a) {
        android.os.Parcel p = android.os.Parcel.obtain();
        p.writeString(a.name);
        p.writeString(a.type);
        try {
            AmClient.call(AmClient.ACCOUNT_CHOSEN, p).recycle();
        } catch (android.os.RemoteException e) {
            Log.w(TAG, "Pick not recorded: " + e);
        } finally {
            p.recycle();
        }
        Intent data = new Intent()
                .putExtra(AccountManager.KEY_ACCOUNT_NAME, a.name)
                .putExtra(AccountManager.KEY_ACCOUNT_TYPE, a.type);
        ActivityTask.postResult(caller, requestCode, Activity.RESULT_OK, data);
    }
}
