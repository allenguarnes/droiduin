package droiduin.autofill;

import android.app.assist.AssistStructure;
import android.content.ComponentName;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.service.autofill.AutofillService;
import android.util.Log;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;

import java.util.ArrayList;
import java.util.HashMap;

/**
 * The binder an {@link AutofillService} returns from {@code onBind}: Droiduin's stand-in for
 * system_server's {@code AutofillManagerServiceImpl}, running the apps' autofill sessions
 * ({@link HostSession}) in the service's own process. droiduin-system lets an app bind the
 * service only while it is the one the user chose, and stamps every call with the app's uid,
 * so the session knows which app it fills; the app's structure names its activity, whose
 * package is replaced with the caller's real one. Every call is checked again here: the
 * service must still be the chosen one, and its own app is never filled (nor can it drive
 * the host).
 *
 * <p>Calls arrive on binder threads ({@link Wire}), are read there and run on the main
 * thread, where the service's callbacks run. {@code onConnected} comes before the first
 * request, {@code onDisconnected} when the last app unbinds.
 */
public final class AutofillHost extends Binder {
    private static final String TAG = "AutofillHost";

    final AutofillService service;
    final Handler main = new Handler(Looper.getMainLooper());
    /** By caller uid, pid and session id. */
    private final HashMap<String, HostSession> mSessions = new HashMap<>();
    private boolean mConnected;
    /** Sessions that outlive their app's binding (a save prompt or save request). */
    private int mHolds;
    private android.content.ServiceConnection mHold;

    public AutofillHost(AutofillService service) {
        this.service = service;
    }

    /**
     * Keeps the service bound while a session outlives its app (the app finished and its save
     * prompt shows): AOSP's system keeps its own binding, here the process binds its own
     * service until {@link #release}.
     */
    void hold() {
        if (mHolds++ > 0) {
            return;
        }
        mHold = new android.content.ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {}

            @Override
            public void onServiceDisconnected(ComponentName name) {}
        };
        service.bindService(new android.content.Intent(Wire.SERVICE_INTERFACE)
                .setComponent(droiduin.app.Services.component(service)), mHold,
                android.content.Context.BIND_AUTO_CREATE);
    }

    void release() {
        if (mHolds == 0 || --mHolds > 0) {
            return;
        }
        android.content.ServiceConnection hold = mHold;
        mHold = null;
        service.unbindService(hold);
    }

    /** The last binding went (main thread). */
    public void unbound() {
        for (HostSession s : new ArrayList<>(mSessions.values())) {
            s.destroy(false);
        }
        if (mConnected) {
            mConnected = false;
            service.onDisconnected();
        }
    }

    /** Before a request: {@code onConnected} once (main thread). */
    void connect() {
        if (!mConnected) {
            mConnected = true;
            service.onConnected();
        }
    }

    void remove(HostSession s) {
        mSessions.values().remove(s);
    }

    /** Whether this service is the one the user chose. */
    private boolean chosen() {
        String s = droiduin.settings.SystemSettings.get(droiduin.settings.SystemSettings.SECURE,
                "autofill_service");
        ComponentName c = s == null ? null : ComponentName.unflattenFromString(s);
        return c != null && c.equals(droiduin.app.Services.component(service));
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws android.os.RemoteException {
        final int uid = Binder.getCallingUid();
        final int pid = Binder.getCallingPid();
        if (uid == Process.myUid()) {
            return false;
        }
        if (!chosen()) {
            Log.w(TAG, "Ignoring an autofill call: this service is not the chosen one");
            return true;
        }
        final String caller = service.getPackageManager().getNameForUid(uid);
        if (caller == null) {
            Log.w(TAG, "Ignoring an autofill call from unknown uid " + uid);
            return true;
        }
        final String key = uid + "/" + pid + "/";
        switch (code) {
            case Wire.START -> {
                IBinder client = data.readStrongBinder();
                int id = data.readInt();
                int requestFlags = data.readInt();
                AutofillId focused = AutofillId.CREATOR.createFromParcel(data);
                Rect bounds = Wire.readRect(data);
                AssistStructure structure = AssistStructure.CREATOR.createFromParcel(data);
                if (client == null) {
                    return false;
                }
                main.post(() -> {
                    HostSession old = mSessions.remove(key + id);
                    if (old != null) {
                        old.destroy(false);
                    }
                    HostSession s = new HostSession(this, client, caller);
                    mSessions.put(key + id, s);
                    Log.i(TAG, "Session for " + caller + " started on " + focused);
                    s.request(focused, bounds, requestFlags, structure);
                });
            }
            case Wire.FILL_REQUEST -> {
                int id = data.readInt();
                int requestFlags = data.readInt();
                AutofillId focused = AutofillId.CREATOR.createFromParcel(data);
                Rect bounds = Wire.readRect(data);
                AssistStructure structure = AssistStructure.CREATOR.createFromParcel(data);
                session(key + id, s -> s.request(focused, bounds, requestFlags, structure));
            }
            case Wire.VIEW_ENTERED -> {
                int id = data.readInt();
                AutofillId field = AutofillId.CREATOR.createFromParcel(data);
                Rect bounds = Wire.readRect(data);
                session(key + id, s -> s.entered(field, bounds));
            }
            case Wire.VIEW_EXITED -> {
                int id = data.readInt();
                AutofillId field = AutofillId.CREATOR.createFromParcel(data);
                session(key + id, s -> s.exited(field));
            }
            case Wire.VALUE_CHANGED -> {
                int id = data.readInt();
                AutofillId field = AutofillId.CREATOR.createFromParcel(data);
                AutofillValue value = data.readTypedObject(AutofillValue.CREATOR);
                session(key + id, s -> s.valueChanged(field, value));
            }
            case Wire.FINISH -> {
                int id = data.readInt();
                boolean commit = data.readBoolean();
                ArrayList<AutofillId> ids = Wire.readIds(data);
                ArrayList<AutofillValue> values = Wire.readValues(data);
                if (ids.size() != values.size()) {
                    return false;
                }
                session(key + id, s -> s.finish(commit, ids, values));
            }
            default -> {
                return super.onTransact(code, data, reply, flags);
            }
        }
        return true;
    }

    /** Runs {@code r} on the main thread with session {@code key}, if it exists then. */
    private void session(String key, java.util.function.Consumer<HostSession> r) {
        main.post(() -> {
            HostSession s = mSessions.get(key);
            if (s != null) {
                r.accept(s);
            }
        });
    }
}
