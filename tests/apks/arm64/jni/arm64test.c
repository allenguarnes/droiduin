// The arm64-only JNI library of the arm64 test app: pure computation, the JNI calls a small
// library makes, libc through the bridge's proxy, a thread attaching to the VM, signal
// handlers next to the JVM's, and the system libraries (liblog, libandroid, EGL, GLES) through
// their proxies to Droiduin's NDK shim. NDK declarations are written out here: the bridge's
// arm64 sysroot has bionic's headers only.
#include <errno.h>
#include <jni.h>
#include <pthread.h>
#include <setjmp.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

static JavaVM* g_vm;

// <android/log.h>, <sys/system_properties.h>, <android/asset_manager*.h>, <android/looper.h>
int __android_log_print(int prio, const char* tag, const char* fmt, ...);
int __system_property_get(const char* name, char* value);
const void* __system_property_find(const char* name);
typedef struct AAssetManager AAssetManager;
typedef struct AAsset AAsset;
AAssetManager* AAssetManager_fromJava(JNIEnv* env, jobject assets);
AAsset* AAssetManager_open(AAssetManager* mgr, const char* name, int mode);
int AAsset_read(AAsset* a, void* buf, size_t n);
off_t AAsset_getLength(AAsset* a);
void AAsset_close(AAsset* a);
typedef struct ALooper ALooper;
typedef int (*ALooper_callbackFunc)(int fd, int events, void* data);
ALooper* ALooper_prepare(int opts);
int ALooper_addFd(ALooper* l, int fd, int ident, int events, ALooper_callbackFunc cb, void* data);
int ALooper_pollOnce(int timeout, int* fd, int* events, void** data);
// <EGL/egl.h>, <GLES2/gl2.h>
void* eglGetDisplay(void* native);
unsigned eglInitialize(void* dpy, int* major, int* minor);
unsigned eglChooseConfig(void* dpy, const int* attrs, void** configs, int size, int* n);
void* eglCreateContext(void* dpy, void* config, void* share, const int* attrs);
unsigned eglMakeCurrent(void* dpy, void* draw, void* read, void* ctx);
unsigned eglDestroyContext(void* dpy, void* ctx);
int eglGetError(void);
void glGenRenderbuffers(int n, unsigned* rb);
void glBindRenderbuffer(unsigned target, unsigned rb);
void glRenderbufferStorage(unsigned target, unsigned format, int w, int h);
void glGenFramebuffers(int n, unsigned* fb);
void glBindFramebuffer(unsigned target, unsigned fb);
void glFramebufferRenderbuffer(unsigned target, unsigned attachment, unsigned rbtarget, unsigned rb);
void glClearColor(float r, float g, float b, float a);
void glClear(unsigned mask);
void glReadPixels(int x, int y, int w, int h, unsigned format, unsigned type, void* pixels);
void glDeleteFramebuffers(int n, const unsigned* fb);
void glDeleteRenderbuffers(int n, const unsigned* rb);

JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_add(JNIEnv* env, jclass c, jint a, jint b) {
  return a + b;
}

JNIEXPORT jstring JNICALL Java_com_example_arm64_MainActivity_describe(JNIEnv* env, jclass c, jstring who) {
  const char* w = (*env)->GetStringUTFChars(env, who, NULL);
  char text[96];
#if defined(__aarch64__)
  const char* arch = "aarch64";
#else
  const char* arch = "other";
#endif
  snprintf(text, sizeof text, "%s code greets %s (%zu)", arch, w, strlen(w));
  (*env)->ReleaseStringUTFChars(env, who, w);
  return (*env)->NewStringUTF(env, text);
}

JNIEXPORT jlong JNICALL Java_com_example_arm64_MainActivity_checksum(JNIEnv* env, jclass c, jbyteArray data) {
  jsize n = (*env)->GetArrayLength(env, data);
  jbyte* p = (*env)->GetByteArrayElements(env, data, NULL);
  unsigned long long h = 1469598103934665603ull;  // FNV-1a
  for (jsize i = 0; i < n; i++) h = (h ^ (unsigned char)p[i]) * 1099511628211ull;
  (*env)->ReleaseByteArrayElements(env, data, p, JNI_ABORT);
  return (jlong)(h >> 16);
}

