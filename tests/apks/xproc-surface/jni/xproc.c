// Native half of the xproc-surface test app: draws into a Surface that came from another
// process, through ANativeWindow's software lock and through EGL. Built at test time with
// clang for x86_64-linux-android against stub system libraries; no NDK headers, so the few
// declarations needed are spelled out here.
typedef void JNIEnv;
typedef void *jobject, *jclass;
typedef int jint;

typedef struct ANativeWindow ANativeWindow;
typedef struct {
    int width, height, stride, format;
    void *bits;
    unsigned reserved[6];
} ANativeWindow_Buffer;
ANativeWindow *ANativeWindow_fromSurface(JNIEnv *env, jobject surface);
void ANativeWindow_release(ANativeWindow *w);
int ANativeWindow_getWidth(ANativeWindow *w);
int ANativeWindow_getHeight(ANativeWindow *w);
int ANativeWindow_lock(ANativeWindow *w, ANativeWindow_Buffer *out, void *dirty);
int ANativeWindow_unlockAndPost(ANativeWindow *w);
int __android_log_print(int prio, const char *tag, const char *fmt, ...);

typedef void *EGLDisplay, *EGLConfig, *EGLContext, *EGLSurface;
EGLDisplay eglGetDisplay(void *native);
unsigned eglInitialize(EGLDisplay d, int *major, int *minor);
unsigned eglChooseConfig(EGLDisplay d, const int *attrs, EGLConfig *out, int size, int *n);
EGLContext eglCreateContext(EGLDisplay d, EGLConfig c, EGLContext share, const int *attrs);
EGLSurface eglCreateWindowSurface(EGLDisplay d, EGLConfig c, void *win, const int *attrs);
unsigned eglMakeCurrent(EGLDisplay d, EGLSurface draw, EGLSurface read, EGLContext c);
unsigned eglSwapBuffers(EGLDisplay d, EGLSurface s);
unsigned eglSwapInterval(EGLDisplay d, int interval);
unsigned eglQuerySurface(EGLDisplay d, EGLSurface s, int attr, int *value);
unsigned eglDestroySurface(EGLDisplay d, EGLSurface s);
unsigned eglDestroyContext(EGLDisplay d, EGLContext c);
int eglGetError(void);
const char *glGetString(unsigned name);
void glClearColor(float r, float g, float b, float a);
void glClear(unsigned mask);
void glEnable(unsigned cap);
void glDisable(unsigned cap);
void glScissor(int x, int y, int w, int h);
void glViewport(int x, int y, int w, int h);
unsigned char glIsTexture(unsigned name);

#define LOG(...) __android_log_print(4, "XprocNative", __VA_ARGS__)
#define EGL_NONE 0x3038
#define GL_SCISSOR_TEST 0x0C11
#define GL_COLOR_BUFFER_BIT 0x4000

// Fills the window with `color` (0xRRGGBB) and its top left quarter with `corner` through the
// software lock; returns the window's size as width << 16 | height, negative on failure.
jint Java_com_example_xproc_GpuService_lock(JNIEnv *env, jclass cls, jobject surface, jint color,
        jint corner) {
    ANativeWindow *w = ANativeWindow_fromSurface(env, surface);
    if (!w) return -1;
    int width = ANativeWindow_getWidth(w), height = ANativeWindow_getHeight(w);
    ANativeWindow_Buffer b;
    if (ANativeWindow_lock(w, &b, 0) != 0) {
        ANativeWindow_release(w);
        return -2;
    }
    for (int y = 0; y < b.height; y++) {
        unsigned *row = (unsigned *)b.bits + y * b.stride;
        for (int x = 0; x < b.width; x++) {
            unsigned c = x < b.width / 2 && y < b.height / 2 ? corner : color;
            // RGBA_8888: R, G, B, A bytes in memory.
            row[x] = 0xff000000u | (c & 0xff) << 16 | (c & 0xff00) | (c >> 16 & 0xff);
        }
    }
    int posted = ANativeWindow_unlockAndPost(w);
    ANativeWindow_release(w);
    return posted != 0 ? -3 : width << 16 | height;
}

static void clear(int c) {
    glClearColor((c >> 16 & 0xff) / 255.0f, (c >> 8 & 0xff) / 255.0f, (c & 0xff) / 255.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);
}

