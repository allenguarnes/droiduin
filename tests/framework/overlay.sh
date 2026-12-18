#!/bin/sh
# End-to-end service redirects (tests/framework/overlay.sh): a component installed with
# `droiduin component install` (crates/droiduin/src/component.rs) takes the services of the
# packages its AndroidManifest droiduin.overlay meta-data names (crates/system's
# Packages::overlays, H1), and its package presents Google's pinned certificate to clients
# (framework's PackageSigners.component, H2): overlay-client binds
# com.google.android.gms/.trustagent.StateApi (that package is not installed at all), the
# overlaid app's own service test.overlay.target/.TargetService, and the same implicitly with
# setPackage — every one connects to the component's test.overlay.provider/.OverlayService,
# whose own log lines show the onBind and onStartCommand the redirect delivered. An action no
# meta-data claims (com.example.overlay.NONE) still reaches the target's own service; so does
# com.example.overlay.PLAIN, which the client app claims by meta-data of its own but was not
# installed as a component (its PlainService never runs). The client's check of the component
# package says one signer, Google's certificate hash, no rotation; packages.list records the
# installer droiduin-component (getInstallerPackageName hides it, as for adb installs). Then
# `droiduin component remove play-integrity`: the same binds find the target's own service
# again and the component package is gone (the target stays installed).
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/overlay-provider/build.sh > /dev/null
sh tests/apks/overlay-target/build.sh > /dev/null
sh tests/apks/overlay-client/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

t=$PWD/target/framework-tests/overlay
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
# The broker's socket and the sandbox's run dirs: never the desktop's (the gate gives each
# step its own; a short path, so socket paths under it fit in sun_path).
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    export XDG_RUNTIME_DIR="$PWD/target/ov"
    rm -rf "$XDG_RUNTIME_DIR"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
# Full logs for every app for the next hour, as the hub's switch sets them: the checks read
# the background services' logs. Background processes exit after 3 s idle, not 30 s.
mkdir -p "$DROIDUIN_ROOT/data/system"
printf '[droiduin]\nfull_logs_until = "%s"\n[global]\nactivity_manager_constants = "%s"\n' \
    $(($(date +%s) + 3600)) "max_empty_time_millis=3000" \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
d="target/debug/droiduin"
# `droiduin component install` takes the prefix's own framework, like the hub's installs.
out=$(timeout 300 $d setup --framework target/framework 2>&1) || {
    echo "FAIL: setup exited nonzero:" >&2
    echo "$out" >&2
    exit 1
}

fail=0
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}
# stopped <package>: waits until no process of it runs (its launch lock is free).
stopped() {
    lock="$DROIDUIN_ROOT/data/data/$1/.droiduin_launch.lock"
    for _ in $(seq 600); do
        flock -n "$lock" true && return 0
        sleep 0.1
    done
    echo "FAIL: $1 still runs" >&2
    fail=1
    return 1
}
# logged <package> <count> <grep pattern options...>: waits until the package's background
# logs have <count> matching lines; prints them.
logged() {
    pkg=$1 count=$2
    shift 2
    for _ in $(seq 600); do
        [ "$(cat "$DROIDUIN_ROOT/log/$pkg.log"* 2> /dev/null | grep -c "$@")" -ge "$count" ] && break
        sleep 0.1
    done
    cat "$DROIDUIN_ROOT/log/$pkg.log"* 2> /dev/null | grep "$@" | sort
}
# run <name>: the client app, headless; its "D/OverlayClient:" lines go to <name>.client.
run() {
    timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 \
        test.overlay.client --component test.overlay.client/.MainActivity \
        > "$t/$1.log" 2>&1 || {
        echo "FAIL: overlay-client run $1 exited nonzero:" >&2
        cat "$t/$1.log" >&2
        fail=1
    }
    grep -e '^D/OverlayClient: ' -e '^E/OverlayClient: ' "$t/$1.log" > "$t/$1.client" || true
}
broker_of_prefix() {
    for p in $(pgrep -x droiduin-system || true); do
        if tr '\0' '\n' < "/proc/$p/environ" 2> /dev/null | grep -qx "DROIDUIN_ROOT=$DROIDUIN_ROOT"; then
            echo "$p"
        fi
    done
}

out=$(timeout 300 $d install --framework target/framework \
    tests/apks/overlay-target/build/overlay-target.apk 2>&1) || {
    echo "FAIL: installing the overlaid app failed:" >&2
    echo "$out" >&2
    exit 1
}
out=$(timeout 300 $d component install play-integrity \
    tests/apks/overlay-provider/build/play-integrity.tar.zst 2> "$t/install.err") || {
    echo "FAIL: component install exited nonzero:" >&2
    cat "$t/install.err" >&2
    exit 1
}
check "component install" "$(printf '%s\n' \
    'Installed test.overlay.provider 1.0 (Overlay Provider), icon: none' \
    'Installed component play-integrity 1.0')" "$out"
# The install records the component installer beside the package (what the signature rule
# and `component remove` key on; getInstallerPackageName hides it from apps).
check "component install records the installer" "droiduin-component" \
    "$(awk -F'\t' '$1 == "test.overlay.provider" { print $7 }' \
        "$DROIDUIN_ROOT/data/system/packages.list")"
