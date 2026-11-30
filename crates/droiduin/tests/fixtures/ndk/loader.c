/* Loader fixture (ndk/mod.rs tests): built at test time with clang for
 * <host arch>-linux-android against an empty libc.so, so every libc call binds through
 * the shim. No headers: bionic's are not on the host. */
typedef unsigned long size_t;
extern int dep_value(void);
extern size_t strlen(const char *s);
extern int snprintf(char *out, size_t n, const char *fmt, ...);
extern int *__errno(void);
extern char __sF[];
extern int fprintf(void *f, const char *fmt, ...);
extern long sysconf(int name);
extern int setjmp(long *env);
extern void longjmp(long *env, int value);
extern int close(int fd);
extern long double strtold(const char *s, char **end);

static int ctor_ran;
__attribute__((constructor)) static void init(void) { ctor_ran = 2; }

/* Pointers in data: RELATIVE relocations, packed as RELR. */
static const char *const words[] = {"relr", "works"};

int t1_check(char *out, size_t n) {
#ifdef __aarch64__
    long env[32]; /* bionic arm64 jmp_buf */
#else
    long env[11]; /* bionic x86_64 jmp_buf */
#endif
    volatile int jumped = 0;
    if (setjmp(env) == 0) {
        jumped = 1;
        longjmp(env, 7);
    }
    close(-1);
    int err = *__errno(); /* EBADF */
    /* bionic LP64 long double is binary128; compare its bits, not values (no
     * compiler-rt here to convert it). */
    union { long double ld; unsigned long w[2]; } half = {.ld = strtold("2.5", 0)};
    fprintf(__sF + 2 * 152, "I/t1: hello through __sF[2]\n");
    return snprintf(out, n, "%d %d %s-%s %ld %d %d %lx", dep_value() + ctor_ran, err, words[0],
                    words[1], sysconf(0x27 /* _SC_PAGESIZE */), jumped, (int)strlen("abc"),
                    half.w[1]);
}
