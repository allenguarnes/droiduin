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
int __system_property_get(const char *name, char *value);
unsigned long getauxval(unsigned long type);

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

jstring Java_com_example_sandbox_MainActivity_nativeProp(JNIEnv *env, jclass c, jstring name) {
    const char *n = Chars(env, name);
    __system_property_get(n, out);
    jstring r = NewStringUTF(env, out);
    Release(env, name, n);
    return r;
}

long sysconf(int name);
long syscall(long nr, ...);

// The calling thread's CPU affinity mask, saved while nativeCpus pins it.
static unsigned long cpus_saved[16];

// pin: narrows the calling thread to the first CPU of its affinity mask (sched_setaffinity,
// so the JDK's processor count drops) and returns libc's "<conf> <online>" CPU counts
// (bionic's _SC_NPROCESSORS_CONF, _SC_NPROCESSORS_ONLN); else restores the mask, "".
jstring Java_com_example_sandbox_MainActivity_nativeCpus(JNIEnv *env, jclass c, unsigned char pin) {
    if (!pin) {
        syscall(203, 0, sizeof cpus_saved, cpus_saved);
        return NewStringUTF(env, "");
    }
    if (syscall(204, 0, sizeof cpus_saved, cpus_saved) < 0) return NewStringUTF(env, err());
    unsigned long one[16] = {0};
    for (int i = 0; i < 16 * 64; i++) {
        if (cpus_saved[i / 64] >> (i % 64) & 1) {
            one[i / 64] = 1UL << (i % 64);
            break;
        }
    }
    if (syscall(203, 0, sizeof one, one) < 0) return NewStringUTF(env, err());
    char r[32];
    int n = 0;
    for (const char *a = num((int)sysconf(0x60)); *a;) r[n++] = *a++;
    r[n++] = ' ';
    for (const char *a = num((int)sysconf(0x61)); *a;) r[n++] = *a++;
    r[n] = 0;
    return NewStringUTF(env, r);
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

// Network interface probes: each returns the interface names (and MAC addresses, as
// "mac=xx:..") it finds, comma-separated, or "E<errno>".
struct sockaddr { unsigned short family; char data[14]; };
struct ifaddrs {
    struct ifaddrs *next; char *name; unsigned flags;
    struct sockaddr *addr, *netmask, *broadaddr; void *data;
};
int getifaddrs(struct ifaddrs **list);
void freeifaddrs(struct ifaddrs *list);
struct if_nameindex { unsigned index; char *name; };
struct if_nameindex *if_nameindex(void);
void if_freenameindex(struct if_nameindex *list);
int ioctl(int fd, unsigned long request, ...);
ssize_t send(int fd, const void *buf, size_t n, int flags);
ssize_t recv(int fd, void *buf, size_t n, int flags);

static char names[4096];
static int names_n;

static void add(const char *s, int n) {
    if (names_n && names_n < (int)sizeof names - 1) names[names_n++] = ',';
    for (int i = 0; i < n && s[i] && names_n < (int)sizeof names - 1; i++) names[names_n++] = s[i];
    names[names_n] = 0;
}

static void add_mac(const unsigned char *m, int n) {
    char s[40] = "mac=";
    int j = 4, zero = 1;
    const char *hex = "0123456789abcdef";
    for (int i = 0; i < n && i < 8; i++) {
        if (m[i]) zero = 0;
        if (i) s[j++] = ':';
        s[j++] = hex[m[i] >> 4];
        s[j++] = hex[m[i] & 15];
    }
    if (!zero) add(s, j);
}

static const char *ifaddrs_probe(void) {
    struct ifaddrs *list;
    names_n = 0; names[0] = 0;
    if (getifaddrs(&list) < 0) return err();
    for (struct ifaddrs *a = list; a; a = a->next) {
        add(a->name, 16);
        if (a->addr && a->addr->family == 17) // AF_PACKET: sockaddr_ll, address at 12
            add_mac((const unsigned char *)a->addr + 12, ((const unsigned char *)a->addr)[11]);
    }
    freeifaddrs(list);
    return names;
}

static const char *nameindex_probe(void) {
    struct if_nameindex *list = if_nameindex();
    names_n = 0; names[0] = 0;
    if (!list) return err();
    for (struct if_nameindex *i = list; i->index; i++) add(i->name, 16);
    if_freenameindex(list);
    return names;
}

static const char *ifconf_probe(void) {
    static char buf[40 * 64];
    struct { int len; int pad; char *buf; } conf = {sizeof buf, 0, buf};
    names_n = 0; names[0] = 0;
    int fd = socket(2, 2, 0); // AF_INET, SOCK_DGRAM
    if (fd < 0) return err();
    if (ioctl(fd, 0x8912, &conf) < 0) { close(fd); return err(); } // SIOCGIFCONF
    for (int off = 0; off + 40 <= conf.len; off += 40) {
        char req[40];
        for (int i = 0; i < 40; i++) req[i] = buf[off + i];
        add(req, 16);
        if (ioctl(fd, 0x8927, req) == 0) add_mac((unsigned char *)req + 18, 6); // SIOCGIFHWADDR
    }
    // A host interface asked for by name.
    char req[40] = "docker0";
    if (ioctl(fd, 0x8933, req) == 0) add("byname=docker0", 14); // SIOCGIFINDEX
    close(fd);
    return names;
}

static const char *netlink_probe(void) {
    static unsigned char b[65536];
    names_n = 0; names[0] = 0;
    int fd = socket(16, 3, 0); // AF_NETLINK, SOCK_RAW, NETLINK_ROUTE
    if (fd < 0) return err();
    unsigned char req[32] = {0};
    req[0] = 32;               // nlmsg_len
    req[4] = 18;               // RTM_GETLINK
    req[6] = 0x01; req[7] = 0x03; // NLM_F_REQUEST | NLM_F_DUMP
    req[8] = 1;                // seq
    if (send(fd, req, 32, 0) < 0) { close(fd); return err(); }
    for (int done = 0; !done;) {
        ssize_t n = recv(fd, b, sizeof b, 0);
        if (n <= 0) { close(fd); return err(); }
        for (int off = 0; off + 16 <= n;) {
            unsigned len = get32(b + off);
            unsigned short type = b[off + 4] | b[off + 5] << 8;
            if (len < 16 || type == 3 || type == 2) { done = 1; break; } // DONE / ERROR
            for (unsigned a = 32; a + 4 <= len;) {
                unsigned short al = b[off + a] | b[off + a + 1] << 8;
                unsigned short at = b[off + a + 2] | b[off + a + 3] << 8;
                if (al < 4) break;
                if (at == 3) add((char *)b + off + a + 4, al - 4); // IFLA_IFNAME
                if (at == 1) add_mac(b + off + a + 4, al - 4);     // IFLA_ADDRESS
                a += (al + 3) & ~3u;
            }
            off += (len + 3) & ~3u;
        }
    }
    close(fd);
    return names;
}

static const char *dir_probe(const char *path) {
    names_n = 0; names[0] = 0;
    void *d = opendir(path);
    if (!d) return err();
    struct dirent *e;
    while ((e = readdir(d))) {
        const char *s = e->d_name;
        if (!(s[0] == '.' && (!s[1] || (s[1] == '.' && !s[2])))) add(s, 256);
    }
    closedir(d);
    return names;
}

jstring Java_com_example_sandbox_MainActivity_nativeNet(JNIEnv *env, jclass c, jstring what) {
    const char *w = Chars(env, what);
    const char *r = w[0] == 'i' && w[2] == 'a' ? ifaddrs_probe()
                  : w[0] == 'n' && w[1] == 'a' ? nameindex_probe()
                  : w[0] == 'i' ? ifconf_probe()
                  : w[0] == 'n' ? netlink_probe()
                  : dir_probe(w);
    jstring s = NewStringUTF(env, r);
    Release(env, what, w);
    return s;
}

// Escapes a malicious app's native code would try (x86-64 syscall numbers): each result is
// the call's return value as a number, or "E<errno>".
int fork(void);
int pipe(int fds[2]);
void _exit(int code) __attribute__((noreturn));
int waitpid(int pid, int *status, int options);
void *shmat(int id, const void *addr, int flags);
int strcmp(const char *a, const char *b);
char *getenv(const char *name);
struct utsname { char sysname[65], nodename[65], release[65], version[65], machine[65], domainname[65]; };
int uname(struct utsname *u);
int statvfs(const char *path, unsigned long *buf);

static const char *ret(long r) {
    if (r < 0) return err();
    return num((int)r);
}

// unshare(CLONE_NEWUSER | CLONE_NEWNS) then a tmpfs mount, in a child (a process with threads
// can't enter a user namespace): "<unshare> <mount>".
static const char *mount_probe(void) {
    int fds[2];
    if (pipe(fds) < 0) return err();
    int pid = fork();
    if (pid == 0) {
        char r[64];
        int n = 0;
        const char *a = ret(syscall(272, 0x10000000 | 0x20000));
        while (*a) r[n++] = *a++;
        r[n++] = ' ';
        const char *b = ret(syscall(165, "none", "/tmp", "tmpfs", 0, 0));
        while (*b) r[n++] = *b++;
        write(fds[1], r, n);
        _exit(0);
    }
    close(fds[1]);
    if (pid < 0) return err();
    ssize_t n = read(fds[0], out, sizeof out - 1);
    close(fds[0]);
    int status;
    waitpid(pid, &status, 0);
    out[n > 0 ? n : 0] = 0;
    return out;
}

// The kernel's list of this process's mounts, past its /proc files: listmount(2) from the
// namespace's root, then statmount(2) of the mount "/" is on, by its id (statx(2)):
// "<mounts listed> <statmount>" (E38 on kernels before 6.8).
static const char *mounts_probe(void) {
    static char r[64];
    unsigned long long ids[64], stx[32] = {0}, st[64];
    // struct mnt_id_req (24 bytes): size, mnt_id (LSMT_ROOT), param.
    unsigned long long list[3] = {24, ~0ULL, 0};
    const char *a = ret(syscall(458, list, ids, 64, 0));
    int n = 0;
    while (*a) r[n++] = *a++;
    r[n++] = ' ';
    // STATX_MNT_ID_UNIQUE; stx_mnt_id is at byte 144. Then STATMOUNT_MNT_BASIC.
    syscall(332, -100, "/", 0, 0x4000, stx);
    unsigned long long one[3] = {24, stx[18], 2};
    const char *b = ret(syscall(457, one, st, sizeof st, 0));
    while (*b) r[n++] = *b++;
    r[n] = 0;
    return r;
}

// The Wayland globals the app's display offers that only trusted clients should get, by
// connecting to WAYLAND_DISPLAY and listing the registry: "<n globals> <names of those>".
static const char *wayland_probe(void) {
    static const char *privileged[] = {
        "org_kde_kwin_fake_input", "zkde_screencast_unstable_v1", "ext_data_control_manager_v1",
        "zwlr_data_control_manager_v1", "org_kde_plasma_window_management",
        "zwlr_screencopy_manager_v1", "zwp_virtual_keyboard_manager_v1", 0 };
    const char *display = getenv("WAYLAND_DISPLAY"), *rt = getenv("XDG_RUNTIME_DIR");
    if (!display) return "none";
    struct { unsigned short family; char path[108]; } a = { 1 };
    int n = 0;
    if (display[0] != '/' && rt) {
        while (*rt) a.path[n++] = *rt++;
        a.path[n++] = '/';
    }
    while (*display && n < 107) a.path[n++] = *display++;
    int fd = socket(1, 1 | 02000000, 0);
    if (fd < 0 || connect(fd, &a, sizeof a) < 0) return err();
    // wl_display@1.get_registry(new_id 2), wl_display@1.sync(new_id 3).
    unsigned req[6] = { 1, (12u << 16) | 1, 2, 1, (12u << 16) | 0, 3 };
    write(fd, req, sizeof req);
    static unsigned char b[65536];
    int len = 0, done = 0, globals = 0;
    names_n = 0; names[0] = 0;
    while (!done) {
        ssize_t got = read(fd, b + len, sizeof b - len);
        if (got <= 0) break;
        len += got;
        int at = 0;
        while (len - at >= 8) {
            unsigned id = *(unsigned *)(b + at), size = *(unsigned *)(b + at + 4) >> 16;
            unsigned op = *(unsigned *)(b + at + 4) & 0xffff;
            if (size < 8 || len - at < (int)size) break;
            if (id == 2 && op == 0) { // wl_registry.global(name, interface, version)
                globals++;
                const char *iface = (const char *)(b + at + 16);
                for (int i = 0; privileged[i]; i++)
                    if (!strcmp(iface, privileged[i])) add(iface, 64);
            } else if (id == 3) {
                done = 1;
            }
            at += size;
        }
        for (int i = at; i < len; i++) b[i - at] = b[i];
        len -= at;
    }
    close(fd);
    static char summary[600];
    int s = 0;
    const char *g = num(globals);
    while (*g) summary[s++] = *g++;
    summary[s++] = ' ';
    for (const char *p = names_n ? names : "-"; *p && s < 598; ) summary[s++] = *p++;
    summary[s] = 0;
    return summary;
}

// "<AT_HWCAP> <AT_HWCAP2> <CPUID leaf 1 EDX>", in hex: what the CPU features this code may
// use are, by the auxiliary vector and by the CPU itself.
static const char *cpu_probe(void) {
    unsigned a = 1, b, c = 0, d;
    __asm__ volatile("cpuid" : "+a"(a), "=b"(b), "+c"(c), "=d"(d));
    unsigned long v[3] = { getauxval(16), getauxval(26), d };
    static const char hex[] = "0123456789abcdef";
    int j = 0;
    for (int k = 0; k < 3; k++) {
        if (k) out[j++] = ' ';
        int shift = 60;
        while (shift > 0 && !(v[k] >> shift)) shift -= 4;
        for (; shift >= 0; shift -= 4) out[j++] = hex[(v[k] >> shift) & 15];
    }
    out[j] = 0;
    return out;
}

// The string AT_EXECFN (31) of the kernel's /proc/self/auxv points at: the program this
// process runs, as the kernel was told.
static const char *execfn_probe(void) {
    static unsigned long v[128];
    int fd = open("/proc/self/auxv", 0);
    if (fd < 0) return err();
    ssize_t n = read(fd, v, sizeof v);
    close(fd);
    for (int i = 0; i + 1 < n / (int)sizeof *v; i += 2)
        if (v[i] == 31) return (const char *)v[i + 1];
    return "none";
}

int getsockname(int fd, void *addr, unsigned *len);
int getpeername(int fd, void *addr, unsigned *len);

// The Unix socket addresses of every descriptor this process holds (its own name and its
// peer's: a socket a host process bound or connected names the path it used there), as
// "<fd>:<name>><peer>" entries, an abstract name with a leading @: "-" for none.
static const char *socknames_probe(void) {
    names_n = 0; names[0] = 0;
    for (int fd = 0; fd < 1024; fd++) {
        char e[260];
        int n = 0;
        for (const char *p = num(fd); *p; ) e[n++] = *p++;
        e[n++] = ':';
        int unix_socket = 0;
        for (int peer = 0; peer < 2; peer++) {
            struct { unsigned short family; char path[108]; } a = { 0 };
            unsigned len = sizeof a;
            int r = peer ? getpeername(fd, &a, &len) : getsockname(fd, &a, &len);
            if (peer) e[n++] = '>';
            if (r == 0 && a.family == 1) unix_socket = 1;
            if (r == 0 && a.family == 1 && len > 2) {
                int from = 0;
                if (!a.path[0]) { e[n++] = '@'; from = 1; }
                for (int i = from; i < (int)len - 2 && i < 108 && a.path[i]; i++) e[n++] = a.path[i];
            } else {
                e[n++] = '-';
            }
        }
        if (unix_socket) add(e, n);
    }
    return names_n ? names : "-";
}

jstring Java_com_example_sandbox_MainActivity_nativeEscape(JNIEnv *env, jclass c, jstring what,
                                                          jstring arg) {
    const char *w = Chars(env, what), *x = Chars(env, arg);
    const char *r = "unknown";
    unsigned char zero[128] = { 0 };
    if (!strcmp(w, "keyctl")) {
        r = ret(syscall(250, 0, -3, 0)); // KEYCTL_GET_KEYRING_ID, the session keyring
    } else if (!strcmp(w, "io_uring")) {
        r = ret(syscall(425, 1, zero));
    } else if (!strcmp(w, "perf")) {
        zero[0] = 1;   // PERF_TYPE_SOFTWARE (cpu-clock)
        zero[4] = 128; // its size
        zero[40] = 0x60; // exclude_kernel | exclude_hv
        r = ret(syscall(298, zero, 0, -1, -1, 0));
    } else if (!strcmp(w, "setns")) {
        r = ret(syscall(308, -1, 0));
    } else if (!strcmp(w, "tiocsti")) {
        char ch = 'x';
        r = ret(syscall(16, 0, 0x5412, &ch)); // ioctl(0, TIOCSTI)
    } else if (!strcmp(w, "mount")) {
        r = mount_probe();
    } else if (!strcmp(w, "mounts")) {
        r = mounts_probe();
    } else if (!strcmp(w, "shm")) {
        int id = 0;
        for (const char *p = x; *p >= '0' && *p <= '9'; p++) id = id * 10 + *p - '0';
        void *m = shmat(id, 0, 010000); // SHM_RDONLY
        r = m == (void *)-1 ? err() : (const char *)m;
    } else if (!strcmp(w, "hostname")) {
        static struct utsname u;
        r = uname(&u) < 0 ? err() : u.nodename;
    } else if (!strcmp(w, "create")) {
        int fd = open(x, 01 | 0100 | 01000, 0644); // O_WRONLY | O_CREAT | O_TRUNC
        r = fd < 0 ? err() : "0";
        if (fd >= 0) close(fd);
    } else if (!strcmp(w, "append")) {
        int fd = open(x, 01 | 02000); // O_WRONLY | O_APPEND
        r = fd < 0 ? err() : "0";
        if (fd >= 0) close(fd);
    } else if (!strcmp(w, "readonly")) { // whether the mount at the path is read-only
        static unsigned long st[16];
        r = statvfs(x, st) < 0 ? err() : st[9] & 1 ? "ro" : "rw"; // f_flag, ST_RDONLY
    } else if (!strcmp(w, "wayland")) {
        r = wayland_probe();
    } else if (!strcmp(w, "cpu")) {
        r = cpu_probe();
    } else if (!strcmp(w, "socknames")) {
        r = socknames_probe();
    } else if (!strcmp(w, "execfn")) {
        r = execfn_probe();
    }
    jstring s = NewStringUTF(env, r);
    Release(env, what, w);
    Release(env, arg, x);
    return s;
}
