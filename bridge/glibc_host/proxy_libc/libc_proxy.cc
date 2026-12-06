/*
 * Copyright (C) 2026 The Droiduin Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// libberberis_proxy_libc for a glibc host: every symbol the native-bridge guest libc.so forwards
// to "the host libc" (native_bridge_support/android_api/libc/stubs_arm64.cpp), served by glibc,
// or by the host process where it has functions with bionic's ABI of its own (host_process.h).
//
// The upstream proxy binds most of these straight to the host's function of the same name, which
// is only right when the host libc is bionic. Here every entry names its host function, and
// anything whose bionic ABI differs from glibc's goes through a thunk that translates it
// (pthread_thunks.cc, netdb_thunks.cc, system_properties.cc, and the small ones below).
//
// errno: on Android the guest shares the host thread's errno storage. Here the guest's errno is a
// field of its thread record, so thunks for calls that report through errno copy it over.

#include <malloc.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>

#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>

#include "berberis/guest_abi/function_wrappers.h"
#include "berberis/guest_abi/guest_params.h"
#include "berberis/guest_os_primitives/bionic_host_thread.h"
#include "berberis/guest_os_primitives/guest_ending.h"
#include "berberis/guest_state/guest_state.h"
#include "berberis/proxy_loader/proxy_library_builder.h"

#include "cxa_trampolines.h"
#include "host_process.h"
#include "netdb_thunks.h"
#include "pthread_thunks.h"
#include "setjmp_thunks.h"
#include "system_properties.h"
#include "unistd_thunks.h"

namespace berberis {

namespace {

void SetGuestErrno(int value) {
  CurrentBionicHostThread()->thread.errno_value = value;
}

// ---------------------------------------------------------------- time

int DoThunk_clock_gettime(clockid_t clock, timespec* ts) {
  int ret = clock_gettime(clock, ts);
  if (ret != 0) SetGuestErrno(errno);
  return ret;
}

int DoThunk_clock_getres(clockid_t clock, timespec* ts) {
  int ret = clock_getres(clock, ts);
  if (ret != 0) SetGuestErrno(errno);
  return ret;
}

int DoThunk_gettimeofday(timeval* tv, void* tz) {
  int ret = gettimeofday(tv, static_cast<struct timezone*>(tz));
  if (ret != 0) SetGuestErrno(errno);
  return ret;
}

// ---------------------------------------------------------------- malloc
//
// The host process's allocator functions when it has them (host_process.h; Droiduin's NDK shim
// counts the app's native allocations with them), else glibc's: blocks stay glibc's either way,
// so they may be freed on either side.

struct Allocator {
  decltype(&malloc) malloc_fn = Get("malloc", &::malloc);
  decltype(&calloc) calloc_fn = Get("calloc", &::calloc);
  decltype(&realloc) realloc_fn = Get("realloc", &::realloc);
  decltype(&reallocarray) reallocarray_fn = Get("reallocarray", &::reallocarray);
  decltype(&free) free_fn = Get("free", &::free);
  decltype(&memalign) memalign_fn = Get("memalign", &::memalign);
  decltype(&aligned_alloc) aligned_alloc_fn = Get("aligned_alloc", &::aligned_alloc);
  decltype(&posix_memalign) posix_memalign_fn = Get("posix_memalign", &::posix_memalign);
  decltype(&malloc_usable_size) usable_size_fn = Get("malloc_usable_size", &::malloc_usable_size);

  template <typename Func>
  static Func Get(const char* name, Func glibc) {
    Func host = HostProcessFunction<Func>(name);
    return host != nullptr ? host : glibc;
  }
};

const Allocator& Alloc() {
  static const Allocator allocator;
  return allocator;
}

void* DoThunk_malloc(size_t size) {
  void* p = Alloc().malloc_fn(size);
  if (p == nullptr) SetGuestErrno(ENOMEM);
  return p;
}

void* DoThunk_calloc(size_t count, size_t size) {
  void* p = Alloc().calloc_fn(count, size);
  if (p == nullptr) SetGuestErrno(ENOMEM);
  return p;
}

void* DoThunk_realloc(void* old, size_t size) {
  void* p = Alloc().realloc_fn(old, size);
  if (p == nullptr && size != 0) SetGuestErrno(ENOMEM);
  return p;
}

void* DoThunk_reallocarray(void* old, size_t count, size_t size) {
  void* p = Alloc().reallocarray_fn(old, count, size);
  if (p == nullptr && count != 0 && size != 0) SetGuestErrno(ENOMEM);
  return p;
}

void DoThunk_free(void* p) {
  Alloc().free_fn(p);
}

void* DoThunk_memalign(size_t alignment, size_t size) {
  void* p = Alloc().memalign_fn(alignment, size);
  if (p == nullptr) SetGuestErrno(errno);
  return p;
}

void* DoThunk_aligned_alloc(size_t alignment, size_t size) {
  // bionic: alignment must be a power of two and size a multiple of it (glibc accepts anything).
  if (alignment == 0 || (alignment & (alignment - 1)) != 0 || (size % alignment) != 0) {
    SetGuestErrno(EINVAL);
    return nullptr;
  }
  void* p = Alloc().aligned_alloc_fn(alignment, size);
  if (p == nullptr) SetGuestErrno(ENOMEM);
  return p;
}

int DoThunk_posix_memalign(void** p, size_t alignment, size_t size) {
  return Alloc().posix_memalign_fn(p, alignment, size);
}

size_t DoThunk_malloc_usable_size(void* p) {
  return Alloc().usable_size_fn(p);
}

// bionic's mallopt parameters (bionic/libc/include/malloc.h) are not glibc's.
int DoThunk_mallopt(int param, int /* value */) {
  constexpr int kBionicDecayTime = -100;
  constexpr int kBionicPurge = -101;
  constexpr int kBionicPurgeAll = -104;
  constexpr int kBionicPurgeFast = -105;
  switch (param) {
    case kBionicPurge:
    case kBionicPurgeAll:
    case kBionicPurgeFast:
      malloc_trim(0);
      return 1;
    case kBionicDecayTime:  // glibc returns freed memory on its own schedule
      return 1;
    default:  // allocator-specific tuning (scudo caches, memtag, zero-init): not available
      return 0;
  }
}

