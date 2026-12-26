// Native half of the ndk test app. Built at test time with clang for
// x86_64-linux-android against stub system libraries and the APK's libc++_shared.so;
// no NDK headers, so the few declarations needed are spelled out here.
typedef unsigned long size_t;
typedef long pthread_t;
struct JNINativeInterface;
typedef const JNINativeInterface *JNIEnv;
typedef void *jobject, *jclass, *jstring, *jmethodID;
typedef int jint;
struct JNIInvokeInterface;
typedef const JNIInvokeInterface *JavaVM;
struct JNINativeMethod { const char *name, *signature; void *fn; };

// The JNI function tables, by index (JNI spec ch. 4/5).
struct JNINativeInterface { void *slot[300]; };
struct JNIInvokeInterface { void *slot[8]; };
template <typename F> F fn(JNIEnv *env, int i) { return (F)(*env)->slot[i]; }
static jint GetVersion(JNIEnv *e) { return fn<jint (*)(JNIEnv *)>(e, 4)(e); }
static jclass FindClass(JNIEnv *e, const char *n) { return fn<jclass (*)(JNIEnv *, const char *)>(e, 6)(e, n); }
static jstring NewStringUTF(JNIEnv *e, const char *s) { return fn<jstring (*)(JNIEnv *, const char *)>(e, 167)(e, s); }
static const char *GetStringUTFChars(JNIEnv *e, jstring s) { return fn<const char *(*)(JNIEnv *, jstring, void *)>(e, 169)(e, s, 0); }
static void ReleaseStringUTFChars(JNIEnv *e, jstring s, const char *c) { fn<void (*)(JNIEnv *, jstring, const char *)>(e, 170)(e, s, c); }
static jint RegisterNatives(JNIEnv *e, jclass c, const JNINativeMethod *m, jint n) { return fn<jint (*)(JNIEnv *, jclass, const JNINativeMethod *, jint)>(e, 215)(e, c, m, n); }
typedef void *jfieldID;
static void ExceptionClear(JNIEnv *e) { fn<void (*)(JNIEnv *)>(e, 17)(e); }
static jobject NewGlobalRef(JNIEnv *e, jobject o) { return fn<jobject (*)(JNIEnv *, jobject)>(e, 21)(e, o); }
static void DeleteGlobalRef(JNIEnv *e, jobject o) { fn<void (*)(JNIEnv *, jobject)>(e, 22)(e, o); }
static jfieldID GetFieldID(JNIEnv *e, jclass c, const char *n, const char *s) { return fn<jfieldID (*)(JNIEnv *, jclass, const char *, const char *)>(e, 94)(e, c, n, s); }
static jint GetIntField(JNIEnv *e, jobject o, jfieldID f) { return fn<jint (*)(JNIEnv *, jobject, jfieldID)>(e, 100)(e, o, f); }
static unsigned char ExceptionCheck(JNIEnv *e) { return fn<unsigned char (*)(JNIEnv *)>(e, 228)(e); }
// JNI 21's last function: past the end of an older function table.
static unsigned char IsVirtualThread(JNIEnv *e, jobject o) { return fn<unsigned char (*)(JNIEnv *, jobject)>(e, 234)(e, o); }
static jint GetEnv(JavaVM *vm, void **env, jint v) { return ((jint (*)(JavaVM *, void **, jint))(*vm)->slot[6])(vm, env, v); }
static jint AttachCurrentThread(JavaVM *vm, JNIEnv **env, void *args) { return ((jint (*)(JavaVM *, JNIEnv **, void *))(*vm)->slot[4])(vm, env, args); }
static jint DetachCurrentThread(JavaVM *vm) { return ((jint (*)(JavaVM *))(*vm)->slot[5])(vm); }

extern "C" {
void *malloc(size_t);
void free(void *);
size_t strlen(const char *);
void *memset(void *, int, size_t);
long pread(int fd, void *buf, size_t n, long off);
const char *strstr(const char *, const char *);
int snprintf(char *, size_t, const char *, ...);
int pthread_create(pthread_t *, const void *, void *(*)(void *), void *);
int pthread_join(pthread_t, void **);
int __android_log_print(int prio, const char *tag, const char *fmt, ...);
struct AAssetManager;
struct AAsset;
AAssetManager *AAssetManager_fromJava(JNIEnv *env, jobject assets);
AAsset *AAssetManager_open(AAssetManager *mgr, const char *name, int mode);
int AAsset_read(AAsset *a, void *buf, size_t n);
long AAsset_getLength(AAsset *a);
void AAsset_close(AAsset *a);
struct timespec { long tv_sec, tv_nsec; };
int clock_gettime(int clock, timespec *ts);
struct AndroidBitmapInfo { unsigned width, height, stride; int format; unsigned flags; };
int AndroidBitmap_getInfo(JNIEnv *env, jobject bitmap, AndroidBitmapInfo *info);
int AndroidBitmap_lockPixels(JNIEnv *env, jobject bitmap, void **pixels);
int AndroidBitmap_unlockPixels(JNIEnv *env, jobject bitmap);
struct AHardwareBuffer;
struct AHardwareBuffer_Desc { unsigned width, height, layers, format; unsigned long usage; unsigned stride, rfu0; unsigned long rfu1; };
struct AHardwareBuffer_Plane { void *data; unsigned pixelStride, rowStride; };
struct AHardwareBuffer_Planes { unsigned planeCount; AHardwareBuffer_Plane planes[4]; };
int AHardwareBuffer_allocate(const AHardwareBuffer_Desc *desc, AHardwareBuffer **out);
void AHardwareBuffer_release(AHardwareBuffer *b);
void AHardwareBuffer_describe(const AHardwareBuffer *b, AHardwareBuffer_Desc *out);
int AHardwareBuffer_lock(AHardwareBuffer *b, unsigned long usage, int fence, const void *rect, void **out);
int AHardwareBuffer_lockPlanes(AHardwareBuffer *b, unsigned long usage, int fence, const void *rect, AHardwareBuffer_Planes *out);
int AHardwareBuffer_unlock(AHardwareBuffer *b, int *fence);
AHardwareBuffer *AHardwareBuffer_fromHardwareBuffer(JNIEnv *env, jobject hb);
jobject AHardwareBuffer_toHardwareBuffer(JNIEnv *env, AHardwareBuffer *b);

int *__errno(void);
int tlsdesc_get(void);
void tlsdesc_set(int v);

// <netdb.h>, bionic layout: ai_canonname comes before ai_addr.
struct sockaddr { unsigned short sa_family; unsigned char sa_data[14]; };
struct addrinfo {
    int ai_flags, ai_family, ai_socktype, ai_protocol;
    unsigned ai_addrlen;
    char *ai_canonname;
    sockaddr *ai_addr;
    addrinfo *ai_next;
};
int getaddrinfo(const char *node, const char *service, const addrinfo *hints, addrinfo **res);
void freeaddrinfo(addrinfo *res);

// <regex.h>, bionic (NetBSD) layout: 8-byte match offsets.
struct regex_t { int re_magic; size_t re_nsub; const char *re_endp; void *re_g; };
struct regmatch_t { long rm_so, rm_eo; };
int regcomp(regex_t *re, const char *pattern, int flags);
int regexec(const regex_t *re, const char *s, size_t n, regmatch_t *m, int flags);
void regfree(regex_t *re);

// <media/NdkMediaFormat.h>, <media/NdkMediaCodec.h> (libmediandk).
struct AMediaFormat;
struct AMediaCodec;
struct AMediaCodecBufferInfo { int offset, size; long presentationTimeUs; unsigned flags; };
extern const char *AMEDIAFORMAT_KEY_MIME, *AMEDIAFORMAT_KEY_SAMPLE_RATE,
    *AMEDIAFORMAT_KEY_CHANNEL_COUNT;
AMediaFormat *AMediaFormat_new(void);
int AMediaFormat_delete(AMediaFormat *f);
void AMediaFormat_setString(AMediaFormat *f, const char *key, const char *value);
void AMediaFormat_setInt32(AMediaFormat *f, const char *key, int value);
bool AMediaFormat_getInt32(AMediaFormat *f, const char *key, int *out);
bool AMediaFormat_getString(AMediaFormat *f, const char *key, const char **out);
AMediaCodec *AMediaCodec_createDecoderByType(const char *mime);
int AMediaCodec_configure(AMediaCodec *c, const AMediaFormat *f, void *window, void *crypto, unsigned flags);
int AMediaCodec_start(AMediaCodec *c);
int AMediaCodec_stop(AMediaCodec *c);
int AMediaCodec_delete(AMediaCodec *c);
long AMediaCodec_dequeueInputBuffer(AMediaCodec *c, long timeoutUs);
unsigned char *AMediaCodec_getInputBuffer(AMediaCodec *c, size_t idx, size_t *size);
int AMediaCodec_queueInputBuffer(AMediaCodec *c, size_t idx, long offset, size_t size, unsigned long timeUs, unsigned flags);
long AMediaCodec_dequeueOutputBuffer(AMediaCodec *c, AMediaCodecBufferInfo *info, long timeoutUs);
unsigned char *AMediaCodec_getOutputBuffer(AMediaCodec *c, size_t idx, size_t *size);
AMediaFormat *AMediaCodec_getOutputFormat(AMediaCodec *c);
AMediaFormat *AMediaCodec_getInputFormat(AMediaCodec *c);
AMediaFormat *AMediaCodec_getBufferFormat(AMediaCodec *c, size_t idx);
int AMediaCodec_setParameters(AMediaCodec *c, const AMediaFormat *params);
int AMediaCodec_releaseOutputBuffer(AMediaCodec *c, size_t idx, bool render);

// <semaphore.h>: bionic's sem_t is 16 bytes.
struct sem_t { unsigned count; int reserved[3]; };
int sem_init(sem_t *s, int shared, unsigned value);
int sem_post(sem_t *s);
int sem_wait(sem_t *s);
int sem_timedwait(sem_t *s, const timespec *abs);
int sem_destroy(sem_t *s);

// <android/native_window_jni.h>, with the platform's struct (<system/window.h>,
// <nativebase/nativebase.h>) whose slots vendor libraries call directly.
struct android_native_base_t {
    int magic, version;
    void *reserved[4];
    void (*incRef)(android_native_base_t *base);
    void (*decRef)(android_native_base_t *base);
};
struct ANativeWindow {
    android_native_base_t common;
    unsigned flags;
    int minSwapInterval, maxSwapInterval;
    float xdpi, ydpi;
    long oem[4];
    int (*setSwapInterval)(ANativeWindow *w, int interval);
    void *dequeueBuffer_DEPRECATED, *lockBuffer_DEPRECATED, *queueBuffer_DEPRECATED;
    int (*query)(const ANativeWindow *w, int what, int *value);
    int (*perform)(ANativeWindow *w, int operation, ...);
};
struct ANativeWindow_Buffer { int width, height, stride, format; void *bits; unsigned reserved[6]; };
ANativeWindow *ANativeWindow_fromSurface(JNIEnv *env, jobject surface);
void ANativeWindow_release(ANativeWindow *w);
int ANativeWindow_getWidth(ANativeWindow *w);
int ANativeWindow_getHeight(ANativeWindow *w);
int ANativeWindow_setBuffersGeometry(ANativeWindow *w, int width, int height, int format);
int ANativeWindow_lock(ANativeWindow *w, ANativeWindow_Buffer *out, int *dirty);
int ANativeWindow_unlockAndPost(ANativeWindow *w);

// <android/surface_texture.h>, <android/surface_texture_jni.h>
struct ASurfaceTexture;
ASurfaceTexture *ASurfaceTexture_fromSurfaceTexture(JNIEnv *env, jobject surfacetexture);
void ASurfaceTexture_release(ASurfaceTexture *st);
ANativeWindow *ASurfaceTexture_acquireANativeWindow(ASurfaceTexture *st);
int ASurfaceTexture_attachToGLContext(ASurfaceTexture *st, unsigned tex);
int ASurfaceTexture_detachFromGLContext(ASurfaceTexture *st);
int ASurfaceTexture_updateTexImage(ASurfaceTexture *st);
void ASurfaceTexture_getTransformMatrix(ASurfaceTexture *st, float mtx[16]);
long ASurfaceTexture_getTimestamp(ASurfaceTexture *st);

// <EGL/egl.h>, <GLES2/gl2.h>
void *eglGetDisplay(void *native);
unsigned eglInitialize(void *dpy, int *major, int *minor);
unsigned eglChooseConfig(void *dpy, const int *attrs, void **configs, int size, int *n);
void *eglCreateWindowSurface(void *dpy, void *config, ANativeWindow *win, const int *attrs);
void *eglCreateContext(void *dpy, void *config, void *share, const int *attrs);
unsigned eglMakeCurrent(void *dpy, void *draw, void *read, void *ctx);
unsigned eglSwapBuffers(void *dpy, void *surface);
int eglGetError(void);
void glClearColor(float r, float g, float b, float a);
void glClear(unsigned mask);
void glReadPixels(int x, int y, int w, int h, unsigned format, unsigned type, void *out);
unsigned glGetError(void);
unsigned eglDestroyContext(void *dpy, void *ctx);
const char *eglQueryString(void *dpy, int name);
void *eglGetNativeClientBufferANDROID(const AHardwareBuffer *b);
void *eglCreateImageKHR(void *dpy, void *ctx, unsigned target, void *buffer, const int *attrs);
unsigned eglDestroyImageKHR(void *dpy, void *image);
void glEGLImageTargetTexture2DOES(unsigned target, void *image);
void glEGLImageTargetRenderbufferStorageOES(unsigned target, void *image);
void glGenTextures(int n, unsigned *out);
void glDeleteTextures(int n, const unsigned *names);
void glBindTexture(unsigned target, unsigned name);
void glTexImage2D(unsigned target, int level, int internal, int w, int h, int border, unsigned format,
                  unsigned type, const void *data);
void glTexParameteri(unsigned target, unsigned name, int value);
void glGenFramebuffers(int n, unsigned *out);
void glDeleteFramebuffers(int n, const unsigned *names);
void glBindFramebuffer(unsigned target, unsigned name);
void glFramebufferTexture2D(unsigned target, unsigned attachment, unsigned textarget, unsigned tex, int level);
void glFramebufferRenderbuffer(unsigned target, unsigned attachment, unsigned rbtarget, unsigned rb);
unsigned glCheckFramebufferStatus(unsigned target);
void glGenRenderbuffers(int n, unsigned *out);
void glDeleteRenderbuffers(int n, const unsigned *names);
void glBindRenderbuffer(unsigned target, unsigned name);
void glViewport(int x, int y, int w, int h);
void glFinish(void);
void glFlush(void);
void *eglCreatePbufferSurface(void *dpy, void *config, const int *attrs);
unsigned eglDestroySurface(void *dpy, void *surface);
unsigned glCreateShader(unsigned type);
void glShaderSource(unsigned shader, int n, const char *const *src, const int *len);
void glCompileShader(unsigned shader);
unsigned glCreateProgram(void);
void glAttachShader(unsigned program, unsigned shader);
void glBindAttribLocation(unsigned program, unsigned index, const char *name);
void glLinkProgram(unsigned program);
void glUseProgram(unsigned program);
void glVertexAttribPointer(unsigned index, int size, unsigned type, unsigned char norm, int stride, const void *p);
void glEnableVertexAttribArray(unsigned index);
void glDrawArrays(unsigned mode, int first, int count);
int glGetUniformLocation(unsigned program, const char *name);
void glUniformMatrix4fv(int location, int count, unsigned char transpose, const float *value);
void glDeleteProgram(unsigned program);

// <SLES/OpenSLES.h>, <SLES/OpenSLES_Android.h>: interfaces are pointers to function tables.
typedef unsigned SLresult;
typedef const void *SLInterfaceID;
extern const SLInterfaceID SL_IID_ENGINE, SL_IID_PLAY, SL_IID_ANDROIDSIMPLEBUFFERQUEUE, SL_IID_VOLUME,
    SL_IID_RECORD, SL_IID_ANDROIDCONFIGURATION;
struct SLObject;
typedef const SLObject *const *SLObjectItf;
struct SLObject {
    SLresult (*Realize)(SLObjectItf, unsigned);
    void *Resume, *GetState;
    SLresult (*GetInterface)(SLObjectItf, SLInterfaceID, void *);
    void *RegisterCallback, *AbortAsyncOperation;
    void (*Destroy)(SLObjectItf);
    void *rest[3];
};
struct SLEngine;
typedef const SLEngine *const *SLEngineItf;
struct SLDataSource { void *locator, *format; };
struct SLEngine {
    void *CreateLEDDevice, *CreateVibraDevice;
    SLresult (*CreateAudioPlayer)(SLEngineItf, SLObjectItf *, SLDataSource *, SLDataSource *, unsigned,
                                  const SLInterfaceID *, const unsigned *);
    SLresult (*CreateAudioRecorder)(SLEngineItf, SLObjectItf *, SLDataSource *, SLDataSource *, unsigned,
                                    const SLInterfaceID *, const unsigned *);
    void *CreateMidiPlayer, *CreateListener, *Create3DGroup;
    SLresult (*CreateOutputMix)(SLEngineItf, SLObjectItf *, unsigned, const SLInterfaceID *, const unsigned *);
    void *rest[7];
};
struct SLPlay;
typedef const SLPlay *const *SLPlayItf;
struct SLPlay {
    SLresult (*SetPlayState)(SLPlayItf, unsigned);
    void *GetPlayState, *GetDuration;
    SLresult (*GetPosition)(SLPlayItf, unsigned *);
    void *rest[8];
};
struct SLRecord;
typedef const SLRecord *const *SLRecordItf;
struct SLRecord {
    SLresult (*SetRecordState)(SLRecordItf, unsigned);
    SLresult (*GetRecordState)(SLRecordItf, unsigned *);
    void *rest[10];
};
struct SLConfig;
typedef const SLConfig *const *SLConfigItf;
struct SLConfig {
    SLresult (*SetConfiguration)(SLConfigItf, const char *, const void *, unsigned);
    SLresult (*GetConfiguration)(SLConfigItf, const char *, unsigned *, void *);
    void *AcquireJavaProxy, *ReleaseJavaProxy;
};
struct SLQueue;
typedef const SLQueue *const *SLQueueItf;
struct SLQueue {
    SLresult (*Enqueue)(SLQueueItf, const void *, unsigned);
    void *Clear, *GetState;
    SLresult (*RegisterCallback)(SLQueueItf, void (*)(SLQueueItf, void *), void *);
};
SLresult slCreateEngine(SLObjectItf *engine, unsigned n_options, const void *options, unsigned n,
                        const SLInterfaceID *ids, const unsigned *required);

// <media/NdkMediaCodec.h> (API 28+ parts), <media/NdkImageReader.h>, <android/surface_control.h>,
// <android/sensor.h>, <android/multinetwork.h>, <pthread.h> cleanup handlers.
struct AMediaCodecOnAsyncNotifyCallback {
    void (*input)(AMediaCodec *, void *, int);
    void (*output)(AMediaCodec *, void *, int, AMediaCodecBufferInfo *);
    void (*format)(AMediaCodec *, void *, AMediaFormat *);
    void (*error)(AMediaCodec *, void *, int, int, const char *);
};
int AMediaCodec_setAsyncNotifyCallback(AMediaCodec *c, AMediaCodecOnAsyncNotifyCallback cb, void *data);
int AMediaCodec_getName(AMediaCodec *c, char **out);
void AMediaCodec_releaseName(AMediaCodec *c, char *name);
extern const char *AMEDIAFORMAT_KEY_LATENCY;
int usleep(unsigned us);
struct AImageReader;
struct AImage;
struct AImageReader_ImageListener { void *context; void (*onImageAvailable)(void *, AImageReader *); };
int AImageReader_newWithUsage(int w, int h, int format, unsigned long usage, int max, AImageReader **out);
void AImageReader_delete(AImageReader *r);
int AImageReader_getWindow(AImageReader *r, ANativeWindow **out);
int AImageReader_setImageListener(AImageReader *r, AImageReader_ImageListener *l);
int AImageReader_acquireLatestImageAsync(AImageReader *r, AImage **out, int *fence);
void AImage_deleteAsync(AImage *i, int fence);
int AImage_getWidth(const AImage *i, int *out);
int AImage_getHeight(const AImage *i, int *out);
int AImage_getFormat(const AImage *i, int *out);
int AImage_getHardwareBuffer(const AImage *i, AHardwareBuffer **out);
jobject ANativeWindow_toSurface(JNIEnv *env, ANativeWindow *w);
void *ASurfaceControl_createFromWindow(void *window, const char *name);
int ASensor_getMinDelay(const void *sensor);
int android_setsocknetwork(unsigned long network, int fd);
int android_setprocnetwork(unsigned long network);
int android_getprocnetwork(unsigned long *network);
int android_tag_socket(int fd, unsigned tag);
int android_getnetworkblockedreason(int fd);
struct __pthread_cleanup_t { __pthread_cleanup_t *prev; void (*routine)(void *); void *arg; };
void __pthread_cleanup_push(__pthread_cleanup_t *c, void (*routine)(void *), void *arg);
void __pthread_cleanup_pop(__pthread_cleanup_t *c, int execute);
void pthread_exit(void *value);
int open(const char *path, int flags, ...);
int close(int fd);
int pipe2(int fds[2], int flags);
const char *strrchr(const char *s, int c);
// <android/font_matcher.h>, <android/system_fonts.h>, <android/font.h> (API 29).
struct AFontMatcher;
struct AFont;
struct ASystemFontIterator;
AFontMatcher *AFontMatcher_create(void);
void AFontMatcher_destroy(AFontMatcher *m);
void AFontMatcher_setStyle(AFontMatcher *m, unsigned short weight, bool italic);
void AFontMatcher_setLocales(AFontMatcher *m, const char *tags);
AFont *AFontMatcher_match(const AFontMatcher *m, const char *family, const unsigned short *text,
                          unsigned len, unsigned *run);
void AFont_close(AFont *f);
const char *AFont_getFontFilePath(const AFont *f);
unsigned short AFont_getWeight(const AFont *f);
bool AFont_isItalic(const AFont *f);
ASystemFontIterator *ASystemFontIterator_open(void);
AFont *ASystemFontIterator_next(ASystemFontIterator *it);
void ASystemFontIterator_close(ASystemFontIterator *it);
}

