#!/bin/sh
# Builds Berberis' own arm64 guest instruction tests (from the exported sources, ../../build.sh
# src) as static musl executables (musl_sysroot.sh) into the work directory's insn/:
# inline_asm_tests_arm64, inline_asm_tests_arm64_precise_fp, ndk_program_tests_static_arm64.
# Files that don't compile against musl are skipped and listed in insn/skipped.txt.
set -u
HERE=$(cd "$(dirname "$0")" && pwd); B=$(dirname "$(dirname "$HERE")")
W=${DROIDUIN_BRIDGE_DIR:-$(dirname "$B")/target/bridge}; . "$HERE/musl_sysroot.sh"
T=$W/src/frameworks/libs/binary_translation/tests
GT=$W/src/external/googletest/googletest
O=$W/insn; mkdir -p "$O/obj"; : > "$O/skipped.txt"
CXX="$CXX_A64 -std=gnu++20 -O2 -g1 -fexceptions -DGTEST_HAS_PTHREAD=1 -I$GT/include -I$GT -I$T/ndk_program_tests/include -include $HERE/bionic_compat.h -D_GNU_SOURCE -Wno-everything"
LINK_END="-lz $CXX_A64_LIBS $A64_LINK_END"
obj() { o=$O/obj/$(echo "$1" | tr / _).o; [ "$o" -nt "$1" ] || $CXX ${2:-} -c "$1" -o "$o" 2> "$o.err" || { echo "$1" >> "$O/skipped.txt"; return 1; }; echo "$o"; }
GTEST="$(obj "$GT/src/gtest-all.cc") $(obj "$GT/src/gtest_main.cc")"
link() { n=$1; shift; $CXX_A64 -o "$O/$n" $A64_LINK_C "$@" $GTEST $LINK_END && echo "built $O/$n"; }
# lld puts .rodata before .text and this test binary is big enough that the literal falls out of
# LDR (literal)'s +-1 MiB range; keep the literal next to its code.
LIT=$(obj $T/inline_asm_tests/get_fp64_literal.S) && llvm-objcopy --rename-section .rodata=.text.fp64_literal,alloc,load,readonly,code "$LIT"
link inline_asm_tests_arm64 $(obj $T/inline_asm_tests/main_arm64.cc -march=armv8-a+crypto) $LIT
link inline_asm_tests_arm64_precise_fp $(obj $T/inline_asm_tests/precise_fp_arm64.cc)
N=""
for f in atomics clone condvar cpp ctype div epoll memory_order mutex proc_self_maps ptrace resource sem setjmp sigaltstack signal string sysconf thread time user wchar zlib clone3; do
  N="$N $(obj $T/ndk_program_tests/${f}_test.cc)"; done
for f in handle_not_executable runtime_code_patching sigill setjmp; do  # cpu_features needs NDK cpufeatures
  N="$N $(obj $T/ndk_program_tests/arm64/${f}_test.cc)"; done
link ndk_program_tests_static_arm64 $N
echo "skipped (musl): $(xargs -n1 basename < "$O/skipped.txt" 2>/dev/null | tr '\n' ' ')"
