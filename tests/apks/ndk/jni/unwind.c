// A library that imports bionic libc's unwinder (_Unwind_*) instead of carrying its own, as
// Rust's Android libraries do (Tasks.org's libetebase_jni.so): a backtrace through three of
// its frames, which needs their FDEs, and an exception raised with no handler, then deleted.
#define NULL ((void *)0)
typedef unsigned long size_t;
typedef unsigned long uint64_t;
typedef void *jclass, *jstring;
typedef const struct { void *slot[300]; } *JNIEnv;

int snprintf(char *, size_t, const char *, ...);
int strcmp(const char *, const char *);
char *strcat(char *, const char *);

typedef struct {
    const char *dli_fname;
    void *dli_fbase;
    const char *dli_sname;
    void *dli_saddr;
} Dl_info;
int dladdr(const void *, Dl_info *);

struct _Unwind_Context;
struct _Unwind_Exception {
    uint64_t exception_class;
    void (*exception_cleanup)(int, struct _Unwind_Exception *);
    uint64_t private_1, private_2;
} __attribute__((aligned(16)));
typedef int (*_Unwind_Trace_Fn)(struct _Unwind_Context *, void *);
int _Unwind_Backtrace(_Unwind_Trace_Fn, void *);
unsigned long _Unwind_GetIP(struct _Unwind_Context *);
int _Unwind_RaiseException(struct _Unwind_Exception *);
void _Unwind_DeleteException(struct _Unwind_Exception *);

static jstring NewStringUTF(JNIEnv *env, const char *s) {
    return ((jstring(*)(JNIEnv *, const char *))(*env)->slot[167])(env, s);
}

struct trace {
    char names[160];
    int frames;
};

// Names the frames of this library's exported functions.
static int frame(struct _Unwind_Context *ctx, void *arg) {
    struct trace *t = arg;
    Dl_info info;
    // The return address is just past the call, inside its caller.
    if (++t->frames < 16 && dladdr((void *)(_Unwind_GetIP(ctx) - 1), &info) && info.dli_sname &&
        (strcmp(info.dli_sname, "level1") == 0 || strcmp(info.dli_sname, "level2") == 0 ||
         strcmp(info.dli_sname, "level3") == 0)) {
        strcat(t->names, " ");
        strcat(t->names, info.dli_sname);
    }
    return 0; // _URC_NO_REASON
}

volatile int sink;

__attribute__((visibility("default"), noinline)) void level3(struct trace *t) {
    _Unwind_Backtrace(frame, t);
    sink++;
}

__attribute__((visibility("default"), noinline)) void level2(struct trace *t) {
    level3(t);
    sink++;
}

__attribute__((visibility("default"), noinline)) void level1(struct trace *t) {
    level2(t);
    sink++;
}

static int cleaned = -1;

static void cleanup(int reason, struct _Unwind_Exception *e) {
    (void)e;
    cleaned = reason;
}

__attribute__((visibility("default"))) jstring Java_com_example_ndk_MainActivity_unwind(JNIEnv *env, jclass cls) {
    (void)cls;
    struct trace t = {{0}, 0};
    level1(&t);
    // No frame handles it: the search phase ends at the stack's end (_URC_END_OF_STACK, 5).
    static struct _Unwind_Exception e;
    e.exception_class = 0x44524f4944554e00ULL; // "DROIDUN\0"
    e.exception_cleanup = cleanup;
    int raised = _Unwind_RaiseException(&e);
    // Deleting it calls its cleanup with _URC_FOREIGN_EXCEPTION_CAUGHT (1).
    _Unwind_DeleteException(&e);
    char out[200];
    snprintf(out, sizeof out, "backtrace%s raise %d cleanup %d", t.names, raised, cleaned);
    return NewStringUTF(env, out);
}
