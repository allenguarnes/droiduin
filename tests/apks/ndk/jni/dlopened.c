// A library native code dlopens (libdlopenroot.so) before Java loads the one it needs
// (libdlopendep.so), as Firefox's crash reporter dlopens libxul.so through JNA before
// GeckoLoader's System.loadLibrary("mozglue"). The dependency is mapped by then, and its
// Java_ function must still be bound.
typedef void *jclass;
typedef const struct { void *slot[300]; } *JNIEnv;

#ifdef DLOPEN_DEP
int dlopen_dep(void) { return 7; }

int Java_com_example_ndk_MainActivity_dlopened(JNIEnv *env, jclass c) {
    (void)env, (void)c;
    return dlopen_dep();
}
#else
int dlopen_dep(void);

int dlopen_root(void) { return dlopen_dep(); }
#endif
