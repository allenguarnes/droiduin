package droiduin.app;

import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.util.Log;

import java.util.Iterator;

/**
 * Calls to droiduin-system's activity manager (crates/system/src/broker/am): Android's
 * system-server role for components across apps, which the broker plays because only it is
 * trusted. Handle 0 of the process's broker connection, opened on first use; its parcels are
 * read by the broker, so their layout here and there must match (codes and statuses mirror
 * crates/system/src/broker/am/mod.rs).
 *
 * <p>An intent travels as its summary, which the broker resolves (action, data, type,
 * package, component, flags, categories), then the {@link Intent} parcel itself, always
 * last. A receiving process reads it back with {@link #readIntent}, which takes the summary's
 * fields over the parcel's, so the target acts on what the broker checked. A summary the
 * broker writes for a PendingIntent may announce a fill-in intent after the parcel.
 *
 * <p>After droiduin-system restarts (it exited or crashed while this process ran), the
 * connection is opened again ({@link android.os.ServiceManager}) and {@link #reconnected}
 * registers again what the broker forgot: the application thread, runtime receivers,
 * content observers and bindings to other apps' services. URI grants and calls in flight are lost (calls fail
 * with {@code DeadObjectException}), as on Android when its system server dies.
 */
public final class AmClient {
    private static final String TAG = "AmClient";

    // Calls to the activity manager.
    static final int ATTACH = 1;
    static final int DETACH = 2;
    // DETACH's argument (busy again, idle, exiting) and answers (stay, exit, stay cached):
    // crates/system/src/broker/am/cached.rs.
    static final int DETACH_BUSY = 0;
    static final int DETACH_IDLE = 1;
    static final int DETACH_EXIT = 2;
    static final int DETACH_STAY = 0;
    static final int DETACH_GRANTED = 1;
    static final int DETACH_CACHED = 2;
    static final int START_SERVICE = 3;
    static final int STOP_SERVICE = 4;
    static final int BIND_SERVICE = 5;
    static final int UNBIND_SERVICE = 6;
    static final int PUBLISH_SERVICE = 7;
    static final int REGISTER_RECEIVER = 8;
    static final int UNREGISTER_RECEIVER = 9;
    static final int BROADCAST = 10;
    static final int FINISH_RECEIVER = 11;
    static final int GET_PROVIDER = 12;
    static final int PUBLISH_PROVIDER = 13;
    static final int CHECK_PROVIDER = 14;
    static final int GRANT_URI = 15;
    static final int START_ACTIVITY = 16;
    static final int ACTIVITY_RESULT = 17;
    static final int CHECK_PERMISSION = 18;
    static final int BINDER_OWNER = 19;
    static final int REVOKE_URI = 20;
    static final int PENDING_REGISTER = 21;
    static final int PENDING_SEND = 22;
    static final int PENDING_INFO = 23;
    static final int PENDING_CANCEL = 24;
    // The account manager (crates/system/src/broker/am/accounts).
    public static final int ACCOUNTS_GET = 25;
    public static final int ACCOUNT_ADD = 26;
    public static final int ACCOUNT_REMOVE = 27;
    public static final int ACCOUNT_RENAME = 28;
    public static final int ACCOUNT_READ = 29;
    public static final int ACCOUNT_WRITE = 30;
    public static final int TOKEN_INVALIDATE = 31;
    public static final int ACCOUNT_VISIBILITIES = 32;
    public static final int AUTHENTICATORS = 33;
    public static final int ACCOUNT_SESSION = 34;
    static final int RELEASE_PROVIDER = 35;
    // Background activity starts (crates/system/src/broker/am/background.rs).
    static final int VISIBILITY = 36;
    static final int MAY_START_ACTIVITY = 37;
    // 38 and 39: the account chooser's, the system's alone (crates/system/src/accounts.rs).
    // 40: the "grant credentials" prompt's, the system's alone.
    // Package restrictions (crates/system/src/component_states.rs).
    static final int SET_COMPONENT_STATES = 41;
    // Content observers across apps (crates/system/src/broker/am/observers.rs).
    static final int REGISTER_OBSERVER = 42;
    static final int UNREGISTER_OBSERVER = 43;
    static final int NOTIFY_CHANGE = 44;
    // The alarm manager (crates/system/src/broker/am/alarms.rs).
    static final int ALARM_SET = 45;
    static final int ALARM_CANCEL = 46;
    static final int NEXT_ALARM_CLOCK = 47;
    // 48 to 50: BOOT_COMPLETED, FORCE_STOP, PACKAGE_REPLACED, the system's alone.
    /** This process is crashing (crates/system/src/broker/am/crashes.rs); one-way. */
    static final int APP_CRASHED = 51;
    static final int CHECK_OP = 52;

