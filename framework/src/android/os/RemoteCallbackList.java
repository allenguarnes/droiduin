package android.os;

/**
 * Callbacks kept by binder identity. Every binder lives in this process, so none ever dies;
 * broadcasts iterate a snapshot taken by {@link #beginBroadcast}.
 */
public class RemoteCallbackList<E extends android.os.IInterface> {
    public static final int FROZEN_CALLEE_POLICY_DROP = 3;
    public static final int FROZEN_CALLEE_POLICY_ENQUEUE_ALL = 1;
    public static final int FROZEN_CALLEE_POLICY_ENQUEUE_MOST_RECENT = 2;
    public static final int FROZEN_CALLEE_POLICY_UNSET = 0;

    private final java.util.LinkedHashMap<IBinder, Object[]> callbacks = new java.util.LinkedHashMap<>();
    private Object[][] active;
    private boolean killed;

    public RemoteCallbackList() {
    }
    public synchronized int beginBroadcast() {
        if (active != null) throw new IllegalStateException("beginBroadcast() called while already in a broadcast");
        active = callbacks.values().toArray(new Object[0][]);
        return active.length;
    }
    public void broadcast(java.util.function.Consumer<E> p0) {
        int n = beginBroadcast();
        try {
            for (int i = 0; i < n; i++) p0.accept(getBroadcastItem(i));
        } finally {
            finishBroadcast();
        }
    }
    public synchronized void finishBroadcast() {
        if (active == null) throw new IllegalStateException("finishBroadcast() called outside of a broadcast");
        active = null;
    }
    public Object getBroadcastCookie(int p0) {
        return active[p0][1];
    }
    @SuppressWarnings("unchecked")
    public E getBroadcastItem(int p0) {
        return (E) active[p0][0];
    }
    public java.util.concurrent.Executor getExecutor() {
        return null;
    }
    public int getFrozenCalleePolicy() {
        return FROZEN_CALLEE_POLICY_UNSET;
    }
    public int getMaxQueueSize() {
        return 0;
    }
    public synchronized Object getRegisteredCallbackCookie(int p0) {
        return entry(p0)[1];
    }
    public synchronized int getRegisteredCallbackCount() {
        return killed ? 0 : callbacks.size();
    }
    @SuppressWarnings("unchecked")
    public synchronized E getRegisteredCallbackItem(int p0) {
        return (E) entry(p0)[0];
    }
    private Object[] entry(int index) {
        if (killed) return new Object[2];
        return callbacks.values().toArray(new Object[0][])[index];
    }
    public synchronized void kill() {
        callbacks.clear();
        killed = true;
    }
    public void onCallbackDied(E p0) {
    }
    public void onCallbackDied(E p0, Object p1) {
        onCallbackDied(p0);
    }
    public boolean register(E p0) {
        return register(p0, null);
    }
    public synchronized boolean register(E p0, Object p1) {
        if (killed) return false;
        callbacks.put(p0.asBinder(), new Object[] {p0, p1});
        return true;
    }
    public synchronized boolean unregister(E p0) {
        return callbacks.remove(p0.asBinder()) != null;
    }
    public static final class Builder<E extends android.os.IInterface> {
        public Builder(int p0) {
            throw new droiduin.NotImplemented("android.os.RemoteCallbackList.Builder#<init>(int)");
        }
        public android.os.RemoteCallbackList<E> build() {
            throw new droiduin.NotImplemented("android.os.RemoteCallbackList.Builder#build()");
        }
        public android.os.RemoteCallbackList.Builder setExecutor(java.util.concurrent.Executor p0) {
            throw new droiduin.NotImplemented("android.os.RemoteCallbackList.Builder#setExecutor(java.util.concurrent.Executor)");
        }
        public android.os.RemoteCallbackList.Builder setInterfaceDiedCallback(android.os.RemoteCallbackList.Builder.InterfaceDiedCallback<E> p0) {
            throw new droiduin.NotImplemented("android.os.RemoteCallbackList.Builder#setInterfaceDiedCallback(android.os.RemoteCallbackList.Builder.InterfaceDiedCallback)");
        }
        public android.os.RemoteCallbackList.Builder setMaxQueueSize(int p0) {
            throw new droiduin.NotImplemented("android.os.RemoteCallbackList.Builder#setMaxQueueSize(int)");
        }
        public static interface InterfaceDiedCallback<E extends android.os.IInterface> {
            public void onInterfaceDied(android.os.RemoteCallbackList<E> p0, E p1, Object p2);
        }
    }
}
