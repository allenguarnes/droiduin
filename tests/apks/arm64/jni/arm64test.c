// The arm64-only JNI library of the arm64 test app: pure computation, the JNI calls a small
// library makes, libc through the bridge's proxy, a thread attaching to the VM, and signal
// handlers next to the JVM's.
#include <errno.h>
#include <jni.h>
#include <pthread.h>
#include <setjmp.h>
#include <signal.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

static JavaVM* g_vm;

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

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void* reserved) {
  JNIEnv* env;
  g_vm = vm;
  if ((*vm)->GetEnv(vm, (void**)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
  jclass c = (*env)->FindClass(env, "com/example/arm64/MainActivity");
  if (c == NULL) return JNI_ERR;
  JNINativeMethod m = {"registered", "(JI)J", (void*)registered};
  return (*env)->RegisterNatives(env, c, &m, 1) == JNI_OK ? JNI_VERSION_1_6 : JNI_ERR;
}
