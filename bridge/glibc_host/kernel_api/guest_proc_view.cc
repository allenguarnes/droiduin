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

// No heap here: guests open these files from signal handlers.

#include "berberis/kernel_api/guest_proc_view.h"

#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#include <atomic>
#include <cerrno>
#include <cstdio>
#include <cstring>

namespace berberis {

namespace {

// Paths an Android process can name; keep in step with ANDROID_ROOTS in proc_view.rs.
constexpr std::string_view kAndroidPaths[] = {
    "/data/",    "/system/", "/system_ext/", "/apex/",    "/vendor/", "/product/",
    "/odm/",     "/dev/",    "/storage/",    "/sdcard/",  "/memfd:",
};
constexpr std::string_view kGuestLinker = "/system/bin/arm64/linker64";
// Where an arm64 phone has its linker; the sandbox links it to kGuestLinker.
constexpr std::string_view kDeviceLinker = "/apex/com.android.runtime/bin/linker64";
// The column the kernel starts a mapping's name at, less its separating space.
constexpr int kNameColumn = 72;

struct Mapping {
  uint64_t start;
  uint64_t end;
  uint64_t offset;
  uint64_t inode;
  std::string_view perms;
  std::string_view device;
  std::string_view name;
};

bool Number(std::string_view& text, unsigned base, uint64_t* out) {
  size_t length = 0;
  uint64_t value = 0;
  for (; length < text.size(); ++length) {
    const char c = text[length];
    unsigned digit = base;
    if (c >= '0' && c <= '9') {
      digit = c - '0';
    } else if (c >= 'a' && c <= 'f') {
      digit = c - 'a' + 10;
    }
    if (digit >= base) {
      break;
    }
    value = value * base + digit;
  }
  text.remove_prefix(length);
  *out = value;
  return length != 0;
}

bool Skip(std::string_view& text, char c) {
  if (text.empty() || text.front() != c) {
    return false;
  }
  text.remove_prefix(1);
  return true;
}

std::string_view Field(std::string_view& text) {
  const std::string_view field = text.substr(0, text.find(' '));
  text.remove_prefix(field.size());
  return field;
}

// A map line; false for an smaps detail line.
bool Parse(std::string_view line, Mapping* out) {
  if (!Number(line, 16, &out->start) || !Skip(line, '-') || !Number(line, 16, &out->end) ||
      !Skip(line, ' ')) {
    return false;
  }
  out->perms = Field(line);
  if (out->perms.size() != 4 || !Skip(line, ' ') || !Number(line, 16, &out->offset) ||
      !Skip(line, ' ')) {
    return false;
  }
  out->device = Field(line);
  if (!Skip(line, ' ') || !Number(line, 10, &out->inode)) {
    return false;
  }
  const size_t name = line.find_first_not_of(' ');
  out->name = name == std::string_view::npos ? std::string_view() : line.substr(name);
  return true;
}

// Mappings an arm64 Android process never has.
bool Omitted(const Mapping& mapping) {
  return mapping.name == "[vsyscall]" || mapping.name == kDeviceLinker;
}

// The name the guest sees: none for host files and for the host's own vDSO.
std::string_view GuestName(std::string_view name) {
  if (name == "[vdso]") {
    return {};
  }
  if (name.empty() || name.front() != '/') {
    return name;
  }
  if (name == kGuestLinker) {
    return kDeviceLinker;
  }
  for (std::string_view root : kAndroidPaths) {
    if (name.substr(0, root.size()) == root) {
      return name;
    }
  }
  return {};
}

class Output {
 public:
  Output(ViewSink sink, void* context) : sink_(sink), context_(context) {}
  ~Output() { Flush(); }
  Output(const Output&) = delete;
  Output& operator=(const Output&) = delete;

  void Append(std::string_view text) {
    while (!text.empty()) {
      const size_t room = sizeof(buffer_) - used_;
      const size_t count = text.size() < room ? text.size() : room;
      memcpy(buffer_ + used_, text.data(), count);
      used_ += count;
      text.remove_prefix(count);
      if (used_ == sizeof(buffer_)) {
        Flush();
      }
    }
  }

