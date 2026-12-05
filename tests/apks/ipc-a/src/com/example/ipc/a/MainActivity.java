package com.example.ipc.a;

import android.app.Activity;
import android.app.AppOpsManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.DeadObjectException;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.os.TransactionTooLargeException;
import android.util.Log;

import com.example.ipc.ICallback;
import com.example.ipc.IIpc;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Calls ipc-b's IIpc across apps (tests/framework/ipc.sh) on a background thread, logs one
 * "D/IpcA:" line per check, then finishes. With the extra {@code die=false} it leaves B
 * running.
 */
public class MainActivity extends Activity {
    private static final String TAG = "IpcA";
    private static final String NAME = "com.example.ipc.b/ipc";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final boolean die = !"false".equals(getIntent().getStringExtra("die"));
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    checks(die);
                } catch (Throwable t) {
                    Log.e(TAG, "failed", t);
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        finish();
                    }
                });
            }
        }, "ipc-checks").start();
    }

    private static void log(String s) {
        Log.d(TAG, s);
    }

    private static Method serviceManager(String name, Class<?>... types) throws Exception {
        return Class.forName("android.os.ServiceManager").getMethod(name, types);
    }

    private static int brokerNodes() throws Exception {
        return ((int[]) serviceManager("systemStats").invoke(null))[1];
    }

    /**
     * Takes {@code n} new tokens from B: the broker's node count while they are held. In a
     * method of its own, so no stale register of the caller's frame keeps one reachable.
     */
    private static int takeTokens(IIpc ipc, int n) throws Exception {
        List<IBinder> tokens = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            tokens.add(ipc.newToken());
        }
        return brokerNodes();
    }

    private void checks(boolean die) throws Exception {
        Method get = serviceManager("getService", String.class);
        IBinder b = null;
        for (int i = 0; i < 300 && b == null; i++) {
            b = (IBinder) get.invoke(null, NAME);
            if (b == null) {
                Thread.sleep(100);
            }
        }
        log("found " + (b != null) + " local " + (b != null && b.queryLocalInterface(IIpc.DESCRIPTOR) != null));
        final IIpc ipc = IIpc.Stub.asInterface(b);
        log("descriptor " + b.getInterfaceDescriptor() + " ping " + b.pingBinder());
        log("add " + ipc.add(2, 3));

        // Identity: B sees A's own uid, stamped by the broker.
        int me = Process.myUid();
        int bUid = ipc.myUid();
        log("uid caller is mine " + (ipc.callerUid() == me) + ", distinct from b "
                + (bUid != me) + ", app range " + (me > 10000 && me <= 19999));
        log("caller package " + ipc.callerPackage());
        log("b uid names " + getPackageManager().getNameForUid(bUid) + " "
                + (getPackageManager().getPackageUid("com.example.ipc.b", 0) == bUid));
        // Install-time permissions: A's own check, and B's uid as droiduin-system decides.
        String write = "com.example.ipc.c.WRITE_NOTES";
        String install = "android.permission.INSTALL_PACKAGES";
        log("permissions " + checkSelfPermission(write) + "," + checkSelfPermission(install)
                + " b " + checkPermission(write, 0, bUid) + "," + checkPermission(install, 0, bUid));
        // Runtime permissions of B's (Allow privately, Allow, Don't allow), by uid and by
        // package name as microG checks its clients: what B's own checks would say.
        String[] runtime = {"android.permission.ACCESS_FINE_LOCATION",
                "android.permission.CAMERA", "android.permission.RECORD_AUDIO"};
        StringBuilder byUid = new StringBuilder();
        StringBuilder byName = new StringBuilder();
        for (String p : runtime) {
            byUid.append(' ').append(checkPermission(p, 0, bUid));
            byName.append(' ').append(getPackageManager().checkPermission(p, "com.example.ipc.b"));
        }
        log("b runtime uid" + byUid + " name" + byName + " unknown "
                + getPackageManager().checkPermission(runtime[0], "com.example.none"));
        // B's app ops, as an app passing data on checks its clients before each delivery
        // (microG its location clients): A holds location with Allow, so B (Allow privately)
        // gets none of it, its own switch op (monitoring) included; B's camera (Allow) is
        // allowed, its microphone (Don't allow) not, and another package for B's uid nothing.
        AppOpsManager ops = getSystemService(AppOpsManager.class);
        String bPkg = "com.example.ipc.b";
        log("b ops location "
                + ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, bUid, bPkg)
                + " monitor " + ops.noteOpNoThrow(AppOpsManager.OPSTR_MONITOR_LOCATION, bUid,
                        bPkg, null, null)
                + " camera " + ops.noteOpNoThrow(AppOpsManager.OPSTR_CAMERA, bUid, bPkg, null,
                        null)
                + " microphone " + ops.checkOpNoThrow(AppOpsManager.OPSTR_RECORD_AUDIO, bUid,
                        bPkg)
                + " wrong package " + ops.checkOpNoThrow(AppOpsManager.OPSTR_CAMERA, bUid,
                        "com.example.ipc.c"));
        // A can't register under B's name: names are <own package>/<name>.
        serviceManager("addService", String.class, IBinder.class).invoke(null, NAME, new Binder());
        log("squat refused " + (IIpc.Stub.asInterface((IBinder) get.invoke(null, NAME)).myUid() == bUid));

        // One-way calls arrive in order.
        for (int i = 1; i <= 50; i++) {
            ipc.post(i);
        }
        log("posted " + ipc.posted(50));

        // Nested calls: B calls back while this thread waits; the callback runs here.
        final Thread caller = Thread.currentThread();
        final ReentrantLock lock = new ReentrantLock();
        final int[] elsewhere = {0};
        ICallback cb = new ICallback.Stub() {
            @Override
            public int call(int depth) throws RemoteException {
                if (Thread.currentThread() != caller || !lock.isHeldByCurrentThread()) {
                    elsewhere[0]++;
                }
                return depth <= 1 ? 1 : ipc.recurse(this, depth - 1) + 1;
            }
        };
        lock.lock();
        try {
            log("nested " + ipc.recurse(cb, 3) + " on the waiting thread " + (elsewhere[0] == 0));
        } finally {
            lock.unlock();
        }

        // Descriptors both ways.
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
            out.write("hello pipe".getBytes("UTF-8"));
        }
        log("readFd " + ipc.readFd(pipe[0]));
        pipe[0].close();
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ipc.pipeWith("from b"))) {
            ByteArrayOutputStream got = new ByteArrayOutputStream();
            byte[] buf = new byte[64];
            for (int n; (n = in.read(buf)) > 0; ) {
                got.write(buf, 0, n);
            }
            log("pipeWith " + got.toString("UTF-8"));
        }

        // Object identity: an own binder sent back is itself.
        Binder mine = new Binder();
        ipc.hold(mine);
        log("b keeps one proxy " + ipc.same(mine));

        // References: released proxies free the broker's nodes and B's binders.
        int before = brokerNodes();
        log("tokens add nodes " + (takeTokens(ipc, 20) - before));
        boolean freed = false;
        for (int i = 0; i < 50 && !freed; i++) {
            Runtime.getRuntime().gc();
            Thread.sleep(100);
            freed = brokerNodes() == before;
        }
        log("tokens released " + freed);
        int live = -1;
        for (int i = 0; i < 50 && live != 0; i++) {
            live = ipc.liveTokens();
            Thread.sleep(100);
        }
        log("b let them go " + (live == 0));
        log("one proxy here " + (ipc.sameToken() == ipc.sameToken()));

        // Parcels up to 1 MB pass; larger ones fail.
        byte[] big = new byte[500_000];
        for (int i = 0; i < big.length; i++) {
            big[i] = (byte) (i * 31);
        }
        log("echo 500000 " + Arrays.equals(big, ipc.echo(big)));
        try {
            ipc.echo(new byte[2_000_000]);
            log("echo 2000000 passed");
        } catch (TransactionTooLargeException e) {
            log("echo 2000000 too large");
        }
        log("still working " + ipc.add(1, 1));
        // Reported, not checked: the round trip of a small call, warmed up.
        for (int i = 0; i < 2000; i++) {
            ipc.add(i, 1);
        }
        long t0 = System.nanoTime();
        for (int i = 0; i < 2000; i++) {
            ipc.add(i, 1);
        }
        Log.i(TAG, "latency " + (System.nanoTime() - t0) / 2000 / 1000 + " us per call");
        if (!die) {
            return;
        }

        // Death: B exits, the link fires, calls fail.
        final CountDownLatch died = new CountDownLatch(1);
        b.linkToDeath(new IBinder.DeathRecipient() {
            @Override
            public void binderDied() {
                died.countDown();
            }
        }, 0);
        ipc.die();
        log("death notice " + died.await(20, TimeUnit.SECONDS) + " alive " + b.isBinderAlive());
        try {
            ipc.add(1, 1);
            log("dead call passed");
        } catch (DeadObjectException e) {
            log("dead call DeadObjectException");
        }
        log("broker " + ((int[]) serviceManager("systemStats").invoke(null))[5]);
    }
}
