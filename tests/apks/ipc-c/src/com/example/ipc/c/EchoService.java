package com.example.ipc.c;

import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

/**
 * Bound and started by ipc-a. Its binder: {@link #ECHO} answers the string and the caller's
 * uid; {@link #GRANT} grants the caller's package read access to a URI of the files
 * provider; {@link #SEND_PI} answers a PendingIntent's creator, then sends it.
 */
public class EchoService extends Service {
    static final String TAG = "IpcC";
    static final int ECHO = 1;
    static final int GRANT = 2;
    static final int SEND_PI = 3;

    private final Binder mBinder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            switch (code) {
                case ECHO:
                    reply.writeString("echo:" + data.readString() + ":" + Binder.getCallingUid());
                    return true;
                case GRANT: {
                    String pkg = data.readString();
                    Uri uri = Uri.parse(data.readString());
                    grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    reply.writeInt(1);
                    return true;
                }
                case SEND_PI: {
                    PendingIntent pi = PendingIntent.readPendingIntentOrNullFromParcel(data);
                    reply.writeString(pi.getCreatorPackage());
                    reply.writeInt(pi.getCreatorUid());
                    try {
                        pi.send();
                        reply.writeInt(1);
                    } catch (PendingIntent.CanceledException e) {
                        reply.writeInt(0);
                    }
                    return true;
                }
                default:
                    return false;
            }
        }
    };

    @Override
    public void onCreate() {
        Log.d(TAG, "EchoService onCreate");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d(TAG, "EchoService onStartCommand " + intent.getStringExtra("n"));
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        Log.d(TAG, "EchoService onBind " + intent.getAction());
        return mBinder;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        Log.d(TAG, "EchoService onUnbind");
        return false;
    }

    @Override
    public void onDestroy() {
        Log.d(TAG, "EchoService onDestroy");
    }
}
