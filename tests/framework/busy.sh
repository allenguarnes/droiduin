#!/bin/sh
# A busy main thread keeps its windows: the interactive test APK blocks its main thread for
# 10 s (first click) while wl-inject floods pointer motion and clicks in a headless cage. The
# display's reader thread keeps draining the socket, so cage never disconnects the app; once
# unblocked, the app gets the clicks in order, the motion coalesced (a few hover moves for
# the 6000 sent), logs the stall once as "not responding" with the main thread's stack (in
# the click handler's sleep), and still renders (the fourth click turns the window green).
# Before that, Application.onCreate takes 6 s behind the starting window while the pointer
# moves over it: startup has a longer grace, so that stall is not logged.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/interactive/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/busy
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

# The Button is at [540,358][740,414] (1280x720, density 1; see input.sh). Each burst wiggles
# the pointer over the empty top-left area, then clicks the Button.
burst() {
    i=0
    while [ $i -lt 1000 ]; do
        echo "move 100 100"
        echo "move 120 110"
        i=$((i + 1))
    done
    echo "click 640 386"
}
{
    echo 'wait-log "^D/Busy: starting$" 30000'
    echo 'move 200 200'
    echo 'move 220 210'
    echo 'wait-log "^D/Busy: started$" 10000'
    echo 'wait-log "^I/Window: First frame on screen" 30000'
    echo 'click 640 386'
    echo 'wait-log "^D/Busy: blocking$"'
    burst
    burst
    burst
    echo 'wait-log "^D/Busy: unblocked$" 20000'
    echo 'wait-log "^D/Busy: click 4 " 10000'
    echo 'wait 300'
    echo "screenshot $root/after.png"
    echo 'expect-pixel 100 100 #00ff00 8'
    echo 'key Escape'
    echo 'wait-exit 30000'
} > "$root/steps"

target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.busy=1 -J-Dinteractive.slowstart=1 \
    tests/apks/interactive/build/interactive.apk 2> "$root/inject.log" &
inject=$!
# While the app is blocked, sample what cage has queued on the sockets of its display (its
# runtime dir is named after wl-inject's pid): a client that stops reading lets the kernel
# queue fill (about 208 KiB), and then a compositor with a bounded buffer disconnects it
# (cage here buffers without limit, so only the queue shows it).
queued=0
while kill -0 "$inject" 2> /dev/null; do
    if grep -q '^D/Busy: blocking$' "$log" 2> /dev/null && ! grep -q '^D/Busy: unblocked$' "$log"; then
        q=$(ss -xn 2> /dev/null | awk -v p="wl-inject-$inject-" 'index($5, p) && $4 > m { m = $4 } END { print m + 0 }')
        [ "$q" -gt "$queued" ] && queued=$q
    fi
    sleep 0.2
done
wait "$inject" || {
    echo "FAIL: wl-inject failed:" >&2
    tail -3 "$root/inject.log" >&2
    echo "app log:" >&2
    grep -v '\[INFO\]' "$log" >&2 || true
    exit 1
}

fail() {
    echo "FAIL: $1; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2
    exit 1
}
grep -q 'Wayland connection lost' "$log" && fail "the compositor disconnected the app"
[ "$queued" -lt 65536 ] || fail "cage queued $queued bytes for the blocked app: nobody read the socket"
# Clicks in order. The backlog is delivered at once and clicks run posted after it, so the
# hover moves of all three bursts (6000 sent) show up by the first click after the stall.
got=$(grep '^D/Busy: click ' "$log" | sed 's/ hovers .*//; s/^D\/Busy: //' | tr '\n' ' ')
[ "$got" = "click 1 click 2 click 3 click 4 " ] || fail "clicks: got '$got'"
hovers=$(grep '^D/Busy: click [2-4] ' "$log" | sed 's/.* hovers //' | awk '{ n += $1 } END { print n + 0 }')
[ "$hovers" -ge 1 ] && [ "$hovers" -le 30 ] || fail "$hovers hover moves for 6000 (want 1 to 30)"
anr=$(grep -c '^W/droiduin: com.example.interactive not responding (main thread busy [5-9] s)$' "$log" || true)
# One: the 6 s Application.onCreate would be a second.
[ "$anr" = 1 ] || fail "$anr 'not responding' lines (want 1)"
sed -n '/^W\/droiduin: main thread stack (TIMED_WAITING):$/,/MainActivity/p' "$log" |
    grep -q 'at android\.os\.SystemClock\.sleep' || fail "no main thread stack in the sleep"
echo "ok: busy (6 s Application.onCreate not logged; 10 s stall survived; 4 clicks in order; 6000 moves coalesced to $hovers; ANR logged once, with the main thread's stack; at most $queued bytes queued)"
