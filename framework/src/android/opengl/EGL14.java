/*
** Copyright 2012, The Android Open Source Project
**
** Licensed under the Apache License, Version 2.0 (the "License");
** you may not use this file except in compliance with the License.
** You may obtain a copy of the License at
**
**     http://www.apache.org/licenses/LICENSE-2.0
**
** Unless required by applicable law or agreed to in writing, software
** distributed under the License is distributed on an "AS IS" BASIS,
** WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
** See the License for the specific language governing permissions and
** limitations under the License.
*/

// This source file is automatically generated

// Derived from AOSP frameworks/base/opengl/java/android/opengl/EGL14.java @ android-15.0.0_r36
package android.opengl;

import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

/**
 * EGL 1.4
 *
 */
public class EGL14 {
    static {
        droiduin.Native.bind(EGL14.class);
    }


public static final int EGL_DEFAULT_DISPLAY            = 0;
public static EGLContext EGL_NO_CONTEXT                = null;
public static EGLDisplay EGL_NO_DISPLAY                = null;
public static EGLSurface EGL_NO_SURFACE                = null;

public static final int EGL_FALSE                          = 0;
public static final int EGL_TRUE                           = 1;
public static final int EGL_SUCCESS                        = 0x3000;
public static final int EGL_NOT_INITIALIZED                = 0x3001;
public static final int EGL_BAD_ACCESS                     = 0x3002;
public static final int EGL_BAD_ALLOC                      = 0x3003;
public static final int EGL_BAD_ATTRIBUTE                  = 0x3004;
public static final int EGL_BAD_CONFIG                     = 0x3005;
public static final int EGL_BAD_CONTEXT                    = 0x3006;
public static final int EGL_BAD_CURRENT_SURFACE            = 0x3007;
public static final int EGL_BAD_DISPLAY                    = 0x3008;
public static final int EGL_BAD_MATCH                      = 0x3009;
public static final int EGL_BAD_NATIVE_PIXMAP              = 0x300A;
public static final int EGL_BAD_NATIVE_WINDOW              = 0x300B;
public static final int EGL_BAD_PARAMETER                  = 0x300C;
public static final int EGL_BAD_SURFACE                    = 0x300D;
public static final int EGL_CONTEXT_LOST                   = 0x300E;
public static final int EGL_BUFFER_SIZE                    = 0x3020;
public static final int EGL_ALPHA_SIZE                     = 0x3021;
public static final int EGL_BLUE_SIZE                      = 0x3022;
public static final int EGL_GREEN_SIZE                     = 0x3023;
public static final int EGL_RED_SIZE                       = 0x3024;
public static final int EGL_DEPTH_SIZE                     = 0x3025;
public static final int EGL_STENCIL_SIZE                   = 0x3026;
public static final int EGL_CONFIG_CAVEAT                  = 0x3027;
public static final int EGL_CONFIG_ID                      = 0x3028;
public static final int EGL_LEVEL                          = 0x3029;
public static final int EGL_MAX_PBUFFER_HEIGHT             = 0x302A;
public static final int EGL_MAX_PBUFFER_PIXELS             = 0x302B;
public static final int EGL_MAX_PBUFFER_WIDTH              = 0x302C;
public static final int EGL_NATIVE_RENDERABLE              = 0x302D;
public static final int EGL_NATIVE_VISUAL_ID               = 0x302E;
public static final int EGL_NATIVE_VISUAL_TYPE             = 0x302F;
public static final int EGL_SAMPLES                        = 0x3031;
public static final int EGL_SAMPLE_BUFFERS                 = 0x3032;
public static final int EGL_SURFACE_TYPE                   = 0x3033;
public static final int EGL_TRANSPARENT_TYPE               = 0x3034;
public static final int EGL_TRANSPARENT_BLUE_VALUE         = 0x3035;
public static final int EGL_TRANSPARENT_GREEN_VALUE        = 0x3036;
public static final int EGL_TRANSPARENT_RED_VALUE          = 0x3037;
public static final int EGL_NONE                           = 0x3038;
public static final int EGL_BIND_TO_TEXTURE_RGB            = 0x3039;
public static final int EGL_BIND_TO_TEXTURE_RGBA           = 0x303A;
public static final int EGL_MIN_SWAP_INTERVAL              = 0x303B;
public static final int EGL_MAX_SWAP_INTERVAL              = 0x303C;
public static final int EGL_LUMINANCE_SIZE                 = 0x303D;
public static final int EGL_ALPHA_MASK_SIZE                = 0x303E;
public static final int EGL_COLOR_BUFFER_TYPE              = 0x303F;
public static final int EGL_RENDERABLE_TYPE                = 0x3040;
public static final int EGL_MATCH_NATIVE_PIXMAP            = 0x3041;
public static final int EGL_CONFORMANT                     = 0x3042;
public static final int EGL_SLOW_CONFIG                    = 0x3050;
public static final int EGL_NON_CONFORMANT_CONFIG          = 0x3051;
public static final int EGL_TRANSPARENT_RGB                = 0x3052;
public static final int EGL_RGB_BUFFER                     = 0x308E;
public static final int EGL_LUMINANCE_BUFFER               = 0x308F;
public static final int EGL_NO_TEXTURE                     = 0x305C;
public static final int EGL_TEXTURE_RGB                    = 0x305D;
public static final int EGL_TEXTURE_RGBA                   = 0x305E;
public static final int EGL_TEXTURE_2D                     = 0x305F;
public static final int EGL_PBUFFER_BIT                    = 0x0001;
public static final int EGL_PIXMAP_BIT                     = 0x0002;
public static final int EGL_WINDOW_BIT                     = 0x0004;
public static final int EGL_VG_COLORSPACE_LINEAR_BIT       = 0x0020;
public static final int EGL_VG_ALPHA_FORMAT_PRE_BIT        = 0x0040;
public static final int EGL_MULTISAMPLE_RESOLVE_BOX_BIT    = 0x0200;
public static final int EGL_SWAP_BEHAVIOR_PRESERVED_BIT    = 0x0400;
public static final int EGL_OPENGL_ES_BIT                  = 0x0001;
public static final int EGL_OPENVG_BIT                     = 0x0002;
public static final int EGL_OPENGL_ES2_BIT                 = 0x0004;
public static final int EGL_OPENGL_BIT                     = 0x0008;
public static final int EGL_VENDOR                         = 0x3053;
public static final int EGL_VERSION                        = 0x3054;
public static final int EGL_EXTENSIONS                     = 0x3055;
public static final int EGL_CLIENT_APIS                    = 0x308D;
public static final int EGL_HEIGHT                         = 0x3056;
public static final int EGL_WIDTH                          = 0x3057;
public static final int EGL_LARGEST_PBUFFER                = 0x3058;
public static final int EGL_TEXTURE_FORMAT                 = 0x3080;
public static final int EGL_TEXTURE_TARGET                 = 0x3081;
public static final int EGL_MIPMAP_TEXTURE                 = 0x3082;
public static final int EGL_MIPMAP_LEVEL                   = 0x3083;
public static final int EGL_RENDER_BUFFER                  = 0x3086;
public static final int EGL_VG_COLORSPACE                  = 0x3087;
public static final int EGL_VG_ALPHA_FORMAT                = 0x3088;
public static final int EGL_HORIZONTAL_RESOLUTION          = 0x3090;
public static final int EGL_VERTICAL_RESOLUTION            = 0x3091;
public static final int EGL_PIXEL_ASPECT_RATIO             = 0x3092;
public static final int EGL_SWAP_BEHAVIOR                  = 0x3093;
public static final int EGL_MULTISAMPLE_RESOLVE            = 0x3099;
public static final int EGL_BACK_BUFFER                    = 0x3084;
public static final int EGL_SINGLE_BUFFER                  = 0x3085;
public static final int EGL_VG_COLORSPACE_sRGB             = 0x3089;
public static final int EGL_VG_COLORSPACE_LINEAR           = 0x308A;
public static final int EGL_VG_ALPHA_FORMAT_NONPRE         = 0x308B;
public static final int EGL_VG_ALPHA_FORMAT_PRE            = 0x308C;
public static final int EGL_DISPLAY_SCALING                = 10000;
public static final int EGL_BUFFER_PRESERVED               = 0x3094;
public static final int EGL_BUFFER_DESTROYED               = 0x3095;
public static final int EGL_OPENVG_IMAGE                   = 0x3096;
public static final int EGL_CONTEXT_CLIENT_TYPE            = 0x3097;
public static final int EGL_CONTEXT_CLIENT_VERSION         = 0x3098;
public static final int EGL_MULTISAMPLE_RESOLVE_DEFAULT    = 0x309A;
public static final int EGL_MULTISAMPLE_RESOLVE_BOX        = 0x309B;
public static final int EGL_OPENGL_ES_API                  = 0x30A0;
public static final int EGL_OPENVG_API                     = 0x30A1;
public static final int EGL_OPENGL_API                     = 0x30A2;
public static final int EGL_DRAW                           = 0x3059;
public static final int EGL_READ                           = 0x305A;
public static final int EGL_CORE_NATIVE_ENGINE             = 0x305B;

