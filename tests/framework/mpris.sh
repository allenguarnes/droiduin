#!/bin/sh
# MediaSession as a desktop MPRIS player, never on the desktop's own session bus: starts a
# private dbus-daemon (no service directories, so nothing can be activated on it), runs the
# mediasession test APK against it, and checks that its player name appears, that
# PlaybackStatus/Metadata/Position follow the session (with PropertiesChanged), that
# Player.Pause/Seek/Next over D-Bus reach the app's MediaSession.Callback, and that Stop
# (the app releases its session) drops the name.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only; MPRIS only on the bus named below; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/mediasession/build.sh > /dev/null
sh tests/build.sh

root=target/framework-tests/mpris
rm -rf "$root"
mkdir -p "$root"
apk=tests/apks/mediasession/build/mediasession.apk
name=org.mpris.MediaPlayer2.droiduin_com.example.mediasession

# Abstract socket: no path length limit, nothing to clean up.
addr="unix:abstract=droiduin-mpris-test-$$"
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
export DROIDUIN_MPRIS_BUS="$addr"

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

send() {
    dbus-send --bus="$addr" --print-reply "$@"
}

names() {
    send --dest=org.freedesktop.DBus /org/freedesktop/DBus org.freedesktop.DBus.ListNames
}

# get <interface> <property>: the reply to Properties.Get, one line.
get() {
    send --dest=$name /org/mpris/MediaPlayer2 org.freedesktop.DBus.Properties.Get \
        "string:$1" "string:$2" | tr -s ' \n' ' '
}

player() {
    method=$1
    shift
    send --dest=$name /org/mpris/MediaPlayer2 "org.mpris.MediaPlayer2.Player.$method" "$@" > /dev/null
}

# expect <what> <text> <pattern>
expect() {
    echo "$2" | grep -q -- "$3" || fail "$1: '$3' not in: $2"
}

# Waits until property $2 of interface $1 matches $3.
wait_property() {
    i=0
    until get "$1" "$2" | grep -q -- "$3"; do
        i=$((i + 1))
        [ $i -le 100 ] || fail "$2 never matched '$3': $(get "$1" "$2")"
        sleep 0.1
    done
}

dbus-daemon --config-file="$root/bus.conf" --nofork > "$root/bus.log" 2>&1 &
pids="$pids $!"
i=0
until names > /dev/null 2>&1; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "private bus did not start"
    sleep 0.1
done
dbus-monitor --address "$addr" \
    "type='signal',path='/org/mpris/MediaPlayer2'" > "$root/signals.log" 2>&1 &
pids="$pids $!"

DROIDUIN_ROOT=$root/prefix timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 "$apk" > "$root/app.log" 2>&1 &
app=$!
pids="$pids $app"
wait_for "$root/app.log" '^D/MediaSession: active title=First Song state=3$'

i=0
until names | grep -q "\"$name\""; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "player name $name never appeared"
    sleep 0.1
done

root_props=$(send --dest=$name /org/mpris/MediaPlayer2 org.freedesktop.DBus.Properties.GetAll \
    string:org.mpris.MediaPlayer2 | tr -s ' \n' ' ')
expect Identity "$root_props" 'string "Identity" variant string "Session Test"'
expect DesktopEntry "$root_props" 'string "DesktopEntry" variant string "droiduin-com.example.mediasession"'
wait_property org.mpris.MediaPlayer2.Player PlaybackStatus '"Playing"'
meta=$(get org.mpris.MediaPlayer2.Player Metadata)
expect title "$meta" 'string "xesam:title" variant string "First Song"'
expect artist "$meta" 'string "xesam:artist" variant array \[ string "Artist" \]'
expect album "$meta" 'string "xesam:album" variant string "Album"'
expect length "$meta" 'string "mpris:length" variant int64 120000000'
expect trackid "$meta" 'string "mpris:trackid" variant object path "/org/droiduin/track/'
art=$(echo "$meta" | sed -n 's/.*"mpris:artUrl" variant string "file:\/\/\([^"]*\)".*/\1/p')
[ -n "$art" ] && [ -s "$art" ] || fail "art file missing: $meta"
expect art-png "$(head -c 4 "$art" | od -An -c | tr -d ' ')" 'PNG'
# Sandboxed, the shell gets the host's re-encoded copy, outside anything the app can write,
# and the app's own cached PNG is gone.
if ! grep -q 'not sandboxed on this system' "$root/app.log"; then
    case $art in *"/$root/prefix/"*) fail "art is in the app's files: $art" ;; esac
    staged=$root/prefix/data/data/com.example.mediasession/cache/mpris
    [ -z "$(ls -A "$staged" 2> /dev/null)" ] || fail "app's art left: $(ls "$staged")"
fi
caps=$(send --dest=$name /org/mpris/MediaPlayer2 org.freedesktop.DBus.Properties.GetAll \
    string:org.mpris.MediaPlayer2.Player | tr -s ' \n' ' ')
expect CanPause "$caps" 'string "CanPause" variant boolean true'
expect CanGoNext "$caps" 'string "CanGoNext" variant boolean true'
expect CanGoPrevious "$caps" 'string "CanGoPrevious" variant boolean false'

player Pause
wait_for "$root/app.log" '^D/MediaSession: pause from=android$'
wait_property org.mpris.MediaPlayer2.Player PlaybackStatus '"Paused"'
expect position "$(get org.mpris.MediaPlayer2.Player Position)" 'int64 5000000'
wait_for "$root/signals.log" 'string "Paused"'

player Seek int64:10000000
wait_for "$root/app.log" '^D/MediaSession: seek 15000 from=android$'
wait_property org.mpris.MediaPlayer2.Player Position 'int64 15000000'
wait_for "$root/signals.log" 'member=Seeked'

# Not allowed by the session's actions: never reaches the callback.
player Previous

player Next
wait_for "$root/app.log" '^D/MediaSession: next from=android$'
wait_property org.mpris.MediaPlayer2.Player Metadata '"Second Song"'
new_art=$(get org.mpris.MediaPlayer2.Player Metadata |
    sed -n 's/.*"mpris:artUrl" variant string "file:\/\/\([^"]*\)".*/\1/p')
[ "$new_art" != "$art" ] && [ -s "$new_art" ] && [ ! -e "$art" ] \
    || fail "art not replaced: $art -> $new_art"

player Stop
wait_for "$root/app.log" '^D/MediaSession: stop from=android$'
wait "$app" || fail "app exited nonzero"
names | grep -q "\"$name\"" && fail "player name still owned after the app exited"
grep -q 'D/MediaSession: previous' "$root/app.log" && fail "Previous reached the callback"
calls=$(grep -c '^D/MediaSession: .* from=android$' "$root/app.log")
[ "$calls" = 4 ] || fail "expected 4 callback calls, got $calls"
echo "ok: mpris ($calls callback calls, $(grep -c 'member=PropertiesChanged' "$root/signals.log") PropertiesChanged)"
