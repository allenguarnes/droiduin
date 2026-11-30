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

// Host signal actions on a glibc host that shares its process with a JVM (base/host_signal.h).
// HotSpot handles SIGSEGV, SIGBUS, SIGFPE, SIGILL and SIGTRAP itself (implicit null checks,
// safepoint polls, stack banging) and must see its own faults first, as ART's sigchain sees
// them first on Android. So every action Berberis sets on the host (its fault handlers, the
// claimed guest actions) goes through the host's sigaction, which chains it behind the JVM's
// handler, and the signals the host claims stay unblocked when the guest blocks them. Without
// a host (the program runner, the tests) actions are installed directly.

#include "berberis/base/host_signal.h"

#if !defined(__BIONIC__)

#include <atomic>

extern "C" int __sigaction(int sig, const struct sigaction* act, struct sigaction* old);

namespace berberis {

namespace {

std::atomic<HostSigactionFn> g_host_sigaction{nullptr};
std::atomic<uint64_t> g_unblockable{0};

}  // namespace

void SetHostSignalChain(HostSigactionFn sigaction_fn, uint64_t unblockable) {
  g_unblockable.store(unblockable, std::memory_order_relaxed);
  g_host_sigaction.store(sigaction_fn, std::memory_order_release);
}

int HostSigactionChained(int sig, const struct sigaction* act, struct sigaction* old) {
  HostSigactionFn fn = g_host_sigaction.load(std::memory_order_acquire);
  return fn != nullptr ? fn(sig, act, old) : __sigaction(sig, act, old);
}

uint64_t HostUnblockableSignals() {
  return g_unblockable.load(std::memory_order_relaxed);
}

}  // namespace berberis

#endif  // !defined(__BIONIC__)
