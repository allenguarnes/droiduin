package droiduin.credentials;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.credentials.CreateCredentialException;
import android.credentials.GetCredentialException;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * An app's credential request, the app's side of AOSP's {@code CredentialManager} talking to
 * system_server's {@code GetRequestSession}, {@code CreateRequestSession} and
 * {@code ClearRequestSession}: here the app binds each enabled provider
 * ({@link CredentialProviders#enabled}, which droiduin-system checks again) and each system
 * provider ({@link CredentialProviders#system}, a system package's only) and sends it the
 * request; each provider's {@link ProviderHost} answers with how many entries it has, and the
 * entries themselves stay with the provider. Droiduin's selector, outside the app, shows them;
 * the app tells the provider whose entry the user picked, and gets the provider's final
 * response or error.
 *
 * <p>The selector stands in for AOSP's bottom-sheet activity over the app
 * ({@code droiduin.app.ActivityTask#startOutside}): the resumed Activity pauses from when it
 * shows until the request ends (the picked provider's own screens included), as under that
 * activity, which stays until the provider answers.
 *
 * <p>Main thread only, except the selector, which blocks a thread of its own. A provider that
 * doesn't answer is left out, as AOSP's sessions do: AOSP gives each provider call
 * {@link #REQUEST_TIMEOUT_MS} ({@code RemoteCredentialService.TIMEOUT_REQUEST_MILLIS}),
 * binding included, but a provider's cold start here is a whole JVM start and its
 * {@code Application.onCreate}, so that time counts from when the provider is connected, and
 * the start itself gets {@link #CONNECT_TIMEOUT_MS}.
 */
public final class ClientRequest {
    private static final String TAG = "CredentialManager";
    /** A provider's answer, from when its binder arrived (AOSP's per-request timeout). */
    private static final long REQUEST_TIMEOUT_MS = 3_000;
    /** A provider's process start up to its binder: a cold JVM start of a large app. */
    private static final long CONNECT_TIMEOUT_MS = 15_000;
    /** How long a prepared request ({@code prepareGetCredential}) waits to be shown. */
    private static final long PREPARED_TIMEOUT_MS = 5 * 60_000;

    public static final int GET = 0;
    public static final int CREATE = 1;
    public static final int CLEAR = 2;

    /** What the request ends with, on the main thread. */
    public interface Listener {
        /**
         * The providers answered and offer something (a prepared request): the credential
         * types of their credential entries, and whether any offers an unlock
         * (authentication) entry.
         */
        default void onPrepared(java.util.Set<String> credentialTypes,
                boolean hasAuthentication) {}

        /** The final response ({@code GetCredentialResponse}, {@code CreateCredentialResponse}, or null for a clear). */
        void onResult(Parcelable response);

        void onError(String type, String message);
    }

    private static int sNextId = 1;

    private final Context mContext;
    private final int mKind;
    private final int mSelectKind;
    private final boolean mPrepare;
    private final Consumer<Parcel> mRequest;
    private final Listener mListener;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final int mId = sNextId++;
    private final ArrayList<Provider> mProviders = new ArrayList<>();
    /** A prepared request that is never shown ends. */
    private final Runnable mTimeout = this::preparedTimedOut;
    private boolean mSelecting;
    /** What stands in for the selector's activity, from its first showing to the end. */
    private droiduin.app.ActivityTask.Outside mSelector;
    /** The provider whose entry the user picked, while it starts the entry. */
    private Provider mPicked;
    private boolean mShowWhenReady;
    private boolean mEnded;

    private ClientRequest(Context context, int kind, int selectKind, boolean prepare,
            Consumer<Parcel> request, Listener listener) {
        mContext = context.getApplicationContext() != null ? context.getApplicationContext()
                : context;
        mKind = kind;
        mSelectKind = selectKind;
        mPrepare = prepare;
        mRequest = request;
        mListener = listener;
    }

    /**
     * Starts a request of {@code kind} whose parcel {@code request} writes; {@code selectKind}
     * words the selector ({@code CredentialProviders.SELECT_*}). A {@code prepare} request
     * stops once the providers answered ({@link Listener#onPrepared}) until {@link #show}.
     */
    public static ClientRequest start(Context context, int kind, int selectKind, boolean prepare,
            Consumer<Parcel> request, Listener listener) {
        ClientRequest r = new ClientRequest(context, kind, selectKind, prepare, request, listener);
        r.mMain.post(r::bindAll);
        return r;
    }

    /** The selector kind for creating a credential of {@code type}. */
    public static int createKind(String type) {
        if (android.credentials.Credential.TYPE_PASSWORD_CREDENTIAL.equals(type)) {
            return CredentialProviders.SELECT_CREATE_PASSWORD;
        }
        if (Selection.TYPE_PUBLIC_KEY.equals(type)) {
            return CredentialProviders.SELECT_CREATE_PASSKEY;
        }
        return CredentialProviders.SELECT_CREATE_OTHER;
    }

    /** A prepared request goes on to the selector (any thread). */
    public void show() {
        mMain.post(() -> {
            if (mEnded) {
                mListener.onError(GetCredentialException.TYPE_INTERRUPTED,
                        "The prepared request is over");
                return;
            }
            mMain.removeCallbacks(mTimeout);
            mShowWhenReady = true;
            maybeSelect();
        });
    }

    /** The app cancelled (any thread): the request ends without an answer. */
    public void cancel() {
        mMain.post(() -> {
            Log.i(TAG, "Request " + mId + " cancelled");
            end();
        });
    }

    private void bindAll() {
        List<ComponentName> enabled = CredentialProviders.enabled();
        for (ComponentName c : enabled) {
            bind(c, Wire.SERVICE_INTERFACE);
        }
        for (ComponentName c : CredentialProviders.system(mContext)) {
            if (!enabled.contains(c)) {
                bind(c, Wire.SYSTEM_SERVICE_INTERFACE);
            }
        }
        if (mProviders.isEmpty()) {
            Log.i(TAG, "No credential provider for request " + mId);
            if (mKind == CLEAR) {
                finish(null);
            } else {
                none(null, null);
            }
            return;
        }
        mShowWhenReady = !mPrepare;
    }

    /** Binds provider {@code c} with {@code action} for this request. */
    private void bind(ComponentName c, String action) {
        if (c.getPackageName().equals(mContext.getPackageName())) {
            // The app's own provider is never sent its own requests (the host refuses).
            return;
        }
        Provider p = new Provider(c, action);
        if (p.bind()) {
            mProviders.add(p);
        } else {
            Log.w(TAG, "Credential provider " + c.flattenToShortString()
                    + " could not be bound");
        }
    }

    private void preparedTimedOut() {
        if (!mEnded) {
            Log.i(TAG, "Prepared request " + mId + " was never shown");
            end();
        }
    }

    /** {@code p} did not connect or answer in time: it is left out. */
    private void timedOut(Provider p) {
        if (mEnded || p.answered || p.ended) {
            return;
        }
        Log.w(TAG, "Credential provider " + p.component.flattenToShortString()
                + (p.host == null ? " did not start in time" : " did not answer in time"));
        p.answered = true;
        p.failedType = null;
        p.token = null;
        p.end();
        maybeSelect();
    }

    private boolean allAnswered() {
        for (Provider p : mProviders) {
            if (!p.answered) {
                return false;
            }
        }
        return true;
    }

    /** Once every provider answered: the clear's end, the prepared answer, or the selector. */
    private void maybeSelect() {
        if (mEnded || mSelecting || !allAnswered()) {
            return;
        }
        mMain.removeCallbacks(mTimeout);
        if (mKind == CLEAR) {
            Provider failed = null;
            boolean cleared = false;
            for (Provider p : mProviders) {
                cleared |= p.failedType == null;
                failed = p.failedType != null ? p : failed;
            }
            if (cleared || failed == null) {
                finish(null);
            } else {
                error(failed.failedType, failed.failedMessage);
            }
            return;
        }
        ArrayList<Provider> offering = new ArrayList<>();
        Provider failed = null;
        for (Provider p : mProviders) {
            if (p.token != null && p.total() > 0) {
                offering.add(p);
            } else if (p.failedType != null && failed == null) {
                failed = p;
            }
        }
        if (offering.isEmpty()) {
            none(failed != null ? failed.failedType : null,
                    failed != null ? failed.failedMessage : null);
            return;
        }
        if (!mShowWhenReady) {
            java.util.HashSet<String> types = new java.util.HashSet<>();
            boolean authentication = false;
            for (Provider p : offering) {
                types.addAll(java.util.Arrays.asList(p.types));
                authentication |= p.counts[Selection.UNLOCK] > 0;
            }
            mListener.onPrepared(types, authentication);
            mMain.postDelayed(mTimeout, PREPARED_TIMEOUT_MS);
            return;
        }
        select(offering);
    }

    /** Shows Droiduin's selector (off the main thread) with {@code offering}'s entries. */
    private void select(List<Provider> offering) {
        mSelecting = true;
        String[] packages = new String[offering.size()];
        String[] tokens = new String[offering.size()];
        for (int i = 0; i < packages.length; i++) {
            packages[i] = offering.get(i).component.getPackageName();
            tokens[i] = offering.get(i).token;
        }
        Log.i(TAG, "Showing the selector for request " + mId);
        if (mSelector == null) {
            mSelector = droiduin.app.ActivityTask.startOutside(null, -1, false);
        }
        Thread t = new Thread(() -> {
            int[] picked = CredentialProviders.select(mSelectKind, packages, tokens);
            mMain.post(() -> picked(offering, picked));
        }, "CredentialSelector");
        t.setDaemon(true);
        t.start();
    }

    private void picked(List<Provider> offering, int[] picked) {
        if (mEnded) {
            return;
        }
        if (picked == null || picked.length != 2 || picked[0] < 0
                || picked[0] >= offering.size()) {
            Log.i(TAG, "Selector cancelled");
            error(mKind == GET ? GetCredentialException.TYPE_USER_CANCELED
                    : CreateCredentialException.TYPE_USER_CANCELED,
                    "User cancelled the selector");
            return;
        }
        Provider p = offering.get(picked[0]);
        Log.i(TAG, "Picked entry " + picked[1] + " of "
                + p.component.flattenToShortString());
        if (p.ended) {
            // Its process went while the selector showed its entries.
            error(mKind == GET ? GetCredentialException.TYPE_UNKNOWN
                    : CreateCredentialException.TYPE_UNKNOWN, "The provider went away");
            return;
        }
        // Stays "selecting" until the provider answers: a result, an error, or new entries.
        p.answered = false;
        mPicked = p;
        p.call(Wire.SELECT, d -> {
            d.writeInt(mId);
            d.writeInt(picked[1]);
        });
    }

    /** No provider offers anything: AOSP's "no credentials" answer. */
    private void none(String type, String message) {
        if (type != null) {
            error(type, message);
        } else if (mKind == GET) {
            error(GetCredentialException.TYPE_NO_CREDENTIAL,
                    "No credentials available on this device.");
        } else {
            error(CreateCredentialException.TYPE_NO_CREATE_OPTIONS,
                    "No create options available.");
        }
    }

    private void finish(Parcelable response) {
        if (mEnded) {
            return;
        }
        end();
        mListener.onResult(response);
    }

    private void error(String type, String message) {
        if (mEnded) {
            return;
        }
        end();
        mListener.onError(type, message);
    }

    private void end() {
        if (mEnded) {
            return;
        }
        mEnded = true;
        mMain.removeCallbacks(mTimeout);
        if (mSelector != null) {
            mSelector.finish(android.app.Activity.RESULT_CANCELED, null);
        }
        for (Provider p : mProviders) {
            p.end();
        }
    }

    /** One provider's binding for this request. */
    private final class Provider implements ServiceConnection {
        final ComponentName component;
        /** {@link Wire#SERVICE_INTERFACE}, or {@link Wire#SYSTEM_SERVICE_INTERFACE}. */
        final String action;
        final Callback callback = new Callback(this);
        final Runnable timeout = () -> timedOut(this);
        IBinder host;
        boolean bound;
        boolean answered;
        boolean ended;
        String token;
        int[] counts = new int[4];
        /** The credential types of its credential entries. */
        String[] types = new String[0];
        String failedType;
        String failedMessage;

        Provider(ComponentName component, String action) {
            this.component = component;
            this.action = action;
        }

        int total() {
            int n = 0;
            for (int c : counts) {
                n += c;
            }
            return n;
        }

        boolean bind() {
            Intent intent = new Intent(action).setComponent(component);
            try {
                bound = mContext.bindService(intent, this,
                        Context.BIND_AUTO_CREATE | Context.BIND_ALLOW_ACTIVITY_STARTS);
            } catch (SecurityException e) {
                Log.w(TAG, "Binding " + component.flattenToShortString() + " refused: " + e);
                bound = false;
            }
            if (bound) {
                mMain.postDelayed(timeout, CONNECT_TIMEOUT_MS);
            }
            return bound;
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (ended || host != null) {
                return;
            }
            host = binder;
            mMain.removeCallbacks(timeout);
            mMain.postDelayed(timeout, REQUEST_TIMEOUT_MS);
            int code = mKind == GET ? Wire.BEGIN_GET
                    : mKind == CREATE ? Wire.BEGIN_CREATE : Wire.CLEAR;
            call(code, d -> {
                d.writeStrongBinder(callback);
                d.writeInt(mId);
                mRequest.accept(d);
            });
        }

        @Override
        public void onNullBinding(ComponentName name) {
            gone("gave no binder");
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            gone("died");
        }

        private void gone(String why) {
            Log.w(TAG, "Credential provider " + component.flattenToShortString() + " " + why);
            boolean picked = mSelecting && !answered;
            answered = true;
            token = null;
            end();
            if (picked) {
                error(mKind == GET ? GetCredentialException.TYPE_UNKNOWN
                        : CreateCredentialException.TYPE_UNKNOWN, "The provider went away");
                return;
            }
            maybeSelect();
        }

        void call(int code, Consumer<Parcel> writer) {
            if (host == null || ended) {
                return;
            }
            Parcel d = Parcel.obtain();
            try {
                writer.accept(d);
                host.transact(code, d, null, IBinder.FLAG_ONEWAY);
            } catch (RemoteException e) {
                Log.w(TAG, "Credential provider unreachable: " + e);
            } finally {
                d.recycle();
            }
        }

        void end() {
            if (ended) {
                return;
            }
            mMain.removeCallbacks(timeout);
            call(Wire.END, d -> d.writeInt(mId));
            ended = true;
            if (bound) {
                bound = false;
                try {
                    mContext.unbindService(this);
                } catch (IllegalArgumentException e) {
                    // already gone
                }
            }
        }

        /** The host's answer (main thread): {@link Callback} read it. */
        void answer(int code, Object[] v) {
            if (mEnded || ended) {
                return;
            }
            if (mSelecting && this != mPicked) {
                // Only the provider whose entry was picked answers while the selector is up.
                return;
            }
            mMain.removeCallbacks(timeout);
            switch (code) {
                case Wire.ENTRIES -> {
                    token = (String) v[0];
                    counts = (int[]) v[1];
                    if (counts == null || counts.length != 4) {
                        counts = new int[4];
                    }
                    types = v[2] != null ? (String[]) v[2] : new String[0];
                    answered = true;
                    failedType = null;
                    // After an unlock the selector shows again, with the new entries.
                    mSelecting = false;
                    mPicked = null;
                    maybeSelect();
                }
                case Wire.FAILED -> {
                    failedType = (String) v[0];
                    failedMessage = (String) v[1];
                    token = null;
                    if (mSelecting) {
                        error(failedType, failedMessage);
                        return;
                    }
                    answered = true;
                    maybeSelect();
                }
                case Wire.RESULT -> {
                    if (!mSelecting) {
                        return;
                    }
                    if (v[0] != null) {
                        finish((Parcelable) v[0]);
                    } else {
                        error(mKind == GET ? GetCredentialException.TYPE_UNKNOWN
                                : CreateCredentialException.TYPE_UNKNOWN,
                                "The provider's response could not be read");
                    }
                }
                case Wire.CLEARED -> {
                    answered = true;
                    failedType = null;
                    maybeSelect();
                }
                default -> {}
            }
        }
    }

    /** The binder a provider's host answers one request on; only that host holds it. */
    private final class Callback extends Binder {
        private final Provider mProvider;

        Callback(Provider provider) {
            mProvider = provider;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code < Wire.ENTRIES || code > Wire.CLEARED) {
                return super.onTransact(code, data, reply, flags);
            }
            if (data.readInt() != mId) {
                return true;
            }
            // Read here (the parcel is recycled after this call), handled on the main thread.
            Object[] v;
            try {
                v = switch (code) {
                    case Wire.ENTRIES -> new Object[] {data.readString(),
                            data.createIntArray(), data.createStringArray()};
                    case Wire.FAILED -> new Object[] {data.readString(), data.readString()};
                    case Wire.RESULT -> new Object[] {mKind == GET
                            ? data.readTypedObject(
                                    android.credentials.GetCredentialResponse.CREATOR)
                            : data.readTypedObject(
                                    android.credentials.CreateCredentialResponse.CREATOR)};
                    default -> new Object[0];
                };
            } catch (RuntimeException e) {
                // An answer that can't be read still ends the provider's part: as its failure.
                Log.w(TAG, "Unreadable answer " + code + " from "
                        + mProvider.component.flattenToShortString(), e);
                mMain.post(() -> mProvider.answer(Wire.FAILED, new Object[] {
                        mKind == CREATE ? CreateCredentialException.TYPE_UNKNOWN
                                : GetCredentialException.TYPE_UNKNOWN,
                        "The provider's answer could not be read"}));
                return true;
            }
            mMain.post(() -> mProvider.answer(code, v));
            return true;
        }
    }
}
