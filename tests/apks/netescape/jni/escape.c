// Native half of the network escape test app: what an app's own native code tries, past the
// framework. Built against an empty libc stand-in (the runtime's bionic shim provides libc),
// so the few declarations needed are spelled out here. Each probe returns a short string:
// "ok" (and a detail), or "E<errno>".
typedef unsigned long size_t;
typedef long ssize_t;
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

struct timespec { long tv_sec, tv_nsec; };
int socket(int domain, int type, int protocol);
int connect(int fd, const void *addr, unsigned len);
int bind(int fd, const void *addr, unsigned len);
int listen(int fd, int backlog);
int accept(int fd, void *addr, unsigned *len);
int getsockname(int fd, void *addr, unsigned *len);
ssize_t sendto(int fd, const void *buf, size_t n, int flags, const void *addr, unsigned len);
int close(int fd);
int fcntl(int fd, int cmd, ...);
int inet_pton(int af, const char *src, void *dst);
long syscall(long nr, ...);
int symlink(const char *target, const char *path);
int unlink(const char *path);
int gethostname(char *name, size_t len);
int clock_gettime(int clock, struct timespec *ts);
int *__errno(void);

enum { AF_UNIX = 1, AF_INET = 2, AF_INET6 = 10, SOCK_STREAM = 1, SOCK_DGRAM = 2,
       F_SETFL = 4, O_NONBLOCK = 04000, MSG_FASTOPEN = 0x20000000 };

struct in { unsigned short family, port; unsigned char addr[4]; unsigned char zero[8]; };
struct in6 { unsigned short family, port; unsigned flow; unsigned char addr[16]; unsigned scope; };
struct un { unsigned short family; char path[108]; };
union address { struct in v4; struct in6 v6; struct un un; };

static char out[128];

static void put(char **p, const char *s) { while (*s) *(*p)++ = *s++; **p = 0; }

static void put_num(char **p, long n) {
    char digits[24];
    int i = 0;
    if (n < 0) { *(*p)++ = '-'; n = -n; }
    do { digits[i++] = '0' + n % 10; n /= 10; } while (n);
    while (i) *(*p)++ = digits[--i];
    **p = 0;
}

static const char *err(void) {
    char *p = out;
    put(&p, "E");
    put_num(&p, *__errno());
    return out;
}

static int number(const char *s) {
    int n = 0;
    while (*s >= '0' && *s <= '9') n = n * 10 + *s++ - '0';
    return n;
}

static unsigned short be16(int port) { return (unsigned short)((port >> 8) | (port << 8)); }

// An IPv4 or IPv6 address (IPv6 when the text has a colon); its length, or 0.
static unsigned inet(union address *a, const char *ip, int port) {
    for (const char *s = ip; *s; s++) {
        if (*s == ':') {
            a->v6 = (struct in6){AF_INET6, be16(port), 0, {0}, 0};
            return inet_pton(AF_INET6, ip, a->v6.addr) == 1 ? sizeof a->v6 : 0;
        }
    }
    a->v4 = (struct in){AF_INET, be16(port), {0}, {0}};
    return inet_pton(AF_INET, ip, a->v4.addr) == 1 ? sizeof a->v4 : 0;
}

static const char *inet_connect(int type, const char *ip, int port, int nonblock) {
    union address a;
    unsigned len = inet(&a, ip, port);
    if (!len) return "bad address";
    int fd = socket(a.v4.family, type, 0);
    if (fd < 0) return err();
    if (nonblock) fcntl(fd, F_SETFL, O_NONBLOCK);
    const char *r = connect(fd, &a, len) == 0 ? "ok" : err();
    close(fd);
    return r;
}

static const char *fastopen(const char *ip, int port) {
    union address a;
    unsigned len = inet(&a, ip, port);
    int fd = socket(a.v4.family, SOCK_STREAM, 0);
    if (fd < 0) return err();
    const char *r = sendto(fd, "x", 1, MSG_FASTOPEN, &a, len) >= 0 ? "ok" : err();
    close(fd);
    return r;
}

// "family,type,protocol"
static const char *make_socket(const char *spec) {
    int v[3] = {0, 0, 0}, i = 0;
    for (const char *s = spec; *s && i < 3; s++) {
        if (*s == ',') i++;
        else v[i] = v[i] * 10 + *s - '0';
    }
    int fd = socket(v[0], v[1], v[2]);
    if (fd < 0) return err();
    close(fd);
    return "ok";
}

static const char *uring(void) {
    unsigned char params[120] = {0};
    long fd = syscall(425, 8, params); // io_uring_setup
    if (fd < 0) return err();
    close((int)fd);
    return "ok";
}

static const char *unix_connect(const char *path) {
    struct un a = {AF_UNIX, {0}};
    for (int i = 0; path[i] && i < 107; i++) a.path[i] = path[i];
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) return err();
    const char *r = connect(fd, &a, sizeof a) == 0 ? "ok" : err();
    close(fd);
    return r;
}

static const char *link_connect(const char *target, const char *link) {
    unlink(link);
    if (symlink(target, link) != 0) return err();
    return unix_connect(link);
}

static long micros(void) {
    struct timespec t;
    clock_gettime(1, &t); // CLOCK_MONOTONIC
    return t.tv_sec * 1000000 + t.tv_nsec / 1000;
}

// A server of the app's own on 127.0.0.1, which `count` blocking connections reach; "ok" and
// the mean time of a connect() in microseconds.
static const char *own(int count) {
    struct in a = {AF_INET, 0, {127, 0, 0, 1}, {0}};
    unsigned len = sizeof a;
    int server = socket(AF_INET, SOCK_STREAM, 0);
    if (server < 0 || bind(server, &a, len) != 0 || listen(server, 64) != 0 ||
        getsockname(server, &a, &len) != 0)
        return err();
    long total = 0;
    for (int i = 0; i < count; i++) {
        int fd = socket(AF_INET, SOCK_STREAM, 0);
        long t0 = micros();
        int r = connect(fd, &a, sizeof a);
        total += micros() - t0;
        if (r != 0) { const char *e = err(); close(fd); close(server); return e; }
        int c = accept(server, 0, 0);
        close(c);
        close(fd);
    }
    close(server);
    char *p = out;
    put(&p, "ok ");
    put_num(&p, total / (count ? count : 1));
    return out;
}

static const char *hostname(void) {
    if (gethostname(out, sizeof out) != 0) return err();
    return out;
}

jstring Java_com_example_netescape_MainActivity_probe(JNIEnv *env, jclass c, jstring what,
                                                      jstring first, jstring second) {
    const char *w = Chars(env, what), *a = Chars(env, first), *b = Chars(env, second);
    const char *r;
    switch (w[0] == 'u' ? w[1] : w[0]) {
    case 't': r = inet_connect(SOCK_STREAM, a, number(b), 0); break; // tcp
    case 'd': r = inet_connect(SOCK_DGRAM, a, number(b), 0); break; // udp
    case 'b': r = inet_connect(SOCK_STREAM, a, number(b), 1); break; // nonblocking
    case 'f': r = fastopen(a, number(b)); break;
    case 's': r = make_socket(a); break;
    case 'r': r = uring(); break; // uring
    case 'n': r = unix_connect(a); break; // unix
    case 'l': r = link_connect(a, b); break;
    case 'o': r = own(number(a)); break;
    case 'h': r = hostname(); break;
    default: r = "unknown probe";
    }
    jstring s = NewStringUTF(env, r);
    Release(env, what, w);
    Release(env, first, a);
    Release(env, second, b);
    return s;
}
