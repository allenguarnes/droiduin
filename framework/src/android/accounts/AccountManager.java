package android.accounts;

import android.os.Bundle;
import android.os.Handler;
import android.os.Parcel;
import droiduin.app.AmClient;

/**
 * The {@code account} service: a client of droiduin-system's account manager
 * (crates/system/src/broker/am/accounts), which keeps every app's accounts for the user, their
 * secrets in the desktop keyring, and decides who sees what (Android 8 visibility). An app
 * adds, removes and edits accounts of the types its own authenticators declare; other apps
 * see the accounts visible to them. Requests an authenticator serves (adding an account
 * interactively, a new auth token, credentials, features, removal) go through the broker to
 * the authenticator's process (which is started if needed) and answer this app's
 * {@link Task} binder; a returned {@link #KEY_INTENT} is started from the given activity, as
 * AOSP's AmsTask does. Changes reach listeners through the system's
 * {@link #LOGIN_ACCOUNTS_CHANGED_ACTION} broadcast. {@link #newChooseAccountIntent} opens
 * Droiduin's account chooser ({@code droiduin.app.AccountChooser}). Accounts the app kept in
 * its own data dir before (an older Droiduin) move to the broker on first use.
 *
 * <p>Not here: the add-account and update-credentials sessions of API 26
 * ({@code startAddAccountSession}, {@code finishSession}: AuthenticatorException), the user's
 * grant dialog for another app's tokens (a non-owner gets cached tokens of accounts it sees;
 * authenticators with custom tokens, as Google's, decide themselves), and choosing among
 * several accounts in {@link #getAuthTokenByFeatures}.
 */
public class AccountManager {
    private static final String TAG = "AccountManager";
    private static AccountManager sInstance;
    private static final android.accounts.Account[] NONE = {};
    public static final String ACTION_ACCOUNT_REMOVED = "android.accounts.action.ACCOUNT_REMOVED";
    public static final String ACTION_AUTHENTICATOR_INTENT = "android.accounts.AccountAuthenticator";
    public static final String AUTHENTICATOR_ATTRIBUTES_NAME = "account-authenticator";
    public static final String AUTHENTICATOR_META_DATA_NAME = "android.accounts.AccountAuthenticator";
    public static final int ERROR_CODE_BAD_ARGUMENTS = 7;
    public static final int ERROR_CODE_BAD_AUTHENTICATION = 9;
    public static final int ERROR_CODE_BAD_REQUEST = 8;
    public static final int ERROR_CODE_CANCELED = 4;
    public static final int ERROR_CODE_INVALID_RESPONSE = 5;
    public static final int ERROR_CODE_NETWORK_ERROR = 3;
    public static final int ERROR_CODE_REMOTE_EXCEPTION = 1;
    public static final int ERROR_CODE_UNSUPPORTED_OPERATION = 6;
    public static final String KEY_ACCOUNTS = "accounts";
    public static final String KEY_ACCOUNT_AUTHENTICATOR_RESPONSE = "accountAuthenticatorResponse";
    public static final String KEY_ACCOUNT_MANAGER_RESPONSE = "accountManagerResponse";
    public static final String KEY_ACCOUNT_NAME = "authAccount";
    public static final String KEY_ACCOUNT_SESSION_BUNDLE = "accountSessionBundle";
    public static final String KEY_ACCOUNT_STATUS_TOKEN = "accountStatusToken";
    public static final String KEY_ACCOUNT_TYPE = "accountType";
    public static final String KEY_ANDROID_PACKAGE_NAME = "androidPackageName";
    public static final String KEY_AUTHENTICATOR_TYPES = "authenticator_types";
    public static final String KEY_AUTHTOKEN = "authtoken";
    public static final String KEY_AUTH_FAILED_MESSAGE = "authFailedMessage";
    public static final String KEY_AUTH_TOKEN_LABEL = "authTokenLabelKey";
    public static final String KEY_BOOLEAN_RESULT = "booleanResult";
    public static final String KEY_CALLER_PID = "callerPid";
    public static final String KEY_CALLER_UID = "callerUid";
    public static final String KEY_ERROR_CODE = "errorCode";
    public static final String KEY_ERROR_MESSAGE = "errorMessage";
    public static final String KEY_INTENT = "intent";
    public static final String KEY_LAST_AUTHENTICATED_TIME = "lastAuthenticatedTime";
    public static final String KEY_PASSWORD = "password";
    public static final String KEY_USERDATA = "userdata";
    @Deprecated public static final String LOGIN_ACCOUNTS_CHANGED_ACTION = "android.accounts.LOGIN_ACCOUNTS_CHANGED";
    public static final String PACKAGE_NAME_KEY_LEGACY_NOT_VISIBLE = "android:accounts:key_legacy_not_visible";
    public static final String PACKAGE_NAME_KEY_LEGACY_VISIBLE = "android:accounts:key_legacy_visible";
    public static final int VISIBILITY_NOT_VISIBLE = 3;
    public static final int VISIBILITY_UNDEFINED = 0;
    public static final int VISIBILITY_USER_MANAGED_NOT_VISIBLE = 4;
    public static final int VISIBILITY_USER_MANAGED_VISIBLE = 2;
    public static final int VISIBILITY_VISIBLE = 1;

