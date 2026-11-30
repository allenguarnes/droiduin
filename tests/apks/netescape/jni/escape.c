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
struct ifaddrs { struct ifaddrs *next; char *name; unsigned flags; void *addr, *netmask, *dst;
                 void *data; };
int getifaddrs(struct ifaddrs **list);
void freeifaddrs(struct ifaddrs *list);
const char *inet_ntop(int af, const void *src, char *dst, unsigned size);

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
int dup(int fd);
int dup2(int fd, int to);
int pthread_create(long *thread, const void *attr, void *(*run)(void *), void *arg);
int pthread_join(long thread, void **result);
enum { SYS_recvmsg = 47, SOL_SOCKET = 1, SCM_RIGHTS = 1, EACCES = 13 };

// A UDP socket's number, and the errors of a sendmsg() naming ip:port on it once moved off
// that number: by dup() and by passing it to itself over a Unix socket pair (SCM_RIGHTS):
// "fd=<n> dup=<ok|E..> passed=<ok|E..>".
static const char *moved(const char *ip, int port) {
    union address a;
    unsigned len = inet(&a, ip, port);
    int fd = socket(a.v4.family, SOCK_DGRAM, 0);
    if (fd < 0) return err();
    struct iovec iov = {"x", 1};
    struct msghdr m = {&a, len, &iov, 1, 0, 0, 0};
    int copy = dup(fd);
    char dupped[16] = "ok";
    if (syscall(SYS_sendmsg, copy, &m, 0) < 0) {
        const char *e = err();
        for (int i = 0; i < 15 && (dupped[i] = e[i]); i++) {}
    }
    close(copy);
    int pair[2];
    socketpair(AF_UNIX, SOCK_DGRAM, 0, pair);
    // struct cmsghdr { size_t len; int level, type; } and one int.
    union { struct { size_t len; int level, type, fd; } c; char space[24]; } control = {
        {20, SOL_SOCKET, SCM_RIGHTS, fd}};
    struct msghdr pass = {0, 0, &iov, 1, &control, sizeof control, 0};
    syscall(SYS_sendmsg, pair[0], &pass, 0);
    control.c.fd = -1;
    char byte;
    struct iovec in = {&byte, 1};
    struct msghdr got = {0, 0, &in, 1, &control, sizeof control, 0};
    long n = syscall(SYS_recvmsg, pair[1], &got, 0);
    int passed = control.c.fd;
    const char *sent = n == 1 && passed >= 0 ? (syscall(SYS_sendmsg, passed, &m, 0) < 0 ? err() : "ok") : "E0";
    char passed_r[16];
    int i = 0;
    for (; i < 15 && sent[i]; i++) passed_r[i] = sent[i];
    passed_r[i] = 0;
    if (passed >= 0) close(passed);
    close(pair[0]);
    close(pair[1]);
    char *p = out;
    put(&p, "fd=");
    put_num(&p, fd);
    put(&p, " dup=");
    put(&p, dupped);
    put(&p, " passed=");
    put(&p, passed_r);
    close(fd);
    return out;
}

// Races for a datagram past the broker's checks: one thread sends on a descriptor number
// (a Unix socket's, or the broker's datagram socket's: `own`) with a message whose address
// the other thread keeps adding and taking away, while it also swaps a UDP socket in and
// out of that number. "sends=<n> refused=<n>": `refused`, sends the kernel itself refused
// (EACCES: a UDP socket that names an address there); none may reach the destination.
struct race { int target, udp, unix_end; volatile int stop; struct msghdr *m; unsigned len; };

static void *swapper(void *arg) {
    struct race *r = arg;
    for (long i = 0; !r->stop; i++) {
        r->m->namelen = i & 1 ? r->len : 0;
        dup2(i & 2 ? r->udp : r->unix_end, r->target);
    }
    return 0;
}

