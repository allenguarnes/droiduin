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

#ifndef DROIDUIN_GLIBC_HOST_PROXY_LIBC_HOST_PROCESS_H_
#define DROIDUIN_GLIBC_HOST_PROXY_LIBC_HOST_PROCESS_H_

#include "berberis/proxy_loader/proxy_library_builder.h"

namespace berberis {

// The host process's own function for the bionic libc function `name`, when it serves one with
// bionic's LP64 ABI (Droiduin's NDK shim: system properties, name resolution, the allocator);
// null in a process without one (the standalone program runner), where the proxy's own
// implementation answers. Resolve once per function: the answer never changes.
template <typename Func>
Func HostProcessFunction(const char* name) {
  return reinterpret_cast<Func>(ProxyHostSymbol("libc.so", name));
}

}  // namespace berberis

#endif  // DROIDUIN_GLIBC_HOST_PROXY_LIBC_HOST_PROCESS_H_
