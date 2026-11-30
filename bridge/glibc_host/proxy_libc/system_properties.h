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

#ifndef DROIDUIN_GLIBC_HOST_PROXY_LIBC_SYSTEM_PROPERTIES_H_
#define DROIDUIN_GLIBC_HOST_PROXY_LIBC_SYSTEM_PROPERTIES_H_

#include <time.h>

#include <cstdint>

namespace berberis {

using PropertyReadCallback = void (*)(void* cookie,
                                      const char* name,
                                      const char* value,
                                      uint32_t serial);
using PropertyForeachCallback = void (*)(const void* pi, void* cookie);

// __system_properties_init, __system_property_area_init, __system_properties_zygote_reload.
int DoThunk_system_properties_noop();
int DoThunk___system_property_set_filename(const char* filename);
uint32_t DoThunk___system_property_area_serial();
const void* DoThunk___system_property_find(const char* name);
const void* DoThunk___system_property_find_nth(uint32_t n);
int DoThunk___system_property_read(const void* pi, char* name, char* value);
void DoThunk___system_property_read_callback(const void* pi,
                                             PropertyReadCallback callback,
                                             void* cookie);
int DoThunk___system_property_get(const char* name, char* value);
int DoThunk___system_property_set(const char* name, const char* value);
int DoThunk___system_property_add(const char* name,
                                  unsigned name_length,
                                  const char* value,
                                  unsigned value_length);
int DoThunk___system_property_update(void* pi, const char* value, unsigned length);
uint32_t DoThunk___system_property_serial(const void* pi);
int DoThunk___system_property_foreach(PropertyForeachCallback callback, void* cookie);
bool DoThunk___system_property_wait(const void* pi,
                                    uint32_t old_serial,
                                    uint32_t* new_serial,
                                    const timespec* relative_timeout);
uint32_t DoThunk___system_property_wait_any(uint32_t old_serial);

}  // namespace berberis

#endif  // DROIDUIN_GLIBC_HOST_PROXY_LIBC_SYSTEM_PROPERTIES_H_