    // ACCOUNT_READ/ACCOUNT_WRITE fields (crates/system/src/broker/am/accounts/mod.rs).
    private static final int FIELD_PASSWORD = 0;
    private static final int FIELD_USER_DATA = 1;
    private static final int FIELD_AUTH_TOKEN = 2;
    private static final int FIELD_PREVIOUS_NAME = 3;
    private static final int FIELD_VISIBILITY = 4;
    // Session methods (droiduin.app.AccountSessions).
    private static final int ADD_ACCOUNT = 0;
    private static final int GET_AUTH_TOKEN = 1;
    private static final int CONFIRM_CREDENTIALS = 2;
    private static final int UPDATE_CREDENTIALS = 3;
    private static final int EDIT_PROPERTIES = 4;
    private static final int HAS_FEATURES = 5;
    private static final int REMOVAL_ALLOWED = 6;
    private static final int IS_CREDENTIALS_UPDATE_SUGGESTED = 7;
    /** ACCOUNT_SESSION's reply when the broker had the token cached. */
    private static final int RESULT_CACHED = 1;
    /**
     * ACCOUNT_SESSION's reply when the user must first let the app have the token (AOSP's
     * GrantCredentialsPermissionActivity: Droiduin asks outside the app,
     * droiduin.app.AccountChooser#grantCredentials).
     */
    private static final int RESULT_GRANT = 2;

    private final android.content.Context mContext;
    private final java.util.ArrayList<Listener> mListeners = new java.util.ArrayList<>();
    /** The receiver of the system's accounts broadcast, once a listener is added. */
    private android.content.BroadcastReceiver mReceiver;

    /** An accounts listener, its handler and the types it hears about (null: all). */
    private record Listener(OnAccountsUpdateListener listener, android.os.Handler handler,
            java.util.Set<String> types) {
    }

    AccountManager(android.content.Context context) {
        mContext = context;
    }

    public static synchronized android.accounts.AccountManager get(android.content.Context p0) {
        if (sInstance == null) {
            android.content.Context app = p0.getApplicationContext();
            sInstance = new AccountManager(app != null ? app : p0);
            sInstance.migrate();
        }
        return sInstance;
    }

    // ---- accounts ----

