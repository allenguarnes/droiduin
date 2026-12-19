#!/bin/sh
# End-to-end activity stack test: builds the activities test APK and runs it headless. The
# app scripts itself (explicit start for a result, implicit start, singleTop, CLEAR_TOP,
# Back) and logs each lifecycle step; the log must show Android's order (and the task root's
# intent flags: the home screen's, or TaskStackBuilder's after navigateUpTo). Also checks Java
# resources and ServiceLoader from the APK, and that the started-Activity count seen by
# ActivityLifecycleCallbacks (as ProcessLifecycleOwner counts) never drops to zero midway.
# An up phase builds a TaskStackBuilder parent stack from the manifest's parentActivityName
# (Back from its top creates the parent), navigates Up (a standard parent is created again),
# and navigateUpTo an Activity not in the task (only the caller finishes).
# A misc phase checks managed dialogs (created once, prepared per show, restored across
# recreate, removed), the Window.Callback panel defaults, default key modes and key shortcut dispatch (menu shortcuts), transition overrides and the requested
# orientation (from the manifest, then stored), window modes (never multi-window), app start
# records (none), a notification's bubble metadata (stored), fragment lifecycle callbacks,
# fragments in a container (add, replace, remove), a fragment options menu, a DialogFragment (its dialog shown while started, dismissed with the fragment) and a target fragment, activity options, an action mode asked of
# the window callback (started in the decor action bar), the desktop no-ops (lock screen, backup, legacy media buttons) and
# answers (no picture-in-picture, bubbles or voice interaction; immersive mode, per-Activity
# preferences, splash screen, state dump, trackball), and Second started through an
# IntentSender for a result (delivered before onResume), then by a fragment for a result
# (delivered to the fragment only; a dialog shown meanwhile is stopped with the Activity, its
# window visibility GONE, and visible again after), a createPendingResult intent sent (its result delivered
# with the send's code, one-shot), and sun.misc.BASE64Encoder/Decoder (renamed by the
# translator; lines as libcore's); then Main finishes and starts Second at once, and Second still starts (a trampoline).
# Then a live phase in a headless cage (wl-inject): a click on Main starts Second in the same
# window (its color replaces Main's); a click on Second starts Translucent (a
# Theme.Translucent.NoTitleBar square), which leaves Second drawn around it and only paused;
# clicks on the square make it opaque (Second stops) and translucent again (Second restarts);
# Escape twice goes back through Second to Main (its color again), and Escape on Main ends the
# app. The live lifecycle log must show Android's order. A root phase starts Translucent
# first (as another app's link opens a confirmation Activity): with nothing of the app beneath,
# its empty area shows its theme's colorBackground (opaque window), not what is behind the
# window, and a bottom sheet's dim darkens that color by half.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/activities/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/activities
rm -rf "$root"
log=$(DROIDUIN_ROOT=$root timeout 60 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 \
    tests/apks/activities/build/activities.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^D/Acts: ' | sed 's/^D\/Acts: //' || true)
want='resources sql=CREATE TABLE habits (id INTEGER); service=hello manifest=activities.apk!/AndroidManifest.xml dex=null
Main.onCreate root=true caller=null cmp=.MainActivity extra=null flags=10200000
process started
Main.onStart
Main.onResume
Main.onPause
Second.onCreate root=false caller=.MainActivity cmp=.SecondActivity extra=result
Second.onStart
Second.onResume
Main.onStop
Second.onPause
Main.onRestart
Main.onStart
Main.onActivityResult 7 -1 answer
Main.onResume
Second.onStop
Second.onDestroy
Main.onPause
Third.onCreate root=false caller=null cmp=.ThirdActivity extra=implicit
Third.onStart
Third.onResume
Main.onStop
Third.onPause
Third.onNewIntent extra=again
Third.onResume
Third.onPause
Second.onCreate root=false caller=null cmp=.SecondActivity extra=clear
Second.onStart
Second.onResume
Third.onStop
Second.onPause
Main.onRestart
Main.onStart
Main.onNewIntent extra=cleared
Main.onResume
Second.onStop
Second.onDestroy
Third.onDestroy
Main.resolve https://example.org/third/1 -> com.example.activities/.ThirdActivity
Main.resolve https://example.org/other -> droiduin.browser/.BrowserActivity
Main.resolve content://nothing/here -> null
Main.not found: No Activity found to handle Intent { act=com.example.activities.NOPE }
Main.onPause
Second.onCreate root=false caller=null cmp=.SecondActivity extra=back
Second.onStart
Second.onResume
Main.onStop
Second.onPause
Main.onRestart
Main.onStart
Main.onResume
Second.onStop
Second.onDestroy
Main.onPause
process stopped
Main.onStop
Main.onDestroy'
if [ "$got" != "$want" ]; then
    echo "FAIL: activities log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi

up=$(DROIDUIN_ROOT=$root timeout 60 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dactivities.up=1 \
    tests/apks/activities/build/activities.apk 2>&1) || {
    echo "FAIL: up phase: droiduin run exited nonzero:" >&2
    echo "$up" >&2
    exit 1
}
got_up=$(echo "$up" | grep '^D/Acts: ' | sed 's/^D\/Acts: //' | grep -v '^resources ' || true)
want='Main.onCreate root=true caller=null cmp=.MainActivity extra=null flags=10200000
process started
Main.onStart
Main.onResume
Main.stack 3 .MainActivity .UpParentActivity .UpChildActivity main=true flags=1000c000 pending=true mainParent=null
Main.onPause
UpChild.onCreate root=false caller=null cmp=.UpChildActivity extra=stack
UpChild.onStart
UpChild.onResume
Main.onStop
Main.onDestroy
UpChild.parent .UpParentActivity recreate=false
UpChild.onPause
UpParent.onCreate root=false caller=null cmp=.UpParentActivity extra=null
UpParent.onStart
UpParent.onResume
UpChild.onStop
UpChild.onDestroy
UpParent.onPause
UpChild.onCreate root=false caller=null cmp=.UpChildActivity extra=up
UpChild.onStart
UpChild.onResume
UpParent.onStop
UpChild.navigateUp true
UpChild.onPause
UpParent.onCreate root=false caller=null cmp=.UpParentActivity extra=null
UpParent.onStart
UpParent.onResume
UpChild.onStop
UpChild.onDestroy
UpParent.onDestroy
UpParent.navigateUpTo missing=false
UpParent.onPause
Main.onCreate root=true caller=null cmp=.MainActivity extra=null flags=1000c000
Main.onStart
Main.onResume
UpParent.onStop
UpParent.onDestroy
Main.onPause
process stopped
Main.onStop
Main.onDestroy'
if [ "$got_up" != "$want" ]; then
    echo "FAIL: up phase log differs" >&2
    printf '%s\n' "$want" > "$root/want-up.txt"
    printf '%s\n' "$got_up" > "$root/got-up.txt"
    diff -u "$root/want-up.txt" "$root/got-up.txt" >&2 || true
    echo "full log:" >&2
    echo "$up" >&2
    exit 1
fi

misc=$(DROIDUIN_ROOT=$root timeout 60 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dactivities.misc=1 \
    tests/apks/activities/build/activities.apk 2>&1) || {
    echo "FAIL: misc phase: droiduin run exited nonzero:" >&2
    echo "$misc" >&2
    exit 1
}
got_misc=$(echo "$misc" | grep '^D/Acts: Misc\.' | sed 's/^D\/Acts: Misc\.//' || true)
want='onCreate root=false caller=null cmp=.MiscActivity extra=null
onStart
onResume
onCreateDialog 1 args=a
onPrepareDialog 1 args=a owner=true
onPrepareDialog 1 args=b owner=true
onCreateDialog 2 args=null
dialogs showing=true none=false missing=IllegalArgument
onPause
onStop
onDestroy
onCreate root=false caller=null cmp=.MiscActivity extra=null
onStart
onCreateDialog 1 args=b
onPrepareDialog 1 args=b owner=true
onResume
restored showing=true
removed showing=false dismiss=IllegalArgument
panels view=null create=true/false items=1 prepare=true/true opened=true mode=null search=false
onOptionsItemSelected 5
panels selected=true shortcuts=1
onOptionsMenuClosed 1
onOptionsItemSelected 5
onKeyShortcut 34
onOptionsItemSelected 5
onKeyShortcut 35
keys disabled=false other=false shortcut=true bad=IllegalArgument decor=true,false
transitions bad=IllegalArgument
orientation manifest=0 requested=7
fragments attached created resumed:headless
modes multi=false pip=false starts=0 bubble=chat,300,true,false noTarget=NullPointer ifNeeded=false
fragments container view:a+parent destroyView:a view:b+parent destroyView:b added=true,true,true,true replaced=false,true,1,b,true removed=0,true,null
fragments menu shown=true item=true selected=true picked=true hidden=true
members options=1,1,2 display=0 actionMode=0,1 restore=-1
desktop pip=false,3 bubble=false voice=null,false,false,false immersive=false,true prefs=1 splash=true dump=true,true trackball=false
fragments dialog shown=true,true,true dismissed=false,null,false user=false target=true,7
onPause
onStop
onRestart
onStart
onActivityResult 9 -1 answer
onResume
onPause
onStop
stopped dialog window=8
onRestart
onStart
fragment result 3 -1 answer
onResume
restarted dialog window=0
pending same=true activity=false
onPause
onActivityResult 5 42 pending
onResume
pending again=Canceled
base64 class=droiduin.runtime.BASE64Encoder encode=81,76 buffer=82,true round=true short=AQID
onPause
onStop
onDestroy'
if [ "$got_misc" != "$want" ]; then
    echo "FAIL: misc phase log differs" >&2
    printf '%s\n' "$want" > "$root/want-misc.txt"
    printf '%s\n' "$got_misc" > "$root/got-misc.txt"
    diff -u "$root/want-misc.txt" "$root/got-misc.txt" >&2 || true
    echo "full log:" >&2
    echo "$misc" >&2
    exit 1
fi
# Main finished right after starting Second: Second still starts, then ends the app.
echo "$misc" | grep -q '^D/Acts: Second\.trampoline$' || {
    echo "FAIL: misc phase: Second was not started after Main finished" >&2
    echo "$misc" >&2
    exit 1
}

live=$root/live
mkdir -p "$live"
cat > "$live/steps" <<'STEPS'
wait-log "^D/Acts: Main.onResume$" 30000
wait 500
expect-pixel 200 200 #3060c0 8
click 200 200
wait-log "^D/Acts: Main.onStop$"
wait 500
expect-pixel 200 200 #c03030 8
click 200 200
wait-log "^D/Acts: Translucent.onResume$"
wait 500
expect-pixel 50 50 #30c060 8
expect-pixel 200 200 #c03030 8
click 50 50
wait-log "^D/Acts: Second.onStop$"
click 50 50
wait-log "^D/Acts: Second.onRestart$"
wait 500
expect-pixel 200 200 #c03030 8
key Escape
wait-log "^D/Acts: Translucent.onDestroy$"
wait 500
expect-pixel 200 200 #c03030 8
key Escape
wait-log "^D/Acts: Second.onDestroy$"
wait 500
expect-pixel 200 200 #3060c0 8
key Escape
wait-log "^D/Acts: Main.onDestroy$"
STEPS
target/debug/wl-inject --size 480x800 --log "$live/app.log" --script "$live/steps" -- \
    env DROIDUIN_ROOT="$live/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Ddroiduin.activities_live=1 \
    tests/apks/activities/build/activities.apk || {
    echo "FAIL: live phase: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$live/app.log" >&2 || true
    exit 1
}
if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$live/app.log"; then
    echo "FAIL: live phase: framework gaps or uncaught exceptions:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$live/app.log" >&2
    exit 1
