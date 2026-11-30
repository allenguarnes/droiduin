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

// Stand-in for bionic's per-thread record on a non-bionic (glibc) host.
//
// The native-bridge guest bionic does not own its threads: on Android it borrows the *host*
// bionic's pthread_internal_t and bionic_tls (same layout on every LP64 arch) and reads them
// directly (errno, cached tid/pid, dlerror buffer, strerror buffers, locale, ...). A glibc host has
// no such objects, so each host thread that runs guest code gets one BionicHostThread: a
// bionic-layout pthread_internal_t + bionic_tls that guest code reads and writes, plus the host
// pthread_t it stands for. The address of BionicHostThread::thread is the guest's pthread_t.
//
// Layout source: bionic/tests/struct_layout_test.cpp @ 06356e41 (android17), LP64.

#ifndef BERBERIS_GUEST_OS_PRIMITIVES_BIONIC_HOST_THREAD_H_
#define BERBERIS_GUEST_OS_PRIMITIVES_BIONIC_HOST_THREAD_H_

#include <pthread.h>
#include <sys/types.h>

#include <cstddef>
#include <cstdint>

namespace berberis {

// bionic's pthread_attr_t (LP64).
struct BionicPthreadAttr {
  uint32_t flags;
  void* stack_base;
  size_t stack_size;
  size_t guard_size;
  int32_t sched_policy;
  int32_t sched_priority;
  char reserved[16];
};

inline constexpr uint32_t kBionicAttrFlagDetached = 1;
inline constexpr uint32_t kBionicAttrFlagInherit = 4;
inline constexpr uint32_t kBionicAttrFlagExplicit = 8;

// bionic's __pthread_cleanup_t. Lives on the guest stack.
struct BionicPthreadCleanup {
  BionicPthreadCleanup* prev;
  void* routine;  // guest function
  void* arg;
};

// bionic's pthread_internal_t (LP64).
struct BionicPthreadInternal {
  BionicPthreadInternal* next;
  BionicPthreadInternal* prev;
  int32_t tid;
  uint32_t cached_pid : 31;
  uint32_t vforked : 1;
  BionicPthreadAttr attr;
  int32_t join_state;
  BionicPthreadCleanup* cleanup_stack;
  void* start_routine;  // null means "main thread" to bionic
  void* start_routine_arg;
  void* return_value;
  uint64_t start_mask;
  void* alternate_signal_stack;
  void* shadow_call_stack_guard_region;
  uintptr_t stack_top;
  uintptr_t stack_bottom;
  bool terminating;
  int32_t startup_handshake_lock[2];
  void* mmap_base;
  size_t mmap_size;
  void* mmap_base_unguarded;
  size_t mmap_size_unguarded;
  char vma_name_buffer[32];
  void* thread_local_dtors;
  char* current_dlerror;
  char dlerror_buffer[512];
  void* bionic_tls;
  int32_t errno_value;
  void* bionic_tcb;
  char stack_mte_ringbuffer_vma_name_buffer[32];
  bool should_allocate_stack_mte_ringbuffer;
};

static_assert(sizeof(BionicPthreadAttr) == 56);
static_assert(sizeof(BionicPthreadInternal) == 832);
static_assert(offsetof(BionicPthreadInternal, tid) == 16);
static_assert(offsetof(BionicPthreadInternal, attr) == 24);
static_assert(offsetof(BionicPthreadInternal, join_state) == 80);
static_assert(offsetof(BionicPthreadInternal, cleanup_stack) == 88);
static_assert(offsetof(BionicPthreadInternal, start_routine) == 96);
static_assert(offsetof(BionicPthreadInternal, return_value) == 112);
static_assert(offsetof(BionicPthreadInternal, start_mask) == 120);
static_assert(offsetof(BionicPthreadInternal, stack_top) == 144);
static_assert(offsetof(BionicPthreadInternal, stack_bottom) == 152);
static_assert(offsetof(BionicPthreadInternal, startup_handshake_lock) == 164);
static_assert(offsetof(BionicPthreadInternal, mmap_base) == 176);
static_assert(offsetof(BionicPthreadInternal, vma_name_buffer) == 208);
static_assert(offsetof(BionicPthreadInternal, thread_local_dtors) == 240);
static_assert(offsetof(BionicPthreadInternal, current_dlerror) == 248);
static_assert(offsetof(BionicPthreadInternal, dlerror_buffer) == 256);
static_assert(offsetof(BionicPthreadInternal, bionic_tls) == 768);
static_assert(offsetof(BionicPthreadInternal, errno_value) == 776);
static_assert(offsetof(BionicPthreadInternal, bionic_tcb) == 784);
static_assert(offsetof(BionicPthreadInternal, should_allocate_stack_mte_ringbuffer) == 824);

inline constexpr size_t kBionicTlsSize = 4016;
inline constexpr size_t kBionicTlsLibgenBuffersPtrOffset = 2088;
inline constexpr size_t kBionicLibgenBuffersSize = 2 * 4096;  // basename_buf + dirname_buf

struct BionicHostThread {
  BionicPthreadInternal thread;  // Must stay first: its address is the guest pthread_t.
  alignas(8) char bionic_tls[kBionicTlsSize];
  char libgen_buffers[kBionicLibgenBuffersSize];

  // Host-only state, guarded by the registry lock (bionic_host_thread.cc).
  pthread_t host;
  bool joinable;  // A guest pthread_join/pthread_detach will release it.
  bool exited;    // The host thread ran its exit hook.
  BionicHostThread* next_dead;
};

// Record of the calling host thread, created on first use. Never fails.
BionicHostThread* CurrentBionicHostThread();

// Called on a new thread started by the guest's pthread_create, before the creator resumes:
// marks the record as owned by the guest (released by join/detach) and returns it.
BionicHostThread* AdoptCurrentBionicHostThreadForGuest();

// Guest pthread_t -> record, or nullptr when it is not a live handle (the guest gets ESRCH, as
// bionic's thread list lookup would give).
BionicHostThread* FindBionicHostThread(void* guest_pthread);

// After a successful host pthread_join of a guest-owned thread: free its record.
void ReleaseJoinedBionicHostThread(BionicHostThread* thread);

// After a successful host pthread_detach: the record is freed once its thread is gone.
void DetachBionicHostThread(BionicHostThread* thread);

// In the child after fork(): only the calling thread survives.
void ResetBionicHostThreadsAfterFork();

}  // namespace berberis

#endif  // BERBERIS_GUEST_OS_PRIMITIVES_BIONIC_HOST_THREAD_H_
