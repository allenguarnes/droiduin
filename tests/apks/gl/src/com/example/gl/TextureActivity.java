package com.example.gl;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.PixelFormat;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.media.Image;
import android.media.ImageReader;
import android.opengl.GLES20;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.TextureView;
import android.widget.LinearLayout;

import droiduin.display.Subsurface;

/**
 * TextureView test (-Dgl.texture=1): top, a TextureView an EGL14 thread renders into through
 * its SurfaceTexture (purple #6a1b9a, top half scissored yellow #fdd835, so a flipped frame
 * shows); bottom, a TextureView filled with cyan (#00838f) through lockCanvas and drawn with a
 * transform that squeezes it into its left half. Once both producers are done, each view's
 * getBitmap and the whole tree drawn into a Bitmap are probed and logged. Headless (no
 * draws), the app hands each view its own SurfaceTexture. Then it times 1080x1920 GL frames
 * with the read back and into a pbuffer (finished), and the frame copy a TextureView draw
 * makes, and reads a GL frame back through an RGBA_8888 ImageReader's Surface.
 */
public class TextureActivity extends Activity {
    static final String TAG = MainActivity.TAG;
    static final int PURPLE = 0xff6a1b9a;
    static final int YELLOW = 0xfffdd835;
    static final int CYAN = 0xff00838f;

    final Handler mMain = new Handler(Looper.getMainLooper());
    LinearLayout mRoot;
    TextureView mGlView;
    TextureView mCanvasView;
    int mDone;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mRoot = new LinearLayout(this);
        mRoot.setOrientation(LinearLayout.VERTICAL);
        mRoot.setBackgroundColor(0xfffafafa);
        final int w = 300;
        final int h = 200;

        mGlView = new TextureView(this);
        mGlView.setSurfaceTextureListener(new Listener("gl") {
            @Override
            void start(SurfaceTexture st, int width, int height) {
                new Thread(() -> renderGl(st, width, height), "gl-texture").start();
            }
        });
        LinearLayout.LayoutParams top = new LinearLayout.LayoutParams(w, h);
        top.setMargins(20, 20, 0, 0);
        mRoot.addView(mGlView, top);

        mCanvasView = new TextureView(this);
        Matrix squeeze = new Matrix();
        squeeze.setScale(0.5f, 1f);
        mCanvasView.setTransform(squeeze);
        mCanvasView.setSurfaceTextureListener(new Listener("canvas") {
            @Override
            void start(SurfaceTexture st, int width, int height) {
                new Thread(() -> renderCanvas(), "canvas-texture").start();
            }
        });
        LinearLayout.LayoutParams bottom = new LinearLayout.LayoutParams(w, h);
        bottom.setMargins(20, 20, 0, 0);
        mRoot.addView(mCanvasView, bottom);
        setContentView(mRoot);