    // Droiduin: the natives (Rust natives/egl.rs) take and return raw handles; this class
    // wraps them, as AOSP's JNI glue does. A window surface is made on the Surface's native
    // subsurface; SurfaceTexture windows are not supported.

    static {
        EGL_NO_CONTEXT = new EGLContext(0);
        EGL_NO_DISPLAY = new EGLDisplay(0);
        EGL_NO_SURFACE = new EGLSurface(0);
    }

    private static long h(EGLObjectHandle o) {
        return o == null ? 0 : o.getNativeHandle();
    }

    static EGLDisplay display(long h) {
        return h == 0 ? EGL_NO_DISPLAY : new EGLDisplay(h);
    }

    static EGLContext context(long h) {
        return h == 0 ? EGL_NO_CONTEXT : new EGLContext(h);
    }

    static EGLSurface surface(long h) {
        return h == 0 ? EGL_NO_SURFACE : new EGLSurface(h);
    }

    private static void checkOut(int[] a, int offset, int needed, String name) {
        if (a == null) {
            throw new IllegalArgumentException(name + " == null");
        }
        if (offset < 0) {
            throw new IllegalArgumentException(name + "Offset < 0");
        }
        if (a.length - offset < needed) {
            throw new IllegalArgumentException("length - " + name + "Offset < " + needed + " < needed");
        }
    }

