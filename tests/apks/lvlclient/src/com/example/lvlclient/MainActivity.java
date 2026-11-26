package com.example.lvlclient;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Checks this app's license twice through com.android.vending's licensing service, speaking
 * the LVL binder protocol (ILicensingService.checkLicense(nonce, packageName, listener),
 * ILicenseResultListener.verifyLicense(code, signedData, signature)), and logs the answers.
 */
public class MainActivity extends Activity {
    private static final String TAG = "LvlClient";
    private static final String SERVICE = "com.android.vending.licensing.ILicensingService";
    private static final String LISTENER = "com.android.vending.licensing.ILicenseResultListener";
    private final BlockingQueue<String> mResults = new ArrayBlockingQueue<>(4);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent = new Intent(SERVICE).setPackage("com.android.vending");
        final long start = System.nanoTime();
        boolean bound = bindService(intent, new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                Log.i(TAG, "bound in " + (System.nanoTime() - start) / 1000000 + " ms");
                new Thread(() -> check(service), "check").start();
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
            }
        }, Context.BIND_AUTO_CREATE);
        if (!bound) {
            Log.d(TAG, "not bound");
            finish();
        }
    }

    private void check(IBinder service) {
        for (long nonce : new long[] {1001, 2002}) {
            Parcel data = Parcel.obtain();
            data.writeInterfaceToken(SERVICE);
            data.writeLong(nonce);
            data.writeString(getPackageName());
            data.writeStrongBinder(new Listener());
            try {
                service.transact(IBinder.FIRST_CALL_TRANSACTION, data, null, IBinder.FLAG_ONEWAY);
                String result = mResults.poll(90, TimeUnit.SECONDS);
                Log.d(TAG, "nonce " + nonce + ": " + result);
            } catch (Exception e) {
                Log.d(TAG, "nonce " + nonce + ": failed " + e);
            } finally {
                data.recycle();
            }
        }
        runOnUiThread(this::finish);
    }

    private final class Listener extends Binder {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code != IBinder.FIRST_CALL_TRANSACTION) {
                return false;
            }
            data.enforceInterface(LISTENER);
            int response = data.readInt();
            String signedData = data.readString();
            String signature = data.readString();
            // signedData: code|nonce|package|versionCode|userId|timestamp
            String[] f = signedData != null ? signedData.split("\\|") : new String[0];
            mResults.offer("code " + response + " signed " + (f.length >= 3
                    ? f[0] + "|" + f[1] + "|" + f[2] : "none") + " signature "
                    + (signature != null && !signature.isEmpty()));
            return true;
        }
    }
}
