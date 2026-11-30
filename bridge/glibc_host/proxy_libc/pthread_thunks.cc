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

// Guest (bionic ABI) pthread calls served by a glibc host.
//
// Nothing here passes a bionic struct to glibc or the reverse:
//  - pthread_attr_t: implemented on bionic's own layout (BionicPthreadAttr), with bionic's
//    constants and error rules (bionic/libc/bionic/pthread_attr.cpp). glibc's pthread_attr_t has
//    the same size on x86_64 but other fields, and its PTHREAD_*_SCHED values are swapped.
//  - pthread_t: the guest's is the address of its bionic-layout thread record; every call that
//    takes one looks up the record and uses the host pthread_t stored in it.
//  - cleanup handlers: kept on the record's cleanup_stack, as bionic does; glibc has no such calls.

#include "pthread_thunks.h"

#include <pthread.h>
#include <sched.h>
#include <signal.h>
#include <unistd.h>

#include <algorithm>
#include <cerrno>
#include <cstring>

#include "berberis/guest_abi/function_wrappers.h"
#include "berberis/guest_abi/guest_params.h"
#include "berberis/guest_os_primitives/bionic_host_thread.h"
#include "berberis/guest_os_primitives/guest_thread.h"
#include "berberis/guest_os_primitives/guest_thread_manager.h"
#include "berberis/guest_os_primitives/scoped_pending_signals.h"
#include "berberis/guest_state/guest_addr.h"
#include "berberis/runtime_primitives/guest_function_wrapper_impl.h"
#include "berberis/runtime_primitives/host_stack.h"

