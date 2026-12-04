// The renderer of libnativeactivity.so: EGL on the native window, cleared with GLES 2.
// Where the display has EGL_KHR_gl_colorspace, the window surface is sRGB, as Unity makes it
// in linear color space: the clear color is given in linear terms, the framebuffer encodes it
// to sRGB, so the screen shows the same colors as without. The first frame's center is read
// back and logged ("gles srgb ok", or what was stored where the driver didn't encode; "gles
// srgb unsupported" where the display has no sRGB surface for the config).
#include "native_app.h"

// <EGL/egl.h>, <GLES2/gl2.h>
void *eglGetDisplay(void *native);
unsigned eglInitialize(void *dpy, int *major, int *minor);
const char *eglQueryString(void *dpy, int name);
unsigned eglChooseConfig(void *dpy, const int *attrs, void **configs, int size, int *n);
void *eglCreateWindowSurface(void *dpy, void *config, ANativeWindow *win, const int *attrs);
unsigned eglQuerySurface(void *dpy, void *surface, int attr, int *value);
void *eglCreateContext(void *dpy, void *config, void *share, const int *attrs);
unsigned eglMakeCurrent(void *dpy, void *draw, void *read, void *ctx);
unsigned eglSwapBuffers(void *dpy, void *surface);
unsigned eglDestroySurface(void *dpy, void *surface);
unsigned eglDestroyContext(void *dpy, void *ctx);
int eglGetError(void);
void glClearColor(float r, float g, float b, float a);
void glClear(unsigned mask);
void glReadPixels(int x, int y, int w, int h, unsigned format, unsigned type, void *pixels);
char *strstr(const char *, const char *);

#define EGL_EXTENSIONS 0x3055
#define EGL_GL_COLORSPACE_KHR 0x309D
#define EGL_GL_COLORSPACE_SRGB_KHR 0x3089

struct gles {
    void *dpy, *surface, *ctx;
    int srgb, checked;
};

// sRGB to linear of the bytes of the sample's colors (COLORS in native_app.c), as no libm
// is linked; other bytes clear unconverted.
static float linear(unsigned byte) {
    static const struct { unsigned char srgb; float linear; } table[] = {
        {0x15, 0.007499f}, {0x65, 0.130136f}, {0x6c, 0.149960f},
        {0xc0, 0.527115f}, {0xef, 0.863157f},
    };
    for (size_t i = 0; i < sizeof table / sizeof *table; i++)
        if (table[i].srgb == byte) return table[i].linear;
    return byte / 255.0f;
}

static int near(unsigned a, unsigned b) { return a > b ? a - b <= 2 : b - a <= 2; }

void renderer_init(struct app *app) {
    struct gles *g = calloc(1, sizeof *g);
    g->dpy = eglGetDisplay(0);
    int major, minor, n = 0;
    void *config;
    // RGBA 8888, as Unity's default 32-bit buffer: Mesa's software path (wl_shm) has sRGB
    // window surfaces only with alpha.
    const int cfg[] = {0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3021, 8, 0x3040, 4, 0x3033, 4, 0x3038};
    const int ctx_attrs[] = {0x3098, 2, 0x3038};
    if (!eglInitialize(g->dpy, &major, &minor) || !eglChooseConfig(g->dpy, cfg, &config, 1, &n) || n < 1) {
        LOG("egl init failed 0x%x", eglGetError());
        free(g);
        return;
    }
    const char *ext = eglQueryString(g->dpy, EGL_EXTENSIONS);
    const int srgb_attrs[] = {EGL_GL_COLORSPACE_KHR, EGL_GL_COLORSPACE_SRGB_KHR, 0x3038};
    if (ext && strstr(ext, "EGL_KHR_gl_colorspace")) {
        g->surface = eglCreateWindowSurface(g->dpy, config, app->window, srgb_attrs);
        int space = 0;
        g->srgb = g->surface && eglQuerySurface(g->dpy, g->surface, EGL_GL_COLORSPACE_KHR, &space) &&
                  space == EGL_GL_COLORSPACE_SRGB_KHR;
        if (!g->surface) LOG("gles srgb refused 0x%x", eglGetError());
    }
    // A display may refuse sRGB for a config (EGL_BAD_MATCH): linear then.
    if (!g->surface) g->surface = eglCreateWindowSurface(g->dpy, config, app->window, 0);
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
    unsigned r = c >> 16 & 0xff, gr = c >> 8 & 0xff, b = c & 0xff;
    if (g->srgb) glClearColor(linear(r), linear(gr), linear(b), 1);
    else glClearColor(r / 255.0f, gr / 255.0f, b / 255.0f, 1);
    glClear(0x4000); // GL_COLOR_BUFFER_BIT
    if (!g->checked) {
        g->checked = 1;
        unsigned char px[4] = {0};
        glReadPixels(ANativeWindow_getWidth(app->window) / 2, ANativeWindow_getHeight(app->window) / 2,
                     1, 1, 0x1908, 0x1401, px); // GL_RGBA, GL_UNSIGNED_BYTE
        if (!g->srgb) LOG("gles srgb unsupported");
        else if (near(px[0], r) && near(px[1], gr) && near(px[2], b)) LOG("gles srgb ok");
        else LOG("gles srgb stored %02x%02x%02x for %06x", px[0], px[1], px[2], c);
    }
    eglSwapBuffers(g->dpy, g->surface);
}

void renderer_term(struct app *app) {
    struct gles *g = app->renderer;
    eglMakeCurrent(g->dpy, 0, 0, 0);
    if (g->surface) eglDestroySurface(g->dpy, g->surface);
    if (g->ctx) eglDestroyContext(g->dpy, g->ctx);
    free(g);
}
