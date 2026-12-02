#!/bin/sh
# Reddit, logged out, offline-tolerant and opt-in (not part of tests/gate.sh), in a headless
# cage (tools/wl-inject, 420x900, density 1; screenshots in target/compat/reddit/). Its launch
# keeps androidx's splash screen up (a pre-draw listener cancelling every draw) until its
# launch delegate has run, which happens only once it has added its own logged-out account
# ("Reddit for Android", type com.reddit.account) through AccountManager: the account type of
# the app's own authenticator. Each run must reach the welcome screen (the black Get Started
# button): from fresh data, then again with the account stored by the first run.
#
# usage: tests/compat/reddit.sh   (REDDIT_APKS: a directory with the base.apk and split APKs
# of com.reddit.frontpage, as Aurora Store installs them; default ~/Downloads/reddit)
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
dir=${REDDIT_APKS:-$HOME/Downloads/reddit}
[ -f "$dir/base.apk" ] || { echo "skip: no Reddit APKs in $dir (set REDDIT_APKS)"; exit 0; }
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

pkg=com.reddit.frontpage
root=$PWD/target/compat/reddit
export DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg
mkdir -p "$root"
d=$PWD/target/debug/droiduin
fw=$PWD/target/framework
$d install --framework "$fw" "$dir"/*.apk > "$root.install.log" 2>&1 || {
    echo "FAIL: installing Reddit:" >&2
    cat "$root.install.log" >&2
    exit 1
}
$d clear-data "$pkg" > /dev/null
rm -f "$root"/*.log "$root"/*.png "$root"/*.steps

# reddit <name> [run args...]: runs Reddit in the cage with the steps in $root/<name>.steps.
reddit() {
    name=$1
    shift
    timeout 600 target/debug/wl-inject --size 420x900 --log "$root/$name.log" \
        --script "$root/$name.steps" -- \
        env DROIDUIN_HOST=none DROIDUIN_AUDIO=null "DROIDUIN_ROOT=$DROIDUIN_ROOT" \
        "XDG_DATA_HOME=$XDG_DATA_HOME" "$d" run --framework "$fw" -J-Ddroiduin.density=1 \
        "$@" "$pkg" > /dev/null 2>&1
}

no_crash() {
    if grep -E "^(\[[^]]*\] )?E/AndroidRuntime|FATAL" "$root/$1.log" > /dev/null; then
        echo "FAIL: crash in $root/$1.log:" >&2
        grep -E "^(\[[^]]*\] )?E/AndroidRuntime|FATAL" "$root/$1.log" | head -n 5 >&2
        exit 1
    fi
}

for run in fresh again; do
    cat > "$root/$run.steps" << EOF
wait-log "^I/Window: First frame on screen" 180000
wait 6000
screenshot $root/$run.png
expect-pixel 60 815 #000000 20
EOF
    reddit $run || {
        echo "FAIL: Reddit welcome screen ($run); log: $root/$run.log" >&2
        exit 1
    }
    no_crash $run
done

echo "ok: reddit (screenshots in $root)"
