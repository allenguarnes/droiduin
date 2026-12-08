// JNI_OnLoad found through a library's dependencies, as RingRTC ships it: libonloadroot.so
// has none and needs libonloaddep.so, which has one. ART looks it up with dlsym on the
// loaded library's handle, which searches the dependency tree too, so loading the root runs
// the dependency's; a later System.loadLibrary of the dependency (a path loaded for the first
// time) runs it again; a second load of either runs nothing.
typedef void *jclass, *jstring;
typedef const struct { void *slot[300]; } *JNIEnv;

#ifdef ONLOAD_DEP
static int count;

int JNI_OnLoad(void *vm, void *reserved) {
    (void)vm, (void)reserved;
    count++;
    return 0x10006;
}

int onload_count(void) { return count; }
#else
int onload_count(void);

int Java_com_example_ndk_MainActivity_onLoads(JNIEnv *env, jclass c) {
    (void)env, (void)c;
    return onload_count();
}
#endif