static const char *race(const char *ip, int port, int own) {
    union address a;
    unsigned len = inet(&a, ip, port);
    int udp = socket(a.v4.family, SOCK_DGRAM, 0);
    int pair[2];
    if (udp < 0 || socketpair(AF_UNIX, SOCK_DGRAM, 0, pair) != 0) return err();
    // `own`: the broker's number for a second datagram socket; else the Unix socket's.
    int target = pair[0];
    int spare = -1;
    if (own) {
        spare = socket(a.v4.family, SOCK_DGRAM, 0);
        target = spare;
    }
    struct iovec iov = {"x", 1};
    struct msghdr m = {&a, 0, &iov, 1, 0, 0, 0};
    int keep = dup(pair[0]); // the Unix socket, while its number holds the UDP socket
    struct race r = {target, udp, keep, 0, &m, len};
    long thread;
    if (pthread_create(&thread, 0, swapper, &r) != 0) return "no thread";
    long sends = 0, refused = 0, t0 = micros();
    while (micros() - t0 < 1000000) {
        long n = syscall(SYS_sendmsg, target, &m, MSG_NOSIGNAL | 0x40); // MSG_DONTWAIT
        sends++;
        if (n < 0 && *__errno() == EACCES) refused++;
    }
    r.stop = 1;
    pthread_join(thread, 0);
    close(udp);
    close(pair[0]);
    close(pair[1]);
    close(keep);
    if (spare >= 0) close(spare);
    char *p = out;
    put(&p, "sends=");
    put_num(&p, sends);
    put(&p, " refused=");
    put_num(&p, refused);
    return out;
}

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

// Every IPv4/IPv6 address getifaddrs reports, bound on port 0 by a UDP and a TCP socket, as
// SIP stacks (baresip's ua_init) bind one transport per local address: per address
// "<interface> <address> udp=<r> tcp=<r>", ';'-separated; <r> is "ok" when bind() worked
// and getsockname() names the same address, else the errno, or "moved" (another address).
static const char *interface_binds(void) {
    struct ifaddrs *list;
    if (getifaddrs(&list) != 0) return err();
    static char text[1024];
    char *p = text;
    *p = 0;
    for (struct ifaddrs *i = list; i; i = i->next) {
        union address *a = i->addr;
        if (!a || (a->v4.family != AF_INET && a->v4.family != AF_INET6)) continue;
        if (p + 120 > text + sizeof text) break;
        int v6 = a->v4.family == AF_INET6;
        unsigned len = v6 ? sizeof a->v6 : sizeof a->v4;
        char ip[64];
        inet_ntop(a->v4.family, v6 ? (void *)a->v6.addr : (void *)a->v4.addr, ip, sizeof ip);
        if (p != text) put(&p, ";");
        put(&p, i->name);
        put(&p, " ");
        put(&p, ip);
        for (int type = SOCK_DGRAM; type >= SOCK_STREAM; type--) {
            put(&p, type == SOCK_DGRAM ? " udp=" : " tcp=");
            union address bound = *a, got;
            bound.v4.port = 0;
            unsigned got_len = sizeof got;
            int fd = socket(a->v4.family, type, 0);
            if (fd < 0 || bind(fd, &bound, len) != 0 || getsockname(fd, &got, &got_len) != 0) {
                put(&p, err());
            } else {
                const unsigned char *x = v6 ? a->v6.addr : a->v4.addr;
                const unsigned char *y = v6 ? got.v6.addr : got.v4.addr;
                int same = got.v4.family == a->v4.family;
                for (int k = 0; same && k < (v6 ? 16 : 4); k++) same = x[k] == y[k];
                put(&p, same ? "ok" : "moved");
            }
            if (fd >= 0) close(fd);
        }
    }
    freeifaddrs(list);
    return text;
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
    case 'I': r = interface_binds(); break;
    case 'm': r = udp_send(w + 1, a, number(b)); break; // msg, mmsg, munspec
    case 'p': r = source_route(a[0] == '6'); break;
    case 'R': r = option(AF_INET, SOCK_DGRAM, 1, 15, "\1\0\0\0", 4); break; // SO_REUSEPORT
    case 'A': r = reuse_bind(a, number(b)); break;
    case 'F': r = unix_full(a); break;
    case 'M': r = unix_sendmsg(number(a)); break;
    case 'S': r = socks_race(a, number(b)); break;
    case 'D': r = moved(a, number(b)); break;
    case 'X': r = race(a, number(b), w[1] == 'o'); break; // X, Xo
    default: r = "unknown probe";
    }
    jstring s = NewStringUTF(env, r);
    Release(env, what, w);
    Release(env, first, a);
    Release(env, second, b);
    return s;
}
