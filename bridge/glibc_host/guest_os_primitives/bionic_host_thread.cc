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

#include "berberis/guest_os_primitives/bionic_host_thread.h"

#if !defined(__BIONIC__)

#include <sys/syscall.h>
#include <unistd.h>

#include <cerrno>
#include <cstring>
#include <mutex>
#include <new>

#include "berberis/base/bit_util.h"
#include "berberis/base/checks.h"
#include "berberis/base/gettid.h"
#include "berberis/base/mmap.h"

#include "scoped_signal_blocker.h"

namespace berberis {

namespace {

// Records are mmap'ed, not malloc'ed: a thread can be attached from a host signal handler.
const size_t kRecordMmapSize = AlignUpPageSize(sizeof(BionicHostThread));

// Lifetime. A record must outlive every guest instruction its thread runs, and guest pthread key
// and thread_local destructors run *during* host thread exit, in an order we don't control. So the
// exit hook never frees: it only marks the record. Memory is released
//  - by the guest's pthread_join, for threads the guest created joinable, or
//  - by a later Reap(), once the kernel reports the thread itself gone.
std::mutex g_lock;
BionicPthreadInternal* g_live = nullptr;  // linked through next/prev, as bionic's g_thread_list
BionicHostThread* g_dead = nullptr;       // exited, not joinable, thread may still be finishing
pthread_key_t g_exit_key;
pthread_once_t g_exit_key_once = PTHREAD_ONCE_INIT;

thread_local BionicHostThread* t_current = nullptr;

BionicHostThread* FromInternal(BionicPthreadInternal* thread) {
  return reinterpret_cast<BionicHostThread*>(thread);
}

void Link(BionicHostThread* record) {
  record->thread.next = g_live;
  record->thread.prev = nullptr;
  if (g_live != nullptr) {
    g_live->prev = &record->thread;
  }
  g_live = &record->thread;
}

void Unlink(BionicHostThread* record) {
  if (record->thread.next != nullptr) {
    record->thread.next->prev = record->thread.prev;
  }
  if (record->thread.prev != nullptr) {
    record->thread.prev->next = record->thread.next;
  } else if (g_live == &record->thread) {
    g_live = record->thread.next;
  }
  record->thread.next = record->thread.prev = nullptr;
}

bool IsThreadGone(pid_t tid) {
  return syscall(SYS_tgkill, getpid(), tid, 0) == -1 && errno == ESRCH;
}

// Free dead records whose thread has really finished. Call with g_lock held.
void Reap() {
  int saved_errno = errno;
  BionicHostThread** link = &g_dead;
  while (*link != nullptr) {
    BionicHostThread* record = *link;
    if (IsThreadGone(record->thread.tid)) {
      *link = record->next_dead;
      MunmapOrDie(record, kRecordMmapSize);
    } else {
      link = &record->next_dead;
    }
  }
  errno = saved_errno;
}

void OnHostThreadExit(void* arg) {
  auto* record = static_cast<BionicHostThread*>(arg);
  ScopedSignalBlocker signal_blocker;
  std::lock_guard<std::mutex> guard(g_lock);
  Reap();
  record->exited = true;
  if (!record->joinable) {
    Unlink(record);
    record->next_dead = g_dead;
    g_dead = record;
  }
  // t_current stays set: guest destructors may still run on this thread.
}

void CreateExitKey() {
  CHECK_EQ(0, pthread_key_create(&g_exit_key, OnHostThreadExit));
}

}  // namespace

BionicHostThread* CurrentBionicHostThread() {
  if (t_current != nullptr) {
    return t_current;
  }

  ScopedSignalBlocker signal_blocker;
  pthread_once(&g_exit_key_once, CreateExitKey);

  // Fresh anonymous pages: everything starts zeroed, which is what bionic expects of a new
  // pthread_internal_t / bionic_tls.
  auto* record = static_cast<BionicHostThread*>(MmapOrDie(kRecordMmapSize));
  record->thread.tid = GettidSyscall();
  record->thread.cached_pid = getpid();
  record->thread.bionic_tls = record->bionic_tls;
  void* libgen_buffers = record->libgen_buffers;
  memcpy(record->bionic_tls + kBionicTlsLibgenBuffersPtrOffset, &libgen_buffers, sizeof(void*));
  // bionic: "main thread" == no start routine. Any non-null value marks the others.
  if (record->thread.tid != getpid()) {
    record->thread.start_routine = record;
  }
  record->host = pthread_self();

  {
    std::lock_guard<std::mutex> guard(g_lock);
    Reap();
    Link(record);
  }
  CHECK_EQ(0, pthread_setspecific(g_exit_key, record));
  t_current = record;
  return record;
}

BionicHostThread* AdoptCurrentBionicHostThreadForGuest() {
  BionicHostThread* record = CurrentBionicHostThread();
  pthread_attr_t attr;
  int detach_state = PTHREAD_CREATE_JOINABLE;
  CHECK_EQ(0, pthread_getattr_np(pthread_self(), &attr));
  CHECK_EQ(0, pthread_attr_getdetachstate(&attr, &detach_state));
  pthread_attr_destroy(&attr);
  ScopedSignalBlocker signal_blocker;
  std::lock_guard<std::mutex> guard(g_lock);
  record->joinable = detach_state == PTHREAD_CREATE_JOINABLE;
  if (!record->joinable) {
    record->thread.attr.flags |= kBionicAttrFlagDetached;
  }
  return record;
}

BionicHostThread* FindBionicHostThread(void* guest_pthread) {
  ScopedSignalBlocker signal_blocker;
  std::lock_guard<std::mutex> guard(g_lock);
  for (BionicPthreadInternal* thread = g_live; thread != nullptr; thread = thread->next) {
    if (thread == guest_pthread) {
      return FromInternal(thread);
    }
  }
  return nullptr;
}

void ReleaseJoinedBionicHostThread(BionicHostThread* record) {
  ScopedSignalBlocker signal_blocker;
  std::lock_guard<std::mutex> guard(g_lock);
  Unlink(record);
  MunmapOrDie(record, kRecordMmapSize);
}

void DetachBionicHostThread(BionicHostThread* record) {
  ScopedSignalBlocker signal_blocker;
  std::lock_guard<std::mutex> guard(g_lock);
  if (!record->joinable) {
    return;
  }
  record->joinable = false;
  record->thread.attr.flags |= kBionicAttrFlagDetached;
  if (record->exited) {
    Unlink(record);
    record->next_dead = g_dead;
    g_dead = record;
  }
}

void ResetBionicHostThreadsAfterFork() {
  // The lock may have been held by a thread that does not exist in the child.
  new (&g_lock) std::mutex();
  BionicHostThread* record = t_current;
  // Other threads' records stay mapped (the guest may still hold pointers into them) but are no
  // longer live handles.
  g_live = nullptr;
  g_dead = nullptr;
  if (record != nullptr) {
    record->thread.next = record->thread.prev = nullptr;
    record->thread.tid = GettidSyscall();
    record->thread.cached_pid = getpid();
    record->host = pthread_self();
    g_live = &record->thread;
  }
}

}  // namespace berberis

#endif  // !defined(__BIONIC__)