// struct mallinfo mallinfo(void): bionic's has ten size_t fields in the order of glibc's
// struct mallinfo2. The struct comes back through the guest's indirect-result register.
void DoCustomTrampoline_mallinfo(HostCode /* callee */, ProcessState* state) {
  auto&& [ret] = GuestReturnReference<decltype(mallinfo2)>(state);
  ret = mallinfo2();
}

// int malloc_info(int options, FILE*): the guest passes its stream's fd (a FILE cannot cross).
int DoThunk_malloc_info_helper(int options, int fd) {
  FILE* fp = fdopen(dup(fd), "w");
  if (fp == nullptr) {
    SetGuestErrno(errno);
    return -1;
  }
  int ret = malloc_info(options, fp);
  fclose(fp);
  return ret;
}

// glibc cannot walk its heap or pause the allocator. Report "not supported" / do nothing.
int DoThunk_malloc_iterate(uintptr_t, size_t, void*, void*) {
  SetGuestErrno(ENOTSUP);
  return -1;
}

void DoThunk_malloc_disable_enable() {}

bool DoThunk_android_mallopt(int, void*, size_t) {
  SetGuestErrno(ENOTSUP);
  return false;
}

// ---------------------------------------------------------------- debugging aids

// Crash details and the abort message feed Android's debuggerd/tombstones; there is no such
// consumer here. A null crash_detail_t is valid for the other calls.
void* DoThunk_android_crash_detail_register(const void*, size_t, const void*, size_t) {
  return nullptr;
}
void DoThunk_android_crash_detail_unregister(void*) {}
void DoThunk_android_crash_detail_replace(void*, const void*, size_t) {}

void DoThunk_android_set_abort_message(const char* message) {
  if (message != nullptr) {
    fprintf(stderr, "abort message: %s\n", message);
  }
}

// void exit(int): the guest libc's exit hands over to the host's (the JVM's shutdown, the
// host's exit handlers). A failure status is named in the log first, with the guest code that
// called it.
void DoCustomTrampoline_native_bridge_exit(HostCode /* callee */, ProcessState* state) {
  auto [status] = GuestParamsValues<void(int)>(state);
  if (status != 0) {
    char call[32];
    snprintf(call, sizeof(call), "exit(%d)", status);
    ReportGuestEnding(call, 0, state->cpu.x[30], state->cpu.x[29]);
  }
  exit(status);
}

