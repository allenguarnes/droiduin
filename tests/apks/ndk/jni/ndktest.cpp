// Native half of the ndk test app. Built at test time with clang for
// x86_64-linux-android against stub system libraries and the APK's libc++_shared.so;
// no NDK headers, so the few declarations needed are spelled out here.
typedef unsigned long size_t;
typedef long pthread_t;
struct JNINativeInterface;
typedef const JNINativeInterface *JNIEnv;
typedef void *jobject, *jclass, *jstring, *jmethodID;
typedef int jint;
struct JNIInvokeInterface;
typedef const JNIInvokeInterface *JavaVM;
struct JNINativeMethod { const char *name, *signature; void *fn; };

// The JNI function tables, by index (JNI spec ch. 4/5).
struct JNINativeInterface { void *slot[300]; };
struct JNIInvokeInterface { void *slot[8]; };
template <typename F> F fn(JNIEnv *env, int i) { return (F)(*env)->slot[i]; }
static jclass FindClass(JNIEnv *e, const char *n) { return fn<jclass (*)(JNIEnv *, const char *)>(e, 6)(e, n); }
static jstring NewStringUTF(JNIEnv *e, const char *s) { return fn<jstring (*)(JNIEnv *, const char *)>(e, 167)(e, s); }
static const char *GetStringUTFChars(JNIEnv *e, jstring s) { return fn<const char *(*)(JNIEnv *, jstring, void *)>(e, 169)(e, s, 0); }
static void ReleaseStringUTFChars(JNIEnv *e, jstring s, const char *c) { fn<void (*)(JNIEnv *, jstring, const char *)>(e, 170)(e, s, c); }
static jint RegisterNatives(JNIEnv *e, jclass c, const JNINativeMethod *m, jint n) { return fn<jint (*)(JNIEnv *, jclass, const JNINativeMethod *, jint)>(e, 215)(e, c, m, n); }
static jint GetEnv(JavaVM *vm, void **env, jint v) { return ((jint (*)(JavaVM *, void **, jint))(*vm)->slot[6])(vm, env, v); }

extern "C" {
void *malloc(size_t);
void free(void *);
size_t strlen(const char *);
int snprintf(char *, size_t, const char *, ...);
int pthread_create(pthread_t *, const void *, void *(*)(void *), void *);
int pthread_join(pthread_t, void **);
int __android_log_print(int prio, const char *tag, const char *fmt, ...);
struct AAssetManager;
struct AAsset;
AAssetManager *AAssetManager_fromJava(JNIEnv *env, jobject assets);
AAsset *AAssetManager_open(AAssetManager *mgr, const char *name, int mode);
int AAsset_read(AAsset *a, void *buf, size_t n);
long AAsset_getLength(AAsset *a);
void AAsset_close(AAsset *a);
}

// std::string's ABI in libc++ (namespace __ndk1): 24 bytes; a short string keeps its size
// times two in the first byte and its characters from the second.
struct ndk_string { unsigned char bytes[24]; };
ndk_string to_string_int(int) __asm__("_ZNSt6__ndk19to_stringEi");
void string_dtor(ndk_string *) __asm__("_ZNSt6__ndk112basic_stringIcNS_11char_traitsIcEENS_9allocatorIcEEED1Ev");

static void *thread_main(void *arg) {
    *(int *)arg *= 3;
    return arg;
}

static int thrower(int x) {
    if (x > 0) throw x * 2;
    return x;
}

extern "C" jstring Java_com_example_ndk_MainActivity_hello(JNIEnv *env, jclass, jstring who) {
    const char *w = GetStringUTFChars(env, who);
    char buf[64];
    snprintf(buf, sizeof buf, "from native, %s", w);
    ReleaseStringUTFChars(env, who, w);
    return NewStringUTF(env, buf);
}

extern "C" jint Java_com_example_ndk_MainActivity_twice__I(JNIEnv *, jclass, jint x) { return 2 * x; }

extern "C" jint Java_com_example_ndk_MainActivity_twice__Ljava_lang_String_2(JNIEnv *env, jclass, jstring s) {
    const char *c = GetStringUTFChars(env, s);
    jint n = 2 * (jint)strlen(c);
    ReleaseStringUTFChars(env, s, c);
    return n;
}

static jint add(JNIEnv *, jobject, jint a, jint b) { return a + b; }

extern "C" jstring Java_com_example_ndk_MainActivity_libc(JNIEnv *env, jclass) {
    int *n = (int *)malloc(sizeof(int));
    *n = 14;
    pthread_t t;
    void *ret = 0;
    int created = pthread_create(&t, 0, thread_main, n);
    pthread_join(t, &ret);
    __android_log_print(4, "NdkNative", "thread said %d", *(int *)ret);
    int caught = 0;
    try {
        thrower(21);
    } catch (int v) {
        caught = v;
    } catch (...) {
        // Catching everything here needs no _Unwind_Resume, which NDK builds take from a
        // static libunwind this test does not have.
        caught = -1;
    }
    ndk_string s = to_string_int(12345);
    int len = s.bytes[0] / 2;
    char digits[24] = {0};
    for (int i = 0; i < len && i < 23; i++) digits[i] = (char)s.bytes[1 + i];
    string_dtor(&s);
    char buf[128];
    snprintf(buf, sizeof buf, "created=%d thread=%d caught=%d string=%s", created, *n, caught, digits);
    free(n);
    return NewStringUTF(env, buf);
}

extern "C" jstring Java_com_example_ndk_MainActivity_asset(JNIEnv *env, jclass, jobject assets, jstring name) {
    const char *nm = GetStringUTFChars(env, name);
    AAsset *a = AAssetManager_open(AAssetManager_fromJava(env, assets), nm, 0);
    ReleaseStringUTFChars(env, name, nm);
    if (!a) return NewStringUTF(env, "null");
    char buf[64] = {0};
    int got = AAsset_read(a, buf, sizeof buf - 1);
    long len = AAsset_getLength(a);
    AAsset_close(a);
    while (got > 0 && buf[got - 1] == '\n') buf[--got] = 0;
    char out[96];
    snprintf(out, sizeof out, "%s (%ld bytes)", buf, len);
    return NewStringUTF(env, out);
}

extern "C" jint JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env;
    if (GetEnv(vm, (void **)&env, 0x10006) != 0) return -1;
    jclass c = FindClass(env, "com/example/ndk/MainActivity");
    if (!c) return -1;
    static const JNINativeMethod methods[] = {{"add", "(II)I", (void *)add}};
    if (RegisterNatives(env, c, methods, 1) != 0) return -1;
    __android_log_print(3, "NdkNative", "JNI_OnLoad found %s", "MainActivity");
    return 0x10006;
}
