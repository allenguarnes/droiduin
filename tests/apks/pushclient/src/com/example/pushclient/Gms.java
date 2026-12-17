package com.example.pushclient;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A request to Google Play services' messaging service, as the Firebase library sends it: a
 * Messenger bound with the REGISTER action, the request a message with a code ({@link
 * #REGISTER}, {@link #ACK}) and the package it is for; the answer comes to replyTo.
 */
final class Gms {
    static final int REGISTER = 1;
    static final int ACK = 2;

    private Gms() {}

    /** Off the main thread: the answer to {@code request}, null without one in 60 s. */
    static Bundle call(Context context, int what, Bundle request) {
        BlockingQueue<Bundle> answers = new ArrayBlockingQueue<>(1);
        HandlerThread thread = new HandlerThread("gms");
        thread.start();
        Messenger replyTo = new Messenger(new Handler(thread.getLooper()) {
            @Override
            public void handleMessage(Message answer) {
                answers.offer(answer.getData());
            }
        });
        ServiceConnection connection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                Bundle data = new Bundle();
                data.putBoolean("oneWay", what == ACK);
                data.putString("pkg", context.getPackageName());
                data.putBundle("data", request);
                Message message = Message.obtain();
                message.what = what;
                message.arg1 = 1;
                message.replyTo = replyTo;
                message.setData(data);
                try {
                    new Messenger(service).send(message);
                } catch (RemoteException e) {
                    answers.offer(Bundle.EMPTY);
                }
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {}
        };
        context.bindService(new Intent("com.google.android.c2dm.intent.REGISTER")
                .setPackage("com.google.android.gms"), connection, Context.BIND_AUTO_CREATE);
        try {
            return answers.poll(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            return null;
        } finally {
            context.unbindService(connection);
            thread.quitSafely();
        }
    }
}
