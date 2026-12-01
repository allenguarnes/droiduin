package droiduin.runtime;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.Cleaner;
import java.nio.Buffer;
import java.nio.ByteBuffer;

/**
 * Android's direct byte buffers, which the translator redirects app calls of
 * {@code ByteBuffer.allocateDirect} and {@code isDirect()} to.
 *
 * <p>On Android a direct buffer from {@code allocateDirect} is also array-backed: ART allocates
 * its memory as a non-movable {@code byte[]}, with the array offset aligning the address to 8
 * (libcore {@code DirectByteBuffer.MemoryRef}), so {@code hasArray()}, {@code array()} and
 * {@code arrayOffset()} work and native code's {@code GetDirectBufferAddress} points into the
 * same array. Apps rely on it: Google Maps reads map tiles through Cronet into such a buffer,
 * then copies them out with {@code array()}, which the JDK's direct buffers refuse.
 *
 * <p>Here the array is pinned in place (G1 region pinning, a JNI critical hold that lasts until
 * the buffer is unreachable; {@code ndk::pinned_buffers}) and wrapped in a heap
 * {@code ByteBuffer} whose {@code segment} field holds a zero-length native memory segment at
 * the array's address. Every buffer derived from it (slices, duplicates, read-only and typed
 * views) keeps that segment and the JDK never sets one on a heap buffer of its own, so it marks
 * the buffers that are direct for the app ({@link #isDirect}) and gives the runtime's
 * {@code GetDirectBufferAddress} their address; the pin is released once the segment is
 * unreachable. HotSpot's array data is 8-aligned already, so the array is {@code capacity}
 * bytes long where ART's has 7 more. The JDK's own code sees heap buffers (NIO channels then
 * copy through a temporary direct buffer). Without pinning (a collector other than G1, or no
 * runtime natives: the translator's tests) this is {@code ByteBuffer.allocateDirect}.
 */
public final class DirectBuffers {
    private DirectBuffers() {}

    /**
     * What pinning needs, set up on first use: registering the natives finds (and so
     * initializes) {@code DirectBuffers} before they are bound.
     */
    private static final class Pinning {
        /**
         * {@code HeapByteBuffer(byte[] buf, int mark, int pos, int lim, int cap, int off,
         * MemorySegment segment)} as {@code (byte[], int, int, int, int, int, Object)ByteBuffer};
         * null without pinning.
         */
        static final MethodHandle NEW_BUFFER;
        /** {@code MemorySegment.ofAddress(long)} as {@code (long)Object}. */
        static final MethodHandle SEGMENT_OF;
        /** {@code Buffer.segment} as {@code (Buffer)Object}; null without pinning. */
        static final MethodHandle SEGMENT;
        /** Releases pins; null without pinning. */
        static final Cleaner CLEANER;

        static {
            MethodHandle newBuffer = null, segmentOf = null, segment = null;
            Cleaner cleaner = null;
            try {
                if (nPinning()) {
                    // java.nio is open to the framework's and apps' loaders (run.rs
                    // open_java_base).
                    MethodHandles.Lookup nio =
                            MethodHandles.privateLookupIn(Buffer.class, MethodHandles.lookup());
                    Class<?> seg = Class.forName("java.lang.foreign.MemorySegment");
                    Class<?> heap = Class.forName("java.nio.HeapByteBuffer");
                    newBuffer = nio.findConstructor(heap, MethodType.methodType(void.class,
                                    byte[].class, int.class, int.class, int.class, int.class,
                                    int.class, seg))
                            .asType(MethodType.methodType(ByteBuffer.class, byte[].class,
                                    int.class, int.class, int.class, int.class, int.class,
                                    Object.class));
                    segmentOf = MethodHandles.publicLookup()
                            .findStatic(seg, "ofAddress", MethodType.methodType(seg, long.class))
                            .asType(MethodType.methodType(Object.class, long.class));
                    segment = nio.findGetter(Buffer.class, "segment", seg)
                            .asType(MethodType.methodType(Object.class, Buffer.class));
                    cleaner = android.system.SystemCleaner.cleaner();
                }
            } catch (UnsatisfiedLinkError | ReflectiveOperationException | RuntimeException e) {
                newBuffer = null;
                segmentOf = null;
                segment = null;
            }
            NEW_BUFFER = newBuffer;
            SEGMENT_OF = segmentOf;
            SEGMENT = segment;
            CLEANER = cleaner;
        }
    }

