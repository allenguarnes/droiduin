package droiduin.app;

import android.accounts.AbstractAccountAuthenticator;
import android.accounts.Account;
import android.accounts.AccountAuthenticatorResponse;
import android.accounts.AccountManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

/**
 * Account requests of other apps for this app's authenticator, as Android's
 * AccountManagerService {@code Session} runs them: droiduin-system's account manager checked
 * the caller and sends the request here ({@link AppThread}, {@code SCHEDULE_ACCOUNT_SESSION},
 * the process started in the background if needed) with the caller's uid, pid and package,
 * which only the broker writes. This binds the authenticator service in this process, puts
 * {@code KEY_CALLER_UID}, {@code KEY_CALLER_PID} (and for a token, the caller's package as
 * {@code KEY_ANDROID_PACKAGE_NAME}) into the options and calls the authenticator on a worker
 * thread (Android calls it on a binder thread; authenticators block on the network).
 *
 * <p>The authenticator answers through a {@link Hook} (its {@link AccountAuthenticatorResponse},
 * also what its activity gets in an intent), which caches a returned token for the account
 * when the authenticator doesn't cache its own ({@code customTokens}), removes the account when
 * removal is allowed (this app owns the type, so both are its own calls), turns a result
 * carrying {@code KEY_ERROR_CODE} into an error, and forwards everything to the caller's
 * response binder. A result with {@code KEY_INTENT} keeps the session open for the activity's
 * answer when the caller passed an activity to start it from ({@link #EXPECT_ACTIVITY});
 * otherwise the caller only gets the intent and the session ends, as AOSP's
 * {@code Session.onResult}. Only this app's own processes may answer: the hook travels inside
 * that intent through the caller, which must not be able to forge a result.
 *
 * <p>{@code getAuthToken(..., notifyAuthFailure=true, ...)} ({@link #NOTIFY_AUTH_FAILURE}):
 * when the authenticator answers with an intent instead of a token, and keeps no tokens of its
 * own, the user gets AOSP's "Sign-in error for <account>" notification, whose click opens that
 * intent; it goes once a token for the account comes (AOSP {@code doNotification} and
 * {@code cancelNotification}). Android's system posts it; here the authenticator's process
 * does, on a channel of its own ({@link #CHANNEL}).
 *
 * <p>Methods mirror crates/system/src/broker/am/accounts/mod.rs.
 */
final class AccountSessions {
    private static final String TAG = "AccountSessions";
    static final int ADD_ACCOUNT = 0;
    static final int GET_AUTH_TOKEN = 1;
    static final int CONFIRM_CREDENTIALS = 2;
    static final int UPDATE_CREDENTIALS = 3;
    static final int EDIT_PROPERTIES = 4;
    static final int HAS_FEATURES = 5;
    static final int REMOVAL_ALLOWED = 6;
    static final int IS_CREDENTIALS_UPDATE_SUGGESTED = 7;
    // Request flags (android.accounts.AccountManager's).
    /** The caller passed an activity: it starts a returned intent. */
    static final int EXPECT_ACTIVITY = 1;
    /** {@code getAuthToken}'s {@code notifyAuthFailure}. */
    static final int NOTIFY_AUTH_FAILURE = 2;
    /** The sign-in notifications' channel. */
    private static final String CHANNEL = "droiduin.accounts";

    /** Sessions open (main thread). */
    private static int sRunning;

    private AccountSessions() {}

    /** One request, as the broker sent it. */
    static final class Request {
        String pkg;
        String cls;
        int method;
        String type;
        String name;
        String tokenType;
        String[] strings;
        int flags;
        int callerUid;
        int callerPid;
        String callerPackage;
        boolean customTokens;
        IBinder response;
        Bundle options;

        Account account() {
            return name != null ? new Account(name, type) : null;
        }
    }

    /** Reads a {@code SCHEDULE_ACCOUNT_SESSION} call (any thread). */
    static Request read(Parcel data, ClassLoader loader, String pkg) {
        Request r = new Request();
        r.pkg = pkg;
        r.cls = data.readString();
        r.method = data.readInt();
        r.type = data.readString();
        r.name = data.readString();
        r.tokenType = data.readString();
        int n = data.readInt();
        r.strings = new String[Math.max(n, 0)];
        for (int i = 0; i < n; i++) {
            r.strings[i] = data.readString();
        }
        r.flags = data.readInt();
        r.callerUid = data.readInt();
        r.callerPid = data.readInt();
        r.callerPackage = data.readString();
        r.customTokens = data.readInt() != 0;
        // The caller's own part: its response binder and options.
        r.response = data.readStrongBinder();
        r.options = data.readBundle(loader);
        return r;
    }

