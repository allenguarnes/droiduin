// Native half of LayersActivity: layers made with ASurfaceControl under a Surface or a Java
// SurfaceControl, filled with AHardwareBuffers drawn by the CPU and by GL, and changed by one
// ASurfaceTransaction per step. Built at test time with clang for x86_64-linux-android against
// stub system libraries; no NDK headers, so the few declarations needed are spelled out here.
typedef void JNIEnv;
typedef void *jobject, *jclass;
typedef int jint;
typedef unsigned long size_t;

typedef struct ANativeWindow ANativeWindow;
typedef struct {
    int width, height, stride, format;
    void *bits;
    unsigned reserved[6];
} ANativeWindow_Buffer;
ANativeWindow *ANativeWindow_fromSurface(JNIEnv *env, jobject surface);
void ANativeWindow_release(ANativeWindow *w);
int ANativeWindow_lock(ANativeWindow *w, ANativeWindow_Buffer *out, void *dirty);
int ANativeWindow_unlockAndPost(ANativeWindow *w);
int __android_log_print(int prio, const char *tag, const char *fmt, ...);
int usleep(unsigned us);

typedef struct AHardwareBuffer AHardwareBuffer;
typedef struct {
    unsigned width, height, layers, format;
    unsigned long usage;
    unsigned stride, rfu0;
    unsigned long rfu1;
} AHardwareBuffer_Desc;
int AHardwareBuffer_allocate(const AHardwareBuffer_Desc *desc, AHardwareBuffer **out);
void AHardwareBuffer_describe(const AHardwareBuffer *b, AHardwareBuffer_Desc *out);
int AHardwareBuffer_lock(AHardwareBuffer *b, unsigned long usage, int fence, const void *rect,
        void **out);
int AHardwareBuffer_unlock(AHardwareBuffer *b, int *fence);
void AHardwareBuffer_release(AHardwareBuffer *b);

typedef struct ASurfaceControl ASurfaceControl;
typedef struct ASurfaceTransaction ASurfaceTransaction;
typedef struct ASurfaceTransactionStats ASurfaceTransactionStats;
typedef struct {
    int left, top, right, bottom;
} ARect;
typedef void (*Callback)(void *context, ASurfaceTransactionStats *stats);
ASurfaceControl *ASurfaceControl_createFromWindow(ANativeWindow *parent, const char *name);
ASurfaceControl *ASurfaceControl_create(ASurfaceControl *parent, const char *name);
ASurfaceControl *ASurfaceControl_fromJava(JNIEnv *env, jobject control);
void ASurfaceControl_acquire(ASurfaceControl *c);
void ASurfaceControl_release(ASurfaceControl *c);
ASurfaceTransaction *ASurfaceTransaction_create(void);
void ASurfaceTransaction_delete(ASurfaceTransaction *t);
void ASurfaceTransaction_apply(ASurfaceTransaction *t);
void ASurfaceTransaction_setOnCommit(ASurfaceTransaction *t, void *context, Callback f);
void ASurfaceTransaction_setOnComplete(ASurfaceTransaction *t, void *context, Callback f);
void ASurfaceTransaction_reparent(ASurfaceTransaction *t, ASurfaceControl *c, ASurfaceControl *p);
void ASurfaceTransaction_setBuffer(ASurfaceTransaction *t, ASurfaceControl *c, AHardwareBuffer *b,
        int fence);
// The rects are references in C++.
void ASurfaceTransaction_setGeometry(ASurfaceTransaction *t, ASurfaceControl *c,
        const ARect *source, const ARect *dest, int transform);
void ASurfaceTransaction_setCrop(ASurfaceTransaction *t, ASurfaceControl *c, const ARect *crop);
void ASurfaceTransaction_setPosition(ASurfaceTransaction *t, ASurfaceControl *c, int x, int y);
void ASurfaceTransaction_setScale(ASurfaceTransaction *t, ASurfaceControl *c, float x, float y);
void ASurfaceTransaction_setBufferTransform(ASurfaceTransaction *t, ASurfaceControl *c, int v);
void ASurfaceTransaction_setVisibility(ASurfaceTransaction *t, ASurfaceControl *c, signed char v);
void ASurfaceTransaction_setZOrder(ASurfaceTransaction *t, ASurfaceControl *c, int z);
void ASurfaceTransaction_setBufferAlpha(ASurfaceTransaction *t, ASurfaceControl *c, float alpha);
void ASurfaceTransaction_setBufferTransparency(ASurfaceTransaction *t, ASurfaceControl *c,
        signed char v);
