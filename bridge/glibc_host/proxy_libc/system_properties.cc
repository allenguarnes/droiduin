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

// Android system properties for the guest on a host that has none.
//
// The store is private to the process: there is no /dev/__properties__ and no property service.
// In a host process that has system properties of its own (Droiduin's NDK shim: the app's device
// identity), a property the store lacks is read from the host process's when first found, so the
// guest sees the values the app's other code does. Without one it starts with the entries of the
// file named by $BERBERIS_SYSTEM_PROPERTIES ("name=value" lines, build.prop syntax) or, without
// one, the single entry ro.build.version.sdk. Enumeration lists only what the store holds.
// prop_info is opaque to guest code (it only passes the pointers back), so it is a host type here.
// API: bionic/libc/include/sys/system_properties.h.

#include "system_properties.h"

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <memory>
#include <mutex>
#include <string>

#include "host_process.h"

namespace berberis {

namespace {

constexpr size_t kPropValueMax = 92;
constexpr size_t kPropNameMax = 32;
constexpr char kGuestSdkVersion[] = "37";  // API level of the pinned guest libraries.

struct PropInfo {
  std::string name;
  std::string value;
  uint32_t serial = 0;
};

struct Store {
  std::mutex lock;
  std::condition_variable changed;
  std::map<std::string, std::unique_ptr<PropInfo>> props;
  uint32_t serial = 0;
};

void LoadFile(Store* store, const char* path) {
  FILE* file = fopen(path, "re");
  if (file == nullptr) {
    return;
  }
  char line[512];
  while (fgets(line, sizeof(line), file) != nullptr) {
    char* eq = strchr(line, '=');
    if (line[0] == '#' || eq == nullptr) {
      continue;
    }
    *eq = '\0';
    char* value = eq + 1;
    value[strcspn(value, "\r\n")] = '\0';
    auto prop = std::make_unique<PropInfo>();
    prop->name = line;
    prop->value = value;
    store->props[prop->name] = std::move(prop);
  }
  fclose(file);
}

// The host process's own properties (host_process.h), when it has them.
struct HostProperties {
  using Find = const void* (*)(const char*);
  using Read = int (*)(const void*, char*, char*);
  Find find = HostProcessFunction<Find>("__system_property_find");
  Read read = HostProcessFunction<Read>("__system_property_read");
  bool available() const { return find != nullptr && read != nullptr; }
};

const HostProperties& Host() {
  static const HostProperties host;
  return host;
}

Store* GetStore() {
  static Store* store = [] {
    auto* s = new Store();
    if (Host().available()) {
      // filled from the host process's properties as they are found
    } else if (const char* path = getenv("BERBERIS_SYSTEM_PROPERTIES")) {
      LoadFile(s, path);
    } else {
      auto prop = std::make_unique<PropInfo>();
      prop->name = "ro.build.version.sdk";
      prop->value = kGuestSdkVersion;
      s->props[prop->name] = std::move(prop);
    }
    return s;
  }();
  return store;
}

bool IsReadOnly(const std::string& name) {
  return name.compare(0, 3, "ro.") == 0;
}

// Call with the store locked.
int SetLocked(Store* store, const std::string& name, const std::string& value) {
  auto it = store->props.find(name);
  if (it != store->props.end()) {
    if (IsReadOnly(name)) {
      return -1;
    }
    it->second->value = value;
    it->second->serial++;
  } else {
    auto prop = std::make_unique<PropInfo>();
    prop->name = name;
    prop->value = value;
    store->props[name] = std::move(prop);
  }
  store->serial++;
  store->changed.notify_all();
  return 0;
}

}  // namespace

int DoThunk_system_properties_noop() {
  return 0;
}

int DoThunk___system_property_set_filename(const char*) {
  return 0;
}

uint32_t DoThunk___system_property_area_serial() {
  Store* store = GetStore();
  std::lock_guard<std::mutex> guard(store->lock);
  return store->serial;
}

const void* DoThunk___system_property_find(const char* name) {
  Store* store = GetStore();
  std::lock_guard<std::mutex> guard(store->lock);
  auto it = store->props.find(name);
  if (it != store->props.end()) {
    return it->second.get();
  }
  const void* host_pi = Host().available() ? Host().find(name) : nullptr;
  if (host_pi == nullptr) {
    return nullptr;
  }
  char value[kPropValueMax] = "";
  Host().read(host_pi, nullptr, value);
  auto prop = std::make_unique<PropInfo>();
  prop->name = name;
  prop->value = value;
  return (store->props[name] = std::move(prop)).get();
}

const void* DoThunk___system_property_find_nth(uint32_t n) {
  Store* store = GetStore();
  std::lock_guard<std::mutex> guard(store->lock);
  for (const auto& [name, prop] : store->props) {
    if (n-- == 0) {
      return prop.get();
    }
  }
  return nullptr;
}

int DoThunk___system_property_read(const void* pi, char* name, char* value) {
  Store* store = GetStore();
  std::lock_guard<std::mutex> guard(store->lock);
  const auto* prop = static_cast<const PropInfo*>(pi);
  if (name != nullptr) {
    // The legacy API truncates names to PROP_NAME_MAX.
    snprintf(name, kPropNameMax, "%s", prop->name.c_str());
  }
  // ... and values to PROP_VALUE_MAX; longer ("ro.") values need the callback API.
  return snprintf(value, kPropValueMax, "%s", prop->value.c_str()) >= static_cast<int>(kPropValueMax)
             ? static_cast<int>(kPropValueMax - 1)
             : static_cast<int>(strlen(value));
}

void DoThunk___system_property_read_callback(const void* pi,
                                             PropertyReadCallback callback,
                                             void* cookie) {
  Store* store = GetStore();
  std::string name;
  std::string value;
  uint32_t serial;
  {
    std::lock_guard<std::mutex> guard(store->lock);
    const auto* prop = static_cast<const PropInfo*>(pi);
    name = prop->name;
    value = prop->value;
    serial = prop->serial;
  }
  // Guest code runs here: never under the lock.
  callback(cookie, name.c_str(), value.c_str(), serial);
}

int DoThunk___system_property_get(const char* name, char* value) {
  const void* pi = DoThunk___system_property_find(name);
  if (pi == nullptr) {
    value[0] = '\0';
    return 0;
  }
  return DoThunk___system_property_read(pi, nullptr, value);
}

int DoThunk___system_property_set(const char* name, const char* value) {
  if (name == nullptr) {
    return -1;
  }
  if (value == nullptr) {
    value = "";
  }
  std::string prop_name = name;
  if (strlen(value) >= kPropValueMax && !IsReadOnly(prop_name)) {
    return -1;
  }
  DoThunk___system_property_find(name);  // the host process's value, if it has one
  Store* store = GetStore();
  std::lock_guard<std::mutex> guard(store->lock);
  return SetLocked(store, prop_name, value);
}

int DoThunk___system_property_add(const char* name,
                                  unsigned name_length,
                                  const char* value,
                                  unsigned value_length) {
  std::string prop_name(name, name_length);
  if (name_length < 1 || (value_length >= kPropValueMax && !IsReadOnly(prop_name))) {
    return -1;
  }
  DoThunk___system_property_find(prop_name.c_str());  // the host process's value, if it has one
  Store* store = GetStore();
  std::lock_guard<std::mutex> guard(store->lock);
  if (store->props.count(prop_name) != 0) {
    return -1;
  }
  return SetLocked(store, prop_name, std::string(value, value_length));
}

int DoThunk___system_property_update(void* pi, const char* value, unsigned length) {
  if (length >= kPropValueMax) {
    return -1;
  }
  Store* store = GetStore();
  std::lock_guard<std::mutex> guard(store->lock);
  auto* prop = static_cast<PropInfo*>(pi);
  prop->value.assign(value, length);
  prop->serial++;
  store->serial++;
  store->changed.notify_all();
  return 0;
}

uint32_t DoThunk___system_property_serial(const void* pi) {
  Store* store = GetStore();
  std::lock_guard<std::mutex> guard(store->lock);
  return static_cast<const PropInfo*>(pi)->serial;
}

int DoThunk___system_property_foreach(PropertyForeachCallback callback, void* cookie) {
  Store* store = GetStore();
  // prop_info objects are never freed, so a snapshot of the pointers is enough.
  size_t count;
  {
    std::lock_guard<std::mutex> guard(store->lock);
    count = store->props.size();
  }
  for (uint32_t i = 0; i < count; ++i) {
    if (const void* pi = DoThunk___system_property_find_nth(i)) {
      callback(pi, cookie);
    }
  }
  return 0;
}

bool DoThunk___system_property_wait(const void* pi,
                                    uint32_t old_serial,
                                    uint32_t* new_serial,
                                    const timespec* relative_timeout) {
  Store* store = GetStore();
  std::unique_lock<std::mutex> guard(store->lock);
  const auto* prop = static_cast<const PropInfo*>(pi);
  auto current = [&] { return prop != nullptr ? prop->serial : store->serial; };
  auto changed = [&] { return current() != old_serial; };
  if (relative_timeout == nullptr) {
    store->changed.wait(guard, changed);
  } else {
    auto timeout = std::chrono::seconds(relative_timeout->tv_sec) +
                   std::chrono::nanoseconds(relative_timeout->tv_nsec);
    if (!store->changed.wait_for(guard, timeout, changed)) {
      return false;
    }
  }
  *new_serial = current();
  return true;
}

uint32_t DoThunk___system_property_wait_any(uint32_t old_serial) {
  uint32_t new_serial = old_serial;
  DoThunk___system_property_wait(nullptr, old_serial, &new_serial, nullptr);
  return new_serial;
}

}  // namespace berberis
