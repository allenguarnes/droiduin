package com.example.xproc;

import android.app.Service;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;
import android.view.Surface;

/**
 * The drawing process (:gpu): draws into the Surface MainActivity parcels to it, which lives
 * in MainActivity's window. A transaction carries how to draw, two colors (the top left
 * quarter gets the second one, so a flipped frame shows) and the Surface, or none for the one
 * received before; the reply is the size drawn at.
 */
public class GpuService extends Service {
    static final int DRAW = IBinder.FIRST_CALL_TRANSACTION;
    static final int LOCK = 0, CANVAS = 1, EGL3 = 2, EGL2 = 3, EGL_UNPACED = 4, DIE = 5,
            RECREATE = 6;

    static {
        System.loadLibrary("xproc");
    }

    static native int lock(Surface surface, int color, int corner);
    static native int egl(Surface surface, int color, int corner, int version, int frames,
            int interval);
    static native int recreate(Surface surface, int color, int corner, int rounds);

    /** The Surface of the last transaction that carried one. */
    private Surface mSurface;

    private final Binder mBinder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code != DRAW) {
                return false;
            }
            int mode = data.readInt();
            int color = data.readInt();
            int corner = data.readInt();
            if (data.readInt() != 0) {
                mSurface = Surface.CREATOR.createFromParcel(data);
            }
            reply.writeString(draw(mode, color, corner));
            return true;
        }
    };

    private String draw(int mode, int color, int corner) {
        Surface s = mSurface;
        if (s == null || !s.isValid()) {
            return "no valid surface";
        }
        switch (mode) {
            case LOCK:
                return size(lock(s, color, corner));
            case CANVAS: {
                Canvas c = s.lockCanvas(null);
                String size = c.getWidth() + "x" + c.getHeight();
                c.drawColor(0xff000000 | color);
                Paint p = new Paint();
                p.setColor(0xff000000 | corner);
                c.drawRect(0, 0, c.getWidth() / 2, c.getHeight() / 2, p);
                s.unlockCanvasAndPost(c);
                return size;
            }
            case EGL3:
                return size(egl(s, color, corner, 3, 3, 1));
            case EGL2:
                return size(egl(s, color, corner, 2, 3, 1));
            case EGL_UNPACED:
                // More frames than the display takes: none may hang, and the last one shows.
                return size(egl(s, color, corner, 3, 40, 0));
            case RECREATE: {
                int textures = recreate(s, color, corner, 20);
                Log.d("XprocGpu", "textures after 20 surfaces: " + textures);
                // Those of the last surface's frames at most.
                return textures < 0 || textures > 3 ? "error " + textures : "ok";
            }
            case DIE: {
                String size = size(egl(s, color, corner, 3, 2, 1));
                Log.d("XprocGpu", "exiting, pid " + android.os.Process.myPid());
                // After the reply is on its way.
                new Thread(() -> {
                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException ignored) {
                    }
                    android.os.Process.killProcess(android.os.Process.myPid());
                }).start();
                return size;
            }
            default:
                return "unknown mode";
        }
    }

    private static String size(int packed) {
        return packed < 0 ? "error " + packed : (packed >> 16) + "x" + (packed & 0xffff);
    }

    @Override
    public IBinder onBind(Intent intent) {
        Log.d("XprocGpu", "bound, pid " + android.os.Process.myPid());
        return mBinder;
    }
}