void ASurfaceTransaction_setDamageRegion(ASurfaceTransaction *t, ASurfaceControl *c,
        const ARect *rects, unsigned count);
void ASurfaceTransaction_setEnableBackPressure(ASurfaceTransaction *t, ASurfaceControl *c, _Bool v);
void ASurfaceTransaction_setFrameRate(ASurfaceTransaction *t, ASurfaceControl *c, float rate,
        signed char compatibility);
long ASurfaceTransactionStats_getLatchTime(ASurfaceTransactionStats *s);
int ASurfaceTransactionStats_getPresentFenceFd(ASurfaceTransactionStats *s);
int ASurfaceTransactionStats_getPreviousReleaseFenceFd(ASurfaceTransactionStats *s,
        ASurfaceControl *c);
void ASurfaceTransactionStats_getASurfaceControls(ASurfaceTransactionStats *s,
        ASurfaceControl ***out, size_t *count);
void ASurfaceTransactionStats_releaseASurfaceControls(ASurfaceControl **controls);
int close(int fd);
typedef struct {
    long sec, nsec;
} Time;
int clock_gettime(int clock, Time *out);

typedef void *EGLDisplay, *EGLConfig, *EGLContext, *EGLSurface, *EGLImage, *EGLSync;
EGLDisplay eglGetDisplay(void *native);
unsigned eglInitialize(EGLDisplay d, int *major, int *minor);
unsigned eglChooseConfig(EGLDisplay d, const int *attrs, EGLConfig *out, int size, int *n);
EGLContext eglCreateContext(EGLDisplay d, EGLConfig c, EGLContext share, const int *attrs);
EGLSurface eglCreatePbufferSurface(EGLDisplay d, EGLConfig c, const int *attrs);
unsigned eglMakeCurrent(EGLDisplay d, EGLSurface draw, EGLSurface read, EGLContext c);
void *eglGetProcAddress(const char *name);
int eglGetError(void);
void glGenTextures(int n, unsigned *out);
void glBindTexture(unsigned target, unsigned name);
void glGenFramebuffers(int n, unsigned *out);
void glBindFramebuffer(unsigned target, unsigned name);
void glFramebufferTexture2D(unsigned target, unsigned at, unsigned kind, unsigned name, int level);
unsigned glCheckFramebufferStatus(unsigned target);
void glClearColor(float r, float g, float b, float a);
void glClear(unsigned mask);
void glFlush(void);
void glFinish(void);

#define LOG(...) __android_log_print(4, "ScNative", __VA_ARGS__)
#define EGL_NONE 0x3038
#define GL_TEXTURE_2D 0x0DE1
#define GL_FRAMEBUFFER 0x8D40

#define RED 0xe53935
#define GREEN 0x43a047
#define BLUE 0x1e88e5
#define YELLOW 0xfdd835

static ASurfaceControl *root;  // from Java; else the window's layers are made under `window`
static ANativeWindow *window;
static ASurfaceControl *a, *b, *c, *extra[3];

// RGBA_8888 bytes in memory.
static unsigned rgba(int color) {
    return 0xff000000u | (color & 0xff) << 16 | (color & 0xff00) | (color >> 16 & 0xff);
}

static AHardwareBuffer *allocate(int width, int height, int format, unsigned long usage) {
    AHardwareBuffer_Desc d = {width, height, 1, format, usage, 0, 0, 0};
    AHardwareBuffer *out = 0;
    if (AHardwareBuffer_allocate(&d, &out) != 0) LOG("allocate failed");
    return out;
}

// 40x20: red, green over blue, yellow quarters, so any flip or turn shows.
static AHardwareBuffer *quarters(void) {
    AHardwareBuffer *q = allocate(40, 20, 1, 0x3 | 0x30 | 0x100);
    AHardwareBuffer_Desc d;
    AHardwareBuffer_describe(q, &d);
    unsigned *px;
    AHardwareBuffer_lock(q, 0x30, -1, 0, (void **)&px);
    for (int y = 0; y < 20; y++)
        for (int x = 0; x < 40; x++)
            px[y * d.stride + x] = rgba(y < 10 ? (x < 20 ? RED : GREEN) : (x < 20 ? BLUE : YELLOW));
    AHardwareBuffer_unlock(q, 0);
    return q;
}

