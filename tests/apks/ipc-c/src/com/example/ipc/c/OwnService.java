package com.example.ipc.c;

import android.app.Service;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.util.Log;

/**
 * In a process of its own (:own): its binder answers with that process's name and pid, and
 * with what ipc-c's FilesProvider, in the main process, gives this process.
 */
public class OwnService extends Service {
    @Override
    public void onCreate() {
        Log.d(EchoService.TAG, "OwnService onCreate " + Process.myProcessName());
    }

    @Override
    public IBinder onBind(Intent intent) {
        return new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                String name = null;
                Cursor c = getContentResolver().query(
                        Uri.parse("content://com.example.ipc.c.files/from-own"), null, null,
                        null, null);
                if (c != null && c.moveToFirst()) {
                    name = c.getString(0);
                    c.close();
                }
                reply.writeString(Process.myProcessName() + " " + Process.myPid() + " " + name);
                return true;
            }
        };
    }
}
