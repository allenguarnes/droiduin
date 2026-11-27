package com.example.sync;

import android.accounts.AbstractAccountAuthenticator;
import android.accounts.Account;
import android.accounts.AccountAuthenticatorResponse;
import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;

/** The authenticator of the app's own account type: accounts are added explicitly. */
public class AuthService extends Service {
    private Authenticator mAuthenticator;

    @Override
    public void onCreate() {
        mAuthenticator = new Authenticator(this);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return mAuthenticator.getIBinder();
    }

    static final class Authenticator extends AbstractAccountAuthenticator {
        Authenticator(Service service) {
            super(service);
        }

        @Override
        public Bundle addAccount(AccountAuthenticatorResponse r, String type, String token,
                String[] features, Bundle options) {
            return null;
        }

        @Override
        public Bundle confirmCredentials(AccountAuthenticatorResponse r, Account a, Bundle o) {
            return null;
        }

        @Override
        public Bundle editProperties(AccountAuthenticatorResponse r, String type) {
            return null;
        }

        @Override
        public Bundle getAuthToken(AccountAuthenticatorResponse r, Account a, String type,
                Bundle o) {
            return null;
        }

        @Override
        public String getAuthTokenLabel(String type) {
            return null;
        }

        @Override
        public Bundle hasFeatures(AccountAuthenticatorResponse r, Account a, String[] f) {
            return null;
        }

        @Override
        public Bundle updateCredentials(AccountAuthenticatorResponse r, Account a, String type,
                Bundle o) {
            return null;
        }
    }
}