static __thread int tls_value = 5;

static long now_us() {
    timespec ts;
    clock_gettime(1, &ts);
    return ts.tv_sec * 1000000 + ts.tv_nsec / 1000;
}

// std::string's ABI in libc++ (namespace __ndk1): 24 bytes; a short string keeps its size
// times two in the first byte and its characters from the second.
struct ndk_string { unsigned char bytes[24]; };
ndk_string to_string_int(int) __asm__("_ZNSt6__ndk19to_stringEi");
void string_dtor(ndk_string *) __asm__("_ZNSt6__ndk112basic_stringIcNS_11char_traitsIcEENS_9allocatorIcEEED1Ev");

static void *thread_main(void *arg) {
    *(int *)arg *= 3;
    return arg;
}

static int thrower(int x) {
    if (x > 0) throw x * 2;
    return x;
}

extern "C" jstring Java_com_example_ndk_MainActivity_hello(JNIEnv *env, jclass, jstring who) {
    const char *w = GetStringUTFChars(env, who);
    char buf[64];
    snprintf(buf, sizeof buf, "from native, %s", w);
    ReleaseStringUTFChars(env, who, w);
    return NewStringUTF(env, buf);
}

extern "C" jint Java_com_example_ndk_MainActivity_twice__I(JNIEnv *, jclass, jint x) { return 2 * x; }

extern "C" jint Java_com_example_ndk_MainActivity_twice__Ljava_lang_String_2(JNIEnv *env, jclass, jstring s) {
    const char *c = GetStringUTFChars(env, s);
    jint n = 2 * (jint)strlen(c);
    ReleaseStringUTFChars(env, s, c);
    return n;
}

static jint add(JNIEnv *, jobject, jint a, jint b) { return a + b; }

extern "C" jstring Java_com_example_ndk_MainActivity_libc(JNIEnv *env, jclass) {
    int *n = (int *)malloc(sizeof(int));
    *n = 14;
    pthread_t t;
    void *ret = 0;
    int created = pthread_create(&t, 0, thread_main, n);
    pthread_join(t, &ret);
    __android_log_print(4, "NdkNative", "thread said %d", *(int *)ret);
    int caught = 0;
    try {
        thrower(21);
    } catch (int v) {
        caught = v;
    } catch (...) {
        // Catching everything here needs no _Unwind_Resume, which NDK builds take from a
        // static libunwind this test does not have.
        caught = -1;
    }
    ndk_string s = to_string_int(12345);
    int len = s.bytes[0] / 2;
    char digits[24] = {0};
    for (int i = 0; i < len && i < 23; i++) digits[i] = (char)s.bytes[1 + i];
    string_dtor(&s);
    char buf[128];
    snprintf(buf, sizeof buf, "created=%d thread=%d caught=%d string=%s", created, *n, caught, digits);
    free(n);
    return NewStringUTF(env, buf);
}

// A trap hook as Meta's libraries install them on host libc and on our shims: the function's
// first byte becomes `sti` (privileged: SIGSEGV with si_code SI_KERNEL) and the library's
// SIGSEGV handler moves the thread to the replacement. labs resolves to the host's libc,
// dlopen to the runtime's own shim.
extern "C" {
long labs(long);
void *dlopen(const char *, int);
int mprotect(void *, size_t, int);
struct bionic_sigaction { int flags; void *handler; unsigned long mask; void *restorer; };
int sigaction(int, const bionic_sigaction *, bionic_sigaction *);
int sigfillset(unsigned long *);
int sigismember(const unsigned long *, int);
int pthread_sigmask(int, const unsigned long *, unsigned long *);
}
static unsigned char *trap_at;
static void *trap_to;
static long trap_hook(long x) { return x + 1000; }
static void *trap_dlopen(const char *, int) { return (void *)&trap_at; }
static void trap_handler(int, void *, void *uc) {
    // ucontext_t: uc_flags, uc_link, uc_stack (24 bytes), then gregs; REG_RIP is 16.
    long *rip = (long *)((char *)uc + 40 + 16 * 8);
    if (*rip == (long)trap_at) *rip = (long)trap_to;
}
static void trap_patch(unsigned char byte) {
    void *page = (void *)((long)trap_at & ~4095L);
    mprotect(page, 8192, 7);
    *trap_at = byte;
    mprotect(page, 8192, 5);
}

static long raw_syscall(long n, long a = 0, long b = 0, long c = 0, long d = 0) {
    long r;
    register long r10 asm("r10") = d;
    asm volatile("syscall" : "=a"(r) : "a"(n), "D"(a), "S"(b), "d"(c), "r"(r10) : "rcx", "r11", "memory");
    return r;
}

// Meta's ForkJail (libstartup.so) with every signal blocked: a raw clone (no atfork
// handlers), then in the child every signal's action reset to SIG_DFL by raw rt_sigaction
// (bypassing any sigaction wrapper), the mask restored through sigprocmask, and the job run;
// the child leaves by exit_group. The job calls the trap-hooked dlopen, as Instagram's GPU
// query child does, and with `crash` then faults for real, which must take the default
// action ForkJail asked for. Returns the child's exit status (42: the hook ran), or 1000 +
// the signal that killed it.
static int trap_fork_jail(void *(*d)(const char *, int), const unsigned long *saved, bool crash) {
    long pid = raw_syscall(56 /* clone */, 17 /* SIGCHLD */, 0, 0, 0);
    if (pid == 0) {
        long nocore[2] = {0, 0};
        raw_syscall(160 /* setrlimit */, 4 /* RLIMIT_CORE */, (long)nocore);
        long dfl[4] = {0, 0, 0, 0};
        for (long sig = 1; sig < 65; sig++)
            if (sig != 9 && sig != 19 && (sig < 32 || sig > 34))
                raw_syscall(13 /* rt_sigaction */, sig, (long)dfl, 0, 8);
        pthread_sigmask(2 /* SIG_SETMASK */, saved, nullptr);
        bool hooked = d("libnone.so", 2) == (void *)&trap_at;
        if (crash) *(volatile int *)(long)hooked = 0;
        raw_syscall(231 /* exit_group */, hooked ? 42 : 1);
    }
    if (pid < 0) return -1;
    int status = 0;
    while (raw_syscall(61 /* wait4 */, pid, (long)&status, 0, 0) == -4 /* EINTR */) {
    }
    return (status & 0x7f) ? 1000 + (status & 0x7f) : (status >> 8) & 0xff;
}

