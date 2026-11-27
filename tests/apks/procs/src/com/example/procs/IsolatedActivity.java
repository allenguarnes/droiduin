package com.example.procs;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.Executor;

/**
 * Binds IsolatedService three times: with bindService (its plain instance) and with
 * bindIsolatedService as instances "a" and "b". Each answers with its uid (isolated, its own),
 * the caller's uid, what it read of a file in the app's data dir and one in its shared
 * storage, and whether it sees other processes; its callback sees the isolated uid as the
 * calling uid. Then unbinds them all, waits
 * for their processes to end, and finishes.
 */
public class IsolatedActivity extends Activity {
    private final ArrayList<ServiceConnection> mConnections = new ArrayList<>();
    private final ArrayList<Integer> mUids = new ArrayList<>();
    private String[] mPaths;
    private Handler mHandler;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        mHandler = new Handler();
        File data = new File(getFilesDir(), "secret");
        File storage = new File(Environment.getExternalStorageDirectory(), "secret.txt");
        write(data, "data-secret");
        write(storage, "storage-secret");
        mPaths = new String[] {data.getPath(), storage.getPath()};
        try {
            bindIsolatedService(new Intent(this, WorkerService.class), BIND_AUTO_CREATE, "x",
                    getMainExecutor(), new Connection("worker"));
        } catch (IllegalArgumentException e) {
            ProcsApp.log("instance of a non-isolated service refused");
        }
        Executor main = getMainExecutor();
        bind("plain", null, main);
        bind("a", "a", main);
        bind("b", "b", main);
    }

    private void bind(String label, String instance, Executor executor) {
        Connection c = new Connection(label);
        mConnections.add(c);
        Intent intent = new Intent(this, IsolatedService.class);
        boolean bound = instance == null ? bindService(intent, c, BIND_AUTO_CREATE)
                : bindIsolatedService(intent, BIND_AUTO_CREATE, instance, executor, c);
        ProcsApp.log("isolated " + label + " bind=" + bound);
    }

    private final class Connection implements ServiceConnection {
        final String mLabel;

        Connection(String label) {
            mLabel = label;
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            final int[] seen = {-1};
            Binder callback = new Binder() {
                @Override
                protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                    seen[0] = Binder.getCallingUid();
                    return true;
                }
            };
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeStrongBinder(callback);
                data.writeInt(mPaths.length);
                for (String p : mPaths) {
                    data.writeString(p);
                }
                service.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0);
                int uid = reply.readInt();
                boolean isolated = reply.readInt() == 1;
                int caller = reply.readInt();
                String reads = reply.readString();
                String process = reply.readString();
                boolean others = reply.readInt() == 1;
                ProcsApp.log("isolated " + mLabel + " uid=" + Process.isIsolatedUid(uid)
                        + " isIsolated=" + isolated + " callback=" + (seen[0] == uid)
                        + " caller=" + (caller == Process.myUid()) + " read=" + reads
                        + " others=" + others + " process=" + process);
                mUids.add(uid);
            } catch (RemoteException e) {
                ProcsApp.log("isolated " + mLabel + " call failed: " + e);
            }
            if (mUids.size() == 3) {
                ProcsApp.log("isolated uids distinct="
                        + (mUids.stream().distinct().count() == 3));
                for (ServiceConnection c : mConnections) {
                    unbindService(c);
                }
                // Long enough for the isolated processes to end (they go once unbound).
                mHandler.postDelayed(() -> {
                    ProcsApp.log("isolated done");
                    finish();
                }, 3000);
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            ProcsApp.log("isolated " + mLabel + " disconnected");
        }
    }

    private static void write(File f, String text) {
        f.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
