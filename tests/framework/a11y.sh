#!/bin/sh
# Accessibility over AT-SPI2, never on the desktop's buses: starts a private session bus and a
# private accessibility bus (tests/hub/bus.conf: no service directories, so nothing can be
# activated on them), at-spi2-registryd on the accessibility bus, and an event listener
# (crates/dbus-lite/examples/atspi_probe.rs). Then runs the a11y test APK headless against
# them and checks, through the registry's desktop:
#   - roles, names and states of the frame, heading, button, check box, entry, image, slider
#     and list rows;
#   - Action.DoAction click reaches the button's onClick (which logs the enabled accessibility
#     services: one AccessibilityServiceInfo standing for the AT-SPI client) and toggles the
#     check box;
#   - Text of the entry, EditableText.SetTextContents, Value of the slider, extents;
#   - focus, checked-state and text-changed events arrive as signals;
#   - an event for a virtual node no assistive technology has seen does not fetch it.
# Prints the tree query time. Then, when tests/compat/survey.sh fetched it, LibreSudoku
# (Compose) through AT-SPI only: its welcome screen's named Start button, a DoAction to the
# home screen (Play, navigation tabs as list items), Play to the quick tour dialog.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
registryd=$(ls /usr/lib/at-spi2-registryd /usr/libexec/at-spi2-registryd 2> /dev/null | head -1) || true
if [ -z "$registryd" ]; then
    echo "skip: a11y (no at-spi2-registryd)"
    exit 0
fi
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/a11y/build.sh > /dev/null
sh tests/build.sh -p droiduin
sh tests/build.sh -p dbus-lite --example atspi_probe
probe=target/debug/examples/atspi_probe

root=$PWD/target/framework-tests/a11y
rm -rf "$root"
mkdir -p "$root"
pids=
cleanup() {
    for pid in $pids; do
        kill "$pid" 2> /dev/null || true
    done
}
trap cleanup EXIT INT TERM

fail() {
    echo "FAIL: $1" >&2
    for f in "$root"/*.log "$root"/*/*.log; do
        [ -f "$f" ] || continue
        echo "--- $f" >&2
        grep -v '^\[' "$f" | tail -n 40 >&2
    done
    exit 1
}

# Waits (up to 30 s) until file $1 has a line matching $2.
wait_for() {
    i=0
    until grep -q -- "$2" "$1" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le 300 ] || fail "timed out waiting for '$2' in $1"
        sleep 0.1
    done
}

# expect <what> <text> <pattern>
expect() {
    echo "$2" | grep -q -- "$3" || fail "$1: '$3' not in: $2"
}

# Two private buses; their addresses come back on fd 3.
for bus in session a11y; do
    dbus-daemon --config-file=tests/hub/bus.conf --nofork --print-address=3 \
        3> "$root/$bus.address" 2> "$root/$bus-bus.log" &
    pids="$pids $!"
done
wait_for "$root/session.address" unix:
wait_for "$root/a11y.address" unix:
export DBUS_SESSION_BUS_ADDRESS="$(head -1 "$root/session.address")"
export AT_SPI_BUS_ADDRESS="$(head -1 "$root/a11y.address")"
env -u WAYLAND_DISPLAY -u DISPLAY "$registryd" > "$root/registryd.log" 2>&1 &
pids="$pids $!"
i=0
until busctl --address="$AT_SPI_BUS_ADDRESS" status org.a11y.atspi.Registry > /dev/null 2>&1; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "registry did not start"
    sleep 0.1
done
"$probe" listen object:state-changed focus: object:text-changed window: > "$root/events.log" 2>&1 &
pids="$pids $!"
wait_for "$root/events.log" '^listening$'

# run <name> <apk> <pkg>: installs into its own prefix and starts the app headless.
run() {
    dir=$root/$1
    mkdir -p "$dir"
    DROIDUIN_ROOT=$dir/prefix XDG_DATA_HOME=$dir/xdg target/debug/droiduin install \
        --framework target/framework "$2" > "$dir/install.log" 2>&1 || fail "$1 install"
    DROIDUIN_ROOT=$dir/prefix XDG_DATA_HOME=$dir/xdg timeout 120 target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.headless=1 "$3" > "$dir/app.log" 2>&1 &
    app=$!
    pids="$pids $app"
}

run views tests/apks/a11y/build/a11y.apk com.example.a11y
log=$root/views/app.log
wait_for "$log" '^D/A11yTest: ready$'
wait_for "$root/events.log" 'Window:Create: .* "A11y Test"'