extern "C" jstring Java_com_example_ndk_MainActivity_trapHook(JNIEnv *env, jclass) {
    long (*volatile f)(long) = labs;
    trap_at = (unsigned char *)f;
    trap_to = (void *)trap_hook;
    bionic_sigaction act = {4 /* SA_SIGINFO */, (void *)trap_handler, 0, 0}, old;
    sigaction(11, &act, &old);
    unsigned char first = *trap_at;
    trap_patch(0xfb);
    long hooked = f(-5);
    trap_patch(first);

    // The dlopen shim, called with every signal blocked, as from a thread Meta's code
    // started that way: SIGSEGV stays deliverable, as ART's sigchain keeps it.
    void *(*volatile d)(const char *, int) = dlopen;
    trap_at = (unsigned char *)d;
    trap_to = (void *)trap_dlopen;
    first = *trap_at;
    unsigned long all, saved, now;
    sigfillset(&all);
    pthread_sigmask(0 /* SIG_BLOCK */, &all, &saved);
    pthread_sigmask(0, nullptr, &now);
    trap_patch(0xfb);
    bool dl = d("libnone.so", 2) == (void *)&trap_at;
    int jail = trap_fork_jail(d, &saved, false), jail_crash = trap_fork_jail(d, &saved, true);
    trap_patch(first);
    pthread_sigmask(2 /* SIG_SETMASK */, &saved, nullptr);
    sigaction(11, &old, 0);
    char buf[128];
    snprintf(buf, sizeof buf, "hooked %ld after %ld dlopen=%d segv=%d usr1=%d jail=%d %d", hooked,
             f(-5), dl, sigismember(&now, 11), sigismember(&now, 10), jail, jail_crash);
    return NewStringUTF(env, buf);
}

// HotSpot's own traps next to an app's SIGILL handler, as Instagram's breakpad installs one:
// HotSpot deoptimizes a compiled method that is on a stack by writing its deoptimization
// instruction (0f ff 00) over the method's call returns, and handles the SIGILL itself.
// JitTraps.watch(true) installs a SIGILL handler through the runtime's sigaction (chaining to
// the action it reports, the JVM's) and, by raw rt_sigaction, a counter in front of whatever
// the kernel calls now (the runtime's dispatcher). Each counts the deoptimization traps it
// sees; watch(false) puts both back. count(app) returns the app handler's count,
// else the kernel-side one.
struct kernel_sigaction { void *handler; unsigned long flags; void *restorer; unsigned long mask; };
static bionic_sigaction jit_old_app;
static kernel_sigaction jit_old_kernel;
static volatile int jit_app_traps, jit_all_traps;
static bool jit_deopt_at(void *uc) {
    unsigned char *pc = *(unsigned char **)((char *)uc + 40 + 16 * 8);
    return pc[0] == 0x0f && pc[1] == 0xff;
}
static void jit_app_handler(int sig, void *info, void *uc) {
    if (jit_deopt_at(uc)) __atomic_add_fetch(&jit_app_traps, 1, __ATOMIC_RELAXED);
    ((void (*)(int, void *, void *))jit_old_app.handler)(sig, info, uc);
}
static void jit_kernel_handler(int sig, void *info, void *uc) {
    if (jit_deopt_at(uc)) __atomic_add_fetch(&jit_all_traps, 1, __ATOMIC_RELAXED);
    ((void (*)(int, void *, void *))jit_old_kernel.handler)(sig, info, uc);
}
extern "C" void Java_com_example_ndk_JitTraps_watch(JNIEnv *, jclass, unsigned char on) {
    if (on) {
        bionic_sigaction act = {4 /* SA_SIGINFO */, (void *)jit_app_handler, 0, 0};
        sigaction(4 /* SIGILL */, &act, &jit_old_app);
        raw_syscall(13 /* rt_sigaction */, 4, 0, (long)&jit_old_kernel, 8);
        kernel_sigaction counter = jit_old_kernel;
        counter.handler = (void *)jit_kernel_handler;
        raw_syscall(13, 4, (long)&counter, 0, 8);
    } else {
        raw_syscall(13, 4, (long)&jit_old_kernel, 0, 8);
        sigaction(4, &jit_old_app, nullptr);
    }
}
extern "C" jint Java_com_example_ndk_JitTraps_count(JNIEnv *, jclass, unsigned char app) {
    return app ? jit_app_traps : jit_all_traps;
}

extern "C" jstring Java_com_example_ndk_MainActivity_asset(JNIEnv *env, jclass, jobject assets, jstring name) {
    const char *nm = GetStringUTFChars(env, name);
    AAsset *a = AAssetManager_open(AAssetManager_fromJava(env, assets), nm, 0);
    ReleaseStringUTFChars(env, name, nm);
    if (!a) return NewStringUTF(env, "null");
    char buf[64] = {0};
    int got = AAsset_read(a, buf, sizeof buf - 1);
    long len = AAsset_getLength(a);
    AAsset_close(a);
    while (got > 0 && buf[got - 1] == '\n') buf[--got] = 0;
    char out[96];
    snprintf(out, sizeof out, "%s (%ld bytes)", buf, len);
    return NewStringUTF(env, out);
}

// Reads the first pixel (premultiplied RGBA bytes), writes (0,0) and the last pixel, and
// times lock + unlock (I/NdkNative, not compared).
extern "C" jstring Java_com_example_ndk_MainActivity_bitmap(JNIEnv *env, jclass, jobject bmp) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bmp, &info) != 0) return NewStringUTF(env, "getInfo failed");
    unsigned char *px;
    if (AndroidBitmap_lockPixels(env, bmp, (void **)&px) != 0) return NewStringUTF(env, "lock failed");
    char out[128];
    snprintf(out, sizeof out, "%ux%u stride %u format %d first %02x%02x%02x%02x", info.width,
             info.height, info.stride, info.format, px[0], px[1], px[2], px[3]);
    px[0] = 0x11, px[1] = 0x22, px[2] = 0x33, px[3] = 0xff;
    unsigned char *last = px + (info.height - 1) * info.stride + (info.width - 1) * 4;
    last[0] = 0x80, last[1] = 0, last[2] = 0, last[3] = 0x80;  // premultiplied half-red
    AndroidBitmap_unlockPixels(env, bmp);
    const int rounds = 10;
    long t0 = now_us();
    for (int i = 0; i < rounds; i++) {
        AndroidBitmap_lockPixels(env, bmp, (void **)&px);
        px[4] ^= 1;
        AndroidBitmap_unlockPixels(env, bmp);
    }
    __android_log_print(4, "NdkNative", "bitmap %ux%u lock+unlock %ld us", info.width, info.height,
                        (now_us() - t0) / rounds);
    return NewStringUTF(env, out);
}

// Describes the Java buffer and writes its first pixel (RGBA bytes) through a CPU lock.
extern "C" jstring Java_com_example_ndk_MainActivity_hardwareBuffer(JNIEnv *env, jclass, jobject hb) {
    AHardwareBuffer *b = AHardwareBuffer_fromHardwareBuffer(env, hb);
    if (!b) return NewStringUTF(env, "fromHardwareBuffer failed");
    AHardwareBuffer_Desc d;
    AHardwareBuffer_describe(b, &d);
    unsigned char *px;
    if (AHardwareBuffer_lock(b, 0x30, -1, 0, (void **)&px) != 0) return NewStringUTF(env, "lock failed");
    px[0] = 0x11, px[1] = 0x22, px[2] = 0x33, px[3] = 0xff;
    int fence = 5;
    int unlocked = AHardwareBuffer_unlock(b, &fence);
    char s[96];
    snprintf(s, sizeof s, "%ux%u format %u stride %u unlock %d fence %d", d.width, d.height,
             d.format, d.stride, unlocked, fence);
    return NewStringUTF(env, s);
}

// A native 6x4 YCbCr 4:2:0 buffer (3 planes, V after Y and U) as a Java HardwareBuffer;
// null if its planes are wrong.
extern "C" jobject Java_com_example_ndk_MainActivity_yuvBuffer(JNIEnv *env, jclass) {
    AHardwareBuffer_Desc yd = {6, 4, 1, 0x23, 0x33, 0, 0, 0};
    AHardwareBuffer *yuv;
    if (AHardwareBuffer_allocate(&yd, &yuv) != 0) return 0;
    AHardwareBuffer_Planes p;
    int r = AHardwareBuffer_lockPlanes(yuv, 0x3, -1, 0, &p);
    long v = (unsigned char *)p.planes[2].data - (unsigned char *)p.planes[0].data;
    AHardwareBuffer_unlock(yuv, 0);
    jobject o = r == 0 && p.planeCount == 3 && v == 24 + 6 ? AHardwareBuffer_toHardwareBuffer(env, yuv) : 0;
    AHardwareBuffer_release(yuv);
    return o;
}

// GL enums.
enum : unsigned {
    TEX_2D = 0x0DE1, FB = 0x8D40, RB = 0x8D41, COLOR0 = 0x8CE0, RGBA = 0x1908, UBYTE = 0x1401,
    NATIVE_BUFFER = 0x3140, MIN_FILTER = 0x2801, NEAREST = 0x2600,
};

// The RGBA bytes at (x, y) of a locked 4-byte buffer, as 0xRRGGBBAA.
static unsigned rgba_at(const unsigned char *px, unsigned stride, int x, int y) {
    const unsigned char *p = px + (y * stride + x) * 4;
    return (unsigned)p[0] << 24 | p[1] << 16 | p[2] << 8 | p[3];
}

