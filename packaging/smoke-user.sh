#!/bin/sh
# packaging/smoke.sh's steps as the container's test user (smoke-container.sh runs them):
#   first     doctor, install the app (which sets the prefix up), run it to its first frame
#   again     run it again (it maps the AOT cache the first run left)
#   upgraded  after a package update: run it again (the prefix is set up for the new version)
#   removed   after the package's removal: the app and its data are still there, its entry
#             hidden (TryExec)
# Each run is under a headless cage with no host desktop, bus or sound.
set -eu
step=$1
res=/results
app=/apks/app.apk
export XDG_RUNTIME_DIR=/tmp/xdg-$(id -u) DROIDUIN_HOST=none DROIDUIN_AUDIO=null
export WLR_BACKENDS=headless WLR_RENDERER=pixman WLR_LIBINPUT_NO_DEVICES=1
mkdir -p -m 0700 "$XDG_RUNTIME_DIR"
result() { echo "RESULT $step: $*"; }
fail() { result "FAIL: $*"; exit 1; }
log=$HOME/.droiduin/log/$PKG.log

# in_cage <out> <command...>: the command in a headless cage, its output to <out>.
in_cage() {
    o=$1
    shift
    timeout -k 5 180 cage -- sh -c '"$@" > "$0" 2>&1; echo "exit $?" >> "$0"' "$o" "$@" \
        > "$o.cage" 2>&1 || true
}

# run_app <name>: runs the app until its first frame is on screen (or 120 s pass).
run_app() {
    rm -f "$log"
    timeout -k 5 150 cage -- droiduin run --log "$PKG" > "$res/run-$1.out" 2>&1 &
    cage_pid=$!
    i=0
    until grep -q "First frame on screen" "$log" 2> /dev/null || [ $i -ge 240 ]; do
        sleep 0.5
        i=$((i + 1))
    done
    kill "$cage_pid" 2> /dev/null || true
    wait "$cage_pid" 2> /dev/null || true
    droiduin stop "$PKG" > /dev/null 2>&1 || true
    cp "$log" "$res/run-$1.log" 2> /dev/null && chmod a+r "$res/run-$1.log" || true
    grep -q "First frame on screen" "$res/run-$1.log" 2> /dev/null ||
        fail "$1: no first frame (run-$1.log, run-$1.out)"
    result "$1: $(grep -m1 -o 'First frame on screen.*' "$res/run-$1.log")"
    # The cache creation (detached, after the run) finishes before the next step.
    i=0
    while [ -e "$HOME/.droiduin/data/app/$PKG/aot.aotconf" ] && [ $i -lt 240 ]; do
        sleep 0.5
        i=$((i + 1))
    done
}

case $step in
    first)
        result "$(droiduin --version) at $(readlink -f "$(command -v droiduin)")"
        in_cage "$res/doctor.txt" droiduin doctor
        grep -E '^  (error|warn) ' "$res/doctor.txt" | sed 's/^/RESULT first: doctor /' || true
        result "doctor: $(tail -n 2 "$res/doctor.txt" | paste -sd ' ')"
        # Nothing is set up before the first command: doctor says so, without a warning.
        ! grep -E '^  warn +(Setup|Broker units) ' "$res/doctor.txt" || fail "doctor warns before setup"
        droiduin install "$app" > "$res/install.out" 2>&1 || { cat "$res/install.out"; fail "install"; }
        grep -q "setting up" "$res/install.out" || fail "install did not set the prefix up"
        result "install: $(grep -m1 '^Installed' "$res/install.out")"
        # FFmpeg as setup's encoder probe found it (it opens each encoder).
        grep -E '^  \S+ +FFmpeg ' "$res/doctor.txt" | sed 's/^/RESULT first: doctor /' || true
        cp "$HOME/.droiduin/data/system/media_codecs.toml" "$res/" 2> /dev/null || true
        result "encoders that open: $(grep -c 'name' "$res/media_codecs.toml" 2> /dev/null || echo none)"
        run_app first
        ;;
    again)
        run_app again
        grep -m1 'AOT cache' "$res/run-again.log" | sed 's/^/RESULT again: /' || true
        # What the runs found out: the sandbox and the display's.
        in_cage "$res/doctor-again.txt" droiduin doctor
        grep -E '^  \S+ +(Sandbox|Display sandbox|Setup) ' "$res/doctor-again.txt" | sed 's/^/RESULT again: doctor /' || true
        ;;
    upgraded)
        before=$(cat "$HOME/.droiduin/data/system/setup")
        run_app upgraded
        grep -q "setting up" "$res/run-upgraded.out" || fail "the update did not set the prefix up"
        [ "$(cat "$HOME/.droiduin/data/system/setup")" != "$before" ] || fail "setup stamp unchanged"
        in_cage "$res/doctor-upgraded.txt" droiduin doctor
        grep -E '^  (error|warn) ' "$res/doctor-upgraded.txt" | sed 's/^/RESULT upgraded: doctor /' || true
        result "doctor: $(tail -n 2 "$res/doctor-upgraded.txt" | paste -sd ' ')"
        ;;
    removed)
        command -v droiduin > /dev/null && fail "droiduin still on PATH"
        [ -f "$HOME/.droiduin/data/app/$PKG/base.apk" ] || fail "the app is gone"
        [ -d "$HOME/.droiduin/data/data/$PKG" ] || fail "the app's data is gone"
        # Its menu entry stays (for a reinstall), hidden: its TryExec binary is gone.
        try=$(sed -n 's/^TryExec=//p' "$HOME/.local/share/applications/droiduin-$PKG.desktop")
        [ -n "$try" ] && [ ! -e "$try" ] || fail "app entry's TryExec: '$try'"
        result "apps and data kept: $(du -sh "$HOME/.droiduin" | cut -f1)"
        ;;
esac
