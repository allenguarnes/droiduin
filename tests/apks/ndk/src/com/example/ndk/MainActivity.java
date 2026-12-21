package com.example.ndk;

import android.app.Activity;
import android.content.Intent;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.hardware.HardwareBuffer;
import android.os.Bundle;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.LinearLayout;
import java.io.ByteArrayOutputStream;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;

/**
 * Loads libndktest.so (and libc++_shared.so) and logs what its natives return; the test
 * compares the lines. Then two 300x200 px SurfaceViews at (20,20) and (20,240): the first
 * filled pink (#c2185b) through ANativeWindow_lock, the second cleared green (#2e7d32)
 * through the shim's libEGL and GLES 2. Finishes once both are logged, unless
 * -Dndk.live=1 (Escape closes it then). Under -Dndk.native=1 it only starts the
 * android.app.NativeActivity of libnativeactivity.so (EGL), under -Dndk.vulkan=1 the
 * VulkanActivity of libnativevulkan.so, under -Dndk.capture=1 the CaptureActivity (the
 * former asking for pointer capture), and finishes. Under -Dndk.exit=1 it registers a
 * native exit handler and calls System.exit(3); under -Dndk.exit=term it registers one and
 * sends itself SIGTERM; under -Dndk.exit=crash a native faults inside the JVM (GetMethodID on
 * a null class), under -Dndk.exit=fault inside libndktest.so itself (ndk_fault). Under
 * -Dndk.crashy=1 it runs {@link Crashy} (a service in :crashy whose native code crashes),
 * which a later launch of the app goes on with.
 */
public class MainActivity extends Activity {
    static final String TAG = "Ndk";
    static final int PINK = 0xc2185b;
    static final int GREEN = 0x2e7d32;

    static {
        System.loadLibrary("c++_shared");
        System.loadLibrary("ndktest");
    }

    /** Bound by its Java_ symbol (short form). */
    static native String hello(String who);

    /** Registers a native exit handler (__cxa_atexit); then raises SIGTERM if term. */
    static native void atExit(boolean term);

    /**
     * Calls GetMethodID with a null class (a fault in the JVM's code), or writes through a null
     * pointer in the library's ndk_fault: the JVM reports either.
     */
    static native void crash(boolean inJvm);

    /** Overloads: bound by their long-form Java_ symbols. */
    static native int twice(int x);

    static native int twice(String s);

    /** Registered by JNI_OnLoad with RegisterNatives (after FindClass of this class). */
    native int add(int a, int b);

    /** malloc, snprintf, pthread_create, __android_log_print, C++ exception and string. */
    static native String libc();

    /** A trap hook on a host libc function, as Meta's libraries install them. */
    static native String trapHook();

    static native String asset(AssetManager assets, String name);

    /** AndroidBitmap_getInfo/lockPixels/unlockPixels: reads and writes pixels. */
    static native String bitmap(Bitmap bitmap);

    /** AHardwareBuffer_fromHardwareBuffer/describe/lock/unlock: writes the first pixel. */
    static native String hardwareBuffer(HardwareBuffer buffer);

    /** AHardwareBuffers as EGLImages: GPU writes read under lock, CPU writes sampled. */
    static native String hardwareBufferGl();

    /** ASurfaceTexture: a native CPU frame latched into an external texture and sampled. */
    static native String surfaceTexture(SurfaceTexture st);

    /** AHardwareBuffer_allocate/lockPlanes/toHardwareBuffer: a native YUV buffer. */
    static native HardwareBuffer yuvBuffer();

    /** __thread variables (general dynamic and TLS descriptors) on two threads. */
    static native String tls();

    /** getaddrinfo("localhost", "80") in bionic's struct addrinfo. */
    static native String net();

    /** regcomp/regexec with bionic's regex_t and regmatch_t. */
    static native String regex();

    /** AMediaCodec/AMediaFormat (libmediandk): an A-law decode. */
    static native String media();

    /** ANativeWindow_toSurface of a new AImageReader's window. */
    static native Surface readerSurface();

    /** The reader's images (the codec's frame, then CPU frames), sampled through EGLImages. */
    static native String readerImages();

