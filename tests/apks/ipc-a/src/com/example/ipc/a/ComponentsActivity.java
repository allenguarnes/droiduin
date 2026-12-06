package com.example.ipc.a;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.Parcel;
import android.os.Process;
import android.util.Log;

import java.io.InputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Reaches ipc-c's components across apps through droiduin-system (tests/framework/ipc.sh),
 * logging one "D/IpcA:" line per check: services (bind, resolved by action through the
 * PackageManager, implicit bind, a permission-guarded
 * one, start and stop), an ordered broadcast and a runtime receiver, providers (permissions,
 * a file, a URI grant), a PendingIntent ipc-c sends as ipc-a, an activity result, the
 * result of ipc-c's activity PendingIntent this app sends ({@code startIntentSenderForResult}:
 * ipc-c's activity names this app as its caller, not ipc-c, as microG's FIDO needs), and
 * Messengers both ways. Then it
 * unbinds, waits for ipc-c to go idle, and wakes ipc-c's manifest receiver while it is not
 * running (implicitly: only with FLAG_INCLUDE_STOPPED_PACKAGES).
 */
public class ComponentsActivity extends Activity {
    private static final String TAG = "IpcA";
    private static final String C = "com.example.ipc.c";
    static final CountDownLatch sPrivate = new CountDownLatch(1);
    private final CountDownLatch mResult = new CountDownLatch(1);
    private final CountDownLatch mPendingResult = new CountDownLatch(1);
    private volatile String mResultLine;

    /** ipc-c's late provider as this app sees it: resolved, and what a query gives. */
    private String late() {
        android.content.pm.ProviderInfo info =
                getPackageManager().resolveContentProvider(C + ".late", 0);
        String answer;
        try (Cursor c = getContentResolver().query(Uri.parse("content://" + C + ".late/x"),
                null, null, null, null)) {
            answer = c != null && c.moveToFirst() ? c.getString(0) + " for " + c.getString(1)
                    : "no answer";
        } catch (RuntimeException e) {
            answer = "no answer";
        }
        return (info != null ? "resolved " + info.name : "unresolved") + ", " + answer;
    }

