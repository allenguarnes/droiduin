// C++ in guest code (libc++_shared, as an app ships it): exceptions on a thread of the VM, and
// the calls that end the process.
#include <jni.h>
#include <stdlib.h>
#include <unistd.h>

#include <stdexcept>
#include <string>

namespace {

// Calls Java (host frames, entered and left) and then throws.
[[gnu::noinline]] int thrower(JNIEnv* env, jclass c, int x) {
  jmethodID twice = env->GetStaticMethodID(c, "twice", "(I)I");
  throw std::runtime_error("boom " + std::to_string(env->CallStaticIntMethod(c, twice, x)));
}

}  // namespace

extern "C" {

// An exception thrown in guest code unwinds its guest frames to a handler by type, then to a
// catch-all.
JNIEXPORT jstring JNICALL Java_com_example_arm64_MainActivity_exceptions(JNIEnv* env, jclass c) {
  std::string out;
  try {
    thrower(env, c, 21);
  } catch (const std::exception& e) {
    out = e.what();
  }
  try {
    thrower(env, c, 4);
  } catch (...) {
    out += " any";
  }
  return env->NewStringUTF(out.c_str());
}

// Ends the process as native code does: abort (0), _exit(7) (1), exit(9).
JNIEXPORT void JNICALL Java_com_example_arm64_MainActivity_end(JNIEnv*, jclass, jint how) {
  if (how == 0) abort();
  if (how == 1) _exit(7);
  exit(9);
}

}  // extern "C"
