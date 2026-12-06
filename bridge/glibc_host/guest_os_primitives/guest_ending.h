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

// The guest's own call that ends the process, named in the host's log.
//
// A guest abort(), _exit() or exit() reaches the host as a bare signal or exit status, which
// says nothing of who made it. Before the host carries out such a call (an exit with a failure
// status: status 0 is an ordinary end), ReportGuestEnding writes
// one line to stderr (the app's log) in the form the host process uses for its own libraries'
// calls: "E/droiduin: process ended by abort() at libfoo.so+0x1234", then the guest frames
// that led there, one a line. The place is the first frame outside the guest libc.

#ifndef BERBERIS_GUEST_OS_PRIMITIVES_GUEST_ENDING_H_
#define BERBERIS_GUEST_OS_PRIMITIVES_GUEST_ENDING_H_

#include <cstdint>

namespace berberis {

// `call` is the call as the log names it ("abort()", "_exit(127)"); `pc` the guest address it
// was made at (or 0), `lr` the guest return address and `fp` the guest frame pointer there.
// Allocates nothing and takes no lock: the guest's heap may be what failed.
void ReportGuestEnding(const char* call, uintptr_t pc, uintptr_t lr, uintptr_t fp);

}  // namespace berberis

#endif  // BERBERIS_GUEST_OS_PRIMITIVES_GUEST_ENDING_H_
