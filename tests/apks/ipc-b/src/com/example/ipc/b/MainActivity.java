package com.example.ipc.b;

import android.app.Activity;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import com.example.ipc.ICallback;
import com.example.ipc.IIpc;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * Registers IIpc with droiduin-system as "com.example.ipc.b/ipc" (ServiceManager, by
 * reflection as apps reach it) and a runtime receiver of "com.example.ipc.b.HELLO" for other
 * apps, says "ready", and serves until ipc-a calls die().
 */
public class MainActivity extends Activity {
    private static final String TAG = "IpcB";

    private final List<Integer> mPosts = new ArrayList<>();
    private final List<WeakReference<IBinder>> mTokens = new ArrayList<>();
    private final Binder mSameToken = new Binder();
    private IBinder mHeld;

    private final IIpc.Stub mService = new IIpc.Stub() {
        @Override
        public int add(int a, int b) {
            return a + b;
        }

        @Override
        public void post(int n) {
            synchronized (mPosts) {
                mPosts.add(n);
                mPosts.notifyAll();
            }
        }

        @Override
        public String posted(int expect) {
            long end = System.currentTimeMillis() + 10_000;
            synchronized (mPosts) {
                while (mPosts.size() < expect && System.currentTimeMillis() < end) {
                    try {
                        mPosts.wait(100);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
                boolean inOrder = true;
                for (int i = 0; i < mPosts.size(); i++) {
                    inOrder &= mPosts.get(i) == i + 1;
                }
                return (inOrder ? "in order" : "out of order " + mPosts) + " " + mPosts.size();
            }
        }

        @Override
        public int callerUid() {
            return Binder.getCallingUid();
        }

        @Override
        public String callerPackage() {
            // As microG's PackageUtils: the caller's pid among this app's own processes
            // first (a caller's pid must never be this process's own), then its uid.
            int pid = Binder.getCallingPid();
            android.app.ActivityManager am =
                    (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            for (android.app.ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses()) {
                if (p.pid == pid && p.pkgList.length == 1) {
                    return p.pkgList[0];
                }
            }
            String[] names = getPackageManager().getPackagesForUid(Binder.getCallingUid());
            return names != null ? names[0] : null;
        }

        @Override
        public int myUid() {
            return Process.myUid();
        }

        @Override
        public int recurse(ICallback cb, int depth) throws RemoteException {
            return cb.call(depth) + 1;
        }

        @Override
        public String readFd(ParcelFileDescriptor fd) {
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[256];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                }
                return out.toString("UTF-8");
            } catch (Exception e) {
                return "error " + e;
            }
        }

        @Override
        public ParcelFileDescriptor pipeWith(String content) {
            try {
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                    out.write(content.getBytes("UTF-8"));
                }
                return pipe[0];
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public IBinder newToken() {
            Binder token = new Binder();
            synchronized (mTokens) {
                mTokens.add(new WeakReference<IBinder>(token));
            }
            return token;
        }

        @Override
        public IBinder sameToken() {
            return mSameToken;
        }

        @Override
        public int liveTokens() {
            Runtime.getRuntime().gc();
            int live = 0;
            synchronized (mTokens) {
                for (WeakReference<IBinder> t : mTokens) {
                    live += t.get() != null ? 1 : 0;
                }
            }
            return live;
        }

        @Override
        public byte[] echo(byte[] data) {
            return data;
        }

        @Override
        public void hold(IBinder b) {
            mHeld = b;
        }

        @Override
        public boolean same(IBinder b) {
            return b == mHeld;
        }

        @Override
        public void die() {
            Log.d(TAG, "dying");
            Runtime.getRuntime().halt(0);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            Class.forName("android.os.ServiceManager")
                    .getMethod("addService", String.class, IBinder.class)
                    .invoke(null, "ipc", mService);
            registerReceiver(new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context context,
                        android.content.Intent intent) {
                    Log.d(TAG, "hello " + intent.getStringExtra("n"));
                }
            }, new android.content.IntentFilter("com.example.ipc.b.HELLO"),
                    android.content.Context.RECEIVER_EXPORTED);
            Log.d(TAG, "ready uid in app range "
                    + (Process.myUid() > 10000 && Process.myUid() <= 19999) + " permissions "
                    + checkSelfPermission("com.example.ipc.c.WRITE_NOTES") + ","
                    + checkSelfPermission("android.permission.INSTALL_PACKAGES"));
        } catch (ReflectiveOperationException e) {
            Log.e(TAG, "no ServiceManager.addService", e);
            finish();
        }
    }
}
