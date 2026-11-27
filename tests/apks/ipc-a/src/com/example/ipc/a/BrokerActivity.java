package com.example.ipc.a;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.DeadObjectException;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The broker's later checks (tests/framework/ipc.sh), one per run, chosen by the "step" extra,
 * each logging "D/IpcA:" lines:
 * <ul>
 * <li>pending: hands ipc-c (started and kept running) PendingIntents for its own private
 * receiver, service and activity, and a canceled one, checking the update and no-create
 * rules, then exits: ipc-b sends them later, ipc-a no longer running;
 * <li>service-restart: binds ipc-c's service, has its process killed, and is disconnected
 * (a client of its provider then throws DeadObjectException), then connected again to the
 * restarted service;
 * <li>provider-cold: queries ipc-c's provider while ipc-c doesn't run (the broker starts it
 * for the provider) and times the answer; holding the provider client past ipc-c's idle
 * time, the same process still answers; then releases it (ipc-c then exits idle);
 * <li>linger-plain, linger-foreground: binds ipc-c's service, which starts a service of its
 * own (as a foreground service, or not), and exits;
 * <li>player: starts its own foreground service (a music player's), and its task ends;
 * <li>display: starts ipc-c's activity, from inside the test's cage;
 * <li>hold: binds ipc-c's service (headless: ipc-c starts headless) and holds it for
 * {@code ipc.hold_ms};
 * <li>restart: after the test killed droiduin-system, finds ipc-b's service and reaches its
 * runtime receiver, which ipc-b registered again on its new connection.
 * </ul>
 */
public class BrokerActivity extends Activity {
    private static final String TAG = "IpcA";
    private static final String C = "com.example.ipc.c";

    private static void log(String s) {
        Log.d(TAG, s);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final String step = getIntent().getStringExtra("step");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if ("pending".equals(step)) {
                        pending();
                    } else if ("service-restart".equals(step)) {
                        serviceRestart();
                    } else if ("provider-cold".equals(step)) {
                        providerCold();
                    } else if ("linger-plain".equals(step)) {
                        linger("plain");
                    } else if ("linger-foreground".equals(step)) {
                        linger("foreground");
                    } else if ("player".equals(step)) {
                        startService(new Intent(BrokerActivity.this, PlayerService.class));
                    } else if ("display".equals(step)) {
                        display();
                    } else if ("hold".equals(step)) {
                        Conn c = bindC();
                        log("hold bound " + (c.binder != null));
                        Thread.sleep(Long.getLong("ipc.hold_ms", 60000));
                        unbindService(c);
                    } else if ("restart".equals(step)) {
                        restart();
                    } else if ("background-start".equals(step)) {
                        backgroundStart();
                    } else if (step != null && step.startsWith("from-c-")) {
                        log("started by ipc-c " + step.substring("from-c-".length()));
                    } else {
                        log("unknown step " + step);
                    }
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
        }, step).start();
    }

    /** A connection that counts its connects and disconnects. */
    private static final class Conn implements ServiceConnection {
        final CountDownLatch connected = new CountDownLatch(1);
        final CountDownLatch disconnected = new CountDownLatch(1);
        final CountDownLatch reconnected = new CountDownLatch(2);
        volatile IBinder binder;

        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
            binder = b;
            connected.countDown();
            reconnected.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName n) {
            disconnected.countDown();
        }
    }

    private Conn bindC() throws InterruptedException {
        Conn c = new Conn();
        bindService(new Intent().setComponent(new ComponentName(C, C + ".EchoService")), c,
                Context.BIND_AUTO_CREATE);
        c.connected.await(90, TimeUnit.SECONDS);
        return c;
    }

    private static int transact(IBinder b, int code, String s, PendingIntent pi) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeString(s);
            PendingIntent.writePendingIntentOrNullToParcel(pi, data);
            b.transact(code, data, reply, 0);
            return reply.readInt();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private Intent toReceiver(String via, String v) {
        return new Intent().setComponent(new ComponentName(this, PrivateReceiver.class))
                .putExtra("via", via).putExtra("v", v);
    }

    private void pending() throws Exception {
        // ipc-c keeps running (started), holding what it is given.
        startService(new Intent().setComponent(new ComponentName(C, C + ".EchoService"))
                .putExtra("n", "hold"));
        Conn c = bindC();
        PendingIntent broadcast = PendingIntent.getBroadcast(this, 1, toReceiver("later", "1"),
                PendingIntent.FLAG_MUTABLE);
        int held = transact(c.binder, 5, "broadcast", broadcast);
        // Updated after ipc-c got it: its send carries the new extras.
        PendingIntent updated = PendingIntent.getBroadcast(this, 1, toReceiver("later", "2"),
                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        log("pending update same " + (updated == broadcast));
        held += transact(c.binder, 5, "service", PendingIntent.getService(this, 2,
                new Intent(this, PendingService.class).putExtra("n", "s"),
                PendingIntent.FLAG_IMMUTABLE));
        held += transact(c.binder, 5, "activity", PendingIntent.getActivity(this, 3,
                new Intent(this, ShownActivity.class).putExtra("via", "pending intent"),
                PendingIntent.FLAG_IMMUTABLE));
        PendingIntent canceled = PendingIntent.getBroadcast(this, 4,
                toReceiver("canceled", null), PendingIntent.FLAG_IMMUTABLE);
        held += transact(c.binder, 5, "canceled", canceled);
        canceled.cancel();
        PendingIntent found = PendingIntent.getBroadcast(this, 1, toReceiver("later", null),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_MUTABLE);
        PendingIntent missing = PendingIntent.getBroadcast(this, 9, toReceiver("later", null),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_MUTABLE);
        log("pending no create found " + (found == broadcast) + " missing " + (missing == null));
        log("pending held " + held);
        unbindService(c);
    }

    private void serviceRestart() throws Exception {
        Conn c = bindC();
        IBinder first = c.binder;
        ContentProviderClient notes = getContentResolver().acquireContentProviderClient(
                C + ".notes");
        Parcel data = Parcel.obtain();
        first.transact(6, data, null, IBinder.FLAG_ONEWAY);
        data.recycle();
        boolean gone = c.disconnected.await(60, TimeUnit.SECONDS);
        // A client of the dead process's provider throws DeadObjectException, as on Android
        // (GMS's chimera provider dying under Spotify's client).
        String dead;
        try {
            notes.call("ping", null, null);
            dead = "answered";
        } catch (DeadObjectException e) {
            dead = "DeadObjectException";
        } catch (RuntimeException e) {
            dead = e.getClass().getSimpleName();
        }
        notes.close();
        log("dead provider client " + dead);
        boolean back = c.reconnected.await(90, TimeUnit.SECONDS);
        Parcel d = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        d.writeString("again");
        c.binder.transact(1, d, reply, 0);
        String echo = reply.readString();
        d.recycle();
        reply.recycle();
        log("service restart disconnected " + gone + " connected again " + back
                + " new binder " + (c.binder != first) + " echo " + (echo != null
                && echo.startsWith("echo:again:")));
        unbindService(c);
    }

    private void providerCold() throws Exception {
        long start = android.os.SystemClock.uptimeMillis();
        ContentProviderClient notes = getContentResolver().acquireContentProviderClient(
                C + ".notes");
        android.database.Cursor rows = notes == null ? null : notes.query(
                android.net.Uri.parse("content://" + C + ".notes/all"), null, null, null, null);
        long took = android.os.SystemClock.uptimeMillis() - start;
        int count = rows == null ? -1 : rows.getCount();
        if (rows != null) {
            rows.close();
        }
        log("cold provider rows " + count + " in time " + (took < 2000)
                + (took < 2000 ? "" : " (" + took + " ms)"));
        if (notes == null) {
            return;
        }
        long first = notes.call("process", null, null).getLong("token");
        // Past ipc-c's idle time (3 s): the client holds it.
        Thread.sleep(8000);
        String same;
        try {
            same = String.valueOf(notes.call("process", null, null).getLong("token") == first);
        } catch (DeadObjectException e) {
            same = "dead";
        }
        log("held provider same process " + same);
        notes.close();
    }

    private void linger(String mode) throws Exception {
        Conn c = bindC();
        log("linger " + mode + " " + (transact(c.binder, 8, mode, null) == 1));
        unbindService(c);
    }

    /**
     * ipc-c's service, in the background, starts ipc-a's activity and its own: blocked while
     * ipc-a binds it plainly, allowed while ipc-a (shown) binds it with
     * BIND_ALLOW_ACTIVITY_STARTS.
     */
    private void backgroundStart() throws Exception {
        Conn plain = bindC();
        log("background start plain " + transact(plain.binder, 11, "plain", null));
        unbindService(plain);
        Conn allowed = new Conn();
        bindService(new Intent().setComponent(new ComponentName(C, C + ".EchoService")), allowed,
                Context.BIND_AUTO_CREATE | Context.BIND_ALLOW_ACTIVITY_STARTS);
        allowed.connected.await(90, TimeUnit.SECONDS);
        log("background start allowed " + transact(allowed.binder, 11, "allowed", null));
        // ipc-c's start of this activity comes back to this process.
        Thread.sleep(3000);
        unbindService(allowed);
    }

    private void display() throws Exception {
        startActivity(new Intent().setComponent(new ComponentName(C, C + ".EnvActivity")));
        log("display started");
        // Stays in the cage until ipc-c's activity logged (the test ends it).
        Thread.sleep(Long.getLong("ipc.display_wait_ms", 20000));
    }

    private void restart() throws Exception {
        Object ipc = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class)
                .invoke(null, "com.example.ipc.b/ipc");
        IBinder b = (IBinder) ipc;
        log("restart found " + (b != null));
        if (b == null) {
            return;
        }
        com.example.ipc.IIpc service = com.example.ipc.IIpc.Stub.asInterface(b);
        log("restart add " + service.add(2, 3));
        sendBroadcast(new Intent("com.example.ipc.b.HELLO").putExtra("n", "again"));
        Thread.sleep(3000);
        service.die();
    }
}
