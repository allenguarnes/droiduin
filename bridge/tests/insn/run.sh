#!/bin/sh
# Runs the guest instruction tests (build.sh) under qemu-aarch64-static (the oracle) and every
# Berberis mode. Results: insn/results/<binary>/<mode>/RESULTS.tsv, table from summarize.py.
#   run.sh [binary...]     MODES="interpret-only two-gear" to pick modes, JOBS=N (default 8)
ulimit -c 0   # a crashed bridged process reserves ~60 GB of address space: never dump it
HERE=$(cd "$(dirname "$0")" && pwd); B=$(dirname "$(dirname "$HERE")")
W=${DROIDUIN_BRIDGE_DIR:-$(dirname "$B")/target/bridge}; R=$W/out/bin/berberis_program_runner_arm64
O=${OUT_DIR:-$W/insn/results}
for b in ${*:-inline_asm_tests_arm64 inline_asm_tests_arm64_precise_fp ndk_program_tests_static_arm64}; do
  for m in ${MODES:-qemu interpret-only lite-translate-or-interpret heavy two-gear}; do
    case $m in
      qemu) w=qemu-aarch64-static; e= ;;
      heavy) w=$R; e="BERBERIS_GEARUP_MIN_INSNS=0" ;;
      *) w=$R; e="BERBERIS_MODE=$m" ;;
    esac
    echo "== $b $m"
    env $e python3 -I "$HERE/run_gtest.py" "$w $W/insn/$b" "$O/$b/$m" "${JOBS:-8}" | tail -1
  done
done
python3 -I "$HERE/summarize.py" "$O"