// ---------------------------------------------------------------- table

#define SYM(name, signature, thunk) \
  {name, GetTrampolineFunc<signature>(), reinterpret_cast<void*>(thunk)}
#define CUSTOM(name, trampoline) {name, trampoline, reinterpret_cast<void*>(DoBadThunk)}

using AttrPtr = BionicPthreadAttr*;
using ConstAttrPtr = const BionicPthreadAttr*;
using Hints = const BionicAddrinfo*;

const KnownTrampoline kKnownTrampolines[] = {
    SYM("__clone_for_fork", auto(void)->int, DoThunk___clone_for_fork),
    CUSTOM("__get_thread_stack_top", DoCustomTrampoline___get_thread_stack_top),
    SYM("__pthread_cleanup_pop", auto(BionicPthreadCleanup*, int)->void, DoThunk___pthread_cleanup_pop),
    SYM("__pthread_cleanup_push", auto(BionicPthreadCleanup*, void*, void*)->void, DoThunk___pthread_cleanup_push),
    SYM("__system_properties_init", auto(void)->int, DoThunk_system_properties_noop),
    SYM("__system_properties_zygote_reload", auto(void)->int, DoThunk_system_properties_noop),
    SYM("__system_property_add", auto(const char*, unsigned, const char*, unsigned)->int, DoThunk___system_property_add),
    SYM("__system_property_area_init", auto(void)->int, DoThunk_system_properties_noop),
    SYM("__system_property_area_serial", auto(void)->uint32_t, DoThunk___system_property_area_serial),
    SYM("__system_property_find", auto(const char*)->const void*, DoThunk___system_property_find),
    SYM("__system_property_find_nth", auto(uint32_t)->const void*, DoThunk___system_property_find_nth),
    SYM("__system_property_foreach", auto(PropertyForeachCallback, void*)->int, DoThunk___system_property_foreach),
    SYM("__system_property_get", auto(const char*, char*)->int, DoThunk___system_property_get),
    SYM("__system_property_read", auto(const void*, char*, char*)->int, DoThunk___system_property_read),
    SYM("__system_property_read_callback", auto(const void*, PropertyReadCallback, void*)->void, DoThunk___system_property_read_callback),
    SYM("__system_property_serial", auto(const void*)->uint32_t, DoThunk___system_property_serial),
    SYM("__system_property_set", auto(const char*, const char*)->int, DoThunk___system_property_set),
    SYM("__system_property_set_filename", auto(const char*)->int, DoThunk___system_property_set_filename),
    SYM("__system_property_update", auto(void*, const char*, unsigned)->int, DoThunk___system_property_update),
    SYM("__system_property_wait", auto(const void*, uint32_t, uint32_t*, const timespec*)->bool, DoThunk___system_property_wait),
    SYM("__system_property_wait_any", auto(uint32_t)->uint32_t, DoThunk___system_property_wait_any),
    SYM("_longjmp", auto(void*, int)->void, DoThunk__longjmp),
    SYM("_setjmp", auto(void*)->int, DoThunk__setjmp),
    SYM("android_crash_detail_register", auto(const void*, size_t, const void*, size_t)->void*, DoThunk_android_crash_detail_register),
    SYM("android_crash_detail_replace_data", auto(void*, const void*, size_t)->void, DoThunk_android_crash_detail_replace),
    SYM("android_crash_detail_replace_name", auto(void*, const void*, size_t)->void, DoThunk_android_crash_detail_replace),
    SYM("android_crash_detail_unregister", auto(void*)->void, DoThunk_android_crash_detail_unregister),
    SYM("android_getaddrinfofornet", auto(const char*, const char*, Hints, unsigned, unsigned, BionicAddrinfo**)->int, DoThunk_android_getaddrinfofornet),
    SYM("android_getaddrinfofornetcontext", auto(const char*, const char*, Hints, const void*, BionicAddrinfo**)->int, DoThunk_android_getaddrinfofornetcontext),
    SYM("android_mallopt", auto(int, void*, size_t)->bool, DoThunk_android_mallopt),
    SYM("android_set_abort_message", auto(const char*)->void, DoThunk_android_set_abort_message),
    SYM("clock_getres", auto(clockid_t, timespec*)->int, DoThunk_clock_getres),
    SYM("clock_gettime", auto(clockid_t, timespec*)->int, DoThunk_clock_gettime),
    SYM("freeaddrinfo", auto(BionicAddrinfo*)->void, DoThunk_freeaddrinfo),
    SYM("gai_strerror", auto(int)->const char*, DoThunk_gai_strerror),
    SYM("getaddrinfo", auto(const char*, const char*, Hints, BionicAddrinfo**)->int, DoThunk_getaddrinfo),
    SYM("gethostbyaddr", auto(const void*, socklen_t, int)->hostent*, DoThunk_gethostbyaddr),
    SYM("gethostbyname", auto(const char*)->hostent*, DoThunk_gethostbyname),
    SYM("getnameinfo", auto(const sockaddr*, socklen_t, char*, size_t, char*, size_t, int)->int, DoThunk_getnameinfo),
    SYM("gettimeofday", auto(timeval*, void*)->int, DoThunk_gettimeofday),
    SYM("longjmp", auto(void*, int)->void, DoThunk_longjmp),
    SYM("memchr", auto(const void*, int, size_t)->void*, static_cast<void* (*)(void*, int, size_t)>(memchr)),
    SYM("memcmp", auto(const void*, const void*, size_t)->int, memcmp),
    SYM("memcpy", auto(void*, const void*, size_t)->void*, memcpy),
    SYM("memset", auto(void*, int, size_t)->void*, memset),
    CUSTOM("native_bridge___cxa_thread_atexit_impl", DoCustomTrampoline_native_bridge___cxa_thread_atexit_impl),
    SYM("native_bridge_aligned_alloc", auto(size_t, size_t)->void*, DoThunk_aligned_alloc),
    SYM("native_bridge_calloc", auto(size_t, size_t)->void*, DoThunk_calloc),
    CUSTOM("native_bridge_exit", DoCustomTrampoline_native_bridge_exit),
    SYM("native_bridge_free", auto(void*)->void, DoThunk_free),
    CUSTOM("native_bridge_mallinfo", DoCustomTrampoline_mallinfo),
    SYM("native_bridge_malloc", auto(size_t)->void*, DoThunk_malloc),
    SYM("native_bridge_malloc_disable", auto(void)->void, DoThunk_malloc_disable_enable),
    SYM("native_bridge_malloc_enable", auto(void)->void, DoThunk_malloc_disable_enable),
    SYM("native_bridge_malloc_info_helper", auto(int, int)->int, DoThunk_malloc_info_helper),
    SYM("native_bridge_malloc_iterate", auto(uintptr_t, size_t, void*, void*)->int, DoThunk_malloc_iterate),
    SYM("native_bridge_malloc_usable_size", auto(void*)->size_t, DoThunk_malloc_usable_size),
    SYM("native_bridge_mallopt", auto(int, int)->int, DoThunk_mallopt),
    SYM("native_bridge_memalign", auto(size_t, size_t)->void*, DoThunk_memalign),
    SYM("native_bridge_posix_memalign", auto(void**, size_t, size_t)->int, DoThunk_posix_memalign),
    SYM("native_bridge_realloc", auto(void*, size_t)->void*, DoThunk_realloc),
    SYM("native_bridge_reallocarray", auto(void*, size_t, size_t)->void*, DoThunk_reallocarray),
    SYM("pthread_attr_destroy", auto(AttrPtr)->int, DoThunk_pthread_attr_destroy),
    SYM("pthread_attr_getdetachstate", auto(ConstAttrPtr, int*)->int, DoThunk_pthread_attr_getdetachstate),
    SYM("pthread_attr_getguardsize", auto(ConstAttrPtr, size_t*)->int, DoThunk_pthread_attr_getguardsize),
    SYM("pthread_attr_getinheritsched", auto(ConstAttrPtr, int*)->int, DoThunk_pthread_attr_getinheritsched),
    SYM("pthread_attr_getschedparam", auto(ConstAttrPtr, int*)->int, DoThunk_pthread_attr_getschedparam),
    SYM("pthread_attr_getschedpolicy", auto(ConstAttrPtr, int*)->int, DoThunk_pthread_attr_getschedpolicy),
    SYM("pthread_attr_getscope", auto(ConstAttrPtr, int*)->int, DoThunk_pthread_attr_getscope),
    SYM("pthread_attr_getstack", auto(ConstAttrPtr, void**, size_t*)->int, DoThunk_pthread_attr_getstack),
    SYM("pthread_attr_getstacksize", auto(ConstAttrPtr, size_t*)->int, DoThunk_pthread_attr_getstacksize),
    SYM("pthread_attr_init", auto(AttrPtr)->int, DoThunk_pthread_attr_init),
    SYM("pthread_attr_setdetachstate", auto(AttrPtr, int)->int, DoThunk_pthread_attr_setdetachstate),
    SYM("pthread_attr_setguardsize", auto(AttrPtr, size_t)->int, DoThunk_pthread_attr_setguardsize),
    SYM("pthread_attr_setinheritsched", auto(AttrPtr, int)->int, DoThunk_pthread_attr_setinheritsched),
    SYM("pthread_attr_setschedparam", auto(AttrPtr, const int*)->int, DoThunk_pthread_attr_setschedparam),
    SYM("pthread_attr_setschedpolicy", auto(AttrPtr, int)->int, DoThunk_pthread_attr_setschedpolicy),
    SYM("pthread_attr_setscope", auto(AttrPtr, int)->int, DoThunk_pthread_attr_setscope),
    SYM("pthread_attr_setstack", auto(AttrPtr, void*, size_t)->int, DoThunk_pthread_attr_setstack),
    SYM("pthread_attr_setstacksize", auto(AttrPtr, size_t)->int, DoThunk_pthread_attr_setstacksize),
    CUSTOM("pthread_create", DoCustomTrampoline_pthread_create),
    SYM("pthread_detach", auto(void*)->int, DoThunk_pthread_detach),
    // uintptr_t: the value is an opaque word, not a pointer the trampoline may inspect
    SYM("pthread_exit", auto(uintptr_t)->void, DoThunk_pthread_exit),
    SYM("pthread_getattr_np", auto(void*, AttrPtr)->int, DoThunk_pthread_getattr_np),
    SYM("pthread_getcpuclockid", auto(void*, clockid_t*)->int, DoThunk_pthread_getcpuclockid),
    SYM("pthread_getname_np", auto(void*, char*, size_t)->int, DoThunk_pthread_getname_np),
    SYM("pthread_getschedparam", auto(void*, int*, sched_param*)->int, DoThunk_pthread_getschedparam),
    SYM("pthread_getspecific", auto(pthread_key_t)->void*, pthread_getspecific),
    SYM("pthread_gettid_np", auto(void*)->int, DoThunk_pthread_gettid_np),
    CUSTOM("pthread_join", DoCustomTrampoline_pthread_join),
    CUSTOM("pthread_key_create", DoCustomTrampoline_pthread_key_create),
    SYM("pthread_key_delete", auto(pthread_key_t)->int, pthread_key_delete),
    SYM("pthread_kill", auto(void*, int)->int, DoThunk_pthread_kill),
    SYM("pthread_setname_np", auto(void*, const char*)->int, DoThunk_pthread_setname_np),
    SYM("pthread_setschedparam", auto(void*, int, const sched_param*)->int, DoThunk_pthread_setschedparam),
    SYM("pthread_setschedprio", auto(void*, int)->int, DoThunk_pthread_setschedprio),
    SYM("pthread_setspecific", auto(pthread_key_t, const void*)->int, pthread_setspecific),
    SYM("pthread_sigqueue", auto(void*, int, void*)->int, DoThunk_pthread_sigqueue),
    SYM("setjmp", auto(void*)->int, DoThunk_setjmp),
    SYM("siglongjmp", auto(void*, int)->void, DoThunk_siglongjmp),
    SYM("sigsetjmp", auto(void*, int)->int, DoThunk_sigsetjmp),
    SYM("strlen", auto(const char*)->size_t, strlen),
    SYM("time", auto(time_t*)->time_t, time),
};  // kKnownTrampolines

const KnownVariable kKnownVariables[] = {
    {"environ", 8},
};  // kKnownVariables

DEFINE_INIT_PROXY_LIBRARY("libc.so")

}  // namespace

}  // namespace berberis