JNIEXPORT jdouble JNICALL Java_com_example_arm64_MainActivity_scale(JNIEnv* env, jobject self, jdoubleArray values, jfloat by) {
  jsize n = (*env)->GetArrayLength(env, values);
  double v[8], sum = 0;
  (*env)->GetDoubleArrayRegion(env, values, 0, n > 8 ? 8 : n, v);
  for (jsize i = 0; i < n && i < 8; i++) sum += v[i] * by;
  return sum;
}

JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_callback(JNIEnv* env, jclass c, jint x) {
  jmethodID twice = (*env)->GetStaticMethodID(env, c, "twice", "(I)I");
  return (*env)->CallStaticIntMethod(env, c, twice, x);
}

static jlong registered(JNIEnv* env, jclass c, jlong a, jint b) { return a + b; }

static void* attach(void* result) {
  JNIEnv* env;
  if ((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) != JNI_OK) return NULL;
  jclass string = (*env)->FindClass(env, "java/lang/String");
  *(int*)result = string != NULL ? 42 : -1;
  (*g_vm)->DetachCurrentThread(g_vm);
  return NULL;
}

JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_fromThread(JNIEnv* env, jclass c) {
  pthread_t t;
  int result = 0;
  if (pthread_create(&t, NULL, attach, &result) != 0) return -2;
  pthread_join(t, NULL);
  return result;
}

// ---- calls of methods the JVM can't name: while it exits, and of no method

static jclass g_class;
static jmethodID g_twice;
static _Atomic int g_calling;

static void* call_forever(void* unused) {
  JNIEnv* env;
  if ((*g_vm)->AttachCurrentThreadAsDaemon(g_vm, &env, NULL) != JNI_OK) return NULL;
  for (int first = 1;; first = 0) {
    if ((*env)->CallStaticIntMethod(env, g_class, g_twice, 21) != 42) _exit(3);
    if (first) g_calling++;
  }
}

// Starts n daemon threads calling twice() until the process ends; returns once all of them do.
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_callForever(JNIEnv* env, jclass c, jint n) {
  g_class = (*env)->NewGlobalRef(env, c);
  g_twice = (*env)->GetStaticMethodID(env, c, "twice", "(I)I");
  for (int i = 0; i < n; i++) {
    pthread_t t;
    if (pthread_create(&t, NULL, call_forever, NULL) != 0) return -1;
    pthread_detach(t);
  }
  while (g_calling < n) usleep(1000);
  return n;
}

// Calls the method of a failed lookup, its NoSuchMethodError uncleared (ART aborts).
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_callMissing(JNIEnv* env, jclass c) {
  jmethodID missing = (*env)->GetStaticMethodID(env, c, "missing", "(I)I");
  return (*env)->CallStaticIntMethod(env, c, missing, 21);
}

// ---- signals: the guest's handlers next to the JVM's

static sigjmp_buf g_jump;
static volatile int g_faults;

static void on_segv(int sig, siginfo_t* info, void* uc) {
  g_faults++;
  siglongjmp(g_jump, 1);
}

// Installs on_segv for SIGSEGV: 1 when the action it replaces is the default one (the guest
// never sees the JVM's or the runtime's handlers).
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_segvInstall(JNIEnv* env, jclass c) {
  struct sigaction sa, old;
  memset(&sa, 0, sizeof sa);
  sa.sa_sigaction = on_segv;
  sa.sa_flags = SA_SIGINFO;
  sigemptyset(&sa.sa_mask);
  if (sigaction(SIGSEGV, &sa, &old) != 0) return -1;
  return old.sa_handler == SIG_DFL;
}