// An AHardwareBuffer as a GL image both ways, on a surfaceless GLES 3 context: cleared through
// a texture FBO and a renderbuffer FBO and read under a CPU lock, then written under a lock
// and sampled into a plain texture read with glReadPixels. Logs 1080p lock timings.
extern "C" jstring Java_com_example_ndk_MainActivity_hardwareBufferGl(JNIEnv *env, jclass) {
    void *dpy = eglGetDisplay(0);
    int major = 0, minor = 0, n = 0;
    void *config;
    const int cfg[] = {0x3040, 0x40, 0x3033, 0, 0x3038};  // ES 3, any surface type
    const int ca[] = {0x3098, 3, 0x3038};
    if (!eglInitialize(dpy, &major, &minor) || !eglChooseConfig(dpy, cfg, &config, 1, &n) || n < 1)
        return NewStringUTF(env, "no config");
    void *ctx = eglCreateContext(dpy, config, 0, ca);
    if (!ctx || !eglMakeCurrent(dpy, 0, 0, ctx)) return NewStringUTF(env, "no context");
    const char *ext = eglQueryString(dpy, 0x3055);
    bool has_ext = ext && strstr(ext, "EGL_ANDROID_get_native_client_buffer") &&
                   strstr(ext, "EGL_ANDROID_image_native_buffer");
    const unsigned long usage = 0x300 | 0x33;  // GPU sampled + color output, CPU read/write often
    const int preserved[] = {0x30D2, 1, 0x3038};

    // GPU -> CPU through a texture.
    AHardwareBuffer_Desc d = {64, 32, 1, 1, usage, 0, 0, 0};
    AHardwareBuffer *b;
    if (AHardwareBuffer_allocate(&d, &b) != 0) return NewStringUTF(env, "allocate failed");
    void *img = eglCreateImageKHR(dpy, 0, NATIVE_BUFFER, eglGetNativeClientBufferANDROID(b), preserved);
    if (!img) return NewStringUTF(env, "no image");
    unsigned tex, fbo[2];
    glGenTextures(1, &tex);
    glBindTexture(TEX_2D, tex);
    glTexParameteri(TEX_2D, MIN_FILTER, NEAREST);
    glEGLImageTargetTexture2DOES(TEX_2D, img);
    glGenFramebuffers(2, fbo);
    glBindFramebuffer(FB, fbo[0]);
    glFramebufferTexture2D(FB, COLOR0, TEX_2D, tex, 0);
    unsigned status = glCheckFramebufferStatus(FB);
    glViewport(0, 0, 64, 32);
    glClearColor(0.2f, 0.4f, 0.6f, 1);
    glClear(0x4000);
    glFinish();
    unsigned char *px;
    AHardwareBuffer_lock(b, 0x3, -1, 0, (void **)&px);
    unsigned gpu[2] = {rgba_at(px, 64, 0, 0), rgba_at(px, 64, 63, 31)};
    AHardwareBuffer_unlock(b, 0);

    // GPU -> CPU through a renderbuffer.
    AHardwareBuffer_Desc rd = {16, 16, 1, 1, usage, 0, 0, 0};
    AHardwareBuffer *rbuf;
    AHardwareBuffer_allocate(&rd, &rbuf);
    void *rimg = eglCreateImageKHR(dpy, 0, NATIVE_BUFFER, eglGetNativeClientBufferANDROID(rbuf), 0);
    unsigned rb;
    glGenRenderbuffers(1, &rb);
    glBindRenderbuffer(RB, rb);
    glEGLImageTargetRenderbufferStorageOES(RB, rimg);
    glBindFramebuffer(FB, fbo[1]);
    glFramebufferRenderbuffer(FB, COLOR0, RB, rb);
    glViewport(0, 0, 16, 16);
    glClearColor(1, 0, 0, 1);
    glClear(0x4000);
    glFinish();
    AHardwareBuffer_lock(rbuf, 0x3, -1, 0, (void **)&px);
    unsigned from_rb = rgba_at(px, 16, 8, 8);
    AHardwareBuffer_unlock(rbuf, 0);

    // CPU -> GPU: rows 0-15 green, 16-31 blue, sampled into a plain texture.
    AHardwareBuffer_lock(b, 0x30, -1, 0, (void **)&px);
    for (int i = 0; i < 64 * 32; i++) {
        unsigned char *p = px + i * 4;
        p[0] = 0, p[1] = i < 64 * 16 ? 0xff : 0, p[2] = i < 64 * 16 ? 0 : 0xff, p[3] = 0xff;
    }
    AHardwareBuffer_unlock(b, 0);
    unsigned out;
    glGenTextures(1, &out);
    glBindTexture(TEX_2D, out);
    glTexImage2D(TEX_2D, 0, RGBA, 64, 32, 0, RGBA, UBYTE, 0);
    glBindFramebuffer(FB, fbo[0]);
    glFramebufferTexture2D(FB, COLOR0, TEX_2D, out, 0);
    const char *vs = "attribute vec2 p; varying vec2 uv;"
                     "void main() { uv = p * 0.5 + 0.5; gl_Position = vec4(p, 0.0, 1.0); }";
    const char *fs = "precision mediump float; varying vec2 uv; uniform sampler2D t;"
                     "void main() { gl_FragColor = texture2D(t, uv); }";
    unsigned prog = glCreateProgram();
    for (int i = 0; i < 2; i++) {
        unsigned sh = glCreateShader(i ? 0x8B30 : 0x8B31);  // fragment, vertex
        glShaderSource(sh, 1, i ? &fs : &vs, 0);
        glCompileShader(sh);
        glAttachShader(prog, sh);
    }
    glBindAttribLocation(prog, 0, "p");
    glLinkProgram(prog);
    glUseProgram(prog);
    static const float quad[] = {-1, -1, 1, -1, -1, 1, 1, 1};
    glVertexAttribPointer(0, 2, 0x1406, 0, 0, quad);
    glEnableVertexAttribArray(0);
    glViewport(0, 0, 64, 32);
    glBindTexture(TEX_2D, tex);
    glDrawArrays(5, 0, 4);  // GL_TRIANGLE_STRIP
    unsigned char lo[4], hi[4];
    glReadPixels(5, 5, 1, 1, RGBA, UBYTE, lo);
    glReadPixels(5, 25, 1, 1, RGBA, UBYTE, hi);
    unsigned err = glGetError();

    // 1080p: a CPU read lock reads the texture back, a CPU write unlock uploads it.
    AHardwareBuffer_Desc hd = {1920, 1080, 1, 1, usage, 0, 0, 0};
    AHardwareBuffer *big;
    AHardwareBuffer_allocate(&hd, &big);
    void *bimg = eglCreateImageKHR(dpy, 0, NATIVE_BUFFER, eglGetNativeClientBufferANDROID(big), 0);
    glBindTexture(TEX_2D, tex);
    glEGLImageTargetTexture2DOES(TEX_2D, bimg);
    glFramebufferTexture2D(FB, COLOR0, TEX_2D, tex, 0);
    glViewport(0, 0, 1920, 1080);
    const int rounds = 10;
    long read_us = 0, write_us = 0;
    for (int i = 0; i < rounds; i++) {
        glClear(0x4000);
        long t0 = now_us();
        AHardwareBuffer_lock(big, 0x3, -1, 0, (void **)&px);
        AHardwareBuffer_unlock(big, 0);
        long t1 = now_us();
        AHardwareBuffer_lock(big, 0x30, -1, 0, (void **)&px);
        px[0] ^= 1;
        AHardwareBuffer_unlock(big, 0);
        read_us += t1 - t0, write_us += now_us() - t1;
    }
    __android_log_print(4, "NdkNative", "hardware buffer 1920x1080 read lock %ld us, write unlock %ld us",
                        read_us / rounds, write_us / rounds);

    glBindFramebuffer(FB, 0);
    glDeleteFramebuffers(2, fbo);
    glDeleteRenderbuffers(1, &rb);
    glDeleteTextures(1, &tex);
    glDeleteTextures(1, &out);
    unsigned destroyed = eglDestroyImageKHR(dpy, img) && eglDestroyImageKHR(dpy, rimg) &&
                         eglDestroyImageKHR(dpy, bimg);
    AHardwareBuffer_release(b);
    AHardwareBuffer_release(rbuf);
    AHardwareBuffer_release(big);
    eglMakeCurrent(dpy, 0, 0, 0);
    eglDestroyContext(dpy, ctx);
    char s[160];
    snprintf(s, sizeof s, "ext=%d fbo=%x gpu %08x %08x rb %08x cpu %02x%02x%02x%02x %02x%02x%02x%02x destroyed=%u err=%x",
             has_ext, status, gpu[0], gpu[1], from_rb, lo[0], lo[1], lo[2], lo[3], hi[0], hi[1], hi[2], hi[3],
             destroyed, err);
    return NewStringUTF(env, s);
}

// ASurfaceTexture over a Java SurfaceTexture (64x32): a CPU frame (top half red, bottom
// blue) posted through its producer window, latched into an external texture of a
// surfaceless GLES 3 context and sampled through the transform matrix into a plain texture,
// whose bottom row must be the frame's bottom (blue) as on Android. Attaching twice and
// detaching twice fail (INVALID_OPERATION).
extern "C" jstring Java_com_example_ndk_MainActivity_surfaceTexture(JNIEnv *env, jclass, jobject jst) {
    ASurfaceTexture *st = ASurfaceTexture_fromSurfaceTexture(env, jst);
    if (!st) return NewStringUTF(env, "no ASurfaceTexture");
    ANativeWindow *w = ASurfaceTexture_acquireANativeWindow(st);
    if (!w) return NewStringUTF(env, "no window");
    int ww = ANativeWindow_getWidth(w), wh = ANativeWindow_getHeight(w);
    ANativeWindow_Buffer b;
    if (ANativeWindow_lock(w, &b, 0) != 0) return NewStringUTF(env, "lock failed");
    for (int y = 0; y < b.height; y++) {
        unsigned char *row = (unsigned char *)b.bits + y * b.stride * 4;
        for (int x = 0; x < b.width; x++) {
            row[4 * x] = y < b.height / 2 ? 0xff : 0, row[4 * x + 1] = 0;
            row[4 * x + 2] = y < b.height / 2 ? 0 : 0xff, row[4 * x + 3] = 0xff;
        }
    }
    int posted = ANativeWindow_unlockAndPost(w);

    void *dpy = eglGetDisplay(0);
    int major = 0, minor = 0, n = 0;
    void *config;
    const int cfg[] = {0x3040, 0x40, 0x3033, 0, 0x3038};  // ES 3, any surface type
    const int ca[] = {0x3098, 3, 0x3038};
    if (!eglInitialize(dpy, &major, &minor) || !eglChooseConfig(dpy, cfg, &config, 1, &n) || n < 1)
        return NewStringUTF(env, "no config");
    void *ctx = eglCreateContext(dpy, config, 0, ca);
    if (!ctx || !eglMakeCurrent(dpy, 0, 0, ctx)) return NewStringUTF(env, "no context");
    unsigned tex[2], fbo;
    glGenTextures(2, tex);
    int attach = ASurfaceTexture_attachToGLContext(st, tex[0]);
    int attach2 = ASurfaceTexture_attachToGLContext(st, tex[0]);
    int update = ASurfaceTexture_updateTexImage(st);
    float m[16];
    ASurfaceTexture_getTransformMatrix(st, m);
    long ts = ASurfaceTexture_getTimestamp(st);

    glBindTexture(TEX_2D, tex[1]);
    glTexImage2D(TEX_2D, 0, RGBA, 64, 32, 0, RGBA, UBYTE, 0);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(FB, fbo);
    glFramebufferTexture2D(FB, COLOR0, TEX_2D, tex[1], 0);
    const char *vs = "attribute vec2 p; uniform mat4 m; varying vec2 uv;"
                     "void main() { uv = (m * vec4(p * 0.5 + 0.5, 0.0, 1.0)).xy;"
                     " gl_Position = vec4(p, 0.0, 1.0); }";
    const char *fs = "#extension GL_OES_EGL_image_external : require\n"
                     "precision mediump float; varying vec2 uv; uniform samplerExternalOES t;"
                     "void main() { gl_FragColor = texture2D(t, uv); }";
    unsigned prog = glCreateProgram();
    for (int i = 0; i < 2; i++) {
        unsigned sh = glCreateShader(i ? 0x8B30 : 0x8B31);  // fragment, vertex
        glShaderSource(sh, 1, i ? &fs : &vs, 0);
        glCompileShader(sh);
        glAttachShader(prog, sh);
    }
    glBindAttribLocation(prog, 0, "p");
    glLinkProgram(prog);
    glUseProgram(prog);
    glUniformMatrix4fv(glGetUniformLocation(prog, "m"), 1, 0, m);
    static const float quad[] = {-1, -1, 1, -1, -1, 1, 1, 1};
    glVertexAttribPointer(0, 2, 0x1406, 0, 0, quad);
    glEnableVertexAttribArray(0);
    glViewport(0, 0, 64, 32);
    glBindTexture(0x8D65, tex[0]);  // GL_TEXTURE_EXTERNAL_OES
    glDrawArrays(5, 0, 4);          // GL_TRIANGLE_STRIP
    unsigned char lo[4], hi[4];
    glReadPixels(5, 5, 1, 1, RGBA, UBYTE, lo);
    glReadPixels(5, 26, 1, 1, RGBA, UBYTE, hi);
    unsigned err = glGetError();

    int detach = ASurfaceTexture_detachFromGLContext(st);
    int detach2 = ASurfaceTexture_detachFromGLContext(st);
    glBindFramebuffer(FB, 0);
    glDeleteFramebuffers(1, &fbo);
    glDeleteTextures(2, tex);
    glDeleteProgram(prog);
    ANativeWindow_release(w);
    ASurfaceTexture_release(st);
    eglMakeCurrent(dpy, 0, 0, 0);
    eglDestroyContext(dpy, ctx);
    char s[200];
    snprintf(s, sizeof s,
             "window %dx%d posted %d attach %d again %d update %d timestamp %s matrix %g %g "
             "bottom %02x%02x%02x%02x top %02x%02x%02x%02x detach %d again %d err %x",
             ww, wh, posted, attach, attach2, update, ts > 0 ? "ok" : "zero", m[5], m[13], lo[0], lo[1],
             lo[2], lo[3], hi[0], hi[1], hi[2], hi[3], detach, detach2, err);
    return NewStringUTF(env, s);
}

static void *tls_thread(void *arg) {
    int *out = (int *)arg;
    out[0] = tls_value;
    out[1] = tlsdesc_get();
    tls_value = 7;
    tlsdesc_set(70);
    out[2] = tls_value + tlsdesc_get();
    return 0;
}

// ELF TLS: a general-dynamic __thread variable and a TLSDESC one; each thread starts from the
// initial values and keeps its own copy.
extern "C" jstring Java_com_example_ndk_MainActivity_tls(JNIEnv *env, jclass) {
    tls_value = 6;
    tlsdesc_set(60);
    int seen[3] = {0};
    pthread_t t;
    pthread_create(&t, 0, tls_thread, seen);
    pthread_join(t, 0);
    char out[96];
    snprintf(out, sizeof out, "main %d %d thread %d %d then %d", tls_value, tlsdesc_get(), seen[0],
             seen[1], seen[2]);
    return NewStringUTF(env, out);
}

extern "C" jstring Java_com_example_ndk_MainActivity_net(JNIEnv *env, jclass) {
    addrinfo hints = {};
    hints.ai_flags = 0x2 | 0x8;  // AI_CANONNAME | AI_NUMERICSERV
    hints.ai_family = 2;         // AF_INET
    hints.ai_socktype = 1;       // SOCK_STREAM
    addrinfo *res = 0;
    int r = getaddrinfo("localhost", "80", &hints, &res);
    if (r != 0) {
        char out[32];
        snprintf(out, sizeof out, "error %d", r);
        return NewStringUTF(env, out);
    }
    const unsigned char *a = res->ai_addr->sa_data;  // port (2 bytes), then the IPv4 address
    char out[96];
    // The canonical name is the host's (localhost, localhost.localdomain, ...).
    bool canon = res->ai_canonname && strstr(res->ai_canonname, "localhost");
    snprintf(out, sizeof out, "%u.%u.%u.%u:%u family %d canon %s", a[2], a[3], a[4], a[5],
             a[0] << 8 | a[1], res->ai_addr->sa_family, canon ? "ok" : "wrong");
    freeaddrinfo(res);
    return NewStringUTF(env, out);
}

extern "C" jstring Java_com_example_ndk_MainActivity_regex(JNIEnv *env, jclass) {
    regex_t re;
    regmatch_t m[3];
    int c = regcomp(&re, "([a-z]+)-([0-9]+)", 1);  // REG_EXTENDED
    int e = regexec(&re, "id: abc-42!", 3, m, 0);
    int miss = regexec(&re, "nothing", 0, 0, 0);
    char out[96];
    snprintf(out, sizeof out, "comp %d nsub %d exec %d [%ld,%ld) [%ld,%ld) [%ld,%ld) miss %d", c,
             (int)re.re_nsub, e, m[0].rm_so, m[0].rm_eo, m[1].rm_so, m[1].rm_eo, m[2].rm_so, m[2].rm_eo,
             miss);
    regfree(&re);
    return NewStringUTF(env, out);
}

static void *sem_poster(void *arg) {
    sem_post((sem_t *)arg);
    return 0;
}

extern "C" jstring Java_com_example_ndk_MainActivity_sem(JNIEnv *env, jclass) {
    sem_t s;
    sem_init(&s, 0, 0);
    pthread_t t;
    pthread_create(&t, 0, sem_poster, &s);
    int waited = sem_wait(&s);
    pthread_join(t, 0);
    timespec deadline;
    clock_gettime(0, &deadline);  // CLOCK_REALTIME
    deadline.tv_nsec += 20000000;
    if (deadline.tv_nsec >= 1000000000) deadline.tv_sec++, deadline.tv_nsec -= 1000000000;
    int timed = sem_timedwait(&s, &deadline);
    int err = *__errno();
    sem_destroy(&s);
    char out[64];
    snprintf(out, sizeof out, "wait %d timedwait %d errno %d", waited, timed, err);
    return NewStringUTF(env, out);
}