    /** One 64x48 VP8 key frame of #c2185b (ffmpeg -f lavfi -i color -c:v libvpx). */
    private static final String VP8 = "d002009d012a4000300000470885858885848802020274f266ba3479bf16"
            + "77c0fefcb84a55eaf32afff8599fffe1667fff8599ffc27000";

    /** Has MediaCodec decode {@link #VP8} and render it into {@code surface}. */
    private static void decodeInto(Surface surface) throws java.io.IOException {
        android.media.MediaCodec codec =
                android.media.MediaCodec.createDecoderByType("video/x-vnd.on2.vp8");
        codec.configure(android.media.MediaFormat.createVideoFormat("video/x-vnd.on2.vp8", 64, 48),
                surface, null, 0);
        codec.start();
        int input = codec.dequeueInputBuffer(-1);
        java.nio.ByteBuffer in = codec.getInputBuffer(input);
        for (int i = 0; i < VP8.length(); i += 2) {
            in.put((byte) Integer.parseInt(VP8.substring(i, i + 2), 16));
        }
        codec.queueInputBuffer(input, 0, VP8.length() / 2, 0,
                android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM);
        android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
        long end = System.nanoTime() + 10_000_000_000L;
        while (System.nanoTime() < end) {
            int out = codec.dequeueOutputBuffer(info, 100_000);
            if (out >= 0) {
                codec.releaseOutputBuffer(out, info.size > 0);
                break;
            }
        }
        codec.release();
    }

    /** AMediaCodec in async mode (setAsyncNotifyCallback), getName, the latency key. */
    static native String mediaAsync();

    /** AImageDecoder on {@code length} bytes of an encoded image in a direct buffer. */
    static native String imageDecoder(java.nio.ByteBuffer image, int length);

    /** The JNI's UTF-8 of {@code s} (see ndktest.cpp), ending in U+1F600 made natively. */
    static native String strings(String s);

    /** Writes allocateDirect's buffer natively (see ndktest.cpp); reports what it saw. */
    static native String directBuffer(java.nio.ByteBuffer buffer, java.nio.ByteBuffer slice,
            java.nio.FloatBuffer floats, java.nio.ByteBuffer heap);

    /**
     * ByteBuffer.allocateDirect as on Android: direct and array-backed, the array holding what
     * native code wrote through GetDirectBufferAddress, the address kept across collections.
     */
    static String directBuffers() {
        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocateDirect(64);
        buffer.position(8);
        java.nio.ByteBuffer slice = buffer.slice();
        buffer.position(0);
        java.nio.FloatBuffer floats = buffer.duplicate()
                .order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
        java.nio.ByteBuffer heap = java.nio.ByteBuffer.wrap(new byte[4]);
        String first = directBuffer(buffer, slice, floats, heap);
        for (int i = 0; i < 3; i++) {
            byte[][] garbage = new byte[64][];
            for (int j = 0; j < garbage.length; j++) {
                garbage[j] = new byte[16 << 10];
            }
            System.gc();
        }
        String again = directBuffer(buffer, slice, floats, heap);
        byte[] array = buffer.array();
        int off = buffer.arrayOffset();
        return first + " | " + again + " | direct " + buffer.isDirect() + " " + slice.isDirect()
                + " " + floats.isDirect() + " " + buffer.asReadOnlyBuffer().isDirect()
                + " heap " + heap.isDirect() + " array " + buffer.hasArray() + " length "
                + array.length + " offset " + (off >= 0 && off < 8) + " bytes " + array[off]
                + array[off + 1] + array[off + 2] + array[off + 3] + " slice "
                + slice.get(0) + " " + array[off + 8] + " " + (slice.arrayOffset() - off)
                + " float " + floats.get(1) + " get " + buffer.get(2);
    }

    /**
     * For each of {@code buffers}: its GetDirectBufferAddress relative to {@code base}'s (or
     * null), GetDirectBufferCapacity, and isDirect() called through CallBooleanMethod with
     * Buffer's method id, CallBooleanMethodV and CallBooleanMethodA with its class's (t/f).
     * Bound by JNI_OnLoad's RegisterNatives (see ndktest.cpp).
     */
    static native String directProbe(java.nio.Buffer base, java.nio.Buffer[] buffers);

