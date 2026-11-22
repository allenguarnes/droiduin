package android.accounts;

/**
 * The {@code account} service with no authenticators: the host has no account store, so every
 * account list is empty and listeners never fire.
 */
public class AccountManager {
    private static final AccountManager INSTANCE = new AccountManager();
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
    AccountManager() {
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> addAccount(String p0, String p1, String[] p2, android.os.Bundle p3, android.app.Activity p4, android.accounts.AccountManagerCallback<android.os.Bundle> p5, android.os.Handler p6) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#addAccount(java.lang.String,java.lang.String,java.lang.String[],android.os.Bundle,android.app.Activity,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public boolean addAccountExplicitly(android.accounts.Account p0, String p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#addAccountExplicitly(android.accounts.Account,java.lang.String,android.os.Bundle)");
    }
    public boolean addAccountExplicitly(android.accounts.Account p0, String p1, android.os.Bundle p2, java.util.Map<java.lang.String, java.lang.Integer> p3) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#addAccountExplicitly(android.accounts.Account,java.lang.String,android.os.Bundle,java.util.Map)");
    }
    public void addOnAccountsUpdatedListener(android.accounts.OnAccountsUpdateListener p0, android.os.Handler p1, boolean p2) {
        if (p0 == null) throw new IllegalArgumentException("the listener is null");
        if (p2) (p1 != null ? p1 : new android.os.Handler(android.os.Looper.getMainLooper())).post(() -> p0.onAccountsUpdated(NONE));
    }
    public void addOnAccountsUpdatedListener(android.accounts.OnAccountsUpdateListener p0, android.os.Handler p1, boolean p2, String[] p3) {
        if (p0 == null) throw new IllegalArgumentException("the listener is null");
        if (p2) (p1 != null ? p1 : new android.os.Handler(android.os.Looper.getMainLooper())).post(() -> p0.onAccountsUpdated(NONE));
    }
    public String blockingGetAuthToken(android.accounts.Account p0, String p1, boolean p2) throws android.accounts.AuthenticatorException, java.io.IOException, android.accounts.OperationCanceledException {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#blockingGetAuthToken(android.accounts.Account,java.lang.String,boolean)");
    }
    public void clearPassword(android.accounts.Account p0) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#clearPassword(android.accounts.Account)");
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> confirmCredentials(android.accounts.Account p0, android.os.Bundle p1, android.app.Activity p2, android.accounts.AccountManagerCallback<android.os.Bundle> p3, android.os.Handler p4) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#confirmCredentials(android.accounts.Account,android.os.Bundle,android.app.Activity,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> editProperties(String p0, android.app.Activity p1, android.accounts.AccountManagerCallback<android.os.Bundle> p2, android.os.Handler p3) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#editProperties(java.lang.String,android.app.Activity,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> finishSession(android.os.Bundle p0, android.app.Activity p1, android.accounts.AccountManagerCallback<android.os.Bundle> p2, android.os.Handler p3) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#finishSession(android.os.Bundle,android.app.Activity,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public static android.accounts.AccountManager get(android.content.Context p0) {
        return INSTANCE;
    }
    public int getAccountVisibility(android.accounts.Account p0, String p1) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#getAccountVisibility(android.accounts.Account,java.lang.String)");
    }
    public android.accounts.Account[] getAccounts() {
        return NONE;
    }
    public java.util.Map<android.accounts.Account, java.lang.Integer> getAccountsAndVisibilityForPackage(String p0, String p1) {
        return new java.util.HashMap<>();
    }
    public android.accounts.Account[] getAccountsByType(String p0) {
        return NONE;
    }
    public android.accounts.AccountManagerFuture<android.accounts.Account[]> getAccountsByTypeAndFeatures(String p0, String[] p1, android.accounts.AccountManagerCallback<android.accounts.Account[]> p2, android.os.Handler p3) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#getAccountsByTypeAndFeatures(java.lang.String,java.lang.String[],android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public android.accounts.Account[] getAccountsByTypeForPackage(String p0, String p1) {
        return NONE;
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthToken(android.accounts.Account p0, String p1, android.os.Bundle p2, android.app.Activity p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#getAuthToken(android.accounts.Account,java.lang.String,android.os.Bundle,android.app.Activity,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    @Deprecated public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthToken(android.accounts.Account p0, String p1, boolean p2, android.accounts.AccountManagerCallback<android.os.Bundle> p3, android.os.Handler p4) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#getAuthToken(android.accounts.Account,java.lang.String,boolean,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthToken(android.accounts.Account p0, String p1, android.os.Bundle p2, boolean p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#getAuthToken(android.accounts.Account,java.lang.String,android.os.Bundle,boolean,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> getAuthTokenByFeatures(String p0, String p1, String[] p2, android.app.Activity p3, android.os.Bundle p4, android.os.Bundle p5, android.accounts.AccountManagerCallback<android.os.Bundle> p6, android.os.Handler p7) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#getAuthTokenByFeatures(java.lang.String,java.lang.String,java.lang.String[],android.app.Activity,android.os.Bundle,android.os.Bundle,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public android.accounts.AuthenticatorDescription[] getAuthenticatorTypes() {
        return new android.accounts.AuthenticatorDescription[0];
    }
    public java.util.Map<java.lang.String, java.lang.Integer> getPackagesAndVisibilityForAccount(android.accounts.Account p0) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#getPackagesAndVisibilityForAccount(android.accounts.Account)");
    }
    public String getPassword(android.accounts.Account p0) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#getPassword(android.accounts.Account)");
    }
    public String getPreviousName(android.accounts.Account p0) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#getPreviousName(android.accounts.Account)");
    }
    public String getUserData(android.accounts.Account p0, String p1) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#getUserData(android.accounts.Account,java.lang.String)");
    }
    public android.accounts.AccountManagerFuture<java.lang.Boolean> hasFeatures(android.accounts.Account p0, String[] p1, android.accounts.AccountManagerCallback<java.lang.Boolean> p2, android.os.Handler p3) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#hasFeatures(android.accounts.Account,java.lang.String[],android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public void invalidateAuthToken(String p0, String p1) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#invalidateAuthToken(java.lang.String,java.lang.String)");
    }
    public android.accounts.AccountManagerFuture<java.lang.Boolean> isCredentialsUpdateSuggested(android.accounts.Account p0, String p1, android.accounts.AccountManagerCallback<java.lang.Boolean> p2, android.os.Handler p3) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#isCredentialsUpdateSuggested(android.accounts.Account,java.lang.String,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    @Deprecated public static android.content.Intent newChooseAccountIntent(android.accounts.Account p0, java.util.ArrayList<android.accounts.Account> p1, String[] p2, boolean p3, String p4, String p5, String[] p6, android.os.Bundle p7) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#newChooseAccountIntent(android.accounts.Account,java.util.ArrayList,java.lang.String[],boolean,java.lang.String,java.lang.String,java.lang.String[],android.os.Bundle)");
    }
    public static android.content.Intent newChooseAccountIntent(android.accounts.Account p0, java.util.List<android.accounts.Account> p1, String[] p2, String p3, String p4, String[] p5, android.os.Bundle p6) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#newChooseAccountIntent(android.accounts.Account,java.util.List,java.lang.String[],java.lang.String,java.lang.String,java.lang.String[],android.os.Bundle)");
    }
    public boolean notifyAccountAuthenticated(android.accounts.Account p0) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#notifyAccountAuthenticated(android.accounts.Account)");
    }
    public String peekAuthToken(android.accounts.Account p0, String p1) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#peekAuthToken(android.accounts.Account,java.lang.String)");
    }
    @Deprecated public android.accounts.AccountManagerFuture<java.lang.Boolean> removeAccount(android.accounts.Account p0, android.accounts.AccountManagerCallback<java.lang.Boolean> p1, android.os.Handler p2) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#removeAccount(android.accounts.Account,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> removeAccount(android.accounts.Account p0, android.app.Activity p1, android.accounts.AccountManagerCallback<android.os.Bundle> p2, android.os.Handler p3) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#removeAccount(android.accounts.Account,android.app.Activity,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public boolean removeAccountExplicitly(android.accounts.Account p0) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#removeAccountExplicitly(android.accounts.Account)");
    }
    public void removeOnAccountsUpdatedListener(android.accounts.OnAccountsUpdateListener p0) {
        if (p0 == null) throw new IllegalArgumentException("listener is null");
    }
    public android.accounts.AccountManagerFuture<android.accounts.Account> renameAccount(android.accounts.Account p0, String p1, android.accounts.AccountManagerCallback<android.accounts.Account> p2, android.os.Handler p3) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#renameAccount(android.accounts.Account,java.lang.String,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public boolean setAccountVisibility(android.accounts.Account p0, String p1, int p2) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#setAccountVisibility(android.accounts.Account,java.lang.String,int)");
    }
    public void setAuthToken(android.accounts.Account p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#setAuthToken(android.accounts.Account,java.lang.String,java.lang.String)");
    }
    public void setPassword(android.accounts.Account p0, String p1) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#setPassword(android.accounts.Account,java.lang.String)");
    }
    public void setUserData(android.accounts.Account p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#setUserData(android.accounts.Account,java.lang.String,java.lang.String)");
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> startAddAccountSession(String p0, String p1, String[] p2, android.os.Bundle p3, android.app.Activity p4, android.accounts.AccountManagerCallback<android.os.Bundle> p5, android.os.Handler p6) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#startAddAccountSession(java.lang.String,java.lang.String,java.lang.String[],android.os.Bundle,android.app.Activity,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> startUpdateCredentialsSession(android.accounts.Account p0, String p1, android.os.Bundle p2, android.app.Activity p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#startUpdateCredentialsSession(android.accounts.Account,java.lang.String,android.os.Bundle,android.app.Activity,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
    public android.accounts.AccountManagerFuture<android.os.Bundle> updateCredentials(android.accounts.Account p0, String p1, android.os.Bundle p2, android.app.Activity p3, android.accounts.AccountManagerCallback<android.os.Bundle> p4, android.os.Handler p5) {
        throw new droiduin.NotImplemented("android.accounts.AccountManager#updateCredentials(android.accounts.Account,java.lang.String,android.os.Bundle,android.app.Activity,android.accounts.AccountManagerCallback,android.os.Handler)");
    }
}
