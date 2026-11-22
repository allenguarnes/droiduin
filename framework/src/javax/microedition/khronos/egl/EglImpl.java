package javax.microedition.khronos.egl;

import android.opengl.EGL14;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Optional;

import javax.microedition.khronos.opengles.GL;
import javax.microedition.khronos.opengles.GL10;
import javax.microedition.khronos.opengles.GL10Ext;
import javax.microedition.khronos.opengles.GL11;
import javax.microedition.khronos.opengles.GL11Ext;
import javax.microedition.khronos.opengles.GL11ExtensionPack;

/**
 * EGL 1.0 ({@code javax.microedition.khronos.egl}) over {@link EGL14}, as AOSP's
 * {@code com.google.android.gles_jni.EGLImpl} is over the same native EGL. Objects wrap the
 * EGL14 ones; the "no object" values are the {@link EGL10} singletons, which apps compare
 * by identity.
 *
 * <p>{@link EGLContext#getGL} gives a {@link GL10} (and GL11, extensions) whose calls go to the
 * static {@code android.opengl.GLES10/11} bindings of the same name, as AOSP's
 * {@code GLImpl} goes to the same native functions.
 */
final class EglImpl implements EGL11 {
    static final Ctx NO_CONTEXT = new Ctx(EGL14.EGL_NO_CONTEXT);
    static final Dpy NO_DISPLAY = new Dpy(EGL14.EGL_NO_DISPLAY);
    static final Sfc NO_SURFACE = new Sfc(EGL14.EGL_NO_SURFACE);

    static final class Dpy extends EGLDisplay {
        final android.opengl.EGLDisplay d;

        Dpy(android.opengl.EGLDisplay d) {
            this.d = d;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Dpy && ((Dpy) o).d.equals(d);
        }

        @Override
        public int hashCode() {
            return d.hashCode();
        }
    }

    static final class Ctx extends EGLContext {
        final android.opengl.EGLContext c;
        private GL mGL;

        Ctx(android.opengl.EGLContext c) {
            this.c = c;
        }

        @Override
        public GL getGL() {
            if (mGL == null) {
                mGL = gl10();
            }
            return mGL;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Ctx && ((Ctx) o).c.equals(c);
        }

        @Override
        public int hashCode() {
            return c.hashCode();
        }
    }

    static final class Sfc extends EGLSurface {
        final android.opengl.EGLSurface s;

        Sfc(android.opengl.EGLSurface s) {
            this.s = s;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Sfc && ((Sfc) o).s.equals(s);
        }

        @Override
        public int hashCode() {
            return s.hashCode();
        }
    }

    static final class Cfg extends EGLConfig {
        final android.opengl.EGLConfig c;

        Cfg(android.opengl.EGLConfig c) {
            this.c = c;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Cfg && ((Cfg) o).c.equals(c);
        }

        @Override
        public int hashCode() {
            return c.hashCode();
        }
    }

    /**
     * The static binding each GL interface method forwards to: the same name and parameters in
     * GLES11 (which inherits GLES10's), GLES11Ext or GLES10Ext; GL11ExtensionPack's unsuffixed
     * names are GLES11Ext's {@code OES} ones. Null when there is none.
     */
    private static final java.util.concurrent.ConcurrentHashMap<Method, Optional<Method>>
            TARGETS = new java.util.concurrent.ConcurrentHashMap<>();

    private static Optional<Method> target(Method m) {
        Class<?>[] types = m.getParameterTypes();
        for (Class<?> c : new Class<?>[] {android.opengl.GLES11.class,
                android.opengl.GLES11Ext.class, android.opengl.GLES10Ext.class}) {
            for (String name : new String[] {m.getName(), m.getName() + "OES"}) {
                try {
                    Method t = c.getMethod(name, types);
                    if (Modifier.isStatic(t.getModifiers())
                            && t.getReturnType() == m.getReturnType()) {
                        return Optional.of(t);
                    }
                } catch (NoSuchMethodException e) {
                    // next candidate
                }
            }
        }
        return Optional.empty();
    }

