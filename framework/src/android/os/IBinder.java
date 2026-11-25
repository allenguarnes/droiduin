package android.os;

/**
 * A remote object: a {@link Binder} of this process, or a {@code BinderProxy} for one of
 * another app's, reached through droiduin-system ({@link BinderTransport}).
 */
public interface IBinder {
    public static final int DUMP_TRANSACTION = 1598311760;
    public static final int FIRST_CALL_TRANSACTION = 1;
    public static final int FLAG_ONEWAY = 1;
    public static final int INTERFACE_TRANSACTION = 1598968902;
    public static final int LAST_CALL_TRANSACTION = 16777215;
    public static final int LIKE_TRANSACTION = 1598835019;
    public static final int PING_TRANSACTION = 1599098439;
    public static final int TWEET_TRANSACTION = 1599362900;
    public default void addFrozenStateChangeCallback(java.util.concurrent.Executor p0, android.os.IBinder.FrozenStateChangeCallback p1) throws android.os.RemoteException {
    }
    public void dump(java.io.FileDescriptor p0, String[] p1) throws android.os.RemoteException;
    public void dumpAsync(java.io.FileDescriptor p0, String[] p1) throws android.os.RemoteException;
    public String getInterfaceDescriptor() throws android.os.RemoteException;
    public static int getSuggestedMaxIpcSizeBytes() {
        return 64 * 1024; // AOSP: binder transactions above this risk failing
    }
    public boolean isBinderAlive();
    public void linkToDeath(android.os.IBinder.DeathRecipient p0, int p1) throws android.os.RemoteException;
    public boolean pingBinder();
    public android.os.IInterface queryLocalInterface(String p0);
    public default boolean removeFrozenStateChangeCallback(android.os.IBinder.FrozenStateChangeCallback p0) {
        throw new droiduin.NotImplemented("android.os.IBinder#removeFrozenStateChangeCallback(android.os.IBinder.FrozenStateChangeCallback)");
    }
    public boolean transact(int p0, android.os.Parcel p1, android.os.Parcel p2, int p3) throws android.os.RemoteException;
    public boolean unlinkToDeath(android.os.IBinder.DeathRecipient p0, int p1);
    public static interface DeathRecipient {
        public void binderDied();
        public default void binderDied(android.os.IBinder p0) {
            binderDied();
        }
    }
    public static interface FrozenStateChangeCallback {
        public static final int STATE_FROZEN = 0;
        public static final int STATE_UNFROZEN = 1;
        public void onFrozenStateChanged(android.os.IBinder p0, int p1);
    }
}
