// The test NativeActivities' app thread: a small android_native_app_glue-style glue
// (written for this test; its command/looper design follows the NDK's
// android_native_app_glue, Apache-2.0, The Android Open Source Project). The main thread's
// ANativeActivity callbacks hand commands, the window and the input queue to an app thread
// with its own ALooper; that thread draws through the library's renderer from
// AChoreographer frame callbacks. The clear color toggles on each touch down; input events
// are logged (captured pointer events with their relative axes); Back finishes the activity (an unhandled Escape comes back as Back).
#include "native_app.h"

enum { LOOPER_ID_MAIN = 1, LOOPER_ID_INPUT = 2 };
enum {
    CMD_INPUT_CHANGED, CMD_INIT_WINDOW, CMD_TERM_WINDOW, CMD_WINDOW_RESIZED,
    CMD_REDRAW, CMD_FOCUS, CMD_UNFOCUS, CMD_START, CMD_RESUME, CMD_PAUSE, CMD_STOP,
    CMD_DESTROY,
};

static const unsigned COLORS[2] = {0x1565c0, 0xef6c00};

// ---- app thread ----

static void frame(int64_t time, void *data);

static void request_frame(struct app *app) {
    if (!app->frame_pending && app->renderer) {
        app->frame_pending = 1;
        AChoreographer_postFrameCallback64(AChoreographer_getInstance(), frame, app);
    }
}

static void draw(struct app *app) { renderer_draw(app, COLORS[app->color]); }

static void frame(int64_t time, void *data) {
    struct app *app = data;
    app->frame_pending = 0;
    if (!app->renderer) return;
    draw(app);
    if (++app->frames == 3) {
        LOG("frames 3 window %dx%d time %s", ANativeWindow_getWidth(app->window),
            ANativeWindow_getHeight(app->window), time > 0 ? "ok" : "zero");
    }
    // A few frames to settle, then only when something changed.
    if (app->frames < 3) request_frame(app);
}

static void vsync(const AChoreographerFrameCallbackData *d, void *data) {
    (void)data;
    int64_t t = AChoreographerFrameCallbackData_getFrameTimeNanos(d);
    LOG("vsync timelines %zu deadline %s", AChoreographerFrameCallbackData_getFrameTimelinesLength(d),
        AChoreographerFrameCallbackData_getFrameTimelineDeadlineNanos(d, 0) > t ? "after" : "before");
}

static void init_display(struct app *app) {
    renderer_init(app);
    if (!app->renderer) return;
    request_frame(app);
    AChoreographer_postVsyncCallback(AChoreographer_getInstance(), vsync, app);
}

static void term_display(struct app *app) {
    if (app->renderer) renderer_term(app);
    app->renderer = 0;
}

static void process_input(struct app *app) {
    AInputEvent *e;
    while (app->queue && AInputQueue_getEvent(app->queue, &e) >= 0) {
        if (AInputQueue_preDispatchEvent(app->queue, e)) continue;
        int handled = 0;
        if (AInputEvent_getType(e) == 2) { // AINPUT_EVENT_TYPE_MOTION
            int action = AMotionEvent_getAction(e) & 0xff;
            if (AInputEvent_getSource(e) == 0x20004) { // AINPUT_SOURCE_MOUSE_RELATIVE
                LOG("captured action=%d x=%d y=%d rx=%d ry=%d buttons=%d", action,
                    (int)AMotionEvent_getX(e, 0), (int)AMotionEvent_getY(e, 0),
                    (int)AMotionEvent_getAxisValue(e, 27, 0), // AMOTION_EVENT_AXIS_RELATIVE_X
                    (int)AMotionEvent_getAxisValue(e, 28, 0), AMotionEvent_getButtonState(e));
            } else if (action == 0 || action == 1) { // DOWN, UP
                LOG("motion action=%d x=%d y=%d pointers=%zu time %s", action,
                    (int)AMotionEvent_getX(e, 0), (int)AMotionEvent_getY(e, 0),
                    AMotionEvent_getPointerCount(e), AMotionEvent_getEventTime(e) > 0 ? "ok" : "zero");
            }
            if (action == 0) {
                app->color ^= 1;
                request_frame(app);
            }
            handled = 1;
        } else {
            int action = AKeyEvent_getAction(e), code = AKeyEvent_getKeyCode(e);
            LOG("key action=%d code=%d%s", action, code,
                AKeyEvent_getFlags(e) & 0x400 ? " fallback" : ""); // FLAG_FALLBACK
            if (code == 4) { // KEYCODE_BACK
                handled = 1;
                if (action == 1) {
                    LOG("back: finishing");
                    ANativeActivity_finish(app->activity);
                }
            }
        }
        AInputQueue_finishEvent(app->queue, e, handled);
    }
}

