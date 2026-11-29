package com.example.ipc.c;

import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

/**
 * Bound and started by ipc-a. Its binder: {@link #ECHO} answers the string and the caller's
 * uid; {@link #GRANT} grants the caller's package read access to a URI of the files
 * provider and {@link #REVOKE} revokes one package's; {@link #SEND_PI} answers a
 * PendingIntent's creator, then sends it; {@link #HOLD} keeps a PendingIntent under a name
 * and {@link #FIRE} sends them all (ipc-b asks, once ipc-a is gone), answering a summary
 * line; {@link #KILL} kills this process (for a service restart); {@link #LINGER} starts
 * {@link LingerService} in the given mode; {@link #MESSENGER} answers a Messenger;
 * {@link #ONEWAY_REPLY}, a one-way call, writes its reply, then messages the Messenger sent;
 * {@link #RESULT_PI} answers an activity PendingIntent for {@link ResultActivity}.
 */
public class EchoService extends Service {
    static final String TAG = "IpcC";
    static final int ECHO = 1;
    static final int GRANT = 2;
    static final int SEND_PI = 3;
    static final int REVOKE = 4;
    static final int HOLD = 5;
    static final int KILL = 6;
    static final int FIRE = 7;
    static final int LINGER = 8;
    static final int MESSENGER = 9;
    static final int ONEWAY_REPLY = 10;
    static final int START_ACTIVITIES = 11;
    static final int RESULT_PI = 12;
    private static final java.util.HashMap<String, PendingIntent> sHeld =
            new java.util.HashMap<>();

    /** Answers a Message on its replyTo: what 2, arg1 kept, arg2 the sender's uid, an echo. */
    private final Messenger mMessenger = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(Message msg) {
            Message answer = Message.obtain(null, 2, msg.arg1, msg.sendingUid);
            Bundle echo = new Bundle();
            echo.putString("echo", "echo:" + msg.getData().getString("q"));
            answer.setData(echo);
            try {
                msg.replyTo.send(answer);
            } catch (RemoteException e) {
                Log.w(TAG, "answer not sent", e);
            }
        }
    });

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
                case REVOKE: {
                    String pkg = data.readString();
                    revokeUriPermission(pkg, Uri.parse(data.readString()),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    reply.writeInt(1);
                    return true;
                }
                case HOLD: {
                    String name = data.readString();
                    synchronized (sHeld) {
                        sHeld.put(name, PendingIntent.readPendingIntentOrNullFromParcel(data));
                    }
                    reply.writeInt(1);
                    return true;
                }
                case KILL:
                    Log.d(TAG, "killed");
                    android.os.Process.killProcess(android.os.Process.myPid());
                    return true;
                case FIRE:
                    reply.writeString(fire());
                    return true;
                case MESSENGER:
                    reply.writeStrongBinder(mMessenger.getBinder());
                    return true;
                case ONEWAY_REPLY:
                    // A stub writing its reply on a one-way call (Play Store's do).
                    reply.writeNoException();
                    try {
                        new Messenger(data.readStrongBinder()).send(Message.obtain(null, 10));
                    } catch (RemoteException e) {
                        Log.w(TAG, "one-way answer not sent", e);
                    }
                    return true;
                case START_ACTIVITIES: {
                    // From the background: ipc-a's activity (across apps) and its own.
                    String via = data.readString();
                    startActivity(new Intent().setComponent(new ComponentName(
                            "com.example.ipc.a", "com.example.ipc.a.BrokerActivity"))
                            .putExtra("step", "from-c-" + via)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    startActivity(new Intent(EchoService.this, ResultActivity.class)
                            .putExtra("q", via).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    reply.writeInt(1);
                    return true;
                }
                case RESULT_PI:
                    PendingIntent.writePendingIntentOrNullToParcel(PendingIntent.getActivity(
                            EchoService.this, 12, new Intent(EchoService.this,
                                    ResultActivity.class).putExtra("q", "y"),
                            PendingIntent.FLAG_IMMUTABLE), reply);
                    return true;
                case LINGER:
                    startService(new Intent(EchoService.this, LingerService.class)
                            .putExtra("mode", data.readString()));
                    reply.writeInt(1);
                    return true;
                default:
                    return false;
            }
        }
    };

    /** Sends the held PendingIntents: what each did. */
    private String fire() {
        synchronized (sHeld) {
            PendingIntent b = sHeld.get("broadcast");
            PendingIntent s = sHeld.get("service");
            PendingIntent a = sHeld.get("activity");
            PendingIntent c = sHeld.get("canceled");
            if (b == null || s == null || a == null || c == null) {
                return "missing " + sHeld.keySet();
            }
            StringBuilder out = new StringBuilder("creator " + b.getCreatorPackage()
                    + " kinds " + (b.isBroadcast() && s.isService() && a.isActivity())
                    + " mutable " + !b.isImmutable());
            try {
                b.send(this, 0, new Intent().putExtra("fill", "c"));
                s.send();
                a.send();
                out.append(" sent 3");
            } catch (PendingIntent.CanceledException e) {
                out.append(" not sent ").append(e);
            }
            try {
                c.send();
                out.append(" canceled sent");
            } catch (PendingIntent.CanceledException e) {
                out.append(" canceled refused");
            }
            try {
                b.cancel();
                out.append(" cancel allowed");
            } catch (SecurityException e) {
                out.append(" cancel refused");
            }
            return out.toString();
        }
    }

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