    /** Whether a session is open (main thread): the process stays. */
    static boolean running() {
        return sRunning > 0;
    }

    /** Main thread: binds the authenticator and runs {@code r}. */
    static void run(Request r) {
        sRunning++;
        if (Log.DIAGNOSTICS) {
            Log.i(TAG, "Request " + r.method + " for " + r.type + " from " + r.callerPackage);
        }
        Intent intent = new Intent(AccountManager.ACTION_AUTHENTICATOR_INTENT)
                .setClassName(r.pkg, r.cls);
        Hook hook = new Hook(r);
        ServiceConnection connection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                AbstractAccountAuthenticator a = AbstractAccountAuthenticator.of(binder);
                if (a == null) {
                    hook.error(AccountManager.ERROR_CODE_REMOTE_EXCEPTION,
                            "not an authenticator");
                    return;
                }
                if (Log.DIAGNOSTICS) {
                    Log.i(TAG, "Authenticator " + r.cls + " bound for request " + r.method);
                }
                Thread t = new Thread(() -> call(a, r, hook), "AccountSession");
                t.setDaemon(true);
                t.start();
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                hook.error(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "authenticator died");
            }
        };
        hook.mConnection = connection;
        if (!Services.bind(intent, connection, Context.BIND_AUTO_CREATE, null)) {
            hook.mConnection = null;
            hook.error(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "bind failure");
        }
    }

    /** Calls the authenticator (worker thread); a returned Bundle is the result. */
    private static void call(AbstractAccountAuthenticator a, Request r, Hook hook) {
        Bundle options = r.options != null ? r.options : new Bundle();
        options.putInt(AccountManager.KEY_CALLER_UID, r.callerUid);
        options.putInt(AccountManager.KEY_CALLER_PID, r.callerPid);
        AccountAuthenticatorResponse response = new AccountAuthenticatorResponse(hook);
        Bundle result;
        try {
            result = switch (r.method) {
                case ADD_ACCOUNT -> a.addAccount(response, r.type, r.tokenType, r.strings,
                        options);
                case GET_AUTH_TOKEN -> {
                    options.putString(AccountManager.KEY_ANDROID_PACKAGE_NAME, r.callerPackage);
                    yield a.getAuthToken(response, r.account(), r.tokenType, options);
                }
                case CONFIRM_CREDENTIALS -> a.confirmCredentials(response, r.account(), options);
                case UPDATE_CREDENTIALS -> a.updateCredentials(response, r.account(),
                        r.tokenType, options);
                case EDIT_PROPERTIES -> a.editProperties(response, r.type);
                case HAS_FEATURES -> a.hasFeatures(response, r.account(), r.strings);
                case REMOVAL_ALLOWED -> a.getAccountRemovalAllowed(response, r.account());
                case IS_CREDENTIALS_UPDATE_SUGGESTED -> a.isCredentialsUpdateSuggested(response,
                        r.account(), r.tokenType);
                default -> throw new UnsupportedOperationException("request " + r.method);
            };
        } catch (android.accounts.NetworkErrorException e) {
            hook.error(AccountManager.ERROR_CODE_NETWORK_ERROR, e.getMessage());
            return;
        } catch (UnsupportedOperationException e) {
            hook.error(AccountManager.ERROR_CODE_UNSUPPORTED_OPERATION, e.getMessage());
            return;
        } catch (RuntimeException e) {
            Log.w(TAG, "Authenticator failed: " + e, e);
            hook.error(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, e.toString());
            return;
        }
        if (result != null) {
            response.onResult(result);
        }
    }

    /**
     * Posts the sign-in notification for {@code r}'s account opening {@code intent}, or with
     * null cancels it.
     */
    private static void signInNotification(Request r, Intent intent) {
        android.app.Application app = Services.application();
        android.app.NotificationManager nm = app != null
                ? app.getSystemService(android.app.NotificationManager.class) : null;
        if (nm == null || r.name == null) {
            return;
        }
        String tag = "signin:" + r.type + ":" + r.name;
        if (intent == null) {
            nm.cancel(tag, 0);
            return;
        }
        android.content.res.Resources res = android.content.res.Resources.getSystem();
        int title = res.getIdentifier("notification_title", "string", "android");
        nm.createNotificationChannel(new android.app.NotificationChannel(CHANNEL,
                "Accounts", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        android.app.PendingIntent click = android.app.PendingIntent.getActivity(app, 0, intent,
                android.app.PendingIntent.FLAG_CANCEL_CURRENT
                        | android.app.PendingIntent.FLAG_IMMUTABLE);
        nm.notify(tag, 0, new android.app.Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setWhen(0)
                .setContentTitle(title != 0 ? res.getString(title, r.name)
                        : "Sign-in error for " + r.name)
                .setContentIntent(click)
                .build());
        Log.i(TAG, "Sign-in notification for an account of " + r.type + " (asked by "
                + r.callerPackage + ")");
    }

    /** The authenticator's response binder for one request. */
    private static final class Hook extends Binder {
        private final Request mRequest;
        /** The binding to the authenticator service; null once the session ended. */
        ServiceConnection mConnection;
        private boolean mDone;

        Hook(Request r) {
            mRequest = r;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (Binder.getCallingUid() != android.os.Process.myUid()) {
                Log.w(TAG, "Refused an account response from uid " + Binder.getCallingUid());
                return false;
            }
            switch (code) {
                case AccountAuthenticatorResponse.ON_RESULT -> {
                    result(data.readBundle(Services.application() != null
                            ? Services.application().getClassLoader() : null));
                }
                case AccountAuthenticatorResponse.ON_ERROR -> error(data.readInt(),
                        data.readString());
                case AccountAuthenticatorResponse.ON_CONTINUED -> forward(code, null);
                default -> {
                    return false;
                }
            }
            return true;
        }

        private void result(Bundle b) {
            Request r = mRequest;
            if (b == null) {
                error(AccountManager.ERROR_CODE_INVALID_RESPONSE, "null bundle");
                return;
            }
            if (b.containsKey(AccountManager.KEY_ERROR_CODE)) {
                error(b.getInt(AccountManager.KEY_ERROR_CODE),
                        b.getString(AccountManager.KEY_ERROR_MESSAGE));
                return;
            }
            Intent intent = b.getParcelable(AccountManager.KEY_INTENT);
            boolean continues = intent != null && (r.flags & EXPECT_ACTIVITY) != 0;
            AccountManager am = AccountManager.get(Services.application());
            if (r.method == GET_AUTH_TOKEN && !r.customTokens) {
                String token = b.getString(AccountManager.KEY_AUTHTOKEN);
                String name = b.getString(AccountManager.KEY_ACCOUNT_NAME, r.name);
                String type = b.getString(AccountManager.KEY_ACCOUNT_TYPE, r.type);
                if (token != null && name != null && r.type.equals(type)) {
                    am.setAuthToken(new Account(name, type), r.tokenType, token);
                    signInNotification(r, null);
                } else if (intent != null && (r.flags & NOTIFY_AUTH_FAILURE) != 0) {
                    signInNotification(r, intent);
                }
            }
            if (r.method == REMOVAL_ALLOWED && !continues
                    && b.getBoolean(AccountManager.KEY_BOOLEAN_RESULT, false)) {
                am.removeAccountExplicitly(r.account());
            }
            Parcel p = Parcel.obtain();
            p.writeBundle(b);
            forward(AccountAuthenticatorResponse.ON_RESULT, p);
            if (!continues) {
                end();
            }
        }

        void error(int errorCode, String message) {
            Parcel p = Parcel.obtain();
            p.writeInt(errorCode);
            p.writeString(message);
            forward(AccountAuthenticatorResponse.ON_ERROR, p);
            end();
        }

        private void forward(int code, Parcel p) {
            if (Log.DIAGNOSTICS) {
                Log.i(TAG, "Answer " + code + " to " + mRequest.callerPackage);
            }
            synchronized (this) {
                if (mDone) {
                    if (p != null) {
                        p.recycle();
                    }
                    return;
                }
            }
            Parcel data = p != null ? p : Parcel.obtain();
            try {
                if (mRequest.response != null) {
                    mRequest.response.transact(code, data, null, IBinder.FLAG_ONEWAY);
                }
            } catch (android.os.RemoteException | RuntimeException e) {
                Log.w(TAG, "Response to " + mRequest.callerPackage + " not delivered: " + e);
            } finally {
                data.recycle();
            }
        }

        /** The session ended: unbinds the authenticator (main thread). */
        private void end() {
            synchronized (this) {
                if (mDone) {
                    return;
                }
                mDone = true;
            }
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (mConnection != null) {
                    Services.unbind(mConnection);
                    mConnection = null;
                }
                sRunning--;
                AppThread.idle();
            });
        }
    }
}
