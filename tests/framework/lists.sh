#!/bin/sh
# End-to-end test of the AdapterView family with the lists test APK (density 1).
#
# 1. Headless: a view that throws on a second attach (like RecyclerView with GapWorker)
#    attaches once when its parent adds it from onAttachedToWindow (in the Activity window's
#    first traversal and in addView to an attached group), is detached with its group as a
#    disappearing (animating, removed) child, and is detached with a window removed during its
#    first traversal, so it attaches once when added again; that window's root has its own
#    insets controller right after addView and once attached. A ListView of 100 items (ArrayAdapter) lays out its first rows at fixed
#    positions; setSelection jumps (new views for the new rows: as AOSP's RecycleBin, the old
#    rows become scrap only after that layout); smoothScrollToPosition animates (nothing has
#    moved when it returns); scrolling to both ends creates no new views; a GridView lays out 3 columns and a layout with unchanged
#    data binds none of its children again; a dropdown
#    Spinner shows its selected item; a SimpleCursorAdapter binds an in-memory SQLite cursor;
#    an AutoCompleteTextView filters its adapter (on Filter's HandlerThread) and completes from
#    the dropdown by arrow keys and Enter; a MultiAutoCompleteTextView completes its second
#    comma-separated token; an ExpandableListView draws collapsed group indicators, a tap
#    expands a group (indicator in the expanded state; the group at the top stays, as AOSP's
#    bounded smooth scroll will not push it off),
#    packed/flat positions map both ways, and a tap on a child fires OnChildClick; a held press long-clicks an item and a tap clicks one;
#    ListViews draw a divider below every row, the last included, but not next to a disabled
#    row, stack from the bottom, activate the checked row in single choice mode, and a drag
#    past the top pulls the stretch edge effect without moving rows. Prints the scroll step
#    timing.
# 2. Live, inside a headless cage through tools/wl-inject (420x900 output), with real
#    pointer input: a click on the third row fires OnItemClick for position 2, the
#    Spinner dropdown opens and picking Cherry selects it, a click expands an
#    ExpandableListView group, a drag past the list's top stretches it (Android 12+ edge
#    effect, a pixel check while held and after it receded), and the mouse wheel scrolls the
#    list down and back up by notches (ACTION_SCROLL, no touch events). A touchpad two-finger
#    swipe (finger-source axis events, then axis stop) reaches the app as Android 14+'s fake
#    finger (SOURCE_MOUSE, TOOL_TYPE_FINGER, CLASSIFICATION_TWO_FINGER_SWIPE, a positive
#    gesture scroll distance for scrolling down, hover exited for the gesture) and the list
#    keeps flinging after the fingers lift; over a view that only handles generic motion the
#    swipe arrives as ACTION_SCROLL. Prints the app's frame timings.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/lists/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject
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
D/Lists: grid columns=3 width=140 children=9 cell4=[140,40][280,80] Cell 4 cell8=[280,80][420,120] relayout getView=1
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
D/Lists: expanded=true children=3 count=5 row2=Banana packed2=1,0,1 flat(0,2)=3 flat(group 1)=4 indicator [3,0][34,40]+
D/Lists: child click 0/0 Apple id=0
D/Lists: setSelection(50) first=50 child0=Item 50 getView=10 recycled=0
D/Lists: smoothScrollToPosition(70) last=59 bottom=400
D/Lists: scrolled top and bottom: first=90 last=99 new views=0
D/Lists: long click 2
D/Lists: click 3 Item 3
D/Lists: attach window=1 added=1 disappearing=true,false,2 dying=false,2 insets=true,true,true,2
D/Lists: dividers rows 0..40 42..82 84..124 drawn [0,40][100,42] [0,82][100,84] [0,124][100,126]
D/Lists: dividers disabled middle rows 0..40 42..82 84..124 drawn [0,124][100,126]
D/Lists: stack from bottom rows 76..116 118..158 160..200
D/Lists: choice activated 010, after click 001 checked=2
D/Lists: stretch pulled=true first=0 top=0, dragged back pull=0.0 first=0 scrollY=0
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
# The Android 12+ overscroll stretch: a mouse drag down from the list's top pulls its top edge
# effect to the full stretch, which scales the content away from the top: row 9 (y 360..400,
# green: rows are red and green in turn) shows row 8's red at y 363 while held, and is green
# again once the stretch receded.
expect-pixel 400 363 #40a040 12
down 400 30
move 400 60
wait 16
move 400 120
wait 16
move 400 200
wait 16
move 400 300
wait 16
move 400 400
wait 16
move 400 530
wait 200
expect-pixel 400 363 #e04040 12
up
wait 1500
expect-pixel 400 363 #40a040 12
scroll 200 200 0 3
wait-log "^D/Lists: first [1-9]"
EOF
# More wheel steps (10 down, 10 up), so the frame timings are mostly scrolling frames.
for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20; do
    printf 'scroll 200 200 0 %s\nwait 40\n' "$([ "$i" -le 10 ] && echo 1 || echo -1)"
done >> "$root/steps"
# A touchpad swipe: 300 px down in 100 ms (12 axis frames), then the fingers lift. Then one over
# the generic-motion-only view below the lists (y 854..894).
cat >> "$root/steps" <<'EOF'
wait 300
swipe 200 200 300 100
wait-log "^D/Lists: rest at " 10000
swipe 200 874 120 100
wait-log "^D/Lists: pad scroll down=true$" 5000
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --size 420x900 --log "$live" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dlists.live=1 "$apk" || {
    echo "FAIL: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$live" >&2 || true
    exit 1
}
grep -e 'main thread avg' "$live" | sed 's/^/  /'
fail_live() {
    echo "FAIL: $1; app log:" >&2
    grep '^D/Lists: ' "$live" >&2
    exit 1
}
# The swipe's events, as Android 14+ delivers a touchpad scroll: the hover exits, a fake finger
# goes down, moves 12 times and lifts, and the hover enters again. The second swipe's DOWN goes
# unhandled (only generic motion there), so it continues as ACTION_SCROLL with no UP.
seq=$(grep -E '^D/Lists: (swipe|ACTION_HOVER)' "$live" | sed 's/^D.Lists: //' |
    grep -A3 -m1 -B1 '^swipe ACTION_DOWN')
want_seq='ACTION_HOVER_EXIT
swipe ACTION_DOWN source=0x2002 tool=1 gestureDy>0=false
swipe ACTION_MOVE source=0x2002 tool=1 gestureDy>0=true
swipe ACTION_UP source=0x2002 tool=1 gestureDy>0=false moves=12
ACTION_HOVER_ENTER'
[ "$seq" = "$want_seq" ] || fail_live "swipe events were
$seq"
[ "$(grep -c '^D/Lists: swipe ACTION_DOWN' "$live")" = 2 ] || fail_live "want 2 swipe DOWNs"
[ "$(grep -c '^D/Lists: swipe ACTION_UP' "$live")" = 1 ] || fail_live "want 1 swipe UP"
# The fling continues after the fingers lift: the list comes to rest further down.
flung=$(sed -n 's/^D.Lists: fling at \([0-9]*\)$/\1/p' "$live" | head -1)
rest=$(sed -n 's/^D.Lists: rest at \([0-9]*\)$/\1/p' "$live" | head -1)
[ -n "$flung" ] && [ "$rest" -gt "$flung" ] || fail_live "no fling (fling at '$flung', rest at '$rest')"
echo "  touchpad swipe: fling from row $flung, rest at row $rest"
echo "ok: lists (headless 24 steps, live click, dropdown, expand, stretch, wheel and touchpad fling)"