    /** One value out of a native call into {@code value[offset]}. */
    private static boolean one(boolean ok, int[] tmp, int[] value, int offset) {
        if (ok) {
            value[offset] = tmp[0];
        }
        return ok;
    }

    public static int eglGetError() {
        return nGetError();
    }

    public static EGLDisplay eglGetDisplay(int display_id) {
        return display(nGetDisplay(display_id));
    }

    /**
     * {@hide}
     */
    public static EGLDisplay eglGetDisplay(long display_id) {
        return display(nGetDisplay(display_id));
    }

    public static boolean eglInitialize(EGLDisplay dpy, int[] major, int majorOffset,
            int[] minor, int minorOffset) {
        checkOut(major, majorOffset, 1, "major");
        checkOut(minor, minorOffset, 1, "minor");
        int[] v = new int[2];
        if (!nInitialize(h(dpy), v)) {
            return false;
        }
        major[majorOffset] = v[0];
        minor[minorOffset] = v[1];
        return true;
    }

    public static boolean eglTerminate(EGLDisplay dpy) {
        return nTerminate(h(dpy));
    }

    public static String eglQueryString(EGLDisplay dpy, int name) {
        return nQueryString(h(dpy), name);
    }

    private static boolean configsOut(boolean ok, long[] handles, EGLConfig[] configs,
            int configsOffset, int[] count, int[] num_config, int num_configOffset) {
        if (!ok) {
            return false;
        }
        if (configs != null) {
            for (int i = 0; i < count[0] && i < handles.length; i++) {
                configs[configsOffset + i] = handles[i] == 0 ? null : new EGLConfig(handles[i]);
            }
        }
        num_config[num_configOffset] = count[0];
        return true;
    }

    public static boolean eglGetConfigs(EGLDisplay dpy, EGLConfig[] configs, int configsOffset,
            int config_size, int[] num_config, int num_configOffset) {
        checkOut(num_config, num_configOffset, 1, "num_config");
        long[] handles = configs == null ? null : new long[checkConfigs(configs, configsOffset, config_size)];
        int[] count = new int[1];
        return configsOut(nGetConfigs(h(dpy), handles, handles == null ? 0 : handles.length, count),
                handles, configs, configsOffset, count, num_config, num_configOffset);
    }

    private static int checkConfigs(EGLConfig[] configs, int offset, int size) {
        if (offset < 0) {
            throw new IllegalArgumentException("configsOffset < 0");
        }
        if (configs.length - offset < size) {
            throw new IllegalArgumentException("length - configsOffset < config_size < needed");
        }
        return Math.max(size, 0);
    }

