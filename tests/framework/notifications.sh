#!/bin/sh
# Desktop notifications end to end, never on the desktop's own session bus: starts a private
# dbus-daemon (no service directories, so nothing can be activated on it) and the fake
# notification server (crates/dbus-lite/examples/fake_notifications.rs), runs the
# notifications test APK against them, and checks both sides: channels, Notify arguments
# (summary, escaped body, actions, hints, image), an update replacing its notification,
# cancel closing it, a button and a click sending their PendingIntents (with auto-cancel),
# a click's activation token (ActivationToken before ActionInvoked) reaching the activity start
# its receiver makes, a dismissal sending the delete intent, and a custom layout without a title (drawn as the
# image at the desktop notification width, its texts as summary and body). A second run on the bus without a server checks
# that notifications are then only recorded.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Settings from the store only; notifications only on the bus named below.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/notifications/build.sh > /dev/null
cargo build -q
cargo build -q -p dbus-lite --example fake_notifications

root=target/framework-tests/notifications
rm -rf "$root"
mkdir -p "$root"
# Desktop entries and icons never in the user's data home.
export XDG_DATA_HOME=$PWD/$root/xdg
apk=tests/apks/notifications/build/notifications.apk

# Abstract socket: no path length limit, nothing to clean up.
addr="unix:abstract=droiduin-notifications-test-$$"
cat > "$root/bus.conf" <<EOF
<!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-BUS Bus Configuration 1.0//EN"
 "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
<busconfig>
  <type>session</type>
  <listen>$addr</listen>
  <auth>EXTERNAL</auth>
  <policy context="default">
    <allow send_destination="*" eavesdrop="true"/>
    <allow eavesdrop="true"/>
    <allow own="*"/>
  </policy>
</busconfig>
EOF
export DBUS_SESSION_BUS_ADDRESS="$addr"
export DROIDUIN_NOTIFICATIONS_BUS="$addr"

pids=
cleanup() {
    for pid in $pids; do
        kill "$pid" 2> /dev/null || true
    done
}
trap cleanup EXIT INT TERM

fail() {
    echo "FAIL: $1" >&2
    for f in "$root"/*.log; do
        echo "--- $f" >&2
        cat "$f" >&2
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

control() {
    method=$1
    shift
    dbus-send --bus="$addr" --print-reply --dest=org.freedesktop.Notifications \
        /org/freedesktop/Notifications "org.droiduin.FakeNotifications.$method" "$@" > /dev/null
}

dbus-daemon --config-file="$root/bus.conf" --nofork > "$root/bus.log" 2>&1 &
pids="$pids $!"
i=0
until dbus-send --bus="$addr" --print-reply --dest=org.freedesktop.DBus /org/freedesktop/DBus \
    org.freedesktop.DBus.GetId > /dev/null 2>&1; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "private bus did not start"
    sleep 0.1
done

# No server on the bus yet: notifications are recorded, nothing is shown, nothing crashes.
log=$(DROIDUIN_ROOT=$root/prefix timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dnotifications.offline=1 "$apk" 2>&1) || {
    echo "$log" >&2
    fail "offline run exited nonzero"
}
echo "$log" | grep -q 'notifications are recorded, not shown: no notification server' \
    || { echo "$log" >&2; fail "offline run did not report the missing server"; }
echo "$log" | grep -q '^D/Notifications: done active=2$' \
    || { echo "$log" >&2; fail "offline run did not record the notifications"; }

target/debug/examples/fake_notifications > "$root/server.log" 2>&1 &
pids="$pids $!"
wait_for "$root/server.log" '^ready$'

DROIDUIN_ROOT=$root/prefix timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 "$apk" > "$root/app.log" 2>&1 &
app=$!
pids="$pids $app"
wait_for "$root/app.log" '^D/Notifications: posted$'
wait_for "$root/server.log" 'summary=Dismiss me'

control Invoke uint32:1 string:action-0
wait_for "$root/app.log" '^D/Notifications: receiver reply$'
control Invoke uint32:1 string:default string:tok-click
wait_for "$root/app.log" '^D/Notifications: receiver click$'
wait_for "$root/app.log" '^I/ActivityTask: activation token tok-click$'
wait_for "$root/server.log" '^CloseNotification id=1$'
control Close uint32:3 uint32:2
wait "$app" || fail "app exited nonzero"

entry=droiduin-com.example.notifications
got_server=$(grep -v '^ready$' "$root/server.log")
want_server="GetCapabilities
Notify id=1 app=Notify Test replaces=0 icon=$entry summary=Hello body=World\\nsub actions=default|Open|action-0|Reply hints=category:im.received,desktop-entry:$entry,image-data:4x2,urgency:1 timeout=-1
Notify id=1 app=Notify Test replaces=1 icon=$entry summary=Big title body=Big &lt;text&gt; &amp; more\\nsub actions=default|Open|action-0|Reply hints=category:im.received,desktop-entry:$entry,image-data:4x2,urgency:1 timeout=-1
Notify id=2 app=Notify Test replaces=0 icon=$entry summary=Progress body= actions= hints=desktop-entry:$entry,resident:true,suppress-sound:true,urgency:0,value:30 timeout=-1
CloseNotification id=2
Notify id=3 app=Notify Test replaces=0 icon=$entry summary=Dismiss me body=one\\ntwo actions= hints=desktop-entry:$entry,suppress-sound:true,transient:true,urgency:0 timeout=60000
Notify id=4 app=Notify Test replaces=0 icon=$entry summary=Custom title body=Custom text actions= hints=desktop-entry:$entry,image-data:360x40,suppress-sound:true,urgency:0 timeout=-1
CloseNotification id=4
CloseNotification id=1"
got_app=$(grep '^D/Notifications: ' "$root/app.log")
want_app='D/Notifications: service same=true enabled=true
D/Notifications: channels chat:Chat:4:g quiet:Quiet 2:2:null min:Min:1:null group=1
D/Notifications: active 1:null:Hello:chat 3:null:Dismiss me:min
D/Notifications: posted
D/Notifications: receiver reply
D/Notifications: receiver click
D/Notifications: receiver delete
D/Notifications: done active=0'
for side in server app; do
    eval "got=\$got_$side want=\$want_$side"
    if [ "$got" != "$want" ]; then
        printf '%s\n' "$want" > "$root/want-$side.txt"
        printf '%s\n' "$got" > "$root/got-$side.txt"
        diff -u "$root/want-$side.txt" "$root/got-$side.txt" >&2 || true
        fail "$side side differs"
    fi
done
echo "ok: notifications ($(echo "$got_server" | wc -l) server calls, $(echo "$got_app" | wc -l) app lines)"