// 16x16 RGB_565, cyan.
static AHardwareBuffer *cyan(void) {
    AHardwareBuffer *q = allocate(16, 16, 4, 0x3 | 0x30);
    AHardwareBuffer_Desc d;
    AHardwareBuffer_describe(q, &d);
    unsigned short *px;
    AHardwareBuffer_lock(q, 0x30, -1, 0, (void **)&px);
    for (int i = 0; i < (int)d.stride * 16; i++) px[i] = 0x07ff;
    AHardwareBuffer_unlock(q, 0);
    return q;
}

// Two 64x64 buffers GL draws into, as a compositor's swapchain.
static AHardwareBuffer *frames[2];
static unsigned targets[2];
static EGLDisplay dpy;

static int gl_setup(void) {
    if (frames[0]) return 1;
    dpy = eglGetDisplay(0);
    EGLConfig config = 0;
    int n = 0;
    const int config_attrs[] = {0x3033 /* SURFACE_TYPE */, 1 /* PBUFFER_BIT */,
        0x3040 /* RENDERABLE_TYPE */, 4, 0x3021 /* ALPHA_SIZE */, 8, EGL_NONE};
    const int context_attrs[] = {0x3098 /* CONTEXT_CLIENT_VERSION */, 2, EGL_NONE};
    const int size[] = {0x3057 /* WIDTH */, 1, 0x3056 /* HEIGHT */, 1, EGL_NONE};
    if (!eglInitialize(dpy, 0, 0) || !eglChooseConfig(dpy, config_attrs, &config, 1, &n) || n < 1)
        return 0;
    EGLContext ctx = eglCreateContext(dpy, config, 0, context_attrs);
    EGLSurface s = eglCreatePbufferSurface(dpy, config, size);
    if (!eglMakeCurrent(dpy, s, s, ctx)) return 0;
    void *(*client_buffer)(AHardwareBuffer *) = eglGetProcAddress("eglGetNativeClientBufferANDROID");
    EGLImage (*create_image)(EGLDisplay, EGLContext, unsigned, void *, const int *) =
            eglGetProcAddress("eglCreateImageKHR");
    void (*image_texture)(unsigned, EGLImage) = eglGetProcAddress("glEGLImageTargetTexture2DOES");
    glGenTextures(2, targets);
    for (int i = 0; i < 2; i++) {
        frames[i] = allocate(64, 64, 1, 0x100 | 0x200);
        EGLImage image = create_image(dpy, 0, 0x3140 /* NATIVE_BUFFER_ANDROID */,
                client_buffer(frames[i]), 0);
        unsigned texture = targets[i];
        glBindTexture(GL_TEXTURE_2D, texture);
        image_texture(GL_TEXTURE_2D, image);
        glGenFramebuffers(1, &targets[i]);
        glBindFramebuffer(GL_FRAMEBUFFER, targets[i]);
        glFramebufferTexture2D(GL_FRAMEBUFFER, 0x8CE0, GL_TEXTURE_2D, texture, 0);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != 0x8CD5) return 0;
    }
    return 1;
}

// Draws `color` into frame `i`; the fence of the drawing (-1: it is done).
static int gl_draw(int i, int color) {
    glBindFramebuffer(GL_FRAMEBUFFER, targets[i]);
    glClearColor((color >> 16 & 0xff) / 255.0f, (color >> 8 & 0xff) / 255.0f,
            (color & 0xff) / 255.0f, 1.0f);
    glClear(0x4000);
    EGLSync (*create_sync)(EGLDisplay, unsigned, const int *) = eglGetProcAddress("eglCreateSyncKHR");
    int (*dup_fence)(EGLDisplay, EGLSync) = eglGetProcAddress("eglDupNativeFenceFDANDROID");
    int fence = -1;
    if (create_sync && dup_fence) {
        EGLSync sync = create_sync(dpy, 0x3144 /* SYNC_NATIVE_FENCE_ANDROID */, 0);
        glFlush();
        if (sync) fence = dup_fence(dpy, sync);
    }
    if (fence < 0) glFinish();
    return fence;
}

static long now(void) {
    Time t;
    clock_gettime(1, &t);
    return t.sec * 1000000000L + t.nsec;
}

// What the callbacks of the last transaction saw.
static _Atomic int commits, completes, wrong;
static _Atomic int named;
static long applied;  // when the last transaction was applied
static _Atomic long latency;  // from there to its commit, summed over a step