    /** NewDirectByteBuffer over 64 bytes of native memory. */
    static native java.nio.ByteBuffer newDirect();

    /** ns per isDirect() through JNI + GetDirectBufferAddress (as Conscrypt reads a buffer). */
    static native String directTiming(java.nio.ByteBuffer pinned, java.nio.ByteBuffer jdk);

    /**
     * What native code sees of direct buffers, as on ART (effectiveDirectAddress): every view
     * of allocateDirect's buffer (slices at their start, duplicates, read-only views, typed
     * views at the position they were made at) and of NewDirectByteBuffer's has an address and
     * a capacity in its own elements and is direct; a heap buffer has neither. Sizes include
     * Conscrypt's 16709-byte record buffer; probed on this thread and another, for a buffer
     * made on another.
     */
    static String directViews() throws InterruptedException {
        StringBuilder out = new StringBuilder();
        for (int size : new int[] {1, 64, 4096, 16709, 1 << 20}) {
            java.nio.ByteBuffer b = java.nio.ByteBuffer.allocateDirect(size);
            out.append(size).append(' ').append(directProbe(b, new java.nio.Buffer[] {b}))
                    .append(" | ");
        }
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocateDirect(16709);
        b.position(100).limit(1000);
        java.nio.ByteBuffer slice = b.slice();
        java.nio.ByteBuffer dup = b.duplicate();
        java.nio.ByteBuffer ro = b.asReadOnlyBuffer();
        java.nio.ByteBuffer roSlice = ro.slice();
        slice.position(10);
        java.nio.ByteBuffer inner = slice.slice();
        slice.position(0);
        b.position(8);
        java.nio.Buffer[] views = {b, slice, dup, ro, roSlice, inner, b.asCharBuffer(),
            b.asShortBuffer(), b.asIntBuffer(), b.asLongBuffer(), b.asFloatBuffer(),
            b.asDoubleBuffer(), ro.asIntBuffer(), java.nio.ByteBuffer.wrap(new byte[16])};
        b.clear();
        String here = directProbe(b, views);
        String[] there = new String[2];
        Thread t = new Thread(() -> {
            there[0] = directProbe(b, views);
            java.nio.ByteBuffer made = java.nio.ByteBuffer.allocateDirect(16709);
            made.position(5);
            there[1] = directProbe(made, new java.nio.Buffer[] {made, made.slice()});
        });
        t.start();
        t.join();
        java.nio.ByteBuffer nd = newDirect();
        nd.position(4);
        String nat = directProbe(nd, new java.nio.Buffer[] {nd, nd.slice(), nd.asReadOnlyBuffer(),
            nd.asIntBuffer()});
        return out + "views " + here + " | other thread " + (here.equals(there[0]) ? "same" : there[0])
                + " | made there " + there[1] + " | native " + nat;
    }

    /** AFontMatcher_match and ASystemFontIterator. */
    static native String fonts();

    /** pthread cleanup handlers, android_setsocknetwork, unsupported NDK APIs' failures. */
    static native String bionicExtras();

    /** sem_init/sem_post/sem_wait/sem_timedwait. */
    static native String sem();
    /** Prepares an ALooper with a pipe callback on the calling thread (no Java Looper yet). */
    static native void looperPrepare();
    /** Writes that pipe from a native thread and waits up to 5 s for the callback. */
    static native String looperPoke();

    /** An OpenSL ES buffer queue player (null audio sink in tests). */
    static native String sles();

    /** An OpenSL ES recorder (silence under "Allow privately"; fails when denied). */
    static native String slesRecord();

    /** An OpenMAX AL engine (OpenSL ES's, shared) with an output mix; no media player. */
    static native String omxal();

    /** AAudio outputs: a data callback stream and blocking writes (null audio sink in tests). */
    static native String aaudio();

    /** An AAudio input read with blocking reads (silence under "Allow privately"). */
    static native String aaudioRecord();

