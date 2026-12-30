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

// What an arm64 guest reads of its own process where the host kernel would describe the PC:
// its memory map, auxiliary vector and uname.

#ifndef BERBERIS_KERNEL_API_GUEST_PROC_VIEW_H_
#define BERBERIS_KERNEL_API_GUEST_PROC_VIEW_H_

#include <sys/utsname.h>

#include <cstddef>
#include <cstdint>
#include <string_view>

namespace berberis {

enum class GuestProcFile { kNone, kMaps, kSmaps, kAuxv };

// Which of this process's own /proc files `path` opens, however it is spelled.
GuestProcFile ClassifyGuestProcFile(int dirfd, const char* path, int host_flags);

// The run of equal guest executability at `start`, at most `size` bytes.
struct ExecRegion {
  bool exec;
  size_t size;
};
using ExecRegionQuery = ExecRegion (*)(void* context, uintptr_t start, size_t size);
using ViewSink = void (*)(void* context, const char* data, size_t size);

// Writes the guest's view of `host` (maps or smaps text) to `sink`. Allocates nothing.
void WriteGuestProcMaps(std::string_view host,
                        ExecRegionQuery query,
                        void* query_context,
                        ViewSink sink,
                        void* sink_context);

// Records the auxiliary vector the guest was started with.
void SetGuestAuxv(const uint64_t* auxv, size_t bytes);
// A memfd holding it, or -1 when none was recorded.
int OpenGuestAuxv();

// The host process's uname(2), which answers with the device's kernel.
using HostUname = int (*)(struct utsname*);
void SetGuestHostUname(HostUname host_uname);
// uname(2) for the guest: 0, or -1 with errno.
int GuestUname(struct utsname* out);

}  // namespace berberis

#endif  // BERBERIS_KERNEL_API_GUEST_PROC_VIEW_H_
