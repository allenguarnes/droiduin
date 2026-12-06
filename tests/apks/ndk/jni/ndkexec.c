// A bionic executable shipped as lib/x86_64/libndkexec.so, as apps ship helper programs
// they start with ProcessBuilder; run by `droiduin exec-native`. Without the NDK's
// crtbegin_dynamic.o, _start is spelled out as bionic's crtbegin.c has it: the initial
// stack block goes to __libc_init with main. It needs libexecdep.so, which the app ships as an
// asset and unzips at run time into a folder it names in LD_LIBRARY_PATH (as Seal does).
struct structors { void (**preinit)(void), (**init)(void), (**fini)(void); };
void __libc_init(void *raw_args, void (*onexit)(void), int (*main)(int, char **, char **),
                 const struct structors *s) __attribute__((noreturn));
int printf(const char *, ...);
char *getenv(const char *);
const char *execdep(void);
unsigned long getauxval(unsigned long type);
int strcmp(const char *, const char *);

static int initialized;
__attribute__((constructor)) static void init(void) { initialized = 1; }

int main(int argc, char **argv, char **envp) {
    const char *ld = getenv("LD_LIBRARY_PATH");
    // AT_EXECFN (31): the program as exec'd, as the kernel gives it on Android.
    const char *execfn = (const char *)getauxval(31);
    printf("exec argc %d %s %s init %d env %s dep %s ld %s execfn %s\n", argc, argv[1], argv[2],
           initialized, getenv("NDK_EXEC") ? getenv("NDK_EXEC") : "unset", execdep(),
           ld ? ld : "unset", execfn && !strcmp(execfn, argv[0]) ? "argv0" : execfn);
    return 7;
}

__attribute__((used)) static void start_main(void *raw_args) {
    static const struct structors s = {0, 0, 0};
    __libc_init(raw_args, 0, main, &s);
}

__asm__(".text\n.globl _start\n_start:\n  mov %rsp, %rdi\n  and $-16, %rsp\n  call start_main\n  hlt\n");