static void check(ASurfaceTransactionStats *stats) {
    ASurfaceControl **controls = 0;
    size_t count = 0;
    ASurfaceTransactionStats_getASurfaceControls(stats, &controls, &count);
    named = (int)count;
    long latch = ASurfaceTransactionStats_getLatchTime(stats);
    if (latch <= 0 || latch > now() || now() - latch > 3000000000L) wrong++;
    for (size_t i = 0; i < count; i++) {
        if (!controls[i]) wrong++;
    }
    ASurfaceTransactionStats_releaseASurfaceControls(controls);
}

static void on_commit(void *context, ASurfaceTransactionStats *stats) {
    if (context != &commits || completes > commits) wrong++;
    check(stats);
    latency += ASurfaceTransactionStats_getLatchTime(stats) - applied;
    commits++;
}

static void on_complete(void *context, ASurfaceTransactionStats *stats) {
    if (context != &completes || commits <= completes) wrong++;
    check(stats);
    ASurfaceControl **controls = 0;
    size_t count = 0;
    ASurfaceTransactionStats_getASurfaceControls(stats, &controls, &count);
    int fence = ASurfaceTransactionStats_getPresentFenceFd(stats);
    if (fence >= 0) close(fence);
    for (size_t i = 0; i < count; i++) {
        fence = ASurfaceTransactionStats_getPreviousReleaseFenceFd(stats, controls[i]);
        if (fence >= 0) close(fence);
    }
    ASurfaceTransactionStats_releaseASurfaceControls(controls);
    completes++;
}

static void commit(ASurfaceTransaction *t) {
    ASurfaceTransaction_setOnCommit(t, (void *)&commits, on_commit);
    ASurfaceTransaction_setOnComplete(t, (void *)&completes, on_complete);
    applied = now();
    ASurfaceTransaction_apply(t);
}

static int await(int count) {
    for (int i = 0; i < 5000 && completes < count; i++) usleep(1000);
    return completes >= count;
}

static ASurfaceControl *top(const char *name) {
    return root ? ASurfaceControl_create(root, name) : ASurfaceControl_createFromWindow(window, name);
}

static void quad(ASurfaceTransaction *t, ASurfaceControl *layer, int transform, ARect dest) {
    ARect all = {0, 0, 40, 20};
    ASurfaceTransaction_setGeometry(t, layer, &all, &dest, transform);
}

// Fills the window itself through its software lock.
static void fill(int color) {
    ANativeWindow_Buffer out;
    if (ANativeWindow_lock(window, &out, 0) != 0) {
        LOG("lock failed");
        return;
    }
    for (int i = 0; i < out.stride * out.height; i++) ((unsigned *)out.bits)[i] = rgba(color);
    ANativeWindow_unlockAndPost(window);
}

// Takes the Surface, and the SurfaceControl to put layers under unless it is null.
void Java_com_example_surfacecontrol_Layers_open(JNIEnv *env, jclass cls, jobject surface,
        jobject control) {
    window = ANativeWindow_fromSurface(env, surface);
    if (control) root = ASurfaceControl_fromJava(env, control);
    LOG("open: window %d, java control %d", window != 0, root != 0);
}

