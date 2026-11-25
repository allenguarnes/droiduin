package android.os;

/**
 * A binder of this process. {@link #transact} calls {@link #onTransact} directly; another
 * app reaches it through droiduin-system ({@link BinderTransport}), whose calls run on this
 * process's binder threads with the caller's uid and pid as the calling identity (stamped by
 * the broker, so a caller can't choose them). Local calls have this process's identity.
 */
public class Binder implements android.os.IBinder {
    /**
     * The calling identity of the current thread while it runs another process's call:
     * {@code uid << 32 | pid}; 0 for this process's own.
     */
    private static final ThreadLocal<long[]> sCalling = ThreadLocal.withInitial(() -> new long[1]);

    public Binder() {
    }
    public Binder(String p0) {
    }
    public void attachInterface(android.os.IInterface p0, String p1) {
        mOwner = p0;
        mDescriptor = p1;
    }
    public static final long clearCallingIdentity() {
        long[] calling = sCalling.get();
        long token = calling[0] != 0 ? calling[0] : ownIdentity();
        calling[0] = 0;
        return token;
    }

    /** This process's identity as a token ({@code uid << 32 | pid}). */
    private static long ownIdentity() {
        return ((long) Process.myUid() << 32) | (Process.myPid() & 0xffffffffL);
    }

    /** Makes another process's call the current thread's identity; returns the old one. */
    static long swapCallingIdentity(int uid, int pid) {
        long[] calling = sCalling.get();
        long old = calling[0];
        calling[0] = ((long) uid << 32) | (pid & 0xffffffffL);
        return old;
    }

    /** Puts back what {@link #swapCallingIdentity} returned. */
    static void setCallingIdentity(long identity) {
        sCalling.get()[0] = identity;
    }
    public static final long clearCallingWorkSource() {
        return 0;
    }
    public void dump(java.io.FileDescriptor p0, String[] p1) {
    }
    protected void dump(java.io.FileDescriptor p0, java.io.PrintWriter p1, String[] p2) {
    }
    public void dumpAsync(java.io.FileDescriptor p0, String[] p1) {
    }
    public static final void flushPendingCommands() {
    }
    public static final int getCallingPid() {
        long calling = sCalling.get()[0];
        return calling != 0 ? (int) calling : Process.myPid();
    }
    public static final int getCallingUid() {
        long calling = sCalling.get()[0];
        return calling != 0 ? (int) (calling >>> 32) : Process.myUid();
    }
    public static final int getCallingUidOrThrow() {
        return getCallingUid();
    }
    public static final android.os.UserHandle getCallingUserHandle() {
        return UserHandle.of(UserHandle.getUserId(getCallingUid()));
    }
    public static final int getCallingWorkSourceUid() {
        return -1;
    }
    public String getInterfaceDescriptor() {
        return mDescriptor;
    }
    public boolean isBinderAlive() {
        return true;
    }
    public static final void joinThreadPool() {
        BinderTransport.joinThreadPool();
    }
    public void linkToDeath(android.os.IBinder.DeathRecipient p0, int p1) {
    }
    protected boolean onTransact(int p0, android.os.Parcel p1, android.os.Parcel p2, int p3) throws android.os.RemoteException {
        if (p0 == INTERFACE_TRANSACTION && p2 != null) {
            p2.writeString(mDescriptor);
            return true;
        }
        return false;
    }
    public boolean pingBinder() {
        return true;
    }
    public android.os.IInterface queryLocalInterface(String p0) {
        return mDescriptor != null && mDescriptor.equals(p0) ? mOwner : null;
    }
    public static final void restoreCallingIdentity(long p0) {
        sCalling.get()[0] = p0 == ownIdentity() ? 0 : p0;
    }
    public static final void restoreCallingWorkSource(long p0) {
    }
    public static final long setCallingWorkSourceUid(int p0) {
        return 0;
    }
    public final boolean transact(int p0, android.os.Parcel p1, android.os.Parcel p2, int p3) throws android.os.RemoteException {
        if (p1 != null) {
            p1.setDataPosition(0);
        }
        boolean handled = onTransact(p0, p1, p2, p3);
        if (p2 != null) {
            p2.setDataPosition(0);
        }
        return handled;
    }
    public boolean unlinkToDeath(android.os.IBinder.DeathRecipient p0, int p1) {
        return true;
    }

    /**
     * Runs another process's call ({@link BinderTransport}): {@link #onTransact}, with an
     * exception it throws written to {@code reply} (logged for a one-way call), as AOSP's
     * {@code execTransact}. Whether the code was handled.
     */
    final boolean execTransactRemote(int code, Parcel data, Parcel reply, int flags) {
        try {
            return onTransact(code, data, reply, flags);
        } catch (RemoteException | RuntimeException | Error e) {
            if ((flags & FLAG_ONEWAY) != 0 || reply == null) {
                android.util.Log.w("Binder", "Caught a RuntimeException from the binder stub "
                        + "implementation.", e);
            } else {
                reply.setDataSize(0);
                reply.setDataPosition(0);
                reply.writeException(e instanceof Exception ex ? ex : new RuntimeException(e));
            }
            return true;
        }
    }

    private android.os.IInterface mOwner;
    private String mDescriptor;
}
