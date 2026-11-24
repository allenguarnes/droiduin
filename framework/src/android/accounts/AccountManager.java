package android.accounts;

/**
 * The {@code account} service. The app's own authenticators (services answering
 * {@link #ACTION_AUTHENTICATOR_INTENT} with {@link #AUTHENTICATOR_META_DATA_NAME} meta-data)
 * declare the account types it manages, and accounts of those types are kept in an
 * {@link AccountStore} in the app's data dir: added and removed explicitly, renamed, with
 * passwords, user data, cached auth tokens and package visibility, as AOSP lets an
 * authenticator's own package do. Listeners hear of every change. Requests an authenticator
 * would serve (adding accounts interactively, new tokens, credentials, features, sessions)
 * are not bound to it: they complete their future with AOSP's bind failure, an
 * {@link AuthenticatorException}, except a token already cached (unless the authenticator has
 * custom tokens) and account removal, which AbstractAccountAuthenticator allows by default.
 * Accounts of other types do not exist: reads give null (or nothing), writes are dropped and
 * explicit adds and removes return false. Callbacks run on the given handler or the main
 * thread. {@link #newChooseAccountIntent} names AOSP's chooser, which nothing here declares.
 */
public class AccountManager {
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
    private final String mPackageName;
    private final AccountStore mStore;
    private final android.content.Context mContext;
    /** The app's authenticators by account type; parsed on first use. Guarded by mStore. */
    private java.util.LinkedHashMap<String, AuthenticatorDescription> mAuthenticators;
    private final java.util.ArrayList<Listener> mListeners = new java.util.ArrayList<>();

    /** An accounts listener, its handler and the types it hears about (null: all). */
    private record Listener(OnAccountsUpdateListener listener, android.os.Handler handler,
            java.util.Set<String> types) {
    }

    AccountManager(android.content.Context context) {
        mContext = context;
        mPackageName = context.getPackageName();
        mStore = new AccountStore(new java.io.File(context.getDataDir(), ".droiduin_accounts"));
    }

