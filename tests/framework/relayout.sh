#!/bin/sh
# End-to-end layout pass test: runs the relayout test APK (tests/apks/relayout) headless and
# checks, from its log, what AOSP's ViewRootImpl does with views that request layout while
# the window lays out (a toolbar whose menu is filled in during layout, as Google Drive's):
# - they get a second measure and layout in the same frame, so the first frame draws them;
# - a request during that second pass is laid out in a later frame, not lost;
# - a request that stops at an ancestor whose own request is still pending (forceLayout,
#   its ancestors not laid out again) still gets laid out: the flags up from each requester
#   are cleared first, so the request reaches the root;
# - a View.post after a change that requests layout (a GONE view shown) runs after that
#   layout, held back by the scheduled traversal's sync barrier as on Android;
# - a transition begun with TransitionManager.beginDelayedTransition plays (without
#   animation, as with animations off) on the next pre-draw, after the change is laid out:
#   its listeners hear each start and end in AOSP's order; a second begin on the same root
#   while one is pending is ignored;
# - an Activity started with a scene transition hears its window's enter transitions start
#   and end once it ends their postponement: the shared elements' only when it has some; one
#   started plainly hears none.
set -eu
cd "$(dirname "$0")/../.."
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/relayout/build.sh > /dev/null
sh tests/build.sh -p droiduin
apk=tests/apks/relayout/build/relayout.apk

root=target/framework-tests/relayout
rm -rf "$root" && mkdir -p "$root"

log=$(DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 "$apk" 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}
got=$(echo "$log" | grep '^D/Relayout: ' || true)
want='D/Relayout: first draw item1=40 laidOut=true
D/Relayout: later item1=80 item2=40 laidOut=true
D/Relayout: posted after show late=50x30
D/Relayout: transition begun fade:start set:start fade:end=70 bounds:start bounds:end=70 set:end=70
D/Relayout: scene shared: ready shared:start shared:end content:start content:end
D/Relayout: scene content: ready content:start content:end
D/Relayout: scene plain: ready'
if [ "$got" != "$want" ]; then
    echo "FAIL: app log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
echo "relayout: all checks passed"