    /** {@code ByteBuffer.allocateDirect(capacity)}, direct and array-backed as on Android. */
    public static ByteBuffer allocateDirect(int capacity) {
        if (Pinning.NEW_BUFFER == null || capacity < 0 || capacity > Integer.MAX_VALUE - 7) {
            return ByteBuffer.allocateDirect(capacity);
        }
        // A pinned array of an unreachable buffer is freed only after the cleaner unpinned it:
        // with the heap full, collect and wait for that, as the JDK does for its direct memory
        // (java.nio.Bits.reserveMemory), before giving up.
        for (int sleeps = 0; ; sleeps++) {
            try {
                return pinned(capacity);
            } catch (OutOfMemoryError e) {
                if (sleeps == 9) {
                    throw e;
                }
                awaitUnpin(1L << sleeps);
            }
        }
    }

    private static ByteBuffer pinned(int capacity) {
        byte[] array = new byte[capacity];
        long address = nPin(array);
        if ((address & 7) != 0) {
            // Not on HotSpot's layouts; aligned as ART does it.
            nUnpin(array, address);
            array = new byte[capacity + 7];
            address = nPin(array);
        }
        if (address == 0) {
            return ByteBuffer.allocateDirect(capacity);
        }
        try {
            Object segment = (Object) Pinning.SEGMENT_OF.invokeExact(address);
            ByteBuffer buffer = (ByteBuffer) Pinning.NEW_BUFFER.invokeExact(array, -1, 0,
                    capacity, capacity, (int) (-address & 7), segment);
            Pinning.CLEANER.register(segment, new Unpin(array, address));
            return buffer;
        } catch (Throwable e) {
            nUnpin(array, address);
            if (e instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(e);
        }
    }

    /** Unpins so far, guarded by itself; the cleaner notifies on it. */
    private static final long[] UNPINS = new long[1];

    /** Starts a collection and waits up to {@code ms} for the cleaner to unpin an array. */
    private static void awaitUnpin(long ms) {
        long seen;
        synchronized (UNPINS) {
            seen = UNPINS[0];
        }
        System.gc();
        boolean interrupted = false;
        long end = System.nanoTime() + ms * 1_000_000;
        synchronized (UNPINS) {
            for (long left; UNPINS[0] == seen && (left = end - System.nanoTime()) > 0; ) {
                try {
                    UNPINS.wait(left / 1_000_000 + 1);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** {@code buffer.isDirect()}, also true for {@link #allocateDirect}'s and theirs. */
    public static boolean isDirect(Buffer buffer) {
        if (buffer.isDirect()) {
            return true;
        }
        if (Pinning.SEGMENT == null) {
            return false;
        }
        try {
            return (Object) Pinning.SEGMENT.invokeExact(buffer) != null;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    /** Releases a pin; holds the array, never the segment it waits for. */
    private static final class Unpin implements Runnable {
        private final byte[] array;
        private final long address;

        Unpin(byte[] array, long address) {
            this.array = array;
            this.address = address;
        }

        @Override
        public void run() {
            nUnpin(array, address);
            synchronized (UNPINS) {
                UNPINS[0]++;
                UNPINS.notifyAll();
            }
        }
    }

    /** Whether arrays can be pinned (G1) and native code finds pinned buffers. */
    private static native boolean nPinning();

    /** Pins {@code array} and returns its first element's address; 0 if it cannot. */
    private static native long nPin(byte[] array);

    private static native void nUnpin(byte[] array, long address);
}
