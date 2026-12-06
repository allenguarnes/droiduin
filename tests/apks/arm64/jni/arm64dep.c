// A library libarm64test.so needs, which MainActivity also loads by name after it: its
// JNI_OnLoad must still run then, as on Android, though the library is already loaded.
#include <jni.h>

static jint dep_registered(JNIEnv* env, jclass c) { return 7; }

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void* reserved) {
  JNIEnv* env;
  if ((*vm)->GetEnv(vm, (void**)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
  jclass c = (*env)->FindClass(env, "com/example/arm64/MainActivity");
  if (c == NULL) return JNI_ERR;
  JNINativeMethod m = {"depRegistered", "()I", (void*)dep_registered};
  return (*env)->RegisterNatives(env, c, &m, 1) == JNI_OK ? JNI_VERSION_1_6 : JNI_ERR;
}