    /** ANativeWindow_lock/unlockAndPost filling the surface with {@code rgb}. */
    static native String window(Surface surface, int rgb);

    /** eglCreateWindowSurface on the surface's ANativeWindow, cleared to {@code rgb}. */
    static native String gl(Surface surface, int rgb);

    /** FileDescriptor.descriptor (ART's name) on this thread and an attached one. */
    static native String descriptor(FileDescriptor fd);
    /** A native thread with a 32 KiB stack attaches to the VM: 0, or the JNI error. */
    static native int smallStackAttach();

    /**
     * With {@code on}, points descriptor 2 at a pipe (as gomobile's runtime does) and logs
     * natively; without, points it back and returns what reached the pipe.
     */
    static native String stderrPipe(boolean on);

    /**
     * libgotls.so, a stand-in for a Go runtime: a pthread key's value found from the thread
     * pointer, as Go's inittls does, with 40 other keys taken first.
     */
    static native String goTls();

    /**
     * libunwindtest.so, which imports libc's unwinder: a backtrace through three of its
     * frames, and an exception raised with no handler, then deleted.
     */
    static native String unwind();

    /** Runs of libonloaddep.so's JNI_OnLoad (libonloadroot.so has no JNI_OnLoad of its own). */
    static native int onLoads();

    /** Whether native code's {@code dlopen} of {@code name} succeeds (ndktest.cpp). */
    static native boolean dlopenNative(String name);

    /** libdlopendep.so's, which libdlopenroot.so needs. */
    static native int dlopened();

    int pending = 2;