 private:
  void Flush() {
    if (used_ != 0) {
      sink_(context_, buffer_, used_);
      used_ = 0;
    }
  }

  ViewSink sink_;
  void* context_;
  size_t used_ = 0;
  char buffer_[4096];
};

void WriteHeader(Output& out, const Mapping& mapping, uint64_t start, uint64_t end, bool exec) {
  char perms[4];
  memcpy(perms, mapping.perms.data(), sizeof(perms));
  perms[2] = exec ? 'x' : '-';
  // A file mapping's offset advances with its address.
  const uint64_t offset =
      mapping.inode != 0 ? mapping.offset + (start - mapping.start) : mapping.offset;
  char head[160];
  const int length = snprintf(head,
                              sizeof(head),
                              "%08llx-%08llx %.4s %08llx %.*s %llu ",
                              static_cast<unsigned long long>(start),
                              static_cast<unsigned long long>(end),
                              perms,
                              static_cast<unsigned long long>(offset),
                              static_cast<int>(mapping.device.size()),
                              mapping.device.data(),
                              static_cast<unsigned long long>(mapping.inode));
  if (length <= 0 || static_cast<size_t>(length) >= sizeof(head)) {
    return;
  }
  out.Append({head, static_cast<size_t>(length)});
  const std::string_view name = GuestName(mapping.name);
  if (!name.empty()) {
    for (int column = length; column < kNameColumn; ++column) {
      out.Append(" ");
    }
    out.Append(" ");
    out.Append(name);
  }
  out.Append("\n");
}

// One smaps detail line of a piece of `kib` KiB: no size exceeds the piece's.
void WriteDetail(Output& out, std::string_view line, uint64_t kib) {
  constexpr std::string_view kUnit = " kB\n";
  const size_t colon = line.find(':');
  const size_t digits = colon == std::string_view::npos ? colon : line.find_first_not_of(' ', colon + 1);
  if (digits != std::string_view::npos && line.size() > kUnit.size() &&
      line.substr(line.size() - kUnit.size()) == kUnit) {
    std::string_view number = line.substr(digits, line.size() - kUnit.size() - digits);
    const int width = static_cast<int>(number.size());
    uint64_t value;
    const std::string_view key = line.substr(0, colon);
    if (Number(number, 10, &value) && number.empty() && (value > kib || key == "Size")) {
      char text[32];
      const int length =
          snprintf(text, sizeof(text), "%*llu", width, static_cast<unsigned long long>(kib));
      if (length > 0) {
        out.Append(line.substr(0, digits));
        out.Append({text, static_cast<size_t>(length)});
        out.Append(kUnit);
        return;
      }
    }
  }
  out.Append(line);
}

// The pieces of one host mapping, split where guest executability changes.
void WriteMapping(Output& out,
                  const Mapping& mapping,
                  std::string_view details,
                  ExecRegionQuery query,
                  void* context) {
  for (uint64_t start = mapping.start; start < mapping.end;) {
    const uint64_t left = mapping.end - start;
    const ExecRegion region = query(context, start, left);
    const uint64_t size = region.size == 0 || region.size > left ? left : region.size;
    WriteHeader(out, mapping, start, start + size, region.exec);
    const bool split = size != mapping.end - mapping.start;
    if (!split) {
      out.Append(details);
    } else {
      for (std::string_view rest = details; !rest.empty();) {
        const size_t newline = rest.find('\n');
        const size_t next = newline == std::string_view::npos ? rest.size() : newline + 1;
        WriteDetail(out, rest.substr(0, next), size / 1024);
        rest.remove_prefix(next);
      }
    }
    start += size;
  }
}

GuestProcFile Classify(int dirfd, const char* path, int host_flags) {
  struct stat file;
  struct stat proc;
  if (fstatat(dirfd, path, &file, 0) != 0 || stat("/proc/self", &proc) != 0 ||
      file.st_dev != proc.st_dev) {
    return GuestProcFile::kNone;
  }
  // The kernel's own name for the file resolves dirfd, links and thread-self.
  const int fd = openat(dirfd, path, O_PATH | O_CLOEXEC | (host_flags & O_NOFOLLOW));
  if (fd < 0) {
    return GuestProcFile::kNone;
  }
  char link[32];
  snprintf(link, sizeof(link), "/proc/self/fd/%d", fd);
  char target[96];
  const ssize_t length = readlink(link, target, sizeof(target));
  close(fd);
  char self[16];
  const ssize_t self_length = readlink("/proc/self", self, sizeof(self));
  if (length <= 0 || static_cast<size_t>(length) >= sizeof(target) || self_length <= 0) {
    return GuestProcFile::kNone;
  }
  std::string_view name(target, length);
  constexpr std::string_view kProc = "/proc/";
  if (name.substr(0, kProc.size()) != kProc) {
    return GuestProcFile::kNone;
  }
  name.remove_prefix(kProc.size());
  const std::string_view pid(self, self_length);
  if (name.substr(0, pid.size()) != pid) {
    return GuestProcFile::kNone;
  }
  name.remove_prefix(pid.size());
  if (!Skip(name, '/')) {
    return GuestProcFile::kNone;
  }
  constexpr std::string_view kTask = "task/";
  if (name.substr(0, kTask.size()) == kTask) {
    name.remove_prefix(kTask.size());
    uint64_t tid;
    if (!Number(name, 10, &tid) || !Skip(name, '/')) {
      return GuestProcFile::kNone;
    }
  }
  if (name == "maps") {
    return GuestProcFile::kMaps;
  }
  if (name == "smaps") {
    return GuestProcFile::kSmaps;
  }
  if (name == "auxv") {
    return GuestProcFile::kAuxv;
  }
  return GuestProcFile::kNone;
}

// Written once, before any guest thread runs.
uint64_t g_auxv[64];
size_t g_auxv_bytes = 0;

std::atomic<HostUname> g_host_uname{nullptr};

}  // namespace

GuestProcFile ClassifyGuestProcFile(int dirfd, const char* path, int host_flags) {
  const int saved_errno = errno;
  const GuestProcFile file = Classify(dirfd, path, host_flags);
  errno = saved_errno;
  return file;
}

void WriteGuestProcMaps(std::string_view host,
                        ExecRegionQuery query,
                        void* query_context,
                        ViewSink sink,
                        void* sink_context) {
  Output out(sink, sink_context);
  Mapping mapping{};
  bool pending = false;
  size_t details = 0;
  auto write = [&](size_t end) {
    if (pending) {
      WriteMapping(out, mapping, host.substr(details, end - details), query, query_context);
    }
  };
  for (size_t line = 0; line < host.size();) {
    const size_t newline = host.find('\n', line);
    const size_t next = newline == std::string_view::npos ? host.size() : newline + 1;
    Mapping found;
    if (Parse(host.substr(line, (newline == std::string_view::npos ? next : newline) - line),
              &found)) {
      write(line);
      mapping = found;
      pending = !Omitted(found);
      details = next;
    }
    line = next;
  }
  write(host.size());
}

void SetGuestAuxv(const uint64_t* auxv, size_t bytes) {
  if (bytes <= sizeof(g_auxv)) {
    memcpy(g_auxv, auxv, bytes);
    g_auxv_bytes = bytes;
  }
}

int OpenGuestAuxv() {
  if (g_auxv_bytes == 0) {
    return -1;
  }
  const int fd =
      static_cast<int>(syscall(SYS_memfd_create, "[guest /proc/self/auxv]", MFD_CLOEXEC));
  if (fd < 0) {
    return -1;
  }
  if (pwrite(fd, g_auxv, g_auxv_bytes, 0) != static_cast<ssize_t>(g_auxv_bytes)) {
    close(fd);
    return -1;
  }
  return fd;
}

void SetGuestHostUname(HostUname host_uname) {
  g_host_uname.store(host_uname);
}

int GuestUname(struct utsname* out) {
  struct utsname name;
  const HostUname host = g_host_uname.load();
  if ((host != nullptr ? host(&name) : uname(&name)) != 0) {
    return -1;
  }
  memset(name.machine, 0, sizeof(name.machine));
  memcpy(name.machine, "aarch64", sizeof("aarch64"));
  *out = name;
  return 0;
}

}  // namespace berberis
