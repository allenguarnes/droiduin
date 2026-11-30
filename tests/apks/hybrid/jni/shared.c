// libshared.so: a library without JNI functions that each ABI's JNI library needs, as apps'
// libc++_shared.so. Says which ABI's copy answered.
const char *hybrid_arch(void) {
#ifdef __aarch64__
    return "aarch64";
#else
    return "x86_64";
#endif
}
