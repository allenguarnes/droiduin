package com.example.xproc;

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
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;

/**
 * The window process: a SurfaceView at (20,20), 300x200 px, on a #fafafa window, whose
 * Surface the :gpu process (GpuService) draws into. Each Space runs the next step and logs
 * "D/Xproc: step N: ..." with the size the other process drew at; Escape finishes. Step 8 has
 * the other process die after a last frame; the binding (BIND_AUTO_CREATE) starts a new one,
 * which step 9 hands the Surface.
 */
public class MainActivity extends Activity implements SurfaceHolder.Callback, ServiceConnection {
    private static final String TAG = "Xproc";

    private SurfaceView mView;
    private IBinder mGpu;
    private boolean mSurfaceReady;
    private int mStep;
    private int mConnections;
    /** A step waits for the view's new size to reach its surface. */
    private boolean mAwaitingResize;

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
        bind();
    }

    private void bind() {
        bindService(new Intent(this, GpuService.class), this, Context.BIND_AUTO_CREATE);
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        mGpu = service;
        mConnections++;
        Log.d(TAG, "connected " + mConnections);
        start();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        mGpu = null;
        Log.d(TAG, "disconnected, surface valid " + mView.getHolder().getSurface().isValid());
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        Log.d(TAG, "surface " + width + "x" + height);
        mSurfaceReady = true;
        if (mAwaitingResize) {
            mAwaitingResize = false;
            // The Surface the other process already holds follows the new size.
            Log.d(TAG, "step " + mStep + ": resized " + draw(GpuService.LOCK, 0x00897b, 0xfdd835, false));
        } else {
            start();
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        mSurfaceReady = false;
    }

    /** Step 0, once the Surface exists and the other process is there. */
    private void start() {
        if (mGpu != null && mSurfaceReady && mStep == 0) {
            Log.d(TAG, "step 0: lock " + draw(GpuService.LOCK, 0xe53935, 0x1e88e5, true));
        }
    }

    /** Has the other process draw; the Surface goes along when {@code send}. */
    private String draw(int mode, int color, int corner, boolean send) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInt(mode);
            data.writeInt(color);
            data.writeInt(corner);
            data.writeInt(send ? 1 : 0);
            if (send) {
                mView.getHolder().getSurface().writeToParcel(data, 0);
            }
            mGpu.transact(GpuService.DRAW, data, reply, 0);
            return reply.readString();
        } catch (RemoteException | RuntimeException e) {
            return "failed: " + e;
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
        if (keyCode != KeyEvent.KEYCODE_SPACE) {
            return super.onKeyUp(keyCode, event);
        }
        if (mGpu == null) {
            return true;
        }
        mStep++;
        switch (mStep) {
            case 1:
                Log.d(TAG, "step 1: canvas " + draw(GpuService.CANVAS, 0x43a047, 0xff9800, false));
                break;
            case 2:
                Log.d(TAG, "step 2: egl3 " + draw(GpuService.EGL3, 0xff9800, 0x8e24aa, false));
                break;
            case 3:
                Log.d(TAG, "step 3: egl2 " + draw(GpuService.EGL2, 0x3949ab, 0xc0ca33, false));
                break;
            case 4:
                Log.d(TAG, "step 4: unpaced " + draw(GpuService.EGL_UNPACED, 0x6d4c41, 0x00acc1, false));
                break;
            case 5: {
                mAwaitingResize = true;
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mView.getLayoutParams();
                lp.width = 200;
                lp.height = 300;
                mView.setLayoutParams(lp);
                break;
            }
            case 6:
                Log.d(TAG, "step 6: egl3 " + draw(GpuService.EGL3, 0x5e35b1, 0xf4511e, false));
                break;
            case 7:
                Log.d(TAG, "step 7: recreate " + draw(GpuService.RECREATE, 0x7cb342, 0x8e24aa, false));
                break;
            case 8:
                Log.d(TAG, "step 8: die " + draw(GpuService.DIE, 0x546e7a, 0xffb300, false));
                break;
            case 9:
                // The new drawing process (the binding started one again) gets the Surface.
                Log.d(TAG, "step 9: recovered " + draw(GpuService.LOCK, 0xd81b60, 0x3949ab, true));
                break;
            default:
                break;
        }
        return true;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        unbindService(this);
        Log.d(TAG, "destroyed");
    }
}