    // Its calls to an application thread...
    static final int SCHEDULE_START_SERVICE = 1;
    static final int SCHEDULE_STOP_SERVICE = 2;
    static final int SCHEDULE_BIND_SERVICE = 3;
    static final int SCHEDULE_UNBIND_SERVICE = 4;
    static final int SCHEDULE_RECEIVER = 5;
    static final int SCHEDULE_GET_PROVIDER = 6;
    static final int SCHEDULE_ACTIVITY = 7;
    static final int SCHEDULE_SEND_PENDING = 8;
    static final int SCHEDULE_ACCOUNT_SESSION = 9;
    static final int SCHEDULE_PROVIDERS_RELEASED = 10;
    static final int SCHEDULE_EXIT = 11;
    static final int SCHEDULE_TIME_ZONE = 12;
    // ...to a service connection, a registered receiver, a result receiver.
    static final int CONNECTED = 1;
    static final int DISCONNECTED = 2;
    static final int BINDING_DIED = 3;
    static final int PERFORM_RECEIVE = 1;
    static final int SEND_RESULT = 1;

    // Statuses in replies.
    public static final int RESULT_OK = 0;
    public static final int RESULT_NOT_FOUND = -1;
    public static final int RESULT_DENIED = -2;
    public static final int RESULT_FAILED = -3;

    // PendingIntent kinds (android.app.PendingIntent's).
    static final int PENDING_BROADCAST = 2;
    static final int PENDING_SERVICE = 3;
    static final int PENDING_FOREGROUND_SERVICE = 4;

    /** The uid the broker stamps its own calls with ({@code Process.SYSTEM_UID}). */
    static final int SYSTEM_UID = 1000;

    private AmClient() {}

    /** The connection to droiduin-system was opened again after it ended (any thread). */
    public static void reconnected() {
        Log.i(TAG, "Connected to droiduin-system again: registering again");
        RemoteBroadcasts.reregister();
        RemoteObservers.reregister();
        // Before attaching: the new broker's work, which comes right after the attach, must
        // not be taken for bindings the old one left behind.
        RemoteServices.reconnected();
        AppThread.reattach();
    }

    /**
     * The connection to droiduin-system ended and could not be opened again (any thread):
     * the bindings the old broker held go, and an attached process is orphaned: it exits
     * unless the user sees it, as nothing can send it work (AppThread); a later broker starts
     * it again, or asks it to attach.
     */
    public static void unreachable() {
        RemoteServices.dropHosted();
        AppThread.unreachable();
    }

    /** Whether the calling binder transaction comes from the activity manager. */
    static boolean fromSystem() {
        return android.os.Binder.getCallingUid() == SYSTEM_UID
                && android.os.Binder.getCallingPid() == 0;
    }

    /** A synchronous call; the reply, positioned at its start (the caller recycles it). */
    public static Parcel call(int code, Parcel data) throws RemoteException {
        IBinder am = ServiceManager.activityManager();
        Parcel reply = Parcel.obtain();
        try {
            am.transact(code, data, reply, 0);
        } catch (RemoteException | RuntimeException e) {
            reply.recycle();
            throw e;
        }
        reply.setDataPosition(0);
        return reply;
    }