    public static boolean eglChooseConfig(EGLDisplay dpy, int[] attrib_list,
            int attrib_listOffset, EGLConfig[] configs, int configsOffset, int config_size,
            int[] num_config, int num_configOffset) {
        if (attrib_list == null) {
            throw new IllegalArgumentException("attrib_list == null");
        }
        checkOut(num_config, num_configOffset, 1, "num_config");
        long[] handles = configs == null ? null : new long[checkConfigs(configs, configsOffset, config_size)];
        int[] count = new int[1];
        return configsOut(nChooseConfig(h(dpy), attrib_list, attrib_listOffset, handles,
                handles == null ? 0 : handles.length, count),
                handles, configs, configsOffset, count, num_config, num_configOffset);
    }

    public static boolean eglGetConfigAttrib(EGLDisplay dpy, EGLConfig config, int attribute,
            int[] value, int offset) {
        checkOut(value, offset, 1, "value");
        int[] v = new int[1];
        return one(nGetConfigAttrib(h(dpy), h(config), attribute, v), v, value, offset);
    }

    public static EGLSurface eglCreateWindowSurface(EGLDisplay dpy,
        EGLConfig config,
        Object win,
        int[] attrib_list,
        int offset
    ){
        Surface sur = null;
        if (win instanceof SurfaceView) {
            SurfaceView surfaceView = (SurfaceView)win;
            sur = surfaceView.getHolder().getSurface();
        } else if (win instanceof SurfaceHolder) {
            SurfaceHolder holder = (SurfaceHolder)win;
            sur = holder.getSurface();
        } else if (win instanceof Surface) {
            sur = (Surface) win;
        } else if (win instanceof android.graphics.SurfaceTexture) {
            // A TextureView's: the EGL surface keeps its own reference to the native surface.
            Surface texture = new Surface((android.graphics.SurfaceTexture) win);
            try {
                return surface(nCreateWindowSurface(h(dpy), h(config), texture.nativeHandle(),
                        attrib_list, offset));
            } finally {
                texture.release();
            }
        }
        if (sur == null) {
            throw new java.lang.UnsupportedOperationException(
                "eglCreateWindowSurface() can only be called with an instance of " +
                "Surface, SurfaceView, SurfaceTexture or SurfaceHolder");
        }
        long handle = sur.nativeHandle();
        if (handle == 0) {
            // EGL_BAD_NATIVE_WINDOW follows; apps often swallow it (a missing GPU output).
            android.util.Log.w("EGL14", "eglCreateWindowSurface on " + sur
                    + " with no native surface (consumer " + sur.consumer() + ")");
        }
        return surface(nCreateWindowSurface(h(dpy), h(config), handle, attrib_list, offset));
    }

    public static EGLSurface eglCreatePbufferSurface(EGLDisplay dpy, EGLConfig config,
            int[] attrib_list, int offset) {
        return surface(nCreatePbufferSurface(h(dpy), h(config), attrib_list, offset));
    }

    @Deprecated
    public static EGLSurface eglCreatePixmapSurface(EGLDisplay dpy, EGLConfig config,
            int pixmap, int[] attrib_list, int offset) {
        throw new java.lang.UnsupportedOperationException("eglCreatePixmapSurface");
    }

    public static boolean eglDestroySurface(EGLDisplay dpy, EGLSurface surface) {
        return nDestroySurface(h(dpy), h(surface));
    }

    public static boolean eglQuerySurface(EGLDisplay dpy, EGLSurface surface, int attribute,
            int[] value, int offset) {
        checkOut(value, offset, 1, "value");
        int[] v = new int[1];
        return one(nQuerySurface(h(dpy), h(surface), attribute, v), v, value, offset);
    }

    public static boolean eglBindAPI(int api) {
        return nBindAPI(api);
    }

    public static int eglQueryAPI() {
        return nQueryAPI();
    }

    public static boolean eglWaitClient() {
        return nWaitClient();
    }

    public static boolean eglReleaseThread() {
        return nReleaseThread();
    }

    public static EGLSurface eglCreatePbufferFromClientBuffer(EGLDisplay dpy, int buftype,
            int buffer, EGLConfig config, int[] attrib_list, int offset) {
        throw new java.lang.UnsupportedOperationException("eglCreatePbufferFromClientBuffer");
    }

    /**
     * {@hide}
     */
    public static EGLSurface eglCreatePbufferFromClientBuffer(EGLDisplay dpy, int buftype,
            long buffer, EGLConfig config, int[] attrib_list, int offset) {
        throw new java.lang.UnsupportedOperationException("eglCreatePbufferFromClientBuffer");
    }

    public static boolean eglSurfaceAttrib(EGLDisplay dpy, EGLSurface surface, int attribute,
            int value) {
        return nSurfaceAttrib(h(dpy), h(surface), attribute, value);
    }

