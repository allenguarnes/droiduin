// One JNI function, NAME (x86Arch in libhx.so, armArch in libharm.so): the ABI of the
// libshared.so this library was linked to at run time.
#include <jni.h>

const char *hybrid_arch(void);

#define JNI_NAME2(name) Java_com_example_hybrid_MainActivity_##name
#define JNI_NAME(name) JNI_NAME2(name)

JNIEXPORT jstring JNICALL JNI_NAME(NAME)(JNIEnv *env, jclass cls) {
    (void) cls;
    return (*env)->NewStringUTF(env, hybrid_arch());
}
