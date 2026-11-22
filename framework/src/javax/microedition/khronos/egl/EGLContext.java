package javax.microedition.khronos.egl;

/** An EGL rendering context; {@link #getEGL} is the EGL 1.0 API ({@link EglImpl}). */
public abstract class EGLContext {
    private static final EGL EGL_INSTANCE = new EglImpl();

    public EGLContext() {
    }

    public static javax.microedition.khronos.egl.EGL getEGL() {
        return EGL_INSTANCE;
    }

    public abstract javax.microedition.khronos.opengles.GL getGL();
}
