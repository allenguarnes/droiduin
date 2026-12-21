package droiduin.display;

import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

/**
 * An {@code android.view.Surface} parceled to another process: the transactions on its
 * producer binder, and both ends' natives (Rust {@code natives/remote_surface.rs}; the model
 * is in {@code display/remote.rs}).
 *
 * <p>The process that draws holds a native surface with nothing behind it but the binder
 * ({@link #connect}): every frame is a transaction, made here for the natives
 * ({@link #postPixels}, {@link #postDmabuf}). The process that shows the Surface answers them
 * on the binder ({@link Consumer}) by posting to the Surface's own native surface.
 *
 * <p>Transactions (all answer one {@code long}, the consumer's state after the call: its
 * buffer size, whether its surface is alive and takes dmabufs, which dmabuf slots the
 * compositor still holds, and what became of the frame; -1 when the call failed):
 * <ul>
 * <li>{@link #QUERY}: {@code int wait} (answer once a dmabuf slot is free, or a frame time
 * has passed), then a binder of the producer's process or null: the consumer watches it
 * and drops what it keeps for the producer when that process dies.
 * <li>{@link #POST_DMABUF}: a frame in dmabufs. {@code int slot, int paced, int width, int
 * height, int format} (DRM), {@code long modifier, int planes}, then per plane {@code int
 * offset, int stride}; then {@code int fds} (0 or the plane count) and that many file
 * descriptors: sent the first time a slot's buffers are used, kept by the consumer after.
 * <li>{@link #POST_SHM}: a frame in the producer's shared memory, BGRA premultiplied rows of
 * {@code width * 4} bytes, top first. {@code int paced, int width, int height, int fd}
 * (0 or 1) and the memory's sealed memfd when it is new (a new size); the consumer keeps its
 * mapping and copies the frame out before it answers.
 * <li>{@link #DETACH} (one-way): the producer is done; the consumer drops the memory mapping
 * and the descriptors.
 * <li>{@link #LAYERS}: a call on the native layers ({@code ASurfaceControl}) under the Surface
 * (Rust {@code display/layers.rs}). {@code long client} (the calling process's number),
 * {@code int[] words} (the call), {@code int fds} and that many file descriptors (buffers).
 * Answers the call's own {@code long}, negative when it failed. It may wait for a frame, so
 * these run beside the producer's other transactions.
 * </ul>
 * A paced post waits for the previous frame to reach the display, as a swap does.
 */
public final class RemoteSurface {
    static {
        droiduin.Native.bind(RemoteSurface.class);
    }

    private static final int QUERY = IBinder.FIRST_CALL_TRANSACTION;
    private static final int POST_DMABUF = IBinder.FIRST_CALL_TRANSACTION + 1;
    private static final int POST_SHM = IBinder.FIRST_CALL_TRANSACTION + 2;
    private static final int DETACH = IBinder.FIRST_CALL_TRANSACTION + 3;
    private static final int LAYERS = IBinder.FIRST_CALL_TRANSACTION + 4;
    /** The answer of a call that failed. */
    private static final long FAILED = -1;

    private RemoteSurface() {}

    /**
     * The producer's end of the Surface behind {@code producer}, a binder of another process:
     * a native surface handle ({@link Subsurface}'s, one reference) of the consumer's size,
     * already destroyed if the consumer's surface is. The consumer is told of this process,
     * so it cleans up should the process die.
     */
    public static long connect(IBinder producer) {
        transact(producer, QUERY, 0, data -> {
            data.writeInt(0);
            data.writeStrongBinder(new android.os.Binder());
        });
        return nConnect(producer);
    }

    /**
     * The size of the consumer's surface now, {@code width << 32 | height}, which the
     * producer's surface {@code handle} takes on; 0 once it is destroyed.
     */
    public static long refresh(long handle) {
        return nRefresh(handle);
    }

    /** What a transaction writes after its code. */
    private interface Body {
        void write(Parcel data) throws java.io.IOException;
    }