    public static boolean eglBindTexImage(EGLDisplay dpy, EGLSurface surface, int buffer) {
        throw new java.lang.UnsupportedOperationException("eglBindTexImage");
    }

    public static boolean eglReleaseTexImage(EGLDisplay dpy, EGLSurface surface, int buffer) {
        throw new java.lang.UnsupportedOperationException("eglReleaseTexImage");
    }

    public static boolean eglSwapInterval(EGLDisplay dpy, int interval) {
        return nSwapInterval(h(dpy), interval);
    }

    public static EGLContext eglCreateContext(EGLDisplay dpy, EGLConfig config,
            EGLContext share_context, int[] attrib_list, int offset) {
        return context(nCreateContext(h(dpy), h(config), h(share_context), attrib_list, offset));
    }

    public static boolean eglDestroyContext(EGLDisplay dpy, EGLContext ctx) {
        return nDestroyContext(h(dpy), h(ctx));
    }

    public static boolean eglMakeCurrent(EGLDisplay dpy, EGLSurface draw, EGLSurface read,
            EGLContext ctx) {
        return nMakeCurrent(h(dpy), h(draw), h(read), h(ctx));
    }

    public static EGLContext eglGetCurrentContext() {
        return context(nGetCurrentContext());
    }

    public static EGLSurface eglGetCurrentSurface(int readdraw) {
        return surface(nGetCurrentSurface(readdraw));
    }

    public static EGLDisplay eglGetCurrentDisplay() {
        return display(nGetCurrentDisplay());
    }

    public static boolean eglQueryContext(EGLDisplay dpy, EGLContext ctx, int attribute,
            int[] value, int offset) {
        checkOut(value, offset, 1, "value");
        int[] v = new int[1];
        return one(nQueryContext(h(dpy), h(ctx), attribute, v), v, value, offset);
    }

    public static boolean eglWaitGL() {
        return nWaitGL();
    }

    public static boolean eglWaitNative(int engine) {
        return nWaitNative(engine);
    }

    public static boolean eglSwapBuffers(EGLDisplay dpy, EGLSurface surface) {
        return nSwapBuffers(h(dpy), h(surface));
    }

    public static boolean eglCopyBuffers(EGLDisplay dpy, EGLSurface surface, int target) {
        throw new java.lang.UnsupportedOperationException("eglCopyBuffers");
    }

    private static native int nGetError();
    private static native long nGetDisplay(long nativeDisplay);
    private static native boolean nInitialize(long dpy, int[] version);
    private static native boolean nTerminate(long dpy);
    private static native String nQueryString(long dpy, int name);
    private static native boolean nGetConfigs(long dpy, long[] configs, int size, int[] num);
    private static native boolean nChooseConfig(long dpy, int[] attribs, int offset,
            long[] configs, int size, int[] num);
    private static native boolean nGetConfigAttrib(long dpy, long config, int attr, int[] out);
    private static native long nCreateWindowSurface(long dpy, long config, long surface,
            int[] attribs, int offset);
    private static native long nCreatePbufferSurface(long dpy, long config, int[] attribs,
            int offset);
    private static native boolean nDestroySurface(long dpy, long surface);
    private static native boolean nQuerySurface(long dpy, long surface, int attr, int[] out);
    private static native boolean nBindAPI(int api);
    private static native int nQueryAPI();
    private static native boolean nWaitClient();
    private static native boolean nReleaseThread();
    private static native boolean nSurfaceAttrib(long dpy, long surface, int attr, int value);
    private static native boolean nSwapInterval(long dpy, int interval);
    private static native long nCreateContext(long dpy, long config, long share, int[] attribs,
            int offset);
    private static native boolean nDestroyContext(long dpy, long ctx);
    private static native boolean nMakeCurrent(long dpy, long draw, long read, long ctx);
    private static native long nGetCurrentContext();
    private static native long nGetCurrentSurface(int readdraw);
    private static native long nGetCurrentDisplay();
    private static native boolean nQueryContext(long dpy, long ctx, int attr, int[] out);
    private static native boolean nWaitGL();
    private static native boolean nWaitNative(int engine);
    private static native boolean nSwapBuffers(long dpy, long surface);
    private static native boolean nPresentationTime(long surface, long nsecs);

    /** {@code EGLExt.eglPresentationTimeANDROID}: stamps the surface's next frame. */
    static boolean presentationTime(EGLSurface surface, long nsecs) {
        return nPresentationTime(h(surface), nsecs);
    }
}