namespace berberis {

namespace {

// bionic/libc/include/pthread.h and bionic/libc/bionic/pthread_internal.h (LP64).
constexpr int kBionicCreateDetached = 1;
constexpr int kBionicCreateJoinable = 0;
constexpr int kBionicExplicitSched = 0;
constexpr int kBionicInheritSched = 1;
constexpr int kBionicScopeSystem = 0;
constexpr int kBionicScopeProcess = 1;
constexpr size_t kBionicStackMin = 16384;
constexpr size_t kBionicStackSizeDefault = 1024 * 1024 - 32 * 1024;
constexpr size_t kBionicGuardSize = 4096;

using CleanupRoutine = void (*)(void*);

void RunGuestCleanupRoutine(void* guest_routine, void* arg) {
  auto routine = AsFuncPtr<CleanupRoutine>(
      WrapGuestFunctionImpl(ToGuestAddr(guest_routine),
                            kGuestFunctionWrapperSignature<CleanupRoutine>,
                            RunGuestCall,
                            "__pthread_cleanup_push-callback"));
  routine(arg);
}

}  // namespace

// ---------------------------------------------------------------- attributes

int DoThunk_pthread_attr_init(BionicPthreadAttr* attr) {
  memset(attr, 0, sizeof(*attr));
  attr->stack_size = kBionicStackSizeDefault;
  attr->guard_size = kBionicGuardSize;
  attr->sched_policy = SCHED_OTHER;
  return 0;
}

int DoThunk_pthread_attr_destroy(BionicPthreadAttr* attr) {
  memset(attr, 0x42, sizeof(*attr));
  return 0;
}

int DoThunk_pthread_attr_setinheritsched(BionicPthreadAttr* attr, int flag) {
  if (flag == kBionicExplicitSched) {
    attr->flags &= ~kBionicAttrFlagInherit;
    attr->flags |= kBionicAttrFlagExplicit;
  } else if (flag == kBionicInheritSched) {
    attr->flags |= kBionicAttrFlagInherit;
    attr->flags &= ~kBionicAttrFlagExplicit;
  } else {
    return EINVAL;
  }
  return 0;
}

int DoThunk_pthread_attr_getinheritsched(const BionicPthreadAttr* attr, int* flag) {
  if ((attr->flags & kBionicAttrFlagInherit) != 0) {
    *flag = kBionicInheritSched;
  } else if ((attr->flags & kBionicAttrFlagExplicit) != 0) {
    *flag = kBionicExplicitSched;
  } else {
    *flag = attr->sched_policy != SCHED_OTHER ? kBionicExplicitSched : kBionicInheritSched;
  }
  return 0;
}

int DoThunk_pthread_attr_setdetachstate(BionicPthreadAttr* attr, int state) {
  if (state == kBionicCreateDetached) {
    attr->flags |= kBionicAttrFlagDetached;
  } else if (state == kBionicCreateJoinable) {
    attr->flags &= ~kBionicAttrFlagDetached;
  } else {
    return EINVAL;
  }
  return 0;
}

int DoThunk_pthread_attr_getdetachstate(const BionicPthreadAttr* attr, int* state) {
  *state = (attr->flags & kBionicAttrFlagDetached) ? kBionicCreateDetached : kBionicCreateJoinable;
  return 0;
}

int DoThunk_pthread_attr_setschedpolicy(BionicPthreadAttr* attr, int policy) {
  attr->sched_policy = policy;
  return 0;
}

int DoThunk_pthread_attr_getschedpolicy(const BionicPthreadAttr* attr, int* policy) {
  *policy = attr->sched_policy;
  return 0;
}

// struct sched_param is { int sched_priority; } for the kernel, bionic and glibc alike.
int DoThunk_pthread_attr_setschedparam(BionicPthreadAttr* attr, const int* param) {
  attr->sched_priority = *param;
  return 0;
}

int DoThunk_pthread_attr_getschedparam(const BionicPthreadAttr* attr, int* param) {
  *param = attr->sched_priority;
  return 0;
}

int DoThunk_pthread_attr_setstacksize(BionicPthreadAttr* attr, size_t stack_size) {
  if (stack_size < kBionicStackMin) {
    return EINVAL;
  }
  attr->stack_size = stack_size;
  return 0;
}

int DoThunk_pthread_attr_getstacksize(const BionicPthreadAttr* attr, size_t* stack_size) {
  *stack_size = attr->stack_size;
  return 0;
}

int DoThunk_pthread_attr_setstack(BionicPthreadAttr* attr, void* stack_base, size_t stack_size) {
  const size_t page_mask = static_cast<size_t>(sysconf(_SC_PAGESIZE)) - 1;
  if ((stack_size & page_mask) != 0 || stack_size < kBionicStackMin) {
    return EINVAL;
  }
  if ((reinterpret_cast<uintptr_t>(stack_base) & page_mask) != 0) {
    return EINVAL;
  }
  attr->stack_base = stack_base;
  attr->stack_size = stack_size;
  return 0;
}

int DoThunk_pthread_attr_getstack(const BionicPthreadAttr* attr,
                                  void** stack_base,
                                  size_t* stack_size) {
  *stack_base = attr->stack_base;
  *stack_size = attr->stack_size;
  return 0;
}

int DoThunk_pthread_attr_setguardsize(BionicPthreadAttr* attr, size_t guard_size) {
  attr->guard_size = guard_size;
  return 0;
}

int DoThunk_pthread_attr_getguardsize(const BionicPthreadAttr* attr, size_t* guard_size) {
  *guard_size = attr->guard_size;
  return 0;
}

int DoThunk_pthread_attr_setscope(BionicPthreadAttr*, int scope) {
  if (scope == kBionicScopeSystem) {
    return 0;
  }
  return scope == kBionicScopeProcess ? ENOTSUP : EINVAL;
}

int DoThunk_pthread_attr_getscope(const BionicPthreadAttr*, int* scope) {
  *scope = kBionicScopeSystem;
  return 0;
}

// ---------------------------------------------------------------- threads

// int pthread_create(pthread_t*, const pthread_attr_t*, void* (*)(void*), void*);
void DoCustomTrampoline_pthread_create(HostCode /* callee */, ProcessState* state) {
  auto [thread, guest_attr, func, arg] =
      GuestParamsValues<int(pthread_t*, const BionicPthreadAttr*, void*, void*)>(state);

  BionicPthreadAttr bionic_attr;
  if (guest_attr != nullptr) {
    bionic_attr = *guest_attr;
  } else {
    DoThunk_pthread_attr_init(&bionic_attr);
  }

  pthread_attr_t attr;
  pthread_attr_init(&attr);
  if ((bionic_attr.flags & kBionicAttrFlagDetached) != 0) {
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
  }
  // The host stack only runs the translator and host code called through trampolines; never make
  // it smaller than the guest stack, guest code may call stack-hungry host code.
  pthread_attr_setstacksize(&attr,
                            std::max(bionic_attr.stack_size, GetStackSizeForTranslation()));
  int inherit;
  DoThunk_pthread_attr_getinheritsched(&bionic_attr, &inherit);
  if (inherit == kBionicExplicitSched) {
    sched_param param{};
    param.sched_priority = bionic_attr.sched_priority;
    pthread_attr_setinheritsched(&attr, PTHREAD_EXPLICIT_SCHED);
    pthread_attr_setschedpolicy(&attr, bionic_attr.sched_policy);
    pthread_attr_setschedparam(&attr, &param);
  }

  auto&& [ret] = GuestReturnReference<int(pthread_t*, const BionicPthreadAttr*, void*, void*)>(state);
  // On a glibc host *thread receives the guest pthread_t (the new thread's bionic record).
  ret = CreateNewGuestThread(thread,
                             &attr,
                             bionic_attr.stack_base,
                             bionic_attr.stack_size,
                             bionic_attr.guard_size,
                             ToGuestAddr(func),
                             ToGuestAddr(arg));
  pthread_attr_destroy(&attr);
}

// int pthread_join(pthread_t, void**);
void DoCustomTrampoline_pthread_join(HostCode /* callee */, ProcessState* state) {
  auto [guest_thread, retval] = GuestParamsValues<int(void*, void**)>(state);
  auto&& [ret] = GuestReturnReference<int(void*, void**)>(state);
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  if (thread == nullptr) {
    ret = ESRCH;
    return;
  }
  if (!thread->joinable) {
    ret = EINVAL;
    return;
  }
  if (thread == CurrentBionicHostThread()) {
    ret = EDEADLK;
    return;
  }
  ScopedPendingSignalsDisabler scoped_pending_signals_disabler(state->thread);
  ret = pthread_join(thread->host, retval);
  if (ret == 0) {
    ReleaseJoinedBionicHostThread(thread);
  }
}

int DoThunk_pthread_detach(void* guest_thread) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  if (thread == nullptr) {
    return ESRCH;
  }
  if (!thread->joinable) {
    return EINVAL;
  }
  int ret = pthread_detach(thread->host);
  if (ret == 0) {
    DetachBionicHostThread(thread);
  }
  return ret;
}

