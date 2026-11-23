// Native half of the sandbox test app: what an app's own native code can reach. Built
// against an empty libc stand-in (the runtime's bionic shim provides libc), so the few
// declarations needed are spelled out here. Each probe returns a short string: the result,
// or "E<errno>".
typedef unsigned long size_t;
typedef long ssize_t;
typedef int jint;
typedef void *jobject, *jclass, *jstring;
struct JNINativeInterface { void *slot[300]; };
typedef const struct JNINativeInterface *JNIEnv;

static jstring NewStringUTF(JNIEnv *e, const char *s) {
    return ((jstring (*)(JNIEnv *, const char *))(*e)->slot[167])(e, s);
}
static const char *Chars(JNIEnv *e, jstring s) {
    return ((const char *(*)(JNIEnv *, jstring, void *))(*e)->slot[169])(e, s, 0);
}
static void Release(JNIEnv *e, jstring s, const char *c) {
    ((void (*)(JNIEnv *, jstring, const char *))(*e)->slot[170])(e, s, c);
}

int open(const char *path, int flags, ...);
ssize_t read(int fd, void *buf, size_t n);
ssize_t write(int fd, const void *buf, size_t n);
int close(int fd);
int *__errno(void);
size_t strlen(const char *);
unsigned getuid(void);
int socket(int domain, int type, int protocol);
int connect(int fd, const void *addr, unsigned len);
struct dirent { unsigned long d_ino; long d_off; unsigned short d_reclen; unsigned char d_type; char d_name[256]; };
void *opendir(const char *path);
struct dirent *readdir(void *dir);
int closedir(void *dir);

static char out[512];

static const char *err(void) {
    int e = *__errno(), i = 0;
    char digits[12];
    out[0] = 'E';
    do { digits[i++] = '0' + e % 10; e /= 10; } while (e);
    for (int j = 1; i;) out[j++] = digits[--i], out[j] = 0;
    return out;
}

static const char *num(int n) {
    char digits[12];
    int i = 0, j = 0;
    do { digits[i++] = '0' + n % 10; n /= 10; } while (n);
    while (i) out[j++] = digits[--i];
    out[j] = 0;
    return out;
}

static const char *read_file(const char *path) {
    int fd = open(path, 0);
    if (fd < 0) return err();
    ssize_t n = read(fd, out, sizeof out - 1);
    close(fd);
    if (n < 0) return err();
    out[n] = 0;
    return out;
}

jstring Java_com_example_sandbox_MainActivity_nativeRead(JNIEnv *env, jclass c, jstring path) {
    const char *p = Chars(env, path);
    jstring r = NewStringUTF(env, read_file(p));
    Release(env, path, p);
    return r;
}

jstring Java_com_example_sandbox_MainActivity_nativeWrite(JNIEnv *env, jclass c, jstring path, jstring text) {
    const char *p = Chars(env, path), *t = Chars(env, text);
    const char *r = "ok";
    int fd = open(p, 01 | 0100 | 01000, 0644); // O_WRONLY | O_CREAT | O_TRUNC
    if (fd < 0 || write(fd, t, strlen(t)) < 0) r = err();
    if (fd >= 0) close(fd);
    jstring s = NewStringUTF(env, r);
    Release(env, path, p);
    Release(env, text, t);
    return s;
}

jstring Java_com_example_sandbox_MainActivity_nativeList(JNIEnv *env, jclass c, jstring path) {
    const char *p = Chars(env, path);
    void *d = opendir(p);
    const char *r;
    if (!d) {
        r = err();
    } else {
        int n = 0;
        struct dirent *e;
        while ((e = readdir(d))) {
            const char *s = e->d_name;
            if (!(s[0] == '.' && (!s[1] || (s[1] == '.' && !s[2])))) n++;
        }
        closedir(d);
        r = num(n);
    }
    jstring s = NewStringUTF(env, r);
    Release(env, path, p);
    return s;
}

