package droiduin.autofill;

import android.app.assist.AssistStructure;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * An app's autofill session with the user's autofill service, the app's side of AOSP's
 * {@code AutofillManager} talking to system_server's {@code Session}: here the session lives
 * in the service's process ({@link AutofillHost}), which droiduin-system lets the app bind
 * only while the service is the one the user chose (Settings.Secure {@code autofill_service}),
 * as only the system binds it on Android. The app sends the structure and its focus and value
 * changes ({@link Wire}); the host answers through this session's {@link Callbacks} binder,
 * which only the host holds. The service's responses, the dataset picker and the save prompt
 * stay in the service's process: the app gets the values of the dataset the user picked, and
 * nothing else.
 *
 * <p>One binding serves the process's sessions; it ends {@link #UNBIND_DELAY_MS} after the
 * last session, as AOSP's system unbinds the service once idle
 * ({@code RemoteFillService.TIMEOUT_IDLE_BIND_MILLIS}). Calls made before the binding
 * connects wait for it, in order. Main thread only.
 */
public final class ClientSession {
    private static final String TAG = "AutofillManager";
    /** How long an idle binding lasts after its last session (AOSP's 5 s). */
    private static final long UNBIND_DELAY_MS = 5_000;

    /** What the host tells the app, on the main thread. */
    public interface Listener {
        /** Fill the views of {@code ids} with {@code values}. */
        void onAutofill(ClientSession session, List<AutofillId> ids, List<AutofillValue> values);

        /** The dataset picker of {@code id} shows ({@code shown}) or went away. */
        void onPicker(ClientSession session, AutofillId id, boolean shown);

        /** No response covers {@code id}: send a fill request for it. */
        void onNeedsRequest(ClientSession session, AutofillId id);

        /** The host ended the session. */
        void onFinished(ClientSession session);
    }

    private static Binding sBinding;
    private static int sNextId = 1;

    private final Binding mBinding;
    private final Listener mListener;
    private final Callbacks mCallbacks = new Callbacks(this);
    public final int id;
    /** The ids whose values a commit sends ({@link Wire#TRACK}). */
    public final ArrayList<AutofillId> tracked = new ArrayList<>();
    public boolean saveOnAllViewsInvisible;
    public AutofillId saveTriggerId;
    public boolean saveOnFinish = true;
    /** The field whose dataset picker shows, if any. */
    public AutofillId pickerShownFor;
    private boolean mEnded;

    private ClientSession(Binding binding, Listener listener) {
        mBinding = binding;
        mListener = listener;
        id = sNextId++;
        binding.sessions.add(this);
    }

    /**
     * Starts a session with {@code service} for the field {@code focused} (at
     * {@code bounds} on screen) of the structure {@code structure} (sent sanitized).
     */
    public static ClientSession start(Context context, ComponentName service, Listener listener,
            AutofillId focused, Rect bounds, int flags, AssistStructure structure) {
        Binding b = sBinding;
        if (b != null && (!b.service.equals(service) || b.dead)) {
            b.unbind();
            b = null;
        }
        if (b == null) {
            b = new Binding(context.getApplicationContext(), service);
            if (!b.bind()) {
                Log.w(TAG, "Autofill service " + service.flattenToShortString()
                        + " could not be bound");
                return null;
            }
            sBinding = b;
        }
        b.cancelUnbind();
        ClientSession s = new ClientSession(b, listener);
        Log.i(TAG, "Session " + s.id + " started for " + focused + " with "
                + service.flattenToShortString());
        s.call(Wire.START, p -> {
            p.writeStrongBinder(s.mCallbacks);
            p.writeInt(s.id);
            p.writeInt(flags);
            focused.writeToParcel(p, 0);
            Wire.writeAnchor(p, context, bounds);
            structure.sanitizeForParceling(true);
            structure.writeToParcel(p, 0);
        });
        return s;
    }

