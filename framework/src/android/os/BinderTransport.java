package android.os;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Binder between processes: this process's connection to droiduin-system, the per-user
 * broker (crates/system), opened on first use by trusted code (natives in
 * crates/droiduin/src/natives/binder.rs: the sandbox host's {@code binder} request, or
 * directly for an app on the host). Frames are crates/system/src/protocol.rs's.
 *
 * <p>Objects: a {@link Binder} sent out gets a cookie and is kept strongly until the broker
 * says no other app holds it ({@code NODE_RELEASED}); a handle received becomes one
 * {@link BinderProxy}, released (with the references received) once unreachable.
 *
 * <p>Threads: one reader thread receives every frame. A thread in a synchronous call waits
 * on its own inbox for the reply; a call back into this process made while it waits (the
 * broker routes it here when this thread is in the chain of callers) runs on that thread, so
 * the locks it holds stay usable, as Android does. Other calls run on a pool of up to
 * {@link #MAX_POOL} binder threads ({@link Binder#joinThreadPool} adds the caller); one-way
 * calls to the same binder run one at a time, in order.
 *
 * <p>When the connection ends while the process runs (droiduin-system exited or crashed),
 * every call in flight fails and every proxy dies, as on Android when its system server
 * dies; the connection is then opened again (soon, backing off if the broker keeps ending)
 * and what this process had registered is registered again
 * ({@link ServiceManager#reregister}, {@code droiduin.app.AmClient.reconnected}). When it
 * can't be opened again, {@code droiduin.app.AmClient.unreachable} lets the process go once
 * idle.
 */
final class BinderTransport {
    // crates/system/src/protocol.rs
    private static final int HEADER_LEN = 56;
    private static final int OBJECT_LEN = 16;
    private static final int MAX_DATA = 1 << 20;
    private static final int MAX_FDS = 250;
    private static final int TRANSACT = 2, REPLY = 3, RELEASE = 4, LINK_DEATH = 5,
            UNLINK_DEATH = 6, ADD_SERVICE = 7, GET_SERVICE = 8, STATS = 9;
    private static final int TRANSACTION = 0x82, REPLIED = 0x83, DEAD_BINDER = 0x84,
            NODE_RELEASED = 0x85;
    private static final int FLAG_ONEWAY = 1;
    private static final int OK = 0, NOT_FOUND = -2, TOO_LARGE = -7, BAD_HANDLE = -9,
            NO_MEMORY = -12, DEAD_OBJECT = -32, UNKNOWN_TRANSACTION = -74;
    private static final int OBJ_BINDER = 1, OBJ_HANDLE = 2, OBJ_FD = 3;

    /** Binder threads at most, as Android's default pool. */
    private static final int MAX_POOL = 15;

    private static final Object sLock = new Object();
    private static BinderTransport sInstance;
    /** Connections opened so far (guarded by sLock): after the first, a reconnect. */
    private static int sOpened;
    /** When the last connection ended, and the delay before opening the next (sLock). */
    private static long sEndedAt;
    private static long sRetryMs;

    private final int mFd;
    private volatile boolean mClosed;
    private final AtomicLong mNextTxn = new AtomicLong();
    private final AtomicInteger mNextThread = new AtomicInteger();
    private final AtomicInteger mPoolSeq = new AtomicInteger();
    private final ThreadLocal<ThreadState> mThread =
            ThreadLocal.withInitial(() -> new ThreadState(mNextThread.incrementAndGet()));
    /** Threads in a synchronous call, by id: where nested calls back into them go. */
    private final ConcurrentHashMap<Integer, ThreadState> mWaiting = new ConcurrentHashMap<>();
    /** The thread waiting for each reply, by its transaction id. */
    private final ConcurrentHashMap<Long, ThreadState> mPending = new ConcurrentHashMap<>();

    /** Exported binders (guarded by this). */
    private final IdentityHashMap<Binder, Export> mExportsByBinder = new IdentityHashMap<>();
    private final HashMap<Long, Export> mExports = new HashMap<>();
    private long mNextCookie;

    /** Handle 0 (guarded by mProxies). */
    private BinderProxy mActivityManager;
    /** Proxies by handle (guarded by itself). */
    private final HashMap<Integer, ProxyEntry> mProxies = new HashMap<>();
    private static final java.lang.ref.Cleaner CLEANER = android.system.SystemCleaner.cleaner();

    /** The pool's work and its threads (guarded by mWork). */
    private final LinkedBlockingQueue<Runnable> mWork = new LinkedBlockingQueue<>();
    private int mPoolThreads;
    private int mIdle;
    /** Queued one-way calls per binder cookie, while one of them runs (guarded by itself). */
    private final HashMap<Long, ArrayDeque<Incoming>> mOneway = new HashMap<>();

    private static final class ThreadState {
        final int id;
        final LinkedBlockingQueue<Object> inbox = new LinkedBlockingQueue<>();
        /** The broker id of the call this thread runs (0: none, or a one-way call). */
        long handling;

        ThreadState(int id) {
            this.id = id;
        }
    }

    private static final class Export {
        final Binder binder;
        final long cookie;
        long sends;

        Export(Binder binder, long cookie) {
            this.binder = binder;
            this.cookie = cookie;
        }
    }

    private static final class ProxyEntry {
        WeakReference<BinderProxy> ref;
        int refs;
    }

    /** A call from another process. */
    private static final class Incoming {
        long cookie;
        /**
         * The target, looked up on the reader thread as the call arrives: a release that
         * follows the call in the stream (the broker dropping its last reference right after
         * a one-way call) must not make the binder unknown before the call runs.
         */
        Binder binder;
        int code;
        int flags;
        int uid;
        int pid;
        long txn;
        Parcel data;
    }

    /** A reply to one of this process's calls (or the broker's answer to a request). */
    private static final class Reply {
        int status;
        long txn;
        Parcel data;
    }

    private BinderTransport(int fd) {
        mFd = fd;
        Thread reader = new Thread(this::read, "Binder:reader");
        reader.setDaemon(true);
        reader.start();
    }

    /** The connection, opened on first use (and again after it ended). */
    static BinderTransport get() throws RemoteException {
        BinderTransport t;
        boolean first;
        synchronized (sLock) {
            if (sInstance != null && !sInstance.mClosed) {
                return sInstance;
            }
            String pkg = android.app.ActivityThread.currentPackageName();
            int fd = nativeOpen(pkg != null ? pkg : "");
            if (fd < 0) {
                throw new RemoteException("droiduin-system is not available");
            }
            t = sInstance = new BinderTransport(fd);
            first = sOpened++ == 0;
        }
        // Outside the lock, before the call that opened it: the broker learns whether this
        // process may start activities.
        droiduin.app.BackgroundStarts.connected();
        if (!first) {
            // Registering again makes calls on the new connection.
            ServiceManager.reregister();
            droiduin.app.AmClient.reconnected();
        }
        return t;
    }

    /** Opens the connection again after it ended, after a delay that grows if it keeps ending. */
    private static void reconnectLater() {
        long delay;
        synchronized (sLock) {
            long now = SystemClock.uptimeMillis();
            sRetryMs = now - sEndedAt < 10_000 ? Math.min(Math.max(sRetryMs * 2, 200), 30_000)
                    : 200;
            sEndedAt = now;
            delay = sRetryMs;
        }
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(delay);
                get();
            } catch (InterruptedException e) {
                // Not asked to.
            } catch (RemoteException e) {
                android.util.Log.w("Binder", "Not connected to droiduin-system again: " + e);
                droiduin.app.AmClient.unreachable();
            }
        }, "Binder:reconnect");
        t.setDaemon(true);
        t.start();
    }

    /** Whether this process's connection is open (asking needs no broker start). */
    static boolean isOpen() {
        synchronized (sLock) {
            return sInstance != null && !sInstance.mClosed;
        }
    }

    /**
     * The broker's activity manager, handle 0 of the connection (opened on first use): its
     * calls are read by the broker itself (crates/system/src/broker/am).
     */
    static IBinder activityManager() throws RemoteException {
        BinderTransport t = get();
        synchronized (t.mProxies) {
            if (t.mActivityManager == null) {
                t.mActivityManager = new BinderProxy(t, 0);
            }
            return t.mActivityManager;
        }
    }

    static void joinThreadPool() {
        BinderTransport t;
        try {
            t = get();
        } catch (RemoteException e) {
            throw new IllegalStateException(e);
        }
        synchronized (t.mWork) {
            t.mPoolThreads++;
        }
        while (true) {
            try {
                t.mWork.take().run();
            } catch (InterruptedException e) {
                // Pool threads run until the process ends.
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Calls out

    /** A transaction to {@code handle}, as {@link IBinder#transact}. */
    boolean transact(int handle, int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        ThreadState ts = mThread.get();
        if ((flags & FLAG_ONEWAY) != 0) {
            send(TRANSACT, FLAG_ONEWAY, code, handle, ts.id, OK, 0, 0, data, null);
            return true;
        }
        Reply r = call(ts, TRANSACT, code, handle, data, null);
        switch (r.status) {
            case OK -> {
                if (reply != null) {
                    reply.takeTransportContents(r.data);
                }
                r.data.recycle();
                return true;
            }
            case UNKNOWN_TRANSACTION -> {
                r.data.recycle();
                return false;
            }
            default -> {
                r.data.recycle();
                throw failure(r.status);
            }
        }
    }

    private static RemoteException failure(int status) {
        return switch (status) {
            case TOO_LARGE -> new TransactionTooLargeException("data over 1 MB");
            case DEAD_OBJECT, BAD_HANDLE -> new DeadObjectException();
            case NO_MEMORY -> new RemoteException("droiduin-system: too many binders");
            default -> new RemoteException("droiduin-system: status " + status);
        };
    }

    /**
     * Sends a synchronous frame and waits for its reply, running calls back into this thread
     * meanwhile.
     */
    private Reply call(ThreadState ts, int kind, int code, int handle, Parcel data,
            Binder object) throws RemoteException {
        long txn = mNextTxn.incrementAndGet();
        mPending.put(txn, ts);
        boolean outer = mWaiting.putIfAbsent(ts.id, ts) == null;
        boolean interrupted = false;
        try {
            if (mClosed) {
                throw new DeadObjectException();
            }
            send(kind, 0, code, handle, ts.id, OK, txn, ts.handling, data, object);
            while (true) {
                Object m;
                try {
                    m = ts.inbox.take();
                } catch (InterruptedException e) {
                    interrupted = true; // binder calls are not interruptible
                    continue;
                }
                if (m instanceof Incoming in) {
                    execute(in, ts);
                } else if (m instanceof Reply r && r.txn == txn) {
                    return r;
                } else if (m instanceof Reply r) {
                    android.util.Log.w("Binder", "Dropped a reply to call " + r.txn);
                    r.data.recycle();
                }
            }
        } finally {
            mPending.remove(txn);
            if (outer) {
                mWaiting.remove(ts.id);
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Releases {@code refs} references to {@code handle}. */
    private void release(int handle, int refs) {
        try {
            send(RELEASE, 0, refs, handle, 0, OK, 0, 0, null, null);
        } catch (RemoteException ignored) {
        }
    }

    void linkToDeath(int handle, boolean link) throws RemoteException {
        send(link ? LINK_DEATH : UNLINK_DEATH, 0, 0, handle, 0, OK, 0, 0, null, null);
    }

    /** Registers {@code binder} as {@code <this package>/<name>}; false when it is taken. */
    static boolean addService(String name, Binder binder) throws RemoteException {
        BinderTransport t = get();
        Parcel p = nameParcel(name);
        try {
            Reply r = t.call(t.mThread.get(), ADD_SERVICE, 0, 0, p, binder);
            r.data.recycle();
            if (r.status != OK && r.status != -17) {
                throw failure(r.status);
            }
            return r.status == OK;
        } finally {
            p.recycle();
        }
    }

    /** The service registered as {@code fullName} ({@code <package>/<name>}), or null. */
    static IBinder getService(String fullName) throws RemoteException {
        BinderTransport t = get();
        Parcel p = nameParcel(fullName);
        try {
            Reply r = t.call(t.mThread.get(), GET_SERVICE, 0, 0, p, null);
            try {
                if (r.status == NOT_FOUND) {
                    return null;
                }
                if (r.status != OK) {
                    throw failure(r.status);
                }
                ArrayList<Object> objects = r.data.transportObjects();
                return objects != null && !objects.isEmpty() ? (IBinder) objects.get(0) : null;
            } finally {
                r.data.recycle();
            }
        } finally {
            p.recycle();
        }
    }

    /**
     * The broker's counts: connections, nodes, handles, calls in flight, services, and its
     * process id (tests and diagnostics).
     */
    static int[] stats() throws RemoteException {
        BinderTransport t = get();
        Reply r = t.call(t.mThread.get(), STATS, 0, 0, null, null);
        int[] out = new int[6];
        for (int i = 0; i < out.length && r.data.dataAvail() >= 4; i++) {
            out[i] = r.data.readInt();
        }
        r.data.recycle();
        return out;
    }

    /** A Parcel holding {@code name}'s UTF-8 bytes as its raw data. */
    private static Parcel nameParcel(String name) {
        byte[] b = name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Parcel p = Parcel.obtain();
        p.unmarshall(b, 0, b.length);
        return p;
    }

    /**
     * Sends a frame. {@code data}'s side table becomes its object entries, or
     * {@code object} its one binder entry (a service registration).
     */
    private void send(int kind, int flags, int code, int handle, int thread, int status,
            long txn, long aux, Parcel data, Binder object) throws RemoteException {
        byte[] bytes = data != null ? data.transportData() : null;
        int len = data != null ? data.dataSize() : 0;
        if (len > MAX_DATA) {
            throw new TransactionTooLargeException("data parcel size " + len + " bytes");
        }
        ArrayList<Object> objects = data != null ? data.transportObjects() : null;
        int n = object != null ? 1 : objects != null ? objects.size() : 0;
        // Binders that go out as another binder (a PendingIntent as its record's token);
        // asking for that form may call the broker, so before the frame is built.
        for (int i = 0; object == null && i < n; i++) {
            if (objects.get(i) instanceof ServiceManager.RemoteForm f) {
                if (objects == data.transportObjects()) {
                    objects = new ArrayList<>(objects);
                }
                objects.set(i, f.remoteForm());
            }
        }
        byte[] head = new byte[HEADER_LEN + n * OBJECT_LEN];
        int[] fds = null;
        int nfds = 0;
        for (int i = 0; i < n; i++) {
            Object o = object != null ? object : objects.get(i);
            int at = HEADER_LEN + i * OBJECT_LEN;
            if (o instanceof BinderProxy p && p.mTransport == this) {
                putInt(head, at, OBJ_HANDLE);
                putLong(head, at + 8, p.mHandle);
            } else if (o instanceof Binder b) {
                putInt(head, at, OBJ_BINDER);
                putLong(head, at + 8, export(b));
            } else if (o instanceof java.io.FileDescriptor fd) {
                if (fds == null) {
                    fds = new int[Math.min(n, MAX_FDS)];
                }
                if (nfds == fds.length) {
                    throw new IllegalArgumentException("more than " + MAX_FDS
                            + " file descriptors in one parcel");
                }
                putInt(head, at, OBJ_FD);
                putLong(head, at + 8, nfds);
                fds[nfds++] = ParcelFileDescriptor.numberOf(fd);
            } else {
                throw new IllegalArgumentException("A " + (o == null ? null : o.getClass().getName())
                        + " can't go to another process");
            }
        }
        putShort(head, 0, kind);
        putShort(head, 2, flags);
        putInt(head, 4, len);
        putShort(head, 8, n);
        putShort(head, 10, nfds);
        putInt(head, 12, code);
        putInt(head, 16, handle);
        putInt(head, 28, thread);
        putInt(head, 32, status);
        putLong(head, 40, txn);
        putLong(head, 48, aux);
        int r = nativeSend(mFd, head, head.length, bytes != null ? bytes : head, len, fds, nfds);
        if (r < 0) {
            throw new DeadObjectException("droiduin-system: send failed, errno " + -r);
        }
    }

    /** {@code b}'s cookie, counting this send. */
    private synchronized long export(Binder b) {
        Export e = mExportsByBinder.get(b);
        if (e == null) {
            e = new Export(b, ++mNextCookie);
            mExportsByBinder.put(b, e);
            mExports.put(e.cookie, e);
        }
        e.sends++;
        return e.cookie;
    }

    private synchronized void released(long cookie, long sends) {
        Export e = mExports.get(cookie);
        if (e != null && (e.sends -= sends) <= 0) {
            mExports.remove(cookie);
            mExportsByBinder.remove(e.binder);
        }
    }

    private synchronized Binder local(long cookie) {
        Export e = mExports.get(cookie);
        return e != null ? e.binder : null;
    }

    /** The proxy of {@code handle}, counting one more reference received. */
    private BinderProxy proxy(int handle) {
        synchronized (mProxies) {
            ProxyEntry e = mProxies.get(handle);
            BinderProxy p = e != null ? e.ref.get() : null;
            if (p != null) {
                e.refs++;
                return p;
            }
            // A proxy collected but not yet released: its references carry over.
            ProxyEntry fresh = new ProxyEntry();
            fresh.refs = (e != null ? e.refs : 0) + 1;
            p = new BinderProxy(this, handle);
            fresh.ref = new WeakReference<>(p);
            mProxies.put(handle, fresh);
            CLEANER.register(p, () -> dropped(handle, fresh));
            return p;
        }
    }

    private void dropped(int handle, ProxyEntry entry) {
        int refs;
        synchronized (mProxies) {
            if (mProxies.get(handle) != entry) {
                return; // replaced by a newer proxy, which took its references
            }
            mProxies.remove(handle);
            refs = entry.refs;
        }
        if (!mClosed) {
            release(handle, refs);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Calls in

    /** The reader thread: every frame from the broker. */
    private void read() {
        int[] fds = new int[MAX_FDS + 2];
        while (true) {
            byte[] frame = nativeRecv(mFd, fds);
            if (frame == null) {
                break;
            }
            try {
                dispatch(frame, fds);
            } catch (RuntimeException e) {
                android.util.Log.e("Binder", "Bad frame from droiduin-system", e);
            }
        }
        closed();
    }

    private void dispatch(byte[] f, int[] fds) {
        int kind = getShort(f, 0);
        switch (kind) {
            case TRANSACTION -> {
                Incoming in = new Incoming();
                in.flags = getShort(f, 2);
                in.code = getInt(f, 12);
                in.uid = getInt(f, 20);
                in.pid = getInt(f, 24);
                in.txn = getLong(f, 40);
                in.cookie = getLong(f, 48);
                in.binder = local(in.cookie);
                in.data = parcel(f, fds);
                int thread = getInt(f, 28);
                ThreadState waiting = thread != 0 ? mWaiting.get(thread) : null;
                if ((in.flags & FLAG_ONEWAY) != 0) {
                    oneway(in);
                } else if (waiting != null) {
                    waiting.inbox.add(in);
                } else {
                    post(() -> execute(in, mThread.get()));
                }
            }
            case REPLIED -> {
                Reply r = new Reply();
                r.status = getInt(f, 32);
                r.txn = getLong(f, 40);
                r.data = parcel(f, fds);
                ThreadState ts = mPending.get(r.txn);
                if (ts != null) {
                    ts.inbox.add(r);
                } else {
                    r.data.recycle();
                }
            }
            case DEAD_BINDER -> {
                BinderProxy p = live(getInt(f, 16));
                if (p != null) {
                    post(p::died);
                }
            }
            case NODE_RELEASED -> released(getLong(f, 48), getInt(f, 12) & 0xffffffffL);
            default -> android.util.Log.w("Binder", "Unknown frame kind " + kind);
        }
    }

    private BinderProxy live(int handle) {
        synchronized (mProxies) {
            ProxyEntry e = mProxies.get(handle);
            return e != null ? e.ref.get() : null;
        }
    }

    /** The Parcel of frame {@code f}: its data, and its objects as this process's. */
    private Parcel parcel(byte[] f, int[] fds) {
        int len = getInt(f, 4);
        int n = getShort(f, 8);
        int dataAt = HEADER_LEN + n * OBJECT_LEN;
        ArrayList<Object> objects = n > 0 ? new ArrayList<>(n) : null;
        ArrayList<ParcelFileDescriptor> owned = null;
        int nfds = fds[0];
        ParcelFileDescriptor[] received = new ParcelFileDescriptor[nfds];
        for (int i = 0; i < nfds; i++) {
            received[i] = ParcelFileDescriptor.adoptFd(fds[1 + i]);
        }
        for (int i = 0; i < n; i++) {
            int at = HEADER_LEN + i * OBJECT_LEN;
            int kind = getInt(f, at);
            long value = getLong(f, at + 8);
            Object o = switch (kind) {
                case OBJ_BINDER -> local(value);
                case OBJ_HANDLE -> value != 0 ? proxy((int) value) : null;
                case OBJ_FD -> value < nfds ? received[(int) value].getFileDescriptor() : null;
                default -> null;
            };
            // Indices in the data refer to entries: keep each one's place.
            objects.add(o);
        }
        if (nfds > 0) {
            owned = new ArrayList<>(java.util.Arrays.asList(received));
        }
        Parcel p = Parcel.obtain();
        p.setTransportContents(f, dataAt, Math.min(len, f.length - dataAt), objects, owned);
        return p;
    }

    /** Queues one-way call {@code in} behind the others to its binder. */
    private void oneway(Incoming in) {
        synchronized (mOneway) {
            ArrayDeque<Incoming> queue = mOneway.get(in.cookie);
            if (queue != null) {
                queue.add(in);
                return;
            }
            mOneway.put(in.cookie, new ArrayDeque<>());
        }
        post(() -> {
            Incoming next = in;
            while (next != null) {
                execute(next, mThread.get());
                synchronized (mOneway) {
                    ArrayDeque<Incoming> queue = mOneway.get(in.cookie);
                    next = queue.poll();
                    if (next == null) {
                        mOneway.remove(in.cookie);
                    }
                }
            }
        });
    }

    /** Runs call {@code in} on the current thread ({@code ts}) and replies. */
    private void execute(Incoming in, ThreadState ts) {
        boolean oneway = (in.flags & FLAG_ONEWAY) != 0;
        Binder b = in.binder;
        // AOSP's execTransact hands every call a reply, one-way ones too: stubs write to it
        // whatever the caller's flags (Play Store's IAppEngageService does).
        Parcel reply = Parcel.obtain();
        int status = OK;
        long handling = ts.handling;
        ts.handling = in.txn;
        long identity = Binder.swapCallingIdentity(in.uid, in.pid);
        try {
            if (b == null) {
                status = DEAD_OBJECT;
            } else if (in.code != IBinder.PING_TRANSACTION) {
                in.data.setDataPosition(0);
                if (!b.execTransactRemote(in.code, in.data, reply, in.flags)) {
                    status = UNKNOWN_TRANSACTION;
                }
            }
        } catch (RuntimeException | Error e) {
            android.util.Log.w("Binder", "Uncaught exception in binder call " + in.code, e);
            status = UNKNOWN_TRANSACTION;
        } finally {
            Binder.setCallingIdentity(identity);
            ts.handling = handling;
            in.data.recycle();
        }
        if (oneway) {
            reply.recycle();
            return;
        }
        try {
            if (status != OK) {
                reply.setDataSize(0);
            }
            send(REPLY, 0, 0, 0, 0, status, in.txn, 0, reply, null);
        } catch (TransactionTooLargeException e) {
            android.util.Log.w("Binder", "Reply to call " + in.code + " is too large", e);
            reply.setDataSize(0);
            sendQuietly(TOO_LARGE, in.txn, reply);
        } catch (RemoteException | IllegalArgumentException e) {
            android.util.Log.w("Binder", "Reply to call " + in.code + " not sent", e);
            reply.setDataSize(0);
            sendQuietly(BAD_HANDLE, in.txn, Parcel.obtain());
        } finally {
            reply.recycle();
        }
    }

    private void sendQuietly(int status, long txn, Parcel empty) {
        try {
            send(REPLY, 0, 0, 0, 0, status, txn, 0, empty, null);
        } catch (RemoteException ignored) {
        }
    }

    /** Runs {@code r} on a binder thread, starting one when none is idle. */
    private void post(Runnable r) {
        // Counted until done: the process doesn't exit for idleness meanwhile.
        droiduin.app.AppThread.binderWorkPosted();
        synchronized (mWork) {
            mWork.add(r);
            if (mIdle > 0 || mPoolThreads >= MAX_POOL) {
                return;
            }
            mPoolThreads++;
        }
        Thread t = new Thread(this::pool, "Binder:" + Process.myPid() + "_" + mPoolSeq.incrementAndGet());
        t.setDaemon(true);
        t.start();
    }

    private void pool() {
        while (true) {
            Runnable r;
            synchronized (mWork) {
                mIdle++;
            }
            try {
                r = mWork.poll(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                r = null;
            }
            synchronized (mWork) {
                mIdle--;
                if (r == null && mWork.isEmpty()) {
                    mPoolThreads--;
                    return;
                }
            }
            if (r != null) {
                try {
                    r.run();
                } finally {
                    droiduin.app.AppThread.binderWorkDone();
                }
                r = null; // not kept while this thread waits for more work
            }
        }
    }

    /** The connection ended (the broker exited): every call fails and every proxy is dead. */
    private void closed() {
        mClosed = true;
        synchronized (sLock) {
            if (sInstance == this) {
                sInstance = null;
            }
        }
        for (java.util.Map.Entry<Long, ThreadState> e : mPending.entrySet()) {
            Reply r = new Reply();
            r.status = DEAD_OBJECT;
            r.txn = e.getKey();
            r.data = Parcel.obtain();
            e.getValue().inbox.add(r);
        }
        ArrayList<BinderProxy> proxies = new ArrayList<>();
        synchronized (mProxies) {
            for (ProxyEntry e : mProxies.values()) {
                BinderProxy p = e.ref.get();
                if (p != null) {
                    proxies.add(p);
                }
            }
        }
        for (BinderProxy p : proxies) {
            post(p::died);
        }
        android.util.Log.w("Binder", "The connection to droiduin-system ended");
        reconnectLater();
    }

    // ---------------------------------------------------------------------------------------
    // Little-endian fields

    private static void putShort(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >> 8);
    }

    private static void putInt(byte[] b, int at, int v) {
        for (int i = 0; i < 4; i++) {
            b[at + i] = (byte) (v >> (8 * i));
        }
    }

    private static void putLong(byte[] b, int at, long v) {
        for (int i = 0; i < 8; i++) {
            b[at + i] = (byte) (v >> (8 * i));
        }
    }

    private static int getShort(byte[] b, int at) {
        return (b[at] & 0xff) | (b[at + 1] & 0xff) << 8;
    }

    private static int getInt(byte[] b, int at) {
        return (b[at] & 0xff) | (b[at + 1] & 0xff) << 8 | (b[at + 2] & 0xff) << 16
                | (b[at + 3] & 0xff) << 24;
    }

    private static long getLong(byte[] b, int at) {
        return (getInt(b, at) & 0xffffffffL) | (long) getInt(b, at + 4) << 32;
    }

    private static native int nativeOpen(String packageName);

    private static native int nativeSend(int fd, byte[] head, int headLen, byte[] data,
            int dataLen, int[] fds, int fdCount);

    private static native byte[] nativeRecv(int fd, int[] fdsOut);
}
