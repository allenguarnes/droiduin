#!/bin/sh
# Closing an app's window quits the app, as removing its task from Android's recents does, in
# a headless cage (tools/wl-inject, 420x900, density 1) with Droiduin's title bar (Close at
# (398,20)). The interactive test APK with interactive.close: a click on its Button (at
# (210,495)) starts a second, orange Activity; a started stopWithTask service runs.
#
# 1. Close: the window is hidden at once (logged), both Activities are destroyed (top first),
#    the service gets onTaskRemoved and is destroyed, and the process exits 0 at once, as
#    Android kills it: the SharedPreferences
#    write the main Activity's onDestroy applied is on disk, the app's shutdown hook never
#    ran, and the non-daemon thread it left in a native poll kept nothing waiting (the run
#    ends within 3 s of the click; the VM's own exit waits 300 ms for such a thread).
# 2. Hung before Close (interactive.close=hang: a click on the second Activity blocks its main
#    thread for 30 s), then Close: the main thread never sees that click, but the prompt's own
#    watchdog does: the window is hidden at once (cage's black where the orange was 150 ms
#    after the click) and, once the click is 500 ms unanswered, Droiduin's "isn't responding"
#    prompt comes up in a window of its own (screenshot). Wait hides it and it
#    comes back after 5 s; Force quit ends every process of the app at once (supervisor, app
#    process, sandbox), and the run records status 143: stopped, not crashed.
#    The same with a close the compositor asks for (cage's xdg_toplevel.close, as Alt+F4 or
#    a taskbar's Close send; wl-inject close-window): the watchdog dispatches the toplevels'
#    queue, so the window is hidden at once and the prompt comes up 500 ms later.
# 3. Frozen (interactive.close=freeze: hung, then the whole process SIGSTOPped 1.5 s after the
#    click), then Close: the prompt comes up (the app hung first) but no one answers it before
#    the process freezes; its watchdog had told the supervisor a close is pending, and once
#    those notices stop for 3 s the supervisor stops the app (status 143).
# 4. Busy: hung past the ANR threshold (the "not responding" log line, once input waits), a
#    click on the window brings up the prompt (screenshot); Force quit ends the app.
# 5. Stuck (interactive.close=stuck: the second Activity's onDestroy blocks for 30 s), then
#    Close: the window is gone 100 ms after the click (cage's black where the orange was),
#    though the app is still tearing down; 5 s later the prompt comes up in a window of its
#    own (the card on nothing: the closed window stays hidden; screenshot), Wait takes it away
#    until the next 5 s, Force quit ends the app.
# 6. Relaunch right after Close, while the first run's VM writes the AOT cache's training data:
#    the ending process has marked its instance lock as ending (the hub then shows the app
#    stopped) while it still holds it; the launch is not lost to it; the app's window shows
#    again; the second run is closed by the compositor (close-window) and exits 0.
# 7. Back (interactive.close=back): a click on the second Activity calls moveTaskToBack(true)
#    from a thread of its own, as a Unity game's quit does; cage can't minimize (no such
#    wm_capabilities), so the window closes as Close does: hidden, the task removed, exit 0.
# The prompt's layout is unit-tested in crates/droiduin/src/display/caption/prompt.rs.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/interactive/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/close
rm -rf "$root" && mkdir -p "$root"
fw=$PWD/$root/fw
# The framework without the shared base archive's class list (cds/base.rs): every first
# run of an app records its AOT cache, as these checks expect.
mkdir -p "$fw"
for f in target/framework/*.jar target/framework/framework-res.apk target/framework/fonts; do
    [ ! -e "$f" ] || ln -s "$PWD/$f" "$fw/"
done
apk=tests/apks/interactive/build/interactive.apk

# run NAME MODE: the interactive APK with interactive.close=MODE in prefix $root/NAME, the
# steps in $root/NAME.steps. The app runs under sh, which logs its exit status and exits 0,
# so a force quit does not fail the run.
run() {
    log=$root/$1.log
    target/debug/wl-inject --size 420x900 --log "$log" --script "$root/$1.steps" -- \
        sh -c "env DROIDUIN_CAPTION=always DROIDUIN_ROOT='$root/$1/prefix' target/debug/droiduin \
        run --framework $fw -J-Ddroiduin.density=1 -J-Dinteractive.close=$2 \
        '$apk'; echo \"app exit \$?\"" || {
        echo "FAIL: $1: wl-inject failed; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2 || true
        exit 1
    }
    if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$log"; then
        echo "FAIL: $1: framework gaps, uncaught exceptions or panics:" >&2
        grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$log" >&2
        exit 1
    fi
}

# want NAME PATTERN: the log of run NAME has a line matching PATTERN.
want() {
    grep -q "$2" "$root/$1.log" || {
        echo "FAIL: $1: no line matches $2; app log:" >&2
        grep '^D/Close\|^I/ActivityTask\|^I/droiduin\|^W/droiduin\|^app exit' "$root/$1.log" >&2
        exit 1
    }
}

# status NAME N: the exit record of run NAME says N.
status() {
    got=$(head -n 1 "$root/$1/prefix/data/data/com.example.interactive/.droiduin_exit" 2> /dev/null || true)
    [ "$got" = "status $2" ] || {
        echo "FAIL: $1: exit record '$got', want 'status $2'" >&2
        exit 1
    }
}

# 1. Close finishes both Activities and the service hears the task go. This is the app's
#    first run, which records the AOT cache at exit (1-3 s, more on a loaded machine), so the
#    exit gets room; the stray thread and shutdown hook checks still show nothing waits on them.
cat > "$root/close.steps" << EOF
wait-log "^D/Close: service started" 30000
wait-log "^I/Window: First frame on screen" 30000
wait 300
click 210 495
wait-log "^D/Close: second created"
wait 500
click 398 20
wait-exit 20000
EOF
run close 1
got=$(grep '^D/Close: \|^I/ActivityTask: Removing' "$root/close.log" | sed 's/^[A-Z]\/[A-Za-z]*: //')
want='service started
second created
Removing the task: finishing 2 activities
second destroyed
main destroyed
service task removed android.intent.action.MAIN
service destroyed'
[ "$got" = "$want" ] || {
    printf 'FAIL: close:\n--- want\n%s\n--- got\n%s\n' "$want" "$got" >&2
    exit 1
}
want close '^I/droiduin: window 0: closed: hidden$'
want close '^app exit 0$'
status close 0
grep -q '<string name="destroyed">main</string>' \
    "$root/close/prefix/data/data/com.example.interactive/shared_prefs/close.xml" || {
    echo "FAIL: close: the SharedPreferences write applied in onDestroy is not on disk" >&2
    exit 1
}

# 2. Close on an app hung before it: hidden at once, the prompt in a window of its own, Wait,
#    the prompt again, Force quit. The card is centered: Wait at (212,495), Force quit at
#    (316,495).
cat > "$root/hung.steps" << EOF
wait-log "^I/Window: First frame on screen" 30000
wait 300
click 210 495
wait-log "^D/Close: second created"
wait 800
click 210 300
wait-log "^D/Close: hanging$"
wait 600
click 398 20
wait 150
expect-pixel 20 300 #000000 6
wait-log "Close not taken by the main thread in [0-9]* ms$" 1000
wait-log "not-responding prompt shown .still running after close.$" 1000
wait 300
screenshot $root/prompt.png
expect-pixel 20 300 #000000 6
expect-pixel 200 420 #ffffff 4
click 212 495
wait-log "not-responding prompt: Wait$"
wait 300
expect-pixel 200 420 #000000 6
wait 5800
expect-pixel 200 420 #ffffff 4
click 316 495
wait-exit 15000
EOF
run hung hang
want hung '^I/droiduin: stopping the app now$'
want hung '^app exit 143$'
status hung 143
[ "$(grep -c 'not-responding prompt shown' "$root/hung.log")" = 2 ] || {
    echo "FAIL: hung: the prompt did not come back after Wait" >&2
    exit 1
}
! grep -q '^D/Close: unhung' "$root/hung.log" || {
    echo "FAIL: hung: the app outlived Force quit" >&2
    exit 1
}

# 2b. The compositor's close on a hung app: hidden at once, the prompt, Force quit.
cat > "$root/hung-wm.steps" << EOF
wait-log "^I/Window: First frame on screen" 30000
wait 300
click 210 495
wait-log "^D/Close: second created"
wait 800
click 210 300
wait-log "^D/Close: hanging$"
wait 600
close-window
wait 150
expect-pixel 20 300 #000000 6
wait-log "Close not taken by the main thread in [0-9]* ms$" 1000
wait-log "not-responding prompt shown .still running after close.$" 1000
wait 300
expect-pixel 200 420 #ffffff 4
click 316 495
wait-exit 15000
EOF
run hung-wm hang
want hung-wm '^I/droiduin: stopping the app now$'
want hung-wm '^app exit 143$'
status hung-wm 143

# 3. Close, then the whole process freezes: the supervisor stops it.
cat > "$root/frozen.steps" << EOF
wait-log "^I/Window: First frame on screen" 30000
wait 300
click 210 495
wait-log "^D/Close: second created"
wait 800
click 210 300
wait-log "^D/Close: freezing$"
wait 300
click 398 20
wait-exit 10000
EOF
run frozen freeze
want frozen 'stopped answering after a close$'
want frozen '^I/droiduin: stopping the app now$'
want frozen '^app exit 143$'
status frozen 143

# 4. Busy past the ANR threshold: a click brings up the prompt.
cat > "$root/busy.steps" << EOF
wait-log "^I/Window: First frame on screen" 30000
wait 300
click 210 495
wait-log "^D/Close: second created"
wait 800
click 210 300
wait-log "^D/Close: hanging$"
move 210 600
wait-log "not responding .main thread busy" 10000
click 210 700
wait-log "not-responding prompt shown .main thread busy.$" 5000
wait 300
screenshot $root/busy.png
expect-pixel 20 300 #995100 6
click 316 495
wait-exit 15000
EOF
run busy hang
want busy '^I/droiduin: window 0: not-responding prompt: Force quit$'
want busy '^app exit 143$'
status busy 143

# 5. Close while the app's teardown hangs: hidden at once, the prompt in a window of its own.
cat > "$root/stuck.steps" << EOF
wait-log "^I/Window: First frame on screen" 30000
wait 300
click 210 495
wait-log "^D/Close: second created"
wait 800
expect-pixel 20 300 #ff8800 6
click 398 20
wait 100
expect-pixel 20 300 #000000 6
expect-pixel 210 600 #000000 6
wait-log "^D/Close: stuck in onDestroy$"
wait-log "not-responding prompt shown .still running after close.$" 15000
wait 300
screenshot $root/alone.png
expect-pixel 20 300 #000000 6
expect-pixel 200 420 #ffffff 4
click 212 495
wait-log "not-responding prompt: Wait$"
wait 300
expect-pixel 200 420 #000000 6
wait 5800
expect-pixel 200 420 #ffffff 4
click 316 495
wait-exit 15000
EOF
run stuck stuck
want stuck '^I/droiduin: window 0: closed: hidden$'
want stuck '^app exit 143$'
status stuck 143
[ "$(grep -c 'not-responding prompt shown' "$root/stuck.log")" = 2 ] || {
    echo "FAIL: stuck: the prompt did not come back after Wait" >&2
    exit 1
}

# 6. A relaunch while the first run's VM still writes the AOT cache's training data (each
#    run here is its prefix's first, so it records): the ending process leaves the launch to
#    what runs next, so it starts once that process is gone, and its window shows (its output
#    is prefixed "2: ").
cat > "$root/relaunch.sh" << EOF
run() {
    env DROIDUIN_CAPTION=always DROIDUIN_ROOT='$root/relaunch/prefix' target/debug/droiduin \
        run --framework $fw -J-Ddroiduin.density=1 '$apk'
}
run & first=\$!
lock='$root/relaunch/prefix/data/data/com.example.interactive/.droiduin_launch.lock'
until grep -q 'closed: hidden' '$root/relaunch.log'; do sleep 0.01; done
i=0
until [ "\$(sed -n 2p "\$lock")" = ending ]; do
    i=\$((i + 1)); [ \$i -lt 500 ] || break
    sleep 0.01
done
flock -n -s "\$lock" true || echo "ending while running: \$(sed -n 2p "\$lock")"
echo relaunching
run 2>&1 | while IFS= read -r line; do printf '2: %s\\n' "\$line"; done
wait \$first
echo "app exit \$?"
EOF
cat > "$root/relaunch.steps" << EOF
wait-log "^I/Window: First frame on screen" 30000
wait 300
click 398 20
wait-log "^relaunching$" 5000
wait-log "^2: I/Window: First frame on screen" 30000
wait 300
close-window
wait-exit 15000
EOF
target/debug/wl-inject --size 420x900 --log "$root/relaunch.log" --script "$root/relaunch.steps" \
    -- sh "$root/relaunch.sh" || {
    echo "FAIL: relaunch: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$root/relaunch.log" >&2 || true
    exit 1
}
want relaunch 'JVM start .*(recording the AOT cache)'
want relaunch '^ending while running: ending$'
want relaunch '^app exit 0$'
# The relaunch came while the first process was still there.
sed -n '/^relaunching$/,$p' "$root/relaunch.log" | grep -q '^I/droiduin: process .* exited with 0$' || {
    echo "FAIL: relaunch: the first process was gone before the relaunch" >&2
    exit 1
}

# 7. moveTaskToBack where the compositor can't minimize closes the window.
cat > "$root/back.steps" << EOF
wait-log "^I/Window: First frame on screen" 30000
wait 300
click 210 495
wait-log "^D/Close: second created"
wait 500
click 210 300
wait-exit 20000
EOF
run back back
want back '^D/Close: moved back true$'
want back '^I/droiduin: window 0: closed: hidden$'
want back '^D/Close: main destroyed$'
want back '^app exit 0$'
status back 0

echo "ok: close (Close removes the task: 2 activities, onTaskRemoved, exit 0; an app hung before Close is hidden at once and gets the not-responding prompt in a window of its own, Wait hides it until the next 5 s, Force quit ends the sandboxed process tree as stopped; the same for the compositor's close; an app frozen whole after Close is stopped by the supervisor; a click on an ANR'd window brings it up; a closed window is hidden at once, an app stuck tearing down gets the prompt in a window of its own, and a relaunch while the recording run ends, marked as ending, shows the app and the compositor's close ends it; moveTaskToBack from any thread closes the window where the compositor can't minimize)"