// An ALooper prepared by native code on a thread before it becomes a Java Looper thread
// (Lynx's message loops): the thread's MessageQueue polls it, as on Android, where the queue
// takes the thread's native looper. A native thread then writes the looper's pipe while Java
// waits, and the callback must run on the looper's thread.
extern "C" {
struct ALooper;
ALooper *ALooper_prepare(int opts);
int ALooper_addFd(ALooper *l, int fd, int ident, int events, int (*cb)(int, int, void *), void *data);
pthread_t pthread_self(void);
long read(int fd, void *buf, size_t n);
long write(int fd, const void *buf, size_t n);
}
static struct {
    int fds[2];
    pthread_t thread;
    int on_thread;
    sem_t ran;
} adopted;

static int adopted_readable(int fd, int, void *) {
    char c;
    read(fd, &c, 1);
    adopted.on_thread = pthread_self() == adopted.thread;
    sem_post(&adopted.ran);
    return 0;  // unregisters the fd
}

extern "C" void Java_com_example_ndk_MainActivity_looperPrepare(JNIEnv *, jclass) {
    pipe2(adopted.fds, 02000000);  // O_CLOEXEC
    sem_init(&adopted.ran, 0, 0);
    adopted.thread = pthread_self();
    ALooper_addFd(ALooper_prepare(0), adopted.fds[0], -2 /* ALOOPER_POLL_CALLBACK */,
                  1 /* ALOOPER_EVENT_INPUT */, adopted_readable, 0);
}

static void *adopted_poker(void *) {
    write(adopted.fds[1], "x", 1);
    return 0;
}

extern "C" jstring Java_com_example_ndk_MainActivity_looperPoke(JNIEnv *env, jclass) {
    pthread_t t;
    pthread_create(&t, 0, adopted_poker, 0);
    pthread_join(t, 0);
    timespec deadline;
    clock_gettime(0, &deadline);  // CLOCK_REALTIME
    deadline.tv_sec += 5;
    int ran = sem_timedwait(&adopted.ran, &deadline) == 0;
    close(adopted.fds[0]);
    close(adopted.fds[1]);
    sem_destroy(&adopted.ran);
    char out[48];
    snprintf(out, sizeof out, "ran %d on its thread %d", ran, adopted.on_thread);
    return NewStringUTF(env, out);
}

// libmediandk: 160 A-law bytes (0xd5, a quiet sample) decoded through the framework's codec
// to 16-bit PCM, then end of stream; the output format and the first sample.
extern "C" jstring Java_com_example_ndk_MainActivity_media(JNIEnv *env, jclass) {
    char out[160];
    if (AMediaCodec_createDecoderByType("audio/x-nothing")) return NewStringUTF(env, "made a bogus codec");
    AMediaCodec *c = AMediaCodec_createDecoderByType("audio/g711-alaw");
    if (!c) return NewStringUTF(env, "no decoder");
    AMediaFormat *f = AMediaFormat_new();
    AMediaFormat_setString(f, AMEDIAFORMAT_KEY_MIME, "audio/g711-alaw");
    AMediaFormat_setInt32(f, AMEDIAFORMAT_KEY_SAMPLE_RATE, 8000);
    AMediaFormat_setInt32(f, AMEDIAFORMAT_KEY_CHANNEL_COUNT, 1);
    int configured = AMediaCodec_configure(c, f, 0, 0, 0);
    AMediaFormat_delete(f);
    int started = AMediaCodec_start(c);
    // The input format is the configured one; parameters reach the codec.
    int inRate = 0, bufRate = 0;
    AMediaFormat *inf = AMediaCodec_getInputFormat(c);
    if (inf) {
        AMediaFormat_getInt32(inf, AMEDIAFORMAT_KEY_SAMPLE_RATE, &inRate);
        AMediaFormat_delete(inf);
    }
    AMediaFormat *params = AMediaFormat_new();
    AMediaFormat_setInt32(params, "vendor.droiduin.test", 1);
    int set = AMediaCodec_setParameters(c, params);
    AMediaFormat_delete(params);
    int fed = 0, decoded = 0, eos = 0, first = 0, rate = 0, channels = 0, changed = 0;
    for (int round = 0; round < 200 && !eos; round++) {
        if (fed < 2) {
            long in = AMediaCodec_dequeueInputBuffer(c, 10000);
            if (in >= 0) {
                size_t cap = 0;
                unsigned char *buf = AMediaCodec_getInputBuffer(c, in, &cap);
                size_t n = fed == 0 && cap >= 160 ? 160 : 0;
                for (size_t i = 0; i < n; i++) buf[i] = 0xd5;
                AMediaCodec_queueInputBuffer(c, in, 0, n, fed * 20000, fed == 0 ? 0 : 4);
                fed++;
            }
        }
        AMediaCodecBufferInfo info;
        long o = AMediaCodec_dequeueOutputBuffer(c, &info, 10000);
        if (o == -2) {
            AMediaFormat *of = AMediaCodec_getOutputFormat(c);
            AMediaFormat_getInt32(of, AMEDIAFORMAT_KEY_SAMPLE_RATE, &rate);
            AMediaFormat_getInt32(of, AMEDIAFORMAT_KEY_CHANNEL_COUNT, &channels);
            AMediaFormat_delete(of);
            changed++;
        } else if (o >= 0) {
            size_t cap = 0;
            unsigned char *buf = AMediaCodec_getOutputBuffer(c, o, &cap);
            if (decoded == 0 && info.size >= 2) first = (short)(buf[info.offset] | buf[info.offset + 1] << 8);
            if (decoded == 0) {
                AMediaFormat *bf = AMediaCodec_getBufferFormat(c, o);
                if (bf) {
                    AMediaFormat_getInt32(bf, AMEDIAFORMAT_KEY_SAMPLE_RATE, &bufRate);
                    AMediaFormat_delete(bf);
                }
            }
            decoded += info.size;
            eos = (info.flags & 4) != 0;
            AMediaCodec_releaseOutputBuffer(c, o, false);
        }
    }
    int stopped = AMediaCodec_stop(c);
    AMediaCodec_delete(c);
    snprintf(out, sizeof out, "configure %d start %d decoded %d bytes eos %d format %d,%d changed %d first %d stop %d input %d buffer %d params %d",
             configured, started, decoded, eos, rate, channels, changed, first, stopped, inRate, bufRate, set);
    return NewStringUTF(env, out);
}

// libmediandk in async mode: the same A-law decode, driven from the codec's callbacks (on its
// own thread), the codec's name, and the latency key.
struct AsyncDecode { sem_t done; AMediaCodec *c; int fed, decoded, eos, formats; bool callback_thread; };

static void async_input(AMediaCodec *c, void *data, int index) {
    AsyncDecode *d = (AsyncDecode *)data;
    if (d->fed >= 2) return;
    size_t cap = 0;
    unsigned char *buf = AMediaCodec_getInputBuffer(c, index, &cap);
    size_t n = d->fed == 0 && cap >= 160 ? 160 : 0;
    for (size_t i = 0; i < n; i++) buf[i] = 0xd5;
    AMediaCodec_queueInputBuffer(c, index, 0, n, d->fed * 20000, d->fed == 0 ? 0 : 4);
    d->fed++;
}

static void async_output(AMediaCodec *c, void *data, int index, AMediaCodecBufferInfo *info) {
    AsyncDecode *d = (AsyncDecode *)data;
    d->decoded += info->size;
    AMediaCodec_releaseOutputBuffer(c, index, false);
    if (info->flags & 4) {
        d->eos = 1;
        sem_post(&d->done);
    }
}

static void async_format(AMediaCodec *, void *data, AMediaFormat *f) {
    ((AsyncDecode *)data)->formats++;
    AMediaFormat_delete(f);
}

static void async_error(AMediaCodec *, void *data, int, int, const char *) {
    sem_post(&((AsyncDecode *)data)->done);
}

extern "C" jstring Java_com_example_ndk_MainActivity_mediaAsync(JNIEnv *env, jclass) {
    AsyncDecode d = {};
    sem_init(&d.done, 0, 0);
    d.c = AMediaCodec_createDecoderByType("audio/g711-alaw");
    if (!d.c) return NewStringUTF(env, "no decoder");
    char *name = 0;
    int named = AMediaCodec_getName(d.c, &name);
    AMediaCodecOnAsyncNotifyCallback cb = {async_input, async_output, async_format, async_error};
    int set = AMediaCodec_setAsyncNotifyCallback(d.c, cb, &d);
    AMediaFormat *f = AMediaFormat_new();
    AMediaFormat_setString(f, AMEDIAFORMAT_KEY_MIME, "audio/g711-alaw");
    AMediaFormat_setInt32(f, AMEDIAFORMAT_KEY_SAMPLE_RATE, 8000);
    AMediaFormat_setInt32(f, AMEDIAFORMAT_KEY_CHANNEL_COUNT, 1);
    AMediaFormat_setInt32(f, AMEDIAFORMAT_KEY_LATENCY, 1);
    int configured = AMediaCodec_configure(d.c, f, 0, 0, 0);
    AMediaFormat_delete(f);
    int started = AMediaCodec_start(d.c);
    timespec until;
    clock_gettime(0, &until);
    until.tv_sec += 10;
    int waited = sem_timedwait(&d.done, &until);
    AMediaCodec_stop(d.c);
    AMediaCodec_delete(d.c);
    char out[200];
    snprintf(out, sizeof out, "name %d %s set %d configure %d start %d wait %d decoded %d eos %d formats %d key %s",
             named, name ? name : "-", set, configured, started, waited, d.decoded, d.eos, d.formats,
             AMEDIAFORMAT_KEY_LATENCY);
    AMediaCodec_releaseName(0, name);
    return NewStringUTF(env, out);
}

// <android/imagedecoder.h> (API 30).
extern "C" {
struct AImageDecoder;
struct AImageDecoderHeaderInfo;
struct ARect { int left, top, right, bottom; };
int AImageDecoder_createFromBuffer(const void *buffer, size_t length, AImageDecoder **out);
void AImageDecoder_delete(AImageDecoder *d);
const AImageDecoderHeaderInfo *AImageDecoder_getHeaderInfo(const AImageDecoder *d);
int AImageDecoderHeaderInfo_getWidth(const AImageDecoderHeaderInfo *h);
int AImageDecoderHeaderInfo_getHeight(const AImageDecoderHeaderInfo *h);
const char *AImageDecoderHeaderInfo_getMimeType(const AImageDecoderHeaderInfo *h);
int AImageDecoderHeaderInfo_getAndroidBitmapFormat(const AImageDecoderHeaderInfo *h);
size_t AImageDecoder_getMinimumStride(AImageDecoder *d);
int AImageDecoder_decodeImage(AImageDecoder *d, void *pixels, size_t stride, size_t size);
int AImageDecoder_setTargetSize(AImageDecoder *d, int width, int height);
int AImageDecoder_setCrop(AImageDecoder *d, ARect crop);
bool AImageDecoder_isAnimated(AImageDecoder *d);
}

// AImageDecoder on an encoded 4x2 image in a direct buffer, its left half one color and its
// right half another: the header, a full decode (RGBA bytes), a buffer too small, then scaled
// to 2x1 and cropped to its right pixel.
// ByteBuffer.allocateDirect's buffers are direct and array-backed on Android: written here
// through GetDirectBufferAddress (the buffer, a slice, a float view; from another thread, as
// Cronet writes responses), then read in Java through array(). `first` is the address of the
// first call: after collections in between, the buffer has not moved.
static void *direct_first;
struct DirectWrite { unsigned char *bytes, *slice; float *floats; };
static void *direct_write(void *arg) {
    DirectWrite *w = (DirectWrite *)arg;
    for (int i = 0; i < 4; i++) w->bytes[i] = (unsigned char)(i + 1);
    w->slice[0] = 9;
    w->floats[1] = 2.5f;
    return 0;
}
extern "C" jstring Java_com_example_ndk_MainActivity_directBuffer(JNIEnv *env, jclass, jobject buf, jobject slice, jobject floats, jobject heap) {
    auto address = fn<void *(*)(JNIEnv *, jobject)>(env, 230);
    auto capacity = fn<long (*)(JNIEnv *, jobject)>(env, 231);
    unsigned char *p = (unsigned char *)address(env, buf);
    if (!p) return NewStringUTF(env, "no address");
    bool again = direct_first != 0;
    if (!again) direct_first = p;
    DirectWrite w = {p, (unsigned char *)address(env, slice), (float *)address(env, floats)};
    pthread_t th;
    pthread_create(&th, 0, direct_write, &w);
    pthread_join(th, 0);
    char out[200];
    snprintf(out, sizeof out, "aligned %d capacity %ld %ld %ld slice +%ld floats +%ld heap %s %ld%s",
             (int)((unsigned long)p % 8 == 0), capacity(env, buf), capacity(env, slice),
             capacity(env, floats), (long)(w.slice - p), (long)((unsigned char *)w.floats - p),
             address(env, heap) ? "address" : "null", capacity(env, heap),
             again ? (p == direct_first ? " unmoved" : " moved") : "");
    return NewStringUTF(env, out);
}