    public android.accounts.Account[] getAccounts() {
        return accounts(null, null);
    }
    public android.accounts.Account[] getAccountsByType(String p0) {
        return accounts(p0, null);
    }
    public android.accounts.Account[] getAccountsByTypeForPackage(String p0, String p1) {
        return accounts(p0, p1);
    }
    public java.util.Map<android.accounts.Account, java.lang.Integer> getAccountsAndVisibilityForPackage(String p0, String p1) {
        java.util.LinkedHashMap<Account, Integer> out = new java.util.LinkedHashMap<>();
        for (Account a : accounts(p1, p0)) {
            out.put(a, getAccountVisibility(a, p0));
        }
        return out;
    }
    public android.accounts.AccountManagerFuture<android.accounts.Account[]> getAccountsByTypeAndFeatures(String p0, String[] p1, android.accounts.AccountManagerCallback<android.accounts.Account[]> p2, android.os.Handler p3) {
        if (p0 == null) throw new IllegalArgumentException("type is null");
        Account[] all = getAccountsByType(p0);
        if (p1 == null || p1.length == 0 || all.length == 0) {
            return done(all, p2, p3);
        }
        // AOSP's GetAccountsByTypeAndFeatureSession: hasFeatures for each account in turn.
        Task<Account[]> task = new Task<>(null, p2, p3, null);
        Thread t = new Thread(() -> {
            java.util.ArrayList<Account> found = new java.util.ArrayList<>();
            try {
                for (Account a : all) {
                    if (hasFeatures(a, p1, null, null).getResult()) {
                        found.add(a);
                    }
                }
                task.set(found.toArray(new Account[0]));
            } catch (OperationCanceledException | java.io.IOException | AuthenticatorException
                    | RuntimeException e) {
                task.fail(e);
            }
        }, "AccountFeatures");
        t.setDaemon(true);
        t.start();
        return task;
    }
    public boolean addAccountExplicitly(android.accounts.Account p0, String p1, android.os.Bundle p2) {
        return addAccountExplicitly(p0, p1, p2, null);
    }
    public boolean addAccountExplicitly(android.accounts.Account p0, String p1, android.os.Bundle p2, java.util.Map<java.lang.String, java.lang.Integer> p3) {
        requireAccount(p0);
        Parcel p = Parcel.obtain();
        p.writeString(p0.name);
        p.writeString(p0.type);
        p.writeString(p1);
        java.util.ArrayList<String[]> data = new java.util.ArrayList<>();
        if (p2 != null) {
            for (String key : p2.keySet()) {
                Object value = p2.get(key);
                if (key != null && value instanceof String s) {
                    data.add(new String[] {key, s});
                }
            }
        }
        p.writeInt(data.size());
        for (String[] kv : data) {
            p.writeString(kv[0]);
            p.writeString(kv[1]);
        }
        int n = p3 != null ? p3.size() : 0;
        p.writeInt(n);
        if (p3 != null) {
            for (java.util.Map.Entry<String, Integer> e : p3.entrySet()) {
                p.writeString(e.getKey());
                p.writeInt(e.getValue() != null ? e.getValue() : VISIBILITY_UNDEFINED);
            }
        }
        return AmClient.callInt(AmClient.ACCOUNT_ADD, p, 0) == 1;
    }
    public boolean removeAccountExplicitly(android.accounts.Account p0) {
        requireAccount(p0);
        Parcel p = Parcel.obtain();
        p.writeString(p0.name);
        p.writeString(p0.type);
        int status = AmClient.callInt(AmClient.ACCOUNT_REMOVE, p, 0);
        if (status == AmClient.RESULT_DENIED) {
            throw new SecurityException("uid " + android.os.Process.myUid()
                    + " cannot explicitly remove accounts of type: " + p0.type);
        }
        return status == 1;
    }
    @Deprecated public android.accounts.AccountManagerFuture<java.lang.Boolean> removeAccount(android.accounts.Account p0, android.accounts.AccountManagerCallback<java.lang.Boolean> p1, android.os.Handler p2) {
        requireAccount(p0);
        Task<Boolean> task = new Task<>(null, p1, p2,
                b -> b.getBoolean(KEY_BOOLEAN_RESULT));
        return task.start(REMOVAL_ALLOWED, p0.type, p0.name, null, null, 0, null);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> removeAccount(android.accounts.Account p0, android.app.Activity p1, android.accounts.AccountManagerCallback<android.os.Bundle> p2, android.os.Handler p3) {
        requireAccount(p0);
        return new Task<Bundle>(p1, p2, p3, b -> b)
                .start(REMOVAL_ALLOWED, p0.type, p0.name, null, null, p1 != null ? 1 : 0, null);
    }
    public android.accounts.AccountManagerFuture<android.accounts.Account> renameAccount(android.accounts.Account p0, String p1, android.accounts.AccountManagerCallback<android.accounts.Account> p2, android.os.Handler p3) {
        requireAccount(p0);
        if (android.text.TextUtils.isEmpty(p1)) throw new IllegalArgumentException("newName is empty or null.");
        Parcel p = Parcel.obtain();
        p.writeString(p0.name);
        p.writeString(p0.type);
        p.writeString(p1);
        Account result = p0;
        try {
            Parcel reply = AmClient.call(AmClient.ACCOUNT_RENAME, p);
            try {
                int status = reply.readInt();
                if (status == AmClient.RESULT_DENIED) {
                    throw new SecurityException("uid " + android.os.Process.myUid()
                            + " cannot rename accounts of type: " + p0.type);
                }
                result = new Account(reply.readString(), p0.type);
            } finally {
                reply.recycle();
            }
        } catch (android.os.RemoteException e) {
            android.util.Log.w(TAG, "Account not renamed: " + e);
        } finally {
            p.recycle();
        }
        return done(result, p2, p3);
    }
    public String getPreviousName(android.accounts.Account p0) {
        requireAccount(p0);
        return readString(FIELD_PREVIOUS_NAME, p0, null);
    }
    public boolean notifyAccountAuthenticated(android.accounts.Account p0) {
        requireAccount(p0);
        // AOSP records the time for KEY_LAST_AUTHENTICATED_TIME; here: whether the owner has it.
        return java.util.Arrays.asList(getAccountsByType(p0.type)).contains(p0)
                && ownsType(p0.type);
    }

    // ---- visibility ----

    public int getAccountVisibility(android.accounts.Account p0, String p1) {
        requireAccount(p0);
        java.util.Objects.requireNonNull(p1, "packageName cannot be null");
        Parcel p = request(FIELD_VISIBILITY, p0, p1);
        try {
            Parcel reply = AmClient.call(AmClient.ACCOUNT_READ, p);
            try {
                int status = reply.readInt();
                denied(status, p0);
                return status == 1 ? reply.readInt() : VISIBILITY_NOT_VISIBLE;
            } finally {
                reply.recycle();
            }
        } catch (android.os.RemoteException e) {
            return VISIBILITY_NOT_VISIBLE;
        } finally {
            p.recycle();
        }
    }
    public boolean setAccountVisibility(android.accounts.Account p0, String p1, int p2) {
        requireAccount(p0);
        java.util.Objects.requireNonNull(p1, "packageName cannot be null");
        return write(FIELD_VISIBILITY, p0, p1, null, p2);
    }
    public java.util.Map<java.lang.String, java.lang.Integer> getPackagesAndVisibilityForAccount(android.accounts.Account p0) {
        requireAccount(p0);
        Parcel p = Parcel.obtain();
        p.writeString(p0.name);
        p.writeString(p0.type);
        java.util.HashMap<String, Integer> out = new java.util.HashMap<>();
        try {
            Parcel reply = AmClient.call(AmClient.ACCOUNT_VISIBILITIES, p);
            try {
                for (int n = reply.readInt(); n > 0; n--) {
                    out.put(reply.readString(), reply.readInt());
                }
            } finally {
                reply.recycle();
            }
        } catch (android.os.RemoteException e) {
            android.util.Log.w(TAG, "Visibility not read: " + e);
        } finally {
            p.recycle();
        }
        return out;
    }

    // ---- secrets and user data (the type's owner only) ----

    public String getPassword(android.accounts.Account p0) {
        requireAccount(p0);
        return readString(FIELD_PASSWORD, p0, null);
    }
    public void setPassword(android.accounts.Account p0, String p1) {
        requireAccount(p0);
        write(FIELD_PASSWORD, p0, null, p1, 0);
    }
    public void clearPassword(android.accounts.Account p0) {
        requireAccount(p0);
        setPassword(p0, null);
    }
    public String getUserData(android.accounts.Account p0, String p1) {
        requireAccount(p0);
        if (p1 == null) throw new IllegalArgumentException("key is null");
        return readString(FIELD_USER_DATA, p0, p1);
    }
    public void setUserData(android.accounts.Account p0, String p1, String p2) {
        requireAccount(p0);
        if (p1 == null) throw new IllegalArgumentException("key is null");
        write(FIELD_USER_DATA, p0, p1, p2, 0);
    }
    public String peekAuthToken(android.accounts.Account p0, String p1) {
        requireAccount(p0);
        requireTokenType(p1);
        return readString(FIELD_AUTH_TOKEN, p0, p1);
    }
    public void setAuthToken(android.accounts.Account p0, String p1, String p2) {
        requireAccount(p0);
        requireTokenType(p1);
        write(FIELD_AUTH_TOKEN, p0, p1, p2, 0);
    }
    public void invalidateAuthToken(String p0, String p1) {
        requireType(p0);
        if (p1 == null) {
            return;
        }
        Parcel p = Parcel.obtain();
        p.writeString(p0);
        p.writeString(p1);
        AmClient.callInt(AmClient.TOKEN_INVALIDATE, p, 0);
    }

    // ---- authenticator requests ----

    public android.accounts.AccountManagerFuture<android.os.Bundle> addAccount(String p0, String p1, String[] p2, android.os.Bundle p3, android.app.Activity p4, android.accounts.AccountManagerCallback<android.os.Bundle> p5, android.os.Handler p6) {
        requireType(p0);
        return new Task<Bundle>(p4, p5, p6, b -> b)
                .start(ADD_ACCOUNT, p0, null, p1, p2, p4 != null ? 1 : 0, p3);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthToken(android.accounts.Account p0, String p1, android.os.Bundle p2, android.app.Activity p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        requireAccount(p0);
        requireTokenType(p1);
        return new Task<Bundle>(p3, p4, p5, b -> b)
                .start(GET_AUTH_TOKEN, p0.type, p0.name, p1, null, p3 != null ? 1 : 0, p2);
    }
    @Deprecated public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthToken(android.accounts.Account p0, String p1, boolean p2, android.accounts.AccountManagerCallback<android.os.Bundle> p3, android.os.Handler p4) {
        return getAuthToken(p0, p1, null, p2, p3, p4);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthToken(android.accounts.Account p0, String p1, android.os.Bundle p2, boolean p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        requireAccount(p0);
        requireTokenType(p1);
        return new Task<Bundle>(null, p4, p5, b -> b)
                .start(GET_AUTH_TOKEN, p0.type, p0.name, p1, null, p3 ? 2 : 0, p2);
    }
    public String blockingGetAuthToken(android.accounts.Account p0, String p1, boolean p2) throws android.accounts.AuthenticatorException, java.io.IOException, android.accounts.OperationCanceledException {
        requireAccount(p0);
        requireTokenType(p1);
        Bundle b = getAuthToken(p0, p1, p2, null, null).getResult();
        if (b == null) {
            return null;
        }
        String token = b.getString(KEY_AUTHTOKEN);
        if (token == null && b.getParcelable(KEY_INTENT) != null) {
            android.util.Log.w(TAG, "blockingGetAuthToken: the authenticator asks for the user");
        }
        return token;
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthTokenByFeatures(String p0, String p1, String[] p2, android.app.Activity p3, android.os.Bundle p4, android.os.Bundle p5, android.accounts.AccountManagerCallback<android.os.Bundle> p6, android.os.Handler p7) {
        requireType(p0);
        requireTokenType(p1);
        Account[] accounts = p2 == null || p2.length == 0 ? getAccountsByType(p0) : NONE;
        if (accounts.length == 1) {
            return getAuthToken(accounts[0], p1, p5, p3, p6, p7);
        }
        if (accounts.length > 1) {
            // AOSP asks the user to choose in ChooseAccountActivity.
            return fail(p6, p7);
        }
        if (p3 != null) return addAccount(p0, p1, p2, p4, p3, p6, p7);
        // AOSP's answer without accounts and without an activity to add one.
        android.os.Bundle none = new android.os.Bundle();
        none.putString(KEY_ACCOUNT_NAME, null);
        none.putString(KEY_ACCOUNT_TYPE, null);
        none.putString(KEY_AUTHTOKEN, null);
        return done(none, p6, p7);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> confirmCredentials(android.accounts.Account p0, android.os.Bundle p1, android.app.Activity p2, android.accounts.AccountManagerCallback<android.os.Bundle> p3, android.os.Handler p4) {
        requireAccount(p0);
        return new Task<Bundle>(p2, p3, p4, b -> b)
                .start(CONFIRM_CREDENTIALS, p0.type, p0.name, null, null, p2 != null ? 1 : 0, p1);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> updateCredentials(android.accounts.Account p0, String p1, android.os.Bundle p2, android.app.Activity p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        requireAccount(p0);
        return new Task<Bundle>(p3, p4, p5, b -> b)
                .start(UPDATE_CREDENTIALS, p0.type, p0.name, p1, null, p3 != null ? 1 : 0, p2);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> editProperties(String p0, android.app.Activity p1, android.accounts.AccountManagerCallback<android.os.Bundle> p2, android.os.Handler p3) {
        requireType(p0);
        return new Task<Bundle>(p1, p2, p3, b -> b)
                .start(EDIT_PROPERTIES, p0, null, null, null, p1 != null ? 1 : 0, null);
    }
    public android.accounts.AccountManagerFuture<java.lang.Boolean> hasFeatures(android.accounts.Account p0, String[] p1, android.accounts.AccountManagerCallback<java.lang.Boolean> p2, android.os.Handler p3) {
        requireAccount(p0);
        if (p1 == null) throw new IllegalArgumentException("features is null");
        return new Task<Boolean>(null, p2, p3, b -> b.getBoolean(KEY_BOOLEAN_RESULT))
                .start(HAS_FEATURES, p0.type, p0.name, null, p1, 0, null);
    }
    public android.accounts.AccountManagerFuture<java.lang.Boolean> isCredentialsUpdateSuggested(android.accounts.Account p0, String p1, android.accounts.AccountManagerCallback<java.lang.Boolean> p2, android.os.Handler p3) {
        requireAccount(p0);
        if (android.text.TextUtils.isEmpty(p1)) throw new IllegalArgumentException("status token is empty");
        return new Task<Boolean>(null, p2, p3, b -> b.getBoolean(KEY_BOOLEAN_RESULT))
                .start(IS_CREDENTIALS_UPDATE_SUGGESTED, p0.type, p0.name, p1, null, 0, null);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> startAddAccountSession(String p0, String p1, String[] p2, android.os.Bundle p3, android.app.Activity p4, android.accounts.AccountManagerCallback<android.os.Bundle> p5, android.os.Handler p6) {
        requireType(p0);
        return fail(p5, p6);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> startUpdateCredentialsSession(android.accounts.Account p0, String p1, android.os.Bundle p2, android.app.Activity p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        requireAccount(p0);
        return fail(p4, p5);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> finishSession(android.os.Bundle p0, android.app.Activity p1, android.accounts.AccountManagerCallback<android.os.Bundle> p2, android.os.Handler p3) {
        if (p0 == null) throw new IllegalArgumentException("sessionBundle is null");
        return fail(p2, p3);
    }

    // ---- authenticators, chooser, listeners ----

    public android.accounts.AuthenticatorDescription[] getAuthenticatorTypes() {
        java.util.ArrayList<AuthenticatorDescription> out = new java.util.ArrayList<>();
        try {
            Parcel reply = AmClient.call(AmClient.AUTHENTICATORS, Parcel.obtain());
            try {
                for (int n = reply.readInt(); n > 0; n--) {
                    String type = reply.readString();
                    String pkg = reply.readString();
                    out.add(new AuthenticatorDescription(type, pkg, reply.readInt(),
                            reply.readInt(), reply.readInt(), reply.readInt(),
                            reply.readInt() != 0));
                }
            } finally {
                reply.recycle();
            }
        } catch (android.os.RemoteException e) {
            android.util.Log.w(TAG, "Authenticators not read: " + e);
        }
        return out.toArray(new AuthenticatorDescription[0]);
    }
    @Deprecated public static android.content.Intent newChooseAccountIntent(android.accounts.Account p0, java.util.ArrayList<android.accounts.Account> p1, String[] p2, boolean p3, String p4, String p5, String[] p6, android.os.Bundle p7) {
        return newChooseAccountIntent(p0, p1, p2, p4, p5, p6, p7)
                .putExtra("alwaysPromptForAccount", p3);
    }
    public static android.content.Intent newChooseAccountIntent(android.accounts.Account p0, java.util.List<android.accounts.Account> p1, String[] p2, String p3, String p4, String[] p5, android.os.Bundle p6) {
        android.content.Intent intent = new android.content.Intent();
        intent.setClassName("android", "android.accounts.ChooseTypeAndAccountActivity");
        intent.putExtra("allowableAccounts", p1 == null ? null : new java.util.ArrayList<>(p1));
        intent.putExtra("allowableAccountTypes", p2);
        intent.putExtra("addAccountOptions", p6);
        intent.putExtra("selectedAccount", p0);
        intent.putExtra("descriptionTextOverride", p3);
        intent.putExtra("authTokenType", p4);
        intent.putExtra("addAccountRequiredFeatures", p5);
        return intent;
    }
    public void addOnAccountsUpdatedListener(android.accounts.OnAccountsUpdateListener p0, android.os.Handler p1, boolean p2) {
        addOnAccountsUpdatedListener(p0, p1, p2, null);
    }
    public void addOnAccountsUpdatedListener(android.accounts.OnAccountsUpdateListener p0, android.os.Handler p1, boolean p2, String[] p3) {
        if (p0 == null) throw new IllegalArgumentException("the listener is null");
        Listener l = new Listener(p0, p1,
                p3 == null ? null : new java.util.HashSet<>(java.util.Arrays.asList(p3)));
        boolean first;
        synchronized (mListeners) {
            for (Listener added : mListeners) {
                if (added.listener == p0) {
                    throw new IllegalStateException("this listener is already added");
                }
            }
            first = mListeners.isEmpty();
            mListeners.add(l);
        }
        if (first) {
            android.content.IntentFilter filter =
                    new android.content.IntentFilter(LOGIN_ACCOUNTS_CHANGED_ACTION);
            mReceiver = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context context,
                        android.content.Intent intent) {
                    accountsChanged();
                }
            };
            mContext.registerReceiver(mReceiver, filter,
                    android.content.Context.RECEIVER_EXPORTED);
        }
        if (p2) {
            post(l, getAccounts());
        }
    }
    public void removeOnAccountsUpdatedListener(android.accounts.OnAccountsUpdateListener p0) {
        if (p0 == null) throw new IllegalArgumentException("listener is null");
        android.content.BroadcastReceiver unregister = null;
        synchronized (mListeners) {
            if (!mListeners.removeIf(l -> l.listener == p0)) {
                android.util.Log.e(TAG, "Listener was not previously added");
                return;
            }
            if (mListeners.isEmpty()) {
                unregister = mReceiver;
                mReceiver = null;
            }
        }
        if (unregister != null) {
            mContext.unregisterReceiver(unregister);
        }
    }

    // ---- broker calls ----

    /** Accounts of {@code type} (all for null) visible to this app, or to {@code pkg}. */
    private Account[] accounts(String type, String pkg) {
        Parcel p = Parcel.obtain();
        p.writeString(type);
        p.writeString(pkg);
        try {
            Parcel reply = AmClient.call(AmClient.ACCOUNTS_GET, p);
            try {
                int n = reply.readInt();
                Account[] out = new Account[Math.max(n, 0)];
                for (int i = 0; i < n; i++) {
                    String name = reply.readString();
                    out[i] = new Account(name, reply.readString());
                }
                return out;
            } finally {
                reply.recycle();
            }
        } catch (android.os.RemoteException e) {
            android.util.Log.w(TAG, "Accounts not read: " + e);
            return NONE;
        } finally {
            p.recycle();
        }
    }

    private static Parcel request(int field, Account account, String key) {
        Parcel p = Parcel.obtain();
        p.writeInt(field);
        p.writeString(account.name);
        p.writeString(account.type);
        p.writeString(key);
        return p;
    }

    /** A string field of {@code account}; SecurityException when this app may not read it. */
    private static String readString(int field, Account account, String key) {
        Parcel p = request(field, account, key);
        try {
            Parcel reply = AmClient.call(AmClient.ACCOUNT_READ, p);
            try {
                int status = reply.readInt();
                denied(status, account);
                return status == 1 ? reply.readString() : null;
            } finally {
                reply.recycle();
            }
        } catch (android.os.RemoteException e) {
            android.util.Log.w(TAG, "Account not read: " + e);
            return null;
        } finally {
            p.recycle();
        }
    }

    private static boolean write(int field, Account account, String key, String value,
            int number) {
        Parcel p = request(field, account, key);
        p.writeString(value);
        p.writeInt(number);
        int status = AmClient.callInt(AmClient.ACCOUNT_WRITE, p, 0);
        denied(status, account);
        return status == 1;
    }

    /** AOSP's answer to a non-owner touching an account's data. */
    private static void denied(int status, Account account) {
        if (status == AmClient.RESULT_DENIED) {
            throw new SecurityException("uid " + android.os.Process.myUid()
                    + " is different than the authenticator's uid for type " + account.type);
        }
    }

    /** Whether one of this app's authenticators declares {@code type}. */
    private boolean ownsType(String type) {
        for (AuthenticatorDescription d : getAuthenticatorTypes()) {
            if (d.type.equals(type)) {
                return mContext.getPackageName().equals(d.packageName);
            }
        }
        return false;
    }

    /**
     * Moves the accounts an older Droiduin kept in the app's data dir
     * ({@code .droiduin_accounts}) to droiduin-system, then deletes the file.
     */
    private void migrate() {
        java.io.File file = new java.io.File(mContext.getDataDir(), ".droiduin_accounts");
        if (!file.exists()) {
            return;
        }
        AccountStore old = new AccountStore(file);
        boolean all = true;
        for (Account a : old.accounts(null)) {
            AccountStore.Entry e = old.get(a);
            Bundle data = new Bundle();
            for (java.util.Map.Entry<String, String> d : e.userData.entrySet()) {
                data.putString(d.getKey(), d.getValue());
            }
            if (!addAccountExplicitly(a, e.password, data, e.visibility)) {
                all = false;
                continue;
            }
            for (java.util.Map.Entry<String, String> t : e.authTokens.entrySet()) {
                setAuthToken(a, t.getKey(), t.getValue());
            }
        }
        if (all && file.delete()) {
            android.util.Log.i(TAG, "Accounts moved to droiduin-system");
        }
    }

    /** Tells every listener the accounts of its types, after the system's broadcast. */
    private void accountsChanged() {
        Account[] accounts = getAccounts();
        Listener[] listeners;
        synchronized (mListeners) {
            listeners = mListeners.toArray(new Listener[0]);
        }
        for (Listener l : listeners) {
            post(l, accounts);
        }
    }

    private static void post(Listener l, Account[] accounts) {
        java.util.ArrayList<Account> seen = new java.util.ArrayList<>();
        for (Account a : accounts) {
            if (l.types == null || l.types.contains(a.type)) {
                seen.add(a);
            }
        }
        Account[] arg = seen.toArray(new Account[0]);
        (l.handler != null ? l.handler : new android.os.Handler(android.os.Looper.getMainLooper()))
                .post(() -> l.listener.onAccountsUpdated(arg));
    }

    private static void requireAccount(Account account) {
        if (account == null) throw new IllegalArgumentException("account is null");
    }

    private static void requireType(String accountType) {
        if (accountType == null) throw new IllegalArgumentException("accountType is null");
    }

    private static void requireTokenType(String authTokenType) {
        if (authTokenType == null) throw new IllegalArgumentException("authTokenType is null");
    }

    /** A request nothing can serve: AOSP's "bind failure". */
    private static <T> AccountManagerFuture<T> fail(AccountManagerCallback<T> callback,
            android.os.Handler handler) {
        Task<T> t = new Task<>(null, callback, handler, null);
        t.fail(new AuthenticatorException("bind failure"));
        return t;
    }

    private static <T> AccountManagerFuture<T> done(T result, AccountManagerCallback<T> callback,
            android.os.Handler handler) {
        Task<T> t = new Task<>(null, callback, handler, null);
        t.set(result);
        return t;
    }

    /**
     * AOSP's AmsTask and its Response: a request's future, and the binder the authenticator
     * answers (through droiduin.app.AccountSessions). Its callback runs on the handler, else
     * the main thread.
     */
    private static final class Task<T> extends android.os.Binder implements AccountManagerFuture<T> {
        private final android.app.Activity mActivity;
        private final AccountManagerCallback<T> mCallback;
        private final android.os.Handler mHandler;
        private final java.util.function.Function<Bundle, T> mConvert;
        private final java.util.concurrent.CountDownLatch mDone =
                new java.util.concurrent.CountDownLatch(1);
        private T mResult;
        private Exception mError;
        private boolean mCancelled;
        /** The user was asked to grant the token once already. */
        private boolean mAsked;

        Task(android.app.Activity activity, AccountManagerCallback<T> callback, Handler handler,
                java.util.function.Function<Bundle, T> convert) {
            mActivity = activity;
            mCallback = callback;
            mHandler = handler;
            mConvert = convert;
        }

        /** Sends the request to the broker. */
        Task<T> start(int method, String type, String name, String tokenType, String[] strings,
                int flags, Bundle options) {
            Parcel p = Parcel.obtain();
            p.writeInt(method);
            p.writeString(type);
            p.writeString(name);
            p.writeString(tokenType);
            int n = strings != null ? strings.length : 0;
            p.writeInt(n);
            for (int i = 0; i < n; i++) {
                p.writeString(strings[i]);
            }
            p.writeInt(flags);
            // Forwarded to the authenticator: this binder and the options.
            p.writeStrongBinder(this);
            p.writeBundle(options);
            int status;
            String token = null;
            try {
                Parcel reply = AmClient.call(AmClient.ACCOUNT_SESSION, p);
                try {
                    status = reply.readInt();
                    if (status == RESULT_CACHED) {
                        token = reply.readString();
                    }
                } finally {
                    reply.recycle();
                }
            } catch (android.os.RemoteException e) {
                fail(new AuthenticatorException("droiduin-system: " + e));
                return this;
            } finally {
                p.recycle();
            }
            switch (status) {
                case AmClient.RESULT_OK -> { }
                case RESULT_CACHED -> {
                    Bundle b = new Bundle();
                    b.putString(KEY_ACCOUNT_NAME, name);
                    b.putString(KEY_ACCOUNT_TYPE, type);
                    b.putString(KEY_AUTHTOKEN, token);
                    set(mConvert.apply(b));
                }
                case RESULT_GRANT -> askGrant(method, type, name, tokenType, strings, flags,
                        options);
                case AmClient.RESULT_DENIED -> throw new SecurityException("uid "
                        + android.os.Process.myUid() + " cannot do that with accounts of type: "
                        + type);
                default -> fail(new AuthenticatorException(name != null
                        ? "account " + name + " of type " + type + " not found"
                        : "no authenticator for type " + type));
            }
            return this;
        }

        /**
         * Off the calling thread: asks the user whether the app may have the token, then asks
         * the broker again; a refusal cancels the request, as AOSP's activity does. Given an
         * activity, AOSP starts its dialog activity over it: it pauses while the user is asked
         * ({@link droiduin.app.ActivityTask#startOutside}).
         */
        private void askGrant(int method, String type, String name, String tokenType,
                String[] strings, int flags, Bundle options) {
            if (mAsked) {
                fail(new AuthenticatorException("the token was not granted"));
                return;
            }
            mAsked = true;
            droiduin.app.ActivityTask.Outside grant = mActivity != null
                    ? droiduin.app.ActivityTask.startOutside(mActivity, -1, false) : null;
            Thread asking = new Thread(() -> {
                boolean granted = droiduin.app.AccountChooser.grantCredentials(type, name,
                        tokenType);
                if (grant != null) {
                    grant.finish(android.app.Activity.RESULT_CANCELED, null);
                }
                if (granted) {
                    start(method, type, name, tokenType, strings, flags, options);
                } else {
                    fail(new OperationCanceledException("canceled"));
                }
            }, "GrantCredentials");
            asking.setDaemon(true);
            asking.start();
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            switch (code) {
                case AccountAuthenticatorResponse.ON_RESULT -> {
                    android.app.Application app = droiduin.app.Services.application();
                    Bundle b = data.readBundle(app != null ? app.getClassLoader() : null);
                    if (b == null) {
                        fail(new AuthenticatorException("null bundle returned"));
                        return true;
                    }
                    android.content.Intent intent = b.getParcelable(KEY_INTENT);
                    if (intent != null && mActivity != null) {
                        // The authenticator's activity answers later.
                        mActivity.runOnUiThread(() -> mActivity.startActivity(intent));
                        return true;
                    }
                    try {
                        set(mConvert.apply(b));
                    } catch (RuntimeException e) {
                        fail(e);
                    }
                }
                case AccountAuthenticatorResponse.ON_ERROR -> {
                    int error = data.readInt();
                    String message = data.readString();
                    fail(switch (error) {
                        case ERROR_CODE_CANCELED -> new OperationCanceledException(message);
                        case ERROR_CODE_NETWORK_ERROR -> new java.io.IOException(message);
                        case ERROR_CODE_UNSUPPORTED_OPERATION ->
                                new UnsupportedOperationException(message);
                        case ERROR_CODE_BAD_ARGUMENTS -> new IllegalArgumentException(message);
                        default -> new AuthenticatorException(message);
                    });
                }
                case AccountAuthenticatorResponse.ON_CONTINUED -> { }
                default -> {
                    return false;
                }
            }
            return true;
        }

        void set(T result) {
            finish(result, null);
        }

        void fail(Exception error) {
            finish(null, error);
        }

        private void finish(T result, Exception error) {
            synchronized (this) {
                if (mDone.getCount() == 0) {
                    return;
                }
                mResult = result;
                mError = error;
                mDone.countDown();
            }
            if (mCallback != null) {
                (mHandler != null ? mHandler
                        : new android.os.Handler(android.os.Looper.getMainLooper()))
                        .post(() -> mCallback.run(this));
            }
        }

        public boolean cancel(boolean mayInterruptIfRunning) {
            synchronized (this) {
                if (mDone.getCount() == 0) {
                    return false;
                }
                mCancelled = true;
            }
            fail(new OperationCanceledException());
            return true;
        }

        public synchronized boolean isCancelled() {
            return mCancelled;
        }

        public boolean isDone() {
            return mDone.getCount() == 0;
        }

        public T getResult() throws OperationCanceledException, java.io.IOException,
                AuthenticatorException {
            return getResult(-1, null);
        }

        public T getResult(long timeout, java.util.concurrent.TimeUnit unit)
                throws OperationCanceledException, java.io.IOException, AuthenticatorException {
            if (!isDone() && android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                IllegalStateException e = new IllegalStateException(
                        "calling this from your main thread can lead to deadlock");
                android.util.Log.e(TAG, "calling this from your main thread can lead to deadlock and/or ANRs", e);
                throw e;
            }
            try {
                if (unit == null) {
                    mDone.await();
                } else if (!mDone.await(timeout, unit)) {
                    cancel(true);
                    throw new OperationCanceledException();
                }
            } catch (InterruptedException e) {
                cancel(true);
                throw new OperationCanceledException();
            }
            Exception error;
            synchronized (this) {
                error = mError;
            }
            if (error == null) {
                return mResult;
            }
            if (error instanceof OperationCanceledException e) throw e;
            if (error instanceof java.io.IOException e) throw e;
            if (error instanceof AuthenticatorException e) throw e;
            if (error instanceof RuntimeException e) throw e;
            throw new AuthenticatorException(error);
        }
    }
}
