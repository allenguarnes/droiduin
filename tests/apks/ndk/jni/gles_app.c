// The renderer of libnativeactivity.so: EGL on the native window, cleared with GLES 2.
#include "native_app.h"

// <EGL/egl.h>, <GLES2/gl2.h>
void *eglGetDisplay(void *native);
unsigned eglInitialize(void *dpy, int *major, int *minor);
unsigned eglChooseConfig(void *dpy, const int *attrs, void **configs, int size, int *n);
void *eglCreateWindowSurface(void *dpy, void *config, ANativeWindow *win, const int *attrs);
void *eglCreateContext(void *dpy, void *config, void *share, const int *attrs);
unsigned eglMakeCurrent(void *dpy, void *draw, void *read, void *ctx);
unsigned eglSwapBuffers(void *dpy, void *surface);
unsigned eglDestroySurface(void *dpy, void *surface);
unsigned eglDestroyContext(void *dpy, void *ctx);
int eglGetError(void);
void glClearColor(float r, float g, float b, float a);
void glClear(unsigned mask);

struct gles {
    void *dpy, *surface, *ctx;
};

void renderer_init(struct app *app) {
    struct gles *g = calloc(1, sizeof *g);
    g->dpy = eglGetDisplay(0);
    int major, minor, n = 0;
    void *config;
    const int cfg[] = {0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3040, 4, 0x3033, 4, 0x3038};
    const int ctx_attrs[] = {0x3098, 2, 0x3038};
    if (!eglInitialize(g->dpy, &major, &minor) || !eglChooseConfig(g->dpy, cfg, &config, 1, &n) || n < 1) {
        LOG("egl init failed 0x%x", eglGetError());
        free(g);
        return;
    }
    g->surface = eglCreateWindowSurface(g->dpy, config, app->window, 0);
    g->ctx = eglCreateContext(g->dpy, config, 0, ctx_attrs);
    if (!g->surface || !g->ctx || !eglMakeCurrent(g->dpy, g->surface, g->surface, g->ctx)) {
        LOG("egl surface failed 0x%x", eglGetError());
        app->renderer = g;
        renderer_term(app);
        app->renderer = 0;
        return;
    }
    app->renderer = g;
}

void renderer_draw(struct app *app, unsigned c) {
    struct gles *g = app->renderer;
    glClearColor((c >> 16 & 0xff) / 255.0f, (c >> 8 & 0xff) / 255.0f, (c & 0xff) / 255.0f, 1);
    glClear(0x4000); // GL_COLOR_BUFFER_BIT
    eglSwapBuffers(g->dpy, g->surface);
}

void renderer_term(struct app *app) {
    struct gles *g = app->renderer;
    eglMakeCurrent(g->dpy, 0, 0, 0);
    if (g->surface) eglDestroySurface(g->dpy, g->surface);
    if (g->ctx) eglDestroyContext(g->dpy, g->ctx);
    free(g);
}
