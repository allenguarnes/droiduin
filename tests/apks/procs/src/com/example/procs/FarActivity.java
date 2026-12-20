package com.example.procs;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;

/**
 * Binds FarService (in :far, the app's 20th process name), logs whether it answers from
 * another process than this one, unbinds and finishes.
 */
public class FarActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        bindService(new Intent(this, FarService.class), new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                int pid = -1;
                try {
                    service.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0);
                    pid = reply.readInt();
                } catch (RemoteException e) {
                    ProcsApp.log("far call failed: " + e);
                } finally {
                    data.recycle();
                    reply.recycle();
                }
                ProcsApp.log("far bound pid=" + pid + " own=" + (pid == Process.myPid()));
                unbindService(this);
                finish();
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {}
        }, BIND_AUTO_CREATE);
    }
}
