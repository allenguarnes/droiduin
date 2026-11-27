package com.example.procs;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/**
 * An android:isolatedProcess service. Its binder takes a callback binder and paths of the app's
 * files, and answers with its uid, whether it is isolated, the caller's uid, what reading each
 * path gives, its process name and whether it sees other processes; it calls the callback
 * first, which sees the isolated uid.
 */
public class IsolatedService extends Service {
    @Override
    public void onCreate() {
        ProcsApp.log("IsolatedService onCreate isolated=" + Process.isIsolated());
    }

    @Override
    public void onDestroy() {
        ProcsApp.log("IsolatedService onDestroy");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                int caller = Binder.getCallingUid();
                IBinder callback = data.readStrongBinder();
                Parcel ping = Parcel.obtain();
                Parcel pong = Parcel.obtain();
                callback.transact(IBinder.FIRST_CALL_TRANSACTION, ping, pong, 0);
                ping.recycle();
                pong.recycle();
                reply.writeInt(Process.myUid());
                reply.writeInt(Process.isIsolated() ? 1 : 0);
                reply.writeInt(caller);
                StringBuilder reads = new StringBuilder();
                for (int n = data.readInt(); n > 0; n--) {
                    reads.append(reads.length() == 0 ? "" : ",").append(read(data.readString()));
                }
                reply.writeString(reads.toString());
                reply.writeString(Process.myProcessName());
                reply.writeInt(seesOthers() ? 1 : 0);
                return true;
            }
        };
    }

    /** Whether /proc shows processes other than this one. */
    private static boolean seesOthers() {
        File[] entries = new File("/proc").listFiles();
        int self = Process.myPid();
        for (File f : entries == null ? new File[0] : entries) {
            String name = f.getName();
            if (name.matches("[0-9]+") && Integer.parseInt(name) != self) {
                return true;
            }
        }
        return false;
    }

    /** What reading {@code path} gives: its first line, or "missing" when it can't be read. */
    private static String read(String path) {
        try (FileInputStream in = new FileInputStream(new File(path))) {
            byte[] b = new byte[64];
            int n = in.read(b);
            return n <= 0 ? "empty" : new String(b, 0, n).trim();
        } catch (IOException e) {
            return "missing";
        }
    }
}