void DoThunk_pthread_exit(void* return_value) {
  // bionic runs the remaining cleanup handlers here; key and thread_local destructors are run by
  // the host's pthread_exit (they were registered with it).
  BionicHostThread* thread = CurrentBionicHostThread();
  while (thread->thread.cleanup_stack != nullptr) {
    BionicPthreadCleanup* c = thread->thread.cleanup_stack;
    thread->thread.cleanup_stack = c->prev;
    RunGuestCleanupRoutine(c->routine, c->arg);
  }
  pthread_exit(return_value);
}

void DoThunk___pthread_cleanup_push(BionicPthreadCleanup* c, void* guest_routine, void* arg) {
  BionicHostThread* thread = CurrentBionicHostThread();
  c->routine = guest_routine;
  c->arg = arg;
  c->prev = thread->thread.cleanup_stack;
  thread->thread.cleanup_stack = c;
}

void DoThunk___pthread_cleanup_pop(BionicPthreadCleanup* c, int execute) {
  CurrentBionicHostThread()->thread.cleanup_stack = c->prev;
  if (execute != 0) {
    RunGuestCleanupRoutine(c->routine, c->arg);
  }
}

int DoThunk_pthread_getattr_np(void* guest_thread, BionicPthreadAttr* attr) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  if (thread == nullptr) {
    return ESRCH;
  }
  // stack_base/stack_size/guard_size describe the guest stack (set when the guest thread was
  // attached); the host stack is not something guest code may see.
  *attr = thread->thread.attr;
  if (!thread->joinable) {
    attr->flags |= kBionicAttrFlagDetached;
  }
  int policy;
  sched_param param;
  if (!thread->exited && pthread_getschedparam(thread->host, &policy, &param) == 0) {
    attr->sched_policy = policy;
    attr->sched_priority = param.sched_priority;
  }
  return 0;
}

