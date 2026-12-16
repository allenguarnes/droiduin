#!/bin/sh
# Opt-in test of the hub's "Edit key mapping" button inside a headless cage
# (tools/wl-inject), 1100x700, with tests/apks/keytap installed in a prefix under target/
# and host settings off (DROIDUIN_HOST=none).
#
# On the app's page, under Advanced, Edit key mapping starts the app (it is not running),
# waits for its window and asks it for the editor through the settings file (`key_edit`);
# the app opens the editor over its window (its log says so), where a click and a key bind
# a tap and Escape saves it. The Q key then finishes the app, and the hub's row counts the
# control. (With the app running already the button takes the same path: the launch is
# handed to the running app, then the request is written. Cage shows one window at a time,
# so the hub's button can't be clicked here while the app is up.)
#
# The hub and the app it starts get a private D-Bus session with no service activation
# (tests/hub/bus.conf). Skips when cage is missing. Not part of tests/gate.sh.
set -eu
self=$(realpath "$0")
cd "$(dirname "$self")/../.."
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
if [ -z "${HUB_KEYEDIT_SESSION:-}" ]; then
    HUB_KEYEDIT_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$self"
fi

sh tests/build.sh -p hub -p droiduin -p wl-inject
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/keytap/build.sh > /dev/null

root=$PWD/target/hub-tests/keyedit
rm -rf "$root" && mkdir -p "$root/prefix/system" "$root/config" "$root/config-dirs"
ln -s "$PWD/target/framework" "$root/prefix/system/framework"
# Detailed logs: the app's log says when its editor opens.
env_vars="DROIDUIN_HOST=none DROIDUIN_VERBOSE=1 DROIDUIN_AUDIO=null DROIDUIN_ROOT=$root/prefix \
    XDG_DATA_HOME=$root/xdg XDG_CONFIG_HOME=$root/config XDG_CONFIG_DIRS=$root/config-dirs"
# shellcheck disable=SC2086 # env_vars is a list of assignments
env $env_vars target/debug/droiduin install tests/apks/keytap/build/keytap.apk > "$root/install.log" 2>&1
applog=$root/prefix/log/com.example.keytap.log

fail() {
    echo "FAIL: $1" >&2
    grep '^hub:\|panicked' "$root/hub.log" >&2 || true
    exit 1
}

# logged.sh REGEX: the app's log has a line matching REGEX, within 30 s.
cat > "$root/logged.sh" << EOF
i=0
until grep -q "\$1" "$applog" 2> /dev/null; do
    i=\$((i + 1))
    [ \$i -lt 300 ] || exit 1
    sleep 0.1
done
EOF

# Coordinates: keytap's row is centered at y=240; on its page, scrolled to its end, the
# Advanced section opens from its header at (550,632), and scrolled to its end again the
# Key mapping row's Edit key mapping button is at (897,373). The app's window opens over
# the hub's and has the keyboard; a click at (300,400) adds a marker.
cat > "$root/hub.steps" << EOF
wait-log "^hub: first frame" 20000
wait 300
click 600 240
wait-log "^hub: app page com.example.keytap"
wait 300
scroll 600 400 0 30
wait 500
click 550 632
wait 500
scroll 600 400 0 30
wait 500
screenshot $root/advanced.png
click 897 373
wait-log "^hub: com.example.keytap edit key mapping"
wait-log "^hub: com.example.keytap key mapping editor asked" 60000
run sh $root/logged.sh "key mapping editor open\$"
wait 500
click 300 400
key a
key Escape
run sh $root/logged.sh "key mapping saved: [0-9]*:[0-9]* A@"
wait 300
key q
wait-log "^hub: com.example.keytap stopped" 60000
wait 500
screenshot $root/bound.png
EOF
# shellcheck disable=SC2086 # env_vars is a list of assignments
target/debug/wl-inject --size 1100x700 --log "$root/hub.log" --script "$root/hub.steps" -- \
    env $env_vars DBUS_SESSION_BUS_ADDRESS="$DBUS_SESSION_BUS_ADDRESS" \
    target/debug/droiduin-hub || fail "wl-inject failed"
grep -q '^key_layout = "[0-9]*:[0-9]* A@' "$root/prefix/data/system/permissions.toml" ||
    fail "the key bound in the editor is not stored"
echo "ok: hub edit key mapping"
