#!/bin/sh
# Transistor (org.y20k.transistor, media3/ExoPlayer) end to end, opt-in like the survey and
# never on the internet, the desktop's session bus or its audio server: serves a generated
# AAC stream from 127.0.0.1, seeds the app's collection with one station pointing at it,
# runs the app headless with MPRIS on a private dbus-daemon (no service directories), and
# checks that the station list renders, that the player appears on the bus, and that
# Player.Play over MPRIS makes ExoPlayer fetch and decode the stream (PlaybackStatus
# Playing, the station name in Metadata), then Pause.
#
# Needs the APK cached by tests/compat/survey.sh in target/apks/compat/, python3 and the
# ffmpeg CLI.
#
# usage: tests/compat/transistor.sh
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
pkg=org.y20k.transistor
apk=target/apks/compat/${pkg}_118.apk
[ -f "$apk" ] || { echo "skip: $apk not cached (run tests/compat/survey.sh $pkg)"; exit 0; }
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/build.sh --release -p droiduin
droiduin=$PWD/target/release/droiduin
fw=$PWD/target/framework

root=$PWD/target/compat/transistor
rm -rf "$root"
mkdir -p "$root/www"
export DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg
name=org.mpris.MediaPlayer2.droiduin_$pkg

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
        grep -v 'warning\]\[cds\]' "$f" | tail -n 80 >&2
    done
    exit 1
}

# Waits (up to $3 or 60 s) until file $1 has a line matching $2.
wait_for() {
    i=0
    until grep -q -- "$2" "$1" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le "${3:-600}" ] || fail "timed out waiting for '$2' in $1"
        sleep 0.1
    done
}

# A 60 s 440 Hz tone as ADTS AAC, like an internet radio stream.
ffmpeg -loglevel error -f lavfi -i "sine=frequency=440:duration=60" -c:a aac -b:a 64k \
    "$root/www/radio.aac"
port=$((20000 + $$ % 20000))
python3 -m http.server --bind 127.0.0.1 --directory "$root/www" "$port" > "$root/http.log" 2>&1 &
pids="$pids $!"
stream=http://127.0.0.1:$port/radio.aac

timeout 600 "$droiduin" install --framework "$fw" "$apk" > "$root/install.log" 2>&1 \
    || fail "install failed"

# The collection Transistor reads at start (Gson, field names kept by its R8 rules).
collection=$DROIDUIN_ROOT/data/media/0/Android/data/$pkg/files/collection
mkdir -p "$collection"
cat > "$collection/collection.json" <<EOF
{"version":0,"modificationDate":"2026-11-22T00:00:00Z","stations":[{
 "uuid":"6c9a7e26-0000-4000-8000-000000000001","starred":false,"name":"Local Test Radio",
 "nameManuallySet":true,"streamUris":["$stream"],"stream":0,"streamContent":"audio/aac",
 "homepage":"","image":"","smallImage":"","imageColor":-1,"imageManuallySet":false,
 "remoteImageLocation":"","remoteStationLocation":"","modificationDate":"2026-11-22T00:00:00Z",
 "isPlaying":false,"radioBrowserStationUuid":"","radioBrowserChangeUuid":"","bitrate":64,
 "codec":"AAC"}]}
EOF

addr="unix:abstract=droiduin-transistor-test-$$"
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
export DBUS_SESSION_BUS_ADDRESS="$addr" DROIDUIN_MPRIS_BUS="$addr" DROIDUIN_NOTIFICATIONS_BUS="$addr"
dbus-daemon --config-file="$root/bus.conf" --nofork > "$root/bus.log" 2>&1 &
pids="$pids $!"

send() {
    dbus-send --bus="$addr" --print-reply "$@"
}
names() {
    send --dest=org.freedesktop.DBus /org/freedesktop/DBus org.freedesktop.DBus.ListNames
}
get() {
    send --dest=$name /org/mpris/MediaPlayer2 org.freedesktop.DBus.Properties.Get \
        string:org.mpris.MediaPlayer2.Player "string:$1" | tr -s ' \n' ' '
}
wait_property() {
    i=0
    until get "$1" 2> /dev/null | grep -q -- "$2"; do
        i=$((i + 1))
        [ $i -le 300 ] || fail "$1 never matched '$2': $(get "$1" 2>&1)"
        sleep 0.1
    done
}
i=0
until names > /dev/null 2>&1; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "private bus did not start"
    sleep 0.1
done

# The station list, drawn once (a snapshot run exits after its first frame).
snap=$root/snapshot.png
timeout 120 "$droiduin" run --framework "$fw" -J-Ddroiduin.headless=1 \
    "-J-Ddroiduin.snapshot=$snap" "$pkg" > "$root/snapshot.log" 2>&1 || true
[ -f "$snap" ] || fail "no snapshot of the station list"
edges=$(java tests/compat/Compat.java blank "$snap")
awk "BEGIN { exit !($edges >= 1) }" || fail "station list snapshot is blank"

timeout 180 "$droiduin" run --framework "$fw" -J-Ddroiduin.headless=1 "$pkg" \
    > "$root/app.log" 2>&1 &
app=$!
pids="$pids $app"
i=0
until names | grep -q "\"$name\""; do
    i=$((i + 1))
    [ $i -le 300 ] || fail "player name $name never appeared"
    sleep 0.1
done

send --dest=$name /org/mpris/MediaPlayer2 org.mpris.MediaPlayer2.Player.Play > /dev/null
wait_for "$root/http.log" 'GET /radio.aac'
wait_property PlaybackStatus '"Playing"'
wait_property Metadata 'Local Test Radio'
sleep 3
position=$(get Position | sed -n 's/.*int64 \([0-9]*\).*/\1/p')
[ "${position:-0}" -gt 1000000 ] || fail "position did not advance: $(get Position)"

send --dest=$name /org/mpris/MediaPlayer2 org.mpris.MediaPlayer2.Player.Pause > /dev/null
wait_property PlaybackStatus '"Paused"'
grep -q 'E/ExoPlayerImplInternal: Playback error' "$root/app.log" && fail "playback error"
echo "ok: transistor (station list rendered, played $((position / 1000)) ms of the local stream over MPRIS)"
