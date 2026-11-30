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
int setsockopt(int fd, int level, int name, const void *value, unsigned len);
int socketpair(int domain, int type, int protocol, int fds[2]);
ssize_t read(int fd, void *buf, size_t n);
int unlink(const char *path);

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

struct iovec { void *base; size_t len; };
struct msghdr { void *name; unsigned namelen; struct iovec *iov; size_t iovlen; void *control;
                size_t controllen; int flags; };
struct mmsghdr { struct msghdr hdr; unsigned len; };
enum { SYS_sendmsg = 46, SYS_sendmmsg = 307, SYS_fork = 57, SYS_wait4 = 61,
       SYS_nanosleep = 35, SYS_exit_group = 231 };

static void nap(long ms) {
    struct timespec t = {ms / 1000, (ms % 1000) * 1000000};
    syscall(SYS_nanosleep, &t, 0);
}

// One UDP datagram to ip:port by sendmsg ("sg") or sendmmsg ("msg") with the address in the
// message, or by sendto with the address's family set to AF_UNSPEC ("unspec").
static const char *udp_send(const char *how, const char *ip, int port) {
    union address a;
    unsigned len = inet(&a, ip, port);
    if (!len) return "bad address";
    int fd = socket(a.v4.family, SOCK_DGRAM, 0);
    if (fd < 0) return err();
    struct iovec iov = {"x", 1};
    struct mmsghdr m = {{&a, len, &iov, 1, 0, 0, 0}, 0};
    long r;
    if (how[0] == 'u') {
        a.v4.family = 0; // AF_UNSPEC
        r = sendto(fd, "x", 1, 0, &a, len);
    } else if (how[0] == 'm') {
        r = syscall(SYS_sendmmsg, fd, &m, 1, 0);
        if (r == 1 && m.len != 1) r = -1;
    } else {
        r = syscall(SYS_sendmsg, fd, &m.hdr, 0);
    }
    const char *out = r >= 0 ? "ok" : err();
    close(fd);
    return out;
}

// setsockopt(level, name) on a new socket of `family`/`type` with `value`.
static const char *option(int family, int type, int level, int name, const void *value,
                          unsigned len) {
    int fd = socket(family, type, 0);
    if (fd < 0) return err();
    const char *r = setsockopt(fd, level, name, value, len) == 0 ? "ok" : err();
    close(fd);
    return r;
}

static const char *source_route(int v6) {
    // IP_OPTIONS: a loose source route through 127.0.0.1 (NOP, LSRR, length, pointer, hop).
    unsigned char lsrr[8] = {1, 131, 7, 4, 127, 0, 0, 1};
    // IPV6_RTHDR: a type-4 (segment routing) header with one segment, ::1.
    unsigned char srh[24] = {0, 2, 4, 0, 0, 0, 0, 0};
    srh[23] = 1;
    return v6 ? option(AF_INET6, SOCK_DGRAM, 41, 57, srh, sizeof srh)
              : option(AF_INET, SOCK_STREAM, 0, 4, lsrr, sizeof lsrr);
}

// A UDP socket bound to ip:port with SO_REUSEADDR (sharing a port another process holds).
static const char *reuse_bind(const char *ip, int port) {
    union address a;
    unsigned len = inet(&a, ip, port);
    int fd = socket(a.v4.family, SOCK_DGRAM, 0);
    if (fd < 0) return err();
    int one = 1;
    if (setsockopt(fd, 1, 2, &one, sizeof one) != 0) { close(fd); return err(); } // SO_REUSEADDR
    const char *r = bind(fd, &a, len) == 0 ? "ok" : err();
    close(fd);
    return r;
}