static void process_cmd(struct app *app) {
    char cmd;
    if (read(app->msgread, &cmd, 1) != 1) return;
    switch (cmd) {
    case CMD_INPUT_CHANGED:
        pthread_mutex_lock(&app->mutex);
        if (app->queue) AInputQueue_detachLooper(app->queue);
        app->queue = app->pending_queue;
        if (app->queue) AInputQueue_attachLooper(app->queue, app->looper, LOOPER_ID_INPUT, 0, 0);
        pthread_cond_broadcast(&app->cond);
        pthread_mutex_unlock(&app->mutex);
        LOG("input queue %s", app->queue ? "attached" : "detached");
        break;
    case CMD_INIT_WINDOW:
        pthread_mutex_lock(&app->mutex);
        app->window = app->pending_window;
        pthread_cond_broadcast(&app->cond);
        pthread_mutex_unlock(&app->mutex);
        if (app->window) init_display(app);
        break;
    case CMD_TERM_WINDOW:
        term_display(app);
        pthread_mutex_lock(&app->mutex);
        app->window = 0;
        pthread_cond_broadcast(&app->cond);
        pthread_mutex_unlock(&app->mutex);
        break;
    case CMD_WINDOW_RESIZED:
    case CMD_REDRAW:
        if (app->renderer) draw(app);
        break;
    case CMD_DESTROY:
        app->destroy_requested = 1;
        break;
    }
}

static void *app_main(void *arg) {
    struct app *app = arg;
    app->looper = ALooper_prepare(1); // ALOOPER_PREPARE_ALLOW_NON_CALLBACKS
    ALooper_addFd(app->looper, app->msgread, LOOPER_ID_MAIN, 1, 0, 0);
    pthread_mutex_lock(&app->mutex);
    app->running = 1;
    pthread_cond_broadcast(&app->cond);
    pthread_mutex_unlock(&app->mutex);
    while (!app->destroy_requested) {
        int events;
        void *data;
        // Frame callbacks run inside the poll.
        int ident = ALooper_pollAll(-1, 0, &events, &data);
        if (ident == LOOPER_ID_MAIN) process_cmd(app);
        else if (ident == LOOPER_ID_INPUT) process_input(app);
    }
    term_display(app);
    pthread_mutex_lock(&app->mutex);
    if (app->queue) AInputQueue_detachLooper(app->queue);
    app->destroyed = 1;
    pthread_cond_broadcast(&app->cond);
    pthread_mutex_unlock(&app->mutex);
    return 0;
}

// ---- main thread (ANativeActivity callbacks) ----

static struct app *app_of(ANativeActivity *a) { return a->instance; }

static void write_cmd(struct app *app, char cmd) { write(app->msgwrite, &cmd, 1); }

static void set_window(struct app *app, ANativeWindow *window) {
    pthread_mutex_lock(&app->mutex);
    if (app->pending_window) write_cmd(app, CMD_TERM_WINDOW);
    app->pending_window = window;
    if (window) write_cmd(app, CMD_INIT_WINDOW);
    while (app->window != app->pending_window) pthread_cond_wait(&app->cond, &app->mutex);
    pthread_mutex_unlock(&app->mutex);
}

static void set_queue(struct app *app, AInputQueue *queue) {
    pthread_mutex_lock(&app->mutex);
    app->pending_queue = queue;
    write_cmd(app, CMD_INPUT_CHANGED);
    while (app->queue != app->pending_queue) pthread_cond_wait(&app->cond, &app->mutex);
    pthread_mutex_unlock(&app->mutex);
}