int DoThunk_pthread_gettid_np(void* guest_thread) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  return thread != nullptr ? thread->thread.tid : -1;
}

int DoThunk_pthread_getcpuclockid(void* guest_thread, clockid_t* clock_id) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  return thread != nullptr ? pthread_getcpuclockid(thread->host, clock_id) : ESRCH;
}

int DoThunk_pthread_getname_np(void* guest_thread, char* buf, size_t buf_size) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  return thread != nullptr ? pthread_getname_np(thread->host, buf, buf_size) : ENOENT;
}

int DoThunk_pthread_setname_np(void* guest_thread, const char* name) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  return thread != nullptr ? pthread_setname_np(thread->host, name) : ENOENT;
}

int DoThunk_pthread_getschedparam(void* guest_thread, int* policy, sched_param* param) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  return thread != nullptr ? pthread_getschedparam(thread->host, policy, param) : ESRCH;
}

int DoThunk_pthread_setschedparam(void* guest_thread, int policy, const sched_param* param) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  return thread != nullptr ? pthread_setschedparam(thread->host, policy, param) : ESRCH;
}

int DoThunk_pthread_setschedprio(void* guest_thread, int priority) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  return thread != nullptr ? pthread_setschedprio(thread->host, priority) : ESRCH;
}

int DoThunk_pthread_kill(void* guest_thread, int sig) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  return thread != nullptr ? pthread_kill(thread->host, sig) : ESRCH;
}

int DoThunk_pthread_sigqueue(void* guest_thread, int sig, void* value) {
  BionicHostThread* thread = FindBionicHostThread(guest_thread);
  if (thread == nullptr) {
    return ESRCH;
  }
  sigval host_value;
  host_value.sival_ptr = value;
  return pthread_sigqueue(thread->host, sig, host_value);
}

// ---------------------------------------------------------------- keys

// pthread_key_t is a 32-bit integer on both sides and the guest only ever hands back what
// pthread_key_create gave it, so keys pass through unchanged.

// int pthread_key_create(pthread_key_t* key, void (*destructor)(void*));
void DoCustomTrampoline_pthread_key_create(HostCode /* callee */, ProcessState* state) {
  auto [key, guest_destructor] = GuestParamsValues<int(pthread_key_t*, void*)>(state);
  auto&& [ret] = GuestReturnReference<int(pthread_key_t*, void*)>(state);
  if (guest_destructor == nullptr) {
    ret = pthread_key_create(key, nullptr);
    return;
  }
  using Destructor = void (*)(void* value);
  // The destructor runs during host thread exit, when the GuestThread may already be detached.
  Destructor host_destructor =
      AsFuncPtr<Destructor>(WrapGuestFunctionImpl(ToGuestAddr(guest_destructor),
                                                  kGuestFunctionWrapperSignature<Destructor>,
                                                  RunGuestPthreadKeyDtor,
                                                  "pthread_key_create-destructor"));
  ret = pthread_key_create(key, host_destructor);
}

// uintptr_t __get_thread_stack_top();
void DoCustomTrampoline___get_thread_stack_top(HostCode /* callee */, ProcessState* state) {
  auto&& [ret] = GuestReturnReference<uintptr_t()>(state);
  ret = state->thread->GetStackTop();
}

}  // namespace berberis