    /** A one-way call; failures are logged. */
    static void post(int code, Parcel data) {
        try {
            ServiceManager.activityManager().transact(code, data, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "Call " + code + " to droiduin-system failed: " + e);
        } finally {
            data.recycle();
        }
    }

    /** A synchronous call answered with one int; {@code fallback} when it fails. */
    public static int callInt(int code, Parcel data, int fallback) {
        try {
            Parcel reply = call(code, data);
            try {
                return reply.dataAvail() >= 4 ? reply.readInt() : fallback;
            } finally {
                reply.recycle();
            }
        } catch (RemoteException e) {
            Log.w(TAG, "Call " + code + " to droiduin-system failed: " + e);
            return fallback;
        } finally {
            data.recycle();
        }
    }

    // ---- intents ----

    /** Writes {@code intent}'s summary, then the intent; {@code type} is its resolved type. */
    static void writeIntent(Parcel p, Intent intent, String type) {
        p.writeString(intent.getAction());
        Uri data = intent.getData();
        p.writeString(data != null ? data.toString() : null);
        p.writeString(type);
        p.writeString(intent.getPackage());
        ComponentName c = intent.getComponent();
        p.writeString(c != null ? c.getPackageName() : null);
        p.writeString(c != null ? c.getClassName() : null);
        p.writeInt(intent.getFlags());
        java.util.Set<String> categories = intent.getCategories();
        p.writeInt(categories != null ? categories.size() : 0);
        if (categories != null) {
            for (Iterator<String> it = categories.iterator(); it.hasNext();) {
                p.writeString(it.next());
            }
        }
        // No fill-in intent: only the broker announces one.
        p.writeInt(-1);
        intent.writeToParcel(p, 0);
    }

    /**
     * Reads what {@link #writeIntent} (or the broker, for a PendingIntent) wrote; the
     * summary's action, data, type, package, component, flags and categories win over the
     * parcel's. A fill-in intent after the parcel is filled in first (extras and the parts
     * the summary doesn't carry). Extras load with {@code loader}.
     */
    static Intent readIntent(Parcel p, ClassLoader loader) {
        String action = p.readString();
        String data = p.readString();
        String type = p.readString();
        String pkg = p.readString();
        String componentPackage = p.readString();
        String componentClass = p.readString();
        int flags = p.readInt();
        int n = p.readInt();
        java.util.ArrayList<String> categories = new java.util.ArrayList<>(Math.max(n, 0));
        for (int i = 0; i < n; i++) {
            categories.add(p.readString());
        }
        int fill = p.readInt();
        int fillObjects = fill >= 0 ? p.readInt() : 0;
        Intent intent = Intent.CREATOR.createFromParcel(p);
        if (fill >= 0) {
            p.setReadObjectBase(fillObjects);
            try {
                intent.fillIn(Intent.CREATOR.createFromParcel(p), fill);
            } finally {
                p.setReadObjectBase(0);
            }
        }
        intent.setFlags(flags);
        intent.setAction(action);
        intent.setDataAndType(data != null ? Uri.parse(data) : null, type);
        intent.setPackage(pkg);
        intent.setComponent(componentPackage != null && componentClass != null
                ? new ComponentName(componentPackage, componentClass) : null);
        java.util.Set<String> old = intent.getCategories();
        if (old != null) {
            for (String c : new java.util.ArrayList<>(old)) {
                intent.removeCategory(c);
            }
        }
        for (String c : categories) {
            intent.addCategory(c);
        }
        if (loader != null) {
            intent.setExtrasClassLoader(loader);
        }
        return intent;
    }

    /** {@code intent}'s type, as {@code Intent.resolveType} with the app's resolver. */
    static String typeOf(Intent intent) {
        android.app.Application app = Services.application();
        return app != null ? intent.resolveTypeIfNeeded(app.getContentResolver())
                : intent.getType();
    }

    /** A parcel long as the broker writes ids. */
    static long readId(Parcel p) {
        return p.readLong();
    }

    // ---- requests ----

