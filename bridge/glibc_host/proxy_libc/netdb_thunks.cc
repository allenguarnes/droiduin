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

// Guest (bionic ABI) name resolution served by glibc's resolver.
//
// What differs between the two (bionic/libc/include/netdb.h vs glibc <netdb.h>):
//  - struct addrinfo: bionic has ai_canonname before ai_addr, glibc the reverse;
//  - AI_* and NI_* flag bits, and EAI_* codes (bionic positive, glibc negative).
// Results are copied into guest-layout nodes owned by this file, so freeaddrinfo() never hands a
// glibc list to the guest. sockaddr and hostent are identical on both sides (kernel layouts).
// A host process with these functions in bionic's ABI (Droiduin's NDK shim) serves getaddrinfo,
// freeaddrinfo and getnameinfo instead, so the guest resolves names as its native code does.

#include "netdb_thunks.h"

#include <netdb.h>
#include <sys/socket.h>

#include <cerrno>
#include <cstdlib>
#include <cstring>

#include "berberis/guest_os_primitives/bionic_host_thread.h"
#include "host_process.h"

namespace berberis {

namespace {

// The host process's resolver functions with bionic's ABI, when it has them (host_process.h):
// they translate addrinfo, flags and codes themselves, so the guest's arguments and results pass
// through as they are. Results of one side are freed by the same side.
struct HostNetdb {
  using GetAddrInfo = int (*)(const char*, const char*, const BionicAddrinfo*, BionicAddrinfo**);
  using FreeAddrInfo = void (*)(BionicAddrinfo*);
  using GetNameInfo = int (*)(const sockaddr*, socklen_t, char*, size_t, char*, size_t, int);
  GetAddrInfo getaddrinfo = HostProcessFunction<GetAddrInfo>("getaddrinfo");
  FreeAddrInfo freeaddrinfo = HostProcessFunction<FreeAddrInfo>("freeaddrinfo");
  GetNameInfo getnameinfo = HostProcessFunction<GetNameInfo>("getnameinfo");
};

const HostNetdb& Host() {
  static const HostNetdb host;
  return host;
}

constexpr int kBionicAiPassive = 0x1;
constexpr int kBionicAiCanonname = 0x2;
constexpr int kBionicAiNumerichost = 0x4;
constexpr int kBionicAiNumericserv = 0x8;
constexpr int kBionicAiAll = 0x100;
constexpr int kBionicAiV4mappedCfg = 0x200;
constexpr int kBionicAiAddrconfig = 0x400;
constexpr int kBionicAiV4mapped = 0x800;

constexpr int kBionicNiNofqdn = 0x1;
constexpr int kBionicNiNumerichost = 0x2;
constexpr int kBionicNiNamereqd = 0x4;
constexpr int kBionicNiNumericserv = 0x8;
constexpr int kBionicNiDgram = 0x10;

enum BionicEai {
  kBionicEaiAddrfamily = 1,
  kBionicEaiAgain = 2,
  kBionicEaiBadflags = 3,
  kBionicEaiFail = 4,
  kBionicEaiFamily = 5,
  kBionicEaiMemory = 6,
  kBionicEaiNodata = 7,
  kBionicEaiNoname = 8,
  kBionicEaiService = 9,
  kBionicEaiSocktype = 10,
  kBionicEaiSystem = 11,
  kBionicEaiBadhints = 12,
  kBionicEaiProtocol = 13,
  kBionicEaiOverflow = 14,
};

int ToBionicEai(int host_error) {
  switch (host_error) {
    case 0:
      return 0;
    case EAI_AGAIN:
      return kBionicEaiAgain;
    case EAI_BADFLAGS:
      return kBionicEaiBadflags;
    case EAI_FAIL:
      return kBionicEaiFail;
    case EAI_FAMILY:
      return kBionicEaiFamily;
    case EAI_MEMORY:
      return kBionicEaiMemory;
    case EAI_NODATA:
      return kBionicEaiNodata;
    case EAI_NONAME:
      return kBionicEaiNoname;
    case EAI_SERVICE:
      return kBionicEaiService;
    case EAI_SOCKTYPE:
      return kBionicEaiSocktype;
    case EAI_SYSTEM:
      // The guest reads its own errno next.
      CurrentBionicHostThread()->thread.errno_value = errno;
      return kBionicEaiSystem;
    case EAI_ADDRFAMILY:
      return kBionicEaiAddrfamily;
    case EAI_OVERFLOW:
      return kBionicEaiOverflow;
    default:
      return kBionicEaiFail;
  }
}

int ToHostAiFlags(int flags) {
  int host = 0;
  host |= (flags & kBionicAiPassive) ? AI_PASSIVE : 0;
  host |= (flags & kBionicAiCanonname) ? AI_CANONNAME : 0;
  host |= (flags & kBionicAiNumerichost) ? AI_NUMERICHOST : 0;
  host |= (flags & kBionicAiNumericserv) ? AI_NUMERICSERV : 0;
  host |= (flags & kBionicAiAll) ? AI_ALL : 0;
  host |= (flags & kBionicAiAddrconfig) ? AI_ADDRCONFIG : 0;
  // AI_V4MAPPED_CFG: "V4MAPPED if the kernel supports it"; Linux always does.
  host |= (flags & (kBionicAiV4mapped | kBionicAiV4mappedCfg)) ? AI_V4MAPPED : 0;
  return host;
}

// One malloc block per node: the node, then its address, then its canonical name.
BionicAddrinfo* CopyResult(const addrinfo* host, int guest_flags) {
  BionicAddrinfo* head = nullptr;
  BionicAddrinfo** tail = &head;
  for (; host != nullptr; host = host->ai_next) {
    size_t name_size = host->ai_canonname != nullptr ? strlen(host->ai_canonname) + 1 : 0;
    size_t addr_size = (host->ai_addrlen + 7u) & ~7u;
    auto* node =
        static_cast<BionicAddrinfo*>(calloc(1, sizeof(BionicAddrinfo) + addr_size + name_size));
    if (node == nullptr) {
      DoThunk_freeaddrinfo(head);
      return nullptr;
    }
    char* extra = reinterpret_cast<char*>(node + 1);
    node->ai_flags = guest_flags;
    node->ai_family = host->ai_family;
    node->ai_socktype = host->ai_socktype;
    node->ai_protocol = host->ai_protocol;
    node->ai_addrlen = host->ai_addrlen;
    if (host->ai_addr != nullptr) {
      node->ai_addr = reinterpret_cast<sockaddr*>(extra);
      memcpy(node->ai_addr, host->ai_addr, host->ai_addrlen);
    }
    if (name_size != 0) {
      node->ai_canonname = extra + addr_size;
      memcpy(node->ai_canonname, host->ai_canonname, name_size);
    }
    *tail = node;
    tail = &node->ai_next;
  }
  return head;
}

}  // namespace

int DoThunk_getaddrinfo(const char* node,
                        const char* service,
                        const BionicAddrinfo* hints,
                        BionicAddrinfo** result) {
  if (Host().getaddrinfo != nullptr) {
    int error = Host().getaddrinfo(node, service, hints, result);
    if (error == kBionicEaiSystem) {
      CurrentBionicHostThread()->thread.errno_value = errno;
    }
    return error;
  }
  addrinfo host_hints{};
  int guest_flags = 0;
  if (hints != nullptr) {
    // bionic rejects hints carrying anything but flags/family/socktype/protocol.
    if (hints->ai_addrlen != 0 || hints->ai_canonname != nullptr || hints->ai_addr != nullptr ||
        hints->ai_next != nullptr) {
      return kBionicEaiBadhints;
    }
    guest_flags = hints->ai_flags;
    host_hints.ai_flags = ToHostAiFlags(hints->ai_flags);
    host_hints.ai_family = hints->ai_family;
    host_hints.ai_socktype = hints->ai_socktype;
    host_hints.ai_protocol = hints->ai_protocol;
  }
  addrinfo* host_result = nullptr;
  int error = getaddrinfo(node, service, hints != nullptr ? &host_hints : nullptr, &host_result);
  if (error != 0) {
    return ToBionicEai(error);
  }
  *result = CopyResult(host_result, guest_flags);
  bool copied = *result != nullptr || host_result == nullptr;
  freeaddrinfo(host_result);
  return copied ? 0 : kBionicEaiMemory;
}

// Network selection (netid, fwmark, per-uid DNS) is an Android netd concept; the host has one
// resolver configuration, so these resolve exactly like getaddrinfo.
int DoThunk_android_getaddrinfofornet(const char* node,
                                      const char* service,
                                      const BionicAddrinfo* hints,
                                      unsigned /* netid */,
                                      unsigned /* mark */,
                                      BionicAddrinfo** result) {
  return DoThunk_getaddrinfo(node, service, hints, result);
}

int DoThunk_android_getaddrinfofornetcontext(const char* node,
                                             const char* service,
                                             const BionicAddrinfo* hints,
                                             const void* /* android_net_context */,
                                             BionicAddrinfo** result) {
  return DoThunk_getaddrinfo(node, service, hints, result);
}

void DoThunk_freeaddrinfo(BionicAddrinfo* info) {
  if (Host().freeaddrinfo != nullptr) {
    Host().freeaddrinfo(info);
    return;
  }
  while (info != nullptr) {
    BionicAddrinfo* next = info->ai_next;
    free(info);
    info = next;
  }
}

const char* DoThunk_gai_strerror(int error) {
  // bionic/libc/dns/net/getaddrinfo.c ai_errlist.
  static const char* const kMessages[] = {
      "Success",
      "Address family for hostname not supported",
      "Temporary failure in name resolution",
      "Invalid value for ai_flags",
      "Non-recoverable failure in name resolution",
      "ai_family not supported",
      "Memory allocation failure",
      "No address associated with hostname",
      "hostname nor servname provided, or not known",
      "servname not supported for ai_socktype",
      "ai_socktype not supported",
      "System error returned in errno",
      "Invalid value for hints",
      "Resolved protocol is unknown",
      "Argument buffer overflow",
  };
  if (error < 0 || error > kBionicEaiOverflow) {
    return "Unknown error";
  }
  return kMessages[error];
}

int DoThunk_getnameinfo(const sockaddr* addr,
                        socklen_t addr_len,
                        char* host,
                        size_t host_len,
                        char* service,
                        size_t service_len,
                        int flags) {
  if (Host().getnameinfo != nullptr) {
    int error = Host().getnameinfo(addr, addr_len, host, host_len, service, service_len, flags);
    if (error == kBionicEaiSystem) {
      CurrentBionicHostThread()->thread.errno_value = errno;
    }
    return error;
  }
  int host_flags = 0;
  host_flags |= (flags & kBionicNiNofqdn) ? NI_NOFQDN : 0;
  host_flags |= (flags & kBionicNiNumerichost) ? NI_NUMERICHOST : 0;
  host_flags |= (flags & kBionicNiNamereqd) ? NI_NAMEREQD : 0;
  host_flags |= (flags & kBionicNiNumericserv) ? NI_NUMERICSERV : 0;
  host_flags |= (flags & kBionicNiDgram) ? NI_DGRAM : 0;
  return ToBionicEai(
      getnameinfo(addr, addr_len, host, host_len, service, service_len, host_flags));
}

// struct hostent has the same layout on both sides. The result is glibc's static buffer, as the
// API specifies. h_errno is not carried over to the guest's (it lives in guest resolver state).
hostent* DoThunk_gethostbyname(const char* name) {
  return gethostbyname(name);
}

hostent* DoThunk_gethostbyaddr(const void* addr, socklen_t len, int type) {
  return gethostbyaddr(addr, len, type);
}

}  // namespace berberis
