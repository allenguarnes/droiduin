// A stand-in for a Go runtime's cgo glue (gomobile's libgojni.so): it exports x_cgo_init, so
// the runtime binds its imports as a Go library's, and goTls does what Go's inittls
// (runtime/cgo/gcc_android.c) does before Android 10: a pthread key's value found by scanning
// the words from the thread pointer, which Go then uses as the goroutine's slot on every
// thread. Other libraries hold many keys by then (an app's GPU drivers: Feeder's Go runtime got
// key 66), so the test takes 40 first.
#define NULL ((void *)0)
typedef unsigned long size_t;
typedef long pthread_t;
typedef int pthread_key_t;
typedef void *jclass, *jstring;
typedef const struct { void *slot[300]; } *JNIEnv;

int snprintf(char *, size_t, const char *, ...);
int pthread_create(pthread_t *, const void *, void *(*)(void *), void *);
int pthread_join(pthread_t, void **);
int pthread_key_create(pthread_key_t *, void (*)(void *));
int pthread_key_delete(pthread_key_t);
int pthread_setspecific(pthread_key_t, const void *);

static jstring NewStringUTF(JNIEnv *env, const char *s) {
    return ((jstring(*)(JNIEnv *, const char *))(*env)->slot[167])(env, s);
}

#define MAGIC1 ((void *)0x23581321345589ULL)
#define MAGIC2 ((void *)0x1235813213455ULL)
#define FILLERS 40

void x_cgo_init(void) {}

static void **thread_pointer(void) {
    void **tp;
    __asm__("mov %%fs:0, %0" : "=r"(tp));
    return tp;
}

static void noop(void *v) { (void)v; }

// The word Go would use, or -1 (inittls's fatal "could not find pthread key").
static int find_slot(pthread_key_t k) {
    void **base = thread_pointer();
    pthread_setspecific(k, MAGIC1);
    for (int i = 0; i < 384; i++) {
        if (base[i] == MAGIC1) {
            pthread_setspecific(k, NULL);
            return i;
        }
    }
    return -1;
}

static int slot;
static pthread_key_t key;

// Another thread: its slot starts empty, and the key's value there is in the same word.
static void *other(void *arg) {
    void **base = thread_pointer();
    int empty = base[slot] == NULL;
    pthread_setspecific(key, MAGIC2);
    *(int *)arg = empty && base[slot] == MAGIC2;
    pthread_setspecific(key, NULL);
    return NULL;
}

__attribute__((visibility("default"))) jstring Java_com_example_ndk_MainActivity_goTls(JNIEnv *env, jclass cls) {
    (void)cls;
    pthread_key_t fill[FILLERS];
    int made = 0;
    while (made < FILLERS && pthread_key_create(&fill[made], noop) == 0) {
        made++;
    }
    char out[64];
    if (pthread_key_create(&key, NULL) != 0) {
        snprintf(out, sizeof out, "create failed");
    } else {
        slot = find_slot(key);
        int thread = 0;
        pthread_t t;
        if (slot >= 0 && pthread_create(&t, NULL, other, &thread) == 0) {
            pthread_join(t, NULL);
        }
        snprintf(out, sizeof out, "found %d thread %d", slot >= 0, thread);
        pthread_key_delete(key);
    }
    for (int i = 0; i < made; i++) {
        pthread_key_delete(fill[i]);
    }
    return NewStringUTF(env, out);
}
