#!/bin/sh
# Desktop notifications end to end, never on the desktop's own session bus: starts a private
# dbus-daemon (no service directories, so nothing can be activated on it) and the fake
# notification server (crates/dbus-lite/examples/fake_notifications.rs), runs the
# notifications test APK against them, and checks both sides: channels, Notify arguments
# (summary, escaped body, actions, hints, image), an update replacing its notification,
# cancel closing it, a button and a click sending their PendingIntents (with auto-cancel),
# a click's activation token (ActivationToken before ActionInvoked) reaching the activity start
# its receiver makes, a dismissal sending the delete intent, and a custom layout without a title (drawn as the
# image at the desktop notification width, its texts as summary and body). A run on the bus without a server checks
# that notifications are then only recorded. A last run posts 100 progress updates in 2 s
# from a worker thread: few reach the server, all silent replacements, the last state among
# them; a new title with only-alert-once stays silent; cancel closes it; and a notification the
# server refuses twice (as a server limiting a client does) arrives after the back-off, with one
# warning logged.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Settings from the store only; notifications only on the bus named below.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/notifications/build.sh > /dev/null
sh tests/build.sh
sh tests/build.sh -p dbus-lite --example fake_notifications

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

# Progress burst, then a refused notification.
start=$(wc -l < "$root/server.log")
control Refuse string:Retry uint32:2
DROIDUIN_ROOT=$root/prefix timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dnotifications.progress=1 "$apk" > "$root/progress.log" 2>&1 &
app=$!
pids="$pids $app"
wait_for "$root/progress.log" '^D/Notifications: retry posted$'
wait_for "$root/server.log" '^Notify id=[0-9]* app=Notify Test replaces=0 icon=[^ ]* summary=Retry '
retry=$(grep '^Notify id=[0-9]* app=Notify Test replaces=0 icon=[^ ]* summary=Retry ' "$root/server.log")
retry_id=${retry#Notify id=}
retry_id=${retry_id%% *}
control Close uint32:"$retry_id" uint32:2
wait "$app" || fail "progress run exited nonzero"
progress=$(tail -n +$((start + 1)) "$root/server.log")
down=$(echo "$progress" | grep ' summary=Downloading ')
sends=$(echo "$down" | wc -l)
first=$(echo "$down" | head -1)
id=${first#Notify id=}
id=${id%% *}
# One at once, then one per 500 ms at most over the burst (~2 s), plus its trailing update.
burst=$(sed -n 's/^D\/Notifications: progress posted in \([0-9]*\) ms$/\1/p' "$root/progress.log")
max=$((2 + burst / 500))
[ "$sends" -ge 2 ] && [ "$sends" -le "$max" ] \
    || { echo "$down" >&2; fail "$sends Notify calls for 100 progress updates in $burst ms (max $max)"; }
case $first in
*replaces=0\ *) ;;
*) fail "the first progress post replaced something: $first" ;;
esac
case $first in
*suppress-sound*) fail "the first progress post was silent: $first" ;;
esac
if echo "$down" | tail -n +2 | grep -v "^Notify id=$id app=Notify Test replaces=$id .*suppress-sound:true" >&2; then
    fail "a progress update was not a silent replacement"
fi
echo "$down" | tail -1 | grep -q ' body=99 / 100 .*value:99 ' || { echo "$down" >&2; fail "the last progress state was not delivered"; }
shape=$(echo "$progress" | awk '/ summary=Downloading / { if (!p) print "(progress)"; p = 1; next } { print }')
want_shape="GetCapabilities
(progress)
Notify id=$id app=Notify Test replaces=$id icon=$entry summary=Installing body= actions= hints=desktop-entry:$entry,resident:true,suppress-sound:true,urgency:1 timeout=-1
CloseNotification id=$id
Notify refused summary=Retry
Notify refused summary=Retry
Notify id=$retry_id app=Notify Test replaces=0 icon=$entry summary=Retry body= actions= hints=desktop-entry:$entry,urgency:1 timeout=-1"
if [ "$shape" != "$want_shape" ]; then
    printf '%s\n' "$want_shape" > "$root/want-progress.txt"
    printf '%s\n' "$shape" > "$root/got-progress.txt"
    diff -u "$root/want-progress.txt" "$root/got-progress.txt" >&2 || true
    fail "progress run differs"
fi
warnings=$(grep -c '^W/droiduin: notification not shown' "$root/progress.log" || true)
[ "$warnings" = 1 ] || fail "$warnings warnings for the refused notification, want 1"
grep -q '^D/NotificationManager: Notification 5: [0-9]* updates coalesced$' "$root/progress.log" \
    || fail "coalesced updates not in the detailed log"

# Allow privately: app sees notifications enabled and active, desktop server receives none.
start=$(wc -l < "$root/server.log")
mkdir -p "$root/prefix/data/system"
cat > "$root/prefix/data/system/permissions.toml" <<'EOF'
[default]
version = "3"

[app."com.example.notifications"]
notifications = "private"
EOF
DROIDUIN_ROOT=$root/prefix timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dnotifications.offline=1 "$apk" > "$root/private.log" 2>&1 \
    || fail "private run exited nonzero"
grep -q '^D/Notifications: service same=true enabled=true$' "$root/private.log" \
    || fail "private run did not report notifications enabled"
grep -q '^D/Notifications: active ' "$root/private.log" \
    || fail "private run did not record active notifications"
grep -q '^I/NotificationManager: Notification .* suppressed: notifications are private$' \
    "$root/private.log" \
    || fail "private run did not log suppression"
private_server=$(tail -n +$((start + 1)) "$root/server.log")
[ -z "$private_server" ] \
    || fail "private run sent notifications to desktop server: $private_server"

echo "ok: notifications ($(echo "$got_server" | wc -l) server calls, $(echo "$got_app" | wc -l) app lines; $sends Notify calls for 100 progress updates in $burst ms)"
