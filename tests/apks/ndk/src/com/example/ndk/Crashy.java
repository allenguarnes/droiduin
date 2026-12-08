package com.example.ndk;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Under -Dndk.crashy=1 (MainActivity), on a thread of its own: binds CrashyService
 * (BIND_AUTO_CREATE) and has it crash twice. The first crash fails the call with a
 * DeadObjectException and disconnects the binding, which droiduin-system restarts; the second,
 * right after, makes :crashy a bad process: the binding dies and is not restarted, and a
 * broadcast to its manifest receiver does not start it. Then it waits for the user to launch
 * the app again ({@link #userLaunched}), binds anew (a start on request, which makes the
 * process good again), pings it, sends the broadcast again, which now reaches the receiver,
 * and asks the service to crash once this process is gone (then has it collect garbage, after
 * which that must still hold); it unbinds and finishes the
 * activity. Each step is logged as {@code D/Ndk: crashy <step>}.
 */
final class Crashy implements ServiceConnection {
    private static final String ACTION = "com.example.ndk.CRASHY";
    static volatile Crashy sRunning;

    private final Activity mActivity;
    private final LinkedBlockingQueue<Object> mEvents = new LinkedBlockingQueue<>();
    private final CountDownLatch mLaunched = new CountDownLatch(1);

    Crashy(Activity activity) {
        mActivity = activity;
    }

    void start() {
        sRunning = this;
        new Thread(this::run, "Crashy").start();
    }

    /** The user launched the app again. */
    void userLaunched() {
        mLaunched.countDown();
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        mEvents.add(service);
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        mEvents.add("disconnected");
    }

    @Override
    public void onBindingDied(ComponentName name) {
        mEvents.add("binding died");
    }

    @Override
    public void onNullBinding(ComponentName name) {
        mEvents.add("null binding");
    }

    private static void log(String step) {
        Log.d(MainActivity.TAG, "crashy " + step);
    }

    private Object next() throws InterruptedException {
        Object e = mEvents.poll(60, TimeUnit.SECONDS);
        if (e == null) {
            throw new IllegalStateException("no callback within 60 s");
        }
        return e;
    }

    private IBinder connected() throws InterruptedException {
        Object e = next();
        log(e instanceof IBinder ? "connected" : String.valueOf(e));
        if (!(e instanceof IBinder)) {
            throw new IllegalStateException("not connected");
        }
        return (IBinder) e;
    }

    private void await() throws InterruptedException {
        log(String.valueOf(next()));
    }

    private static String call(IBinder b, int code, Parcel data, int flags) {
        Parcel reply = Parcel.obtain();
        try {
            b.transact(code, data, reply, flags);
            return code == CrashyService.PING ? "answered " + reply.readInt() : "returned";
        } catch (RemoteException e) {
            return e.getClass().getSimpleName();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void broadcast() {
        mActivity.sendBroadcast(new Intent(ACTION).setPackage(mActivity.getPackageName()));
    }

    private void run() {
        Intent service = new Intent(mActivity, CrashyService.class);
        try {
            mActivity.bindService(service, this, Context.BIND_AUTO_CREATE);
            IBinder b = connected();
            log("ping " + call(b, CrashyService.PING, Parcel.obtain(), 0));
            log("crash " + call(b, CrashyService.CRASH, Parcel.obtain(), 0));
            await();
            b = connected();
            log("crash " + call(b, CrashyService.CRASH, Parcel.obtain(), 0));
            await();
            await();
            broadcast();
            log("waiting for the user");
            if (!mLaunched.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("no launch within 60 s");
            }
            log("launched");
            mActivity.unbindService(this);
            mActivity.bindService(service, this, Context.BIND_AUTO_CREATE);
            b = connected();
            log("ping " + call(b, CrashyService.PING, Parcel.obtain(), 0));
            broadcast();
            Parcel data = Parcel.obtain();
            data.writeStrongBinder(new Binder());
            log("crash when gone " + call(b, CrashyService.CRASH_WHEN_GONE, data, 0));
            call(b, CrashyService.GC, Parcel.obtain(), 0);
            mActivity.unbindService(this);
        } catch (Exception e) {
            log("failed: " + e);
        }
        mActivity.runOnUiThread(mActivity::finish);
    }
}
