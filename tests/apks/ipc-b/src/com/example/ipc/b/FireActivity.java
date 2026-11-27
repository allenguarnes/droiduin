package com.example.ipc.b;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Has ipc-c send the PendingIntents ipc-a left with it (tests/framework/ipc.sh), logs what it
 * answered, and stops ipc-c's service.
 */
public class FireActivity extends Activity {
    private static final String C = "com.example.ipc.c";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    fire();
                } catch (Throwable t) {
                    Log.e("IpcB", "failed", t);
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        finish();
                    }
                });
            }
        }, "fire").start();
    }

    private void fire() throws Exception {
        final CountDownLatch connected = new CountDownLatch(1);
        final IBinder[] binder = new IBinder[1];
        ServiceConnection c = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName n, IBinder b) {
                binder[0] = b;
                connected.countDown();
            }

            @Override
            public void onServiceDisconnected(ComponentName n) {}
        };
        Intent echo = new Intent().setComponent(new ComponentName(C, C + ".EchoService"));
        // ipc-c sends an activity PendingIntent from the background: allowed while this
        // (shown) app binds it so.
        bindService(echo, c, Context.BIND_AUTO_CREATE | Context.BIND_ALLOW_ACTIVITY_STARTS);
        connected.await(90, TimeUnit.SECONDS);
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        binder[0].transact(7, data, reply, 0);
        Log.d("IpcB", "fired " + reply.readString());
        data.recycle();
        reply.recycle();
        unbindService(c);
        stopService(echo);
    }
}
