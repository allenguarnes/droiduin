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

#include "berberis/guest_os_primitives/guest_ending.h"

#include <fcntl.h>
#include <unistd.h>

#include <cstdio>
#include <cstdlib>
#include <cstring>

namespace berberis {

namespace {

// Where a guest address is: the file mapped there and the address's offset from where that
// file's first segment is mapped, and whether the mapping can be read.
struct Place {
  char file[64] = "";
  uintptr_t offset = 0;
  bool readable = false;
};

// Finds `addr` in /proc/self/maps, read with plain read(2) into a fixed buffer.
bool Locate(uintptr_t addr, Place* place) {
  int fd = open("/proc/self/maps", O_RDONLY | O_CLOEXEC);
  if (fd < 0) return false;
  char line[512];
  size_t len = 0;
  char buf[4096];
  // The file whose mappings are being passed, and where its offset 0 is mapped.
  char file[sizeof(place->file)] = "";
  uintptr_t base = 0;
  bool found = false;
  ssize_t n;
  while (!found && (n = read(fd, buf, sizeof(buf))) > 0) {
    for (ssize_t i = 0; i < n && !found; i++) {
      if (buf[i] != '\n') {
        if (len < sizeof(line) - 1) line[len++] = buf[i];
        continue;
      }
      line[len] = '\0';
      len = 0;
      // start-end perms offset dev inode [path]
      char* end;
      uintptr_t start = strtoul(line, &end, 16);
      if (*end != '-') continue;
      uintptr_t stop = strtoul(end + 1, &end, 16);
      if (*end != ' ') continue;
      const char* perms = end + 1;
      uintptr_t offset = strtoul(perms + 5, nullptr, 16);
      const char* path = strchr(line, '/');
      const char* name = path == nullptr ? "" : strrchr(path, '/') + 1;
      if (path != nullptr && (offset == 0 || strncmp(name, file, sizeof(file) - 1) != 0)) {
        snprintf(file, sizeof(file), "%s", name);
        base = start - offset;
      }
      if (addr < start || addr >= stop) continue;
      found = true;
      place->readable = perms[0] == 'r';
      if (path != nullptr) {
        memcpy(place->file, file, sizeof(file));
        place->offset = addr - base;
      } else {
        place->file[0] = '\0';
        place->offset = addr;
      }
    }
  }
  close(fd);
  return found;
}

size_t Append(char* text, size_t size, size_t used, const char* prefix, const Place& place) {
  if (used >= size) return used;
  int n = place.file[0] != '\0'
              ? snprintf(text + used, size - used, "%s%s+0x%zx\n", prefix, place.file, place.offset)
              : snprintf(text + used, size - used, "%s0x%zx\n", prefix, place.offset);
  return n < 0 ? used : used + static_cast<size_t>(n);
}

}  // namespace

void ReportGuestEnding(const char* call, uintptr_t pc, uintptr_t lr, uintptr_t fp) {
  constexpr int kMaxFrames = 8;
  char text[1024];
  size_t used = 0;
  int frames = 0;
  // The guest libc's own frames (the system call, raise, abort) come first: skipped, unless
  // nothing follows them.
  Place libc;
  bool in_libc = true;
  auto frame = [&](uintptr_t addr) {
    Place place;
    // A return address is past its call, which may be its function's last instruction.
    if (addr == 0 || !Locate(addr - 1, &place)) return;
    if (in_libc && strcmp(place.file, "libc.so") == 0) {
      libc = place;
      return;
    }
    in_libc = false;
    if (frames == 0) {
      int n = snprintf(text, sizeof(text), "E/droiduin: process ended by %s at ", call);
      used = n < 0 ? 0 : static_cast<size_t>(n);
    }
    used = Append(text, sizeof(text), used, frames == 0 ? "" : "\tat ", place);
    frames++;
  };
  frame(pc == 0 ? 0 : pc + 1);
  frame(lr);
  // AArch64 frame records: the caller's frame pointer, then the return address. Each is read
  // only from readable memory further up the stack.
  for (int i = 0; i < 32 && frames < kMaxFrames; i++) {
    Place stack;
    if (fp == 0 || fp % 16 != 0 || !Locate(fp, &stack) || !stack.readable ||
        !Locate(fp + 15, &stack) || !stack.readable) {
      break;
    }
    const uintptr_t* record = reinterpret_cast<const uintptr_t*>(fp);
    frame(record[1]);
    if (record[0] <= fp) break;
    fp = record[0];
  }
  if (frames == 0) {
    int n = snprintf(text, sizeof(text), "E/droiduin: process ended by %s at ", call);
    used = n < 0 ? 0 : static_cast<size_t>(n);
    used = Append(text, sizeof(text), used, "", libc);
  }
  if (used >= sizeof(text)) {
    used = sizeof(text);
    text[used - 1] = '\n';
  }
  // One write, so no other thread's line splits it.
  [[maybe_unused]] ssize_t written = write(STDERR_FILENO, text, used);
}

}  // namespace berberis
