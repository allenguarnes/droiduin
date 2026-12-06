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

// C interface of libdroiduin_arm64_bridge.so. Its Rust declarations are in Droiduin's
// crates/droiduin/src/arm64_bridge/mod.rs: change both together.

#ifndef DROIDUIN_GLIBC_HOST_JNI_BRIDGE_H_
#define DROIDUIN_GLIBC_HOST_JNI_BRIDGE_H_

#include <signal.h>
#include <stdint.h>

#include <jni.h>

extern "C" {

// The shorty (ART's: return type first, 'L' for every reference) of a method, valid until the
// next call on the same thread.
typedef const char* (*droiduin_bridge_method_shorty_fn)(JNIEnv* env, jmethodID mid);

// The host's sigaction (glibc structs), which chains an action behind the JVM's handlers.
typedef int (*droiduin_bridge_sigaction_fn)(int sig,
                                            const struct sigaction* act,
                                            struct sigaction* old);

// The host process's system libraries (Droiduin's NDK shim, bionic's x86_64 ABI): the function or
// variable `name` of `library` ("libandroid.so", ...), or null. With a null name: non-null when
// the host process serves the whole library (the proxy for it then binds only to the host
// process); libc.so and libm.so are not, but single libc functions may be (system properties,
// name resolution, the allocator). Called from any thread.
typedef void* (*droiduin_bridge_host_symbol_fn)(const char* library, const char* name);

// Reserves the address range the runtime's translated code lives in (what [2 GiB, 4 GiB) has
// free: the translation cache keeps 32-bit code addresses), before the host process can map
// anything else there: a JVM puts its heap, AOT cache and class space below 4 GiB when it can.
// Call before the JVM starts; droiduin_bridge_init does it otherwise, with what is left then.
__attribute__((visibility("default")))
void droiduin_bridge_reserve_code_window(void);

// Starts the runtime and the guest linker (/system/bin/arm64/app_process64 and linker64). Once
// per process; null, or why it failed. Every host signal action the runtime sets goes through
// host_sigaction, and the guest may not block the signals in unblockable (bit n-1 for signal n).
// Guest calls into the system libraries go to host_symbol's answers, and the guest liblog's
// messages to host_symbol("liblog.so", "__android_log_write_log_message").
__attribute__((visibility("default")))
const char* droiduin_bridge_init(droiduin_bridge_method_shorty_fn method_shorty,
                                 droiduin_bridge_sigaction_fn host_sigaction,
                                 uint64_t unblockable,
                                 droiduin_bridge_host_symbol_fn host_symbol);

// Whether a fault (si_code > 0) at host pc on the calling thread is the guest's, for the host's
// signal handler: the runtime's handler takes it, not the JVM's. Async-signal-safe.
__attribute__((visibility("default")))
bool droiduin_bridge_is_guest_fault(uint64_t pc);

// Loads a guest library with the guest linker (dlopen). Null with *error set (valid until the
// calling thread's next call) on failure.
__attribute__((visibility("default")))
void* droiduin_bridge_load(const char* path, const char** error);

// The guest address of a symbol of a loaded library and its dependencies (dlsym), or 0.
__attribute__((visibility("default")))
uint64_t droiduin_bridge_symbol(void* handle, const char* name);

// Whether addr is guest (arm64) code: a function pointer a guest library hands to
// RegisterNatives is, and needs droiduin_bridge_jni_function.
__attribute__((visibility("default")))
bool droiduin_bridge_is_guest_code(uint64_t addr);

// Host code calling the guest JNI function at pc, for RegisterNatives. The guest function
// takes JNIEnv* and jobject/jclass first unless has_jnienv_and_jobject is false (a
// @CriticalNative method's). name is for traces.
__attribute__((visibility("default")))
const void* droiduin_bridge_jni_function(uint64_t pc,
                                         const char* shorty,
                                         const char* name,
                                         bool has_jnienv_and_jobject);

// Host code calling the guest JNI_OnLoad at pc, as jint (*)(JavaVM*, void*).
__attribute__((visibility("default")))
const void* droiduin_bridge_jni_on_load(uint64_t pc);

// Host code calling the guest ANativeActivity_onCreate (or the function a NativeActivity names)
// at pc, as void (*)(ANativeActivity*, void*, size_t): the guest gets its own ANativeActivity,
// and the callbacks it sets are wrapped into the host one's.
__attribute__((visibility("default")))
const void* droiduin_bridge_native_activity_on_create(uint64_t pc);

}  // extern "C"

#endif  // DROIDUIN_GLIBC_HOST_JNI_BRIDGE_H_
