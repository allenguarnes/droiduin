package android.os;

/**
 * A local binder: there is no IPC, so a Binder is only the object a service hands its
 * clients in this process ({@code onBind} to {@code onServiceConnected}). {@link #transact}
 * calls {@link #onTransact} directly; calling identity is always this process.
 */
public class Binder implements android.os.IBinder {
    public Binder() {
    }
    public Binder(String p0) {
    }
    public void attachInterface(android.os.IInterface p0, String p1) {
        mOwner = p0;
        mDescriptor = p1;
    }
    public static final long clearCallingIdentity() {
        return 0;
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
        return Process.myPid();
    }
    public static final int getCallingUid() {
        return Process.myUid();
    }
    public static final int getCallingUidOrThrow() {
        return Process.myUid();
    }
    public static final android.os.UserHandle getCallingUserHandle() {
        return Process.myUserHandle();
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
        throw new droiduin.NotImplemented("android.os.Binder#joinThreadPool()");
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

    private android.os.IInterface mOwner;
    private String mDescriptor;
}
