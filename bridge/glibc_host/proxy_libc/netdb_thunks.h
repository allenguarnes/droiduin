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

#ifndef DROIDUIN_GLIBC_HOST_PROXY_LIBC_NETDB_THUNKS_H_
#define DROIDUIN_GLIBC_HOST_PROXY_LIBC_NETDB_THUNKS_H_

#include <netdb.h>
#include <sys/socket.h>

#include <cstddef>

namespace berberis {

// bionic's struct addrinfo (LP64).
struct BionicAddrinfo {
  int ai_flags;
  int ai_family;
  int ai_socktype;
  int ai_protocol;
  socklen_t ai_addrlen;
  char* ai_canonname;
  sockaddr* ai_addr;
  BionicAddrinfo* ai_next;
};
static_assert(sizeof(BionicAddrinfo) == 48);
static_assert(offsetof(BionicAddrinfo, ai_canonname) == 24);

int DoThunk_getaddrinfo(const char* node,
                        const char* service,
                        const BionicAddrinfo* hints,
                        BionicAddrinfo** result);
int DoThunk_android_getaddrinfofornet(const char* node,
                                      const char* service,
                                      const BionicAddrinfo* hints,
                                      unsigned netid,
                                      unsigned mark,
                                      BionicAddrinfo** result);
int DoThunk_android_getaddrinfofornetcontext(const char* node,
                                             const char* service,
                                             const BionicAddrinfo* hints,
                                             const void* net_context,
                                             BionicAddrinfo** result);
void DoThunk_freeaddrinfo(BionicAddrinfo* info);
const char* DoThunk_gai_strerror(int error);
int DoThunk_getnameinfo(const sockaddr* addr,
                        socklen_t addr_len,
                        char* host,
                        size_t host_len,
                        char* service,
                        size_t service_len,
                        int flags);
hostent* DoThunk_gethostbyname(const char* name);
hostent* DoThunk_gethostbyaddr(const void* addr, socklen_t len, int type);

}  // namespace berberis

#endif  // DROIDUIN_GLIBC_HOST_PROXY_LIBC_NETDB_THUNKS_H_