    /** Throws the SecurityException a refused request means on Android. */
    static void checkAllowed(int status, String what, Intent intent) {
        if (status == RESULT_DENIED) {
            throw new SecurityException("Not allowed to " + what + " " + intent
                    + ": permission denied or not exported");
        }
    }

    /**
     * {@code startService} of another app's service: its component, or null when none
     * matches. Throws SecurityException when not allowed.
     */
    static ComponentName startService(Intent intent) {
        return serviceRequest(START_SERVICE, intent, "start service");
    }

    static boolean stopService(Intent intent) {
        Parcel p = Parcel.obtain();
        writeIntent(p, intent, typeOf(intent));
        int status = callInt(STOP_SERVICE, p, 0);
        checkAllowed(status, "stop service", intent);
        return status == 1;
    }

    /**
     * {@code bindService} of another app's service, for {@code connection}'s binder; an
     * isolated service's instance {@code instanceName} (null: the plain one).
     */
    static boolean bindService(Intent intent, IBinder connection, int flags,
            String instanceName) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(connection);
        p.writeInt(flags);
        p.writeString(instanceName);
        return componentReply(BIND_SERVICE, p, intent, "bind to service") != null;
    }

    static void unbindService(IBinder connection) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(connection);
        callInt(UNBIND_SERVICE, p, 0);
    }

    private static ComponentName serviceRequest(int code, Intent intent, String what) {
        return componentReply(code, Parcel.obtain(), intent, what);
    }

    /** Sends {@code p} plus {@code intent}; the component of a status-and-component reply. */
    private static ComponentName componentReply(int code, Parcel p, Intent intent, String what) {
        writeIntent(p, intent, typeOf(intent));
        try {
            Parcel reply = call(code, p);
            try {
                int status = reply.readInt();
                checkAllowed(status, what, intent);
                if (status != RESULT_OK) {
                    return null;
                }
                return new ComponentName(reply.readString(), reply.readString());
            } finally {
                reply.recycle();
            }
        } catch (RemoteException e) {
            Log.w(TAG, "Unable to " + what + " " + intent + ": " + e);
            return null;
        } finally {
            p.recycle();
        }
    }

    /**
     * The broker's {@code START_ACTIVITY}: the status (see {@code RESULT_*}). {@code window}:
     * the caller's window handle, which a window opened for the activity is a child of; null
     * for none.
     */
    static int startActivity(Intent intent, IBinder resultTo, int requestCode, String window) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(resultTo);
        p.writeInt(requestCode);
        p.writeString(window);
        writeIntent(p, intent, typeOf(intent));
        return callInt(START_ACTIVITY, p, RESULT_FAILED);
    }

    static void activityResult(long id, int resultCode, Intent data) {
        if (Log.DIAGNOSTICS) {
            Log.i(TAG, "Result " + resultCode + " to another app");
        }
        Parcel p = Parcel.obtain();
        p.writeLong(id);
        p.writeInt(resultCode);
        p.writeInt(data != null ? 1 : 0);
        if (data != null) {
            writeIntent(p, data, typeOf(data));
        }
        post(ACTIVITY_RESULT, p);
    }

    /**
     * Registers runtime receiver {@code receiver} (a binder) with its filter; other apps may
     * send to it when {@code exported}, the app's other processes either way.
     */
    static boolean registerReceiver(IBinder receiver, IntentFilter filter, String permission,
            boolean exported) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(receiver);
        p.writeString(permission);
        p.writeInt(exported ? 1 : 0);
        p.writeInt(filter.getPriority());
        writeList(p, filter.actionsIterator(), filter.countActions());
        writeList(p, filter.categoriesIterator(), filter.countCategories());
        writeList(p, filter.schemesIterator(), filter.countDataSchemes());
        writeList(p, filter.typesIterator(), filter.countDataTypes());
        int hosts = filter.countDataAuthorities();
        p.writeInt(hosts);
        for (int i = 0; i < hosts; i++) {
            IntentFilter.AuthorityEntry a = filter.getDataAuthority(i);
            p.writeString(a.getHost());
            p.writeInt(a.getPort());
        }
        int paths = filter.countDataPaths();
        p.writeInt(paths);
        for (int i = 0; i < paths; i++) {
            android.os.PatternMatcher m = filter.getDataPath(i);
            p.writeInt(switch (m.getType()) {
                case android.os.PatternMatcher.PATTERN_LITERAL -> 0;
                case android.os.PatternMatcher.PATTERN_PREFIX -> 1;
                case android.os.PatternMatcher.PATTERN_SIMPLE_GLOB -> 2;
                default -> 3;
            });
            p.writeString(m.getPath());
        }
        return callInt(REGISTER_RECEIVER, p, RESULT_FAILED) == RESULT_OK;
    }

    private static void writeList(Parcel p, Iterator<String> it, int n) {
        p.writeInt(n);
        for (int i = 0; i < n && it != null && it.hasNext(); i++) {
            p.writeString(it.next());
        }
    }

    static void unregisterReceiver(IBinder receiver) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(receiver);
        callInt(UNREGISTER_RECEIVER, p, 0);
    }

    /**
     * Sends {@code intent} to the receivers of other apps: how many it goes to (0 for a
     * protected system broadcast, which the broker refuses from apps). An ordered one with
     * none calls nothing back.
     */
    static int broadcast(Intent intent, String receiverPermission, boolean ordered,
            IBinder resultTo, int code, String data) {
        Parcel p = Parcel.obtain();
        p.writeString(Processes.isMainProcess() ? null : Processes.name());
        p.writeInt(ordered ? 1 : 0);
        p.writeString(receiverPermission);
        p.writeStrongBinder(resultTo);
        p.writeInt(code);
        p.writeString(data);
        writeIntent(p, intent, typeOf(intent));
        try {
            Parcel reply = call(BROADCAST, p);
            try {
                int status = reply.readInt();
                if (status == RESULT_DENIED && Log.DIAGNOSTICS) {
                    Log.i(TAG, "Protected broadcast " + intent.getAction()
                            + " stays in this app");
                }
                return status == RESULT_OK ? reply.readInt() : 0;
            } finally {
                reply.recycle();
            }
        } catch (RemoteException e) {
            Log.w(TAG, "Broadcast " + intent + " not sent to other apps: " + e);
            return 0;
        } finally {
            p.recycle();
        }
    }

    static void finishReceiver(long id, int code, String data, boolean abort) {
        Parcel p = Parcel.obtain();
        p.writeLong(id);
        p.writeInt(code);
        p.writeString(data);
        p.writeInt(abort ? 1 : 0);
        post(FINISH_RECEIVER, p);
    }

    /** Another app's provider for {@code authority}: its binder and component, or null. */
    static Object[] getProvider(String authority) {
        Parcel p = Parcel.obtain();
        p.writeString(authority);
        try {
            Parcel reply = call(GET_PROVIDER, p);
            try {
                int status = reply.readInt();
                if (status == RESULT_DENIED) {
                    throw new SecurityException("Permission Denial: opening provider "
                            + authority + " that is not exported");
                }
                if (status != RESULT_OK) {
                    return null;
                }
                ComponentName name = new ComponentName(reply.readString(), reply.readString());
                IBinder binder = reply.readStrongBinder();
                return binder != null ? new Object[] {binder, name} : null;
            } finally {
                reply.recycle();
            }
        } catch (RemoteException e) {
            Log.w(TAG, "Provider " + authority + " not reached: " + e);
            return null;
        } finally {
            p.recycle();
        }
    }

    /** Whether {@code uid} may read (or write) {@code uri} of this app's provider. */
    static boolean checkProvider(int uid, Uri uri, boolean write) {
        Parcel p = Parcel.obtain();
        p.writeInt(uid);
        p.writeString(uri.toString());
        p.writeInt(write ? 1 : 0);
        return callInt(CHECK_PROVIDER, p, -1) == 0;
    }

    static boolean grantUri(String pkg, Uri uri, int modeFlags) {
        Parcel p = Parcel.obtain();
        p.writeString(pkg);
        p.writeString(uri.toString());
        p.writeInt(modeFlags);
        return callInt(GRANT_URI, p, RESULT_FAILED) == RESULT_OK;
    }

    /** Revokes grants on {@code uri} (and below): every package's, or only {@code pkg}'s. */
    static void revokeUri(Uri uri, int modeFlags, String pkg) {
        Parcel p = Parcel.obtain();
        p.writeString(uri.toString());
        p.writeInt(modeFlags);
        p.writeString(pkg);
        callInt(REVOKE_URI, p, 0);
    }

    /**
     * Sets enabled states of the app's own components (class name to
     * {@code COMPONENT_ENABLED_STATE_*}); whether droiduin-system stored them.
     */
    static boolean setComponentStates(java.util.Map<String, Integer> states) {
        Parcel p = Parcel.obtain();
        p.writeInt(states.size());
        for (java.util.Map.Entry<String, Integer> e : states.entrySet()) {
            p.writeString(e.getKey());
            p.writeInt(e.getValue());
        }
        return callInt(SET_COMPONENT_STATES, p, RESULT_FAILED) == RESULT_OK;
    }

    /** Whether app uid {@code uid} holds {@code permission}, as the broker knows. */
    static boolean checkPermission(String permission, int uid) {
        Parcel p = Parcel.obtain();
        p.writeString(permission);
        p.writeInt(uid);
        return callInt(CHECK_PERMISSION, p, -1) == 0;
    }

    /**
     * Whether this app may hand app uid {@code uid} (of package {@code packageName}, or any of
     * its packages when null) what runtime {@code permission} guards, as droiduin-system
     * answers an app-op check for another app: that app must hold it, and holding it only
     * with stand-in data (Allow privately), it gets nothing from an app holding it with the
     * user's own data (Allow). A package that isn't uid's gets nothing.
     */
    public static boolean checkOp(String permission, int uid, String packageName) {
        if (packageName != null && !packageName.equals(InstalledPackages.packageForUid(uid))) {
            return false;
        }
        Parcel p = Parcel.obtain();
        p.writeString(permission);
        p.writeInt(uid);
        return callInt(CHECK_OP, p, -1) == 0;
    }

    /** The uid and package of the process owning {@code binder}; {@code {-1, null}} if gone. */
    public static Object[] binderOwner(IBinder binder) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(binder);
        try {
            Parcel reply = call(BINDER_OWNER, p);
            try {
                return new Object[] {reply.readInt(), reply.readString()};
            } finally {
                reply.recycle();
            }
        } catch (RemoteException e) {
            return new Object[] {-1, null};
        } finally {
            p.recycle();
        }
    }

    // ---- PendingIntent records (crates/system/src/broker/am/pending.rs) ----

    /**
     * Registers this app's PendingIntent with droiduin-system: the token of its record (the
     * same record for the same kind, request code and last intent, under the flags' rules),
     * or null ({@code FLAG_NO_CREATE} and none, or no broker).
     */
    public static IBinder registerPending(int kind, int requestCode, int flags,
            Intent[] intents) {
        Parcel p = Parcel.obtain();
        p.writeInt(kind);
        p.writeInt(requestCode);
        p.writeInt(flags);
        p.writeInt(intents.length);
        for (Intent intent : intents) {
            int lengthAt = p.dataPosition();
            p.writeInt(0);
            int start = p.dataPosition();
            writeIntent(p, intent, typeOf(intent));
            int end = p.dataPosition();
            p.setDataPosition(lengthAt);
            p.writeInt(end - start);
            p.setDataPosition(end);
        }
        try {
            Parcel reply = call(PENDING_REGISTER, p);
            try {
                return reply.readInt() == RESULT_OK ? reply.readStrongBinder() : null;
            } finally {
                reply.recycle();
            }
        } catch (RemoteException e) {
            Log.w(TAG, "PendingIntent not registered with droiduin-system: " + e);
            return null;
        } finally {
            p.recycle();
        }
    }

    /**
     * Sends the PendingIntent whose record token is {@code token} (the broker acts as its
     * creator): the status ({@code RESULT_FAILED}: canceled). An activity's result goes to
     * {@code resultTo} under {@code requestCode}.
     */
    public static int sendPending(IBinder token, int code, Intent fillIn,
            String requiredPermission, android.app.Activity resultTo, int requestCode,
            int flagsMask, int flagsValues) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(token);
        p.writeInt(code);
        p.writeString(requiredPermission);
        p.writeStrongBinder(resultTo != null ? RemoteActivities.resultReceiver(resultTo) : null);
        p.writeInt(requestCode);
        p.writeInt(flagsMask);
        p.writeInt(flagsValues);
        p.writeInt(fillIn != null ? 1 : 0);
        if (fillIn != null) {
            writeIntent(p, fillIn, typeOf(fillIn));
        }
        return callInt(PENDING_SEND, p, RESULT_FAILED);
    }

    /**
     * What the broker knows of a PendingIntent record by its token: kind, flags, creator
     * uid, creator package, canceled (1 or 0); null when {@code token} is not one.
     */
    public static Object[] pendingInfo(IBinder token) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(token);
        try {
            Parcel reply = call(PENDING_INFO, p);
            try {
                if (reply.readInt() != 1) {
                    return null;
                }
                return new Object[] {reply.readInt(), reply.readInt(), reply.readInt(),
                        reply.readString(), reply.readInt()};
            } finally {
                reply.recycle();
            }
        } catch (RemoteException e) {
            return null;
        } finally {
            p.recycle();
        }
    }

    /** Cancels a record by its token: false when this app is not its creator. */
    public static boolean cancelPending(IBinder token) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(token);
        return callInt(PENDING_CANCEL, p, RESULT_OK) != RESULT_DENIED;
    }

    // ---- Alarms (crates/system/src/broker/am/alarms.rs) ----

    /**
     * Sets an alarm in droiduin-system for the PendingIntent record {@code operation} (an
     * alarm clock's show intent {@code show}, if {@code clock}), with its window as
     * {@code AlarmManager} passes it (0 exact, -1 heuristic, else its length) and its
     * {@code AlarmManager.FLAG_*} flags: the status; {@code RESULT_NOT_FOUND} when the broker
     * keeps no record of it, or can't be reached.
     */
    public static int setAlarm(IBinder operation, int type, long trigger, long window,
            long interval, int flags, boolean clock, IBinder show) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(operation);
        p.writeInt(type);
        p.writeLong(trigger);
        p.writeLong(interval);
        p.writeInt(clock ? 1 : 0);
        if (clock) {
            p.writeStrongBinder(show);
        }
        p.writeLong(window);
        p.writeInt(flags);
        return callInt(ALARM_SET, p, RESULT_NOT_FOUND);
    }

    /**
     * Cancels this app's alarms in droiduin-system for the record {@code operation}, all of
     * them for null; false when it can't be reached.
     */
    public static boolean cancelAlarm(IBinder operation) {
        Parcel p = Parcel.obtain();
        p.writeStrongBinder(operation);
        return callInt(ALARM_CANCEL, p, RESULT_FAILED) != RESULT_FAILED;
    }

    /**
     * The earliest alarm clock droiduin-system holds, of any app: its trigger time and show
     * intent (null for none); null for no alarm clock, or no broker.
     */
    public static Object[] nextAlarmClock() {
        Parcel p = Parcel.obtain();
        try {
            Parcel reply = call(NEXT_ALARM_CLOCK, p);
            try {
                if (reply.readInt() != 1) {
                    return null;
                }
                long trigger = reply.readLong();
                return new Object[] {trigger,
                        android.app.PendingIntent.readPendingIntentOrNullFromParcel(reply)};
            } finally {
                reply.recycle();
            }
        } catch (RemoteException | RuntimeException e) {
            return null;
        } finally {
            p.recycle();
        }
    }
}
