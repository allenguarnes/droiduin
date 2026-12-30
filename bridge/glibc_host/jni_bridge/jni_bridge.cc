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

// The bridge's entry points for a JVM host: what Droiduin's launcher calls (through dlopen of
// libdroiduin_arm64_bridge.so) to load an app's arm64 libraries with the guest linker and to
// get host-callable code for their JNI functions. It stands where Berberis' native_bridge.cc
// stands on Android (ART's NativeBridgeCallbacks): the host there is ART on bionic with linker
// namespaces, here it is HotSpot on glibc, where the launcher binds natives itself.

#include "jni_bridge.h"

#include <android/log.h>
#include <dlfcn.h>

#include <atomic>
#include <mutex>
#include <string>

#include "berberis/base/host_signal.h"
#include "berberis/base/mmap.h"
#include "berberis/guest_abi/function_wrappers.h"
#include "berberis/guest_abi/guest_function_wrapper.h"
#include "berberis/guest_abi/guest_type.h"
#include "berberis/guest_loader/guest_loader.h"
#include "berberis/guest_os_primitives/guest_map_shadow.h"
#include "berberis/guest_os_primitives/guest_signal.h"
#include "berberis/guest_state/guest_addr.h"
#include "berberis/jni/jni_trampolines.h"
#include "berberis/kernel_api/guest_proc_view.h"
#include "berberis/native_activity/native_activity_wrapper.h"
#include "berberis/native_bridge/jmethod_shorty.h"
#include "berberis/proxy_loader/proxy_library_builder.h"
#include "berberis/runtime/berberis.h"
#include "berberis/runtime_primitives/known_guest_function_wrapper.h"

namespace {

berberis::GuestLoader* g_loader = nullptr;
droiduin_bridge_method_shorty_fn g_method_shorty = nullptr;

// The guest linker namespace of the app's libraries, made on the first load (AppNamespace).
android_namespace_t* g_app_namespace = nullptr;
std::mutex g_app_namespace_lock;

// <android/dlext.h> and <android/dlfcn.h> values, which a glibc build has no header for.
constexpr uint64_t kDlextUseNamespace = 0x200;   // ANDROID_DLEXT_USE_NAMESPACE
constexpr uint64_t kNamespaceTypeShared = 2;     // ANDROID_NAMESPACE_TYPE_SHARED

// The last error of the calling thread, kept for the returned pointer's sake.
thread_local std::string g_error;

// liblog's struct __android_log_message (<android/log.h>), the same on arm64 and x86_64 (LP64).
struct LogMessage {
  size_t struct_size;
  int32_t buffer_id;
  int32_t priority;
  const char* tag;
  const char* file;
  uint32_t line;
  const char* message;
};
using LoggerFn = void (*)(const LogMessage*);

// The host process's __android_log_write_log_message, which the guest liblog logs with.
LoggerFn g_host_logger = nullptr;
std::atomic<bool> g_guest_logger_set = false;

// The guest liblog writes to logd, which a glibc host has not: once a loaded library brings the
// guest liblog in, its logger becomes the host process's (as __android_log_set_logger lets an
// app do). Its formatting, tag and priority filtering stay the guest's own.
void SetGuestLogger(void* handle) {
  if (g_host_logger == nullptr || g_guest_logger_set.load(std::memory_order_acquire)) {
    return;
  }
  berberis::GuestAddr set_logger = g_loader->DlSym(handle, "__android_log_set_logger");
  if (set_logger == 0 || g_guest_logger_set.exchange(true)) {
    return;
  }
  berberis::WrapHostFunction(g_host_logger, "__android_log_write_log_message");
  // The argument is a host function the guest may call (wrapped above): passed as it is.
  using SetLogger = void (*)(void*);
  berberis::WrapGuestFunction(berberis::GuestType<SetLogger>(set_logger),
                              "__android_log_set_logger")(reinterpret_cast<void*>(g_host_logger));
}

// The namespace an app's libraries load in, as libnativeloader makes the classloader namespace
// on Android: the app's library directory (that of the first library loaded, `path`) is
// searched first, then the default namespace's paths, whose loaded libraries it shares. A
// library the app's ones need, or one they dlopen by name, is found in it: the linker looks
// a name up by path, and a library without DT_SONAME is not found among the loaded ones by
// its name alone (targetSdk >= 23).
android_namespace_t* AppNamespace(const char* path) {
  std::lock_guard<std::mutex> lock(g_app_namespace_lock);
  if (g_app_namespace == nullptr) {
    std::string dir(path);
    dir.resize(dir.rfind('/') == std::string::npos ? 0 : dir.rfind('/'));
    g_app_namespace = g_loader->CreateNamespace(
        "classloader-namespace", dir.c_str(), "", kNamespaceTypeShared, "", nullptr);
  }
  return g_app_namespace;
}

}  // namespace