fi
got_live=$(grep '^D/Acts: ' "$live/app.log" | sed 's/^D\/Acts: //' | grep -v '^resources ' || true)
want='Main.onCreate root=true caller=null cmp=.MainActivity extra=null flags=10200000
process started
Main.onStart
Main.onResume
Main.onPause
Second.onCreate root=false caller=null cmp=.SecondActivity extra=live
Second.onStart
Second.onResume
Main.onStop
Second.onPause
Translucent.onCreate root=false caller=null cmp=.TranslucentActivity extra=live
Translucent.onStart
Translucent.onResume
Translucent.setTranslucent false true
Second.onStop
Translucent.setTranslucent true true
Second.onRestart
Second.onStart
Translucent.onPause
Second.onResume
Translucent.onStop
Translucent.onDestroy
Second.onPause
Main.onRestart
Main.onStart
Main.onResume
Second.onStop
Second.onDestroy
Main.onPause
process stopped
Main.onStop
Main.onDestroy'
if [ "$got_live" != "$want" ]; then
    echo "FAIL: live phase log differs" >&2
    printf '%s\n' "$want" > "$live/want.txt"
    printf '%s\n' "$got_live" > "$live/got.txt"
    diff -u "$live/want.txt" "$live/got.txt" >&2 || true
    exit 1