// A minimal D-Bus client: SASL EXTERNAL, Hello, one method call; the reply's kind.
struct msg { unsigned char b[1024]; int n; };
static void pad(struct msg *m, int a) { while (m->n % a) m->b[m->n++] = 0; }
static void u32(struct msg *m, unsigned v) {
    pad(m, 4);
    for (int i = 0; i < 4; i++) m->b[m->n++] = v >> (8 * i);
}
static void str(struct msg *m, const char *s) {
    unsigned l = strlen(s);
    u32(m, l);
    for (unsigned i = 0; i <= l; i++) m->b[m->n++] = s[i];
}
static void field(struct msg *m, int code, char sig, const char *v) {
    pad(m, 8);
    m->b[m->n++] = code;
    m->b[m->n++] = 1;
    m->b[m->n++] = sig;
    m->b[m->n++] = 0;
    str(m, v);
}
static void call(struct msg *m, unsigned serial, const char *dest, const char *path,
                 const char *iface, const char *member) {
    m->n = 0;
    m->b[m->n++] = 'l'; m->b[m->n++] = 1; m->b[m->n++] = 0; m->b[m->n++] = 1;
    u32(m, 0);
    u32(m, serial);
    u32(m, 0);
    field(m, 1, 'o', path);
    field(m, 6, 's', dest);
    field(m, 2, 's', iface);
    field(m, 3, 's', member);
    unsigned len = m->n - 16;
    for (int i = 0; i < 4; i++) m->b[12 + i] = len >> (8 * i);
    pad(m, 8);
}
static int read_all(int fd, unsigned char *b, int n) {
    for (int got = 0; got < n;) {
        ssize_t r = read(fd, b + got, n - got);
        if (r <= 0) return -1;
        got += r;
    }
    return 0;
}
static unsigned get32(const unsigned char *b) { return b[0] | b[1] << 8 | b[2] << 16 | (unsigned)b[3] << 24; }

static const char *dbus(const char *socket_path, const char *dest, const char *path,
                        const char *iface, const char *member) {
    struct { unsigned short family; char path[108]; } addr = {1, {0}};
    for (int i = 0; socket_path[i] && i < 107; i++) addr.path[i] = socket_path[i];
    int fd = socket(1, 1, 0);
    if (fd < 0 || connect(fd, &addr, sizeof addr) < 0) return err();
    char auth[64] = "\0AUTH EXTERNAL ";
    int n = 15;
    const char *uid = num(getuid()), *hex = "0123456789abcdef";
    for (int i = 0; uid[i]; i++) auth[n++] = hex[uid[i] >> 4], auth[n++] = hex[uid[i] & 15];
    auth[n++] = '\r'; auth[n++] = '\n';
    write(fd, auth, n);
    char line[128];
    int l = 0;
    while (l < 127 && read(fd, line + l, 1) == 1 && !(l && line[l - 1] == '\r' && line[l] == '\n')) l++;
    if (line[0] != 'O' || line[1] != 'K') { close(fd); return "auth refused"; }
    write(fd, "BEGIN\r\n", 7);
    static struct msg m;
    call(&m, 1, "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "Hello");
    write(fd, m.b, m.n);
    call(&m, 2, dest, path, iface, member);
    write(fd, m.b, m.n);
    static unsigned char b[65536];
    const char *result = "no reply";
    for (int tries = 0; tries < 50; tries++) {
        if (read_all(fd, b, 16) < 0) { result = "closed"; break; }
        unsigned fl = get32(b + 12), total = ((16 + fl + 7) & ~7u) + get32(b + 4);
        if (total > sizeof b || read_all(fd, b + 16, total - 16) < 0) { result = "closed"; break; }
        unsigned reply = 0, pos = 16, end = 16 + fl;
        const char *name = "";
        while (pos < end) {
            pos = (pos + 7) & ~7u;
            int code = b[pos], sl = b[pos + 1];
            char sig = b[pos + 2];
            pos += 2 + sl + 1;
            if (sig == 'u') { pos = (pos + 3) & ~3u; if (code == 5) reply = get32(b + pos); pos += 4; }
            else if (sig == 's' || sig == 'o') {
                pos = (pos + 3) & ~3u;
                unsigned len = get32(b + pos);
                if (code == 4) name = (const char *)b + pos + 4;
                pos += 4 + len + 1;
            } else if (sig == 'g') pos += 1 + b[pos] + 1;
            else break;
        }
        if (reply == 2 && (b[1] == 2 || b[1] == 3)) {
            if (b[1] == 2) result = "reply";
            else {
                int i = 0;
                out[0] = 0;
                const char *p = "error:";
                while (*p) out[i++] = *p++;
                while (*name && i < 500) out[i++] = *name++;
                out[i] = 0;
                result = out;
            }
            break;
        }
    }
    close(fd);
    return result;
}

jstring Java_com_example_sandbox_MainActivity_nativeDbus(JNIEnv *env, jclass c, jstring socket_path,
                                                         jstring dest, jstring path, jstring iface,
                                                         jstring member) {
    const char *s = Chars(env, socket_path), *d = Chars(env, dest), *p = Chars(env, path),
               *i = Chars(env, iface), *m = Chars(env, member);
    jstring r = NewStringUTF(env, dbus(s, d, p, i, m));
    Release(env, socket_path, s);
    Release(env, dest, d);
    Release(env, path, p);
    Release(env, iface, i);
    Release(env, member, m);
    return r;
}
