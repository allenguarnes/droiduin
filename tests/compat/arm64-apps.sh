#!/bin/sh
# Real ARM-only F-Droid apps through ARM translation (the arm64 bridge), opt-in like the
# survey: each pinned APK (downloaded from f-droid.org by hash, cached in target/apks/compat)
# installs with ARM translation on into a fresh prefix and runs headless, and its log shows
# what it reached:
#   dev.obfusk.sokobang       python-for-android: libmain.so needs libpython3.9.so, which has
#                             no DT_SONAME (found only through the app's linker namespace)
#   io.itch.pirate_solitaire  Godot 4.1 (GLES3 on headless EGL, OpenSL ES: its proxy compares
#                             every SL_IID_ the NDK exports)
#   org.eehouse.android.xw4   CrossWords: a C game engine behind many JNI calls
#   se.voxelmanip.boxsmasher  LÖVE (SDL2, Lua, OpenAL over OpenSL ES)
#   org.mlm.yadaw             NativeActivity (android-activity, Rust) whose wgpu enumerates
#                             Vulkan adapters through the libvulkan proxy, then finds no
#                             surface headless
# Needs the bridge component built (sh bridge/build.sh && sh bridge/package.sh), else skips.
#
# usage: tests/compat/arm64-apps.sh [package...]
set -eu
ulimit -c 0 # a bridged process reserves tens of GB of address space: never dump it
cd "$(dirname "$0")/../.."
export DROIDUIN_VERBOSE=1
. tests/compat/lib.sh
bridge=${DROIDUIN_BRIDGE_DIR:-$PWD/target/bridge}
component=$(ls -d "$bridge"/component/*/ 2> /dev/null | tail -n 1)
if [ "$(uname -m)" != x86_64 ] || [ -z "$component" ]; then
    echo "skip: the bridge is not built (sh bridge/build.sh && sh bridge/package.sh)"
    exit 0
fi
compat_setup

# package versionCode sha256 seconds expected-log-line (a grep -E pattern)...
apps='dev.obfusk.sokobang	1000205002_e3603f6	e2d02103a7cfdd98925ef2044a8794761277b8dcf69c1eef2517f5afb44d37eb	40	^V/pythonutil: Loaded everything!$	^I/python: Initialized python$
io.itch.pirate_solitaire	3	b9fbe6023d8696b62f334085378a3ae3bc8f979d4d12698ce6facaed36bb02f8	40	^I/godot: Godot Engine v4\.1	^I/Window: Snapshot
org.eehouse.android.xw4	204	b8b638dc09927c86d0a8d3fa43efbf560be1a1e0d83926541add58432c7bf3e6	40	^I/Window: Snapshot
se.voxelmanip.boxsmasher	4	d72a5db5a5ea3cab851617f5c5380981e13d8ba5ce93f5f3859db27d7a489d2a	40	^I/Window: Snapshot
org.mlm.yadaw	16779874	5a3a7c1549b1c661098b807e9682bf74bce2f729b6efb4bbeead3b3ef4a2f7ca	90	^I/yadaw: yadaw::audio: Audio output configured	vkCreateAndroidSurfaceKHR: no Wayland surface \(headless\)'

out=$PWD/target/compat/arm64
mkdir -p "$out"
# Our own runtime dir and session bus (no service directories) for every process a run starts.
rt=/run/user/$(id -u)/droiduin-arm64-apps.$$
mkdir -m 700 "$rt"
sed "s#<listen>.*</listen>#<listen>unix:path=$rt/bus</listen>#" tests/hub/bus.conf > "$rt/bus.conf"
dbus-daemon --config-file="$rt/bus.conf" --nofork > /dev/null 2>&1 &
bus=$!
trap 'kill $bus 2> /dev/null; rm -rf "$rt"' EXIT
export XDG_RUNTIME_DIR=$rt DBUS_SESSION_BUS_ADDRESS=unix:path=$rt/bus
unset WAYLAND_DISPLAY DISPLAY

rm -f "$out/failed"
echo "$apps" | while IFS='	' read -r pkg ver sha secs want; do
    case " $* " in "  ") ;; *" $pkg "*) ;; *) continue ;; esac
    apk=$(fetch "$pkg" "$ver" "$sha")
    dir=target/compat/arm64/$pkg
    rm -rf "$dir" && mkdir -p "$dir/prefix/components/arm64-bridge" "$dir/prefix/data/system"
    v=$(basename "$component")
    cp -r "$component" "$dir/prefix/components/arm64-bridge/$v"
    echo "$v" > "$dir/prefix/components/arm64-bridge/current"
    printf '[droiduin]\narm_translation = "on"\n' > "$dir/prefix/data/system/settings.toml"
    log=$dir/run.log
    DROIDUIN_ROOT=$PWD/$dir/prefix XDG_DATA_HOME=$PWD/$dir/xdg \
        "$droiduin" install --framework "$fw" "$apk" > "$dir/install.log" 2>&1 || {
        echo "FAIL $pkg: install"; tail -n 3 "$dir/install.log"; echo fail >> "$out/failed"; continue
    }
    set +e
    DROIDUIN_ROOT=$PWD/$dir/prefix XDG_DATA_HOME=$PWD/$dir/xdg timeout -k 5 "$secs" \
        "$droiduin" run --framework "$fw" -J-Ddroiduin.headless=1 \
        "-J-Ddroiduin.snapshot=$PWD/$dir/snapshot.png" "$pkg" > "$log" 2>&1
    set -e
    ok=yes
    # every expected line, then no fatal runtime message, native crash or unbound native
    rest=$want
    while [ -n "$rest" ]; do
        pat=${rest%%	*}
        [ "$pat" = "$rest" ] && rest= || rest=${rest#*	}
        grep -qE -- "$pat" "$log" || { echo "FAIL $pkg: no line matches $pat"; ok=; }
    done
    if grep -E '^F/berberis|^# A fatal error|UnsatisfiedLinkError|is not available$' "$log" | head -n 3 | grep .; then
        echo "FAIL $pkg: the bridge failed (above)"
        ok=
    fi
    [ -n "$ok" ] && echo "ok   $pkg" || echo fail >> "$out/failed"
done
if [ -f "$out/failed" ]; then
    rm -f "$out/failed"
    echo "arm64 apps: FAILED (logs in $out)"
    exit 1
fi
echo "arm64 apps ok"
