package com.example.gl;

import android.app.Activity;
import android.opengl.GLES10;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;
import javax.microedition.khronos.opengles.GL11;

/**
 * A GLSurfaceView with the default EGL context client version (GLES 1.x), rendering through
 * the renderer's {@link GL10} object: clears to green (#2e7d32), draws a fixed-function
 * orange (#ff9800) triangle from a client vertex array (placed and colored through ES 1 only
 * single-precision and fixed-point calls), and reads its center and corner back.
 * Also checks the static {@link GLES10} binding and a GL11 query on the same context.
 */
public class Gles1Activity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        GLSurfaceView view = new GLSurfaceView(this);
        view.setRenderer(new Renderer());
        view.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        setContentView(view);
    }

    static final class Renderer implements GLSurfaceView.Renderer {
        final FloatBuffer triangle = ByteBuffer.allocateDirect(6 * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
                .put(new float[] {-0.8f, -0.8f, 0.8f, -0.8f, 0f, 0.8f});
        int width;
        int height;
        boolean logged;

        @Override
        public void onSurfaceCreated(GL10 gl, EGLConfig config) {
            String version = gl.glGetString(GL10.GL_VERSION);
            int[] maxLights = new int[1];
            ((GL11) gl).glGetIntegerv(GL11.GL_MAX_LIGHTS, maxLights, 0);
            Log.d(MainActivity.TAG, "es1 version " + version.matches("OpenGL ES(-CM)? 1\\..*")
                    + " static " + version.equals(GLES10.glGetString(GLES10.GL_VERSION))
                    + " lights " + (maxLights[0] >= 8) + " (" + version + ")");
        }

        @Override
        public void onSurfaceChanged(GL10 gl, int w, int h) {
            width = w;
            height = h;
            gl.glViewport(0, 0, w, h);
            // Projection [0, 2] and a translation by 1 cancel out, with the ES 1 only
            // single-precision and fixed-point calls: if either were dropped, the triangle
            // would miss the center.
            gl.glMatrixMode(GL10.GL_PROJECTION);
            gl.glLoadIdentity();
            gl.glOrthof(0f, 2f, 0f, 2f, -1f, 1f);
            gl.glMatrixMode(GL10.GL_MODELVIEW);
            gl.glLoadIdentity();
            gl.glTranslatex(0x10000, 0x10000, 0);
        }

        @Override
        public void onDrawFrame(GL10 gl) {
            gl.glClearColor(0x2e / 255f, 0x7d / 255f, 0x32 / 255f, 1f);
            gl.glClear(GL10.GL_COLOR_BUFFER_BIT);
            gl.glColor4x(0x10000, 0x98 * 0x10000 / 255, 0, 0x10000);
            gl.glEnableClientState(GL10.GL_VERTEX_ARRAY);
            triangle.position(0);
            gl.glVertexPointer(2, GL10.GL_FLOAT, 0, triangle);
            gl.glDrawArrays(GL10.GL_TRIANGLES, 0, 3);
            gl.glDisableClientState(GL10.GL_VERTEX_ARRAY);
            if (!logged) {
                logged = true;
                Log.d(MainActivity.TAG, "es1 center " + pixel(gl, width / 2, height / 2)
                        + " corner " + pixel(gl, 2, 2) + " error 0x"
                        + Integer.toHexString(gl.glGetError()));
                Log.i(MainActivity.TAG, "es1 GL10 calls/s " + callRate(gl));
            }
        }

        /** GL10 object calls per second (glColor4f, after a warm-up), best of 5 runs. */
        static long callRate(GL10 gl) {
            final int n = 200_000;
            long best = Long.MAX_VALUE;
            for (int run = 0; run < 6; run++) {
                long t = System.nanoTime();
                for (int i = 0; i < n; i++) {
                    gl.glColor4f(1f, 0x98 / 255f, 0f, 1f);
                }
                t = System.nanoTime() - t;
                if (run > 0) {
                    best = Math.min(best, t);
                }
            }
            return n * 1_000_000_000L / Math.max(best, 1);
        }

        static String pixel(GL10 gl, int x, int y) {
            ByteBuffer px = ByteBuffer.allocateDirect(4);
            gl.glReadPixels(x, y, 1, 1, GL10.GL_RGBA, GL10.GL_UNSIGNED_BYTE, px);
            return String.format("#%02x%02x%02x", px.get(0) & 0xff, px.get(1) & 0xff,
                    px.get(2) & 0xff);
        }
    }
}