// Draws `frames` frames of `color` with a top left quarter of `corner` through a GLES
// `version` context and an EGL window surface, swapping at `interval`; returns the surface's
// size as width << 16 | height, negative on failure.
jint Java_com_example_xproc_GpuService_egl(JNIEnv *env, jclass cls, jobject surface, jint color,
        jint corner, jint version, jint frames, jint interval) {
    ANativeWindow *w = ANativeWindow_fromSurface(env, surface);
    if (!w) return -1;
    int result = -2;
    EGLDisplay d = eglGetDisplay(0);
    EGLConfig config = 0;
    int n = 0;
    const int config_attrs[] = {
        0x3033 /* SURFACE_TYPE */, 0x0004 /* WINDOW_BIT */,
        0x3040 /* RENDERABLE_TYPE */, version >= 3 ? 0x0040 : 0x0004,
        0x3024 /* RED_SIZE */, 8, 0x3023 /* GREEN_SIZE */, 8, 0x3022 /* BLUE_SIZE */, 8,
        0x3021 /* ALPHA_SIZE */, 8, EGL_NONE,
    };
    const int context_attrs[] = {0x3098 /* CONTEXT_CLIENT_VERSION */, version, EGL_NONE};
    if (!d || !eglInitialize(d, 0, 0) || !eglChooseConfig(d, config_attrs, &config, 1, &n) || n < 1) {
        LOG("egl: no display or config: 0x%x", eglGetError());
        ANativeWindow_release(w);
        return result;
    }
    EGLContext ctx = eglCreateContext(d, config, 0, context_attrs);
    EGLSurface s = eglCreateWindowSurface(d, config, w, 0);
    if (ctx && s && eglMakeCurrent(d, s, s, ctx)) {
        int width = 0, height = 0;
        eglQuerySurface(d, s, 0x3057 /* WIDTH */, &width);
        eglQuerySurface(d, s, 0x3056 /* HEIGHT */, &height);
        LOG("egl: GLES %d on %s", version, glGetString(0x1F01 /* GL_RENDERER */));
        eglSwapInterval(d, interval);
        glViewport(0, 0, width, height);
        result = width << 16 | height;
        for (int i = 0; i < frames; i++) {
            glDisable(GL_SCISSOR_TEST);
            clear(color);
            // GL's origin is the bottom left; the scissor test stays on across the swap.
            glEnable(GL_SCISSOR_TEST);
            glScissor(0, height - height / 2, width / 2, height / 2);
            clear(corner);
            if (!eglSwapBuffers(d, s)) {
                LOG("egl: swap %d failed: 0x%x", i, eglGetError());
                result = -4;
                break;
            }
        }
        glDisable(GL_SCISSOR_TEST);
    } else {
        LOG("egl: no context or window surface: 0x%x", eglGetError());
        result = -3;
    }
    eglMakeCurrent(d, 0, 0, 0);
    if (s) eglDestroySurface(d, s);
    if (ctx) eglDestroyContext(d, ctx);
    ANativeWindow_release(w);
    return result;
}

// Resizes as Chromium does: `rounds` window surfaces one after the other in one context that
// goes on, each destroyed while no context is current. Returns how many textures the context
// has in the end (the app makes none: they are the runtime's), negative on failure.
jint Java_com_example_xproc_GpuService_recreate(JNIEnv *env, jclass cls, jobject surface, jint color,
        jint corner, jint rounds) {
    ANativeWindow *w = ANativeWindow_fromSurface(env, surface);
    if (!w) return -1;
    EGLDisplay d = eglGetDisplay(0);
    EGLConfig config = 0;
    int n = 0;
    const int config_attrs[] = {
        0x3033 /* SURFACE_TYPE */, 0x0004 /* WINDOW_BIT */, 0x3040 /* RENDERABLE_TYPE */, 0x0040,
        0x3024 /* RED_SIZE */, 8, 0x3023 /* GREEN_SIZE */, 8, 0x3022 /* BLUE_SIZE */, 8,
        0x3021 /* ALPHA_SIZE */, 8, EGL_NONE,
    };
    const int context_attrs[] = {0x3098 /* CONTEXT_CLIENT_VERSION */, 3, EGL_NONE};
    EGLContext ctx = 0;
    int result = -2;
    if (d && eglInitialize(d, 0, 0) && eglChooseConfig(d, config_attrs, &config, 1, &n) && n > 0)
        ctx = eglCreateContext(d, config, 0, context_attrs);
    for (int i = 0; ctx && i < rounds; i++) {
        EGLSurface s = eglCreateWindowSurface(d, config, w, 0);
        if (!s || !eglMakeCurrent(d, s, s, ctx)) {
            LOG("recreate: round %d: 0x%x", i, eglGetError());
            result = -3;
            break;
        }
        int height = ANativeWindow_getHeight(w);
        glDisable(GL_SCISSOR_TEST);
        clear(color);
        glEnable(GL_SCISSOR_TEST);
        glScissor(0, height - height / 2, ANativeWindow_getWidth(w) / 2, height / 2);
        clear(corner);
        eglSwapBuffers(d, s);
        result = 0;
        for (unsigned name = 1; name < 1000; name++) result += glIsTexture(name) != 0;
        eglMakeCurrent(d, 0, 0, 0);
        eglDestroySurface(d, s);
    }
    if (ctx) eglDestroyContext(d, ctx);
    ANativeWindow_release(w);
    return result;
}
