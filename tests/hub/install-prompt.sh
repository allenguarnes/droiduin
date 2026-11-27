#!/bin/sh
# Opt-in test of the hub's install prompt inside a headless cage (tools/wl-inject), 1100x700,
# in a prefix under target/ with host settings off (DROIDUIN_HOST=none) and a private D-Bus
# session with no service activation (tests/hub/bus.conf).
#
# Run 1: `droiduin-hub --install hello.apk` (opening the APK from the desktop) asks first:
# a new app, version 1.0. Cancel leaves nothing installed (no package line, no app dir).
# Run 2: the same, then Install: it installs, and finishes with Open and Done.
# Run 3: opened again, it's a reinstall of the same version; Esc cancels.
# Run 4: with the installed app's signers changed (as if another developer had signed this
# APK), the prompt refuses the update, and its Install does nothing.
# Run 5: a file that isn't an APK says so; a second APK opened meanwhile (a second hub,
# handing it over) waits its turn, and its prompt shows once the first is cancelled.
# Screenshots in target/hub-tests/install-prompt/.
#
# Skips when cage is missing. Not part of tests/gate.sh.
set -eu
self=$(realpath "$0")
cd "$(dirname "$self")/../.."
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
if [ -z "${HUB_PROMPT_SESSION:-}" ]; then
    HUB_PROMPT_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$self"
fi

sh tests/build.sh -p hub -p droiduin -p wl-inject
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/hello/build.sh > /dev/null
sh tests/apks/exits/build.sh > /dev/null

root=$PWD/target/hub-tests/install-prompt
rm -rf "$root" && mkdir -p "$root/prefix/system" "$root/config" "$root/config-dirs"
ln -s "$PWD/target/framework" "$root/prefix/system/framework"
hello=$PWD/tests/apks/hello/build/hello.apk
hub_env="DROIDUIN_HOST=none DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg \
    XDG_CONFIG_HOME=$root/config XDG_CONFIG_DIRS=$root/config-dirs \
    DBUS_SESSION_BUS_ADDRESS=$DBUS_SESSION_BUS_ADDRESS"
packages=$root/prefix/data/system/packages.list
app_dir=$root/prefix/data/app/com.example.hello

fail() {
    echo "FAIL: $1" >&2
    exit 1
}

# run_hub NAME ARGS...: runs the steps in $root/NAME.steps, logging to $root/NAME.log.
run_hub() {
    name=$1
    shift
    # shellcheck disable=SC2086 # hub_env is a list of assignments
    target/debug/wl-inject --size 1100x700 --log "$root/$name.log" --script "$root/$name.steps" -- \
        env $hub_env target/debug/droiduin-hub "$@" || {
        echo "FAIL: wl-inject failed ($name); hub log:" >&2
        grep '^hub:\|panicked' "$root/$name.log" >&2 || true
        exit 1
    }
}

# Coordinates: the prompt's Cancel at (921,57), its Install (Update, Reinstall) at (995,57).
cat > "$root/cancel.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: install prompt: com.example.hello 1.0 New$" 30000
wait 500
screenshot $root/new.png
click 921 57
wait-log "^hub: install cancelled: hello.apk$"
wait 300
EOF
run_hub cancel --install "$hello"
! grep -q 'com\.example\.hello' "$packages" 2> /dev/null || fail "cancelled, yet listed"
[ ! -e "$app_dir" ] || fail "cancelled, yet the app dir exists"
! grep -q '^hub: install confirmed' "$root/cancel.log" || fail "cancel installed"

cat > "$root/install.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: install prompt: com.example.hello 1.0 New$" 30000
wait 300
click 995 57
wait-log "^hub: droiduin install: " 180000
wait 500
screenshot $root/installed.png
EOF
run_hub install --install "$hello"
grep -q '^hub: droiduin install: done$' "$root/install.log" || fail "the install failed"
grep -q '^com\.example\.hello	' "$packages" || fail "hello not listed"

cat > "$root/reinstall.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: install prompt: com.example.hello 1.0 Reinstall$" 30000
wait 500
screenshot $root/reinstall.png
key Escape
wait-log "^hub: install cancelled: hello.apk$"
EOF
run_hub reinstall --install "$hello"

# Another developer's signature on the installed app.
echo 'signer 00ff00ff' > "$app_dir/signatures"
cat > "$root/refused.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: install prompt: com.example.hello 1.0 Reinstall, refused: signatures do not match" 30000
wait 500
screenshot $root/refused.png
click 995 57
wait 500
key Escape
wait-log "^hub: install cancelled: hello.apk$"
EOF
run_hub refused --install "$hello"
! grep -q '^hub: install confirmed' "$root/refused.log" || fail "a refused update installed"

echo 'not an apk' > "$root/broken.apk"
cat > "$root/broken.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: install prompt failed: " 30000
wait-log "^hub: started again: " 30000
wait 500
screenshot $root/broken.png
key Escape
wait-log "^hub: install cancelled: broken.apk$"
wait-log "^hub: install prompt: com.example.exits " 30000
wait 500
screenshot $root/queued.png
key Escape
wait-log "^hub: install cancelled: exits.apk$"
EOF
run_hub broken --install "$root/broken.apk" &
hub=$!
i=0
until grep -q '^hub: install prompt failed: ' "$root/broken.log" 2> /dev/null; do
    i=$((i + 1))
    [ $i -lt 600 ] || break
    sleep 0.05
done
# shellcheck disable=SC2086 # hub_env is a list of assignments
env -u WAYLAND_DISPLAY $hub_env target/debug/droiduin-hub --install tests/apks/exits/build/exits.apk \
    > "$root/second.out" 2>&1 || fail "second hub: $(cat "$root/second.out")"
wait "$hub" || fail "the broken file's run failed"
! grep -q 'com\.example\.exits' "$packages" || fail "exits installed without asking"
echo "ok: hub install prompt ($root)"