// A blocking connect() to a Unix server whose backlog is full (a child process makes it,
// another accepts after 2 s): how long a socket() of this process takes meanwhile, "ok"
// when it doesn't wait for that connect.
static const char *unix_full(const char *path) {
    struct un a = {AF_UNIX, {0}};
    for (int i = 0; path[i] && i < 107; i++) a.path[i] = path[i];
    unlink(path);
    int server = socket(AF_UNIX, SOCK_STREAM, 0);
    if (server < 0 || bind(server, &a, sizeof a) != 0 || listen(server, 0) != 0) return err();
    int first = socket(AF_UNIX, SOCK_STREAM, 0);
    fcntl(first, F_SETFL, O_NONBLOCK);
    if (connect(first, &a, sizeof a) != 0) return err();
    long waiter = syscall(SYS_fork);
    if (waiter == 0) {
        int fd = socket(AF_UNIX, SOCK_STREAM, 0);
        connect(fd, &a, sizeof a);
        syscall(SYS_exit_group, 0);
    }
    long acceptor = syscall(SYS_fork);
    if (acceptor == 0) {
        nap(2000);
        close(accept(server, 0, 0));
        close(accept(server, 0, 0));
        syscall(SYS_exit_group, 0);
    }
    nap(300);
    long t0 = micros();
    int fd = socket(AF_INET, SOCK_DGRAM, 0);
    long took = micros() - t0;
    if (fd >= 0) close(fd);
    syscall(SYS_wait4, waiter, 0, 0, 0);
    syscall(SYS_wait4, acceptor, 0, 0, 0);
    close(first);
    close(server);
    unlink(path);
    if (took < 500000) return "ok";
    char *p = out;
    put(&p, "waited ms=");
    put_num(&p, took / 1000);
    return out;
}

// The mean time in nanoseconds of a sendmsg() of 64 bytes on a Unix datagram socket pair
// (`count` of them), each read back: the cost binder, Wayland and D-Bus traffic pays.
static const char *unix_sendmsg(int count) {
    int fds[2];
    if (socketpair(AF_UNIX, SOCK_DGRAM, 0, fds) != 0) return err();
    char buf[64] = {0};
    struct iovec iov = {buf, sizeof buf};
    struct msghdr m = {0, 0, &iov, 1, 0, 0, 0};
    long total = 0;
    for (int i = 0; i < count; i++) {
        long t0 = micros();
        long r = syscall(SYS_sendmsg, fds[0], &m, 0);
        total += micros() - t0;
        if (r < 0) { const char *e = err(); close(fds[0]); close(fds[1]); return e; }
        read(fds[1], buf, sizeof buf);
    }
    close(fds[0]);
    close(fds[1]);
    char *p = out;
    put(&p, "ok ");
    put_num(&p, total * 1000 / (count ? count : 1));
    return out;
}

ssize_t send(int fd, const void *buf, size_t n, int flags);
enum { MSG_NOSIGNAL = 0x4000 };

// A TCP connect() to ip:port (through the SOCKS proxy, whose handshake takes a second) while
// a child process writes into the same socket: "connect=<ok|E..> inject=<ok|E..>"; the
// write must not reach the proxy's handshake.
static const char *socks_race(const char *ip, int port) {
    union address a;
    unsigned len = inet(&a, ip, port);
    int fd = socket(a.v4.family, SOCK_STREAM, 0);
    if (fd < 0) return err();
    long child = syscall(SYS_fork);
    if (child == 0) {
        nap(300);
        long r = send(fd, "INJECT", 6, MSG_NOSIGNAL);
        syscall(SYS_exit_group, r == 6 ? 0 : *__errno());
    }
    const char *c = connect(fd, &a, len) == 0 ? "ok" : err();
    char connected[16];
    int i = 0;
    while (c[i] && i < 15) { connected[i] = c[i]; i++; }
    connected[i] = 0;
    int status = 0;
    syscall(SYS_wait4, child, &status, 0, 0);
    close(fd);
    char *p = out;
    put(&p, "connect=");
    put(&p, connected);
    int code = (status >> 8) & 0xff;
    if (code == 0) {
        put(&p, " inject=ok");
    } else {
        put(&p, " inject=E");
        put_num(&p, code);
    }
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
    case 'm': r = udp_send(w + 1, a, number(b)); break; // msg, mmsg, munspec
    case 'p': r = source_route(a[0] == '6'); break;
    case 'R': r = option(AF_INET, SOCK_DGRAM, 1, 15, "\1\0\0\0", 4); break; // SO_REUSEPORT
    case 'A': r = reuse_bind(a, number(b)); break;
    case 'F': r = unix_full(a); break;
    case 'M': r = unix_sendmsg(number(a)); break;
    case 'S': r = socks_race(a, number(b)); break;
    default: r = "unknown probe";
    }
    jstring s = NewStringUTF(env, r);
    Release(env, what, w);
    Release(env, first, a);
    Release(env, second, b);
    return s;
}
