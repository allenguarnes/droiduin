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
 * Services of other apps, and of the app's other processes ({@link Processes}), through
 * droiduin-system's activity manager ({@link AmClient}).
 *
 * <p>Client side: a {@code bindService} the services of this process don't take goes to the
 * broker with a {@link Dispatcher}, the connection's binder (AOSP's
 * {@code LoadedApk.ServiceDispatcher.InnerConnection}), on which the broker later calls
 * {@code connected} (the service's binder, or none: {@code onNullBinding}) and
 * {@code disconnected} (its process died: {@code onServiceDisconnected}; a
 * {@code BIND_AUTO_CREATE} binding is then connected again once the broker restarted the
 * service) and {@code bindingDied} (its process crashed too often and won't be restarted:
 * {@code onBindingDied}). After droiduin-system restarted, connected bindings are disconnected and
 * {@code BIND_AUTO_CREATE} ones bound again ({@link #reconnected}).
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
    /** Host bindings by broker id (guarded by itself; changed on the main thread). */
    private static final HashMap<Long, ServiceConnection> sHosted = new HashMap<>();

    private RemoteServices() {}

    /** Whether {@code intent} could name another app's service (not only this app's). */
    static boolean mayBeRemote(Intent intent, String ownPackage) {
        ComponentName c = intent.getComponent();
        String target = c != null ? c.getPackageName() : intent.getPackage();
        return target == null || !target.equals(ownPackage);
    }

    // ---- client ----

    /** {@code instanceName}: an isolated service's instance ({@code bindIsolatedService}). */
    static boolean bind(Intent intent, ServiceConnection connection, int flags,
            Executor executor, Handler main, String instanceName) {
        Dispatcher d;
        synchronized (sDispatchers) {
            d = sDispatchers.get(connection);
            if (d == null) {
                d = new Dispatcher(connection, executor, main);
                sDispatchers.put(connection, d);
            }
        }
        boolean bound = AmClient.bindService(intent, d, flags, instanceName);
        if (bound) {
            synchronized (sDispatchers) {
                d.requests.add(new Object[] {new Intent(intent), flags, instanceName});
            }
        }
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
    static boolean isBound(ServiceConnection connection) {
        synchronized (sDispatchers) {
            return sDispatchers.containsKey(connection);
        }
    }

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

    /**
     * droiduin-system restarted and forgot every binding: clients' connected bindings are
     * disconnected and {@code BIND_AUTO_CREATE} ones bound again; bindings this app hosted
     * for other apps end (their clients bind again).
     */
    static void reconnected() {
        java.util.ArrayList<Dispatcher> clients;
        synchronized (sDispatchers) {
            clients = new java.util.ArrayList<>(sDispatchers.values());
        }
        for (Dispatcher d : clients) {
            ComponentName name = d.connected;
            if (name != null) {
                d.connected = null;
                d.post(() -> d.mConnection.onServiceDisconnected(name));
            }
            java.util.ArrayList<Object[]> requests;
            synchronized (sDispatchers) {
                requests = new java.util.ArrayList<>(d.requests);
            }
            for (Object[] r : requests) {
                int flags = (Integer) r[1];
                if ((flags & Context.BIND_AUTO_CREATE) != 0 && !d.unbound) {
                    AmClient.bindService((Intent) r[0], d, flags, (String) r[2]);
                }
            }
        }
        // The bindings hosted now: those the new broker asks for later stay.
        dropHosted();
    }

    /**
     * Unbinds the bindings other apps hold now, which only the broker that went knew of (any
     * thread; the unbinding runs on the main thread).
     */
    static void dropHosted() {
        final java.util.ArrayList<Long> ids;
        synchronized (sHosted) {
            ids = new java.util.ArrayList<>(sHosted.keySet());
        }
        new Handler(android.os.Looper.getMainLooper()).post(() -> {
            for (Long id : ids) {
                hostUnbind(id);
            }
        });
    }

    /** One client connection's binder. */
    private static final class Dispatcher extends Binder {
        final ServiceConnection mConnection;
        final Executor mExecutor;
        final Handler mMain;
        int bindings;
        volatile boolean unbound;
        /** Each bindService: its intent, flags and instance name (guarded by sDispatchers). */
        final java.util.ArrayList<Object[]> requests = new java.util.ArrayList<>();
        /** The service it is connected to, if any. */
        volatile ComponentName connected;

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
                    connected = name;
                    post(() -> {
                        if (binder != null) {
                            mConnection.onServiceConnected(name, binder);
                        } else {
                            mConnection.onNullBinding(name);
                        }
                    });
                }
                case AmClient.DISCONNECTED -> {
                    connected = null;
                    post(() -> mConnection.onServiceDisconnected(name));
                }
                case AmClient.BINDING_DIED -> post(() -> mConnection.onBindingDied(name));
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
        synchronized (sHosted) {
            sHosted.put(id, c);
        }
        if (!Services.hostBind(intent, c)) {
            synchronized (sHosted) {
                sHosted.remove(id);
            }
            publish(id, null);
        }
    }

    /** Whether another app is bound to one of this app's services (any thread). */
    static boolean hosting() {
        synchronized (sHosted) {
            return !sHosted.isEmpty();
        }
    }

    static void hostUnbind(long id) {
        ServiceConnection c;
        synchronized (sHosted) {
            c = sHosted.remove(id);
        }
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