    private static long transact(IBinder producer, int code, int flags, Body body) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            body.write(data);
            if (!producer.transact(code, data, reply, flags)) {
                return FAILED;
            }
            return (flags & IBinder.FLAG_ONEWAY) != 0 ? FAILED : reply.readLong();
        } catch (RemoteException | RuntimeException | java.io.IOException e) {
            // The consumer's process is gone (or the parcel couldn't carry the frame): the
            // producer's surface is destroyed.
            return FAILED;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** {@link #QUERY}, for the natives. */
    static long query(IBinder producer, boolean wait) {
        return transact(producer, QUERY, 0, data -> {
            data.writeInt(wait ? 1 : 0);
            data.writeStrongBinder(null);
        });
    }

    /** {@link #POST_SHM}, for the natives; {@code fd} is the new memory's, or -1. */
    static long postPixels(IBinder producer, int fd, int width, int height, boolean paced) {
        return transact(producer, POST_SHM, 0, data -> {
            data.writeInt(paced ? 1 : 0);
            data.writeInt(width);
            data.writeInt(height);
            data.writeInt(fd >= 0 ? 1 : 0);
            if (fd >= 0) {
                data.writeOwnedFileDescriptor(ParcelFileDescriptor.fromFd(fd));
            }
        });
    }

    /**
     * {@link #POST_DMABUF}, for the natives; {@code fds} are the planes' descriptors when the
     * slot's buffers are new, else null; {@code layout} is each plane's offset and stride.
     */
    static long postDmabuf(IBinder producer, int slot, int[] fds, int width, int height,
            int format, long modifier, int[] layout, boolean paced) {
        return transact(producer, POST_DMABUF, 0, data -> {
            data.writeInt(slot);
            data.writeInt(paced ? 1 : 0);
            data.writeInt(width);
            data.writeInt(height);
            data.writeInt(format);
            data.writeLong(modifier);
            data.writeInt(layout.length / 2);
            for (int v : layout) {
                data.writeInt(v);
            }
            data.writeInt(fds == null ? 0 : fds.length);
            if (fds != null) {
                for (int fd : fds) {
                    data.writeOwnedFileDescriptor(ParcelFileDescriptor.fromFd(fd));
                }
            }
        });
    }

    /** {@link #LAYERS}, for the natives. */
    static long layers(IBinder producer, long client, int[] words, int[] fds) {
        return transact(producer, LAYERS, 0, data -> {
            data.writeLong(client);
            data.writeIntArray(words);
            data.writeInt(fds.length);
            for (int fd : fds) {
                data.writeOwnedFileDescriptor(ParcelFileDescriptor.fromFd(fd));
            }
        });
    }

    /** {@link #DETACH}, for the natives. */
    static void detach(IBinder producer) {
        transact(producer, DETACH, IBinder.FLAG_ONEWAY, data -> { });
    }

    /**
     * The binder a parceled {@code SurfaceControl} carries: the consumer's end for the native
     * surface of its layer, which {@code retain} gives a reference to (0: none now). {@code
     * free} runs once no process has the binder.
     */
    public static final class Host extends android.os.Binder {
        private final java.util.function.LongSupplier mRetain;
        private final Runnable mFree;
        private final Consumer mConsumer = new Consumer();

        public Host(java.util.function.LongSupplier retain, Runnable free) {
            mRetain = retain;
            mFree = free;
        }

        @Override
        @SuppressWarnings("removal")
        protected void finalize() throws Throwable {
            mFree.run();
            super.finalize();
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            long handle = mRetain.getAsLong();
            try {
                return mConsumer.onTransact(code, data, reply, handle)
                        || super.onTransact(code, data, reply, flags);
            } finally {
                Subsurface.release(handle);
            }
        }
    }

    /**
     * The consumer's end, one per producer binder: answers the producer's transactions by
     * posting to the Surface's native surface, and keeps what the producer sent once (its
     * shared memory, each dmabuf slot's descriptors) until it detaches or its process dies.
     */
    public static final class Consumer implements IBinder.DeathRecipient {
        /** The most planes a dmabuf frame has. */
        private static final int MAX_PLANES = 4;

        /** The native state, 0 before the first post and after {@link #free}. */
        private long mNative;
        /** The binder of the producer's process whose death frees the state. */
        private IBinder mClient;
        /** The number of the producer's process in its layer calls, 0 before the first. */
        private volatile long mLayerClient;

        /**
         * Answers transaction {@code code} for a Surface whose native surface is
         * {@code surface} now (a handle the caller holds for the call, 0 if it has none);
         * false for a code that is not this protocol's.
         */
        public boolean onTransact(int code, Parcel data, Parcel reply, long surface) {
            if (code != LAYERS) {
                return onFrame(code, data, reply, surface);
            }
            long answer;
            try {
                answer = layers(data, surface);
            } catch (RuntimeException e) {
                android.util.Log.w("Surface", "Malformed layer call", e);
                answer = FAILED;
            }
            if (reply != null) {
                reply.writeLong(answer);
            }
            return true;
        }

        private synchronized boolean onFrame(int code, Parcel data, Parcel reply, long surface) {
            long state;
            try {
                switch (code) {
                    case QUERY -> state = query(data, surface);
                    case POST_DMABUF -> state = postDmabuf(data, surface);
                    case POST_SHM -> state = postPixels(data, surface);
                    case DETACH -> {
                        free();
                        return true;
                    }
                    default -> {
                        return false;
                    }
                }
            } catch (RuntimeException e) {
                android.util.Log.w("Surface", "Malformed transaction from a Surface's producer", e);
                state = FAILED;
            }
            if (reply != null) {
                reply.writeLong(state);
            }
            return true;
        }

        private long state() {
            if (mNative == 0) {
                mNative = nConsumer();
            }
            return mNative;
        }

        private long query(Parcel data, long surface) {
            boolean wait = data.readInt() != 0;
            IBinder client = data.readStrongBinder();
            if (client != null && mClient == null) {
                try {
                    client.linkToDeath(this, 0);
                    mClient = client;
                } catch (RemoteException e) {
                    // Already dead: nothing was kept for it yet.
                }
            }
            return nQuery(state(), surface, wait);
        }

        private long postPixels(Parcel data, long surface) {
            boolean paced = data.readInt() != 0;
            int width = data.readInt();
            int height = data.readInt();
            int fd = data.readInt() != 0 ? detach(data.readFileDescriptor()) : -1;
            return nPostPixels(state(), surface, fd, width, height, paced);
        }

        private long postDmabuf(Parcel data, long surface) {
            int slot = data.readInt();
            boolean paced = data.readInt() != 0;
            int width = data.readInt();
            int height = data.readInt();
            int format = data.readInt();
            long modifier = data.readLong();
            int planes = data.readInt();
            if (planes < 1 || planes > MAX_PLANES) {
                throw new IllegalArgumentException("planes " + planes);
            }
            int[] layout = new int[planes * 2];
            for (int i = 0; i < layout.length; i++) {
                layout[i] = data.readInt();
            }
            int count = data.readInt();
            if (count != 0 && count != planes) {
                throw new IllegalArgumentException("descriptors " + count);
            }
            int[] fds = count == 0 ? null : new int[count];
            for (int i = 0; i < count; i++) {
                fds[i] = detach(data.readFileDescriptor());
            }
            return nPostDmabuf(state(), surface, slot, fds, width, height, format, modifier,
                    layout, paced);
        }

        private long layers(Parcel data, long surface) {
            long client = data.readLong();
            int[] words = data.createIntArray();
            int count = data.readInt();
            if (words == null || count < 0 || count > data.dataAvail()) {
                throw new IllegalArgumentException("descriptors " + count);
            }
            int[] fds = new int[count];
            for (int i = 0; i < count; i++) {
                fds[i] = detach(data.readFileDescriptor());
            }
            mLayerClient = client;
            return nLayers(surface, client, words, fds);
        }

        /** The descriptor of {@code fd}, the natives' to close; -1 for none. */
        private static int detach(ParcelFileDescriptor fd) {
            return fd == null ? -1 : fd.detachFd();
        }

        /** Drops what was kept for the producer. */
        private synchronized void free() {
            if (mClient != null) {
                mClient.unlinkToDeath(this, 0);
                mClient = null;
            }
            long state = mNative;
            mNative = 0;
            nFree(state);
        }

        @Override
        public void binderDied() {
            System.err.println("I/droiduin: a Surface's producer process died: its buffers are"
                    + " dropped");
            free();
            if (mLayerClient != 0) {
                nLayersGone(mLayerClient);
            }
        }
    }

    private static native long nConnect(IBinder producer);
    private static native long nRefresh(long handle);
    private static native long nConsumer();
    private static native void nFree(long consumer);
    private static native long nQuery(long consumer, long surface, boolean wait);
    private static native long nLayers(long surface, long client, int[] words, int[] fds);
    private static native void nLayersGone(long client);
    private static native long nPostPixels(long consumer, long surface, int fd, int width,
            int height, boolean paced);
    private static native long nPostDmabuf(long consumer, long surface, int slot, int[] fds,
            int width, int height, int format, long modifier, int[] layout, boolean paced);
}