out=$(timeout 300 $d install --framework target/framework \
    tests/apks/overlay-client/build/overlay-client.apk 2>&1) || {
    echo "FAIL: installing the client failed:" >&2
    echo "$out" >&2
    exit 1
}

run first
client=$(cat "$t/first.client")
check "redirects" "$(printf '%s\n' \
    'D/OverlayClient: bind gms -> test.overlay.provider/test.overlay.provider.OverlayService' \
    'D/OverlayClient: bind implicit main -> test.overlay.provider/test.overlay.provider.OverlayService' \
    'D/OverlayClient: bind main -> test.overlay.provider/test.overlay.provider.OverlayService' \
    'D/OverlayClient: bind none -> test.overlay.target/test.overlay.target.TargetService' \
    'D/OverlayClient: bind plain -> test.overlay.target/test.overlay.target.TargetService' \
    'D/OverlayClient: resolve state -> test.overlay.provider/test.overlay.provider.OverlayService' \
    'D/OverlayClient: signatures provider n=1 f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83 multiple=false installer=null' \
    'D/OverlayClient: signatures target n=0 multiple=false installer=null' \
    'D/OverlayClient: started -> test.overlay.provider/test.overlay.provider.OverlayService' \
    | sort)" "$(echo "$client" | sort)"

# The redirect reached the component's code: its log has the onBind of each claimed action
# (and only those; the two MAIN binds answer identically, the target's own log below shows
# they did not reach it) and the redirected start. onBind reports the component the broker
# chose for the intent, which the redirect rewrote to the component's own service.
check "the component's service log" "$(printf '%s\n' \
    'I/OverlayProvider: OverlayService onBind action=com.example.overlay.MAIN target=test.overlay.provider.OverlayService caller=test.overlay.client' \
    'I/OverlayProvider: OverlayService onBind action=com.google.android.gms.trustagent.StateApi target=test.overlay.provider.OverlayService caller=test.overlay.client' \
    'I/OverlayProvider: OverlayService onStartCommand action=com.example.overlay.MAIN caller=test.overlay.client' \
    | sort)" \
    "$(logged test.overlay.provider 4 -e '^I/OverlayProvider: OverlayService onBind' \
        -e '^I/OverlayProvider: OverlayService onStartCommand' | uniq)"
check "the overlaid app's own service log" "$(printf '%s\n' \
    'I/OverlayTarget: TargetService onBind action=com.example.overlay.NONE caller=test.overlay.client' \
    'I/OverlayTarget: TargetService onBind action=com.example.overlay.PLAIN caller=test.overlay.client' \
    | sort)" "$(logged test.overlay.target 2 -e '^I/OverlayTarget: TargetService onBind' | uniq)"
if [ "$(cat "$DROIDUIN_ROOT/log/test.overlay.client.log"* 2> /dev/null \
        | grep -cF 'PlainService onBind')" -ne 0 ]; then
    echo "FAIL: a plain app's own droiduin.overlay meta-data took an action" >&2
    fail=1
fi
stopped test.overlay.client
stopped test.overlay.target
stopped test.overlay.provider

out=$(timeout 300 $d component remove play-integrity 2> "$t/remove.err") || {
    echo "FAIL: component remove exited nonzero:" >&2
    cat "$t/remove.err" >&2
    exit 1
}
check "component remove" "$(printf '%s\n' \
    'Uninstalled test.overlay.provider' \
    'Removed component play-integrity')" "$out"
plist="$DROIDUIN_ROOT/data/system/packages.list"
if grep -q '^test.overlay.provider	' "$plist"; then
    echo "FAIL: the component's package is still installed" >&2
    fail=1
fi
grep -q '^test.overlay.target	' "$plist" || {
    echo "FAIL: removing the component removed the overlaid app" >&2
    fail=1
}
run after
client=$(cat "$t/after.client")
check "the target keeps its own services" "$(printf '%s\n' \
    'D/OverlayClient: bind gms refused' \
    'D/OverlayClient: bind implicit main -> test.overlay.target/test.overlay.target.TargetService' \
    'D/OverlayClient: bind main -> test.overlay.target/test.overlay.target.TargetService' \
    'D/OverlayClient: bind none -> test.overlay.target/test.overlay.target.TargetService' \
    'D/OverlayClient: bind plain -> test.overlay.target/test.overlay.target.TargetService' \
    'D/OverlayClient: resolve state -> none' \
    'D/OverlayClient: signatures provider missing' \
    'D/OverlayClient: signatures target n=0 multiple=false installer=null' \
    'D/OverlayClient: started -> test.overlay.target/test.overlay.target.TargetService' \
    | sort)" "$(echo "$client" | sort)"
stopped test.overlay.client
stopped test.overlay.target

broker=$(broker_of_prefix)
[ -z "$broker" ] || kill $broker 2> /dev/null || true

if [ $fail -ne 0 ]; then
    for f in "$t"/*.log "$DROIDUIN_ROOT"/log/*.log*; do
        echo "--- $f" >&2
        grep -e OverlayClient -e OverlayProvider -e OverlayTarget -e AppThread -e Launcher \
            -e droiduin-system -e Exception -e '^W/' -e '^E/' "$f" | head -60 >&2 || true
    done
    exit 1
fi
echo "overlay.sh passed"
