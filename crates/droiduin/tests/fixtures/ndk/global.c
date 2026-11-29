/* Imports dep_value without needing the library that defines it (no DT_NEEDED): it loads
 * only once a library defining it was dlopen'ed with RTLD_GLOBAL. */
int dep_value(void);
int global_user(void) { return dep_value() + 2; }