// What native code sees of a direct buffer (MainActivity.directViews), as Conscrypt reads one:
// isDirect() through CallBooleanMethod (Conscrypt's getDirectBufferAddress returns 0 when it
// is false), then GetDirectBufferAddress and GetDirectBufferCapacity.
static unsigned char call_boolean_v(JNIEnv *e, jobject o, jmethodID m, ...) {
    __builtin_va_list ap;
    __builtin_va_start(ap, m);
    unsigned char r = fn<unsigned char (*)(JNIEnv *, jobject, jmethodID, __builtin_va_list)>(e, 38)(e, o, m, ap);
    __builtin_va_end(ap);
    return r;
}
static jmethodID GetMethodID(JNIEnv *e, jclass c, const char *n, const char *s) { return fn<jmethodID (*)(JNIEnv *, jclass, const char *, const char *)>(e, 33)(e, c, n, s); }
static jclass GetObjectClass(JNIEnv *e, jobject o) { return fn<jclass (*)(JNIEnv *, jobject)>(e, 31)(e, o); }
static void DeleteLocalRef(JNIEnv *e, jobject o) { fn<void (*)(JNIEnv *, jobject)>(e, 23)(e, o); }
static unsigned char buffer_is_direct(JNIEnv *env, jobject o) {
    jclass buffer = FindClass(env, "java/nio/Buffer");
    unsigned char r = fn<unsigned char (*)(JNIEnv *, jobject, jmethodID, ...)>(env, 37)(env, o, GetMethodID(env, buffer, "isDirect", "()Z"));
    DeleteLocalRef(env, buffer);
    return r;
}
static jstring direct_probe(JNIEnv *env, jclass, jobject base, jobject buffers) {
    auto address = fn<char *(*)(JNIEnv *, jobject)>(env, 230);
    auto capacity = fn<long (*)(JNIEnv *, jobject)>(env, 231);
    char *b = address(env, base);
    int n = fn<jint (*)(JNIEnv *, jobject)>(env, 171)(env, buffers); // GetArrayLength
    char out[1024];
    int len = 0;
    for (int i = 0; i < n && len < (int)sizeof out - 64; i++) {
        jobject o = fn<jobject (*)(JNIEnv *, jobject, jint)>(env, 173)(env, buffers, i); // GetObjectArrayElement
        jclass c = GetObjectClass(env, o);
        jmethodID own = GetMethodID(env, c, "isDirect", "()Z");
        char *p = address(env, o);
        unsigned char v = call_boolean_v(env, o, own);
        unsigned char a = fn<unsigned char (*)(JNIEnv *, jobject, jmethodID, const void *)>(env, 39)(env, o, own, 0);
        if (p && b) len += snprintf(out + len, sizeof out - len, "%s+%ld", i ? ", " : "", (long)(p - b));
        else len += snprintf(out + len, sizeof out - len, "%s%s", i ? ", " : "", p ? "address" : "null");
        len += snprintf(out + len, sizeof out - len, " %ld %c%c%c", capacity(env, o),
                        buffer_is_direct(env, o) ? 't' : 'f', v ? 't' : 'f', a ? 't' : 'f');
        DeleteLocalRef(env, c);
        DeleteLocalRef(env, o);
    }
    return NewStringUTF(env, out);
}
extern "C" jobject Java_com_example_ndk_MainActivity_newDirect(JNIEnv *env, jclass) {
    static char memory[64];
    return fn<jobject (*)(JNIEnv *, void *, long)>(env, 229)(env, memory, sizeof memory);
}
// Conscrypt's read of a buffer per TLS record: isDirect() through CallBooleanMethod, then
// GetDirectBufferAddress; GetDirectBufferAddress alone; CallBooleanMethod of another method
// (hasRemaining).
extern "C" jstring Java_com_example_ndk_MainActivity_directTiming(JNIEnv *env, jclass, jobject pinned, jobject jdk) {
    jclass buffer = FindClass(env, "java/nio/Buffer");
    jmethodID is_direct = GetMethodID(env, buffer, "isDirect", "()Z");
    jmethodID remaining = GetMethodID(env, buffer, "hasRemaining", "()Z");
    auto call = fn<unsigned char (*)(JNIEnv *, jobject, jmethodID, ...)>(env, 37);
    auto address = fn<char *(*)(JNIEnv *, jobject)>(env, 230);
    const int rounds = 200000;
    long ns[4];
    jobject bufs[2] = {pinned, jdk};
    long sum = 0;
    for (int k = 0; k < 4; k++) {
        timespec t0, t1;
        clock_gettime(1, &t0);
        for (int i = 0; i < rounds; i++) {
            if (k < 2) sum += call(env, bufs[k], is_direct) ? (long)address(env, bufs[k]) : 0;
            else if (k == 2) sum += (long)address(env, pinned);
            else sum += call(env, pinned, remaining);
        }
        clock_gettime(1, &t1);
        ns[k] = ((t1.tv_sec - t0.tv_sec) * 1000000000L + t1.tv_nsec - t0.tv_nsec) / rounds;
    }
    char out[160];
    snprintf(out, sizeof out, "allocateDirect %ld ns (address alone %ld), NewDirectByteBuffer %ld ns, hasRemaining %ld ns%s",
             ns[0], ns[2], ns[1], ns[3], sum ? "" : " (no address)");
    return NewStringUTF(env, out);
}

// Strings as ART's JNI encodes them: a supplementary character is one 4-byte UTF-8 sequence
// (the JNI specification's Modified UTF-8 has its two surrogates, three bytes each), U+0000
// two bytes and an unpaired surrogate three, in GetStringUTFChars, GetStringUTFLength and
// GetStringUTFRegion alike; NewStringUTF takes a 4-byte sequence as one character.
extern "C" jstring Java_com_example_ndk_MainActivity_strings(JNIEnv *env, jclass, jstring s) {
    const char *chars = GetStringUTFChars(env, s);
    char out[200];
    int n = snprintf(out, sizeof out, "chars ");
    for (const char *c = chars; *c; c++) n += snprintf(out + n, sizeof out - n, "%02x", (unsigned char)*c);
    ReleaseStringUTFChars(env, s, chars);
    int length = fn<jint (*)(JNIEnv *, jstring)>(env, 168)(env, s); // GetStringUTFLength
    char region[16] = "untouched";
    fn<void (*)(JNIEnv *, jstring, jint, jint, char *)>(env, 221)(env, s, 1, 3, region); // GetStringUTFRegion
    n += snprintf(out + n, sizeof out - n, " length %d region ", length);
    for (const char *c = region; *c; c++) n += snprintf(out + n, sizeof out - n, "%02x", (unsigned char)*c);
    fn<void (*)(JNIEnv *, jstring, jint, jint, char *)>(env, 221)(env, s, 5, 9, region);
    bool thrown = ExceptionCheck(env);
    ExceptionClear(env);
    snprintf(out + n, sizeof out - n, " past the end %s new \xf0\x9f\x98\x80", thrown ? "thrown" : "not thrown");
    return NewStringUTF(env, out);
}

extern "C" jstring Java_com_example_ndk_MainActivity_imageDecoder(JNIEnv *env, jclass, jobject buf, jint len) {
    void *data = fn<void *(*)(JNIEnv *, jobject)>(env, 230)(env, buf); // GetDirectBufferAddress
    AImageDecoder *d = 0;
    int bad = AImageDecoder_createFromBuffer("nope", 4, &d);
    int made = AImageDecoder_createFromBuffer(data, len, &d);
    if (made != 0 || !d) return NewStringUTF(env, "create failed");
    const AImageDecoderHeaderInfo *h = AImageDecoder_getHeaderInfo(d);
    unsigned char px[32] = {};
    size_t stride = AImageDecoder_getMinimumStride(d);
    int full = AImageDecoder_decodeImage(d, px, stride, sizeof px);
    unsigned char *last = px + stride + 12;
    char out[300];
    int n = snprintf(out, sizeof out, "bad %d create %d %dx%d %s format %d stride %zu decode %d %02x%02x%02x%02x %02x%02x%02x%02x",
                     bad, made, AImageDecoderHeaderInfo_getWidth(h), AImageDecoderHeaderInfo_getHeight(h),
                     AImageDecoderHeaderInfo_getMimeType(h), AImageDecoderHeaderInfo_getAndroidBitmapFormat(h),
                     stride, full, px[0], px[1], px[2], px[3], last[0], last[1], last[2], last[3]);
    int small = AImageDecoder_decodeImage(d, px, stride, 8);
    int scaled = AImageDecoder_setTargetSize(d, 2, 1);
    int cropped = AImageDecoder_setCrop(d, ARect{1, 0, 2, 1});
    px[0] = px[1] = px[2] = px[3] = 0;
    int part = AImageDecoder_decodeImage(d, px, AImageDecoder_getMinimumStride(d), 4);
    snprintf(out + n, sizeof out - n, " short %d scale %d crop %d decode %d %02x%02x%02x%02x animated %d",
             small, scaled, cropped, part, px[0], px[1], px[2], px[3], AImageDecoder_isAnimated(d));
    AImageDecoder_delete(d);
    return NewStringUTF(env, out);
}

// The system font API: the font for a Latin run in sans-serif bold (a space stays in the run,
// a Han character ends it), and the system font set.
extern "C" jstring Java_com_example_ndk_MainActivity_fonts(JNIEnv *env, jclass) {
    AFontMatcher *m = AFontMatcher_create();
    AFontMatcher_setStyle(m, 700, false);
    AFontMatcher_setLocales(m, "en-US");
    const unsigned short text[] = {'a', 'b', ' ', 0x6f22};
    unsigned run = 0;
    AFont *f = AFontMatcher_match(m, "sans-serif", text, 4, &run);
    const char *path = f ? AFont_getFontFilePath(f) : "";
    const char *base = strrchr(path, '/');
    int fd = f ? open(path, 0) : -1;
    char out[200];
    snprintf(out, sizeof out, "match %s weight %d italic %d run %u readable %d", base ? base + 1 : "-",
             f ? AFont_getWeight(f) : 0, f ? AFont_isItalic(f) : -1, run, fd >= 0);
    if (fd >= 0) close(fd);
    if (f) AFont_close(f);
    AFontMatcher_destroy(m);
    int count = 0;
    ASystemFontIterator *it = ASystemFontIterator_open();
    while (AFont *s = ASystemFontIterator_next(it)) {
        count++;
        AFont_close(s);
    }
    ASystemFontIterator_close(it);
    snprintf(out + strlen(out), sizeof out - strlen(out), " system %d", count > 0);
    return NewStringUTF(env, out);
}

// Bionic's pthread_cleanup_push/pop (functions, unlike glibc's macros) and pthread_exit running
// the pushed handlers; android_setsocknetwork; what the shim leaves unsupported answers as the
// NDK documents a failure.
static int cleaned;
static void cleanup(void *arg) { cleaned = cleaned * 10 + (int)(long)arg; }
static void *exiting_thread(void *) {
    __pthread_cleanup_t c;
    __pthread_cleanup_push(&c, cleanup, (void *)3);
    pthread_exit(0);
    return 0;
}

extern "C" jstring Java_com_example_ndk_MainActivity_bionicExtras(JNIEnv *env, jclass) {
    __pthread_cleanup_t a, b;
    __pthread_cleanup_push(&a, cleanup, (void *)1);
    __pthread_cleanup_push(&b, cleanup, (void *)2);
    __pthread_cleanup_pop(&b, 0);
    __pthread_cleanup_pop(&a, 1);
    pthread_t t;
    pthread_create(&t, 0, exiting_thread, 0);
    pthread_join(t, 0);
    int fds[2];
    pipe2(fds, 0);
    int net = android_setsocknetwork(0, fds[0]);
    unsigned long bound = 7;
    int multi = android_getprocnetwork(&bound) + (int)bound + android_setprocnetwork(0)
            + android_tag_socket(fds[0], 1) + android_getnetworkblockedreason(fds[0]);
    close(fds[0]);
    close(fds[1]);
    int bad = android_setsocknetwork(0, fds[0]);
    int reason = android_getnetworkblockedreason(-1);
    AImageReader *reader = 0;
    int image = AImageReader_newWithUsage(64, 64, 0x23, 0, 2, &reader);  // YUV_420_888
    char out[160];
    snprintf(out, sizeof out, "cleanup %d net %d multi %d bad %d reason %d errno %d image %d surface %s delay %d", cleaned,
             net, multi, bad, reason, *__errno(), image, ASurfaceControl_createFromWindow(0, "x") ? "made" : "null",
             ASensor_getMinDelay(0));
    return NewStringUTF(env, out);
}

// An AImageReader as Chromium's video path uses it: PRIVATE, 1x1, sampled by the GPU, two
// images. readerSurface() is the Java Surface of its window, for MediaCodec.
static AImageReader *reader;
static int reader_calls;

extern "C" jobject Java_com_example_ndk_MainActivity_readerSurface(JNIEnv *env, jclass) {
    ANativeWindow *w = 0;
    if (AImageReader_newWithUsage(1, 1, 0x22, 0x100, 2, &reader) != 0) return 0;
    AImageReader_ImageListener l = {&reader_calls, [](void *calls, AImageReader *r) {
        if (r == reader) __atomic_add_fetch((int *)calls, 1, __ATOMIC_SEQ_CST);
    }};
    if (AImageReader_setImageListener(reader, &l) != 0) return 0;
    if (AImageReader_getWindow(reader, &w) != 0) return 0;
    return ANativeWindow_toSurface(env, w);
}

// The latest image once the listener was called `calls` times in all: its size and format, and
// its center pixel through an EGLImage of its hardware buffer. The image goes to *keep, or is
// deleted without one.
static void reader_image(int calls, AImage **keep, char *out, size_t size) {
    for (int i = 0; i < 1000 && __atomic_load_n(&reader_calls, __ATOMIC_SEQ_CST) < calls; i++) usleep(5000);
    AImage *image = 0;
    AHardwareBuffer *b = 0;
    int fence = 7, w = 0, h = 0, format = 0;
    int got = AImageReader_acquireLatestImageAsync(reader, &image, &fence);
    if (got != 0) {
        snprintf(out, size, "acquire %d", got);
        return;
    }
    AImage_getWidth(image, &w), AImage_getHeight(image, &h), AImage_getFormat(image, &format);
    int had = AImage_getHardwareBuffer(image, &b);
    void *img = eglCreateImageKHR(eglGetDisplay(0), 0, NATIVE_BUFFER, eglGetNativeClientBufferANDROID(b), 0);
    unsigned tex, fbo;
    unsigned char px[4] = {};
    glGenTextures(1, &tex);
    glBindTexture(TEX_2D, tex);
    glEGLImageTargetTexture2DOES(TEX_2D, img);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(FB, fbo);
    glFramebufferTexture2D(FB, COLOR0, TEX_2D, tex, 0);
    glReadPixels(w / 2, h / 2, 1, 1, RGBA, UBYTE, px);
    glDeleteTextures(1, &tex);
    eglDestroyImageKHR(eglGetDisplay(0), img);
    snprintf(out, size, "%dx%d/%x fence %d buffer %d calls %d %02x%02x%02x%02x", w, h, format, fence,
             had, __atomic_load_n(&reader_calls, __ATOMIC_SEQ_CST), px[0], px[1], px[2], px[3]);
    if (keep) *keep = image;
    else AImage_deleteAsync(image, -1);
}