    // ponytail: reflective forwarding (a cached Method.invoke per call, boxed arguments);
    // generate a GL10 implementation with direct calls if a GLES 1.x app is GL-call bound.
    private static GL gl10() {
        InvocationHandler h = (proxy, method, args) -> {
            switch (method.getName()) {
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                case "toString":
                    return "GL10";
                default:
                    Method t = TARGETS.computeIfAbsent(method, EglImpl::target).orElseThrow(
                            () -> new droiduin.NotImplemented("GLES 1.x: " + method.getName()));
                    try {
                        return t.invoke(null, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
            }
        };
        return (GL) Proxy.newProxyInstance(GL10.class.getClassLoader(), new Class<?>[] {
                GL10.class, GL10Ext.class, GL11.class, GL11Ext.class, GL11ExtensionPack.class},
                h);
    }

    private static android.opengl.EGLDisplay d(EGLDisplay d) {
        return d instanceof Dpy ? ((Dpy) d).d : EGL14.EGL_NO_DISPLAY;
    }

    private static android.opengl.EGLContext c(EGLContext c) {
        return c instanceof Ctx ? ((Ctx) c).c : EGL14.EGL_NO_CONTEXT;
    }

    private static android.opengl.EGLSurface s(EGLSurface s) {
        return s instanceof Sfc ? ((Sfc) s).s : EGL14.EGL_NO_SURFACE;
    }

    private static android.opengl.EGLConfig cfg(EGLConfig c) {
        return c instanceof Cfg ? ((Cfg) c).c : null;
    }

    private static Dpy wrap(android.opengl.EGLDisplay d) {
        return d == null || d.getNativeHandle() == 0 ? NO_DISPLAY : new Dpy(d);
    }

    private static Ctx wrap(android.opengl.EGLContext c) {
        return c == null || c.getNativeHandle() == 0 ? NO_CONTEXT : new Ctx(c);
    }

    private static Sfc wrap(android.opengl.EGLSurface s) {
        return s == null || s.getNativeHandle() == 0 ? NO_SURFACE : new Sfc(s);
    }

    private static boolean configs(boolean ok, android.opengl.EGLConfig[] in, EGLConfig[] out,
            int[] num) {
        if (ok && out != null) {
            for (int i = 0; i < num[0] && i < out.length; i++) {
                out[i] = in[i] == null ? null : new Cfg(in[i]);
            }
        }
        return ok;
    }

    @Override
    public boolean eglChooseConfig(EGLDisplay display, int[] attrib_list, EGLConfig[] configs,
            int config_size, int[] num_config) {
        android.opengl.EGLConfig[] in = configs == null ? null
                : new android.opengl.EGLConfig[Math.min(config_size, configs.length)];
        return configs(EGL14.eglChooseConfig(d(display), attrib_list, 0, in, 0,
                in == null ? 0 : in.length, num_config, 0), in, configs, num_config);
    }

    @Override
    public boolean eglCopyBuffers(EGLDisplay display, EGLSurface surface, Object native_pixmap) {
        return false;
    }

    @Override
    public EGLContext eglCreateContext(EGLDisplay display, EGLConfig config,
            EGLContext share_context, int[] attrib_list) {
        return wrap(EGL14.eglCreateContext(d(display), cfg(config), c(share_context),
                attrib_list, 0));
    }

    @Override
    public EGLSurface eglCreatePbufferSurface(EGLDisplay display, EGLConfig config,
            int[] attrib_list) {
        return wrap(EGL14.eglCreatePbufferSurface(d(display), cfg(config), attrib_list, 0));
    }

    @Deprecated
    @Override
    public EGLSurface eglCreatePixmapSurface(EGLDisplay display, EGLConfig config,
            Object native_pixmap, int[] attrib_list) {
        throw new UnsupportedOperationException("eglCreatePixmapSurface");
    }

    @Override
    public EGLSurface eglCreateWindowSurface(EGLDisplay display, EGLConfig config,
            Object native_window, int[] attrib_list) {
        return wrap(EGL14.eglCreateWindowSurface(d(display), cfg(config), native_window,
                attrib_list, 0));
    }

    @Override
    public boolean eglDestroyContext(EGLDisplay display, EGLContext context) {
        return EGL14.eglDestroyContext(d(display), c(context));
    }

    @Override
    public boolean eglDestroySurface(EGLDisplay display, EGLSurface surface) {
        return EGL14.eglDestroySurface(d(display), s(surface));
    }

    @Override
    public boolean eglGetConfigAttrib(EGLDisplay display, EGLConfig config, int attribute,
            int[] value) {
        return EGL14.eglGetConfigAttrib(d(display), cfg(config), attribute, value, 0);
    }

    @Override
    public boolean eglGetConfigs(EGLDisplay display, EGLConfig[] configs, int config_size,
            int[] num_config) {
        android.opengl.EGLConfig[] in = configs == null ? null
                : new android.opengl.EGLConfig[Math.min(config_size, configs.length)];
        return configs(EGL14.eglGetConfigs(d(display), in, 0, in == null ? 0 : in.length,
                num_config, 0), in, configs, num_config);
    }

    @Override
    public EGLContext eglGetCurrentContext() {
        return wrap(EGL14.eglGetCurrentContext());
    }

    @Override
    public EGLDisplay eglGetCurrentDisplay() {
        return wrap(EGL14.eglGetCurrentDisplay());
    }

    @Override
    public EGLSurface eglGetCurrentSurface(int readdraw) {
        return wrap(EGL14.eglGetCurrentSurface(readdraw));
    }

    @Override
    public EGLDisplay eglGetDisplay(Object native_display) {
        return wrap(EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY));
    }

    @Override
    public int eglGetError() {
        return EGL14.eglGetError();
    }

    @Override
    public boolean eglInitialize(EGLDisplay display, int[] major_minor) {
        int[] v = new int[2];
        boolean ok = EGL14.eglInitialize(d(display), v, 0, v, 1);
        if (ok && major_minor != null && major_minor.length >= 2) {
            major_minor[0] = v[0];
            major_minor[1] = v[1];
        }
        return ok;
    }

    @Override
    public boolean eglMakeCurrent(EGLDisplay display, EGLSurface draw, EGLSurface read,
            EGLContext context) {
        return EGL14.eglMakeCurrent(d(display), s(draw), s(read), c(context));
    }

    @Override
    public boolean eglQueryContext(EGLDisplay display, EGLContext context, int attribute,
            int[] value) {
        return EGL14.eglQueryContext(d(display), c(context), attribute, value, 0);
    }

    @Override
    public String eglQueryString(EGLDisplay display, int name) {
        return EGL14.eglQueryString(d(display), name);
    }

    @Override
    public boolean eglQuerySurface(EGLDisplay display, EGLSurface surface, int attribute,
            int[] value) {
        return EGL14.eglQuerySurface(d(display), s(surface), attribute, value, 0);
    }

    @Override
    public boolean eglSwapBuffers(EGLDisplay display, EGLSurface surface) {
        return EGL14.eglSwapBuffers(d(display), s(surface));
    }

    @Override
    public boolean eglTerminate(EGLDisplay display) {
        return EGL14.eglTerminate(d(display));
    }

    @Override
    public boolean eglWaitGL() {
        return EGL14.eglWaitGL();
    }

    @Override
    public boolean eglWaitNative(int engine, Object bindTarget) {
        return EGL14.eglWaitNative(engine);
    }
}
