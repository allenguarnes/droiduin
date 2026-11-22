// A thread-local variable reached through TLS descriptors: compiled with
// -mtls-dialect=gnu2, so its accesses use R_X86_64_TLSDESC instead of __tls_get_addr.
__thread int tlsdesc_value = 9;

int tlsdesc_get(void) { return tlsdesc_value; }

void tlsdesc_set(int v) { tlsdesc_value = v; }