tree=$("$probe" tree) || fail "tree query failed"
echo "$tree" > "$root/views/tree.txt"
expect app "$tree" '^application "A11y Test" '
expect frame "$tree" '^  frame "A11y Test" \[active,enabled,showing\]'
expect heading "$tree" 'heading "Accessibility test"'
expect button "$tree" 'push button "PRESS ME" \[enabled,focusable,showing\]'
expect checkbox "$tree" 'check box "Wi-Fi" \[enabled,focusable,showing,checkable\]'
expect entry "$tree" 'entry "Your name" \[editable,enabled,focusable,'
expect image "$tree" 'image "Logo"'
expect slider "$tree" 'slider "Volume"'
expect list "$tree" '^    list ""'
expect row "$tree" '^      list item "Row 0" \[enabled,showing\]'
query=$(echo "$tree" | tail -1)

expect click "$("$probe" do 'push button' 'PRESS ME' click)" 'done=true'
wait_for "$log" '^D/A11yTest: clicked$'
wait_for "$log" '^D/A11yTest: services droiduin/at-spi spoken=true touch=false$'

expect focus "$("$probe" do 'check box' 'Wi-Fi' focus)" 'done=true'
wait_for "$root/events.log" '^event Focus:Focus: '
wait_for "$root/events.log" '^event Object:StateChanged:focused 1 '
expect check "$("$probe" do 'check box' 'Wi-Fi' click)" 'done=true'
wait_for "$log" '^D/A11yTest: checked=true$'
wait_for "$root/events.log" '^event Object:StateChanged:checked 1 '
expect checked "$("$probe" tree)" 'check box "Wi-Fi" \[checked,enabled,focusable,focused,showing,checkable\]'

expect text "$("$probe" text entry 'Your name')" '^text=Ada count=3 '
expect settext "$("$probe" settext entry 'Your name' 'Grace')" 'done=true'
wait_for "$log" '^D/A11yTest: text=Grace$'
wait_for "$root/events.log" '^event Object:TextChanged:insert 0 5 .* "Grace"$'
expect text "$("$probe" text entry 'Your name')" '^text=Grace count=5 caret=5$'
extents=$("$probe" extents entry 'Your name')
echo "$extents" | grep -q '^extents=0,[0-9]*,[1-9][0-9]*,[1-9][0-9]*$' || fail "entry extents: $extents"

slider=$(echo "$tree" | sed -n 's/.*slider "Volume" \[[^]]*\] \([^ ]*\) \([^ ]*\)$/\1 \2/p')
value=$(busctl --address="$AT_SPI_BUS_ADDRESS" get-property $slider org.a11y.atspi.Value CurrentValue)
[ "$value" = "d 30" ] || fail "slider value: $value"

# An event for a virtual node no assistive technology has seen is not fetched: an app's info
# for a child built before its parent's (Compose's drawing order) never happens that way.
wait_for "$log" '^D/A11yTest: virtual change sent$'
sleep 0.5
! grep -q '^D/A11yTest: virtual 5 built$' "$log" || fail "an unseen virtual node was fetched for its event"

kill "$app" 2> /dev/null || true
! grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log" || fail "framework gaps"
echo "  a11y test app: $query (tree query)"

sudoku=target/apks/compat/com.kaajjo.libresudoku_22.apk
if [ -f "$sudoku" ]; then
    run sudoku "$sudoku" com.kaajjo.libresudoku
    log=$root/sudoku/app.log
    wait_for "$root/events.log" 'Window:Create: .* "LibreSudoku"'
    i=0
    until "$probe" tree > "$root/sudoku/tree.txt" 2> /dev/null \
        && grep -q 'push button "Start"' "$root/sudoku/tree.txt"; do
        i=$((i + 1))
        [ $i -le 120 ] || fail "LibreSudoku welcome screen has no Start button"
        sleep 0.5
    done
    expect start "$("$probe" do 'push button' Start click)" 'done=true'
    i=0
    until "$probe" tree > "$root/sudoku/home.txt" 2> /dev/null \
        && grep -q 'push button "Play"' "$root/sudoku/home.txt"; do
        i=$((i + 1))
        [ $i -le 120 ] || fail "LibreSudoku home screen has no Play button"
        sleep 0.5
    done
    home=$(cat "$root/sudoku/home.txt")
    expect tabs "$home" 'list item "Home" \[enabled,focusable,selected,showing\]'
    expect tabs "$home" 'list item "Statistics"'
    expect play "$("$probe" do 'push button' Play click)" 'done=true'
    i=0
    until "$probe" tree > "$root/sudoku/tree.txt" 2> /dev/null \
        && grep -q 'push button "Got it"' "$root/sudoku/tree.txt"; do
        i=$((i + 1))
        [ $i -le 120 ] || fail "LibreSudoku quick tour dialog never appeared"
        sleep 0.5
    done
    grep -q '^  dialog ' "$root/sudoku/tree.txt" || fail "the quick tour is not a dialog"
    kill "$app" 2> /dev/null || true
    ! grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log" \
        || fail "LibreSudoku framework gaps"
    echo "  LibreSudoku: $(tail -1 "$root/sudoku/home.txt") (home screen tree query)"
fi
echo "ok: a11y ($(grep -c '^event ' "$root/events.log") events)"