namespace berberis {

// The shorty of a method the guest calls with a va_list (jni_trampolines.cc).
const char* GetJMethodShorty(JNIEnv* env, jmethodID mid) {
  return g_method_shorty(env, mid);
}

}  // namespace berberis

extern "C" {

void droiduin_bridge_reserve_code_window(void) {
  berberis::EnableCodeWindow();
}

const char* droiduin_bridge_init(droiduin_bridge_method_shorty_fn method_shorty,
                                 droiduin_bridge_sigaction_fn host_sigaction,
                                 uint64_t unblockable,
                                 droiduin_bridge_host_symbol_fn host_symbol) {
  if (g_loader != nullptr) {
    return nullptr;
  }
  g_method_shorty = method_shorty;
  berberis::SetProxyHostSymbolResolver(host_symbol);
  g_host_logger =
      reinterpret_cast<LoggerFn>(host_symbol("liblog.so", "__android_log_write_log_message"));
  // The runtime's own messages (its fatal errors among them) go to the process's log, not to
  // logd, which a glibc host has not, nor to descriptor 2, which apps may point elsewhere.
  if (g_host_logger != nullptr) {
    __android_log_set_logger(reinterpret_cast<__android_logger_function>(g_host_logger));
  }
  // The guest's uname answers as the host process's does: the device's kernel.
  berberis::SetGuestHostUname(
      reinterpret_cast<berberis::HostUname>(host_symbol("libc.so", "uname")));
  berberis::SetHostSignalChain(host_sigaction, unblockable);
  berberis::InitBerberis();
  g_loader = berberis::GuestLoader::StartAppProcessInNewThread(&g_error);
  if (g_loader == nullptr) {
    return g_error.c_str();
  }
  berberis::InitializeJNI();
  return nullptr;
}

void* droiduin_bridge_load(const char* path, const char** error) {
  android_dlextinfo info{};
  info.library_namespace = AppNamespace(path);
  void* handle = nullptr;
  if (info.library_namespace != nullptr) {
    info.flags = kDlextUseNamespace;
    handle = g_loader->DlOpenExt(path, RTLD_NOW, &info);
  }
  if (handle == nullptr) {
    const char* e = g_loader->DlError();
    g_error = e != nullptr ? e : "unknown error";
    *error = g_error.c_str();
  } else {
    SetGuestLogger(handle);
  }
  return handle;
}

uint64_t droiduin_bridge_symbol(void* handle, const char* name) {
  return g_loader->DlSym(handle, name);
}

bool droiduin_bridge_is_guest_fault(uint64_t pc) {
  return berberis::IsGuestFault(pc);
}

bool droiduin_bridge_is_guest_code(uint64_t addr) {
  return berberis::GuestMapShadow::GetInstance()->IsExecutable(addr, 1);
}

const void* droiduin_bridge_jni_function(uint64_t pc,
                                         const char* shorty,
                                         const char* name,
                                         bool has_jnienv_and_jobject) {
  return berberis::WrapGuestJNIFunction(pc, shorty, name, has_jnienv_and_jobject);
}

const void* droiduin_bridge_jni_on_load(uint64_t pc) {
  return berberis::WrapKnownGuestFunction(pc, "JNI_OnLoad");
}

const void* droiduin_bridge_native_activity_on_create(uint64_t pc) {
  return berberis::WrapGuestNativeActivityOnCreate(pc);
}

}  // extern "C"
