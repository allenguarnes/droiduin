package droiduin.credentials;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.pm.SigningInfo;
import android.content.res.XmlResourceParser;
import android.credentials.ClearCredentialStateException;
import android.credentials.CreateCredentialException;
import android.credentials.CreateCredentialResponse;
import android.credentials.CredentialOption;
import android.credentials.GetCredentialException;
import android.credentials.GetCredentialResponse;
import android.os.Binder;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.OutcomeReceiver;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.Process;
import android.os.RemoteException;
import android.service.credentials.BeginCreateCredentialRequest;
import android.service.credentials.BeginCreateCredentialResponse;
import android.service.credentials.BeginGetCredentialOption;
import android.service.credentials.BeginGetCredentialRequest;
import android.service.credentials.BeginGetCredentialResponse;
import android.service.credentials.CallingAppInfo;
import android.service.credentials.ClearCredentialStateRequest;
import android.service.credentials.CreateCredentialRequest;
import android.service.credentials.CredentialProviderService;
import android.service.credentials.GetCredentialRequest;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The binder a {@link CredentialProviderService} returns from {@code onBind}: Droiduin's
 * stand-in for system_server's {@code CredentialManagerService} provider sessions
 * ({@code ProviderGetSession}, {@code ProviderCreateSession}, {@code ProviderClearSession}),
 * running in the provider's own process. droiduin-system lets an app bind the provider only
 * while the user has it enabled (Settings.Secure {@code credential_service}), or as a system
 * provider ({@link Wire#SYSTEM_SERVICE_INTERFACE}) when its package is a system one, and
 * stamps every call with the app's uid; this host checks both again, and never serves its own
 * app. A system provider gets the options that require one, whatever their allowed providers,
 * as AOSP's {@code ProviderGetSession.filterOptions}.
 *
 * <p>The calling app's identity is the system's, never the app's word: its package is the one
 * of its uid, its {@link SigningInfo} the certificates Droiduin verified when it installed the
 * package ({@code PackageManager.GET_SIGNING_CERTIFICATES}), which providers check against a
 * site's Digital Asset Links before answering a passkey request. A request naming an origin
 * (a privileged browser speaking for a website) is refused: no app holds
 * {@code CREDENTIAL_MANAGER_SET_ORIGIN} here.
 *
 * <p>As AOSP: the provider gets only the options whose type its {@code
 * android.credentials.provider} meta-data lists as a capability (and that allow it), as {@link
 * BeginGetCredentialOption}s with fresh ids; picking a credential entry starts its PendingIntent
 * (in this process, {@code PendingIntent.startForCallback}) with the final {@link
 * GetCredentialRequest} for that entry's option, an action or unlock with the
 * {@link BeginGetCredentialRequest}, a create entry with the full {@link
 * CreateCredentialRequest}; the activity's result extras are read as AOSP's {@code
 * PendingIntentResultHandler} reads them. An unlock's new entries join the others and the app
 * shows the selector again.
 *
 * <p>Calls arrive on binder threads, are read there and run on the main thread.
 */
public final class ProviderHost extends Binder {
    private static final String TAG = "CredentialProvider";
    private static final int GET = 0;
    private static final int CREATE = 1;

    private final CredentialProviderService mService;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    /** By caller uid, pid and request id. */
    private final HashMap<String, Session> mSessions = new HashMap<>();
    private List<String> mCapabilities;
    /**
     * Bound as a system provider: droiduin-system allows that binding only for a system
     * package's. Until the last binding goes.
     */
    private volatile boolean mSystem;

    public ProviderHost(CredentialProviderService service) {
        mService = service;
    }

    /** The service's {@code onBind} (main thread): this host, or null for another action. */
    public IBinder bind(Intent intent) {
        String action = intent.getAction();
        if (Wire.SYSTEM_SERVICE_INTERFACE.equals(action)) {
            mSystem = true;
            return this;
        }
        if (Wire.SERVICE_INTERFACE.equals(action)) {
            return this;
        }
        Log.w("CredProviderService", "Failed to bind with intent: " + intent);
        return null;
    }

    /** The last binding went (main thread): the requests end. */
    public void unbound() {
        mSystem = false;
        for (Session s : new ArrayList<>(mSessions.values())) {
            s.end();
        }
        mSessions.clear();
    }

    private ComponentName component() {
        return droiduin.app.Services.component(mService);
    }

    /** Whether the user has this provider enabled, or it is bound as a system provider. */
    private boolean enabled() {
        return mSystem || CredentialProviders.enabled().contains(component());
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        final int uid = Binder.getCallingUid();
        final int pid = Binder.getCallingPid();
        if (uid == Process.myUid()) {
            return false;
        }
        if (!enabled()) {
            Log.w(TAG, "Ignoring a credential request: this provider is not enabled");
            return true;
        }
        final String caller = mService.getPackageManager().getNameForUid(uid);
        if (caller == null) {
            Log.w(TAG, "Ignoring a credential request from unknown uid " + uid);
            return true;
        }
        final String key = uid + "/" + pid + "/";
        switch (code) {
            case Wire.BEGIN_GET -> {
                IBinder callback = data.readStrongBinder();
                int id = data.readInt();
                android.credentials.GetCredentialRequest request =
                        android.credentials.GetCredentialRequest.CREATOR.createFromParcel(data);
                if (callback == null) {
                    return false;
                }
                mMain.post(() -> begin(key + id, new Session(GET, callback, id, caller),
                        s -> s.beginGet(request)));
            }
            case Wire.BEGIN_CREATE -> {
                IBinder callback = data.readStrongBinder();
                int id = data.readInt();
                android.credentials.CreateCredentialRequest request =
                        android.credentials.CreateCredentialRequest.CREATOR.createFromParcel(data);
                if (callback == null) {
                    return false;
                }
                mMain.post(() -> begin(key + id, new Session(CREATE, callback, id, caller),
                        s -> s.beginCreate(request)));
            }
            case Wire.CLEAR -> {
                IBinder callback = data.readStrongBinder();
                int id = data.readInt();
                android.credentials.ClearCredentialStateRequest request =
                        android.credentials.ClearCredentialStateRequest.CREATOR
                                .createFromParcel(data);
                if (callback == null) {
                    return false;
                }
                mMain.post(() -> clear(new Session(GET, callback, id, caller), request));
            }
            case Wire.SELECT -> {
                int id = data.readInt();
                int index = data.readInt();
                mMain.post(() -> {
                    Session s = mSessions.get(key + id);
                    if (s != null) {
                        s.select(index);
                    }
                });
            }
            case Wire.END -> {
                int id = data.readInt();
                mMain.post(() -> {
                    Session s = mSessions.remove(key + id);
                    if (s != null) {
                        s.end();
                    }
                });
            }
            default -> {
                return super.onTransact(code, data, reply, flags);
            }
        }
        return true;
    }

    private void begin(String key, Session s, Consumer<Session> start) {
        Session old = mSessions.put(key, s);
        if (old != null) {
            old.end();
        }
        s.callingApp = callingAppInfo(s.caller);
        start.accept(s);
    }

    private void clear(Session s, android.credentials.ClearCredentialStateRequest request) {
        Log.i(TAG, "Clearing credential state for " + s.caller);
        mService.onClearCredentialState(
                new ClearCredentialStateRequest(callingAppInfo(s.caller), request.getData()),
                s.signal, new OutcomeReceiver<Void, ClearCredentialStateException>() {
                    @Override
                    public void onResult(Void result) {
                        s.answer(() -> s.call(Wire.CLEARED, p -> {}));
                    }

                    @Override
                    public void onError(ClearCredentialStateException e) {
                        s.answer(() -> s.failed(e.getType(), e.getMessage()));
                    }
                });
    }

    /**
     * {@code package}'s identity as AOSP's {@code constructCallingAppInfo} builds it: its
     * verified signers, or none when the package can't be read.
     */
    private CallingAppInfo callingAppInfo(String packageName) {
        SigningInfo signing = null;
        try {
            signing = mService.getPackageManager().getPackageInfo(packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES).signingInfo;
        } catch (PackageManager.NameNotFoundException e) {
            Log.w(TAG, "No signing info for " + packageName);
        }
        return new CallingAppInfo(packageName, signing != null ? signing : new SigningInfo());
    }

    /** The credential types the provider's meta-data declares (AOSP's capabilities). */
    private List<String> capabilities() {
        if (mCapabilities != null) {
            return mCapabilities;
        }
        ArrayList<String> out = new ArrayList<>();
        try {
            ServiceInfo info = mService.getPackageManager().getServiceInfo(component(),
                    PackageManager.GET_META_DATA);
            try (XmlResourceParser parser = info.loadXmlMetaData(mService.getPackageManager(),
                    CredentialProviderService.SERVICE_META_DATA)) {
                if (parser != null) {
                    int event;
                    while ((event = parser.next()) != XmlResourceParser.END_DOCUMENT) {
                        if (event == XmlResourceParser.START_TAG
                                && "capability".equals(parser.getName())) {
                            String name = parser.getAttributeValue(null, "name");
                            if (name != null && !name.isEmpty()) {
                                out.add(name);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "The provider's capabilities could not be read: " + e);
        }
        mCapabilities = out;
        return out;
    }

    /** One app request with this provider. Main thread. */
    private final class Session {
        final int kind;
        final IBinder callback;
        final int id;
        final String caller;
        final CancellationSignal signal = new CancellationSignal();
        CallingAppInfo callingApp;
        /** A get's query: the begin request, and each option id's full option. */
        BeginGetCredentialRequest beginGet;
        final HashMap<String, CredentialOption> options = new HashMap<>();
        /** A create's full request, for its entries' activity. */
        CreateCredentialRequest create;
        List<Selection.Entry> entries = new ArrayList<>();
        String token;
        /** The provider answered the begin request: AOSP takes its first answer only. */
        private boolean mAnswered;
        boolean ended;

        Session(int kind, IBinder callback, int id, String caller) {
            this.kind = kind;
            this.callback = callback;
            this.id = id;
            this.caller = caller;
        }

        void beginGet(android.credentials.GetCredentialRequest request) {
            if (request.getOrigin() != null) {
                failed(GetCredentialException.TYPE_UNKNOWN, "Origin is not allowed");
                return;
            }
            BeginGetCredentialRequest.Builder b = new BeginGetCredentialRequest.Builder();
            for (CredentialOption o : request.getCredentialOptions()) {
                if (!capabilities().contains(o.getType())
                        || (o.isSystemProviderRequired() && !mSystem)
                        || (!mSystem && !o.getAllowedProviders().isEmpty()
                                && !o.getAllowedProviders().contains(component()))) {
                    continue;
                }
                String optionId = UUID.randomUUID().toString();
                options.put(optionId, o);
                b.addBeginGetCredentialOption(new BeginGetCredentialOption(optionId, o.getType(),
                        o.getCandidateQueryData()));
            }
            if (options.isEmpty()) {
                Log.i(TAG, "No option for this provider's capabilities from " + caller);
                entries(new ArrayList<>());
                return;
            }
            if (request.alwaysSendAppInfoToProvider()) {
                b.setCallingAppInfo(callingApp);
            }
            beginGet = b.build();
            Log.i(TAG, "Begin get from " + caller + ": " + options.size() + " options");
            mService.onBeginGetCredential(beginGet, signal,
                    new OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>() {
                        @Override
                        public void onResult(BeginGetCredentialResponse r) {
                            answer(() -> entries(Selection.of(r, label())));
                        }

                        @Override
                        public void onError(GetCredentialException e) {
                            answer(() -> failed(e.getType(), e.getMessage()));
                        }
                    });
        }

        void beginCreate(android.credentials.CreateCredentialRequest request) {
            if (request.getOrigin() != null) {
                failed(CreateCredentialException.TYPE_UNKNOWN, "Origin is not allowed");
                return;
            }
            if (request.isSystemProviderRequired()
                    || !capabilities().contains(request.getType())) {
                Log.i(TAG, "No create option for this provider's capabilities from " + caller);
                entries(new ArrayList<>());
                return;
            }
            create = new CreateCredentialRequest(callingApp, request.getType(),
                    request.getCredentialData());
            BeginCreateCredentialRequest begin = request.alwaysSendAppInfoToProvider()
                    ? new BeginCreateCredentialRequest(request.getType(),
                            request.getCandidateQueryData(), callingApp)
                    : new BeginCreateCredentialRequest(request.getType(),
                            request.getCandidateQueryData());
            Log.i(TAG, "Begin create from " + caller + ": " + request.getType());
            mService.onBeginCreateCredential(begin, signal,
                    new OutcomeReceiver<BeginCreateCredentialResponse,
                            CreateCredentialException>() {
                        @Override
                        public void onResult(BeginCreateCredentialResponse r) {
                            answer(() -> entries(Selection.of(r, label())));
                        }

                        @Override
                        public void onError(CreateCredentialException e) {
                            answer(() -> failed(e.getType(), e.getMessage()));
                        }
                    });
        }

        /**
         * Runs the provider's answer {@code r} on the main thread (providers answer from any
         * thread), unless it answered before.
         */
        void answer(Runnable r) {
            mMain.post(() -> {
                if (!mAnswered) {
                    mAnswered = true;
                    r.run();
                } else {
                    Log.w(TAG, "Ignoring the provider's second answer to one request");
                }
            });
        }

        /** The entries for the selector: written, and their counts sent to the app. */
        void entries(List<Selection.Entry> found) {
            if (ended) {
                return;
            }
            entries = found;
            Selection.delete(mService.getCacheDir(), token);
            token = found.isEmpty() ? null : Selection.write(mService.getCacheDir(), found);
            if (!found.isEmpty() && token == null) {
                failed(kind == GET ? GetCredentialException.TYPE_UNKNOWN
                        : CreateCredentialException.TYPE_UNKNOWN, "No selector entries");
                return;
            }
            int[] counts = new int[4];
            java.util.LinkedHashSet<String> types = new java.util.LinkedHashSet<>();
            for (Selection.Entry e : found) {
                counts[e.kind]++;
                if (e.type != null) {
                    types.add(e.type);
                }
            }
            call(Wire.ENTRIES, p -> {
                p.writeString(token);
                p.writeIntArray(counts);
                p.writeStringArray(types.toArray(new String[0]));
            });
        }

        /** The user picked entry {@code index} in the selector. */
        void select(int index) {
            if (index < 0 || index >= entries.size()) {
                failed(kind == GET ? GetCredentialException.TYPE_UNKNOWN
                        : CreateCredentialException.TYPE_UNKNOWN, "No such entry");
                return;
            }
            Selection.Entry e = entries.get(index);
            Intent fillIn = new Intent();
            switch (e.kind) {
                case Selection.CREDENTIAL -> {
                    CredentialOption o = options.get(e.optionId);
                    if (o != null) {
                        fillIn.putExtra(CredentialProviderService.EXTRA_GET_CREDENTIAL_REQUEST,
                                new GetCredentialRequest(callingApp, List.of(o)));
                    }
                }
                case Selection.UNLOCK, Selection.ACTION -> fillIn.putExtra(
                        CredentialProviderService.EXTRA_BEGIN_GET_CREDENTIAL_REQUEST, beginGet);
                default -> fillIn.putExtra(
                        CredentialProviderService.EXTRA_CREATE_CREDENTIAL_REQUEST, create);
            }
            Log.i(TAG, "Starting entry " + index + " for " + caller);
            boolean started = e.intent != null
                    && e.intent.startForCallback(fillIn, (code, result) -> picked(e, code, result));
            if (!started) {
                Log.w(TAG, "The entry's PendingIntent is not an activity of this provider");
                failed(kind == GET ? GetCredentialException.TYPE_UNKNOWN
                        : CreateCredentialException.TYPE_UNKNOWN, "Entry could not be started");
            }
        }

        /** The entry's activity answered. */
        private void picked(Selection.Entry e, int code, Intent result) {
            if (ended) {
                return;
            }
            if (kind == CREATE) {
                CreateCredentialException error = code == Activity.RESULT_CANCELED
                        ? new CreateCredentialException(CreateCredentialException.TYPE_USER_CANCELED)
                        : code != Activity.RESULT_OK
                                ? new CreateCredentialException(
                                        CreateCredentialException.TYPE_NO_CREATE_OPTIONS)
                                : extra(result,
                                        CredentialProviderService.EXTRA_CREATE_CREDENTIAL_EXCEPTION,
                                        CreateCredentialException.class);
                if (error != null) {
                    failed(error.getType(), error.getMessage());
                    return;
                }
                CreateCredentialResponse response = result == null ? null
                        : result.getParcelableExtra(
                                CredentialProviderService.EXTRA_CREATE_CREDENTIAL_RESPONSE,
                                CreateCredentialResponse.class);
                finish(response, CreateCredentialException.TYPE_UNKNOWN);
                return;
            }
            GetCredentialException error = code == Activity.RESULT_CANCELED
                    ? new GetCredentialException(GetCredentialException.TYPE_USER_CANCELED)
                    : code != Activity.RESULT_OK
                            ? new GetCredentialException(GetCredentialException.TYPE_NO_CREDENTIAL)
                            : extra(result,
                                    CredentialProviderService.EXTRA_GET_CREDENTIAL_EXCEPTION,
                                    GetCredentialException.class);
            if (error != null) {
                failed(error.getType(), error.getMessage());
                return;
            }
            if (e.kind == Selection.UNLOCK) {
                BeginGetCredentialResponse more = result == null ? null
                        : result.getParcelableExtra(
                                CredentialProviderService.EXTRA_BEGIN_GET_CREDENTIAL_RESPONSE,
                                BeginGetCredentialResponse.class);
                ArrayList<Selection.Entry> now = new ArrayList<>(entries);
                if (more != null) {
                    now.remove(e);
                    now.addAll(Selection.of(more, label()));
                    now.sort((a, b) -> Integer.compare(a.kind, b.kind));
                }
                Log.i(TAG, "Unlocked: " + (more != null ? "new entries" : "nothing new"));
                entries(now);
                return;
            }
            GetCredentialResponse response = result == null ? null
                    : result.getParcelableExtra(
                            CredentialProviderService.EXTRA_GET_CREDENTIAL_RESPONSE,
                            GetCredentialResponse.class);
            finish(response, GetCredentialException.TYPE_UNKNOWN);
        }

        private void finish(Parcelable response, String missing) {
            if (response == null) {
                failed(missing, "The provider's activity returned no response");
                return;
            }
            Log.i(TAG, "Final response for " + caller);
            call(Wire.RESULT, p -> p.writeTypedObject(response, 0));
        }

        void failed(String type, String message) {
            Log.i(TAG, "Request from " + caller + " failed: " + type);
            call(Wire.FAILED, p -> {
                p.writeString(type);
                p.writeString(message);
            });
        }

        void call(int code, Consumer<Parcel> writer) {
            if (ended) {
                return;
            }
            Parcel p = Parcel.obtain();
            try {
                p.writeInt(id);
                writer.accept(p);
                callback.transact(code, p, null, IBinder.FLAG_ONEWAY);
            } catch (RemoteException e) {
                Log.w(TAG, "The app went: " + e);
                end();
            } finally {
                p.recycle();
            }
        }

        /** The request is over: the provider's work is cancelled and its entries go. */
        void end() {
            if (ended) {
                return;
            }
            ended = true;
            mSessions.values().remove(this);
            signal.cancel();
            Selection.delete(mService.getCacheDir(), token);
        }

        private CharSequence label() {
            return mService.getApplicationInfo().loadLabel(mService.getPackageManager());
        }
    }

    private static <T extends Exception> T extra(Intent result, String name, Class<T> type) {
        if (result == null) {
            return null;
        }
        Object e = result.getSerializableExtra(name);
        return type.isInstance(e) ? type.cast(e) : null;
    }
}
