package com.example.gmsclient;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.common.internal.GetServiceRequest;
import com.google.android.gms.common.internal.IGmsCallbacks;
import com.google.android.gms.common.internal.IGmsServiceBroker;

import java.util.Arrays;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Reaches Google Play services the way Google's client library does, written from its
 * protocol: binds the API's service action in com.google.android.gms (here the Clearcut
 * logger, which microG serves locally), asks the service broker for the API
 * (IGmsServiceBroker.getService with a GetServiceRequest) and gets the API's binder back in
 * IGmsCallbacks.onPostInitComplete. Then queries the Gservices provider as apps do (key prefixes). Logs D/GmsClient
 * lines, then finishes.
 */
public class MainActivity extends Activity {
    private static final String TAG = "GmsClient";
    private static final String GMS = "com.google.android.gms";
    private static final String CLEARCUT_START = "com.google.android.gms.clearcut.service.START";
    /** GmsService.CLEARCUT_LOGGER. */
    private static final int CLEARCUT_LOGGER = 40;
    /** The client library version this client claims (as an app built with 12.4.51). */
    private static final int CLIENT_VERSION = 12451000;
    private static final Uri GSERVICES_PREFIX =
            Uri.parse("content://com.google.android.gsf.gservices/prefix");

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        new Thread(() -> {
            try {
                run();
            } catch (Exception e) {
                Log.e(TAG, "failed", e);
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "gmsclient").start();
    }

    private void run() throws Exception {
        BlockingQueue<IBinder> connected = new LinkedBlockingQueue<>();
        ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                Log.d(TAG, "connected " + name.flattenToShortString());
                connected.add(service);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                Log.d(TAG, "disconnected " + name.flattenToShortString());
            }
        };
        long start = System.nanoTime();
        boolean bound = bindService(new Intent(CLEARCUT_START).setPackage(GMS), conn,
                Context.BIND_AUTO_CREATE);
        Log.d(TAG, "bind " + bound);
        IBinder broker = connected.poll(120, TimeUnit.SECONDS);
        if (broker == null) {
            Log.d(TAG, "bind timed out");
            return;
        }
        Log.i(TAG, "bound in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        Log.d(TAG, "broker " + broker.getInterfaceDescriptor() + " remote="
                + !(broker instanceof Binder));

        IGmsServiceBroker gms = IGmsServiceBroker.Stub.asInterface(broker);
        BlockingQueue<String> results = new LinkedBlockingQueue<>();
        IGmsCallbacks callbacks = new IGmsCallbacks.Stub() {
            @Override
            public void onPostInitComplete(int statusCode, IBinder binder, Bundle params) {
                String[] from = getPackageManager().getPackagesForUid(Binder.getCallingUid());
                String descriptor;
                try {
                    descriptor = binder == null ? null : binder.getInterfaceDescriptor();
                } catch (RemoteException e) {
                    descriptor = e.toString();
                }
                results.add("onPostInitComplete " + statusCode + " " + descriptor + " from="
                        + Arrays.toString(from) + " remote="
                        + (binder != null && !(binder instanceof Binder)));
            }

            @Override
            public void onAccountValidationComplete(int statusCode, Bundle params) {
                results.add("onAccountValidationComplete " + statusCode);
            }
        };
        start = System.nanoTime();
        gms.getService(callbacks, new GetServiceRequest(CLEARCUT_LOGGER, CLIENT_VERSION,
                getPackageName()));
        String result = results.poll(60, TimeUnit.SECONDS);
        Log.i(TAG, "getService in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        Log.d(TAG, "clearcut " + result);

        unbindService(conn);

        // microG answers null when nothing matches (its store is empty until check-in).
        for (String prefix : new String[] {"droiduin:", "missing:"}) {
            try (Cursor c = getContentResolver().query(GSERVICES_PREFIX, null, null,
                    new String[] {prefix}, null)) {
                StringBuilder rows = new StringBuilder();
                while (c != null && c.moveToNext()) {
                    rows.append(' ').append(c.getString(0)).append('=').append(c.getString(1));
                }
                Log.d(TAG, "gservices " + prefix + " " + (c == null ? "null"
                        : Arrays.toString(c.getColumnNames()) + rows));
            }
        }
    }
}
