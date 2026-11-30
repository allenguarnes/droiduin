#!/bin/sh
# Runs a dynamic arm64 Android program from the work directory's ndktest/ under the bridge's
# program runner. The guest linker and libraries expect Android paths, so the guest /system
# (guest_system/, unpacked by build.sh) is mounted at /system in a private bwrap namespace;
# ndktest/ appears as /data/local/tmp.
# Usage: run.sh PROG [args]     (the runtime hands BERBERIS_GUEST_LD_LIBRARY_PATH to the guest
# linker as LD_LIBRARY_PATH)
ulimit -c 0   # a crashed bridged process reserves ~60 GB of address space: never dump it
B=$(cd "$(dirname "$0")/../.." && pwd)
W=${DROIDUIN_BRIDGE_DIR:-$(dirname "$B")/target/bridge}; S=$W/guest_system/system
exec bwrap --unshare-user --unshare-ipc --die-with-parent --tmpfs / \
  --ro-bind /usr /usr --symlink usr/lib /lib --symlink usr/lib /lib64 --symlink usr/bin /bin \
  --ro-bind /etc /etc --proc /proc --dev /dev --tmpfs /tmp --ro-bind "$S" /system \
  --ro-bind "$W/out" "$W/out" --bind "$W/ndktest" /data/local/tmp --chdir /data/local/tmp \
  --setenv BERBERIS_GUEST_LD_LIBRARY_PATH /data/local/tmp \
  "$W/out/bin/berberis_program_runner_arm64" "$@"
