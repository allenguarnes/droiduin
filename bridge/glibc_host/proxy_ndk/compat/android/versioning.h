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

// bionic's <android/versioning.h> for compiling the NDK API headers on a glibc host (the proxy
// libraries): every declaration visible, none annotated with an Android availability.

#ifndef DROIDUIN_GLIBC_HOST_PROXY_NDK_ANDROID_VERSIONING_H_
#define DROIDUIN_GLIBC_HOST_PROXY_NDK_ANDROID_VERSIONING_H_

#define __BIONIC_AVAILABILITY_GUARD(api_level) 1
#define __INTRODUCED_IN(api_level)
#define __INTRODUCED_IN_32(api_level)
#define __INTRODUCED_IN_64(api_level)
#define __INTRODUCED_IN_NO_GUARD_FOR_NDK(api_level)
#define __DEPRECATED_IN(api_level, ...)
#define __REMOVED_IN(api_level, ...)

#endif  // DROIDUIN_GLIBC_HOST_PROXY_NDK_ANDROID_VERSIONING_H_
