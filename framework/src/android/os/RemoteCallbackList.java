package android.os;

/**
 * A list of callback interfaces, keyed by their binders, that can be broadcast to while it
 * changes (AOSP semantics: a broadcast works on a snapshot taken by {@link #beginBroadcast}).
 * Binders are in-process here: they never die and are never frozen, so death callbacks never
 * run and the frozen-callee policy, queue size and executor are only recorded.
 */
public class RemoteCallbackList<E extends android.os.IInterface> {
    public static final int FROZEN_CALLEE_POLICY_DROP = 3;
    public static final int FROZEN_CALLEE_POLICY_ENQUEUE_ALL = 1;
    public static final int FROZEN_CALLEE_POLICY_ENQUEUE_MOST_RECENT = 2;
    public static final int FROZEN_CALLEE_POLICY_UNSET = 0;
    private static final int DEFAULT_MAX_QUEUE_SIZE = 1000;

    /** A registration: the callback and its cookie. */
    private record Entry<E>(E callback, Object cookie) {
    }

    private final android.util.ArrayMap<IBinder, Entry<E>> mInterfaces =
            new android.util.ArrayMap<>();
    private final int mFrozenCalleePolicy;
    private final int mMaxQueueSize;
    private final java.util.concurrent.Executor mExecutor;
    private Object[] mActiveBroadcast;
    /** Entries of the broadcast in progress; -1 outside one. */
    private int mBroadcastCount = -1;
    private boolean mKilled;

    public RemoteCallbackList() {
        this(FROZEN_CALLEE_POLICY_UNSET, DEFAULT_MAX_QUEUE_SIZE, null);
    }

    private RemoteCallbackList(int policy, int maxQueueSize,
            java.util.concurrent.Executor executor) {
        mFrozenCalleePolicy = policy;
        mMaxQueueSize = maxQueueSize;
        mExecutor = executor;
    }

    public int beginBroadcast() {
        synchronized (mInterfaces) {
            if (mBroadcastCount > 0) {
                throw new IllegalStateException(
                        "beginBroadcast() called while already in a broadcast");
            }
            final int n = mBroadcastCount = mInterfaces.size();
            if (n <= 0) {
                return 0;
            }
            Object[] active = mActiveBroadcast;
            if (active == null || active.length < n) {
                mActiveBroadcast = active = new Object[n];
            }
            for (int i = 0; i < n; i++) {
                active[i] = mInterfaces.valueAt(i);
            }
            return n;
        }
    }

    public void broadcast(java.util.function.Consumer<E> p0) {
        final int n = beginBroadcast();
        try {
            for (int i = 0; i < n; i++) {
                p0.accept(getBroadcastItem(i));
            }
        } finally {
            finishBroadcast();
        }
    }

    public void finishBroadcast() {
        synchronized (mInterfaces) {
            if (mBroadcastCount < 0) {
                throw new IllegalStateException("finishBroadcast() called outside of a broadcast");
            }
            if (mActiveBroadcast != null) {
                java.util.Arrays.fill(mActiveBroadcast, 0, mBroadcastCount, null);
            }
            mBroadcastCount = -1;
        }
    }

    @SuppressWarnings("unchecked")
    private Entry<E> active(int i) {
        return (Entry<E>) mActiveBroadcast[i];
    }

    public Object getBroadcastCookie(int p0) {
        return active(p0).cookie();
    }

    public E getBroadcastItem(int p0) {
        return active(p0).callback();
    }

    public java.util.concurrent.Executor getExecutor() {
        return mExecutor;
    }

    public int getFrozenCalleePolicy() {
        return mFrozenCalleePolicy;
    }

    public int getMaxQueueSize() {
        return mMaxQueueSize;
    }

    public Object getRegisteredCallbackCookie(int p0) {
        synchronized (mInterfaces) {
            return mKilled ? null : mInterfaces.valueAt(p0).cookie();
        }
    }

    public int getRegisteredCallbackCount() {
        synchronized (mInterfaces) {
            return mKilled ? 0 : mInterfaces.size();
        }
    }

    public E getRegisteredCallbackItem(int p0) {
        synchronized (mInterfaces) {
            return mKilled ? null : mInterfaces.valueAt(p0).callback();
        }
    }

    /** Drops every callback; later registrations fail. */
    public void kill() {
        synchronized (mInterfaces) {
            mInterfaces.clear();
            mKilled = true;
        }
    }

    public void onCallbackDied(E p0) {
    }

    public void onCallbackDied(E p0, Object p1) {
        onCallbackDied(p0);
    }

    public boolean register(E p0) {
        return register(p0, null);
    }

    /** Adds (or replaces) the callback of {@code p0}'s binder; false once killed. */
    public boolean register(E p0, Object p1) {
        synchronized (mInterfaces) {
            if (mKilled) {
                return false;
            }
            mInterfaces.put(p0.asBinder(), new Entry<>(p0, p1));
            return true;
        }
    }

    public boolean unregister(E p0) {
        synchronized (mInterfaces) {
            return mInterfaces.remove(p0.asBinder()) != null;
        }
    }

    public static final class Builder<E extends android.os.IInterface> {
        private final int mFrozenCalleePolicy;
        private int mMaxQueueSize = DEFAULT_MAX_QUEUE_SIZE;
        private java.util.concurrent.Executor mExecutor;

        public Builder(int p0) {
            mFrozenCalleePolicy = p0;
        }

        public android.os.RemoteCallbackList<E> build() {
            return new RemoteCallbackList<>(mFrozenCalleePolicy, mMaxQueueSize, mExecutor);
        }

        public android.os.RemoteCallbackList.Builder setExecutor(java.util.concurrent.Executor p0) {
            mExecutor = p0;
            return this;
        }

        /** Accepted: in-process binders never die, so it is never called. */
        public android.os.RemoteCallbackList.Builder setInterfaceDiedCallback(android.os.RemoteCallbackList.Builder.InterfaceDiedCallback<E> p0) {
            return this;
        }

        public android.os.RemoteCallbackList.Builder setMaxQueueSize(int p0) {
            if (p0 <= 0) {
                throw new IllegalArgumentException("maxQueueSize must be positive");
            }
            if (mFrozenCalleePolicy != FROZEN_CALLEE_POLICY_ENQUEUE_ALL) {
                throw new UnsupportedOperationException(
                        "setMaxQueueSize can only be called for FROZEN_CALLEE_POLICY_ENQUEUE_ALL");
            }
            mMaxQueueSize = p0;
            return this;
        }

        public static interface InterfaceDiedCallback<E extends android.os.IInterface> {
            public void onInterfaceDied(android.os.RemoteCallbackList<E> p0, E p1, Object p2);
        }
    }
}