static void on_start(ANativeActivity *a) { LOG("lifecycle start"); write_cmd(app_of(a), CMD_START); }
static void on_resume(ANativeActivity *a) { LOG("lifecycle resume"); write_cmd(app_of(a), CMD_RESUME); }
static void on_pause(ANativeActivity *a) { LOG("lifecycle pause"); write_cmd(app_of(a), CMD_PAUSE); }
static void on_stop(ANativeActivity *a) { LOG("lifecycle stop"); write_cmd(app_of(a), CMD_STOP); }

static void on_focus(ANativeActivity *a, int focused) {
    LOG("lifecycle focus %d", focused);
    write_cmd(app_of(a), focused ? CMD_FOCUS : CMD_UNFOCUS);
}

static void *on_save(ANativeActivity *a, size_t *size) {
    int *state = malloc(sizeof(int));
    *state = app_of(a)->color;
    *size = sizeof(int);
    return state;
}

static void on_window_created(ANativeActivity *a, ANativeWindow *w) {
    LOG("window created %dx%d", ANativeWindow_getWidth(w), ANativeWindow_getHeight(w));
    set_window(app_of(a), w);
}

static void on_window_resized(ANativeActivity *a, ANativeWindow *w) {
    (void)w;
    write_cmd(app_of(a), CMD_WINDOW_RESIZED);
}

static void on_window_redraw(ANativeActivity *a, ANativeWindow *w) {
    (void)w;
    write_cmd(app_of(a), CMD_REDRAW);
}

static void on_window_destroyed(ANativeActivity *a, ANativeWindow *w) {
    (void)w;
    LOG("window destroyed");
    set_window(app_of(a), 0);
}

static void on_queue_created(ANativeActivity *a, AInputQueue *q) { set_queue(app_of(a), q); }
static void on_queue_destroyed(ANativeActivity *a, AInputQueue *q) { (void)q; set_queue(app_of(a), 0); }

static void on_destroy(ANativeActivity *a) {
    struct app *app = app_of(a);
    pthread_mutex_lock(&app->mutex);
    write_cmd(app, CMD_DESTROY);
    while (!app->destroyed) pthread_cond_wait(&app->cond, &app->mutex);
    pthread_mutex_unlock(&app->mutex);
    pthread_join(app->thread, 0);
    close(app->msgread);
    close(app->msgwrite);
    free(app);
    LOG("lifecycle destroy");
}

void ANativeActivity_onCreate(ANativeActivity *a, void *saved, size_t saved_size) {
    AConfiguration *config = AConfiguration_new();
    AConfiguration_fromAssetManager(config, a->assetManager);
    size_t n = a->internalDataPath ? strlen(a->internalDataPath) : 0;
    LOG("created sdk %d density %d files %s saved %zu", a->sdkVersion, AConfiguration_getDensity(config),
        n > 6 && !strcmp(a->internalDataPath + n - 6, "/files") ? "ok" : "missing", saved_size);
    AConfiguration_delete(config);

    ANativeActivityCallbacks *cb = a->callbacks;
    cb->onStart = on_start;
    cb->onResume = on_resume;
    cb->onSaveInstanceState = on_save;
    cb->onPause = on_pause;
    cb->onStop = on_stop;
    cb->onDestroy = on_destroy;
    cb->onWindowFocusChanged = on_focus;
    cb->onNativeWindowCreated = on_window_created;
    cb->onNativeWindowResized = on_window_resized;
    cb->onNativeWindowRedrawNeeded = on_window_redraw;
    cb->onNativeWindowDestroyed = on_window_destroyed;
    cb->onInputQueueCreated = on_queue_created;
    cb->onInputQueueDestroyed = on_queue_destroyed;

    struct app *app = calloc(1, sizeof *app);
    app->activity = a;
    if (saved && saved_size == sizeof(int)) app->color = *(int *)saved & 1;
    a->instance = app;
    int fds[2];
    pipe(fds);
    app->msgread = fds[0];
    app->msgwrite = fds[1];
    pthread_create(&app->thread, 0, app_main, app);
    pthread_mutex_lock(&app->mutex);
    while (!app->running) pthread_cond_wait(&app->cond, &app->mutex);
    pthread_mutex_unlock(&app->mutex);
}
