// Host test of glibc_host/kernel_api/guest_proc_view.cc, without the translator.

#include <fcntl.h>
#include <sys/auxv.h>
#include <sys/syscall.h>
#include <unistd.h>

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iterator>
#include <string>

#include "berberis/kernel_api/guest_proc_view.h"

using berberis::ExecRegion;
using berberis::GuestProcFile;

namespace {

int failures = 0;

void Check(bool ok, const char* what, const std::string& got = "") {
  if (!ok) {
    ++failures;
    fprintf(stderr, "FAIL: %s\n%s\n", what, got.c_str());
  }
}

struct Code {
  uint64_t start;
  uint64_t end;
};

// Guest code lies in [code->start, code->end).
ExecRegion Query(void* context, uintptr_t start, size_t size) {
  const auto* code = static_cast<const Code*>(context);
  if (start >= code->start && start < code->end) {
    return {true, static_cast<size_t>(std::min<uint64_t>(size, code->end - start))};
  }
  if (start < code->start) {
    return {false, static_cast<size_t>(std::min<uint64_t>(size, code->start - start))};
  }
  return {false, size};
}

void Append(void* context, const char* data, size_t size) {
  static_cast<std::string*>(context)->append(data, size);
}

std::string View(const std::string& host, Code code = {0, 0}) {
  std::string out;
  berberis::WriteGuestProcMaps(host, Query, &code, Append, &out);
  return out;
}

std::string Line(const char* head, const char* name) {
  std::string line = head;
  line += ' ';
  if (*name != '\0') {
    while (line.size() < 72) line += ' ';
    line += ' ';
    line += name;
  }
  return line + '\n';
}

void Names() {
  struct Case {
    const char* host;
    const char* guest;
  };
  const Case cases[] = {
      {"/data/app/a/lib/arm64/libx.so", "/data/app/a/lib/arm64/libx.so"},
      {"/system/lib64/arm64/libc.so", "/system/lib64/arm64/libc.so"},
      {"/system_ext/framework/x.jar", "/system_ext/framework/x.jar"},
      {"/dev/ashmem (deleted)", "/dev/ashmem (deleted)"},
      {"/storage/emulated/0/f", "/storage/emulated/0/f"},
      {"/memfd:jit-cache (deleted)", "/memfd:jit-cache (deleted)"},
      {"[anon:scudo:primary]", "[anon:scudo:primary]"},
      {"[stack]", "[stack]"},
      {"/system/bin/arm64/linker64", "/apex/com.android.runtime/bin/linker64"},
      {"/usr/lib64/libc.so.6", ""},
      {"/home/u/.droiduin/components/arm64-bridge/1/lib/libberberis_proxy_libc.so", ""},
      {"[vdso]", ""},
  };
  for (const Case& c : cases) {
    const char* head = "7f0000000000-7f0000001000 r--p 00000000 fd:00 42";
    const std::string got = View(Line(head, c.host));
    Check(got == Line(head, c.guest), c.host, got);
  }
  const std::string omitted =
      View(Line("ffffffffff600000-ffffffffff601000 --xp 00000000 00:00 0", "[vsyscall]") +
           Line("7f0000000000-7f0000001000 r-xp 00000000 fd:00 7",
                "/apex/com.android.runtime/bin/linker64"));
  Check(omitted.empty(), "x86 mappings are omitted", omitted);
}

void Splits() {
  const char* lib = "/system/lib64/arm64/libc.so";
  // The guest code is the middle page of a mapping the host holds read-only.
  const std::string got = View(Line("10000-13000 r--p 00004000 fd:00 42", lib), {0x11000, 0x12000});
  Check(got == Line("00010000-00011000 r--p 00004000 fd:00 42", lib) +
                   Line("00011000-00012000 r-xp 00005000 fd:00 42", lib) +
                   Line("00012000-00013000 r--p 00006000 fd:00 42", lib),
        "split pieces keep their file offsets",
        got);
  const std::string anon = View(Line("10000-12000 rw-p 00000000 00:00 0", ""), {0x11000, 0x12000});
  Check(anon == Line("00010000-00011000 rw-p 00000000 00:00 0", "") +
                    Line("00011000-00012000 rwxp 00000000 00:00 0", ""),
        "anonymous pieces have no offset",
        anon);
}

void Smaps() {
  const std::string details =
      "Size:                 12 kB\n"
      "KernelPageSize:        4 kB\n"
      "Rss:                  12 kB\n"
      "VmFlags: rd mr mw me\n";
  const std::string piece =
      "Size:                  4 kB\n"
      "KernelPageSize:        4 kB\n"
      "Rss:                   4 kB\n"
      "VmFlags: rd mr mw me\n";
  const char* lib = "/usr/lib64/libx.so";
  const std::string host = Line("00010000-00013000 r--p 00000000 fd:00 42", lib) + details;
  const std::string whole = View(host);
  Check(whole == Line("00010000-00013000 r--p 00000000 fd:00 42", "") + details,
        "an unsplit smaps block keeps its details",
        whole);
  const std::string split = View(host, {0x10000, 0x11000});
  Check(split == Line("00010000-00011000 r-xp 00000000 fd:00 42", "") + piece +
                     Line("00011000-00013000 r--p 00001000 fd:00 42", "") +
                     "Size:                  8 kB\n"
                     "KernelPageSize:        4 kB\n"
                     "Rss:                   8 kB\n"
                     "VmFlags: rd mr mw me\n",
        "each smaps piece has a block of its size",
        split);
}

// Larger than the output buffer, against this process's own files.
void Real() {
  std::ifstream file("/proc/self/maps");
  const std::string host((std::istreambuf_iterator<char>(file)), {});
  std::string big;
  while (big.size() < 20000) big += host;
  const std::string got = View(big);
  Check(!got.empty() && got.find("/usr/") == std::string::npos, "no host paths", got.substr(0, 500));
}

GuestProcFile Classify(const std::string& path, int flags = O_RDONLY, int dirfd = AT_FDCWD) {
  return berberis::ClassifyGuestProcFile(dirfd, path.c_str(), flags);
}

void Classifies() {
  const std::string pid = std::to_string(getpid());
  const std::string tid = std::to_string(syscall(SYS_gettid));
  for (const std::string& dir : {std::string("/proc/self"),
                                 std::string("/proc/thread-self"),
                                 "/proc/" + pid,
                                 "/proc/self/task/" + tid,
                                 "/proc/" + pid + "/task/" + tid}) {
    Check(Classify(dir + "/maps") == GuestProcFile::kMaps, "maps", dir);
    Check(Classify(dir + "/smaps") == GuestProcFile::kSmaps, "smaps", dir);
    Check(Classify(dir + "/auxv") == GuestProcFile::kAuxv, "auxv", dir);
  }
  const int self = open("/proc/self", O_PATH | O_DIRECTORY);
  Check(Classify("maps", O_RDONLY, self) == GuestProcFile::kMaps, "relative to a /proc dir");
  close(self);
  char dir[] = "/tmp/proc-view-XXXXXX";
  Check(mkdtemp(dir) != nullptr, "mkdtemp");
  const std::string link = std::string(dir) + "/link";
  Check(symlink("/proc/self/maps", link.c_str()) == 0, "symlink");
  Check(Classify(link) == GuestProcFile::kMaps, "through a link");
  Check(Classify(link, O_RDONLY | O_NOFOLLOW) == GuestProcFile::kNone, "a link not followed");
  unlink(link.c_str());
  rmdir(dir);
  errno = 1234;
  for (const char* other : {"/proc/1/maps", "/proc/self/status", "/proc/cpuinfo", "/etc/hosts",
                            "/nonexistent", "maps"}) {
    Check(Classify(other) == GuestProcFile::kNone, "not this process's view", other);
  }
  Check(errno == 1234, "errno is kept");
  Check(berberis::ClassifyGuestProcFile(AT_FDCWD, reinterpret_cast<const char*>(1), O_RDONLY) ==
            GuestProcFile::kNone,
        "a bad pointer");
}

void Auxv() {
  Check(berberis::OpenGuestAuxv() == -1, "no auxv before one is recorded");
  const uint64_t auxv[] = {AT_HWCAP, 0x9fb, AT_NULL, 0};
  berberis::SetGuestAuxv(auxv, sizeof(auxv));
  const int fd = berberis::OpenGuestAuxv();
  uint64_t read_back[4] = {};
  Check(read(fd, read_back, sizeof(read_back)) == sizeof(read_back) &&
            memcmp(read_back, auxv, sizeof(auxv)) == 0,
        "the recorded auxv");
  close(fd);
}

int DeviceUname(struct utsname* out) {
  if (uname(out) != 0) return -1;
  strcpy(out->release, "6.6.30-android15");
  return 0;
}

void Uname() {
  struct utsname name;
  Check(berberis::GuestUname(&name) == 0 && strcmp(name.machine, "aarch64") == 0, "machine");
  berberis::SetGuestHostUname(DeviceUname);
  Check(berberis::GuestUname(&name) == 0 && strcmp(name.machine, "aarch64") == 0 &&
            strcmp(name.release, "6.6.30-android15") == 0,
        "the host process's kernel",
        name.release);
}

}  // namespace

int main() {
  Names();
  Splits();
  Smaps();
  Real();
  Classifies();
  Auxv();
  Uname();
  if (failures != 0) {
    return 1;
  }
  puts("guest_proc_view: ok");
  return 0;
}
