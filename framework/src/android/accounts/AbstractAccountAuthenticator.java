package android.accounts;

/**
 * An app's account authenticator. No account service binds to it here (the device has no
 * account store), so {@link #getIBinder} returns a plain binder for the app's service to hand
 * out, and the request methods are never called by the system.
 */
public abstract class AbstractAccountAuthenticator {
    private final android.os.IBinder mBinder = new android.os.Binder();
    public static final String KEY_CUSTOM_TOKEN_EXPIRY = "android.accounts.expiry";
    public AbstractAccountAuthenticator(android.content.Context p0) {
    }
    public abstract android.os.Bundle addAccount(android.accounts.AccountAuthenticatorResponse p0, String p1, String p2, String[] p3, android.os.Bundle p4) throws android.accounts.NetworkErrorException;
    public android.os.Bundle addAccountFromCredentials(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, android.os.Bundle p2) throws android.accounts.NetworkErrorException {
        throw new droiduin.NotImplemented("android.accounts.AbstractAccountAuthenticator#addAccountFromCredentials(android.accounts.AccountAuthenticatorResponse,android.accounts.Account,android.os.Bundle)");
    }
    public abstract android.os.Bundle confirmCredentials(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, android.os.Bundle p2) throws android.accounts.NetworkErrorException;
    public abstract android.os.Bundle editProperties(android.accounts.AccountAuthenticatorResponse p0, String p1);
    public android.os.Bundle finishSession(android.accounts.AccountAuthenticatorResponse p0, String p1, android.os.Bundle p2) throws android.accounts.NetworkErrorException {
        throw new droiduin.NotImplemented("android.accounts.AbstractAccountAuthenticator#finishSession(android.accounts.AccountAuthenticatorResponse,java.lang.String,android.os.Bundle)");
    }
    public android.os.Bundle getAccountCredentialsForCloning(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1) throws android.accounts.NetworkErrorException {
        throw new droiduin.NotImplemented("android.accounts.AbstractAccountAuthenticator#getAccountCredentialsForCloning(android.accounts.AccountAuthenticatorResponse,android.accounts.Account)");
    }
    public android.os.Bundle getAccountRemovalAllowed(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1) throws android.accounts.NetworkErrorException {
        throw new droiduin.NotImplemented("android.accounts.AbstractAccountAuthenticator#getAccountRemovalAllowed(android.accounts.AccountAuthenticatorResponse,android.accounts.Account)");
    }
    public abstract android.os.Bundle getAuthToken(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, String p2, android.os.Bundle p3) throws android.accounts.NetworkErrorException;
    public abstract String getAuthTokenLabel(String p0);
    public final android.os.IBinder getIBinder() {
        return mBinder;
    }
    public abstract android.os.Bundle hasFeatures(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, String[] p2) throws android.accounts.NetworkErrorException;
    public android.os.Bundle isCredentialsUpdateSuggested(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, String p2) throws android.accounts.NetworkErrorException {
        throw new droiduin.NotImplemented("android.accounts.AbstractAccountAuthenticator#isCredentialsUpdateSuggested(android.accounts.AccountAuthenticatorResponse,android.accounts.Account,java.lang.String)");
    }
    public android.os.Bundle startAddAccountSession(android.accounts.AccountAuthenticatorResponse p0, String p1, String p2, String[] p3, android.os.Bundle p4) throws android.accounts.NetworkErrorException {
        throw new droiduin.NotImplemented("android.accounts.AbstractAccountAuthenticator#startAddAccountSession(android.accounts.AccountAuthenticatorResponse,java.lang.String,java.lang.String,java.lang.String[],android.os.Bundle)");
    }
    public android.os.Bundle startUpdateCredentialsSession(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, String p2, android.os.Bundle p3) throws android.accounts.NetworkErrorException {
        throw new droiduin.NotImplemented("android.accounts.AbstractAccountAuthenticator#startUpdateCredentialsSession(android.accounts.AccountAuthenticatorResponse,android.accounts.Account,java.lang.String,android.os.Bundle)");
    }
    public abstract android.os.Bundle updateCredentials(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, String p2, android.os.Bundle p3) throws android.accounts.NetworkErrorException;
}