    private static void log(String s) {
        Log.d(TAG, s);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    checks();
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
        }, "components").start();
    }

    /** A connection that waits for its binder. */
    private static final class Waiter implements ServiceConnection {
        final CountDownLatch connected = new CountDownLatch(1);
        volatile IBinder binder;
        volatile ComponentName name;

        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
            name = n;
            binder = b;
            connected.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName n) {}

        IBinder await() throws InterruptedException {
            connected.await(90, TimeUnit.SECONDS);
            return binder;
        }
    }

    private static String echo(IBinder b, String s) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeString(s);
            b.transact(1, data, reply, 0);
            return reply.readString();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void checks() throws Exception {
        // Services: an explicit bind starts ipc-c in the background.
        Waiter echo = new Waiter();
        boolean bound = bindService(new Intent().setComponent(new ComponentName(C,
                C + ".EchoService")), echo, Context.BIND_AUTO_CREATE);
        IBinder b = echo.await();
        log("bound " + bound + " " + (echo.name != null ? echo.name.getShortClassName() : null)
                + " remote " + (b != null && !(b instanceof Binder)));
        log("echo " + echo(b, "hi").equals("echo:hi:" + Process.myUid()));
        // Resolved by action in another app, as microG's companion finds microG's services
        // (resolveService, then binds the component it names).
        android.content.pm.ResolveInfo ri = getPackageManager().resolveService(
                new Intent(C + ".ECHO").setPackage(C), 0);
        log("implicit resolved " + (ri != null ? ri.serviceInfo.packageName + "/"
                + ri.serviceInfo.name + " exported " + ri.serviceInfo.exported : null));
        Waiter implicit = new Waiter();
        bindService(new Intent(C + ".ECHO").setPackage(C), implicit, Context.BIND_AUTO_CREATE);
        log("implicit same binder " + (implicit.await() == b));
        try {
            bindService(new Intent().setComponent(new ComponentName(C, C + ".GuardedService")),
                    new Waiter(), Context.BIND_AUTO_CREATE);
            log("guarded bound");
        } catch (SecurityException e) {
            log("guarded refused");
        }
        ComponentName started = startService(new Intent().setComponent(
                new ComponentName(C, C + ".EchoService")).putExtra("n", "s1"));
        log("started " + (started != null ? started.getShortClassName() : null));
        log("stopped " + stopService(new Intent().setComponent(
                new ComponentName(C, C + ".EchoService"))));

        // A service and a provider in a process of their own (:own), started for this bind.
        Waiter own = new Waiter();
        bindService(new Intent().setComponent(new ComponentName(C, C + ".OwnService")), own,
                Context.BIND_AUTO_CREATE);
        String[] answer = echo(own.await(), "").split(" ");
        Cursor ownPid = getContentResolver().query(Uri.parse("content://" + C + ".own/pid"),
                null, null, null, null);
        log("own process " + answer[0] + ", its provider there "
                + (ownPid != null && ownPid.moveToFirst() && ownPid.getString(0).equals(answer[1]))
                + ", the main process's provider gave it " + answer[2]
                + ", through its IContentProvider " + answer[3]);
        unbindService(own);

        // Broadcasts: an ordered one through ipc-c's manifest receiver, and its PONG back to
        // a runtime receiver here.
        final CountDownLatch pong = new CountDownLatch(1);
        final CountDownLatch ordered = new CountDownLatch(1);
        BroadcastReceiver pongReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                log("pong from " + intent.getStringExtra("from"));
                pong.countDown();
            }
        };
        registerReceiver(pongReceiver, new IntentFilter("com.example.ipc.a.PONG"),
                Context.RECEIVER_EXPORTED);
        sendOrderedBroadcast(new Intent(C + ".PING"), null, new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                log("ordered result " + getResultCode() + " " + getResultData());
                ordered.countDown();
            }
        }, null, 1, "a", null);
        ordered.await(60, TimeUnit.SECONDS);
        pong.await(30, TimeUnit.SECONDS);
        unregisterReceiver(pongReceiver);

        // Providers.
        Cursor cursor = getContentResolver().query(Uri.parse("content://" + C + ".notes/notes"),
                null, null, null, null);
        if (cursor != null && cursor.moveToFirst()) {
            log("query " + cursor.getCount() + " rows, first " + cursor.getString(1)
                    + ", provider saw me " + (cursor.getInt(2) == Process.myUid())
                    + " " + cursor.getString(3));
            cursor.close();
        } else {
            log("query nothing");
        }
        // Over Android's 1 MB per call.
        Cursor big = getContentResolver().query(Uri.parse("content://" + C + ".notes/big"),
                null, null, null, null);
        boolean whole = big != null && big.moveToLast() && big.getString(1).length() == 400
                && big.getString(1).startsWith("2999:");
        log("big query " + (big != null ? big.getCount() : -1) + " rows whole " + whole);
        if (big != null) {
            big.close();
        }
        log("type " + getContentResolver().getType(Uri.parse("content://" + C + ".notes/notes")));
        android.content.pm.ProviderInfo resolved =
                getPackageManager().resolveContentProvider(C + ".notes", 0);
        log("resolved " + (resolved != null ? resolved.packageName + "/" + resolved.name
                + " app " + resolved.applicationInfo.packageName : null));
        // A provider disabled in ipc-c's manifest that ipc-c enables at runtime, as Meta's
        // apps enable theirs: then this app resolves it and reaches it, and ipc-c creates it.
        Uri notes = Uri.parse("content://" + C + ".notes");
        log("late before " + late());
        getContentResolver().call(notes, "late", "1", null);
        log("late enabled " + late());
        getContentResolver().call(notes, "late", "0", null);
        log("late default " + late());
        try {
            getContentResolver().insert(Uri.parse("content://" + C + ".notes/notes"), null);
            log("insert allowed");
        } catch (SecurityException e) {
            log("insert refused");
        }
        // The descriptor ipc-c opened, as the kernel names it to this process (read raw by a
        // child shell, past the framework): never a path of the host's.
        try (android.os.ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(
                Uri.parse("content://" + C + ".notes/file"), "r");
                InputStream in = new java.io.FileInputStream(fd.getFileDescriptor())) {
            byte[] buf = new byte[64];
            int n = in.read(buf);
            java.lang.Process p = new ProcessBuilder("/system/bin/sh", "-c",
                    "readlink /proc/$PPID/fd/" + fd.getFd()).redirectErrorStream(true).start();
            String link = new java.io.BufferedReader(new java.io.InputStreamReader(
                    p.getInputStream(), "UTF-8")).readLine();
            p.waitFor();
            log("file " + new String(buf, 0, Math.max(n, 0), "UTF-8") + " at " + link);
        }
        try {
            getContentResolver().query(Uri.parse("content://" + C + ".files/secret"), null,
                    null, null, null);
            log("files before grant allowed");
        } catch (SecurityException e) {
            log("files before grant refused");
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        data.writeString(getPackageName());
        data.writeString("content://" + C + ".files/secret");
        b.transact(2, data, reply, 0);
        data.recycle();
        reply.recycle();
        Cursor secret = getContentResolver().query(Uri.parse("content://" + C + ".files/secret"),
                null, null, null, null);
        log("granted " + (secret != null && secret.moveToFirst() ? secret.getString(0) : null));
        // Revoking another package's grant leaves this one's; revoking this one's ends it.
        revoke(b, "com.example.ipc.b");
        Cursor kept = getContentResolver().query(Uri.parse("content://" + C + ".files/secret"),
                null, null, null, null);
        log("grant after revoking b " + (kept != null && kept.moveToFirst()));
        revoke(b, getPackageName());
        try {
            getContentResolver().query(Uri.parse("content://" + C + ".files/secret"), null,
                    null, null, null);
            log("revoked allowed");
        } catch (SecurityException e) {
            log("revoked refused");
        }
        try {
            getContentResolver().query(Uri.parse("content://" + C + ".files/other"), null, null,
                    null, null);
            log("ungranted allowed");
        } catch (SecurityException e) {
            log("ungranted refused");
        }

        // A PendingIntent for a receiver only ipc-a can reach, sent by ipc-c.
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, new Intent()
                .setComponent(new ComponentName(this, PrivateReceiver.class))
                .putExtra("via", "pending intent"), PendingIntent.FLAG_IMMUTABLE);
        data = Parcel.obtain();
        reply = Parcel.obtain();
        PendingIntent.writePendingIntentOrNullToParcel(pi, data);
        b.transact(3, data, reply, 0);
        String creator = reply.readString();
        int creatorUid = reply.readInt();
        int sent = reply.readInt();
        data.recycle();
        reply.recycle();
        log("pending creator " + creator + " mine " + (creatorUid == Process.myUid())
                + " sent " + sent + " delivered " + sPrivate.await(30, TimeUnit.SECONDS));

        // ipc-c's unexported activity: not found implicitly (A targets Android 14+), denied by
        // name.
        String hidden;
        try {
            startActivity(new Intent(C + ".HIDDEN"));
            hidden = "started";
        } catch (android.content.ActivityNotFoundException e) {
            hidden = "not found";
        }
        try {
            startActivity(new Intent().setComponent(new ComponentName(C, C + ".HiddenActivity")));
            hidden += ", started";
        } catch (SecurityException e) {
            hidden += ", denied";
        }
        log("hidden activity " + hidden);

        // An activity result from ipc-c.
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                startActivityForResult(new Intent().setComponent(new ComponentName(C,
                        C + ".ResultActivity")).putExtra("q", "x"), 7);
            }
        });
        mResult.await(60, TimeUnit.SECONDS);
        log("result " + mResultLine);

        // ipc-c's activity PendingIntent, sent from here for its result.
        data = Parcel.obtain();
        reply = Parcel.obtain();
        b.transact(12, data, reply, 0);
        final PendingIntent result = PendingIntent.readPendingIntentOrNullFromParcel(reply);
        data.recycle();
        reply.recycle();
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    startIntentSenderForResult(result.getIntentSender(), 8, null, 0, 0, 0);
                } catch (android.content.IntentSender.SendIntentException e) {
                    log("pending result not sent " + e);
                }
            }
        });
        mPendingResult.await(60, TimeUnit.SECONDS);
        log("pending result " + mResultLine);

        messengers(b);

        unbindService(echo);
        unbindService(implicit);
        log("unbound");

        // ipc-c ends once idle; then wake its manifest receiver: an implicit broadcast reaches
        // an app that doesn't run only with FLAG_INCLUDE_STOPPED_PACKAGES.
        Thread.sleep(Long.getLong("ipc.idle_wait_ms", 9000));
        sendBroadcast(new Intent(C + ".WAKE").putExtra("n", 1));
        sendBroadcast(new Intent(C + ".WAKE").putExtra("n", 2)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES));
        log("woke");
    }

    /**
     * Messengers across apps: ipc-c's (from its binder's {@code MESSENGER} call) has AOSP's
     * descriptor, gets a Message with a Bundle and this app's replyTo Messenger, and answers
     * there; a one-way call whose stub writes its reply parcel reaches ipc-c too, which then
     * messages this app's Messenger.
     */
    private void messengers(IBinder b) throws Exception {
        final LinkedBlockingQueue<Message> answers = new LinkedBlockingQueue<>();
        HandlerThread thread = new HandlerThread("messenger");
        thread.start();
        Messenger mine = new Messenger(new Handler(thread.getLooper()) {
            @Override
            public void handleMessage(Message m) {
                answers.add(Message.obtain(m));
            }
        });
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        b.transact(9, data, reply, 0);
        IBinder theirs = reply.readStrongBinder();
        data.recycle();
        reply.recycle();
        Message ask = Message.obtain(null, 1, 7, 0);
        Bundle q = new Bundle();
        q.putString("q", "hi");
        ask.setData(q);
        ask.replyTo = mine;
        new Messenger(theirs).send(ask);
        Message got = answers.poll(30, TimeUnit.SECONDS);
        log("messenger " + theirs.getInterfaceDescriptor() + " answer " + (got == null ? null
                : got.what + " " + got.arg1 + " " + got.getData().getString("echo")
                + " sender mine " + (got.arg2 == Process.myUid())));

        data = Parcel.obtain();
        data.writeStrongBinder(mine.getBinder());
        b.transact(10, data, null, IBinder.FLAG_ONEWAY);
        data.recycle();
        got = answers.poll(30, TimeUnit.SECONDS);
        log("one-way call writing its reply " + (got != null && got.what == 10));
        thread.quitSafely();
    }

    /** Has ipc-c revoke {@code pkg}'s read grant on its files provider's secret. */
    private void revoke(IBinder b, String pkg) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        data.writeString(pkg);
        data.writeString("content://" + C + ".files/secret");
        b.transact(4, data, reply, 0);
        data.recycle();
        reply.recycle();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        mResultLine = requestCode + " " + resultCode + " "
                + (data != null ? data.getStringExtra("echo") : null);
        (requestCode == 8 ? mPendingResult : mResult).countDown();
    }
}
