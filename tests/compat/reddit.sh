#!/bin/sh
# Reddit, logged out, offline-tolerant and opt-in (not part of tests/gate.sh), in a headless
# cage (tools/wl-inject, 420x900, density 1; screenshots in target/compat/reddit/). Its launch
# keeps androidx's splash screen up (a pre-draw listener cancelling every draw) until its
# launch delegate has run, which happens only once it has added its own logged-out account
# ("Reddit for Android", type com.reddit.account) through AccountManager: the account type of
# the app's own authenticator. Each run must reach the welcome screen (the black Get Started
# button): from fresh data, then again with the account stored by the first run.
#
# Then it browses logged out: a Java agent (tests/compat/RedditLoggedOut.java) turns off the
# server's force-login experiment and a DataStore key marks the introduction seen, so the
# launch reaches the home feed. It opens the first post
# (its title) and must show it, not a blank page, without its pull-to-refresh indicator (an
# orange Snoo at the top) at rest, nor after a mouse wheel up at the top has pulled it out:
# Compose releases a pull only on a fling, which it skips after a wheel, so the input layer
# ends a wheel burst with an empty touchpad swipe. Then the first post's media (the viewer
# must show it, not just its black chrome and a spinner). Both screens are Compose hosting
# views (a ScreenPager, a media pager) through AndroidView, whose layer re-records only when
# invalidation passes up through onDescendantInvalidated. The feed is live: an ad or a text
# post first can make these checks open something else.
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

# The agent goes in the app's directory: the sandbox shows the app that much of the prefix.
agent=$DROIDUIN_ROOT/data/app/$pkg/reddit-logged-out.jar
rm -rf "$root/agent"
javac -d "$root/agent" tests/compat/RedditLoggedOut.java
printf 'Premain-Class: RedditLoggedOut\n' > "$root/agent.mf"
jar cfm "$agent" "$root/agent.mf" -C "$root/agent" .
# Without the force-login gate, a launch that hasn't seen the introduction still shows the
# welcome screen: add com.reddit.frontpage.seen_introduction=true to its DataStore (a
# protobuf PreferenceMap: appending a map entry adds the key).
settings=$DROIDUIN_ROOT/data/data/$pkg/files/datastore/com.reddit.frontpage.internal_settings.preferences_pb
printf '\012\054\012\046com.reddit.frontpage.seen_introduction\022\002\010\001' >> "$settings"
# The feed's first post: its title at the top, its media (if any) below it.
cat > "$root/browse.steps" << EOF
wait-log "^I/Window: First frame on screen" 180000
wait 15000
screenshot $root/feed.png
click 200 110
wait 10000
screenshot $root/post.png
scroll 210 500 0 -5
wait 3000
screenshot $root/post-wheel.png
key Escape
wait 5000
click 210 300
wait 10000
screenshot $root/media.png
EOF
reddit browse "-J-javaagent:$agent" || {
    echo "FAIL: Reddit browsing; log: $root/browse.log" >&2
    exit 1
}
no_crash browse
# Each screen's middle (left of the media viewer's vote column) must have content.
for shot in feed post media; do
    edges=$(java tests/compat/Compat.java blank "$root/$shot.png" 0 120 380 500)
    if awk "BEGIN { exit !($edges < 3) }"; then
        echo "FAIL: Reddit $shot screen is blank ($edges); $root/$shot.png" >&2
        exit 1
    fi
done
# The pull-to-refresh indicator (#ff4500) sits centered below the toolbar when pulled out.
for shot in post post-wheel; do
    orange=$(java tests/compat/Compat.java color "$root/$shot.png" ff4500 150 56 120 220)
    if [ "$orange" -gt 200 ]; then
        echo "FAIL: Reddit $shot shows the pull-to-refresh indicator ($orange px); $root/$shot.png" >&2
        exit 1
    fi
done
echo "ok: reddit (screenshots in $root)"