// Applies step `n` (LayersActivity describes them) and waits until it is complete.
jint Java_com_example_surfacecontrol_Layers_step(JNIEnv *env, jclass cls, jint n) {
    commits = completes = wrong = named = 0;
    latency = 0;
    int want = 1;
    ASurfaceTransaction *t = ASurfaceTransaction_create();
    ARect none = {0, 0, 0, 0};
    switch (n) {
        case 0: {
            a = top("a");
            b = top("b");
            c = b ? ASurfaceControl_create(b, "c") : 0;
            int gl = gl_setup();
            LOG("layers %d %d %d, gl %d", a != 0, b != 0, c != 0, gl);
            if (!a || !b || !c || !gl) return -1;
            AHardwareBuffer *q = quarters(), *small = cyan();
            ASurfaceTransaction_setBuffer(t, a, q, -1);
            quad(t, a, 0, (ARect){10, 10, 90, 90});
            ASurfaceTransaction_setZOrder(t, a, 1);
            ASurfaceTransaction_setBuffer(t, b, frames[0], gl_draw(0, 0x8e24aa));
            ASurfaceTransaction_setPosition(t, b, 150, 50);
            ASurfaceTransaction_setZOrder(t, b, 2);
            ASurfaceTransaction_setEnableBackPressure(t, b, 1);
            ASurfaceTransaction_setFrameRate(t, b, 60, 0);
            ASurfaceTransaction_setBuffer(t, c, small, -1);
            ASurfaceTransaction_setPosition(t, c, 8, 8);
            // The transaction holds them.
            AHardwareBuffer_release(q);
            AHardwareBuffer_release(small);
            break;
        }
        case 1:
            quad(t, a, 4, (ARect){10, 10, 90, 90});
            ASurfaceTransaction_setBuffer(t, b, frames[1], gl_draw(1, 0x00897b));
            ASurfaceTransaction_setPosition(t, b, 60, 60);
            ASurfaceTransaction_setZOrder(t, b, 0);
            break;
        case 2: {
            ARect left = {0, 0, 20, 20};
            ASurfaceTransaction_setBufferTransform(t, a, 1);
            ASurfaceTransaction_setCrop(t, a, &left);
            // The first buffer again, drawn anew.
            ARect damage = {0, 0, 64, 64};
            ASurfaceTransaction_setBuffer(t, b, frames[0], gl_draw(0, 0xff9800));
            ASurfaceTransaction_setDamageRegion(t, b, &damage, 1);
            ASurfaceTransaction_setBufferTransparency(t, b, 2);
            ASurfaceTransaction_setPosition(t, b, 200, 100);
            ASurfaceTransaction_setScale(t, b, 1.25f, 0.5f);
            ASurfaceTransaction_setBufferAlpha(t, b, 0.5f);
            break;
        }
        case 3: {
            ARect left = {0, 0, 20, 20}, dest = {100, 10, 180, 90};
            ASurfaceTransaction_setCrop(t, a, &none);
            ASurfaceTransaction_setGeometry(t, a, &left, &dest, 2);
            ASurfaceTransaction_setVisibility(t, b, 0);
            break;
        }
        case 4: {
            AHardwareBuffer *q = quarters();
            quad(t, a, 7, (ARect){10, 10, 90, 90});
            const int transforms[] = {3, 5, 6};
            for (int i = 0; i < 3; i++) {
                extra[i] = top("extra");
                ASurfaceTransaction_setBuffer(t, extra[i], q, -1);
                quad(t, extra[i], transforms[i], (ARect){100 + 50 * i, 10, 140 + 50 * i, 50});
            }
            AHardwareBuffer_release(q);
            break;
        }
        case 5:
            ASurfaceTransaction_reparent(t, a, 0);
            ASurfaceTransaction_reparent(t, extra[0], 0);
            // The others go under b: hidden with it at first, then shown where it is.
            ASurfaceTransaction_reparent(t, extra[1], b);
            ASurfaceTransaction_setBuffer(t, extra[2], 0, -1);
            ASurfaceTransaction_setPosition(t, b, 10, 10);
            ASurfaceTransaction_setScale(t, b, 1, 1);
            ASurfaceTransaction_setBufferAlpha(t, b, 1);
            ASurfaceTransaction_setVisibility(t, b, 1);
            break;
        case 6: {
            // A swapchain's frames, one per completed transaction, over the window's own.
            fill(0x546e7a);
            long start = now();
            for (int i = 0; i < 59; i++) {
                ASurfaceTransaction_setBuffer(t, b, frames[i & 1], gl_draw(i & 1, i * 0x040404));
                commit(t);
                if (!await(i + 1)) break;
            }
            LOG("frames: %d us each, %d us to commit", (int)((now() - start) / 59000),
                    (int)(latency / 59000));
            ASurfaceTransaction_setBuffer(t, b, frames[1], gl_draw(1, 0xd81b60));
            want = 60;
            break;
        }
        case 7:
            ASurfaceTransaction_setZOrder(t, b, -1);
            break;
        case 8:
            ASurfaceTransaction_setZOrder(t, b, 1);
            // Released with a parent: they stay.
            ASurfaceControl_acquire(b);
            break;
        default:
            return -1;
    }
    commit(t);
    ASurfaceTransaction_delete(t);
    int done = await(want);
    if (n == 5) {
        ASurfaceControl_release(a);
        for (int i = 0; i < 3; i++) ASurfaceControl_release(extra[i]);
    }
    if (n == 8) {
        ASurfaceControl_release(c);
        ASurfaceControl_release(b);
        ASurfaceControl_release(b);
        if (root) ASurfaceControl_release(root);
        ANativeWindow_release(window);
    }
    // Late or doubled callbacks would show here.
    usleep(50000);
    LOG("step %d: commits %d completes %d controls %d wrong %d", n, commits, completes, named, wrong);
    return done ? 0 : -2;
}