    /**
     * Runs libndkexec.so, a bionic executable in the native library directory, with
     * ProcessBuilder (the runtime starts it through droiduin exec-native). Its library comes
     * from the APK's assets into a folder named in LD_LIBRARY_PATH, as Seal unzips its tools'.
     */
    /**
     * A thread whose native code prepares an ALooper and which then runs a Java Looper (as
     * Lynx's message loop threads do): the looper's fd callback runs from Looper.loop.
     */
    static String adoptedLooper() {
        android.os.Looper[] looper = new android.os.Looper[1];
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        Thread t = new Thread(() -> {
            looperPrepare();
            android.os.Looper.prepare();
            looper[0] = android.os.Looper.myLooper();
            ready.countDown();
            android.os.Looper.loop();
        }, "adopted-looper");
        t.start();
        try {
            ready.await();
            String got = looperPoke();
            looper[0].quit();
            t.join();
            return got;
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    String process() {
        try {
            java.io.File dir = new java.io.File(getFilesDir(), "ldpath");
            dir.mkdirs();
            try (java.io.InputStream in = getAssets().open("libexecdep.so")) {
                java.nio.file.Files.copy(in, new java.io.File(dir, "libexecdep.so").toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            ProcessBuilder pb = new ProcessBuilder(
                    getApplicationInfo().nativeLibraryDir + "/libndkexec.so", "pb", "args");
            pb.environment().put("NDK_EXEC", "pb");
            pb.environment().put("LD_LIBRARY_PATH", dir.getPath());
            Process p = pb.redirectErrorStream(true).start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            for (int n; (n = p.getInputStream().read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            return out.toString().trim() + " status " + p.waitFor();
        } catch (IOException | InterruptedException e) {
            return e.toString();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Crashy running = Crashy.sRunning;
        if (running != null) {
            running.userLaunched();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (System.getProperty("ndk.crashy") != null) {
            Crashy running = Crashy.sRunning;
            if (running != null) {
                running.userLaunched();
                finish();
            } else {
                new Crashy(this).start();
            }
            return;
        }
        String exit = System.getProperty("ndk.exit");
        if ("crash".equals(exit) || "fault".equals(exit)) {
            crash("crash".equals(exit));
        }
        if (exit != null) {
            boolean term = exit.equals("term");
            atExit(term);
            if (term) {
                android.os.SystemClock.sleep(10000); // the JVM's signal thread ends the process
            }
            System.exit(3);
        }
        if (System.getProperty("ndk.native") != null || System.getProperty("ndk.vulkan") != null
                || System.getProperty("ndk.capture") != null) {
            startActivity(new Intent(this, System.getProperty("ndk.vulkan") != null
                    ? VulkanActivity.class : System.getProperty("ndk.capture") != null
                    ? CaptureActivity.class : android.app.NativeActivity.class));
            finish();
            return;
        }
        if (System.getProperty("ndk.record") != null) {
            Log.d(TAG, "sles record " + slesRecord());
            Log.d(TAG, "aaudio " + aaudioRecord());
            finish();
            return;
        }
        Log.d(TAG, "hello " + hello("java"));
        Log.d(TAG, "twice " + twice(21) + " " + twice("abc"));
        Log.d(TAG, "add " + add(40, 2));
        Log.d(TAG, "libc " + libc());
        Log.d(TAG, "trap " + trapHook());
        try {
            Log.d(TAG, "jit traps " + JitTraps.run());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        Log.d(TAG, "asset " + asset(getAssets(), "greeting.txt") + " missing="
                + asset(getAssets(), "nope.txt"));
        Bitmap b = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888);
        b.eraseColor(0xff336699);
        String got = bitmap(b);
        Log.d(TAG, "bitmap " + got + " java " + Integer.toHexString(b.getPixel(0, 0)) + " "
                + Integer.toHexString(b.getPixel(1079, 1919)));
        HardwareBuffer hb = HardwareBuffer.create(4, 2, HardwareBuffer.RGBA_8888, 1,
                HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE | HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
                        | HardwareBuffer.USAGE_CPU_WRITE_OFTEN);
        String hbGot = hardwareBuffer(hb);
        Bitmap wrapped = Bitmap.wrapHardwareBuffer(hb, null);
        hb.close();
        HardwareBuffer yuv = yuvBuffer();
        String yuvDesc = yuv == null ? null
                : yuv.getWidth() + "x" + yuv.getHeight() + "/" + yuv.getFormat();
        Log.d(TAG, "hardwareBuffer " + hbGot + " wrap "
                // HARDWARE (as AOSP): pixels are read through a software copy.
                + Integer.toHexString(wrapped.copy(Bitmap.Config.ARGB_8888, false).getPixel(0, 0))
                + " config=" + wrapped.getConfig() + " mutable=" + wrapped.isMutable()
                + " closed=" + hb.isClosed() + " yuv=" + yuvDesc
                + " depth=" + HardwareBuffer.isSupported(4, 4, HardwareBuffer.D_16, 1,
                        HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE));
        Log.d(TAG, "hardwareBufferGl " + hardwareBufferGl());
        SurfaceTexture st = new SurfaceTexture(false);
        st.setDefaultBufferSize(64, 32);
        Log.d(TAG, "surfaceTexture " + surfaceTexture(st));
        st.release();
        Log.d(TAG, "tls " + tls());
        Log.d(TAG, "net " + net());
        Log.d(TAG, "regex " + regex());
        Log.d(TAG, "sem " + sem());
        Log.d(TAG, "adopted looper " + adoptedLooper());
        Log.d(TAG, "media " + media());
        Log.d(TAG, "media async " + mediaAsync());
        Surface readerSurface = readerSurface();
        try {
            decodeInto(readerSurface);
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
        readerSurface.release();
        Log.d(TAG, "image reader " + readerImages());
        Log.d(TAG, "fonts " + fonts());
        Bitmap halves = Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888);
        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 2; y++) {
                halves.setPixel(x, y, x < 2 ? 0xff112233 : 0xff445566);
            }
        }
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        halves.compress(Bitmap.CompressFormat.PNG, 100, png);
        java.nio.ByteBuffer image = java.nio.ByteBuffer.allocateDirect(png.size());
        image.put(png.toByteArray());
        Log.d(TAG, "image decoder " + imageDecoder(image, png.size()));
        Log.d(TAG, "direct buffer " + directBuffers());
        try {
            Log.d(TAG, "direct views " + directViews());
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        Log.d(TAG, "direct timing " + directTiming(java.nio.ByteBuffer.allocateDirect(16709),
                newDirect()));
        Log.d(TAG, "strings " + strings("a\uD83D\uDE00\u00e9\u0000\uD83Dz")
                .replace("\uD83D\uDE00", "U+1F600"));
        Log.d(TAG, "bionic " + bionicExtras());
        Log.d(TAG, "critical " + Critical.mix(1, 2, 3, 4.0, 5, 6, 7));
        Log.d(TAG, "sles " + sles());
        Log.d(TAG, "sles record " + slesRecord());
        Log.d(TAG, "omxal " + omxal());
        Log.d(TAG, "aaudio " + aaudio());
        Log.d(TAG, "aaudio " + aaudioRecord());
        try (FileInputStream in = new FileInputStream(getPackageCodePath())) {
            Log.d(TAG, "descriptor " + descriptor(in.getFD()));
        } catch (IOException e) {
            Log.d(TAG, "descriptor " + e);
        }
        Log.d(TAG, "small stack attach " + smallStackAttach());
        stderrPipe(true);
        Log.d(TAG, "java log while stderr is a pipe");
        Log.d(TAG, "stderr pipe got [" + stderrPipe(false) + "]");
        System.loadLibrary("gotls");
        Log.d(TAG, "go tls " + goTls());
        System.loadLibrary("unwindtest");
        Log.d(TAG, "unwind " + unwind());
        System.loadLibrary("onloadroot");
        int first = onLoads();
        System.loadLibrary("onloadroot");
        int again = onLoads();
        System.loadLibrary("onloaddep");
        int dep = onLoads();
        System.loadLibrary("onloaddep");
        Log.d(TAG, "dependency JNI_OnLoad " + first + " " + again + " " + dep + " " + onLoads());
        boolean opened = dlopenNative("libdlopenroot.so");
        String before;
        try {
            before = "bound " + dlopened();
        } catch (UnsatisfiedLinkError e) {
            before = "unbound";
        }
        System.loadLibrary("dlopendep");
        Log.d(TAG, "dlopened first " + opened + " " + before + " then " + dlopened());
        try {
            System.loadLibrary("doesnotexist");
        } catch (UnsatisfiedLinkError e) {
            Log.d(TAG, "missing " + e.getMessage().endsWith("couldn't find \"libdoesnotexist.so\""));
        }
        Log.d(TAG, "process " + process());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xfffafafa);
        final SurfaceView cpu = new SurfaceView(this);
        cpu.getHolder().addCallback(new Callback() {
            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                if (!once()) {
                    return;
                }
                Log.d(TAG, "window " + window(holder.getSurface(), PINK) + " center "
                        + probe(cpu));
                done();
            }
        });
        root.addView(cpu, params());
        SurfaceView glView = new SurfaceView(this);
        glView.getHolder().addCallback(new Callback() {
            @Override
            public void surfaceChanged(final SurfaceHolder holder, int f, int w, int h) {
                if (!once()) {
                    return;
                }
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        Log.d(TAG, "gl " + gl(holder.getSurface(), GREEN));
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                done();
                            }
                        });
                    }
                }, "ndk-gl").start();
            }
        });
        root.addView(glView, params());
        setContentView(root);
    }

    static LinearLayout.LayoutParams params() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(300, 200);
        p.setMargins(20, 20, 0, 0);
        return p;
    }

    void done() {
        if (--pending == 0 && System.getProperty("ndk.live") == null) {
            finish();
        }
    }

    /** The center pixel of the SurfaceView's last software frame, as #rrggbb. */
    static String probe(SurfaceView view) {
        try {
            int argb = (Integer) SurfaceView.class.getMethod("probeCenterPixel").invoke(view);
            return String.format("#%06x", argb & 0xffffff);
        } catch (ReflectiveOperationException e) {
            return "unavailable";
        }
    }

    /** Runs the check on the first surfaceChanged only. */
    abstract static class Callback implements SurfaceHolder.Callback {
        boolean ran;

        boolean once() {
            boolean first = !ran;
            ran = true;
            return first;
        }

        @Override
        public void surfaceCreated(SurfaceHolder holder) {
        }

        @Override
        public void surfaceDestroyed(SurfaceHolder holder) {
        }
    }
}
