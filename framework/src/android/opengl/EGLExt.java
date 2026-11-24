package android.opengl;

/**
 * EGL extensions. {@link #eglPresentationTimeANDROID} stamps the next frame of a window
 * surface (natively, on its Surface): a MediaCodec input Surface encodes the frame at that
 * time and a SurfaceTexture reports it; on screen, frames still show when swapped.
 */
public class EGLExt {
    public static final int EGL_CONTEXT_FLAGS_KHR = 12540;
    public static final int EGL_CONTEXT_MAJOR_VERSION_KHR = 12440;
    public static final int EGL_CONTEXT_MINOR_VERSION_KHR = 12539;
    public static final int EGL_NO_NATIVE_FENCE_FD_ANDROID = -1;
    public static final int EGL_OPENGL_ES3_BIT_KHR = 64;
    public static final int EGL_RECORDABLE_ANDROID = 12610;
    public static final int EGL_SYNC_NATIVE_FENCE_ANDROID = 12612;
    public static final int EGL_SYNC_NATIVE_FENCE_FD_ANDROID = 12613;
    public static final int EGL_SYNC_NATIVE_FENCE_SIGNALED_ANDROID = 12614;
    public EGLExt() {
    }
    public static android.hardware.SyncFence eglDupNativeFenceFDANDROID(android.opengl.EGLDisplay p0, android.opengl.EGLSync p1) {
        throw new droiduin.NotImplemented("android.opengl.EGLExt#eglDupNativeFenceFDANDROID(android.opengl.EGLDisplay,android.opengl.EGLSync)");
    }
    public static boolean eglPresentationTimeANDROID(android.opengl.EGLDisplay p0, android.opengl.EGLSurface p1, long p2) {
        return p0 != null && p1 != null && EGL14.presentationTime(p1, p2);
    }
}