    /** A new fill request (AOSP's partition) for {@code focused}. */
    public void request(AutofillId focused, Rect bounds, int flags, AssistStructure structure) {
        call(Wire.FILL_REQUEST, p -> {
            p.writeInt(id);
            p.writeInt(flags);
            focused.writeToParcel(p, 0);
            Wire.writeAnchor(p, mBinding.context, bounds);
            structure.sanitizeForParceling(true);
            structure.writeToParcel(p, 0);
        });
    }

    public void entered(AutofillId field, Rect bounds) {
        call(Wire.VIEW_ENTERED, p -> {
            p.writeInt(id);
            field.writeToParcel(p, 0);
            Wire.writeAnchor(p, mBinding.context, bounds);
        });
    }

    public void exited(AutofillId field) {
        call(Wire.VIEW_EXITED, p -> {
            p.writeInt(id);
            field.writeToParcel(p, 0);
        });
    }

    /** The value of the field whose picker shows, for its filter (none is sent otherwise). */
    public void valueChanged(AutofillId field, AutofillValue value) {
        if (!field.equals(pickerShownFor)) {
            return;
        }
        call(Wire.VALUE_CHANGED, p -> {
            p.writeInt(id);
            field.writeToParcel(p, 0);
            p.writeTypedObject(value, 0);
        });
    }

    /**
     * Ends the session: a commit sends the current values of {@link #tracked} (the host then
     * asks the user whether to save), a cancel nothing.
     */
    public void finish(boolean commit, List<AutofillId> ids, List<AutofillValue> values) {
        if (mEnded) {
            return;
        }
        call(Wire.FINISH, p -> {
            p.writeInt(id);
            p.writeBoolean(commit);
            Wire.writeIds(p, ids);
            Wire.writeValues(p, values);
        });
        end();
    }

    public boolean ended() {
        return mEnded;
    }

    private void end() {
        mEnded = true;
        mBinding.sessions.remove(this);
        if (mBinding.sessions.isEmpty()) {
            mBinding.scheduleUnbind();
        }
    }

    private void call(int code, Consumer<Parcel> writer) {
        Parcel p = Parcel.obtain();
        writer.accept(p);
        mBinding.call(code, p);
    }

    /** The service's binding of this process: the host's binder and the calls waiting for it. */
    private static final class Binding implements ServiceConnection {
        final Context context;
        final ComponentName service;
        final ArrayList<ClientSession> sessions = new ArrayList<>();
        final Handler main = new Handler(Looper.getMainLooper());
        final ArrayList<Object[]> queue = new ArrayList<>();
        final Runnable unbind = this::unbindIfIdle;
        IBinder host;
        boolean bound;
        boolean dead;

        Binding(Context context, ComponentName service) {
            this.context = context;
            this.service = service;
        }

        boolean bind() {
            Intent intent = new Intent(Wire.SERVICE_INTERFACE).setComponent(service);
            try {
                bound = context.bindService(intent, this,
                        Context.BIND_AUTO_CREATE | Context.BIND_ALLOW_ACTIVITY_STARTS);
            } catch (SecurityException e) {
                Log.w(TAG, "Binding " + service.flattenToShortString() + " refused: " + e);
                bound = false;
            }
            return bound;
        }

        void call(int code, Parcel data) {
            if (dead) {
                data.recycle();
                return;
            }
            if (host == null) {
                queue.add(new Object[] {code, data});
                return;
            }
            try {
                host.transact(code, data, null, IBinder.FLAG_ONEWAY);
            } catch (RemoteException e) {
                Log.w(TAG, "Autofill service unreachable: " + e);
            } finally {
                data.recycle();
            }
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            host = binder;
            ArrayList<Object[]> waiting = new ArrayList<>(queue);
            queue.clear();
            for (Object[] c : waiting) {
                call((Integer) c[0], (Parcel) c[1]);
            }
        }