fi
# The window is opaque (black where nothing is drawn, as on Android) from its first frame, and
# stays so with Translucent on top and after Translucent.setTranslucent(false) left it the
# lowest visible Activity. Cage composites over black, so this shows in the log, not in pixels.
opacity=$(grep -E '^I/droiduin: window [0-9]+: (opaque|translucent)' "$live/app.log" || true)
if [ "$opacity" != "I/droiduin: window 0: opaque" ]; then
    echo "FAIL: live phase: window opacity changes differ:" >&2
    echo "$opacity" >&2
    exit 1
fi

rootp=$root/root
mkdir -p "$rootp"
cat > "$rootp/steps" <<'STEPS'
wait-log "^D/Acts: Translucent.onResume$" 30000
wait 500
expect-pixel 50 50 #30c060 8
expect-pixel 200 300 #e0d0a0 8
click 50 50
wait-log "^D/Acts: Translucent.sheet shown$"
wait 500
expect-pixel 200 300 #706850 8
expect-pixel 200 750 #3060c0 8
key Escape
wait-log "^D/Acts: Translucent.sheet dismissed$"
wait 500
expect-pixel 200 300 #e0d0a0 8
key Escape
wait-log "^D/Acts: Translucent.onDestroy$"
STEPS
target/debug/wl-inject --size 480x800 --log "$rootp/app.log" --script "$rootp/steps" -- \
    env DROIDUIN_ROOT="$rootp/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Ddroiduin.activities_live=1 \
    tests/apks/activities/build/activities.apk --component .TranslucentActivity --extra q=root || {
    echo "FAIL: root phase: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$rootp/app.log" >&2 || true
    exit 1
}
if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$rootp/app.log"; then
    echo "FAIL: root phase: framework gaps or uncaught exceptions:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$rootp/app.log" >&2
    exit 1
fi
# Backed, the translucent root stays opaque from its first frame.
opacity=$(grep -E '^I/droiduin: window 0: (opaque|translucent)' "$rootp/app.log" || true)
if [ "$opacity" != "I/droiduin: window 0: opaque" ]; then
    echo "FAIL: root phase: window opacity changes differ:" >&2
    echo "$opacity" >&2
    exit 1
fi
echo "ok: activities ($(echo "$got" | wc -l) steps; up $(echo "$got_up" | wc -l) steps; misc $(echo "$got_misc" | wc -l) steps; live: one window, translucent over Second, Escape three times; root: translucent backed with its theme color, dimmed by a sheet)"
