package com.example.ndk;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

/**
 * A service in a process of its own (:crashy) whose native code crashes on request, as Google
 * Play services' DroidGuard may in its :unstable process. Its binder answers PING with 42;
 * CRASH writes through a null pointer in libndktest.so (ndk_fault: SIGSEGV, which the JVM
 * reports and dies of); CRASH_WHEN_GONE does that once the binder in its parcel (its caller's)
 * has died.
 */
public class CrashyService extends Service {
    static final int CRASH = IBinder.FIRST_CALL_TRANSACTION;
    static final int PING = IBinder.FIRST_CALL_TRANSACTION + 1;
    static final int CRASH_WHEN_GONE = IBinder.FIRST_CALL_TRANSACTION + 2;

    private final Binder mBinder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            switch (code) {
                case CRASH:
                    MainActivity.crash(false);
                    return true;
                case PING:
                    reply.writeInt(42);
                    return true;
                case CRASH_WHEN_GONE:
                    data.readStrongBinder().linkToDeath(() -> MainActivity.crash(false), 0);
                    return true;
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }
    };

    @Override
    public void onCreate() {
        Log.d(MainActivity.TAG, "crashy service created in " + Process.myProcessName());
    }

    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }
}
