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

#ifndef DROIDUIN_GLIBC_HOST_PROXY_LIBC_PTHREAD_THUNKS_H_
#define DROIDUIN_GLIBC_HOST_PROXY_LIBC_PTHREAD_THUNKS_H_

#include <sched.h>
#include <time.h>

#include <cstddef>

#include "berberis/guest_os_primitives/bionic_host_thread.h"
#include "berberis/guest_state/guest_state_opaque.h"
#include "berberis/runtime_primitives/host_code.h"

namespace berberis {

int DoThunk_pthread_attr_init(BionicPthreadAttr* attr);
int DoThunk_pthread_attr_destroy(BionicPthreadAttr* attr);
int DoThunk_pthread_attr_setinheritsched(BionicPthreadAttr* attr, int flag);
int DoThunk_pthread_attr_getinheritsched(const BionicPthreadAttr* attr, int* flag);
int DoThunk_pthread_attr_setdetachstate(BionicPthreadAttr* attr, int state);
int DoThunk_pthread_attr_getdetachstate(const BionicPthreadAttr* attr, int* state);
int DoThunk_pthread_attr_setschedpolicy(BionicPthreadAttr* attr, int policy);
int DoThunk_pthread_attr_getschedpolicy(const BionicPthreadAttr* attr, int* policy);
int DoThunk_pthread_attr_setschedparam(BionicPthreadAttr* attr, const int* param);
int DoThunk_pthread_attr_getschedparam(const BionicPthreadAttr* attr, int* param);
int DoThunk_pthread_attr_setstacksize(BionicPthreadAttr* attr, size_t stack_size);
int DoThunk_pthread_attr_getstacksize(const BionicPthreadAttr* attr, size_t* stack_size);
int DoThunk_pthread_attr_setstack(BionicPthreadAttr* attr, void* stack_base, size_t stack_size);
int DoThunk_pthread_attr_getstack(const BionicPthreadAttr* attr,
                                  void** stack_base,
                                  size_t* stack_size);
int DoThunk_pthread_attr_setguardsize(BionicPthreadAttr* attr, size_t guard_size);
int DoThunk_pthread_attr_getguardsize(const BionicPthreadAttr* attr, size_t* guard_size);
int DoThunk_pthread_attr_setscope(BionicPthreadAttr* attr, int scope);
int DoThunk_pthread_attr_getscope(const BionicPthreadAttr* attr, int* scope);

void DoCustomTrampoline_pthread_create(HostCode callee, ProcessState* state);
void DoCustomTrampoline_pthread_join(HostCode callee, ProcessState* state);
void DoCustomTrampoline_pthread_key_create(HostCode callee, ProcessState* state);
void DoCustomTrampoline___get_thread_stack_top(HostCode callee, ProcessState* state);

int DoThunk_pthread_detach(void* guest_thread);
void DoThunk_pthread_exit(void* return_value);
void DoThunk___pthread_cleanup_push(BionicPthreadCleanup* c, void* guest_routine, void* arg);
void DoThunk___pthread_cleanup_pop(BionicPthreadCleanup* c, int execute);
int DoThunk_pthread_getattr_np(void* guest_thread, BionicPthreadAttr* attr);
int DoThunk_pthread_gettid_np(void* guest_thread);
int DoThunk_pthread_getcpuclockid(void* guest_thread, clockid_t* clock_id);
int DoThunk_pthread_getname_np(void* guest_thread, char* buf, size_t buf_size);
int DoThunk_pthread_setname_np(void* guest_thread, const char* name);
int DoThunk_pthread_getschedparam(void* guest_thread, int* policy, sched_param* param);
int DoThunk_pthread_setschedparam(void* guest_thread, int policy, const sched_param* param);
int DoThunk_pthread_setschedprio(void* guest_thread, int priority);
int DoThunk_pthread_kill(void* guest_thread, int sig);
int DoThunk_pthread_sigqueue(void* guest_thread, int sig, void* value);

}  // namespace berberis

#endif  // DROIDUIN_GLIBC_HOST_PROXY_LIBC_PTHREAD_THUNKS_H_