        if (System.getProperty("droiduin.headless") != null) {
            for (TextureView v : new TextureView[] {mGlView, mCanvasView}) {
                SurfaceTexture st = new SurfaceTexture(false);
                st.setDefaultBufferSize(w, h);
                v.setSurfaceTexture(st);
                ((Listener) v.getSurfaceTextureListener()).start(st, w, h);
            }
        }
    }

    abstract class Listener implements TextureView.SurfaceTextureListener {
        final String name;
        boolean updated;

        Listener(String name) {
            this.name = name;
        }

        abstract void start(SurfaceTexture st, int width, int height);

        @Override
        public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
            Log.d(TAG, "texture " + name + " available " + width + "x" + height);
            start(st, width, height);
        }

        @Override
        public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
        }

        @Override
        public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(SurfaceTexture st) {
            if (!updated) {
                updated = true;
                Log.d(TAG, "texture " + name + " updated");
            }
        }
    }

    /** Thirty frames through EGL14 on the view's SurfaceTexture. */
    void renderGl(SurfaceTexture st, int width, int height) {
        Gl gl = new Gl(st, 0, 0);
        for (int i = 0; i < 30; i++) {
            gl.frame(width, height);
        }
        Log.d(TAG, "texture gl swapped 30 frames, error 0x"
                + Integer.toHexString(GLES20.glGetError()));
        gl.release();
        producerDone();
    }

    void renderCanvas() {
        for (int i = 0; i < 5; i++) {
            Canvas c = mCanvasView.lockCanvas();
            if (c == null) {
                Log.e(TAG, "texture canvas lock failed");
                break;
            }
            c.drawColor(CYAN);
            mCanvasView.unlockCanvasAndPost(c);
        }
        Log.d(TAG, "texture canvas posted");
        producerDone();
    }

    void producerDone() {
        mMain.post(() -> {
            if (++mDone == 2) {
                // Let the frame callbacks (and live draws) land first.
                mMain.postDelayed(this::check, 300);
            }
        });
    }

    void check() {
        Bitmap gl = mGlView.getBitmap();
        Bitmap canvas = mCanvasView.getBitmap();
        Log.d(TAG, "texture gl bitmap " + gl.getWidth() + "x" + gl.getHeight() + " top "
                + hex(gl.getPixel(150, 50)) + " bottom " + hex(gl.getPixel(150, 150)));
        Log.d(TAG, "texture canvas bitmap center " + hex(canvas.getPixel(150, 100)));
        Bitmap tree = Bitmap.createBitmap(mRoot.getWidth(), mRoot.getHeight(),
                Bitmap.Config.ARGB_8888);
        mRoot.draw(new Canvas(tree));
        Log.d(TAG, "texture tree gl " + hex(tree.getPixel(170, 70)) + " "
                + hex(tree.getPixel(170, 170)) + " canvas left " + hex(tree.getPixel(95, 340))
                + " right " + hex(tree.getPixel(245, 340)));
        new Thread(this::time, "texture-timing").start();
    }

    /** 1080x1920 GL frames into a SurfaceTexture (read back) vs a pbuffer; the frame copy. */
    void time() {
        final int w = 1080;
        final int h = 1920;
        SurfaceTexture st = new SurfaceTexture(false);
        st.setDefaultBufferSize(w, h);
        long[] us = new long[2];
        String renderer = null;
        for (int k = 0; k < 2; k++) {
            Gl gl = k == 0 ? new Gl(st, 0, 0) : new Gl(null, w, h);
            for (int i = 0; i < 5; i++) {
                gl.frame(w, h);
            }
            long t = System.nanoTime();
            for (int i = 0; i < 30; i++) {
                gl.frame(w, h);
                if (k == 1) {
                    GLES20.glFinish(); // as the read back waits for the frame
                }
            }
            us[k] = (System.nanoTime() - t) / 30000;
            if (k == 0) {
                renderer = GLES20.glGetString(GLES20.GL_RENDERER);
            }
            gl.release();
        }
        Bitmap frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        // Framework-internal handles (not in android.jar).
        long handle = internalHandle(st);
        long bitmap = internalHandle(frame);
        Subsurface.copyFrame(handle, bitmap, true);
        long t = System.nanoTime();
        for (int i = 0; i < 30; i++) {
            Subsurface.copyFrame(handle, bitmap, true);
        }
        long copyUs = (System.nanoTime() - t) / 30000;
        st.release();
        readGlFrame();
        Log.i(TAG, "texture 1080x1920: GL frame + read back " + us[0] + " us, pbuffer frame "
                + us[1] + " us (finished), frame copy into the view's bitmap " + copyUs + " us ("
                + renderer + ")");
        Log.d(TAG, "texture done");
    }

    /** A GL frame read back through an RGBA ImageReader's Surface, as camera effects do. */
    void readGlFrame() {
        final int w = 64;
        final int h = 48;
        ImageReader reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 1);
        Gl gl = new Gl(reader.getSurface(), 0, 0);
        gl.frame(w, h);
        gl.release();
        Image image = reader.acquireLatestImage();
        if (image == null) {
            Log.e(TAG, "texture reader got no image");
        } else {
            Image.Plane plane = image.getPlanes()[0];
            java.nio.ByteBuffer b = plane.getBuffer();
            int stride = plane.getRowStride();
            Log.d(TAG, "texture reader " + image.getWidth() + "x" + image.getHeight()
                    + " pixel stride " + plane.getPixelStride() + " row stride " + stride
                    + " top " + rgba(b, stride * (h / 4) + 4 * (w / 2))
                    + " bottom " + rgba(b, stride * (3 * h / 4) + 4 * (w / 2)));
            image.close();
        }
        reader.close();
    }

    static String rgba(java.nio.ByteBuffer b, int at) {
        return String.format("#%02x%02x%02x%02x", b.get(at) & 0xff, b.get(at + 1) & 0xff,
                b.get(at + 2) & 0xff, b.get(at + 3) & 0xff);
    }

    static long internalHandle(Object o) {
        try {
            return (Long) o.getClass().getMethod("nativeHandle").invoke(o);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    static String hex(int argb) {
        return String.format("#%06x", argb & 0xffffff);
    }

    /**
     * An EGL14 context on the window surface of a SurfaceTexture or Surface, or a w x h
     * pbuffer.
     */
    static final class Gl {
        final EGLDisplay dpy;
        final EGLContext ctx;
        final EGLSurface surface;

        Gl(Object st, int w, int h) {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] version = new int[2];
            EGL14.eglInitialize(dpy, version, 0, version, 1);
            int[] attrs = {
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, st != null ? EGL14.EGL_WINDOW_BIT
                        : EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE,
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] n = new int[1];
            EGL14.eglChooseConfig(dpy, attrs, 0, configs, 0, 1, n, 0);
            ctx = EGL14.eglCreateContext(dpy, configs[0], EGL14.EGL_NO_CONTEXT,
                    new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            surface = st != null
                    ? EGL14.eglCreateWindowSurface(dpy, configs[0], st,
                            new int[] {EGL14.EGL_NONE}, 0)
                    : EGL14.eglCreatePbufferSurface(dpy, configs[0],
                            new int[] {EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE},
                            0);
            if (surface == EGL14.EGL_NO_SURFACE) {
                Log.e(TAG, "texture eglCreate*Surface error 0x"
                        + Integer.toHexString(EGL14.eglGetError()));
            }
            EGL14.eglMakeCurrent(dpy, surface, surface, ctx);
            EGL14.eglSwapInterval(dpy, 0);
        }

        /** Purple, the top half yellow (GL scissor rects start at the bottom). */
        void frame(int w, int h) {
            GLES20.glViewport(0, 0, w, h);
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
            clear(PURPLE);
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST);
            GLES20.glScissor(0, h / 2, w, h - h / 2);
            clear(YELLOW);
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
            EGL14.eglSwapBuffers(dpy, surface);
        }

        static void clear(int argb) {
            GLES20.glClearColor((argb >> 16 & 0xff) / 255f, (argb >> 8 & 0xff) / 255f,
                    (argb & 0xff) / 255f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        }

        void release() {
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(dpy, surface);
            EGL14.eglDestroyContext(dpy, ctx);
        }
    }
}
