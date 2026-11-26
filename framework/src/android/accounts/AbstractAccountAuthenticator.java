package android.accounts;

/**
 * An app's account authenticator. Its service's {@link #getIBinder} takes no calls from other
 * processes: requests come from droiduin-system's account manager to the framework of the
 * authenticator's own process ({@code droiduin.app.AccountSessions}), which binds the service
 * there, finds the authenticator behind the binder ({@link #of}) and calls it with the
 * caller's uid and pid in the options, as Android's system server would.
 */
public abstract class AbstractAccountAuthenticator {
    private final Transport mBinder = new Transport();

    /** The service's binder: only this process's framework reaches the authenticator. */
    private final class Transport extends android.os.Binder {
        AbstractAccountAuthenticator authenticator() {
            return AbstractAccountAuthenticator.this;
        }

        @Override
        protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply,
                int flags) {
            android.util.Log.w("AccountAuthenticator", "Refused call " + code + " from uid "
                    + android.os.Binder.getCallingUid() + ": requests come from the system");
            return false;
        }
    }

    /** The authenticator whose {@link #getIBinder} {@code binder} is, or null. */
    @droiduin.Internal
    public static AbstractAccountAuthenticator of(android.os.IBinder binder) {
        return binder instanceof Transport t ? t.authenticator() : null;
    }

    public static final String KEY_CUSTOM_TOKEN_EXPIRY = "android.accounts.expiry";
    public AbstractAccountAuthenticator(android.content.Context p0) {
    }
    public abstract android.os.Bundle addAccount(android.accounts.AccountAuthenticatorResponse p0, String p1, String p2, String[] p3, android.os.Bundle p4) throws android.accounts.NetworkErrorException;
    public android.os.Bundle addAccountFromCredentials(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, android.os.Bundle p2) throws android.accounts.NetworkErrorException {
        return booleanResult(false);
    }
    public abstract android.os.Bundle confirmCredentials(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, android.os.Bundle p2) throws android.accounts.NetworkErrorException;
    public abstract android.os.Bundle editProperties(android.accounts.AccountAuthenticatorResponse p0, String p1);
    public android.os.Bundle finishSession(android.accounts.AccountAuthenticatorResponse p0, String p1, android.os.Bundle p2) throws android.accounts.NetworkErrorException {
        throw new droiduin.NotImplemented("android.accounts.AbstractAccountAuthenticator#finishSession(android.accounts.AccountAuthenticatorResponse,java.lang.String,android.os.Bundle)");
    }
    public android.os.Bundle getAccountCredentialsForCloning(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1) throws android.accounts.NetworkErrorException {
        return booleanResult(false);
    }
    public android.os.Bundle getAccountRemovalAllowed(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1) throws android.accounts.NetworkErrorException {
        return booleanResult(true);
    }
    public abstract android.os.Bundle getAuthToken(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, String p2, android.os.Bundle p3) throws android.accounts.NetworkErrorException;
    public abstract String getAuthTokenLabel(String p0);
    public final android.os.IBinder getIBinder() {
        return mBinder;
    }
    public abstract android.os.Bundle hasFeatures(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, String[] p2) throws android.accounts.NetworkErrorException;
    public android.os.Bundle isCredentialsUpdateSuggested(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, String p2) throws android.accounts.NetworkErrorException {
        return booleanResult(false);
    }
    public android.os.Bundle startAddAccountSession(android.accounts.AccountAuthenticatorResponse p0, String p1, String p2, String[] p3, android.os.Bundle p4) throws android.accounts.NetworkErrorException {
        throw new droiduin.NotImplemented("android.accounts.AbstractAccountAuthenticator#startAddAccountSession(android.accounts.AccountAuthenticatorResponse,java.lang.String,java.lang.String,java.lang.String[],android.os.Bundle)");
    }
    public android.os.Bundle startUpdateCredentialsSession(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, String p2, android.os.Bundle p3) throws android.accounts.NetworkErrorException {
        throw new droiduin.NotImplemented("android.accounts.AbstractAccountAuthenticator#startUpdateCredentialsSession(android.accounts.AccountAuthenticatorResponse,android.accounts.Account,java.lang.String,android.os.Bundle)");
    }
    public abstract android.os.Bundle updateCredentials(android.accounts.AccountAuthenticatorResponse p0, android.accounts.Account p1, String p2, android.os.Bundle p3) throws android.accounts.NetworkErrorException;

    /** AOSP's default answers: {@code KEY_BOOLEAN_RESULT}. */
    private static android.os.Bundle booleanResult(boolean value) {
        android.os.Bundle result = new android.os.Bundle();
        result.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, value);
        return result;
    }
}
