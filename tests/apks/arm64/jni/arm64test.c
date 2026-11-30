// The arm64-only JNI library of the arm64 test app: pure computation, the JNI calls a small
// library makes, libc through the bridge's proxy and a thread attaching to the VM.
#include <jni.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>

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

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void* reserved) {
  JNIEnv* env;
  g_vm = vm;
  if ((*vm)->GetEnv(vm, (void**)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
  jclass c = (*env)->FindClass(env, "com/example/arm64/MainActivity");
  if (c == NULL) return JNI_ERR;
  JNINativeMethod m = {"registered", "(JI)J", (void*)registered};
  return (*env)->RegisterNatives(env, c, &m, 1) == JNI_OK ? JNI_VERSION_1_6 : JNI_ERR;
}
