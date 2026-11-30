// The test NativeActivities' shared part (native_app.c): the NDK declarations they use (no
// NDK headers at test time, so they are spelled out here), the app state, and the
// renderer each library provides (gles_app.c, vulkan_app.c).
#pragma once
typedef unsigned long size_t;
typedef long pthread_t;
typedef long int64_t;
typedef struct { long priv[5]; } pthread_mutex_t; // 40 bytes on LP64 bionic, zero-initialized
typedef struct { long priv[6]; } pthread_cond_t;  // 48 bytes

int __android_log_print(int prio, const char *tag, const char *fmt, ...);
int pipe(int fds[2]);
long read(int fd, void *buf, size_t n);
long write(int fd, const void *buf, size_t n);
int close(int fd);
void *malloc(size_t);
void *calloc(size_t, size_t);
void free(void *);
size_t strlen(const char *);
int strcmp(const char *, const char *);
int pthread_create(pthread_t *, const void *, void *(*)(void *), void *);
int pthread_join(pthread_t, void **);
int pthread_mutex_lock(pthread_mutex_t *);
int pthread_mutex_unlock(pthread_mutex_t *);
int pthread_cond_wait(pthread_cond_t *, pthread_mutex_t *);
int pthread_cond_broadcast(pthread_cond_t *);

// <android/native_activity.h>
typedef struct ANativeActivity ANativeActivity;
typedef struct ANativeWindow ANativeWindow;
typedef struct AInputQueue AInputQueue;
typedef struct AInputEvent AInputEvent;
typedef struct ALooper ALooper;
typedef struct AChoreographer AChoreographer;
typedef struct AChoreographerFrameCallbackData AChoreographerFrameCallbackData;
typedef struct AConfiguration AConfiguration;
typedef struct AAssetManager AAssetManager;
typedef struct ARect { int left, top, right, bottom; } ARect;
typedef struct ANativeActivityCallbacks {
    void (*onStart)(ANativeActivity *);
    void (*onResume)(ANativeActivity *);
    void *(*onSaveInstanceState)(ANativeActivity *, size_t *outSize);
    void (*onPause)(ANativeActivity *);
    void (*onStop)(ANativeActivity *);
    void (*onDestroy)(ANativeActivity *);
    void (*onWindowFocusChanged)(ANativeActivity *, int hasFocus);
    void (*onNativeWindowCreated)(ANativeActivity *, ANativeWindow *);
    void (*onNativeWindowResized)(ANativeActivity *, ANativeWindow *);
    void (*onNativeWindowRedrawNeeded)(ANativeActivity *, ANativeWindow *);
    void (*onNativeWindowDestroyed)(ANativeActivity *, ANativeWindow *);
    void (*onInputQueueCreated)(ANativeActivity *, AInputQueue *);
    void (*onInputQueueDestroyed)(ANativeActivity *, AInputQueue *);
    void (*onContentRectChanged)(ANativeActivity *, const ARect *);
    void (*onConfigurationChanged)(ANativeActivity *);
    void (*onLowMemory)(ANativeActivity *);
} ANativeActivityCallbacks;
struct ANativeActivity {
    ANativeActivityCallbacks *callbacks;
    void *vm, *env, *clazz;
    const char *internalDataPath, *externalDataPath;
    int sdkVersion;
    void *instance;
    AAssetManager *assetManager;
    const char *obbPath;
};
void ANativeActivity_finish(ANativeActivity *);
int ANativeWindow_getWidth(ANativeWindow *);
int ANativeWindow_getHeight(ANativeWindow *);

// <android/looper.h>, <android/input.h>, <android/choreographer.h>, <android/configuration.h>
ALooper *ALooper_prepare(int opts);
int ALooper_addFd(ALooper *, int fd, int ident, int events, void *callback, void *data);
int ALooper_pollAll(int timeout, int *fd, int *events, void **data);
void AInputQueue_attachLooper(AInputQueue *, ALooper *, int ident, void *callback, void *data);
void AInputQueue_detachLooper(AInputQueue *);
int AInputQueue_getEvent(AInputQueue *, AInputEvent **);
int AInputQueue_preDispatchEvent(AInputQueue *, AInputEvent *);
void AInputQueue_finishEvent(AInputQueue *, AInputEvent *, int handled);
int AInputEvent_getType(const AInputEvent *);
int AInputEvent_getSource(const AInputEvent *);
int AKeyEvent_getAction(const AInputEvent *);
int AKeyEvent_getKeyCode(const AInputEvent *);
int AKeyEvent_getFlags(const AInputEvent *);
int AMotionEvent_getAction(const AInputEvent *);
size_t AMotionEvent_getPointerCount(const AInputEvent *);
float AMotionEvent_getX(const AInputEvent *, size_t);
float AMotionEvent_getY(const AInputEvent *, size_t);
float AMotionEvent_getAxisValue(const AInputEvent *, int axis, size_t);
int AMotionEvent_getButtonState(const AInputEvent *);
int AMotionEvent_getToolType(const AInputEvent *, size_t);
int64_t AMotionEvent_getEventTime(const AInputEvent *);
AChoreographer *AChoreographer_getInstance(void);
void AChoreographer_postFrameCallback64(AChoreographer *, void (*)(int64_t, void *), void *);
int AChoreographer_postVsyncCallback(AChoreographer *, void (*)(const AChoreographerFrameCallbackData *, void *), void *);
int64_t AChoreographerFrameCallbackData_getFrameTimeNanos(const AChoreographerFrameCallbackData *);
size_t AChoreographerFrameCallbackData_getFrameTimelinesLength(const AChoreographerFrameCallbackData *);
int64_t AChoreographerFrameCallbackData_getFrameTimelineDeadlineNanos(const AChoreographerFrameCallbackData *, size_t);
AConfiguration *AConfiguration_new(void);
void AConfiguration_fromAssetManager(AConfiguration *, AAssetManager *);
int AConfiguration_getDensity(AConfiguration *);
void AConfiguration_delete(AConfiguration *);


#define LOG(...) __android_log_print(4, "NativeSample", __VA_ARGS__)

struct app {
    ANativeActivity *activity;
    pthread_t thread;
    pthread_mutex_t mutex;
    pthread_cond_t cond;
    int msgread, msgwrite;
    int running, destroyed;
    // Handed over by the main thread, taken by the app thread.
    ANativeWindow *pending_window;
    AInputQueue *pending_queue;
    // App thread.
    ALooper *looper;
    ANativeWindow *window;
    AInputQueue *queue;
    int color, frames, frame_pending, destroy_requested;
    // The renderer's: set while it can draw.
    void *renderer;
};

// The renderer of a library: sets up on the app's window (app->renderer non-null when it
// can draw), clears it to 0xRRGGBB and presents, tears down.
void renderer_init(struct app *app);
void renderer_draw(struct app *app, unsigned rgb);
void renderer_term(struct app *app);
