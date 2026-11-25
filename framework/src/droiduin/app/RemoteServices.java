package droiduin.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.concurrent.Executor;

/**
 * Services of other apps, through droiduin-system's activity manager ({@link AmClient}).
 *
 * <p>Client side: a {@code bindService} the app's own services don't take goes to the
 * broker with a {@link Dispatcher}, the connection's binder (AOSP's
 * {@code LoadedApk.ServiceDispatcher.InnerConnection}), on which the broker later calls
 * {@code connected} (the service's binder, or none: {@code onNullBinding}) and
 * {@code disconnected} (its process died: {@code onServiceDisconnected}).
 *
 * <p>Host side: the broker's bind and unbind of one of this app's services for another app
 * become an ordinary binding of {@link Services}, whose connection publishes what
 * {@code onBind} returned back to the broker, so the service's lifecycle is the same for
 * local and remote clients.
 */
final class RemoteServices {
    private static final String TAG = "RemoteServices";

    /** Client connections bound to other apps' services. */
    private static final IdentityHashMap<ServiceConnection, Dispatcher> sDispatchers =
            new IdentityHashMap<>();
    /** Host bindings by broker id. */
    private static final HashMap<Long, ServiceConnection> sHosted = new HashMap<>();

    private RemoteServices() {}

    /** Whether {@code intent} could name another app's service (not only this app's). */
    static boolean mayBeRemote(Intent intent, String ownPackage) {
        ComponentName c = intent.getComponent();
        String target = c != null ? c.getPackageName() : intent.getPackage();
        return target == null || !target.equals(ownPackage);
    }

    // ---- client ----

    static boolean bind(Intent intent, ServiceConnection connection, int flags,
            Executor executor, Handler main) {
        Dispatcher d;
        synchronized (sDispatchers) {
            d = sDispatchers.get(connection);
            if (d == null) {
                d = new Dispatcher(connection, executor, main);
                sDispatchers.put(connection, d);
            }
        }
        boolean bound = AmClient.bindService(intent, d, flags);
        if (!bound) {
            synchronized (sDispatchers) {
                if (d.bindings == 0) {
                    sDispatchers.remove(connection);
                }
            }
            return false;
        }
        synchronized (sDispatchers) {
            d.bindings++;
        }
        return true;
    }

    /** {@code unbindService} of a connection bound to another app: whether it was. */
    static boolean unbind(ServiceConnection connection) {
        Dispatcher d;
        synchronized (sDispatchers) {
            d = sDispatchers.remove(connection);
        }
        if (d == null) {
            return false;
        }
        d.unbound = true;
        AmClient.unbindService(d);
        return true;
    }

    /** One client connection's binder. */
    private static final class Dispatcher extends Binder {
        final ServiceConnection mConnection;
        final Executor mExecutor;
        final Handler mMain;
        int bindings;
        volatile boolean unbound;

        Dispatcher(ServiceConnection connection, Executor executor, Handler main) {
            mConnection = connection;
            mExecutor = executor;
            mMain = main;
        }

        private void post(Runnable r) {
            Runnable guarded = () -> {
                if (!unbound) {
                    r.run();
                }
            };
            if (mExecutor != null) {
                mExecutor.execute(guarded);
            } else {
                mMain.post(guarded);
            }
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (!AmClient.fromSystem()) {
                return false;
            }
            ComponentName name = new ComponentName(data.readString(), data.readString());
            switch (code) {
                case AmClient.CONNECTED -> {
                    IBinder binder = data.readStrongBinder();
                    post(() -> {
                        if (binder != null) {
                            mConnection.onServiceConnected(name, binder);
                        } else {
                            mConnection.onNullBinding(name);
                        }
                    });
                }
                case AmClient.DISCONNECTED -> post(() -> mConnection.onServiceDisconnected(name));
                default -> {
                    return false;
                }
            }
            return true;
        }
    }

    // ---- host (main thread) ----

    /** The broker binds one of this app's services ({@code intent}) for another app. */
    static void hostBind(final long id, Intent intent) {
        ServiceConnection c = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                publish(id, service);
            }

            @Override
            public void onNullBinding(ComponentName name) {
                publish(id, null);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {}
        };
        sHosted.put(id, c);
        if (!Services.bind(intent, c, Context.BIND_AUTO_CREATE, null)) {
            sHosted.remove(id);
            publish(id, null);
        }
    }

    static void hostUnbind(long id) {
        ServiceConnection c = sHosted.remove(id);
        if (c == null) {
            return;
        }
        try {
            Services.unbind(c);
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "Binding " + id + " was not bound");
        }
    }

    private static void publish(long id, IBinder binder) {
        Parcel p = Parcel.obtain();
        p.writeLong(id);
        p.writeStrongBinder(binder);
        AmClient.post(AmClient.PUBLISH_SERVICE, p);
    }
}
