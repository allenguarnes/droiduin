package com.example.surfacecontrol;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.view.Surface;
import android.view.SurfaceControl;

/** Runs {@link Layers} in a process with no window (:gpu), as a browser's GPU process does. */
public class LayersService extends Service {
    static final int OPEN = IBinder.FIRST_CALL_TRANSACTION, STEP = OPEN + 1;

    @Override
    public IBinder onBind(Intent intent) {
        return new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code == OPEN) {
                    Surface surface = Surface.CREATOR.createFromParcel(data);
                    SurfaceControl control = data.readInt() != 0
                            ? SurfaceControl.CREATOR.createFromParcel(data) : null;
                    Layers.open(surface, control);
                    if (control != null) {
                        // The native control holds the layer by itself.
                        control.release();
                    }
                } else {
                    reply.writeInt(Layers.step(data.readInt()));
                }
                return true;
            }
        };
    }
}
