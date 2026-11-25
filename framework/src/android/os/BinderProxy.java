package android.os;

/**
 * Another app's binder, reached through droiduin-system ({@link BinderTransport}): one per
 * handle while it is in use, so the same remote binder received twice is the same object.
 * When it is no longer referenced, the transport releases the handle (a Cleaner), and the
 * broker tells the owner once no app holds the binder. (Hidden on Android too.)
 */
final class BinderProxy implements IBinder {
    final BinderTransport mTransport;
    final int mHandle;
    private final java.util.ArrayList<DeathRecipient> mRecipients = new java.util.ArrayList<>();
    private boolean mDead;

    BinderProxy(BinderTransport transport, int handle) {
        mTransport = transport;
        mHandle = handle;
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (data != null) {
            data.setDataPosition(0);
        }
        boolean handled = mTransport.transact(mHandle, code, data, reply, flags);
        if (reply != null) {
            reply.setDataPosition(0);
        }
        return handled;
    }

    @Override
    public String getInterfaceDescriptor() throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            transact(INTERFACE_TRANSACTION, data, reply, 0);
            return reply.readString();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    @Override
    public boolean pingBinder() {
        Parcel data = Parcel.obtain();
        try {
            transact(PING_TRANSACTION, data, null, 0);
            return true;
        } catch (RemoteException e) {
            return false;
        } finally {
            data.recycle();
        }
    }

    @Override
    public synchronized boolean isBinderAlive() {
        return !mDead;
    }

    @Override
    public IInterface queryLocalInterface(String descriptor) {
        return null;
    }

    @Override
    public void dump(java.io.FileDescriptor fd, String[] args) {
    }

    @Override
    public void dumpAsync(java.io.FileDescriptor fd, String[] args) {
    }

    @Override
    public void linkToDeath(DeathRecipient recipient, int flags) throws RemoteException {
        boolean first;
        synchronized (this) {
            if (mDead) {
                throw new DeadObjectException();
            }
            first = mRecipients.isEmpty();
            mRecipients.add(recipient);
        }
        if (first) {
            mTransport.linkToDeath(mHandle, true);
        }
    }

    @Override
    public boolean unlinkToDeath(DeathRecipient recipient, int flags) {
        boolean last;
        synchronized (this) {
            if (!mRecipients.remove(recipient)) {
                return false;
            }
            last = mRecipients.isEmpty() && !mDead;
        }
        if (last) {
            try {
                mTransport.linkToDeath(mHandle, false);
            } catch (RemoteException ignored) {
            }
        }
        return true;
    }

    /** The binder's process died: tells each recipient, once. */
    void died() {
        DeathRecipient[] recipients;
        synchronized (this) {
            if (mDead) {
                return;
            }
            mDead = true;
            recipients = mRecipients.toArray(new DeathRecipient[0]);
            mRecipients.clear();
        }
        for (DeathRecipient r : recipients) {
            try {
                r.binderDied(this);
            } catch (RuntimeException e) {
                android.util.Log.w("BinderProxy", "Uncaught exception from death notification", e);
            }
        }
    }

    @Override
    public String toString() {
        return "BinderProxy@" + Integer.toHexString(System.identityHashCode(this))
                + "{handle " + mHandle + "}";
    }
}
