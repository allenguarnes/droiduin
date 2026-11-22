#!/bin/sh
# End-to-end test of the AdapterView family with the lists test APK (density 1).
#
# 1. Headless: a ListView of 100 items (ArrayAdapter) lays out its first rows at fixed
#    positions; setSelection and smoothScrollToPosition move it and reuse recycled views;
#    scrolling to both ends creates no new views; a GridView lays out 3 columns; a dropdown
#    Spinner shows its selected item; a SimpleCursorAdapter binds an in-memory SQLite cursor;
#    an AutoCompleteTextView filters its adapter (on Filter's HandlerThread) and completes from
#    the dropdown by arrow keys and Enter; a MultiAutoCompleteTextView completes its second
#    comma-separated token; an ExpandableListView draws collapsed group indicators, a tap
#    expands a group (scrolling its children into view, indicator in the expanded state),
#    packed/flat positions map both ways, and a tap on a child fires OnChildClick; a held press long-clicks an item and a tap clicks one. Prints the scroll step
#    timing.
# 2. Live, inside a headless cage through tools/wl-inject (420x900 output), with real
#    pointer input: a click on the third row fires OnItemClick for position 2, the
#    Spinner dropdown opens and picking Cherry selects it, a click expands an
#    ExpandableListView group, and the mouse wheel scrolls the
#    list down and back up. Prints the app's frame timings.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/lists/build.sh > /dev/null
cargo build -q -p droiduin -p wl-inject
apk=tests/apks/lists/build/lists.apk

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/lists
rm -rf "$root" && mkdir -p "$root"

# ---- 1. headless ----
log=$(DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 "$apk" 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}
got=$(echo "$log" | grep '^D/Lists: ' || true)
want='D/Lists: list children=10 first=0 last=9 child3=[0,120][420,160] Item 3 getView=10 recycled=0
D/Lists: grid columns=3 width=140 children=9 cell4=[140,40][280,80] Cell 4 cell8=[280,80][420,120]
D/Lists: spinner position=1 item=Banana view=Banana children=1
D/Lists: cursor children=3 first=row 0 third=row 2 id2=3
D/Lists: spinner selected 1 Banana
D/Lists: auto popup=true suggestions=2 first=Apple
D/Lists: auto completed text=Apricot popup=false
D/Lists: multi popup=true suggestions=1 first=Cherry
D/Lists: multi completed text=[Banana, Cherry, ] popup=false
D/Lists: expandable children=2 count=2 indicator [3,0][34,40]- [3,40][34,80]-
D/Lists: group click 0 Fruit
D/Lists: group expand 0
D/Lists: expanded=true children=4 count=5 row2=Banana packed2=1,0,1 flat(0,2)=3 flat(group 1)=4 indicator [3,-40][34,0]+
D/Lists: child click 0/1 Banana id=1
D/Lists: setSelection(50) first=50 child0=Item 50 getView=10 recycled=10
D/Lists: smoothScrollToPosition(70) last=70 bottom=400
D/Lists: scrolled top and bottom: first=89 last=99 new views=0
D/Lists: long click 2
D/Lists: click 3 Item 3
D/Lists: onDestroy'
if [ "$got" != "$want" ]; then
    echo "FAIL: app log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
echo "$log" | grep '^I/Lists: ' | sed 's/^/  /'

# ---- 2. live, real pointer input ----
live=$root/live.log
# Rows are 40 px tall from the window top: the third row (position 2) spans y 80..120.
cat > "$root/steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
wait 300
click 200 100
wait-log "^D/Lists: click 2 Item 2$"
# The Spinner ([0,520][420,568]) opens its dropdown over itself: rows Apple, Banana, Cherry
# 48 px each from y 520.
click 200 544
wait 500
click 100 640
wait-log "^D/Lists: spinner selected 2 Cherry$"
# The ExpandableListView ([0,734][420,854]) with the theme's group indicator: a click on
# group Fruit expands it.
click 200 754
wait-log "^D/Lists: group expand 0$"
wait 300
screenshot target/framework-tests/lists/expanded.png
scroll 200 200 0 3
wait-log "^D/Lists: first [1-9]"
EOF
# More wheel steps (10 down, 10 up), so the frame timings are mostly scrolling frames.
for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20; do
    printf 'scroll 200 200 0 %s\nwait 40\n' "$([ "$i" -le 10 ] && echo 1 || echo -1)"
done >> "$root/steps"
printf 'key Escape\nwait-exit 10000\n' >> "$root/steps"
target/debug/wl-inject --size 420x900 --log "$live" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dlists.live=1 "$apk" || {
    echo "FAIL: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$live" >&2 || true
    exit 1
}
grep -e 'main thread avg' -e '^D/Lists: first' "$live" | sed 's/^/  /'
echo "ok: lists (headless 19 steps, live click, dropdown, expand and wheel)"