// Faults on a PROT_NONE page and recovers in on_segv: the faults the handler saw.
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_segvRecover(JNIEnv* env, jclass c) {
  volatile int* page = mmap(NULL, 4096, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  if (page == MAP_FAILED) return -1;
  int before = g_faults;
  if (sigsetjmp(g_jump, 1) == 0) {
    *page = 1;
    munmap((void*)page, 4096);
    return -2;  // no fault
  }
  munmap((void*)page, 4096);
  return g_faults - before;
}

// A trap hook, as Meta's apps hook libc: a call through a pointer to memory that is readable but
// not executable faults, and the hook's SIGSEGV handler sends it on to the hook by setting the pc.
static volatile uintptr_t g_trap;

static int hooked(int x) { return x + 1; }

static void on_trap(int sig, siginfo_t* info, void* uc) {
  mcontext_t* m = &((ucontext_t*)uc)->uc_mcontext;
  if ((uintptr_t)info->si_addr == g_trap && m->pc == g_trap) m->pc = (uintptr_t)hooked;
}

// Calls 42 through a trap (on_trap in place of on_segv meanwhile): what the hook returns, 43.
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_segvTrap(JNIEnv* env, jclass c) {
  void* page = mmap(NULL, 4096, PROT_READ, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  if (page == MAP_FAILED) return -1;
  struct sigaction sa, old;
  memset(&sa, 0, sizeof sa);
  sa.sa_sigaction = on_trap;
  sa.sa_flags = SA_SIGINFO | SA_NODEFER;
  sigemptyset(&sa.sa_mask);
  if (sigaction(SIGSEGV, &sa, &old) != 0) return -2;
  g_trap = (uintptr_t)page + 16;
  int (*volatile fn)(int) = (int (*)(int))g_trap;
  int r = fn(42);
  sigaction(SIGSEGV, &old, NULL);
  munmap(page, 4096);
  return r;
}

// The same hook with an illegal-instruction trap, as Meta's apps hook libc's sigaction: the
// hooked function starts with a word no CPU apps run on defines (0xf4ccffcc: op0 = 0b111 in the
// branch group, unallocated before Armv9.6), and its SIGILL handler sends the call on to the hook.
static volatile uintptr_t g_ill;

static void on_ill(int sig, siginfo_t* info, void* uc) {
  mcontext_t* m = &((ucontext_t*)uc)->uc_mcontext;
  if (info->si_code == ILL_ILLOPC && (uintptr_t)info->si_addr == g_ill && m->pc == g_ill)
    m->pc = (uintptr_t)hooked;
}

// Calls 42 through an illegal-instruction trap: what the hook returns, 43 (42 when the word ran
// as an instruction, -3 when its SIGILL did not name it).
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_illTrap(JNIEnv* env, jclass c) {
  uint32_t* code = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  if (code == MAP_FAILED) return -1;
  code[0] = 0xf4ccffcc;
  code[1] = 0xd65f03c0;  // ret
  if (mprotect(code, 4096, PROT_READ | PROT_EXEC) != 0) return -1;
  __builtin___clear_cache((char*)code, (char*)(code + 2));
  struct sigaction sa, old;
  memset(&sa, 0, sizeof sa);
  sa.sa_sigaction = on_ill;
  sa.sa_flags = SA_SIGINFO | SA_NODEFER;
  sigemptyset(&sa.sa_mask);
  if (sigaction(SIGILL, &sa, &old) != 0) return -2;
  g_ill = (uintptr_t)code;
  int (*volatile fn)(int) = (int (*)(int))g_ill;
  int r = fn(42);
  sigaction(SIGILL, &old, NULL);
  munmap(code, 4096);
  return r;
}

// Puts SIGSEGV back to the default action: 1 when the action it replaces is on_segv.
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_segvRestore(JNIEnv* env, jclass c) {
  struct sigaction sa, old;
  memset(&sa, 0, sizeof sa);
  sa.sa_handler = SIG_DFL;
  if (sigaction(SIGSEGV, &sa, &old) != 0) return -1;
  return old.sa_sigaction == on_segv;
}

// With every signal blocked (as Hermes' and absl's thread setup do), calls the Java method
// probe(i) n times (its null checks fault into the JVM once compiled): what the calls return,
// summed, or -1 when SIGSEGV could be blocked.
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_probeBlocked(JNIEnv* env, jclass c, jint n) {
  sigset_t all, old, now;
  sigfillset(&all);
  pthread_sigmask(SIG_BLOCK, &all, &old);
  pthread_sigmask(SIG_BLOCK, NULL, &now);
  int blocked = sigismember(&now, SIGSEGV) || !sigismember(&now, SIGUSR1);
  jmethodID probe = (*env)->GetStaticMethodID(env, c, "probe", "(I)I");
  jint sum = 0;
  for (jint i = 0; i < n; i++) sum += (*env)->CallStaticIntMethod(env, c, probe, i);
  pthread_sigmask(SIG_SETMASK, &old, NULL);
  return blocked ? -1 : sum;
}

static volatile int g_usr1, g_pipe;

static void on_usr1(int sig) { g_usr1++; }

static void on_pipe(int sig) { g_pipe++; }

// A SIGUSR1 handler run by raise: the times it ran.
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_usr1(JNIEnv* env, jclass c) {
  if (signal(SIGUSR1, on_usr1) == SIG_ERR) return -1;
  raise(SIGUSR1);
  raise(SIGUSR1);
  signal(SIGUSR1, SIG_DFL);
  return g_usr1;
}

// A SIGPIPE handler run by a write to a pipe nobody reads: 1 when it ran once, the write
// failed with EPIPE and the action it replaced was not a host handler (default or ignore).
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_pipe(JNIEnv* env, jclass c) {
  struct sigaction sa, old;
  memset(&sa, 0, sizeof sa);
  sa.sa_handler = on_pipe;
  if (sigaction(SIGPIPE, &sa, &old) != 0) return -1;
  int fds[2];
  if (pipe(fds) != 0) return -2;
  close(fds[0]);
  char b = 0;
  ssize_t w = write(fds[1], &b, 1);
  int e = errno;
  close(fds[1]);
  sigaction(SIGPIPE, &old, NULL);
  return g_pipe == 1 && w == -1 && e == EPIPE &&
         (old.sa_handler == SIG_DFL || old.sa_handler == SIG_IGN);
}

// ---- the system libraries, through their proxies to Droiduin's NDK shim

// A message through the guest liblog (its logger is Droiduin's): what __android_log_print returns.
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_logGuest(JNIEnv* env, jclass c) {
  return __android_log_print(4 /* INFO */, "Arm64Guest", "guest says %s %d", "hello", 42);
}

// ro.product.cpu.abi and abilist as native code reads them (the libc proxy asks Droiduin).
JNIEXPORT jstring JNICALL Java_com_example_arm64_MainActivity_guestAbis(JNIEnv* env, jclass c) {
  char abi[92], list[92], text[200];
  __system_property_get("ro.product.cpu.abi", abi);
  __system_property_get("ro.product.cpu.abilist", list);
  snprintf(text, sizeof text, "%s %s", abi, list);
  return (*env)->NewStringUTF(env, text);
}

// 1 when prop_info reads as bionic lays it out (u32 serial, char value[92], name), as libraries
// that call only __system_property_find read it: an odd serial would make them wait forever.
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_rawProperty(JNIEnv* env, jclass c) {
  const char* name = "ro.build.version.release";
  char value[92];
  unsigned length = (unsigned)__system_property_get(name, value);
  const char* pi = __system_property_find(name);
  return pi != NULL && length > 0 && *(const unsigned*)pi == length << 24 && strcmp(pi + 4, value) == 0 &&
         strcmp(pi + 96, name) == 0;
}

// The text of an asset and its length, read with libandroid's AAssetManager.
JNIEXPORT jstring JNICALL Java_com_example_arm64_MainActivity_asset(JNIEnv* env, jclass c, jobject assets) {
  AAsset* a = AAssetManager_open(AAssetManager_fromJava(env, assets), "greeting.txt", 0);
  if (a == NULL) return (*env)->NewStringUTF(env, "no asset");
  char buf[64] = {0}, text[96];
  int got = AAsset_read(a, buf, sizeof buf - 1);
  long len = (long)AAsset_getLength(a);
  AAsset_close(a);
  while (got > 0 && buf[got - 1] == '\n') buf[--got] = 0;
  snprintf(text, sizeof text, "%s %ld", buf, len);
  return (*env)->NewStringUTF(env, text);
}

static int on_readable(int fd, int events, void* data) {
  char b[2];
  ssize_t n = read(fd, b, sizeof b);
  for (ssize_t i = 0; i < n; i++) *(int*)data += b[i];
  return 0;  // unregister
}

static void* loop(void* result) {
  int fds[2];
  if (pipe(fds) != 0) return NULL;
  ALooper* l = ALooper_prepare(0);
  ALooper_addFd(l, fds[0], -2 /* ALOOPER_POLL_CALLBACK */, 1 /* INPUT */, on_readable, result);
  char b = 21;
  write(fds[1], &b, 1);
  write(fds[1], &b, 1);
  // The callback (a guest function the host looper calls) runs inside pollOnce.
  int polled = ALooper_pollOnce(1000, NULL, NULL, NULL);
  close(fds[0]);
  close(fds[1]);
  if (polled != -2) *(int*)result = polled - 100;
  return NULL;
}

// An ALooper on a thread of the library's: what its fd callback read (42).
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_looper(JNIEnv* env, jclass c) {
  pthread_t t;
  int result = 0;
  if (pthread_create(&t, NULL, loop, &result) != 0) return -1;
  pthread_join(t, NULL);
  return result;
}

// A GLES 2 context without a surface: a renderbuffer cleared and read back, as 0xRRGGBBAA.
JNIEXPORT jstring JNICALL Java_com_example_arm64_MainActivity_gles(JNIEnv* env, jclass c) {
  void* dpy = eglGetDisplay(0);
  int major = 0, minor = 0, n = 0;
  void* config;
  const int cfg[] = {0x3040 /* RENDERABLE_TYPE */, 4 /* ES2 */, 0x3033 /* SURFACE_TYPE */, 0, 0x3038};
  const int ca[] = {0x3098 /* CONTEXT_CLIENT_VERSION */, 2, 0x3038};
  char text[64];
  if (!eglInitialize(dpy, &major, &minor) || !eglChooseConfig(dpy, cfg, &config, 1, &n) || n < 1) {
    snprintf(text, sizeof text, "no config 0x%x", eglGetError());
    return (*env)->NewStringUTF(env, text);
  }
  void* ctx = eglCreateContext(dpy, config, 0, ca);
  if (!ctx || !eglMakeCurrent(dpy, 0, 0, ctx)) {
    snprintf(text, sizeof text, "no context 0x%x", eglGetError());
    return (*env)->NewStringUTF(env, text);
  }
  unsigned rb, fb;
  unsigned char px[4] = {0};
  glGenRenderbuffers(1, &rb);
  glBindRenderbuffer(0x8D41, rb);
  glRenderbufferStorage(0x8D41, 0x8058 /* RGBA8 */, 4, 4);
  glGenFramebuffers(1, &fb);
  glBindFramebuffer(0x8D40, fb);
  glFramebufferRenderbuffer(0x8D40, 0x8CE0, 0x8D41, rb);
  glClearColor(0.2f, 0.4f, 0.6f, 1.0f);
  glClear(0x4000);
  glReadPixels(0, 0, 1, 1, 0x1908 /* RGBA */, 0x1401 /* UNSIGNED_BYTE */, px);
  glDeleteFramebuffers(1, &fb);
  glDeleteRenderbuffers(1, &rb);
  eglMakeCurrent(dpy, 0, 0, 0);
  eglDestroyContext(dpy, ctx);
  snprintf(text, sizeof text, "egl %d pixel %02x%02x%02x%02x", major >= 1, px[0], px[1], px[2], px[3]);
  return (*env)->NewStringUTF(env, text);
}

// ---- a guest SIGSEGV handler that calls into Java, whose implicit null checks fault into the
// JVM while the handler runs

static jint g_handler_sum;

static void on_segv_java(int sig, siginfo_t* info, void* uc) {
  JNIEnv* env;
  if ((*g_vm)->GetEnv(g_vm, (void**)&env, JNI_VERSION_1_6) == JNI_OK) {
    jclass c = (*env)->FindClass(env, "com/example/arm64/MainActivity");
    jmethodID fresh = (*env)->GetStaticMethodID(env, c, "fresh", "(Ljava/lang/String;)I");
    for (jint i = 0; i < 3; i++) g_handler_sum += (*env)->CallStaticIntMethod(env, c, fresh, NULL);
    (*env)->DeleteLocalRef(env, c);
  }
  siglongjmp(g_jump, 1);
}

// Faults with on_segv_java installed: what the Java calls in the handler returned (3: the
// first null reaching compiled code that never saw one faults into the JVM), or a negative
// error.
JNIEXPORT jint JNICALL Java_com_example_arm64_MainActivity_segvJava(JNIEnv* env, jclass c) {
  struct sigaction sa, old;
  memset(&sa, 0, sizeof sa);
  sa.sa_sigaction = on_segv_java;
  sa.sa_flags = SA_SIGINFO;
  sigemptyset(&sa.sa_mask);
  if (sigaction(SIGSEGV, &sa, &old) != 0) return -1;
  volatile int* page = mmap(NULL, 4096, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  if (page == MAP_FAILED) return -2;
  g_handler_sum = 0;
  if (sigsetjmp(g_jump, 1) == 0) *page = 1;
  munmap((void*)page, 4096);
  sigaction(SIGSEGV, &old, NULL);
  return g_handler_sum;
}

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void* reserved) {
  JNIEnv* env;
  g_vm = vm;
  if ((*vm)->GetEnv(vm, (void**)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
  jclass c = (*env)->FindClass(env, "com/example/arm64/MainActivity");
  if (c == NULL) return JNI_ERR;
  JNINativeMethod m = {"registered", "(JI)J", (void*)registered};
  return (*env)->RegisterNatives(env, c, &m, 1) == JNI_OK ? JNI_VERSION_1_6 : JNI_ERR;
}