// Posts a CPU frame of one RGBA color into the reader's window; the post's status.
static int reader_post(int w, int h, unsigned rgba) {
    ANativeWindow *win = 0;
    ANativeWindow_Buffer b;
    AImageReader_getWindow(reader, &win);
    ANativeWindow_setBuffersGeometry(win, w, h, 1);
    if (ANativeWindow_lock(win, &b, 0) != 0) return -1;
    for (int i = 0; i < b.stride * h; i++) ((unsigned *)b.bits)[i] = __builtin_bswap32(rgba);
    return ANativeWindow_unlockAndPost(win);
}

// After MediaCodec rendered one frame into readerSurface(): that image, then two CPU frames
// with it held (the second image is over the limit until one is deleted).
extern "C" jstring Java_com_example_ndk_MainActivity_readerImages(JNIEnv *env, jclass) {
    void *dpy = eglGetDisplay(0), *config;
    int major, minor, n = 0;
    const int cfg[] = {0x3040, 0x40, 0x3033, 0, 0x3038}, ca[] = {0x3098, 3, 0x3038};
    if (!eglInitialize(dpy, &major, &minor) || !eglChooseConfig(dpy, cfg, &config, 1, &n) || n < 1)
        return NewStringUTF(env, "no config");
    void *ctx = eglCreateContext(dpy, config, 0, ca);
    if (!ctx || !eglMakeCurrent(dpy, 0, 0, ctx)) return NewStringUTF(env, "no context");
    AImage *held[2] = {};
    char codec[100], first[100], full[100], freed[100], out[400];
    reader_image(1, &held[0], codec, sizeof codec);
    int posted = reader_post(32, 16, 0x336699ff);
    reader_image(2, &held[1], first, sizeof first);
    posted |= reader_post(32, 16, 0x112233ff);
    reader_image(3, 0, full, sizeof full);
    AImage_deleteAsync(held[1], -1);
    reader_image(3, 0, freed, sizeof freed);
    AImage_deleteAsync(held[0], -1);
    unsigned err = glGetError();
    eglMakeCurrent(dpy, 0, 0, 0);
    eglDestroyContext(dpy, ctx);
    AImageReader_delete(reader);
    snprintf(out, sizeof out, "codec %s | posted %d %s | full %s | freed %s | err %x", codec, posted,
             first, full, freed, err);
    return NewStringUTF(env, out);
}

// @CriticalNative (ART: no JNIEnv, no jclass): six integer arguments (two on the stack in the
// JNI convention) and a double, registered from JNI_OnLoad.
static long critical_mix(long a, long b, int c, double d, long e, long f, long g) {
    return a + 10 * b + 100 * c + (long)(1000 * d) + 10000 * e + 100000 * f + 1000000 * g;
}

// ANativeWindow CPU path: fills a half-size RGBA buffer with `argb` (scaled to the surface),
// twice, then a YV12 one (HAL_PIXEL_FORMAT_YV12, as software video players lock: gralloc's
// planes, Y then V then U, rows of 16-byte multiples) of the same color in BT.601.
extern "C" jstring Java_com_example_ndk_MainActivity_window(JNIEnv *env, jclass, jobject surface, jint argb) {
    ANativeWindow *w = ANativeWindow_fromSurface(env, surface);
    if (!w) return NewStringUTF(env, "no window");
    int sw = ANativeWindow_getWidth(w), sh = ANativeWindow_getHeight(w);
    // The struct's slots, as Google Maps calls them: query(NATIVE_WINDOW_WIDTH),
    // perform(NATIVE_WINDOW_GET_NEXT_FRAME_ID), an unknown op (NAME_NOT_FOUND), and the
    // geometry through perform(NATIVE_WINDOW_SET_BUFFERS_GEOMETRY).
    w->common.incRef(&w->common);
    w->common.decRef(&w->common);
    unsigned long long frame = 0;
    int qw = -1, unknown = w->perform(w, 9999);
    if (w->common.magic != 0x5f776e64 || w->query(w, 0, &qw) != 0 || qw != sw
        || w->perform(w, 24, &frame) != 0 || frame == 0 || unknown != -2) {
        char out[96];
        snprintf(out, sizeof out, "slots magic %x width %d frame %llu unknown %d",
                 w->common.magic, qw, frame, unknown);
        ANativeWindow_release(w);
        return NewStringUTF(env, out);
    }
    w->perform(w, 5, sw / 2, sh / 2, 1);  // WINDOW_FORMAT_RGBA_8888
    int posted = 0, yv12_stride = -1;
    for (int frame = 0; frame < 3; frame++) {
        ANativeWindow_Buffer b;
        if (frame == 2) {
            if (ANativeWindow_setBuffersGeometry(w, sw / 2, sh / 2, 0x32315659) != 0) break;
            if (ANativeWindow_lock(w, &b, 0) != 0) break;
            int r = (argb >> 16) & 0xff, g = (argb >> 8) & 0xff, bl = argb & 0xff;
            int cs = ((b.stride / 2) + 15) & ~15, ch = (b.height + 1) / 2;
            unsigned char *yp = (unsigned char *)b.bits, *vp = yp + b.stride * b.height;
            memset(yp, ((66 * r + 129 * g + 25 * bl + 128) >> 8) + 16, b.stride * b.height);
            memset(vp, ((112 * r - 94 * g - 18 * bl + 128) >> 8) + 128, cs * ch);
            memset(vp + cs * ch, ((-38 * r - 74 * g + 112 * bl + 128) >> 8) + 128, cs * ch);
            yv12_stride = b.format == 0x32315659 ? b.stride : -1;
            if (ANativeWindow_unlockAndPost(w) == 0) posted++;
            break;
        }
        if (ANativeWindow_lock(w, &b, 0) != 0) break;
        for (int y = 0; y < b.height; y++) {
            unsigned char *row = (unsigned char *)b.bits + y * b.stride * 4;
            for (int x = 0; x < b.width; x++) {
                row[4 * x] = argb >> 16, row[4 * x + 1] = argb >> 8, row[4 * x + 2] = argb;
                row[4 * x + 3] = 0xff;
            }
        }
        if (ANativeWindow_unlockAndPost(w) == 0) posted++;
    }
    ANativeWindow_release(w);
    char out[64];
    snprintf(out, sizeof out, "%dx%d posted %d yv12 stride %d", sw, sh, posted, yv12_stride);
    return NewStringUTF(env, out);
}

// EGL window surface on an ANativeWindow through the shim's libEGL, cleared with GLES 2 and
// read back. The context and surface stay (the frame stays on screen).
extern "C" jstring Java_com_example_ndk_MainActivity_gl(JNIEnv *env, jclass, jobject surface, jint argb) {
    ANativeWindow *w = ANativeWindow_fromSurface(env, surface);
    void *dpy = eglGetDisplay(0);
    int major = 0, minor = 0;
    if (!w || !eglInitialize(dpy, &major, &minor)) return NewStringUTF(env, "no display");
    const int cfg[] = {0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3040, 4, 0x3033, 4, 0x3038};
    void *config;
    int n = 0;
    if (!eglChooseConfig(dpy, cfg, &config, 1, &n) || n < 1) return NewStringUTF(env, "no config");
    void *surf = eglCreateWindowSurface(dpy, config, w, 0);
    const int ctx_attrs[] = {0x3098, 2, 0x3038};
    void *ctx = eglCreateContext(dpy, config, 0, ctx_attrs);
    if (!surf || !ctx || !eglMakeCurrent(dpy, surf, surf, ctx)) {
        char out[48];
        snprintf(out, sizeof out, "egl error 0x%x", eglGetError());
        return NewStringUTF(env, out);
    }
    glClearColor((argb >> 16 & 0xff) / 255.0f, (argb >> 8 & 0xff) / 255.0f, (argb & 0xff) / 255.0f, 1);
    glClear(0x4000);  // GL_COLOR_BUFFER_BIT
    unsigned char px[4] = {0};
    glReadPixels(ANativeWindow_getWidth(w) / 2, ANativeWindow_getHeight(w) / 2, 1, 1, 0x1908, 0x1401, px);
    unsigned swapped = eglSwapBuffers(dpy, surf);
    unsigned error = glGetError();
    // As TikTok's AnimaX draws: a 1x1 pbuffer cleared and flushed by a context without a config
    // where the display offers one (Mesa's software Wayland EGL crashes on that flush, so there
    // it isn't offered), else by one with the pbuffer's config.
    const char *ext = eglQueryString(dpy, 0x3055);
    bool configless = ext && strstr(ext, "EGL_KHR_no_config_context");
    const int pb_cfg[] = {0x3040, 4, 0x3033, 1, 0x3038};  // ES 2, PBUFFER_BIT
    const int pb_size[] = {0x3057, 1, 0x3056, 1, 0x3038};
    void *pb_config;
    unsigned flushed = 0;
    if (eglChooseConfig(dpy, pb_cfg, &pb_config, 1, &n) && n > 0) {
        void *pctx = eglCreateContext(dpy, configless ? 0 : pb_config, 0, ctx_attrs);
        void *pb = eglCreatePbufferSurface(dpy, pb_config, pb_size);
        if (pctx && pb && eglMakeCurrent(dpy, pb, pb, pctx)) {
            glClear(0x4000);
            glFlush();
            flushed = eglMakeCurrent(dpy, 0, 0, 0);
        }
        if (pb) eglDestroySurface(dpy, pb);
        if (pctx) eglDestroyContext(dpy, pctx);
    }
    char out[80];
    snprintf(out, sizeof out, "read #%02x%02x%02x swapped %u error 0x%x pbuffer flushed %u", px[0], px[1], px[2],
             swapped, error, flushed);
    ANativeWindow_release(w);
    return NewStringUTF(env, out);
}

// OpenSL ES: a stereo 16-bit 48 kHz buffer queue player; the callback re-enqueues 10 ms
// buffers until 30 have been queued (two at the start), so the 30th to play is the last and
// the count stays 30 however late this thread wakes (300 ms), then the position must be past
// the 100 ms ring.
static sem_t sles_done;
static int sles_count;
static short sles_buf[2][960];

static void sles_callback(SLQueueItf q, void *) {
    if (++sles_count == 30) {
        sem_post(&sles_done);
    } else if (sles_count < 29) {
        (*q)->Enqueue(q, sles_buf[sles_count & 1], sizeof sles_buf[0]);
    }
}

