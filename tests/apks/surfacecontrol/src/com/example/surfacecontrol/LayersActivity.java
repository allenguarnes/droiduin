package com.example.surfacecontrol;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.view.KeyEvent;
import android.view.SurfaceControl;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;

/**
 * Native layers (ASurfaceControl) in a SurfaceView at (20,20), 300x200 px at density 1, on a
 * #fafafa window; jni/layers.c makes and changes them, here or in the :gpu process, under the
 * view's Surface or its SurfaceControl (the subclasses). Step 0 runs once the surface exists,
 * each Space the next one (positions are the view's):
 * 0. a: a 40x20 buffer of four colors stretched to (10,10)-(90,90); b: 64x64 drawn with GL at
 *    (150,50); c, b's child: 16x16 at (8,8) of it.
 * 1. a turned 90 degrees; b's next buffer, at (60,60) under a.
 * 2. a flipped left to right and cropped to its left half; b (its first buffer again) at
 *    (200,100), 80x32, half transparent.
 * 3. a shows the left half of its buffer upside down at (100,10)-(180,90); b hidden, and so c.
 * 4. a turned 270 degrees at (10,10)-(90,90); three layers with the other transforms.
 * 5. a and the first of the three taken off and released, the second under b, the third
 *    without its buffer; b shown at (10,10).
 * 6. 60 frames in b, over a window with a frame of its own.
 * 7. b under the window's frame.
 * 8. b above it, and every control released: the layers stay, as they have a parent.
 * Escape finishes.
 */
public class LayersActivity extends Activity implements SurfaceHolder.Callback, ServiceConnection {
    /** Layers under the view's SurfaceControl. */
    public static class Control extends LayersActivity {
    }

    /** Layers under the view's Surface, from another process. */
    public static class Remote extends LayersActivity {
    }

    /** Layers under the view's SurfaceControl, from another process. */
    public static class RemoteControl extends LayersActivity {
    }

    private static final String TAG = "ScLayers";

    private final boolean mRemote = this instanceof Remote || this instanceof RemoteControl;
    private final boolean mControl = this instanceof Control || this instanceof RemoteControl;
    private SurfaceView mView;
    private boolean mSurfaceReady;
    private IBinder mGpu;
    private int mStep = -1;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xfffafafa);
        mView = new SurfaceView(this);
        mView.getHolder().addCallback(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(300, 200);
        lp.leftMargin = 20;
        lp.topMargin = 20;
        root.addView(mView, lp);
        setContentView(root);
        if (mRemote) {
            bindService(new Intent(this, LayersService.class), this, Context.BIND_AUTO_CREATE);
        }
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        mGpu = service;
        start();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        Log.d(TAG, "disconnected");
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        mSurfaceReady = true;
        start();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
    }

    private void start() {
        if (!mSurfaceReady || mRemote && mGpu == null || mStep >= 0) {
            return;
        }
        SurfaceControl control = mControl ? mView.getSurfaceControl() : null;
        if (mRemote) {
            call(LayersService.OPEN, data -> {
                mView.getHolder().getSurface().writeToParcel(data, 0);
                data.writeInt(control != null ? 1 : 0);
                if (control != null) {
                    control.writeToParcel(data, 0);
                }
            });
        } else {
            Layers.open(mView.getHolder().getSurface(), control);
        }
        next();
    }

    private void next() {
        int n = ++mStep;
        int result = mRemote ? call(LayersService.STEP, data -> data.writeInt(n)) : Layers.step(n);
        Log.d(TAG, "step " + n + ": " + result);
    }

    private int call(int code, java.util.function.Consumer<Parcel> arguments) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            arguments.accept(data);
            mGpu.transact(code, data, reply, 0);
            return code == LayersService.STEP ? reply.readInt() : 0;
        } catch (RemoteException e) {
            Log.d(TAG, "call failed: " + e);
            return -3;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
            finish();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_SPACE && mStep >= 0) {
            next();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (mRemote) {
            unbindService(this);
        }
    }
}
