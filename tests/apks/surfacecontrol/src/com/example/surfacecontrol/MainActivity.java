package com.example.surfacecontrol;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Bundle;
import android.util.Log;
import android.view.AttachedSurfaceControl;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;

/**
 * SurfaceControl layers over a SurfaceView and the window (tests/framework/surfacecontrol.sh).
 * At density 1: a SurfaceView at (20,20) 300x200 filled blue (#1565c0); in surfaceCreated,
 * layer A (100x100, red #e53935, drawn through Surface(SurfaceControl) + lockCanvas) is built
 * under the view's SurfaceControl at (20,20), layer B (100x100, green #43a047, drawn with EGL on
 * its Surface while offscreen) is reparented under it at (60,60) with a higher z, and layer C
 * (80x80, orange #ff9800) is reparented under the window's root at (300,400). Each Space applies
 * the next step's transaction; its committed listener logs "step N applied":
 * 1. A above B (z), A cropped to its left half, C moved to (300,500) and half transparent.
 * 2. B hidden; A reparented to the root (at its (20,20), above the window); C opaque again.
 * 3. A reparented to null and released; C removed (reparent to null, released); B released
 *    while still parented (it stays, hidden).
 * Escape finishes.
 */
public class MainActivity extends Activity implements SurfaceHolder.Callback {
    private static final String TAG = "Sc";
    private SurfaceView mView;
    private SurfaceControl mA;
    private SurfaceControl mB;
    private SurfaceControl mC;
    private Surface mSurfaceA;
    private Surface mSurfaceB;
    private Surface mSurfaceC;
    private int mStep;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xfffafafa);
        mView = new SurfaceView(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(300, 200);
        lp.leftMargin = 20;
        lp.topMargin = 20;
        root.addView(mView, lp);
        mView.getHolder().addCallback(this);
        setContentView(root);
        Log.d(TAG, "offscreen control valid " + new SurfaceControl.Builder().setName("probe")
                .build().isValid() + ", view control before creation "
                + mView.getSurfaceControl());
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        Canvas c = holder.lockCanvas();
        c.drawColor(0xff1565c0);
        holder.unlockCanvasAndPost(c);

        SurfaceControl parent = mView.getSurfaceControl();
        mA = new SurfaceControl.Builder().setName("A").setBufferSize(100, 100)
                .setParent(parent).build();
        mSurfaceA = new Surface(mA);
        Canvas ca = mSurfaceA.lockCanvas(null);
        ca.drawColor(0xffe53935);
        mSurfaceA.unlockCanvasAndPost(ca);

        mB = new SurfaceControl.Builder().setName("B").setBufferSize(100, 100).build();
        mSurfaceB = new Surface(mB);
        boolean drawn = drawEgl(mSurfaceB, 0x43 / 255f, 0xa0 / 255f, 0x47 / 255f);

        mC = new SurfaceControl.Builder().setName("C").setBufferSize(80, 80).build();
        mSurfaceC = new Surface(mC);
        Canvas cc = mSurfaceC.lockCanvas(null);
        cc.drawColor(0xffff9800);
        mSurfaceC.unlockCanvasAndPost(cc);

        AttachedSurfaceControl rootControl = mView.getRootSurfaceControl();
        SurfaceControl.Transaction t = rootControl.buildReparentTransaction(mC);
        t.setPosition(mC, 300, 400).setLayer(mC, 1).setVisibility(mC, true)
                .setPosition(mA, 20, 20).setLayer(mA, 1).setVisibility(mA, true)
                .reparent(mB, parent).setPosition(mB, 60, 60).setLayer(mB, 2)
                .setVisibility(mB, true);
        commit(t, 0);
        Log.d(TAG, "layers built: egl " + drawn + ", surfaces " + mSurfaceA.isValid() + " "
                + mSurfaceB.isValid() + " " + mSurfaceC.isValid());
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        Log.d(TAG, "surfaceDestroyed");
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode != KeyEvent.KEYCODE_SPACE || mA == null) {
            return super.onKeyDown(keyCode, event);
        }
        mStep++;
        SurfaceControl.Transaction t = new SurfaceControl.Transaction();
        switch (mStep) {
            case 1:
                t.setLayer(mA, 3).setCrop(mA, new Rect(0, 0, 50, 100))
                        .setPosition(mC, 300, 500).setAlpha(mC, 0.5f);
                break;
            case 2:
                SurfaceControl.Transaction reparent =
                        mView.getRootSurfaceControl().buildReparentTransaction(mA);
                t.setVisibility(mB, false).setAlpha(mC, 1f).merge(reparent);
                break;
            case 3:
                t.reparent(mA, null).reparent(mC, null);
                break;
            default:
                return true;
        }
        commit(t, mStep);
        if (mStep == 3) {
            mA.release();
            mC.release();
            mB.release();
            Log.d(TAG, "released: valid " + mA.isValid() + " " + mB.isValid() + " "
                    + mC.isValid());
        }
        return true;
    }

    private void commit(SurfaceControl.Transaction t, final int step) {
        t.addTransactionCommittedListener(Runnable::run,
                () -> Log.d(TAG, "step " + step + " applied"));
        t.apply();
        t.close();
    }

    /** Clears {@code surface} to the color with GLES 2 through an EGL window surface (kept). */
    private static boolean drawEgl(Surface surface, float r, float g, float b) {
        EGLDisplay dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        EGL14.eglInitialize(dpy, version, 0, version, 1);
        int[] attrs = {
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_NONE,
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] n = new int[1];
        EGL14.eglChooseConfig(dpy, attrs, 0, configs, 0, 1, n, 0);
        EGLContext ctx = EGL14.eglCreateContext(dpy, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        EGLSurface s = EGL14.eglCreateWindowSurface(dpy, configs[0], surface,
                new int[] {EGL14.EGL_NONE}, 0);
        if (s == EGL14.EGL_NO_SURFACE) {
            Log.e(TAG, "eglCreateWindowSurface failed: 0x"
                    + Integer.toHexString(EGL14.eglGetError()));
            return false;
        }
        EGL14.eglMakeCurrent(dpy, s, s, ctx);
        GLES20.glClearColor(r, g, b, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        boolean ok = EGL14.eglSwapBuffers(dpy, s);
        // The EGL surface stays: its buffer is what the layer shows.
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT);
        return ok;
    }
}