    public android.accounts.AccountManagerFuture<android.os.Bundle> addAccount(String p0, String p1, String[] p2, android.os.Bundle p3, android.app.Activity p4, android.accounts.AccountManagerCallback<android.os.Bundle> p5, android.os.Handler p6) {
        requireType(p0);
        return fail(p5, p6);
    }
    public boolean addAccountExplicitly(android.accounts.Account p0, String p1, android.os.Bundle p2) {
        requireAccount(p0);
        AccountStore.Entry entry = new AccountStore.Entry();
        entry.password = p1;
        if (p2 != null) {
            for (String key : p2.keySet()) {
                String value = p2.getString(key);
                if (key != null && value != null) {
                    entry.userData.put(key, value);
                }
            }
        }
        synchronized (mStore) {
            if (!managed(p0.type) || !mStore.add(p0, entry)) {
                return false;
            }
        }
        accountsChanged();
        return true;
    }
    public boolean addAccountExplicitly(android.accounts.Account p0, String p1, android.os.Bundle p2, java.util.Map<java.lang.String, java.lang.Integer> p3) {
        if (!addAccountExplicitly(p0, p1, p2)) {
            return false;
        }
        if (p3 != null) {
            for (java.util.Map.Entry<String, Integer> e : p3.entrySet()) {
                setAccountVisibility(p0, e.getKey(), e.getValue());
            }
        }
        return true;
    }
    public void addOnAccountsUpdatedListener(android.accounts.OnAccountsUpdateListener p0, android.os.Handler p1, boolean p2) {
        addOnAccountsUpdatedListener(p0, p1, p2, null);
    }
    public void addOnAccountsUpdatedListener(android.accounts.OnAccountsUpdateListener p0, android.os.Handler p1, boolean p2, String[] p3) {
        if (p0 == null) throw new IllegalArgumentException("the listener is null");
        Listener l = new Listener(p0, p1,
                p3 == null ? null : new java.util.HashSet<>(java.util.Arrays.asList(p3)));
        synchronized (mListeners) {
            for (Listener added : mListeners) {
                if (added.listener == p0) {
                    throw new IllegalStateException("this listener is already added");
                }
            }
            mListeners.add(l);
        }
        if (p2) {
            post(l, getAccounts());
        }
    }
    public String blockingGetAuthToken(android.accounts.Account p0, String p1, boolean p2) throws android.accounts.AuthenticatorException, java.io.IOException, android.accounts.OperationCanceledException {
        requireAccount(p0);
        requireTokenType(p1);
        return getAuthToken(p0, p1, p2, null, null).getResult().getString(KEY_AUTHTOKEN);
    }
    public void clearPassword(android.accounts.Account p0) {
        requireAccount(p0);
        setPassword(p0, null);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> confirmCredentials(android.accounts.Account p0, android.os.Bundle p1, android.app.Activity p2, android.accounts.AccountManagerCallback<android.os.Bundle> p3, android.os.Handler p4) {
        requireAccount(p0);
        return fail(p3, p4);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> editProperties(String p0, android.app.Activity p1, android.accounts.AccountManagerCallback<android.os.Bundle> p2, android.os.Handler p3) {
        requireType(p0);
        return fail(p2, p3);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> finishSession(android.os.Bundle p0, android.app.Activity p1, android.accounts.AccountManagerCallback<android.os.Bundle> p2, android.os.Handler p3) {
        if (p0 == null) throw new IllegalArgumentException("sessionBundle is null");
        return fail(p2, p3);
    }
    public static synchronized android.accounts.AccountManager get(android.content.Context p0) {
        if (sInstance == null) {
            android.content.Context app = p0.getApplicationContext();
            sInstance = new AccountManager(app != null ? app : p0);
        }
        return sInstance;
    }
    public int getAccountVisibility(android.accounts.Account p0, String p1) {
        requireAccount(p0);
        java.util.Objects.requireNonNull(p1, "packageName cannot be null");
        synchronized (mStore) {
            AccountStore.Entry entry = mStore.get(p0);
            if (entry == null) {
                return VISIBILITY_NOT_VISIBLE;
            }
            if (p1.equals(mPackageName)) {
                return VISIBILITY_VISIBLE;
            }
            Integer v = entry.visibility.get(p1);
            return v != null ? v : VISIBILITY_UNDEFINED;
        }
    }
    public android.accounts.Account[] getAccounts() {
        synchronized (mStore) {
            return mStore.accounts(null);
        }
    }
    public java.util.Map<android.accounts.Account, java.lang.Integer> getAccountsAndVisibilityForPackage(String p0, String p1) {
        java.util.LinkedHashMap<Account, Integer> out = new java.util.LinkedHashMap<>();
        for (Account a : getAccountsByType(p1)) {
            out.put(a, getAccountVisibility(a, p0));
        }
        return out;
    }
    public android.accounts.Account[] getAccountsByType(String p0) {
        synchronized (mStore) {
            return mStore.accounts(p0);
        }
    }
    public android.accounts.AccountManagerFuture<android.accounts.Account[]> getAccountsByTypeAndFeatures(String p0, String[] p1, android.accounts.AccountManagerCallback<android.accounts.Account[]> p2, android.os.Handler p3) {
        if (p0 == null) throw new IllegalArgumentException("type is null");
        // Features are the authenticator's to check (hasFeatures), which is never bound.
        return done(p1 == null || p1.length == 0 ? getAccountsByType(p0) : NONE, p2, p3);
    }
    public android.accounts.Account[] getAccountsByTypeForPackage(String p0, String p1) {
        return getAccountsByType(p0);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthToken(android.accounts.Account p0, String p1, android.os.Bundle p2, android.app.Activity p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        requireAccount(p0);
        requireTokenType(p1);
        return cachedToken(p0, p1, p4, p5);
    }
    @Deprecated public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthToken(android.accounts.Account p0, String p1, boolean p2, android.accounts.AccountManagerCallback<android.os.Bundle> p3, android.os.Handler p4) {
        return getAuthToken(p0, p1, null, p2, p3, p4);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthToken(android.accounts.Account p0, String p1, android.os.Bundle p2, boolean p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        requireAccount(p0);
        requireTokenType(p1);
        return cachedToken(p0, p1, p4, p5);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthTokenByFeatures(String p0, String p1, String[] p2, android.app.Activity p3, android.os.Bundle p4, android.os.Bundle p5, android.accounts.AccountManagerCallback<android.os.Bundle> p6, android.os.Handler p7) {
        requireType(p0);
        requireTokenType(p1);
        Account[] accounts = p2 == null || p2.length == 0 ? getAccountsByType(p0) : NONE;
        if (accounts.length == 1) {
            return getAuthToken(accounts[0], p1, p5, p3, p6, p7);
        }
        if (accounts.length > 1) {
            // AOSP asks the user to choose, which needs an activity and a chooser.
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
    public android.accounts.AuthenticatorDescription[] getAuthenticatorTypes() {
        synchronized (mStore) {
            return authenticators().values().toArray(new AuthenticatorDescription[0]);
        }
    }
    public java.util.Map<java.lang.String, java.lang.Integer> getPackagesAndVisibilityForAccount(android.accounts.Account p0) {
        requireAccount(p0);
        synchronized (mStore) {
            AccountStore.Entry entry = mStore.get(p0);
            return entry != null ? new java.util.HashMap<>(entry.visibility)
                    : new java.util.HashMap<>();
        }
    }
    public String getPassword(android.accounts.Account p0) {
        requireAccount(p0);
        synchronized (mStore) {
            AccountStore.Entry entry = mStore.get(p0);
            return entry != null ? entry.password : null;
        }
    }
    public String getPreviousName(android.accounts.Account p0) {
        requireAccount(p0);
        synchronized (mStore) {
            AccountStore.Entry entry = mStore.get(p0);
            return entry != null ? entry.previousName : null;
        }
    }
    public String getUserData(android.accounts.Account p0, String p1) {
        requireAccount(p0);
        if (p1 == null) throw new IllegalArgumentException("key is null");
        synchronized (mStore) {
            AccountStore.Entry entry = mStore.get(p0);
            return entry != null ? entry.userData.get(p1) : null;
        }
    }
    public android.accounts.AccountManagerFuture<java.lang.Boolean> hasFeatures(android.accounts.Account p0, String[] p1, android.accounts.AccountManagerCallback<java.lang.Boolean> p2, android.os.Handler p3) {
        requireAccount(p0);
        if (p1 == null) throw new IllegalArgumentException("features is null");
        return fail(p2, p3);
    }
    public void invalidateAuthToken(String p0, String p1) {
        requireType(p0);
        if (p1 == null) {
            return;
        }
        synchronized (mStore) {
            boolean changed = false;
            for (Account a : mStore.accounts(p0)) {
                changed |= mStore.get(a).authTokens.values().removeIf(p1::equals);
            }
            if (changed) {
                mStore.save();
            }
        }
    }
    public android.accounts.AccountManagerFuture<java.lang.Boolean> isCredentialsUpdateSuggested(android.accounts.Account p0, String p1, android.accounts.AccountManagerCallback<java.lang.Boolean> p2, android.os.Handler p3) {
        requireAccount(p0);
        if (android.text.TextUtils.isEmpty(p1)) throw new IllegalArgumentException("status token is empty");
        return fail(p2, p3);
    }
    @Deprecated public static android.content.Intent newChooseAccountIntent(android.accounts.Account p0, java.util.ArrayList<android.accounts.Account> p1, String[] p2, boolean p3, String p4, String p5, String[] p6, android.os.Bundle p7) {
        return newChooseAccountIntent(p0, p1, p2, p4, p5, p6, p7);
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
    public boolean notifyAccountAuthenticated(android.accounts.Account p0) {
        requireAccount(p0);
        synchronized (mStore) {
            return mStore.get(p0) != null;
        }
    }
    public String peekAuthToken(android.accounts.Account p0, String p1) {
        requireAccount(p0);
        requireTokenType(p1);
        synchronized (mStore) {
            AccountStore.Entry entry = mStore.get(p0);
            return entry != null ? entry.authTokens.get(p1) : null;
        }
    }
    @Deprecated public android.accounts.AccountManagerFuture<java.lang.Boolean> removeAccount(android.accounts.Account p0, android.accounts.AccountManagerCallback<java.lang.Boolean> p1, android.os.Handler p2) {
        requireAccount(p0);
        return done(removeAccountExplicitly(p0), p1, p2);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> removeAccount(android.accounts.Account p0, android.app.Activity p1, android.accounts.AccountManagerCallback<android.os.Bundle> p2, android.os.Handler p3) {
        requireAccount(p0);
        android.os.Bundle result = new android.os.Bundle();
        result.putBoolean(KEY_BOOLEAN_RESULT, removeAccountExplicitly(p0));
        return done(result, p2, p3);
    }
    public boolean removeAccountExplicitly(android.accounts.Account p0) {
        requireAccount(p0);
        synchronized (mStore) {
            if (!mStore.remove(p0)) {
                return false;
            }
        }
        accountsChanged();
        return true;
    }
    public void removeOnAccountsUpdatedListener(android.accounts.OnAccountsUpdateListener p0) {
        if (p0 == null) throw new IllegalArgumentException("listener is null");
        synchronized (mListeners) {
            mListeners.removeIf(l -> l.listener == p0);
        }
    }
    public android.accounts.AccountManagerFuture<android.accounts.Account> renameAccount(android.accounts.Account p0, String p1, android.accounts.AccountManagerCallback<android.accounts.Account> p2, android.os.Handler p3) {
        requireAccount(p0);
        if (android.text.TextUtils.isEmpty(p1)) throw new IllegalArgumentException("newName is empty or null.");
        Account renamed = new Account(p1, p0.type);
        synchronized (mStore) {
            if (mStore.get(p0) == null || mStore.get(renamed) != null) {
                // AOSP leaves both alone when the account is missing or the name is taken.
                return done(p0, p2, p3);
            }
            mStore.rename(p0, renamed);
        }
        accountsChanged();
        return done(renamed, p2, p3);
    }
    public boolean setAccountVisibility(android.accounts.Account p0, String p1, int p2) {
        requireAccount(p0);
        java.util.Objects.requireNonNull(p1, "packageName cannot be null");
        synchronized (mStore) {
            AccountStore.Entry entry = mStore.get(p0);
            if (entry == null) {
                return false;
            }
            entry.visibility.put(p1, p2);
            mStore.save();
            return true;
        }
    }
    public void setAuthToken(android.accounts.Account p0, String p1, String p2) {
        requireAccount(p0);
        requireTokenType(p1);
        synchronized (mStore) {
            AccountStore.Entry entry = mStore.get(p0);
            if (entry == null) {
                return;
            }
            if (p2 == null) {
                entry.authTokens.remove(p1);
            } else {
                entry.authTokens.put(p1, p2);
            }
            mStore.save();
        }
    }
    public void setPassword(android.accounts.Account p0, String p1) {
        requireAccount(p0);
        synchronized (mStore) {
            AccountStore.Entry entry = mStore.get(p0);
            if (entry == null || java.util.Objects.equals(entry.password, p1)) {
                return;
            }
            entry.password = p1;
            // AOSP: a new password invalidates the account's cached tokens.
            entry.authTokens.clear();
            mStore.save();
        }
    }
    public void setUserData(android.accounts.Account p0, String p1, String p2) {
        requireAccount(p0);
        if (p1 == null) throw new IllegalArgumentException("key is null");
        synchronized (mStore) {
            AccountStore.Entry entry = mStore.get(p0);
            if (entry == null) {
                return;
            }
            if (p2 == null) {
                entry.userData.remove(p1);
            } else {
                entry.userData.put(p1, p2);
            }
            mStore.save();
        }
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> startAddAccountSession(String p0, String p1, String[] p2, android.os.Bundle p3, android.app.Activity p4, android.accounts.AccountManagerCallback<android.os.Bundle> p5, android.os.Handler p6) {
        requireType(p0);
        return fail(p5, p6);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> startUpdateCredentialsSession(android.accounts.Account p0, String p1, android.os.Bundle p2, android.app.Activity p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        requireAccount(p0);
        return fail(p4, p5);
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> updateCredentials(android.accounts.Account p0, String p1, android.os.Bundle p2, android.app.Activity p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        requireAccount(p0);
        return fail(p4, p5);
    }

    /** Whether {@code type} is one of the app's own authenticator types. Lock mStore. */
    private boolean managed(String type) {
        return authenticators().containsKey(type);
    }

    /**
     * AOSP AccountAuthenticatorCache over the app's own services: each
     * {@code <account-authenticator>} meta-data names a type, its label, icons, preferences and
     * whether it caches tokens itself. Lock mStore.
     */
    private java.util.LinkedHashMap<String, AuthenticatorDescription> authenticators() {
        if (mAuthenticators != null) {
            return mAuthenticators;
        }
        mAuthenticators = new java.util.LinkedHashMap<>();
        android.content.pm.PackageManager pm = mContext.getPackageManager();
        android.content.Intent intent = new android.content.Intent(ACTION_AUTHENTICATOR_INTENT)
                .setPackage(mPackageName);
        for (android.content.pm.ResolveInfo ri : pm.queryIntentServices(intent,
                android.content.pm.PackageManager.GET_META_DATA)) {
            try (android.content.res.XmlResourceParser p =
                    ri.serviceInfo.loadXmlMetaData(pm, AUTHENTICATOR_META_DATA_NAME)) {
                if (p == null) {
                    continue;
                }
                int event;
                while ((event = p.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT
                        && event != org.xmlpull.v1.XmlPullParser.START_TAG) {
                    // skip to the root element
                }
                if (!AUTHENTICATOR_ATTRIBUTES_NAME.equals(p.getName())) {
                    continue;
                }
                android.content.res.TypedArray a = mContext.getResources().obtainAttributes(p,
                        AUTHENTICATOR_ATTRS);
                String type = a.getString(0);
                if (!android.text.TextUtils.isEmpty(type)) {
                    mAuthenticators.put(type, new AuthenticatorDescription(type, mPackageName,
                            a.getResourceId(1, 0), a.getResourceId(2, 0),
                            a.getResourceId(3, 0), a.getResourceId(4, 0),
                            a.getBoolean(5, false)));
                }
                a.recycle();
            } catch (org.xmlpull.v1.XmlPullParserException | java.io.IOException
                    | RuntimeException e) {
                android.util.Log.w("AccountManager", "Authenticator of "
                        + ri.serviceInfo.name + " not read: " + e);
            }
        }
        return mAuthenticators;
    }

    /** AOSP com.android.internal.R.styleable.AccountAuthenticator, in its order. */
    private static final int[] AUTHENTICATOR_ATTRS = {
        android.R.attr.accountType,
        android.R.attr.label,
        android.R.attr.icon,
        android.R.attr.smallIcon,
        android.R.attr.accountPreferences,
        android.R.attr.customTokens,
    };

    /**
     * AOSP's token cache answer: a token the authenticator set or the app cached for the
     * account, unless the authenticator caches its own; else the authenticator would be asked.
     */
    private AccountManagerFuture<android.os.Bundle> cachedToken(Account account,
            String tokenType, AccountManagerCallback<android.os.Bundle> callback,
            android.os.Handler handler) {
        String token;
        synchronized (mStore) {
            AuthenticatorDescription d = authenticators().get(account.type);
            AccountStore.Entry entry = mStore.get(account);
            token = d != null && !d.customTokens && entry != null
                    ? entry.authTokens.get(tokenType) : null;
        }
        if (token == null) {
            return fail(callback, handler);
        }
        android.os.Bundle result = new android.os.Bundle();
        result.putString(KEY_ACCOUNT_NAME, account.name);
        result.putString(KEY_ACCOUNT_TYPE, account.type);
        result.putString(KEY_AUTHTOKEN, token);
        return done(result, callback, handler);
    }

    /** Tells every listener the accounts of its types, as after AOSP's accounts broadcast. */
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

    /** A request no authenticator can serve: AOSP's "bind failure". */
    private static <T> AccountManagerFuture<T> fail(AccountManagerCallback<T> callback,
            android.os.Handler handler) {
        return new Done<>(null, new AuthenticatorException("bind failure"), callback, handler);
    }

    private static <T> AccountManagerFuture<T> done(T result, AccountManagerCallback<T> callback,
            android.os.Handler handler) {
        return new Done<>(result, null, callback, handler);
    }

    /** A future completed at creation; its callback runs on the handler (else main thread). */
    private static final class Done<T> implements AccountManagerFuture<T> {
        private final T mResult;
        private final AuthenticatorException mError;

        Done(T result, AuthenticatorException error, AccountManagerCallback<T> callback,
                android.os.Handler handler) {
            mResult = result;
            mError = error;
            if (callback != null) {
                (handler != null ? handler : new android.os.Handler(android.os.Looper.getMainLooper()))
                        .post(() -> callback.run(this));
            }
        }

        public boolean cancel(boolean mayInterruptIfRunning) {
            return false;
        }

        public boolean isCancelled() {
            return false;
        }

        public boolean isDone() {
            return true;
        }

        public T getResult() throws AuthenticatorException {
            if (mError != null) throw mError;
            return mResult;
        }

        public T getResult(long timeout, java.util.concurrent.TimeUnit unit)
                throws AuthenticatorException {
            return getResult();
        }
    }
}
