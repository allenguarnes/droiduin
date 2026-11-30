// Bionic-only macros the Berberis ndk_program_tests use; force-included for the musl build.
#pragma once
#ifndef __ASSEMBLER__
#include <pthread.h>
#include <signal.h>
#define SI_FROMUSER(siptr) ((siptr)->si_code <= 0)
#define SI_FROMKERNEL(siptr) ((siptr)->si_code > 0)
#if defined(__cplusplus) && !defined(PTHREAD_RECURSIVE_MUTEX_INITIALIZER)
// musl has no static recursive initializer; mutex_test checks recursion, so build one.
#define PTHREAD_RECURSIVE_MUTEX_INITIALIZER ([] { pthread_mutex_t m; pthread_mutexattr_t a; pthread_mutexattr_init(&a); pthread_mutexattr_settype(&a, PTHREAD_MUTEX_RECURSIVE); pthread_mutex_init(&m, &a); return m; }())
#endif
#ifndef TEMP_FAILURE_RETRY
#define TEMP_FAILURE_RETRY(exp) ({ long _rc; do { _rc = (long)(exp); } while (_rc == -1 && errno == EINTR); _rc; })
#include <errno.h>
#endif
#endif  // __ASSEMBLER__
