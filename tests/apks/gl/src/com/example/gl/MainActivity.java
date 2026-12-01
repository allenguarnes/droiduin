package com.example.gl;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.LinearLayout;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Top: a SurfaceView a background thread fills with blue (#1565c0) through lockCanvas.
 * Bottom: a GLSurfaceView (GLES 2) that clears to green (#2e7d32) and draws a triangle
 * textured from an orange (#ff9800) Bitmap uploaded with GLUtils, then reads its center and
 * corner pixels back with glReadPixels and logs them. Space hides the SurfaceView (its
 * surface is destroyed) and the GLSurfaceView moves up into its place. With -Dgl.texture=1 it
 * opens {@link TextureActivity} instead, with -Dgl.es1=1 {@link Gles1Activity}, with
 * -Dgl.clip=1 {@link ClipActivity}, with -Dgl.alpha=1 {@link AlphaActivity}, with -Dgl.stale=1
 * {@link StaleLayerActivity}, with -Dgl.hardware=1 {@link HardwareActivity}.
 *
 * <p>Surface callbacks, onStop/onRestart and, after a surface comes back, the GL view's first
 * frame are logged, numbered, so a hidden window (its surfaces destroyed while stopped) can be
 * followed: {@code gl frames} at each GL surface callback show nothing was drawn in between.
 */
public class MainActivity extends Activity {
    static final String TAG = "Gl";
    SurfaceView canvasView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (System.getProperty("gl.texture") != null) {
            startActivity(new Intent(this, TextureActivity.class));
            finish();
            return;
        }
        if (System.getProperty("gl.clip") != null) {
            startActivity(new Intent(this, ClipActivity.class));
            finish();
            return;
        }
        if (System.getProperty("gl.alpha") != null) {
            startActivity(new Intent(this, AlphaActivity.class));
            finish();
            return;
        }
        if (System.getProperty("gl.stale") != null) {
            startActivity(new Intent(this, StaleLayerActivity.class));
            finish();
            return;
        }
        if (System.getProperty("gl.hardware") != null) {
            startActivity(new Intent(this, HardwareActivity.class));
            finish();
            return;
        }
        if (System.getProperty("gl.es1") != null) {
            startActivity(new Intent(this, Gles1Activity.class));
            finish();
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xfffafafa);
        int w = dp(300);
        int h = dp(200);

        canvasView = new SurfaceView(this);
        canvasView.getHolder().addCallback(new CanvasCallback(canvasView));
        LinearLayout.LayoutParams top = new LinearLayout.LayoutParams(w, h);
        top.setMargins(dp(20), dp(20), 0, 0);
        root.addView(canvasView, top);

        GLSurfaceView glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(2);
        final Renderer renderer = new Renderer();
        glView.setRenderer(renderer);
        // Added after GLSurfaceView's own: its GL thread let go of the surface before this runs.
        glView.getHolder().addCallback(new SurfaceHolder.Callback() {
            int created;
            int destroyed;

            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                Log.d(TAG, "gl surfaceCreated #" + ++created + ", gl frames " + renderer.frames);
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                Log.d(TAG, "gl surfaceDestroyed #" + ++destroyed + ", gl frames "
                        + renderer.frames);
            }
        });
        // -Dgl.continuous=1 (droiduin -J): render continuously and log frame pacing.
        glView.setRenderMode("1".equals(System.getProperty("gl.continuous"))
                ? GLSurfaceView.RENDERMODE_CONTINUOUSLY : GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        LinearLayout.LayoutParams bottom = new LinearLayout.LayoutParams(w, h);
        bottom.setMargins(dp(20), dp(20), 0, 0);
        root.addView(glView, bottom);
        setContentView(root);
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(TAG, "onStop");
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        Log.d(TAG, "onRestart");
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_SPACE) {
            canvasView.setVisibility(View.GONE);
            Log.d(TAG, "canvas hidden");
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    /** Draws a few blue frames from its own thread once the surface exists. */
    static final class CanvasCallback implements SurfaceHolder.Callback {
        final SurfaceView view;
        Thread thread;
        int created;

        CanvasCallback(SurfaceView view) {
            this.view = view;
        }

        @Override
        public void surfaceCreated(final SurfaceHolder holder) {
            Log.d(TAG, "canvas surfaceCreated " + holder.getSurface().isValid() + " #"
                    + ++created);
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    long start = System.nanoTime();
                    int frames = 0;
                    for (int i = 0; i < 30; i++) {
                        Canvas c = holder.lockCanvas();
                        if (c == null) {
                            break;
                        }
                        c.drawColor(0xff1565c0);
                        holder.unlockCanvasAndPost(c);
                        frames++;
                    }
                    long us = (System.nanoTime() - start) / 1000;
                    Log.d(TAG, "canvas posted " + frames + " frames, " + (us / Math.max(1, frames))
                            + " us/frame");
                    Log.d(TAG, "canvas center " + probe(view));
                }
            }, "canvas-draw");
            thread.start();
        }

        @Override
        public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            Log.d(TAG, "canvas surfaceChanged " + width + "x" + height);
        }

        @Override
        public void surfaceDestroyed(SurfaceHolder holder) {
            Log.d(TAG, "canvas surfaceDestroyed");
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** The headless surface's last frame center (droiduin's self-test hook), as #rrggbb. */
    static String probe(SurfaceView view) {
        try {
            int argb = (Integer) SurfaceView.class.getMethod("probeCenterPixel").invoke(view);
            return String.format("#%06x", argb & 0xffffff);
        } catch (ReflectiveOperationException e) {
            return "n/a";
        }
    }

    static final class Renderer implements GLSurfaceView.Renderer {
        static final String VS = "attribute vec2 pos;\n"
                + "varying vec2 uv;\n"
                + "void main() { uv = pos * 0.5 + 0.5; gl_Position = vec4(pos, 0.0, 1.0); }\n";
        static final String FS = "precision mediump float;\n"
                + "varying vec2 uv;\n"
                + "uniform sampler2D tex;\n"
                + "void main() { gl_FragColor = texture2D(tex, uv); }\n";
        final FloatBuffer triangle = ByteBuffer.allocateDirect(6 * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
                .put(new float[] {-0.8f, -0.8f, 0.8f, -0.8f, 0f, 0.8f});
        int program;
        int width;
        int height;
        volatile int frames;
        long last;
        /** onSurfaceChanged calls, and whether a frame was drawn since the last one. */
        int changes;
        boolean drawnSinceChange;

        @Override
        public void onSurfaceCreated(GL10 gl, EGLConfig config) {
            Log.d(TAG, "gl onSurfaceCreated: " + GLES20.glGetString(GLES20.GL_VERSION) + " / "
                    + GLES20.glGetString(GLES20.GL_RENDERER));
            program = GLES20.glCreateProgram();
            GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VS));
            GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FS));
            GLES20.glBindAttribLocation(program, 0, "pos");
            GLES20.glLinkProgram(program);
            int[] ok = new int[1];
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
            if (ok[0] == 0) {
                Log.e(TAG, "link: " + GLES20.glGetProgramInfoLog(program));
            }
            int[] tex = new int[1];
            GLES20.glGenTextures(1, tex, 0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER,
                    GLES20.GL_NEAREST);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER,
                    GLES20.GL_NEAREST);
            Bitmap bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(0xffff9800);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
            Log.d(TAG, "gl texture " + tex[0] + " uploaded, error 0x"
                    + Integer.toHexString(GLES20.glGetError()));
        }

        static int shader(int type, String src) {
            int s = GLES20.glCreateShader(type);
            GLES20.glShaderSource(s, src);
            GLES20.glCompileShader(s);
            int[] ok = new int[1];
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) {
                Log.e(TAG, "compile: " + GLES20.glGetShaderInfoLog(s));
            }
            return s;
        }

        @Override
        public void onSurfaceChanged(GL10 gl, int w, int h) {
            width = w;
            height = h;
            GLES20.glViewport(0, 0, w, h);
            Log.d(TAG, "gl onSurfaceChanged " + w + "x" + h);
            changes++;
            drawnSinceChange = false;
        }

        @Override
        public void onDrawFrame(GL10 gl) {
            GLES20.glClearColor(0x2e / 255f, 0x7d / 255f, 0x32 / 255f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            GLES20.glUseProgram(program);
            triangle.position(0);
            GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, triangle);
            GLES20.glEnableVertexAttribArray(0);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "tex"), 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3);
            if (frames % 120 == 0) {
                long now = System.nanoTime();
                if (last != 0) {
                    Log.d(TAG, "gl 120 frames, " + (now - last) / 120000 + " us/frame");
                }
                last = now;
            }
            if (frames++ == 0) {
                Log.d(TAG, "gl center " + pixel(width / 2, height / 2) + " corner "
                        + pixel(2, 2) + " error 0x" + Integer.toHexString(GLES20.glGetError()));
            } else if (!drawnSinceChange && changes > 1) {
                Log.d(TAG, "gl center again " + pixel(width / 2, height / 2) + " (surface "
                        + changes + ")");
            }
            drawnSinceChange = true;
        }

        static String pixel(int x, int y) {
            ByteBuffer px = ByteBuffer.allocateDirect(4);
            GLES20.glReadPixels(x, y, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px);
            return String.format("#%02x%02x%02x", px.get(0) & 0xff, px.get(1) & 0xff,
                    px.get(2) & 0xff);
        }
    }
}
