#include <pthread.h>
#include <stdio.h>
static void* f(void* a) { pthread_exit((void*)77); return 0; }
int main() { pthread_t t; void* r = 0; pthread_create(&t, 0, f, 0); pthread_join(t, &r); printf("joined %ld\n", (long)r); return 0; }