extern "C" jstring Java_com_example_ndk_MainActivity_sles(JNIEnv *env, jclass) {
    SLObjectItf engine, mix, player;
    SLEngineItf eng;
    SLPlayItf play;
    SLQueueItf queue;
    char out[96];
#define CHECK(call)                                                       \
    do {                                                                  \
        SLresult r = (call);                                              \
        if (r != 0) {                                                     \
            snprintf(out, sizeof out, "%s failed: %u", #call, r);         \
            return NewStringUTF(env, out);                                \
        }                                                                 \
    } while (0)
    CHECK(slCreateEngine(&engine, 0, 0, 0, 0, 0));
    CHECK((*engine)->Realize(engine, 0));
    CHECK((*engine)->GetInterface(engine, SL_IID_ENGINE, &eng));
    CHECK((*eng)->CreateOutputMix(eng, &mix, 0, 0, 0));
    CHECK((*mix)->Realize(mix, 0));
    unsigned locator[2] = {0x800007BD, 2};  // SL_DATALOCATOR_ANDROIDSIMPLEBUFFERQUEUE, 2 buffers
    // SLDataFormat_PCM: PCM, 2 channels, 48 kHz (in mHz), 16 bits, 16, FL|FR, little endian.
    unsigned format[7] = {2, 2, 48000000, 16, 16, 3, 2};
    struct { unsigned type; SLObjectItf mix; } sink_locator = {4, mix};  // SL_DATALOCATOR_OUTPUTMIX
    SLDataSource src = {locator, format}, sink = {&sink_locator, 0};
    const SLInterfaceID ids[] = {SL_IID_ANDROIDSIMPLEBUFFERQUEUE, SL_IID_VOLUME};
    const unsigned req[] = {1, 1};
    CHECK((*eng)->CreateAudioPlayer(eng, &player, &src, &sink, 2, ids, req));
    CHECK((*player)->Realize(player, 0));
    CHECK((*player)->GetInterface(player, SL_IID_PLAY, &play));
    CHECK((*player)->GetInterface(player, SL_IID_ANDROIDSIMPLEBUFFERQUEUE, &queue));
    sem_init(&sles_done, 0, 0);
    CHECK((*queue)->RegisterCallback(queue, sles_callback, 0));
    CHECK((*queue)->Enqueue(queue, sles_buf[0], sizeof sles_buf[0]));
    CHECK((*queue)->Enqueue(queue, sles_buf[1], sizeof sles_buf[1]));
    SLresult full = (*queue)->Enqueue(queue, sles_buf[0], sizeof sles_buf[0]);
    CHECK((*play)->SetPlayState(play, 3));  // SL_PLAYSTATE_PLAYING
    long t0 = now_us();
    sem_wait(&sles_done);
    long took = (now_us() - t0) / 1000;
    unsigned pos = 0;
    (*play)->GetPosition(play, &pos);
    (*player)->Destroy(player);
    (*mix)->Destroy(mix);
    (*engine)->Destroy(engine);
    snprintf(out, sizeof out, "played %d buffers, full queue %u, position %s, %s", sles_count, full,
             pos >= 150 ? ">= 150 ms" : "short", took >= 150 ? "real time" : "too fast");
    __android_log_print(4, "NdkNative", "sles 30 buffers in %ld ms, position %u ms", took, pos);
    return NewStringUTF(env, out);
}

// OpenSL ES recorder: mono 16-bit 16 kHz from the default input into 10 ms buffers with the
// voice communication preset, re-enqueued until 20 are full (200 ms). Under "Allow privately"
// they hold silence delivered in real time; without the permission creation fails.
static sem_t rec_done;
static int rec_count, rec_nonzero;
static short rec_buf[2][160];

static void rec_callback(SLQueueItf q, void *) {
    short *b = rec_buf[rec_count & 1];
    for (int i = 0; i < 160; i++) rec_nonzero |= b[i] != 0;
    if (++rec_count == 20) {
        sem_post(&rec_done);
    } else if (rec_count < 19) {
        for (int i = 0; i < 160; i++) b[i] = 0x5555;
        (*q)->Enqueue(q, b, sizeof rec_buf[0]);
    }
}

extern "C" jstring Java_com_example_ndk_MainActivity_slesRecord(JNIEnv *env, jclass) {
    SLObjectItf engine, recorder;
    SLEngineItf eng;
    SLRecordItf rec;
    SLQueueItf queue;
    SLConfigItf config;
    char out[128];
    CHECK(slCreateEngine(&engine, 0, 0, 0, 0, 0));
    CHECK((*engine)->Realize(engine, 0));
    CHECK((*engine)->GetInterface(engine, SL_IID_ENGINE, &eng));
    // SL_DATALOCATOR_IODEVICE, SL_IODEVICE_AUDIOINPUT, SL_DEFAULTDEVICEID_AUDIOINPUT, no device.
    struct { unsigned type, device, id; void *object; } input = {3, 1, 0xFFFFFFFD, 0};
    unsigned locator[2] = {0x800007BD, 2};  // SL_DATALOCATOR_ANDROIDSIMPLEBUFFERQUEUE, 2 buffers
    unsigned format[7] = {2, 1, 16000000, 16, 16, 4, 2};  // PCM mono 16 kHz 16-bit, FC
    SLDataSource src = {&input, 0}, sink = {locator, format};
    const SLInterfaceID ids[] = {SL_IID_ANDROIDSIMPLEBUFFERQUEUE, SL_IID_ANDROIDCONFIGURATION};
    const unsigned req[] = {1, 1};
    SLresult created = (*eng)->CreateAudioRecorder(eng, &recorder, &src, &sink, 2, ids, req);
    if (created != 0) {
        (*engine)->Destroy(engine);
        snprintf(out, sizeof out, "create %u", created);
        return NewStringUTF(env, out);
    }
    CHECK((*recorder)->GetInterface(recorder, SL_IID_ANDROIDCONFIGURATION, &config));
    unsigned preset = 4;  // SL_ANDROID_RECORDING_PRESET_VOICE_COMMUNICATION
    CHECK((*config)->SetConfiguration(config, "androidRecordingPreset", &preset, sizeof preset));
    CHECK((*recorder)->Realize(recorder, 0));
    unsigned got = 0, size = sizeof got;
    CHECK((*config)->GetConfiguration(config, "androidRecordingPreset", &size, &got));
    SLresult late = (*config)->SetConfiguration(config, "androidRecordingPreset", &preset, sizeof preset);
    CHECK((*recorder)->GetInterface(recorder, SL_IID_RECORD, &rec));
    CHECK((*recorder)->GetInterface(recorder, SL_IID_ANDROIDSIMPLEBUFFERQUEUE, &queue));
    sem_init(&rec_done, 0, 0);
    CHECK((*queue)->RegisterCallback(queue, rec_callback, 0));
    for (int i = 0; i < 2; i++) {
        for (int k = 0; k < 160; k++) rec_buf[i][k] = 0x5555;
        CHECK((*queue)->Enqueue(queue, rec_buf[i], sizeof rec_buf[0]));
    }
    long t0 = now_us();
    CHECK((*rec)->SetRecordState(rec, 3));  // SL_RECORDSTATE_RECORDING
    sem_wait(&rec_done);
    long took = (now_us() - t0) / 1000;
    unsigned state = 0;
    CHECK((*rec)->SetRecordState(rec, 1));  // SL_RECORDSTATE_STOPPED
    (*rec)->GetRecordState(rec, &state);
    (*recorder)->Destroy(recorder);
    (*engine)->Destroy(engine);
    snprintf(out, sizeof out, "recorded %d buffers, preset %u, late config %u, state %u, %s, %s", rec_count,
             got, late, state, rec_nonzero ? "sound" : "silence", took >= 180 ? "real time" : "too fast");
    __android_log_print(4, "NdkNative", "sles record 20 buffers in %ld ms", took);
    return NewStringUTF(env, out);
}

static JavaVM *the_vm;

// FileDescriptor.descriptor (ART's name; HotSpot's field is fd) read through GetFieldID, and
// the first bytes of the file it names: "PK" for the APK.
static const char *read_descriptor(JNIEnv *env, jobject fd, char out[3]) {
    jfieldID id = GetFieldID(env, FindClass(env, "java/io/FileDescriptor"), "descriptor", "I");
    if (!id) {
        ExceptionClear(env);
        return "no-field";
    }
    out[0] = out[1] = out[2] = 0;
    return pread(GetIntField(env, fd, id), out, 2, 0) == 2 ? out : "unreadable";
}

struct FdThread { jobject fd; char buf[3]; const char *got; };

// A thread of our own, attached through the JavaVM JNI_OnLoad received.
static void *fd_thread(void *arg) {
    FdThread *t = (FdThread *)arg;
    JNIEnv *env;
    if (AttachCurrentThread(the_vm, &env, 0) != 0) {
        t->got = "attach-failed";
        return 0;
    }
    t->got = read_descriptor(env, t->fd, t->buf);
    DetachCurrentThread(the_vm);
    return 0;
}

extern "C" jstring Java_com_example_ndk_MainActivity_descriptor(JNIEnv *env, jclass, jobject fd) {
    char buf[3];
    const char *here = read_descriptor(env, fd, buf);
    FdThread t = {NewGlobalRef(env, fd), {0}, 0};
    pthread_t th;
    pthread_create(&th, 0, fd_thread, &t);
    pthread_join(th, 0);
    DeleteGlobalRef(env, t.fd);
    // Names nobody maps still fail with NoSuchFieldError pending.
    jfieldID none = GetFieldID(env, FindClass(env, "java/io/FileDescriptor"), "nosuch", "I");
    bool thrown = ExceptionCheck(env);
    // A lookup with that error still pending finds its class and leaves the error pending, as
    // ART's and HotSpot's do (comScore's JUCE helpers never clear a failed GetMethodID).
    jclass version = FindClass(env, "android/os/Build$VERSION");
    bool kept = ExceptionCheck(env);
    ExceptionClear(env);
    jfieldID other = GetFieldID(env, FindClass(env, "java/lang/String"), "descriptor", "I");
    thrown = thrown && ExceptionCheck(env);
    ExceptionClear(env);
    char out[96];
    snprintf(out, sizeof out, "main %s thread %s unmapped %s, pending %s", here, t.got,
             !none && !other && thrown ? "fail" : "found",
             !version ? "hides the class" : kept ? "kept" : "lost");
    return NewStringUTF(env, out);
}

// A worker with a 32 KiB stack, as Android libraries create them, attaching as they do
// (GetEnv, then AttachCurrentThreadAsDaemon): ART attaches a thread on any stack; the stack
// must be big enough here too, and for a JNI call.
extern "C" {
struct BionicAttr { char bytes[56]; };
int pthread_attr_init(BionicAttr *);
int pthread_attr_setstacksize(BionicAttr *, size_t);
int pthread_attr_destroy(BionicAttr *);
}

static void *small_stack_thread(void *arg) {
    JNIEnv *env = 0;
    jint rc = GetEnv(the_vm, (void **)&env, 0x10006);
    if (rc == -2) { // JNI_EDETACHED
        rc = ((jint (*)(JavaVM *, JNIEnv **, void *))(*the_vm)->slot[7])(the_vm, &env, 0);
    }
    if (rc == 0) {
        rc = FindClass(env, "java/lang/String") ? 0 : 1;
        DetachCurrentThread(the_vm);
    }
    *(jint *)arg = rc;
    return 0;
}

extern "C" unsigned char Java_com_example_ndk_MainActivity_dlopenNative(JNIEnv *env, jclass, jstring name) {
    const char *n = GetStringUTFChars(env, name);
    void *h = dlopen(n, 0x101); // RTLD_LAZY | RTLD_GLOBAL, as JNA's
    ReleaseStringUTFChars(env, name, n);
    return h != 0;
}

extern "C" jint Java_com_example_ndk_MainActivity_smallStackAttach(JNIEnv *, jclass) {
    BionicAttr attr;
    pthread_attr_init(&attr);
    if (pthread_attr_setstacksize(&attr, 32 << 10) != 0) {
        return 100;
    }
    jint rc = 101;
    pthread_t th;
    if (pthread_create(&th, &attr, small_stack_thread, &rc) != 0) {
        return 102;
    }
    pthread_join(th, 0);
    pthread_attr_destroy(&attr);
    return rc;
}

// Descriptor 2 into a pipe and back, as gomobile's runtime points stderr at a pipe it logs
// from: the log is not stderr, so a log written meanwhile stays out of the pipe.
extern "C" {
int pipe2(int fds[2], int flags);
int dup(int fd);
int dup2(int fd, int to);
int close(int fd);
long read(int fd, void *buf, size_t n);
long write(int fd, const void *buf, size_t n);
}
static int saved_stderr = -1, stderr_pipe = -1;

extern "C" jstring Java_com_example_ndk_MainActivity_stderrPipe(JNIEnv *env, jclass, unsigned char on) {
    if (on) {
        int fds[2];
        pipe2(fds, 04000); // O_NONBLOCK
        saved_stderr = dup(2);
        dup2(fds[1], 2);
        close(fds[1]);
        stderr_pipe = fds[0];
        __android_log_print(4, "Ndk", "native log while stderr is a pipe");
        write(2, "stderr text\n", 12);
        return 0;
    }
    dup2(saved_stderr, 2);
    close(saved_stderr);
    char buf[256];
    long n = read(stderr_pipe, buf, sizeof buf - 1);
    close(stderr_pipe);
    if (n > 0 && buf[n - 1] == '\n') n--;
    buf[n > 0 ? n : 0] = 0;
    return NewStringUTF(env, buf);
}

// A native exit handler, as C++ static destructors register: on System.exit it runs on a
// thread attached to the VM (GetEnv works), as bionic's exit() runs it on the calling
// thread; a process ended by a signal runs none.
extern "C" int __cxa_atexit(void (*)(void *), void *, void *);
extern "C" int raise(int);
static char exit_dso;

static void exit_handler(void *arg) {
    JNIEnv *env;
    jint r = GetEnv(the_vm, (void **)&env, 0x10006);
    __android_log_print(3, "Ndk", "exit handler arg %d env %d", (int)(long)arg, r);
}

extern "C" void Java_com_example_ndk_MainActivity_atExit(JNIEnv *env, jclass c, unsigned char term) {
    __android_log_print(3, "Ndk", "virtual thread %d", IsVirtualThread(env, c));
    __cxa_atexit(exit_handler, (void *)7, &exit_dso);
    if (term) raise(15);
}

// Where ndk_fault writes: nowhere (volatile, so the write stays).
static int *volatile fault_target;

// A fault in this library's own code, exported so a crash report can name it.
extern "C" __attribute__((noinline)) void ndk_fault() { *fault_target = 1; }

extern "C" void Java_com_example_ndk_MainActivity_crash(JNIEnv *env, jclass, unsigned char in_jvm) {
    if (in_jvm) fn<jmethodID (*)(JNIEnv *, jclass, const char *, const char *)>(env, 33)(env, 0, "run", "()V");
    else ndk_fault();
}

// getauxval as bionic's: the kernel's auxv (glibc's says AT_HWCAP 2 on x86_64), 0 and
// ENOENT for an absent type, and an AT_EXECFN naming the app process, never a host path.
extern "C" unsigned long getauxval(unsigned long type);
static int auxv_matches(unsigned long type) {
    unsigned long e[2];
    int fd = open("/proc/self/auxv", 0);
    int same = 0;
    for (long off = 0; fd >= 0 && pread(fd, e, sizeof e, off) == (long)sizeof e && e[0]; off += sizeof e)
        if (e[0] == type) { same = getauxval(type) == e[1]; break; }
    if (fd >= 0) close(fd);
    return same;
}
static void auxv_check() {
    *__errno() = 0;
    unsigned long absent = getauxval(0x7fff);
    int enoent = *__errno() == 2;
    __android_log_print(3, "NdkNative", "auxv hwcap kernel %d hwcap2 kernel %d absent %lu enoent %d execfn %s",
                        auxv_matches(16), auxv_matches(26), absent, enoent, (const char *)getauxval(31));
}

extern "C" jint JNI_OnLoad(JavaVM *vm, void *) {
    the_vm = vm;
    JNIEnv *env;
    if (GetEnv(vm, (void **)&env, 0x10006) != 0) return -1;
    jclass c = FindClass(env, "com/example/ndk/MainActivity");
    if (!c) return -1;
    // "!": ART's legacy fast-JNI marker, which androidx.graphics.path still registers with.
    static const JNINativeMethod methods[] = {{"add", "!(II)I", (void *)add}};
    if (RegisterNatives(env, c, methods, 1) != 0) return -1;
    // As ART's, FindClass does not initialize Critical (its initializer logs when it runs).
    jclass critical = FindClass(env, "com/example/ndk/Critical");
    static const JNINativeMethod crit[] = {{"mix", "(JJIDJJJ)J", (void *)critical_mix}};
    if (!critical || RegisterNatives(env, critical, crit, 1) != 0) return -1;
    static const JNINativeMethod probe[] = {{"directProbe", "(Ljava/nio/Buffer;[Ljava/nio/Buffer;)Ljava/lang/String;", (void *)direct_probe}};
    if (RegisterNatives(env, c, probe, 1) != 0) return -1;
    __android_log_print(3, "NdkNative", "JNI_OnLoad found %s", "MainActivity");
    auxv_check();
    // ART's GetVersion is JNI_VERSION_1_6, which Play's PairIP returns from its JNI_OnLoad
    // (HotSpot's own would fail the load).
    return GetVersion(env);
}