        @Override
        public void onNullBinding(ComponentName name) {
            Log.w(TAG, "Autofill service " + name.flattenToShortString() + " gave no binder");
            disconnected();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            Log.w(TAG, "Autofill service " + name.flattenToShortString() + " died");
            disconnected();
        }

        /** The host went: its sessions end. */
        private void disconnected() {
            host = null;
            dead = true;
            for (Object[] c : queue) {
                ((Parcel) c[1]).recycle();
            }
            queue.clear();
            for (ClientSession s : new ArrayList<>(sessions)) {
                s.end();
                s.mListener.onFinished(s);
            }
            unbind();
        }

        void scheduleUnbind() {
            main.removeCallbacks(unbind);
            main.postDelayed(unbind, UNBIND_DELAY_MS);
        }

        void cancelUnbind() {
            main.removeCallbacks(unbind);
        }

        private void unbindIfIdle() {
            if (sessions.isEmpty()) {
                unbind();
            }
        }

        void unbind() {
            main.removeCallbacks(unbind);
            if (sBinding == this) {
                sBinding = null;
            }
            if (bound) {
                bound = false;
                try {
                    context.unbindService(this);
                } catch (IllegalArgumentException e) {
                    // already gone
                }
            }
        }
    }

    /**
     * The binder the host calls this session on (AOSP's {@code IAutoFillManagerClient}). Only
     * the host has it; its calls run on the main thread.
     */
    private static final class Callbacks extends Binder {
        private final java.lang.ref.WeakReference<ClientSession> mSession;
        private final Handler mMain = new Handler(Looper.getMainLooper());

        Callbacks(ClientSession session) {
            mSession = new java.lang.ref.WeakReference<>(session);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            final ClientSession s = mSession.get();
            if (s == null) {
                return true;
            }
            switch (code) {
                case Wire.AUTOFILL -> {
                    ArrayList<AutofillId> ids = Wire.readIds(data);
                    ArrayList<AutofillValue> values = Wire.readValues(data);
                    if (ids.size() != values.size()) {
                        return false;
                    }
                    post(s, () -> s.mListener.onAutofill(s, ids, values));
                }
                case Wire.UI_SHOWN, Wire.UI_HIDDEN -> {
                    AutofillId field = AutofillId.CREATOR.createFromParcel(data);
                    boolean shown = code == Wire.UI_SHOWN;
                    post(s, () -> {
                        if (shown) {
                            s.pickerShownFor = field;
                        } else if (field.equals(s.pickerShownFor)) {
                            s.pickerShownFor = null;
                        }
                        s.mListener.onPicker(s, field, shown);
                    });
                }
                case Wire.TRACK -> {
                    ArrayList<AutofillId> ids = Wire.readIds(data);
                    boolean invisible = data.readBoolean();
                    AutofillId trigger = data.readTypedObject(AutofillId.CREATOR);
                    boolean onFinish = data.readBoolean();
                    post(s, () -> {
                        for (AutofillId id : ids) {
                            if (!s.tracked.contains(id)) {
                                s.tracked.add(id);
                            }
                        }
                        s.saveOnAllViewsInvisible |= invisible;
                        if (trigger != null) {
                            s.saveTriggerId = trigger;
                        }
                        s.saveOnFinish = onFinish;
                    });
                }
                case Wire.FINISHED -> post(s, () -> {
                    s.end();
                    s.mListener.onFinished(s);
                });
                case Wire.NEEDS_REQUEST -> {
                    AutofillId field = AutofillId.CREATOR.createFromParcel(data);
                    post(s, () -> s.mListener.onNeedsRequest(s, field));
                }
                default -> {
                    return super.onTransact(code, data, reply, flags);
                }
            }
            return true;
        }

        private void post(ClientSession s, Runnable r) {
            mMain.post(() -> {
                if (!s.mEnded) {
                    r.run();
                }
            });
        }
    }
}
